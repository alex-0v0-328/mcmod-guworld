package net.alex.guzhenrenworld.dimension.southernborder;

import com.google.gson.JsonElement;
import net.alex.guzhenrenworld.biome.CanyonPatches;
import net.alex.guzhenrenworld.biome.ColumnCaches;
import net.alex.guzhenrenworld.biome.ErosionFilter;
import net.alex.guzhenrenworld.biome.InsideCaches;
import net.alex.guzhenrenworld.biome.OffsetPatches;
import net.alex.guzhenrenworld.biome.Ports;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.alex.guzhenrenworld.dimension.region.RegionBootstraps;
import net.minecraft.world.level.levelgen.DensityFunctions;

/**
 * 南疆维度的地形参数配置，定制本域的 Tectonic 主世界噪声路由副本。
 * <ul>
 *   <li>基于 {@link Ports} 移植并烘焙默认配置的 Tectonic 路由，除冲沟外不改写底层密度函数，通过 {@link #HOOKS} 向
 *       {@link RegionBootstraps#registerDensityFunctions} 提供 {@link #OCEAN_OFFSET}、{@link #VERTICAL_SCALE} 并关闭沙
 *       丘（{@code dunes = 0}）。</li>
 *   <li>高度上下限取维度底与顶（{@link Region#MIN_Y}、{@link Region#TOP_Y}），三项高开销 Tectonic 特性开关由
 *       {@link RegionBootstraps} 统一关闭，水平列函数由 {@link ColumnCaches} 自动套上列缓存。</li>
 *   <li>山地带经 {@link ErosionFilter#ofPorted} 在 {@code terrain/tectonic/depth} 上加冲沟，强度 {@link #GULLY_STRENGTH}。</li>
 *   <li>峡谷（{@link CanyonPatches}，{@link #CANYONS}）：原地面 y 100 → 120 起，沿噪声零线切出谷底约 y 78 的窄谷，接在冲沟
 *       之前（谷壁上也有冲沟）；大河由水系自己找进谷里。</li>
 * </ul>
 */

public final class SouthernBorderTerrain {

    private static final double OCEAN_OFFSET = -0.1;
    private static final double VERTICAL_SCALE = 1.125;
    private static final double GULLY_STRENGTH = 0.2;
    private static final CanyonPatches.Settings CANYONS = new CanyonPatches.Settings(0.008, 0.016, 0.0015, 0.026,
            78.0, 6.0, 100.0, 120.0, 150.0);
    public static final Region.Hooks HOOKS = new Region.Hooks(noises -> DensityFunctions.constant(OCEAN_OFFSET),
            VERTICAL_SCALE, 0.0, ErosionFilter.ofPorted(GULLY_STRENGTH, SouthernBorderTerrain::getReshaped),
            CanyonPatches.NOISES);

    private static JsonElement getReshaped(String name, JsonElement function) {
        if (!name.equals(OffsetPatches.FINAL)) return function;
        return InsideCaches.apply(function, offset -> CanyonPatches.apply(offset, CANYONS));
    }

    private SouthernBorderTerrain() {}
}
