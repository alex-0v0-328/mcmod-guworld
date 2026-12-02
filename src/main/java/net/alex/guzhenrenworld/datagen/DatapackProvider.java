package net.alex.guzhenrenworld.datagen;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.SurfaceDimensionTypes;
import net.alex.guzhenrenworld.dimension.TreasureYellowHeaven;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.feature.BambooSea;
import net.alex.guzhenrenworld.feature.IntimateGrass;
import net.alex.guzhenrenworld.feature.SpiritSpring;
import net.alex.guzhenrenworld.feature.SpiritSpringRegistration;
import net.alex.guzhenrenworld.secretrealm.SoulsunderMountain;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistrySetBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.PackOutput;
import net.neoforged.neoforge.common.data.DatapackBuiltinEntriesProvider;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * 本模组手写的数据包内置注册表条目的唯一生成器；移植地形（Terralith + Tectonic）不经这里，由
 * {@code tools/port_terrain.py} 直接写进 {@code src/ported/resources}。
 * <ul>
 *   <li>汇总注册宝黄天的维度类型、群系与维度层级（{@link TreasureYellowHeaven}），四域与狐仙福地的维度类型
 *       （{@link SurfaceDimensionTypes#REGION}、{@link BlissfulLandFoxImmortal}；两者的维度 JSON 由 {@link RegionDimensions}
 *       写），自制群系竹海（{@link BambooSea}），元泉配置地物、放置地物（{@link SpiritSpring}）与群系修改器
 *       （{@link SpiritSpringRegistration}），野生知心草地物与群系修改器（{@link IntimateGrass}），以及荡魂山的结构与缓地放置
 *       的结构集（{@link SoulsunderMountain}）。</li>
 *   <li>下游群系标签生成器必须读取本实例的 {@link #getRegistryProvider()}，才能解析本次运行新生成的群系键。</li>
 *   <li>⚠ {@link DatapackBuiltinEntriesProvider} 的任务名称固定，单次数据生成只能注册一个实例；新增数据包注册表必须并
 *       入 {@link #BUILDER}。</li>
 * </ul>
 */

public class DatapackProvider extends DatapackBuiltinEntriesProvider {

    private static final RegistrySetBuilder BUILDER = new RegistrySetBuilder()
            .add(Registries.DIMENSION_TYPE, context -> {
                TreasureYellowHeaven.registerDimensionType(context);
                SurfaceDimensionTypes.registerRegion(context);
                BlissfulLandFoxImmortal.registerDimensionType(context);
            })
            .add(Registries.BIOME, context -> {
                TreasureYellowHeaven.registerBiome(context);
                BambooSea.registerBiome(context);
            })
            .add(Registries.LEVEL_STEM, TreasureYellowHeaven::registerLevelStem)
            .add(Registries.CONFIGURED_FEATURE, context -> {
                SpiritSpring.registerConfiguredFeature(context);
                IntimateGrass.registerConfiguredFeature(context);
            })
            .add(Registries.PLACED_FEATURE, context -> {
                SpiritSpring.registerPlacedFeature(context);
                IntimateGrass.registerPlacedFeature(context);
                BambooSea.registerPlacedFeature(context);
            })
            .add(Registries.STRUCTURE, SoulsunderMountain::registerStructure)
            .add(Registries.STRUCTURE_SET, SoulsunderMountain::registerStructureSet)
            .add(NeoForgeRegistries.Keys.BIOME_MODIFIERS, context -> {
                SpiritSpringRegistration.registerBiomeModifier(context);
                IntimateGrass.registerBiomeModifier(context);
            });

    public DatapackProvider(PackOutput packOutput, CompletableFuture<HolderLookup.Provider> lookupProvider) {
        super(packOutput, lookupProvider, BUILDER, Set.of(GuWorld.MOD_ID));
    }
}
