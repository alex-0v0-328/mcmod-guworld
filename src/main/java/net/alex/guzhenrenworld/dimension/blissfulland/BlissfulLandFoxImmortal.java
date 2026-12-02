package net.alex.guzhenrenworld.dimension.blissfulland;

import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.SurfaceDimensionTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;

/**
 * 狐仙福地[Fox Immortal Blissful Land]维度的注册键、疆域与维度类型：六转奴道蛊仙的仙窍落地而成，中心立着荡魂山。
 * <ul>
 *   <li>维度与维度层级共用路径 {@code guworld:blissful_land_fox_immortal}；维度类型 {@link #DIMENSION_TYPE}
 *       （{@code guworld:blissful_land}）留给以后的福地共用。</li>
 *   <li>疆域、旋钮与群系名单在 {@code terrain.Regions#BLISSFUL_LAND}：以原点为中心、边长 612 × 2 个区块的正方形（一区块记
 *       4 亩，1224² 区块约 599 万亩），{@link net.alex.guzhenrenworld.dimension.RegionGenerator} 让界外区块整块留空。</li>
 *   <li>荡魂山在原点 ±{@link BlissfulLandSite#REACH_CHUNKS} 区块内自动挑缓地落位（{@link BlissfulLandSite}），见
 *       {@code net.alex.guzhenrenworld.secretrealm.SoulsunderMountain}。</li>
 *   <li>⚠ 维度路径必须与主模组 {@code ModDimensions} 中的同名维度键一致，否则主模组找不到目标维度。</li>
 * </ul>
 */

public final class BlissfulLandFoxImmortal {

    private static final String NAME = "blissful_land_fox_immortal";
    public static final ResourceKey<DimensionType> DIMENSION_TYPE =
            GuWorld.key(Registries.DIMENSION_TYPE, "blissful_land");
    public static final ResourceKey<LevelStem> LEVEL_STEM = GuWorld.key(Registries.LEVEL_STEM, NAME);
    public static final ResourceKey<Level> LEVEL = GuWorld.key(Registries.DIMENSION, NAME);
    public static final String TITLE = "狐仙福地";
    public static final int COLOR = 0xF8ACC4;
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 384;
    private static final boolean RESPAWN_ANCHORS_WORK = false;

    private BlissfulLandFoxImmortal() {}

    public static void registerDimensionType(BootstrapContext<DimensionType> context) {
        context.register(DIMENSION_TYPE, SurfaceDimensionTypes.create(MIN_Y, HEIGHT, RESPAWN_ANCHORS_WORK,
                BuiltinDimensionTypes.OVERWORLD_EFFECTS,
                new DimensionType.MonsterSettings(false, true, UniformInt.of(0, 7), 0)));
    }
}
