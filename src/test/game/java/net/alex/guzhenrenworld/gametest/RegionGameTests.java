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
 *   <li>断言：群系全在名单内；海平面以上的地面不出洞穴群系，水下地面至多 {@value #MAX_DROWNED_CAVES}（Tectonic 河谷切到
 *       深度场以下时谷底取到洞穴格，上游同样如此，种子 12345 下南疆、北原各 1/576 列）；地面在 y −64 至 320 之间；四域与福地（东海除外）陆地列
 *       （地面不低于海平面）不少于 {@value #MIN_LAND}；东海水面在 {@value #MIN_SEA}–{@value #MAX_SEA} 之间（Alex 定的目标）；
 *       福地取全疆域（间距随疆域放大），草原（{@code BlissfulLandSite#PRAIRIE}）不少于 {@value #MIN_PRAIRIE}（草原地貌，
 *       Alex 定）；在 {@code check.log} 记陆地占比、高度十分位与前八群系占比。</li>
 *   <li>海底神殿只在移植地形下沉（{@code mixin.OceanMonumentMixin}）：生成器认法与神殿片底高。</li>
 *   <li>各域互不相同：两两比同一批列的地面高度，相同的列不得超过 {@value #MAX_SAME}。</li>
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
    private static final double MIN_SEA = 0.75;
    private static final double MAX_SEA = 0.88;
    private static final double MAX_DROWNED_CAVES = 0.01;

    private RegionGameTests() {}

    @GameTestGenerator
    public static List<TestFunction> generateRegionTests() {
        List<TestFunction> tests = new ArrayList<>();
        for (Region region : Regions.GENERATED) {
            tests.add(new TestFunction("regions", "region_" + region.name(), GuWorld.MOD_ID + ":empty9x9x9", 1200,
                    0, true, helper -> checkRegion(helper, region)));
        }
        tests.add(new TestFunction("regions", "regions_differ", GuWorld.MOD_ID + ":empty9x9x9", 2400, 0, true,
                RegionGameTests::checkDifferent));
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
            helper.assertTrue(sample.heights[i] >= -64 && sample.heights[i] <= 320,
                    region.name() + " ground at " + sample.getPosition(i) + " is y " + sample.heights[i]);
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

    private static void checkDifferent(GameTestHelper helper) {
        List<Sample> samples = Regions.GENERATED.stream().map(region -> Sample.of(helper, region)).toList();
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
        return counts.entrySet().stream().sorted(Map.Entry.<ResourceLocation, Integer>comparingByValue().reversed())
                .limit(8).map(entry -> entry.getKey().getPath() + " " + 100 * entry.getValue() / total + "%")
                .collect(Collectors.joining(", "));
    }

    private record Sample(Region region, int[] heights, List<Holder<Biome>> biomes) {

        static Sample of(GameTestHelper helper, Region region) {
            RegistryAccess registries = helper.getLevel().registryAccess();
            RegionGenerator generator = readGenerator(helper, region);
            RandomState random = Regions.createRandomState(region.level(), generator.generatorSettings().value(),
                    registries.lookupOrThrow(Registries.NOISE), SEED);
            NoiseSettings noise = generator.generatorSettings().value().noiseSettings();
            GroundHeights ground = new GroundHeights(random.router(), noise.minY(), noise.minY() + noise.height());
            int[] heights = IntStream.range(0, SIDE * SIDE).parallel()
                    .map(i -> ground.sample(getX(region, i), getZ(region, i))).toArray();
            List<Holder<Biome>> biomes = IntStream.range(0, SIDE * SIDE).mapToObj(i -> generator.getBiomeSource()
                    .getNoiseBiome(QuartPos.fromBlock(getX(region, i)), QuartPos.fromBlock(heights[i]),
                            QuartPos.fromBlock(getZ(region, i)), random.sampler())).toList();
            return new Sample(region, heights, biomes);
        }

        String getPosition(int index) {
            return getX(region, index) + ", " + heights[index] + ", " + getZ(region, index);
        }

        private static int getSpacing(Region region) {
            return region.halfSizeChunks() > 0 ? region.halfSizeChunks() * 2 * 16 / SIDE : SPACING;
        }

        private static int getX(Region region, int index) {
            return (index % SIDE - SIDE / 2) * getSpacing(region);
        }

        private static int getZ(Region region, int index) {
            return (index / SIDE - SIDE / 2) * getSpacing(region);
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
