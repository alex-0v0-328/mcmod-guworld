package net.alex.guzhenrenworld.waterways;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * 水系系统的注册、数据包引导与服务端维度生命周期事件入口。
 * <ul>
 *   <li>{@link #onRegister} 在模组总线上注册密度函数类型 {@code guworld:waterways}（{@link WaterwaysDensity#MAP_CODEC}
 *       ）与同名地物 {@link WaterwaysFeature}（数据生成阶段同样触发，以供数据包生成器编码）；服务端维度加载、卸载与停服
 *       事件则转发给{@link WaterwaysRuntime} 管理雕刻器实例。</li>
 *   <li>服务端玩家登录、重生或进入某维度（{@link EntityJoinLevelEvent}），以及玩家动身去某维度之前
 *       （{@link EntityTravelToDimensionEvent}，早于目的地区块加载），都转给 {@link WaterwaysRuntime#prioritize}，让该维度
 *       仍在排队的建图排到队首。</li>
 *   <li>三个 {@code register*} 引导方法由 {@code datagen.DatapackProvider} 调用：将无放置修饰器（每区块固定执行一次）的
 *       水系地物在 {@code RAW_GENERATION} 阶段挂载到传入的四域全量群系名册上。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class WaterwaysRegistration {

    private static final ResourceLocation ID = GuWorld.id(WaterwaysFeature.ID);
    public static final DeferredHolder<Feature<?>, WaterwaysFeature> FEATURE =
            DeferredHolder.create(Registries.FEATURE, ID);
    private static final ResourceKey<ConfiguredFeature<?, ?>> CONFIGURED_FEATURE =
            ResourceKey.create(Registries.CONFIGURED_FEATURE, ID);
    private static final ResourceKey<PlacedFeature> PLACED_FEATURE = ResourceKey.create(Registries.PLACED_FEATURE, ID);
    private static final ResourceKey<BiomeModifier> BIOME_MODIFIER =
            ResourceKey.create(NeoForgeRegistries.Keys.BIOME_MODIFIERS, ID);
    private static final ResourceLocation FLORA_ID = GuWorld.id(WaterwaysFlora.ID);
    private static final DeferredHolder<Feature<?>, WaterwaysFlora> FLORA =
            DeferredHolder.create(Registries.FEATURE, FLORA_ID);
    private static final ResourceKey<ConfiguredFeature<?, ?>> CONFIGURED_FLORA =
            ResourceKey.create(Registries.CONFIGURED_FEATURE, FLORA_ID);
    private static final ResourceKey<PlacedFeature> PLACED_FLORA =
            ResourceKey.create(Registries.PLACED_FEATURE, FLORA_ID);
    private static final ResourceKey<BiomeModifier> FLORA_MODIFIER =
            ResourceKey.create(NeoForgeRegistries.Keys.BIOME_MODIFIERS, FLORA_ID);

    private WaterwaysRegistration() {}

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id(WaterwaysDensity.ID),
                () -> WaterwaysDensity.MAP_CODEC);
        event.register(Registries.FEATURE, ID, WaterwaysFeature::new);
        event.register(Registries.FEATURE, FLORA_ID, WaterwaysFlora::new);
    }

    public static void registerConfiguredFeature(BootstrapContext<ConfiguredFeature<?, ?>> context) {
        context.register(CONFIGURED_FEATURE, new ConfiguredFeature<>(FEATURE.get(), NoneFeatureConfiguration.INSTANCE));
        context.register(CONFIGURED_FLORA, new ConfiguredFeature<>(FLORA.get(), NoneFeatureConfiguration.INSTANCE));
    }

    public static void registerPlacedFeature(BootstrapContext<PlacedFeature> context) {
        HolderGetter<ConfiguredFeature<?, ?>> configuredFeatures = context.lookup(Registries.CONFIGURED_FEATURE);
        context.register(PLACED_FEATURE,
                new PlacedFeature(configuredFeatures.getOrThrow(CONFIGURED_FEATURE), List.of()));
        context.register(PLACED_FLORA,
                new PlacedFeature(configuredFeatures.getOrThrow(CONFIGURED_FLORA), List.of()));
    }

    public static void registerBiomeModifier(BootstrapContext<BiomeModifier> context,
            Collection<ResourceKey<Biome>> biomes) {
        HolderGetter<Biome> lookup = context.lookup(Registries.BIOME);
        HolderSet<Biome> roster = HolderSet.direct(biomes.stream().distinct()
                .sorted(Comparator.comparing(ResourceKey::location)).map(lookup::getOrThrow).toList());
        HolderGetter<PlacedFeature> placed = context.lookup(Registries.PLACED_FEATURE);
        context.register(BIOME_MODIFIER, new BiomeModifiers.AddFeaturesBiomeModifier(roster,
                HolderSet.direct(placed.getOrThrow(PLACED_FEATURE)), GenerationStep.Decoration.RAW_GENERATION));
        context.register(FLORA_MODIFIER, new BiomeModifiers.AddFeaturesBiomeModifier(roster,
                HolderSet.direct(placed.getOrThrow(PLACED_FLORA)), GenerationStep.Decoration.VEGETAL_DECORATION));
    }

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) WaterwaysRuntime.onLevelLoad(level);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) WaterwaysRuntime.onLevelUnload(level);
    }

    @SubscribeEvent
    public static void onPlayerJoinLevel(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof ServerPlayer && event.getLevel() instanceof ServerLevel level) {
            WaterwaysRuntime.prioritize(level);
        }
    }

    @SubscribeEvent
    public static void onPlayerTravel(EntityTravelToDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.getServer() == null) return;
        ServerLevel level = player.getServer().getLevel(event.getDimension());
        if (level != null) WaterwaysRuntime.prioritize(level);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        WaterwaysRuntime.clear();
    }
}
