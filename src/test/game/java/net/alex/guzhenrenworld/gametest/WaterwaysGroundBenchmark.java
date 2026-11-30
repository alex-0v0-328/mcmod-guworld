package net.alex.guzhenrenworld.gametest;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.dimension.easternsea.EasternSea;
import net.alex.guzhenrenworld.dimension.northernplains.NorthernPlains;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.alex.guzhenrenworld.dimension.southernborder.SouthernBorder;
import net.alex.guzhenrenworld.dimension.westerndesert.WesternDesert;
import net.alex.guzhenrenworld.waterways.GroundHeights;
import net.alex.guzhenrenworld.waterways.WaterwaysDensity;
import net.alex.guzhenrenworld.waterways.WaterwaysPlanner;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

/**
 * 水系测高（{@link GroundHeights}）的可选基准：量 {@code flat_cache}/{@code cache_2d} 按列记忆的重复求值与规划耗时。
 * <ul>
 *   <li>仅当 GameTest 服务端带 {@code -Dguworld.groundBenchmark=true} 时单独成批；四域与狐仙福地经 {@link RegionProbe}
 *       （种子 {@link RegionProbe#SEED}）取刻河前最终密度。</li>
 *   <li>两种记忆树：逐份（共享子树每处引用各复制一份记忆）与按值去重（同原版噪声区块的包装表）；各记建树毫秒、
 *       记忆节点数，以及 32×32 列（间距 256 格）自顶向下扫描时每列的密度求值次数与记忆未命中次数（即二维噪声实算次数）。
 *       两树逐列高度须一致，否则失败。</li>
 *   <li>同一网格单线程计生产 {@link GroundHeights#sample} 与两种记忆树，预热一轮后三轮取最佳 µs/列；再计一次整域规划
 *       （{@link WaterwaysPlanner#plan}，专用池）的秒数。日志行 {@code waterways ground}。</li>
 *   <li>同一网格各列地面那一格的群系：{@code RandomState#sampler()} 与 {@link GroundHeights#climate()} 逐列须一致，否则
 *       失败；记两者 µs/列。日志行 {@code waterways biome}。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class WaterwaysGroundBenchmark {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.groundBenchmark";
    private static final int SAMPLES = 32;
    private static final int SPACING = 256;
    private static final int ORIGIN = (1 - SAMPLES) * SPACING / 2;
    private static final int ROUNDS = 3;
    private static final int STEP = 8;
    private static final KeyDispatchDataCodec<? extends DensityFunction> FLAT_CACHE =
            DensityFunctions.flatCache(DensityFunctions.zero()).codec();
    private static final KeyDispatchDataCodec<? extends DensityFunction> CACHE_2D =
            DensityFunctions.cache2d(DensityFunctions.zero()).codec();
    private static final List<Stem> STEMS = List.of(
            new Stem(SouthernBorder.REGION.name(), SouthernBorder.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT),
            new Stem(WesternDesert.REGION.name(), WesternDesert.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT),
            new Stem(EasternSea.REGION.name(), EasternSea.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT),
            new Stem(NorthernPlains.REGION.name(), NorthernPlains.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT),
            new Stem(BlissfulLandFoxImmortal.WATERWAYS.name(), BlissfulLandFoxImmortal.LEVEL_STEM,
                    BlissfulLandFoxImmortal.MIN_Y, BlissfulLandFoxImmortal.HEIGHT));

    private WaterwaysGroundBenchmark() {}

    @GameTestGenerator
    public static List<TestFunction> generateBenchmark() {
        if (!Boolean.getBoolean(SWITCH)) return List.of();
        return List.of(new TestFunction("groundBenchmark", "waterwaysgroundbenchmark",
                GuWorld.MOD_ID + ":empty9x9x9", 100, 0, true, WaterwaysGroundBenchmark::measure));
    }

    private static void measure(GameTestHelper helper) {
        for (Stem stem : STEMS) {
            if (!measure(stem, new RegionProbe(helper, stem.stem(), stem.minY(), stem.height()))) {
                helper.fail(stem.name() + ": the memo trees disagree with each other or with RandomState on a column");
                return;
            }
        }
        helper.succeed();
    }

    private static boolean measure(Stem stem, RegionProbe probe) {
        NoiseRouter router = probe.getRouter();
        WaterwaysDensity waterways = WaterwaysDensity.find(router).orElseThrow();
        DensityFunction uncarved = waterways.argument();
        int topY = stem.minY() + stem.height();

        Counter copied = new Counter();
        long started = System.nanoTime();
        DensityFunction copiedTree = uncarved.mapAll(function -> memoize(function, copied));
        double copiedBuild = (System.nanoTime() - started) / 1e6;
        Counter shared = new Counter();
        Map<DensityFunction, DensityFunction> seen = new HashMap<>();
        started = System.nanoTime();
        DensityFunction sharedTree = uncarved.mapAll(function -> seen.computeIfAbsent(function,
                key -> memoize(key, shared)));
        double sharedBuild = (System.nanoTime() - started) / 1e6;

        int count = SAMPLES * SAMPLES;
        int[] copiedHeights = new int[count];
        int[] sharedHeights = new int[count];
        copied.reset();
        shared.reset();
        for (int i = 0; i < count; i++) {
            copiedHeights[i] = scan(copiedTree, x(i), z(i), stem.minY(), topY, copied);
            sharedHeights[i] = scan(sharedTree, x(i), z(i), stem.minY(), topY, shared);
        }
        boolean same = Arrays.equals(copiedHeights, sharedHeights);
        double copiedEvaluations = (double) copied.evaluations / count;
        double copiedMisses = (double) copied.misses / count;
        double sharedEvaluations = (double) shared.evaluations / count;
        double sharedMisses = (double) shared.misses / count;

        GroundHeights production = new GroundHeights(router, stem.minY(), topY);
        double productionMicros = time(production::sample);
        double copiedMicros = time((x, z) -> scan(copiedTree, x, z, stem.minY(), topY, null));
        double sharedMicros = time((x, z) -> scan(sharedTree, x, z, stem.minY(), topY, null));

        Climate.Sampler vanilla = probe.getRandomState().sampler();
        Climate.Sampler memo = production.climate();
        BiomeSource biomes = probe.getGenerator().getBiomeSource();
        int biomeDiffer = 0;
        for (int i = 0; i < count; i++) {
            if (!biome(biomes, vanilla, i, sharedHeights).equals(biome(biomes, memo, i, sharedHeights))) biomeDiffer++;
        }
        double vanillaBiomeMicros = timeBiomes(biomes, vanilla, sharedHeights);
        double memoBiomeMicros = timeBiomes(biomes, memo, sharedHeights);
        LOGGER.info("waterways biome {}: {} of {} differ; getNoiseBiome with RandomState.sampler {} µs a column, "
                + "with GroundHeights.climate {} µs", stem.name(), biomeDiffer, count,
                "%.0f".formatted(vanillaBiomeMicros), "%.0f".formatted(memoBiomeMicros));

        started = System.nanoTime();
        WaterwaysPlanner.plan(waterways.region(), probe.getGenerator(), probe.getRandomState(), RegionProbe.SEED);
        double planSeconds = (System.nanoTime() - started) / 1e9;

        LOGGER.info("waterways ground {}: heights {}, plan {} s, GroundHeights.sample {} µs a column\n"
                        + "  copied {} memos: build {} ms; a column {} evaluations, {} memo misses, {} µs\n"
                        + "  shared {} memos of {} nodes: build {} ms; a column {} evaluations, {} memo misses, {} µs",
                stem.name(), same ? "match" : "DIFFER", "%.1f".formatted(planSeconds),
                "%.0f".formatted(productionMicros), copied.memos, "%.1f".formatted(copiedBuild),
                "%.1f".formatted(copiedEvaluations), "%.1f".formatted(copiedMisses), "%.0f".formatted(copiedMicros),
                shared.memos, seen.size(), "%.1f".formatted(sharedBuild), "%.1f".formatted(sharedEvaluations),
                "%.1f".formatted(sharedMisses), "%.0f".formatted(sharedMicros));
        return same && biomeDiffer == 0;
    }

    private static int scan(DensityFunction terrain, int x, int z, int minY, int topY, Counter counter) {
        for (int y = topY - STEP; y >= minY; y -= STEP) {
            if (!isSolid(terrain, x, y, z, counter)) continue;
            for (int fine = y + STEP - 1; fine > y; fine--) {
                if (isSolid(terrain, x, fine, z, counter)) return fine + 1;
            }
            return y + 1;
        }
        return minY;
    }

    private static boolean isSolid(DensityFunction terrain, int x, int y, int z, Counter counter) {
        if (counter != null) counter.evaluations++;
        return terrain.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0;
    }

    private static double time(IntBinaryOperator method) {
        double best = Double.MAX_VALUE;
        int count = SAMPLES * SAMPLES;
        for (int round = 0; round <= ROUNDS; round++) {
            int offset = round == 0 ? SPACING / 2 : 0;
            long started = System.nanoTime();
            long sum = 0;
            for (int i = 0; i < count; i++) {
                sum += method.applyAsInt(x(i) + offset, z(i) + offset);
            }
            double micros = (System.nanoTime() - started) / 1e3 / count;
            if (round > 0 && sum != Long.MIN_VALUE) best = Math.min(best, micros);
        }
        return best;
    }

    private static Holder<Biome> biome(BiomeSource biomes, Climate.Sampler sampler, int i, int[] heights) {
        return biomes.getNoiseBiome(QuartPos.fromBlock(x(i)), QuartPos.fromBlock(heights[i]), QuartPos.fromBlock(z(i)),
                sampler);
    }

    private static double timeBiomes(BiomeSource biomes, Climate.Sampler sampler, int[] heights) {
        double best = Double.MAX_VALUE;
        int count = SAMPLES * SAMPLES;
        for (int round = 0; round <= ROUNDS; round++) {
            long started = System.nanoTime();
            int sum = 0;
            for (int i = 0; i < count; i++) {
                sum += biome(biomes, sampler, i, heights).hashCode();
            }
            double micros = (System.nanoTime() - started) / 1e3 / count;
            if (round > 0 && sum != Integer.MIN_VALUE) best = Math.min(best, micros);
        }
        return best;
    }

    private static DensityFunction memoize(DensityFunction function, Counter counter) {
        if (!(function instanceof DensityFunctions.MarkerOrMarked marker)) return function;
        if (marker.codec() != FLAT_CACHE && marker.codec() != CACHE_2D) return function;
        counter.memos++;
        return new CountingMemo(marker.wrapped(), marker.codec() == FLAT_CACHE, counter);
    }

    private static int x(int i) {
        return ORIGIN + i % SAMPLES * SPACING;
    }

    private static int z(int i) {
        return ORIGIN + i / SAMPLES * SPACING;
    }

    private record Stem(String name, ResourceKey<LevelStem> stem, int minY, int height) {}

    private static final class Counter {

        private int memos;
        private long evaluations;
        private long misses;

        private void reset() {
            evaluations = 0;
            misses = 0;
        }
    }

    private static final class CountingMemo implements DensityFunction {

        private final DensityFunction wrapped;
        private final boolean flat;
        private final Counter counter;
        private int lastX = Integer.MIN_VALUE;
        private int lastZ = Integer.MIN_VALUE;
        private double last;

        private CountingMemo(DensityFunction wrapped, boolean flat, Counter counter) {
            this.wrapped = wrapped;
            this.flat = flat;
            this.counter = counter;
        }

        @Override
        public double compute(@NotNull FunctionContext context) {
            int x = context.blockX();
            int z = context.blockZ();
            if (x != lastX || z != lastZ) {
                counter.misses++;
                last = wrapped.compute(flat ? new SinglePointContext(x, 0, z) : context);
                lastX = x;
                lastZ = z;
            }
            return last;
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            provider.fillAllDirectly(array, this);
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            return visitor.apply(new CountingMemo(wrapped.mapAll(visitor), flat, counter));
        }

        @Override
        public double minValue() {
            return wrapped.minValue();
        }

        @Override
        public double maxValue() {
            return wrapped.maxValue();
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return wrapped.codec();
        }
    }
}
