package net.alex.guzhenrenworld.gametest;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.RegionGenerator;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandSite;
import net.alex.guzhenrenworld.dimension.blissfulland.GroundHeights;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentPieces;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

/**
 * 四域与狐仙福地的参数化地形检查：每个维度一条测试，另有一条比各域地形互不相同。
 * <ul>
 *   <li>每域从数据包读维度 JSON 建 {@link RegionGenerator}（维度可加载），按该维度的旋钮与种子盐建 {@code RandomState}
 *       （种子 {@value #SEED}），取 {@value #SIDE}×{@value #SIDE} 列（间距 {@value #SPACING} 格，以原点为中心）的地面高度
 *       （{@link GroundHeights} 最终密度扫描）与地面那格的群系。</li>
 *   <li>断言：群系全在名单内；地面在 y {@value #MIN_Y} 以上、离顶 {@value #TOP_MARGIN} 格以下（既无虚空洞也无实心到顶的列）；海平面以上的地面不出洞穴群系，水下地面至多 {@value #MAX_DROWNED_CAVES}（Tectonic 河谷切到
 *       深度场以下时谷底取到洞穴格，上游同样如此，种子 12345 下南疆、东海各 1/576 列）；四域与福地（东海除外）陆地列
 *       （地面不低于海平面）不少于 {@value #MIN_LAND}；东海水面在 {@value #MIN_SEA}–{@value #MAX_SEA} 之间（Alex 定 67% 上下）；
 *       福地取全疆域（间距随疆域放大），草原（{@code BlissfulLandSite#PRAIRIE}）不少于 {@value #MIN_PRAIRIE}（草原地貌，
 *       Alex 定）；在 {@code check.log} 记陆地占比、高度十分位与前八群系占比。</li>
 *   <li>海底神殿只在移植地形下沉（{@code mixin.OceanMonumentMixin}）：生成器认法与神殿片底高。</li>
 *   <li>每域另有一条可达性检查（{@value #REACH_SIDE}×{@value #REACH_SIDE} 列，铺满世界边界，方向渐变两端都取得到）：名单里的地表群系（洞穴除外）
 *       每个都要在地面出现过，否则是名单死条目（群系的行与该域实际取到的气候不相交）；记各群系占比。</li>
 *   <li>方向性（Alex 定的五域设计，{@code Region#ramps}）：{@value #SIDE}×{@value #SIDE} 列铺满世界边界，按三等分比两端——
 *       东海东段水面不少于 {@value #MIN_EAST_SEA} 且比西段多 {@value #LEAN} 以上；北原北段比南段冷 {@value #LEAN} 以上、
 *       地面平均高 {@value #MIN_RISE} 格以上；西漠西段比东段高 {@value #MIN_RISE} 格以上、冷 {@value #LEAN} 以上。</li>
 *   <li>各域互不相同：同一批列（间距 {@value #SPACING} 格）两两比地面高度，相同的列不得超过 {@value #MAX_SAME}。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RegionGameTests {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long SEED = 12345L;
    private static final int SIDE = 24;
    private static final int SPACING = 256;
    private static final int SEA_LEVEL = 63;
    private static final double MIN_LAND = 0.7;
    private static final double MAX_SAME = 0.25;
    private static final double MIN_PRAIRIE = 0.5;
    private static final double MIN_SEA = 0.6;
    private static final double MAX_SEA = 0.75;
    private static final double MAX_DROWNED_CAVES = 0.01;
    private static final int REACH_SIDE = 96;
    private static final double MIN_EAST_SEA = 0.9;
    private static final double LEAN = 0.2;
    private static final int MIN_RISE = 10;
    private static final int MIN_Y = -64;
    private static final int TOP_Y = 320;
    private static final int TOP_MARGIN = 16;

    private RegionGameTests() {}

    @GameTestGenerator
    public static List<TestFunction> generateRegionTests() {
        List<TestFunction> tests = new ArrayList<>();
        for (Region region : Regions.GENERATED) {
            tests.add(new TestFunction("regions", "region_" + region.name(), GuWorld.MOD_ID + ":empty9x9x9", 1200,
                    0, true, helper -> checkRegion(helper, region)));
        }
        for (Region region : Regions.GENERATED) {
            tests.add(new TestFunction("regions", "reach_" + region.name(), GuWorld.MOD_ID + ":empty9x9x9", 2400,
                    0, true, helper -> checkReach(helper, region)));
        }
        tests.add(new TestFunction("regions", "regions_differ", GuWorld.MOD_ID + ":empty9x9x9", 2400, 0, true,
                RegionGameTests::checkDifferent));
        tests.add(new TestFunction("regions", "regions_lean", GuWorld.MOD_ID + ":empty9x9x9", 2400, 0, true,
                RegionGameTests::checkLean));
        return tests;
    }

    private static void checkRegion(GameTestHelper helper, Region region) {
        Sample sample = Sample.of(helper, region);
        Set<ResourceLocation> roster = Set.copyOf(region.roster());
        Map<ResourceLocation, Integer> counts = new HashMap<>();
        int land = 0;
        List<String> caves = new ArrayList<>();
        for (int i = 0; i < sample.heights.length; i++) {
            Holder<Biome> biome = sample.biomes.get(i);
            ResourceLocation id = biome.unwrapKey().orElseThrow().location();
            counts.merge(id, 1, Integer::sum);
            helper.assertTrue(roster.contains(id), region.name() + " grows " + id + " outside its roster");
            if (isCave(id)) {
                caves.add(id.getPath() + " " + sample.getPosition(i));
                helper.assertTrue(sample.heights[i] < SEA_LEVEL, region.name() + " has the cave biome " + id
                        + " on dry ground at " + sample.getPosition(i));
            }
            helper.assertTrue(sample.heights[i] > MIN_Y && sample.heights[i] < TOP_Y - TOP_MARGIN,
                    region.name() + " has no ground or solid sky at " + sample.getPosition(i));
            if (sample.heights[i] >= SEA_LEVEL) land++;
        }
        double share = (double) land / sample.heights.length;
        int[] sorted = sample.heights.clone();
        Arrays.sort(sorted);
        LOGGER.info("region {}: land {}, cave biomes on the ground {} {}, ground p10/p50/p90/max {}/{}/{}/{}, "
                        + "biomes {}", region.name(), "%.2f".formatted(share), caves.size(), caves,
                sorted[sorted.length / 10], sorted[sorted.length / 2],
                sorted[sorted.length * 9 / 10], sorted[sorted.length - 1], getTop(counts, sorted.length));
        if (region == Regions.BLISSFUL_LAND) {
            long prairie = sample.biomes.stream().filter(biome -> biome.is(BlissfulLandSite.PRAIRIE::contains)).count();
            double prairieShare = (double) prairie / sample.heights.length;
            LOGGER.info("region {}: prairie {}", region.name(), "%.2f".formatted(prairieShare));
            helper.assertTrue(prairieShare >= MIN_PRAIRIE, region.name() + " is only " + prairieShare + " prairie");
        }
        helper.assertTrue(caves.size() <= sample.heights.length * MAX_DROWNED_CAVES,
                region.name() + " has cave biomes on " + caves.size() + " drowned grounds");
        if (region == Regions.EASTERN_SEA) {
            helper.assertTrue(1 - share >= MIN_SEA && 1 - share <= MAX_SEA,
                    region.name() + " is " + (1 - share) + " sea");
        } else {
            helper.assertTrue(share >= MIN_LAND, region.name() + " is only " + share + " land");
        }
        helper.succeed();
    }

    private static void checkReach(GameTestHelper helper, Region region) {
        Sample sample = Sample.ofBorder(helper, region, REACH_SIDE);
        Map<ResourceLocation, Integer> counts = new HashMap<>();
        sample.biomes.forEach(biome -> counts.merge(biome.unwrapKey().orElseThrow().location(), 1, Integer::sum));
        List<ResourceLocation> missing = region.roster().stream().filter(biome -> !isCave(biome))
                .filter(biome -> !counts.containsKey(biome)).toList();
        long surface = region.roster().stream().filter(biome -> !isCave(biome)).count();
        LOGGER.info("region {} reach: {} of {} surface biomes seen, missing {}, shares {}", region.name(),
                surface - missing.size(), surface, missing,
                getTop(counts, sample.heights.length, counts.size()));
        LOGGER.info("region {} climate p5/p50/p95 at the ground: {}", region.name(), sample.getClimate());
        helper.assertTrue(missing.isEmpty(), region.name() + " never grows " + missing + " on the ground");
        helper.succeed();
    }

    private static void checkDifferent(GameTestHelper helper) {
        List<Sample> samples = Regions.GENERATED.stream().map(region -> Sample.of(helper, region, SIDE, SPACING))
                .toList();
        for (int a = 0; a < samples.size(); a++) {
            for (int b = a + 1; b < samples.size(); b++) {
                int[] first = samples.get(a).heights;
                int[] second = samples.get(b).heights;
                long same = IntStream.range(0, first.length).filter(i -> first[i] == second[i]).count();
                double share = (double) same / first.length;
                helper.assertTrue(share <= MAX_SAME, samples.get(a).region.name() + " and "
                        + samples.get(b).region.name() + " share " + share + " of their ground heights");
            }
        }
        helper.succeed();
    }

    private static void checkLean(GameTestHelper helper) {
        Sample sea = Sample.ofBorder(helper, Regions.EASTERN_SEA, SIDE);
        double westSea = 1 - sea.getMean(true, 0, height -> height >= SEA_LEVEL ? 1 : 0);
        double eastSea = 1 - sea.getMean(true, 2, height -> height >= SEA_LEVEL ? 1 : 0);
        Sample plains = Sample.ofBorder(helper, Regions.NORTHERN_PLAINS, SIDE);
        double northCold = plains.getMeanTemperature(false, 0);
        double southCold = plains.getMeanTemperature(false, 2);
        double northHigh = plains.getMean(false, 0, height -> height);
        double southHigh = plains.getMean(false, 2, height -> height);
        Sample desert = Sample.ofBorder(helper, Regions.WESTERN_DESERT, SIDE);
        double westHigh = desert.getMean(true, 0, height -> height);
        double eastHigh = desert.getMean(true, 2, height -> height);
        double westHot = desert.getMeanTemperature(true, 0);
        double eastHot = desert.getMeanTemperature(true, 2);
        LOGGER.info("regions lean: eastern sea west/east sea {}/{}, northern plains north/south temperature {}/{} "
                        + "ground {}/{}, western desert west/east ground {}/{} temperature {}/{}",
                "%.2f".formatted(westSea), "%.2f".formatted(eastSea), "%.2f".formatted(northCold),
                "%.2f".formatted(southCold), "%.0f".formatted(northHigh), "%.0f".formatted(southHigh),
                "%.0f".formatted(westHigh), "%.0f".formatted(eastHigh), "%.2f".formatted(westHot),
                "%.2f".formatted(eastHot));
        helper.assertTrue(eastSea >= MIN_EAST_SEA && westSea <= eastSea - LEAN,
                "the eastern sea is " + westSea + " sea in the west and " + eastSea + " in the east");
        helper.assertTrue(northCold <= southCold - LEAN && northHigh >= southHigh + MIN_RISE,
                "the northern plains are " + northCold + " warm and " + northHigh + " high in the north, "
                        + southCold + " and " + southHigh + " in the south");
        helper.assertTrue(westHigh >= eastHigh + MIN_RISE && westHot <= eastHot - LEAN,
                "the western desert is " + westHigh + " high and " + westHot + " warm in the west, " + eastHigh
                        + " and " + eastHot + " in the east");
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void monumentsSinkOnlyInPortedTerrain(GameTestHelper helper) {
        RegionGenerator ported = Sample.readGenerator(helper, Regions.SOUTHERN_BORDER);
        Holder<NoiseGeneratorSettings> vanilla = helper.getLevel().registryAccess()
                .registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(NoiseGeneratorSettings.OVERWORLD);
        helper.assertTrue(Regions.isPorted(ported), "the region generator does not count as ported terrain");
        helper.assertFalse(Regions.isPorted(new NoiseBasedChunkGenerator(ported.getBiomeSource(), vanilla)),
                "the vanilla overworld settings count as ported terrain");
        int[] floors = new int[2];
        for (int sinking = 0; sinking < 2; sinking++) {
            Regions.SINKING.set(sinking == 1);
            try {
                floors[sinking] = new OceanMonumentPieces.MonumentBuilding(RandomSource.create(SEED), 0, 0,
                        Direction.NORTH).getBoundingBox().minY();
            } finally {
                Regions.SINKING.remove();
            }
        }
        helper.assertTrue(floors[0] == Regions.MONUMENT_FLOOR
                && floors[1] == Regions.MONUMENT_FLOOR - Regions.MONUMENT_SINK, "monument floors " + floors[0]
                + " and " + floors[1]);
        helper.succeed();
    }

    private static boolean isCave(ResourceLocation biome) {
        String path = biome.getPath();
        return path.startsWith("cave/") || path.endsWith("_caves") || path.equals("deep_dark");
    }

    private static String getTop(Map<ResourceLocation, Integer> counts, int total) {
        return getTop(counts, total, 8);
    }

    private static String getTop(Map<ResourceLocation, Integer> counts, int total, int limit) {
        return counts.entrySet().stream().sorted(Map.Entry.<ResourceLocation, Integer>comparingByValue().reversed())
                .limit(limit).map(entry -> entry.getKey().getPath() + " " + 100 * entry.getValue() / total + "%")
                .collect(Collectors.joining(", "));
    }

    private record Sample(Region region, int side, int spacing, int[] heights, List<Holder<Biome>> biomes,
            String climate, double[] temperatures) {

        static Sample of(GameTestHelper helper, Region region) {
            int spacing = region.halfSizeChunks() > 0 ? region.halfSizeChunks() * 2 * 16 / SIDE : SPACING;
            return of(helper, region, SIDE, spacing);
        }

        static Sample ofBorder(GameTestHelper helper, Region region, int side) {
            return of(helper, region, side, region.borderSize() > 0 ? (int) region.borderSize() / side : SPACING);
        }

        static Sample of(GameTestHelper helper, Region region, int side, int spacing) {
            RegistryAccess registries = helper.getLevel().registryAccess();
            RegionGenerator generator = readGenerator(helper, region);
            RandomState random = Regions.createRandomState(region.level(), generator.generatorSettings().value(),
                    registries.lookupOrThrow(Registries.NOISE), SEED);
            NoiseSettings noise = generator.generatorSettings().value().noiseSettings();
            GroundHeights ground = new GroundHeights(random.router(), noise.minY(), noise.minY() + noise.height());
            int[] heights = IntStream.range(0, side * side).parallel()
                    .map(i -> ground.sample(getX(side, spacing, i), getZ(side, spacing, i))).toArray();
            List<Holder<Biome>> biomes = IntStream.range(0, side * side).mapToObj(i -> generator.getBiomeSource()
                    .getNoiseBiome(QuartPos.fromBlock(getX(side, spacing, i)), QuartPos.fromBlock(heights[i]),
                            QuartPos.fromBlock(getZ(side, spacing, i)), random.sampler())).toList();
            List<Climate.TargetPoint> points = IntStream.range(0, side * side).mapToObj(i -> random.sampler()
                    .sample(QuartPos.fromBlock(getX(side, spacing, i)), QuartPos.fromBlock(heights[i]),
                            QuartPos.fromBlock(getZ(side, spacing, i)))).toList();
            return new Sample(region, side, spacing, heights, biomes, getPercentiles(points), points.stream()
                    .mapToDouble(point -> Climate.unquantizeCoord(point.temperature())).toArray());
        }

        private static String getPercentiles(List<Climate.TargetPoint> points) {
            StringBuilder text = new StringBuilder();
            String[] names = {"temperature", "humidity", "continentalness", "erosion", "depth", "weirdness"};
            for (int k = 0; k < names.length; k++) {
                int parameter = k;
                double[] values = points.stream().mapToDouble(point -> Climate.unquantizeCoord(switch (parameter) {
                    case 0 -> point.temperature();
                    case 1 -> point.humidity();
                    case 2 -> point.continentalness();
                    case 3 -> point.erosion();
                    case 4 -> point.depth();
                    default -> point.weirdness();
                })).sorted().toArray();
                text.append(names[k]).append(' ').append("%.2f/%.2f/%.2f".formatted(values[values.length / 20],
                        values[values.length / 2], values[values.length * 19 / 20])).append("; ");
            }
            return text.toString();
        }

        double getMean(boolean alongX, int third, IntToDoubleFunction value) {
            return IntStream.range(0, heights.length).filter(i -> (alongX ? i % side : i / side) * 3 / side == third)
                    .mapToDouble(i -> value.applyAsDouble(heights[i])).average().orElseThrow();
        }

        double getMeanTemperature(boolean alongX, int third) {
            return IntStream.range(0, heights.length).filter(i -> (alongX ? i % side : i / side) * 3 / side == third)
                    .mapToDouble(i -> temperatures[i]).average().orElseThrow();
        }

        String getClimate() {
            return climate;
        }

        String getPosition(int index) {
            return getX(side, spacing, index) + ", " + heights[index] + ", " + getZ(side, spacing, index);
        }

        private static int getX(int side, int spacing, int index) {
            return (index % side - side / 2) * spacing;
        }

        private static int getZ(int side, int spacing, int index) {
            return (index / side - side / 2) * spacing;
        }

        private static RegionGenerator readGenerator(GameTestHelper helper, Region region) {
            ResourceLocation file = region.level().location().withPath(path -> "dimension/" + path + ".json");
            try (Reader reader = helper.getLevel().getServer().getResourceManager().openAsReader(file)) {
                return (RegionGenerator) LevelStem.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE,
                                helper.getLevel().registryAccess()), JsonParser.parseReader(reader))
                        .getOrThrow(message -> new IllegalStateException(region.name() + " level stem: " + message))
                        .generator();
            } catch (IOException exception) {
                throw new IllegalStateException("cannot read " + file, exception);
            }
        }
    }
}
