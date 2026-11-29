package net.alex.guzhenrenworld.dimension.blissfulland;

import java.util.Comparator;
import java.util.List;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.world.BiomeModifier;
import net.neoforged.neoforge.common.world.BiomeModifiers;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * 福地的代码注册入口：注册区块生成器类型 {@code guworld:bounded_noise}（{@link BoundedNoiseGenerator#CODEC}）、密度函数
 * 类型 {@code guworld:blissful_shape}（{@link BlissfulLandShape#MAP_CODEC}）与湖岸的两个地物（{@link BlissfulLandShore}），
 * 并给数据生成提供湖岸地物的配置、放置与群系修改器（挂福地全部群系）。
 * <ul>
 *   <li>⚠ 生成器类型 ID 写进维度层级 JSON 与存档的维度设置；改名后福地读不回来。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class BlissfulLandRegistration {

    private static final ResourceLocation GROUND_ID = GuWorld.id(BlissfulLandShore.GROUND_ID);
    private static final ResourceLocation FLORA_ID = GuWorld.id(BlissfulLandShore.FLORA_ID);
    private static final DeferredHolder<Feature<?>, BlissfulLandShore> GROUND =
            DeferredHolder.create(Registries.FEATURE, GROUND_ID);
    private static final DeferredHolder<Feature<?>, BlissfulLandShore> FLORA =
            DeferredHolder.create(Registries.FEATURE, FLORA_ID);

    private BlissfulLandRegistration() {}

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.CHUNK_GENERATOR, GuWorld.id(BoundedNoiseGenerator.ID),
                () -> BoundedNoiseGenerator.CODEC);
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id(BlissfulLandShape.ID),
                () -> BlissfulLandShape.MAP_CODEC);
        event.register(Registries.FEATURE, GROUND_ID, () -> new BlissfulLandShore(BlissfulLandShore.Kind.GROUND));
        event.register(Registries.FEATURE, FLORA_ID, () -> new BlissfulLandShore(BlissfulLandShore.Kind.FLORA));
    }

    public static void registerConfiguredFeatures(BootstrapContext<ConfiguredFeature<?, ?>> context) {
        context.register(ResourceKey.create(Registries.CONFIGURED_FEATURE, GROUND_ID),
                new ConfiguredFeature<>(GROUND.get(), NoneFeatureConfiguration.INSTANCE));
        context.register(ResourceKey.create(Registries.CONFIGURED_FEATURE, FLORA_ID),
                new ConfiguredFeature<>(FLORA.get(), NoneFeatureConfiguration.INSTANCE));
    }

    public static void registerPlacedFeatures(BootstrapContext<PlacedFeature> context) {
        HolderGetter<ConfiguredFeature<?, ?>> configured = context.lookup(Registries.CONFIGURED_FEATURE);
        for (ResourceLocation id : List.of(GROUND_ID, FLORA_ID)) {
            context.register(ResourceKey.create(Registries.PLACED_FEATURE, id), new PlacedFeature(
                    configured.getOrThrow(ResourceKey.create(Registries.CONFIGURED_FEATURE, id)), List.of()));
        }
    }

    public static void registerBiomeModifiers(BootstrapContext<BiomeModifier> context) {
        HolderGetter<Biome> lookup = context.lookup(Registries.BIOME);
        HolderSet<Biome> roster = HolderSet.direct(BlissfulLandBiomes.ROSTER.stream().distinct()
                .sorted(Comparator.comparing(ResourceKey::location)).map(lookup::getOrThrow).toList());
        HolderGetter<PlacedFeature> placed = context.lookup(Registries.PLACED_FEATURE);
        context.register(ResourceKey.create(NeoForgeRegistries.Keys.BIOME_MODIFIERS, GROUND_ID),
                new BiomeModifiers.AddFeaturesBiomeModifier(roster, HolderSet.direct(placed.getOrThrow(
                        ResourceKey.create(Registries.PLACED_FEATURE, GROUND_ID))),
                        GenerationStep.Decoration.RAW_GENERATION));
        context.register(ResourceKey.create(NeoForgeRegistries.Keys.BIOME_MODIFIERS, FLORA_ID),
                new BiomeModifiers.AddFeaturesBiomeModifier(roster, HolderSet.direct(placed.getOrThrow(
                        ResourceKey.create(Registries.PLACED_FEATURE, FLORA_ID))),
                        GenerationStep.Decoration.VEGETAL_DECORATION));
    }
}
