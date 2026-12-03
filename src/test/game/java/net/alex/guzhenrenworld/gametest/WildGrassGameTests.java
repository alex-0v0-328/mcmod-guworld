package net.alex.guzhenrenworld.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.feature.DimensionFilter;
import net.alex.guzhenrenworld.feature.SpiritSpring;
import net.alex.guzhenrenworld.feature.WildGrass;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 野生草（知心草、蓝度草）世界生成运行时检查。每种草的配置地物在半草半石的 15×15 地板上只把两格高草放到草方块上，石地
 * 一株不长；群系修改器把两种草的放置地物挂到原版陆地与六个地表维度全部陆地群系的 {@code VEGETAL_DECORATION} 步，不挂
 * 海洋；按维度放行（{@link DimensionFilter}）：知心草六个地表维度都放，蓝度草中州与狐仙福地各一个放置地物，元泉放五域、
 * 不放狐仙福地（Alex 定）。放置用固定种子的随机源，结果确定。
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WildGrassGameTests {

    private static final BlockPos SITE = new BlockPos(8, 1, 8);
    private static final int FLOOR_RADIUS = 7;
    private static final long PATCH_SEED = 20261118L;

    private WildGrassGameTests() {}

    @GameTestGenerator
    public static List<TestFunction> generatePatchTests() {
        List<TestFunction> tests = new ArrayList<>();
        for (WildGrass grass : List.of(WildGrass.INTIMATE, WildGrass.BLUE_DEGREE)) {
            tests.add(new TestFunction("defaultBatch", "patchgrowsongrassblocksonly_" + grass.name().toLowerCase(),
                    GuWorld.MOD_ID + ":empty17x9x17", Rotation.NONE, 100, 0, true, false, 1, 1, true,
                    helper -> checkPatch(helper, grass)));
        }
        return tests;
    }

    private static void checkPatch(GameTestHelper helper, WildGrass grass) {
        for (int offsetX = -FLOOR_RADIUS; offsetX <= FLOOR_RADIUS; offsetX++) {
            for (int offsetZ = -FLOOR_RADIUS; offsetZ <= FLOOR_RADIUS; offsetZ++) {
                helper.setBlock(SITE.offset(offsetX, 0, offsetZ), offsetX < 0 ? Blocks.STONE : Blocks.GRASS_BLOCK);
            }
        }
        ServerLevel level = helper.getLevel();
        ConfiguredFeature<?, ?> patch = level.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE)
                .getOrThrow(grass.configuredFeature());

        patch.place(level, level.getChunkSource().getGenerator(), RandomSource.create(PATCH_SEED),
                helper.absolutePos(SITE.above()));

        Block block = grass.block();
        int plants = 0;
        for (int offsetX = -FLOOR_RADIUS; offsetX <= FLOOR_RADIUS; offsetX++) {
            for (int offsetZ = -FLOOR_RADIUS; offsetZ <= FLOOR_RADIUS; offsetZ++) {
                BlockPos lower = SITE.offset(offsetX, 1, offsetZ);
                BlockState state = helper.getBlockState(lower);
                if (!state.is(block)) continue;

                plants++;
                helper.assertTrue(offsetX >= 0, "a plant stands on stone at " + lower);
                helper.assertTrue(state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER,
                        "the ground cell holds an upper half at " + lower);
                BlockState upper = helper.getBlockState(lower.above());
                helper.assertTrue(upper.is(block) && upper.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER,
                        "the plant lacks its upper half at " + lower);
            }
        }
        helper.assertTrue(plants > 0, "the patch places no plant on grass");
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void patchesHangOnEveryLandBiome(GameTestHelper helper) {
        Registry<Biome> biomes = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        for (WildGrass grass : WildGrass.values()) {
            helper.assertTrue(hasPatch(biomes.getHolderOrThrow(Biomes.PLAINS), grass), "plains lack " + grass);
            helper.assertFalse(hasPatch(biomes.getHolderOrThrow(Biomes.OCEAN), grass), "the ocean carries " + grass);
            for (ResourceKey<Biome> biome : SpiritSpring.LAND_BIOMES) {
                helper.assertTrue(hasPatch(biomes.getHolderOrThrow(biome), grass),
                        biome.location() + " lacks " + grass);
            }
            for (Region region : Regions.GENERATED) {
                for (ResourceKey<Biome> biome : getLand(biomes, region)) {
                    helper.assertTrue(hasPatch(biomes.getHolderOrThrow(biome), grass),
                            biome.location() + " of " + region.name() + " lacks " + grass);
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void naturalGrowthKeepsToItsDimensions(GameTestHelper helper) {
        Registry<PlacedFeature> features = helper.getLevel().registryAccess()
                .registryOrThrow(Registries.PLACED_FEATURE);
        Set<Region> everywhere = Set.copyOf(Regions.ALL);
        Set<Region> springs = Regions.ALL.stream().filter(region -> region != Regions.BLISSFUL_LAND)
                .collect(Collectors.toSet());
        checkDimensions(helper, features.getOrThrow(WildGrass.INTIMATE.placedFeature()), everywhere, "intimate grass");
        checkDimensions(helper, features.getOrThrow(WildGrass.BLUE_DEGREE.placedFeature()),
                Set.of(Regions.CENTRAL), "blue degree grass");
        checkDimensions(helper, features.getOrThrow(WildGrass.BLUE_DEGREE_BLISSFUL_LAND.placedFeature()),
                Set.of(Regions.BLISSFUL_LAND), "blue degree grass of the blissful land");
        checkDimensions(helper, features.getOrThrow(ResourceKey.create(Registries.PLACED_FEATURE,
                GuWorld.id("spirit_spring"))), springs, "the spirit spring");
        helper.succeed();
    }

    private static void checkDimensions(GameTestHelper helper, PlacedFeature feature, Set<Region> allowed,
            String name) {
        DimensionFilter filter = feature.placement().stream().filter(DimensionFilter.class::isInstance)
                .map(DimensionFilter.class::cast).findFirst().orElse(null);
        helper.assertTrue(filter != null, name + " has no dimension filter");
        for (Region region : Regions.ALL) {
            helper.assertTrue(filter.allows(region.level()) == allowed.contains(region),
                    name + " is wrong about " + region.name());
        }
        helper.assertFalse(filter.allows(net.minecraft.world.level.Level.NETHER), name + " grows in the nether");
    }

    private static List<ResourceKey<Biome>> getLand(Registry<Biome> biomes, Region region) {
        return region.roster().stream().map(id -> ResourceKey.create(Registries.BIOME, id))
                .filter(key -> !biomes.getHolderOrThrow(key).is(BiomeTags.IS_OCEAN)
                        && !biomes.getHolderOrThrow(key).is(BiomeTags.IS_RIVER)
                        && !key.location().getPath().startsWith("cave/")
                        && !key.location().getPath().endsWith("_caves"))
                .toList();
    }

    private static boolean hasPatch(Holder<Biome> biome, WildGrass grass) {
        List<HolderSet<PlacedFeature>> steps = biome.value().getGenerationSettings().features();
        int step = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
        return step < steps.size()
                && steps.get(step).stream().anyMatch(feature -> feature.is(grass.placedFeature()));
    }
}
