package net.alex.guzhenrenworld.terrain;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 六个地表维度的地形取值总表（中州、四域、狐仙福地）与接线入口：每域一段，旋钮在前、群系名单在后，增删群系改一行即可。
 * <ul>
 *   <li>名单逐行一个群系 ID（{@code guworld:} 是移植的 Terralith 群系与自制群系，{@code minecraft:} 是原版）；可选的 ID
 *       见 {@code src/ported/resources/data/guworld/worldgen/biome/} 与 {@code src/ported/biome_names.json}。名单只管
 *       四域与福地；中州照用整张 Terralith 表、只调旋钮（主世界没有边界，不能渐变）。</li>
 *   <li>五域的方向性（Alex 定：中州内陆平原，南疆山川连绵大江大河，东海越东海越多陆地越为岛，北原越北山越连绵越有雪，
 *       西漠越西越高越东沙漠越多）靠 {@link Region#withRamp} 的渐变加噪声倍率：倍率调小，该噪声的随机起伏让位给渐变
 *       （x 西 → 东，z 北 → 南）。</li>
 *   <li>{@link #createRandomState} 由 {@code mixin.ChunkMapMixin} 在原版建维度区块管理器时调用：先用
 *       {@link TerrainFunctions.Wiring} 把噪声路由里的旋钮换成本维度的常量（{@link #getWired}，每个维度一份新的噪声设置，
 *       六个维度共用的那份不动），再以世界种子异或 {@link Region#salt} 建 {@code RandomState}；结构放置仍用原世界种子
 *       （原版另传）；Mixin 随后把气候取样器换成按点记忆的版本（{@link ColumnMemo#getSampler}）。表外的维度原样建
 *       （宝黄天、下界、末地与别的模组维度）。</li>
 *   <li>Tectonic 的两处改动：雪线上抬 {@link #SNOW_LINE_LIFT} 格（{@code mixin.BiomeMixin} 与
 *       {@code mixin.FrozenTemperatureMixin}），群系拿不到维度，所以同 Tectonic 全局生效；海底神殿下沉
 *       {@link #MONUMENT_SINK} 格只限移植地形（{@link #isPorted}：生成器的噪声设置是 {@code guworld:terrain}），
 *       由 {@code mixin.OceanMonumentMixin} 设线程局部的 {@link #SINKING}、{@code mixin.StructurePieceMixin} 读。</li>
 *   <li>⚠ 维度名（{@link Region#name}）与主模组 {@code ModDimensions} 的维度键路径一致，改名两仓齐改。</li>
 * </ul>
 */

public final class Regions {

    public static final int SNOW_LINE_LIFT = 128;
    public static final int MONUMENT_SINK = 30;
    public static final int MONUMENT_FLOOR = 39;
    public static final ThreadLocal<Boolean> SINKING = ThreadLocal.withInitial(() -> false);
    private static final ResourceKey<NoiseGeneratorSettings> TERRAIN =
            ResourceKey.create(Registries.NOISE_SETTINGS, ResourceLocation.fromNamespaceAndPath("guworld", "terrain"));
    public static final double REGION_BORDER = 8192.0;
    public static final Region CENTRAL = Region.central()
            .withKnob("ocean_offset", -0.1)
            .withKnob("vertical_scale", 0.6)
            .withNoise("erosion", 0.25, 0.5, 0.75)
            .withNoise("temperature", 0.25, 0.6, 0.0);

    //region Southern Border [南疆]

    public static final Region SOUTHERN_BORDER = Region.of("southern_border", "南疆", List.of(
                    "guworld:haze_mountain",
                    "guworld:cloud_forest",
                    "guworld:emerald_peaks",
                    "guworld:jungle_mountains",
                    "guworld:painted_mountains",
                    "guworld:granite_cliffs",
                    "guworld:alpine_highlands",
                    "guworld:yosemite_cliffs",
                    "guworld:stony_spires",
                    "guworld:highlands",
                    "guworld:forested_highlands",
                    "guworld:tropical_jungle",
                    "guworld:rocky_jungle",
                    "guworld:sakura_grove",
                    "guworld:orchid_swamp",
                    "guworld:bamboo_sea",
                    "minecraft:plains",
                    "minecraft:river",
                    "minecraft:lush_caves",
                    "minecraft:dripstone_caves"))
            .withKnob("ocean_offset", -0.1)
            .withNoise("erosion", 0.25, 0.6, -0.2)
            .withNoise("ridge", 0.15, 0.55, 0.0)
            .withNoise("vegetation", 0.25, 0.3)
            .withFill(List.of("guworld:jungle_mountains", "guworld:haze_mountain", "guworld:cloud_forest",
                    "guworld:stony_spires", "guworld:forested_highlands", "guworld:tropical_jungle",
                    "guworld:rocky_jungle", "guworld:painted_mountains", "minecraft:plains"))
            .withBorder(REGION_BORDER);

    //endregion

    //region Western Desert [西漠]

    public static final Region WESTERN_DESERT = Region.of("western_desert", "西漠", List.of(
                    "guworld:ancient_sands",
                    "guworld:desert_canyon",
                    "guworld:desert_oasis",
                    "guworld:red_oasis",
                    "guworld:desert_spires",
                    "guworld:gravel_desert",
                    "guworld:sandstone_valley",
                    "guworld:arid_highlands",
                    "guworld:white_mesa",
                    "guworld:bryce_canyon",
                    "guworld:hot_shrubland",
                    "guworld:brushland",
                    "guworld:steppe",
                    "guworld:cold_shrubland",
                    "guworld:rocky_mountains",
                    "guworld:scarlet_mountains",
                    "guworld:snowy_badlands",
                    "minecraft:desert",
                    "minecraft:badlands",
                    "minecraft:eroded_badlands",
                    "minecraft:dripstone_caves"))
            .withNoise("temperature", 0.25, 0.4, 0.0)
            .withNoise("erosion", 0.25, 0.6, 0.0)
            .withNoise("ridge", 0.25, 1.6, 0.0)
            .withNoise("vegetation", 0.25, -0.4)
            .withFill(List.of("minecraft:desert", "guworld:ancient_sands", "guworld:gravel_desert",
                    "guworld:cold_shrubland", "guworld:steppe"))
            .withBorder(REGION_BORDER)
            .withRamp("ocean_offset", Region.Axis.X, 0.3, -0.1)
            .withRamp("vertical_scale", Region.Axis.X, 1.4, 0.8)
            .withRamp("erosion", Region.Axis.X, -0.5, 0.45)
            .withRamp("temperature", Region.Axis.X, -0.6, 1.2);

    //endregion

    //region Eastern Sea [东海]

    public static final Region EASTERN_SEA = Region.of("eastern_sea", "东海", List.of(
                    "minecraft:warm_ocean",
                    "minecraft:lukewarm_ocean",
                    "minecraft:ocean",
                    "minecraft:deep_ocean",
                    "guworld:deep_warm_ocean",
                    "minecraft:beach",
                    "minecraft:stony_shore",
                    "guworld:gravel_beach",
                    "minecraft:jungle",
                    "guworld:tropical_jungle",
                    "guworld:rocky_jungle",
                    "minecraft:bamboo_jungle",
                    "minecraft:forest",
                    "minecraft:plains",
                    "minecraft:mangrove_swamp",
                    "guworld:mirage_isles",
                    "guworld:volcanic_peaks",
                    "guworld:volcanic_crater",
                    "guworld:basalt_cliffs",
                    "guworld:white_cliffs",
                    "minecraft:river",
                    "minecraft:lush_caves"))
            .withKnob("vertical_scale", 0.9)
            .withNoise("temperature", 0.25, 0.3)
            .withBorder(REGION_BORDER)
            .withRamp("ocean_offset", Region.Axis.X, -0.7, -1.3)
            .withRamp("island", Region.Axis.X, 0.0, 0.25);

    //endregion

    //region Northern Plains [北原]

    public static final Region NORTHERN_PLAINS = Region.of("northern_plains", "北原", List.of(
                    "guworld:steppe",
                    "guworld:cold_shrubland",
                    "guworld:wintry_lowlands",
                    "guworld:wintry_forest",
                    "guworld:siberian_taiga",
                    "guworld:birch_taiga",
                    "guworld:shield",
                    "guworld:snowy_shield",
                    "guworld:ice_marsh",
                    "guworld:frozen_cliffs",
                    "guworld:glacial_chasm",
                    "guworld:alpine_highlands",
                    "guworld:siberian_grove",
                    "minecraft:plains",
                    "minecraft:snowy_plains",
                    "minecraft:snowy_taiga",
                    "minecraft:frozen_river",
                    "guworld:cave/frostfire_caves",
                    "minecraft:dripstone_caves"))
            .withKnob("ocean_offset", -0.1)
            .withNoise("temperature", 0.25, 0.3, 0.0)
            .withNoise("erosion", 0.25, 0.25, 0.0)
            .withBorder(REGION_BORDER)
            .withRamp("vertical_scale", Region.Axis.Z, 0.9, 0.6)
            .withRamp("erosion", Region.Axis.Z, 0.05, 0.75)
            .withRamp("temperature", Region.Axis.Z, -1.2, 0.1)
            .withRamp("vegetation", Region.Axis.Z, 0.2, -0.4);

    //endregion

    //region Fox Immortal Blissful Land [狐仙福地]

    public static final Region BLISSFUL_LAND = Region.of("blissful_land_fox_immortal", "狐仙福地", List.of(
                    "minecraft:plains",
                    "minecraft:sunflower_plains",
                    "minecraft:meadow",
                    "minecraft:forest",
                    "minecraft:flower_forest",
                    "minecraft:birch_forest",
                    "minecraft:old_growth_birch_forest",
                    "minecraft:dark_forest",
                    "minecraft:cherry_grove",
                    "minecraft:taiga",
                    "minecraft:old_growth_pine_taiga",
                    "minecraft:old_growth_spruce_taiga",
                    "minecraft:windswept_hills",
                    "minecraft:swamp",
                    "minecraft:river",
                    "minecraft:lush_caves",
                    "minecraft:dripstone_caves"))
            .withKnob("ocean_offset", -0.1)
            .withKnob("vertical_scale", 0.8)
            .withNoise("vegetation", 0.25, -0.2)
            .withFill(List.of("minecraft:plains", "minecraft:sunflower_plains", "minecraft:meadow"))
            .withBounds(612, List.of("guworld:soulsunder_mountain"));

    //endregion

    public static final List<Region> ALL = List.of(CENTRAL, SOUTHERN_BORDER, WESTERN_DESERT, EASTERN_SEA,
            NORTHERN_PLAINS, BLISSFUL_LAND);
    public static final List<Region> GENERATED = ALL.subList(1, ALL.size());
    private static final Map<ResourceKey<Level>, Region> BY_LEVEL = ALL.stream()
            .collect(Collectors.toUnmodifiableMap(Region::level, Function.identity()));

    private Regions() {}

    public static boolean isPorted(ChunkGenerator generator) {
        return generator instanceof NoiseBasedChunkGenerator noise && noise.generatorSettings().is(TERRAIN);
    }

    public static Region of(ResourceKey<Level> level) {
        return BY_LEVEL.get(level);
    }

    public static RandomState createRandomState(ResourceKey<Level> level, NoiseGeneratorSettings settings,
            HolderGetter<NormalNoise.NoiseParameters> noises, long seed) {
        Region region = of(level);
        if (region == null) return RandomState.create(settings, noises, seed);
        return RandomState.create(getWired(settings, region), noises, seed ^ region.salt());
    }

    @SuppressWarnings("deprecation")
    public static NoiseGeneratorSettings getWired(NoiseGeneratorSettings settings, Region region) {
        return new NoiseGeneratorSettings(settings.noiseSettings(), settings.defaultBlock(), settings.defaultFluid(),
                settings.noiseRouter().mapAll(new TerrainFunctions.Wiring(region, null)), settings.surfaceRule(),
                settings.spawnTarget(), settings.seaLevel(), settings.disableMobGeneration(),
                settings.aquifersEnabled(), settings.oreVeinsEnabled(), settings.useLegacyRandomSource());
    }
}
