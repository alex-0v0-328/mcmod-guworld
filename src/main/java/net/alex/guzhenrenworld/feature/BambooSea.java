package net.alex.guzhenrenworld.feature;

import java.util.ArrayList;
import java.util.List;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.data.worldgen.biome.OverworldBiomes;
import net.minecraft.data.worldgen.features.VegetationFeatures;
import net.minecraft.data.worldgen.placement.PlacementUtils;
import net.minecraft.data.worldgen.placement.VegetationPlacements;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import net.minecraft.world.level.levelgen.placement.InSquarePlacement;
import net.minecraft.world.level.levelgen.placement.NoiseBasedCountPlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * 南疆自制群系竹海（{@code guworld:bamboo_sea}）：照原版竹林，竹丛上限由 160 降到 {@link #BAMBOO_COUNT}，留出通行空地；
 * 刷怪按实体自身分类重排（原版竹林把豹猫放在怪物类，挤占敌对上限且加载器报警）；
 * 也是新创群系扩展口的样例（群系在此注册，群系表一行在 {@code datagen.BiomeTable#EXTRA_ROWS}，南疆名单一行在
 * {@code terrain.Regions}）。
 */

public final class BambooSea {

    public static final ResourceKey<Biome> BIOME = GuWorld.key(Registries.BIOME, "bamboo_sea");
    private static final ResourceKey<PlacedFeature> BAMBOO =
            GuWorld.key(Registries.PLACED_FEATURE, "bamboo_sea/bamboo");
    private static final int BAMBOO_COUNT = 60;
    private static final double BAMBOO_NOISE_SCALE = 80.0;
    private static final double BAMBOO_NOISE_OFFSET = 0.3;

    private BambooSea() {}

    public static void registerPlacedFeature(BootstrapContext<PlacedFeature> context) {
        HolderGetter<ConfiguredFeature<?, ?>> configured = context.lookup(Registries.CONFIGURED_FEATURE);
        context.register(BAMBOO, new PlacedFeature(configured.getOrThrow(VegetationFeatures.BAMBOO_SOME_PODZOL),
                List.of(NoiseBasedCountPlacement.of(BAMBOO_COUNT, BAMBOO_NOISE_SCALE, BAMBOO_NOISE_OFFSET),
                        InSquarePlacement.spread(), PlacementUtils.HEIGHTMAP_WORLD_SURFACE, BiomeFilter.biome())));
    }

    public static void registerBiome(BootstrapContext<Biome> context) {
        HolderGetter<PlacedFeature> placed = context.lookup(Registries.PLACED_FEATURE);
        Biome template = OverworldBiomes.bambooJungle(placed, context.lookup(Registries.CONFIGURED_CARVER));
        Holder<PlacedFeature> thinned = placed.getOrThrow(BAMBOO);
        BiomeGenerationSettings.PlainBuilder generation = new BiomeGenerationSettings.PlainBuilder();
        template.getGenerationSettings().getCarvingStages().forEach(step -> template.getGenerationSettings()
                .getCarvers(step).forEach(carver -> generation.addCarver(step, carver)));
        List<HolderSet<PlacedFeature>> steps = template.getGenerationSettings().features();
        for (int step = 0; step < steps.size(); step++) {
            List<Holder<PlacedFeature>> holders = new ArrayList<>();
            steps.get(step).forEach(holder -> holders.add(holder.is(VegetationPlacements.BAMBOO) ? thinned : holder));
            for (Holder<PlacedFeature> holder : holders) generation.addFeature(step, holder);
        }
        Biome.ClimateSettings climate = template.getModifiedClimateSettings();
        context.register(BIOME, new Biome.BiomeBuilder().hasPrecipitation(climate.hasPrecipitation())
                .temperature(climate.temperature()).temperatureAdjustment(climate.temperatureModifier())
                .downfall(climate.downfall()).specialEffects(template.getModifiedSpecialEffects())
                .mobSpawnSettings(getSpawnsByCategory(template.getMobSettings()))
                .generationSettings(generation.build()).build());
    }

    private static MobSpawnSettings getSpawnsByCategory(MobSpawnSettings template) {
        MobSpawnSettings.Builder builder = new MobSpawnSettings.Builder()
                .creatureGenerationProbability(template.getCreatureProbability());
        for (MobCategory category : MobCategory.values()) {
            for (MobSpawnSettings.SpawnerData spawner : template.getMobs(category).unwrap()) {
                builder.addSpawn(spawner.type.getCategory(), spawner);
                MobSpawnSettings.MobSpawnCost cost = template.getMobSpawnCost(spawner.type);
                if (cost != null) builder.addMobCharge(spawner.type, cost.charge(), cost.energyBudget());
            }
        }
        return builder.build();
    }
}
