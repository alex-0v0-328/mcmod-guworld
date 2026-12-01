package net.alex.guzhenrenworld.waterways;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.slf4j.Logger;

/**
 * 域水文网格规划（{@link WaterwaysPlan}）的构建器，完全由世界种子与地形决定。
 * <ul>
 *   <li>第一阶段为并行网格采样（{@link #sample}）：将每个网格中心按世界种子与行列散列在 X/Z 轴随机抖动，至多
 *       {@link Waterways.Region#jitter()} 格（16 格网格时为 {@link Waterways#JITTER}），通过 {@link GroundHeights} 在专
 *       用低优先级线程池（{@link WaterwaysPool}）上并行扫描地面高度，并结合海平面与噪声群系（经
 *       {@link GroundHeights#climate()} 查，路径以 {@code river} 结尾视为河口）划分网格类型，禁区与墙边（
 *       {@link Waterways.Region#keepOut()}、{@link Waterways.Region#walled()}）记为墙；单线程每格约 50–110 µs，512×512
 *       网格约 15–30 CPU 秒。
 *       每格开扫前查一次取消标志，维度卸载后抛 {@link CancellationException} 让后台建图尽快停下。</li>
 *   <li>第二阶段为纯内存水文拓扑求解：调用 {@link WaterwaysFlood} 在采样数组上依次完成洼地填平、最陡流向判定与汇流面积
 *       累加，耗时不足 1 秒；流向判定计入每格的低频流向偏置（{@link Waterways#getRouteBias}，取自摆动噪声），让平地上的
 *       溪流汇成树状，再把并排一格的成河溪流并进汇流更大的那条（{@link WaterwaysFlood#mergeParallel}）。</li>
 *   <li>第三阶段为认湖（非干旱域）：{@link WaterwaysFlood#getLakes} 给出湖心格，外圈一格陆地并入湖区；水位取溢出口
 *       高度减下切再减 {@link Waterways#FREEBOARD} 格，网格之间略低的岸也兜得住水；深于
 *       {@link Waterways#LAKE_MAX_DEPTH} 格的先破口（{@link WaterwaysFlood#breach}）再重填一遍。
 *       整湖统一水位（只降不升）：沿湖区外边界（湖区格与湖区外格相邻的那条边，离出口格 {@link Waterways#OUTLET_REACH} 格内的不算）
 *       按 {@value #RIM_STEP} 格间距读真实地面，水位取溢出口水位与湖周地面 {@link Waterways#RIM_QUANTILE} 分位减 1 的较小值（零星
 *       低点留给放水时垫岸）；降完后湖区里低于水位的格不到原来
 *       {@link Waterways#LAKE_KEEP} 的整湖不放水（干盆地，湖心格照旧不成河）。逐区块放水只照这个水位，不再逐列压低。⚠ 不能沿湖区外边读地面取最低：出口
 *       那一侧本来就更低，试过湖全被抽干（湖面平均低于湖底 8 格），入湖河段末端还刻出 38 格深沟。</li>
 * </ul>
 */

public final class WaterwaysPlanner {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int RIM_STEP = 4;

    private WaterwaysPlanner() {}

    public static WaterwaysPlan plan(Waterways.Region region, NoiseBasedChunkGenerator generator, RandomState random,
            long seed) {
        return plan(region, generator, random, seed, () -> false);
    }

    public static WaterwaysPlan plan(Waterways.Region region, NoiseBasedChunkGenerator generator, RandomState random,
            long seed, BooleanSupplier cancelled) {
        NoiseGeneratorSettings settings = generator.generatorSettings().value();
        int seaLevel = settings.seaLevel();
        int size = region.cells();
        int count = size * size;
        int[] x = new int[count];
        int[] z = new int[count];
        for (int cell = 0; cell < count; cell++) {
            int column = cell % size;
            int row = cell / size;
            x[cell] = region.origin() + column * region.cell() + region.cell() / 2
                    + jitter(seed, column, row, 0, region.jitter());
            z[cell] = region.origin() + row * region.cell() + region.cell() / 2
                    + jitter(seed, column, row, 1, region.jitter());
        }
        float[] ground = new float[count];
        WaterwaysPlan.Kind[] kind = new WaterwaysPlan.Kind[count];
        int minY = settings.noiseSettings().minY();
        GroundHeights heights = new GroundHeights(random.router(), minY, minY + settings.noiseSettings().height());
        sample(region, generator, random, heights, size, x, z, ground, kind, cancelled);
        double[] filled = new double[count];
        int[] order = new int[count];
        NormalNoise meander = random.getOrCreateNoise(Waterways.MEANDER_NOISE);
        double[] bias = new double[count];
        double[] weight = new double[count];
        for (int cell = 0; cell < count; cell++) {
            bias[cell] = Waterways.getRouteBias(meander, x[cell], z[cell]);
            weight[cell] = 1 + Waterways.FLAT_WEIGHT * bias[cell] / Waterways.ROUTE_BIAS;
        }
        WaterwaysFlood.fill(kind, ground, filled, order, size, region.dry(), weight);
        int[] receiver = WaterwaysFlood.getReceivers(kind, filled, bias, x, z, size);
        int[] catchment = WaterwaysFlood.mergeParallel(kind, filled, receiver, WaterwaysFlood.getCatchments(receiver,
                order), order, region.minCatchment(), size);
        if (region.dry()) {
            return new WaterwaysPlan(region, seaLevel, seed, x, z, ground, filled, receiver, catchment, kind);
        }
        List<Double> spills = new ArrayList<>();
        int[] lake = WaterwaysFlood.getLakes(kind, ground, filled, size, spills);
        int[] breaches = WaterwaysFlood.breach(kind, ground, receiver, lake, spills, x, z);
        if (breaches[0] > 0) {
            WaterwaysFlood.fill(kind, ground, filled, order, size, false, weight);
            receiver = WaterwaysFlood.getReceivers(kind, filled, bias, x, z, size);
            catchment = WaterwaysFlood.mergeParallel(kind, filled, receiver, WaterwaysFlood.getCatchments(receiver,
                    order), order, region.minCatchment(), size);
            spills.clear();
            lake = WaterwaysFlood.getLakes(kind, ground, filled, size, spills);
        }
        float[] lakeLevel = getLakeLevels(region, size, kind, ground, lake, spills, receiver, heights);
        return new WaterwaysPlan(region, seaLevel, seed, x, z, ground, filled, receiver, catchment, kind, lake,
                lakeLevel, breaches);
    }

    private static float[] getLakeLevels(Waterways.Region region, int size, WaterwaysPlan.Kind[] kind, float[] ground,
            int[] lake, List<Double> spills, int[] receiver, GroundHeights heights) {
        long started = System.nanoTime();
        int count = size * size;
        int lakes = spills.size();
        int[] owner = lake.clone();
        for (int cell = 0; cell < count; cell++) {
            if (lake[cell] < 0) continue;
            for (int direction = 0; direction < 8; direction++) {
                int next = WaterwaysFlood.neighbor(cell, direction, size);
                if (next >= 0 && owner[next] < 0 && kind[next] == WaterwaysPlan.Kind.LAND) owner[next] = lake[cell];
            }
        }
        int[] outlet = new int[lakes];
        Arrays.fill(outlet, -1);
        for (int cell = 0; cell < count; cell++) {
            int id = lake[cell];
            if (id < 0 || receiver[cell] < 0 || lake[receiver[cell]] == id) continue;
            if (outlet[id] < 0 || ground[receiver[cell]] < ground[outlet[id]]) outlet[id] = receiver[cell];
        }
        List<List<int[]>> rims = new ArrayList<>();
        for (int id = 0; id < lakes; id++) rims.add(new ArrayList<>());
        for (int cell = 0; cell < count; cell++) {
            int id = owner[cell];
            if (id < 0) continue;
            for (int side = 0; side < 4; side++) {
                int next = WaterwaysFlood.neighbor(cell, side * 2, size);
                if (next < 0 || owner[next] == id) continue;
                if (kind[next] == WaterwaysPlan.Kind.WALL || isNearOutlet(next, outlet[id], size)) continue;
                rims.get(id).add(new int[] {cell, side});
            }
        }
        double[] level = new double[lakes];
        int[] samples = new int[lakes];
        WaterwaysPool.forEach(lakes, id -> {
            double spill = Math.floor(spills.get(id)) - Waterways.INCISION - Waterways.FREEBOARD;
            List<Integer> heightsAround = new ArrayList<>();
            for (int[] edge : rims.get(id)) {
                int cell = edge[0];
                int minX = region.origin() + cell % size * region.cell();
                int minZ = region.origin() + cell / size * region.cell();
                int last = region.cell() - 1;
                for (int along = RIM_STEP / 2; along < region.cell(); along += RIM_STEP) {
                    int bx = switch (edge[1]) {
                        case 0 -> minX + last;
                        case 2 -> minX;
                        default -> minX + along;
                    };
                    int bz = switch (edge[1]) {
                        case 1 -> minZ + last;
                        case 3 -> minZ;
                        default -> minZ + along;
                    };
                    heightsAround.add(heights.sample(bx, bz, (int) spill));
                    samples[id]++;
                }
            }
            if (heightsAround.isEmpty()) {
                level[id] = spill;
                return;
            }
            heightsAround.sort(null);
            int rim = heightsAround.get((int) Math.floor(Waterways.RIM_QUANTILE * (heightsAround.size() - 1)));
            level[id] = Math.min(spill, rim - 1);
        });
        int[] before = new int[lakes];
        int[] after = new int[lakes];
        for (int cell = 0; cell < count; cell++) {
            int id = owner[cell];
            if (id < 0) continue;
            double spill = Math.floor(spills.get(id)) - Waterways.INCISION - Waterways.FREEBOARD;
            if (ground[cell] < spill) before[id]++;
            if (ground[cell] < level[id]) after[id]++;
        }
        int kept = 0;
        int lowered = 0;
        int dried = 0;
        long sampled = 0;
        boolean[] dry = new boolean[lakes];
        for (int id = 0; id < lakes; id++) {
            sampled += samples[id];
            double spill = Math.floor(spills.get(id)) - Waterways.INCISION - Waterways.FREEBOARD;
            if (after[id] < Waterways.LAKE_KEEP * before[id] || after[id] == 0) {
                dry[id] = true;
                dried++;
            } else if (level[id] < spill) {
                lowered++;
            } else {
                kept++;
            }
        }
        float[] water = new float[count];
        Arrays.fill(water, Float.NaN);
        for (int cell = 0; cell < count; cell++) {
            if (owner[cell] >= 0 && !dry[owner[cell]]) water[cell] = (float) level[owner[cell]];
        }
        LOGGER.info("Waterways lakes of {}: {} kept at the spill, {} lowered to the rim, {} dry; rim scan {} samples "
                + "in {} ms", region.name(), kept, lowered, dried, sampled, (System.nanoTime() - started) / 1_000_000);
        return water;
    }

    private static boolean isNearOutlet(int cell, int outlet, int size) {
        if (outlet < 0) return false;
        return Math.abs(cell % size - outlet % size) <= Waterways.OUTLET_REACH
                && Math.abs(cell / size - outlet / size) <= Waterways.OUTLET_REACH;
    }

    private static void sample(Waterways.Region region, NoiseBasedChunkGenerator generator, RandomState random,
            GroundHeights heights, int size, int[] x, int[] z, float[] ground, WaterwaysPlan.Kind[] kind,
            BooleanSupplier cancelled) {
        NoiseGeneratorSettings settings = generator.generatorSettings().value();
        BiomeSource biomes = generator.getBiomeSource();
        BlockPos centre = region.keepOut() > 0 ? Waterways.getKeepOutCentre(generator, random) : BlockPos.ZERO;
        WaterwaysPool.forEach(x.length, cell -> {
            if (cancelled.getAsBoolean()) throw new CancellationException(region.name());
            int height = heights.sample(x[cell], z[cell]);
            ground[cell] = height;
            kind[cell] = isWall(region, centre, cell, size, x[cell], z[cell]) ? WaterwaysPlan.Kind.WALL
                    : classify(cell, size, height, settings.seaLevel(), biomes.getNoiseBiome(
                    QuartPos.fromBlock(x[cell]), QuartPos.fromBlock(height), QuartPos.fromBlock(z[cell]),
                    heights.climate())
                    .is(key -> key.location().getPath().endsWith("river")));
        });
    }

    private static boolean isWall(Waterways.Region region, BlockPos centre, int cell, int size, int x, int z) {
        int column = cell % size;
        int row = cell / size;
        boolean edge = column == 0 || row == 0 || column == size - 1 || row == size - 1;
        return region.walled() && edge || Math.hypot(x - centre.getX(), z - centre.getZ()) < region.keepOut();
    }

    private static WaterwaysPlan.Kind classify(int cell, int size, int height, int seaLevel, boolean river) {
        if (height < seaLevel) return WaterwaysPlan.Kind.WATER;
        if (river) return WaterwaysPlan.Kind.OUTLET;
        int column = cell % size;
        int row = cell / size;
        boolean edge = column == 0 || row == 0 || column == size - 1 || row == size - 1;
        return edge ? WaterwaysPlan.Kind.EDGE : WaterwaysPlan.Kind.LAND;
    }

    private static int jitter(long seed, int column, int row, int axis, int reach) {
        long hash = seed ^ column * 0x9E3779B97F4A7C15L ^ row * 0xC2B2AE3D27D4EB4FL ^ axis * 0x165667B19E3779F9L;
        hash = (hash ^ hash >>> 30) * 0xBF58476D1CE4E5B9L;
        hash = (hash ^ hash >>> 27) * 0x94D049BB133111EBL;
        hash ^= hash >>> 31;
        return Math.floorMod(hash, 2 * reach + 1) - reach;
    }
}
