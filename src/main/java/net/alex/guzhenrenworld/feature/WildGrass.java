package net.alex.guzhenrenworld.feature;

import java.util.Arrays;
import java.util.List;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.GuzhenrenBlocks;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.data.worldgen.placement.PlacementUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.RandomPatchConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.SimpleBlockConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import net.minecraft.world.level.levelgen.placement.InSquarePlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.RarityFilter;
import net.neoforged.neoforge.common.world.BiomeModifier;
import net.neoforged.neoforge.common.world.BiomeModifiers;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * 野生草的世界生成配置：一行一个放置地物（草、频率、生成维度），注册键、群系标签与数据包引导入口。
 * <ul>
 *   <li>生成维度与频率（Alex 定）：知心草在五域与狐仙福地（六个地表维度），平均每 120 区块 1 丛；蓝度草只在中州（每 120
 *       区块 1 丛）与狐仙福地（每 8 区块 1 丛，两行共用一个配置地物）；由 {@link DimensionFilter} 按维度放行，群系标签
 *       {@link #BIOMES} 共用（{@code datagen.BiomeTagsProvider}：原版陆地名单 + 六个地表维度的陆地群系）。</li>
 *   <li>直接复用原版 {@code random_patch} 与 {@code simple_block} 地物类型：每次尝试在下方为草方块且自身为空气的位置放置
 *       主模组的两格高草，上方无空间容纳上半格时自动放弃；沙漠、雪原等没有草方块处长不出。</li>
 *   <li>每 120 区块 1 丛与 {@link #TRIES}、{@link #XZ_SPREAD}、{@link #Y_SPREAD} 对齐农夫乐事野生胡萝卜的生成密度；一个
 *       群系修改器把全部放置地物挂在 {@code VEGETAL_DECORATION} 阶段，由 {@code datagen.DatapackProvider} 调用三个引导方法
 *       写出。</li>
 * </ul>
 */

public enum WildGrass {

    INTIMATE("intimate_grass", "intimate_grass", GuzhenrenBlocks.INTIMATE_GRASS, 120, Regions.ALL),
    BLUE_DEGREE("blue_degree_grass", "blue_degree_grass", GuzhenrenBlocks.BLUE_DEGREE_GRASS, 120,
            List.of(Regions.CENTRAL)),
    BLUE_DEGREE_BLISSFUL_LAND("blue_degree_grass_blissful_land", "blue_degree_grass",
            GuzhenrenBlocks.BLUE_DEGREE_GRASS, 8, List.of(Regions.BLISSFUL_LAND));

    public static final TagKey<Biome> BIOMES = TagKey.create(Registries.BIOME, GuWorld.id("wild_grass_generates"));
    private static final ResourceKey<BiomeModifier> BIOME_MODIFIER =
            ResourceKey.create(NeoForgeRegistries.Keys.BIOME_MODIFIERS, GuWorld.id("wild_grass"));
    private static final int TRIES = 64;
    private static final int XZ_SPREAD = 6;
    private static final int Y_SPREAD = 3;

    private final ResourceKey<ConfiguredFeature<?, ?>> configuredFeature;
    private final ResourceKey<PlacedFeature> placedFeature;
    private final DeferredHolder<Block, Block> block;
    private final int rarity;
    private final List<Region> regions;

    WildGrass(String name, String patch, DeferredHolder<Block, Block> block, int rarity, List<Region> regions) {
        this.configuredFeature = ResourceKey.create(Registries.CONFIGURED_FEATURE, GuWorld.id(patch));
        this.placedFeature = ResourceKey.create(Registries.PLACED_FEATURE, GuWorld.id(name));
        this.block = block;
        this.rarity = rarity;
        this.regions = regions;
    }

    public ResourceKey<ConfiguredFeature<?, ?>> configuredFeature() {
        return configuredFeature;
    }

    public ResourceKey<PlacedFeature> placedFeature() {
        return placedFeature;
    }

    public Block block() {
        return block.get();
    }

    public List<Region> regions() {
        return regions;
    }

    public static void registerConfiguredFeatures(BootstrapContext<ConfiguredFeature<?, ?>> context) {
        BlockPredicate onGrass = BlockPredicate.allOf(BlockPredicate.ONLY_IN_AIR_PREDICATE,
                BlockPredicate.matchesBlocks(Direction.DOWN.getNormal(), Blocks.GRASS_BLOCK));
        for (WildGrass grass : List.of(INTIMATE, BLUE_DEGREE)) {
            context.register(grass.configuredFeature, new ConfiguredFeature<>(Feature.RANDOM_PATCH,
                    new RandomPatchConfiguration(TRIES, XZ_SPREAD, Y_SPREAD, PlacementUtils.filtered(
                            Feature.SIMPLE_BLOCK,
                            new SimpleBlockConfiguration(BlockStateProvider.simple(grass.block())), onGrass))));
        }
    }

    public static void registerPlacedFeatures(BootstrapContext<PlacedFeature> context) {
        HolderGetter<ConfiguredFeature<?, ?>> configuredFeatures = context.lookup(Registries.CONFIGURED_FEATURE);
        for (WildGrass grass : values()) {
            context.register(grass.placedFeature, new PlacedFeature(
                    configuredFeatures.getOrThrow(grass.configuredFeature),
                    List.of(DimensionFilter.of(grass.regions), RarityFilter.onAverageOnceEvery(grass.rarity),
                            InSquarePlacement.spread(), PlacementUtils.HEIGHTMAP, BiomeFilter.biome())));
        }
    }

    public static void registerBiomeModifier(BootstrapContext<BiomeModifier> context) {
        HolderGetter<PlacedFeature> placedFeatures = context.lookup(Registries.PLACED_FEATURE);
        context.register(BIOME_MODIFIER, new BiomeModifiers.AddFeaturesBiomeModifier(
                context.lookup(Registries.BIOME).getOrThrow(BIOMES),
                HolderSet.direct(Arrays.stream(values()).map(grass -> placedFeatures.getOrThrow(grass.placedFeature))
                        .toList()),
                GenerationStep.Decoration.VEGETAL_DECORATION));
    }
}
