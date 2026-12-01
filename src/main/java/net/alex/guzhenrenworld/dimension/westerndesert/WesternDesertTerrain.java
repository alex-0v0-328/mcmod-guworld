package net.alex.guzhenrenworld.dimension.westerndesert;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.HashMap;
import java.util.Map;
import net.alex.guzhenrenworld.biome.CanyonPatches;
import net.alex.guzhenrenworld.biome.ColumnCaches;
import net.alex.guzhenrenworld.biome.ErosionFilter;
import net.alex.guzhenrenworld.biome.InsideCaches;
import net.alex.guzhenrenworld.biome.OffsetPatches;
import net.alex.guzhenrenworld.biome.Ports;
import net.alex.guzhenrenworld.biome.Reshaping;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 西漠维度的地形参数配置，定制本域的 Tectonic 主世界噪声路由副本。
 * <ul>
 *   <li>基于 Tectonic 与 Terralith 共存时的移植路由（{@link Ports#registerDensityFunctions}），除填充 {@link #HOOKS} 地
 *       形钩子外，还通过 {@link #getReshaped} 重塑温度、折叠侵蚀度、大陆地形样条与最终地形高度。</li>
 *   <li>温度函数（{@value Reshaping#TEMPERATURE}）在原有噪声基础上整体上移 {@link #TEMPERATURE_OFFSET}，使多噪声群系
 *       表、Tectonic 地貌分区与沙丘均采样到干热区间。</li>
 *   <li>折叠侵蚀度（{@value Reshaping#EROSION_FOLDED}）在低于尖柱带阈值（{@link #SPIRE_EROSION}）时先乘以
 *       {@link #EROSION_SCALE} 再加上 {@link #EROSION_OFFSET} 并以 {@link #EROSION_CAP} 封顶，从而收窄山地与丘陵带、展
 *       宽平原带且不溢入尖柱区间；达到 {@link #SPIRE_EROSION} 及以上的区间保持原值，使沙漠石柱占比与原 Tectonic 一致。
 *       </li>
 *   <li>沙丘（移植差异）：Tectonic 原版的沙丘项是 {@code max(0, 沙丘分布 × 沙丘形状)}，移植把形状
 *       （{@value #DUNE_SHAPE}，取值 −0.2…0.2）换成了开关钩子 {@code dunes}，开启时整片沙丘带密度加到最多 6，抬出顶面
 *       约 y 200–218、四周百余格直壁的平板台；补丁在 {@value #SLOPED_CHEESE} 中把钩子改回 {@code dunes × 沙丘形状}，开关
 *       语义不变，沙丘带恢复为起伏沙丘；沙丘形状只随水平坐标变化，补丁给它套上列缓存（{@code flat_cache} 内
 *       {@code cache_2d}），否则地形密度逐方块读取时会重算整条移位噪声。</li>
 *   <li>台地缘：上述拉伸把大片平沙带推到折叠侵蚀度 0.8–0.98，那里的大陆地形样条（{@value #CONTINENTS}）在
 *       {@value #MESA_EROSION} 处按山脊值分级抬出成圈的高台，台缘近乎直壁且多落在砂岩谷等非恶地群系下；补丁把
 *       该级样条换成 {@link #MESA_SLOPED}（各级落差不变，台缘的山脊值跨度放宽到约 2–3 倍）。恶地三型与石林峡谷的直壁
 *       来自 Tectonic 热区分区（{@code region/spade}、{@code region/club}），不经过此处，原样保留。</li>
 *   <li>盆地与高地：最终地形高度（{@value OffsetPatches#FINAL}）在平沙带（折叠侵蚀度 {@link #BASIN_EROSION_FROM} →
 *       {@link #BASIN_EROSION_TO} 渐入）叠加低频噪声（钩子噪声 {@value #BASIN}，约 2 km 波长两层）经样条得到的偏移，
 *       盆地最多低约 13 格、高地最多高约 23 格；下压不会把按地形偏移估算的地表压到 y {@value #BASIN_FLOOR_Y} 以下（实际
 *       地面常比估算低 5–10 格，留出余量使盆地底不低于 y 55）。</li>
 *   <li>微起伏：同一高度上再叠加钩子噪声 {@value #MICRO} 的 0…+{@value #MICRO_BLOCKS} 格隆起（约 40 格波长，只抬不挖），
 *       只在折叠侵蚀度达到平地带后出现。</li>
 *   <li>开启沙丘开关（{@link #DUNES}），使 Tectonic 在钻石地貌区的平坦干热格生成沙丘；重塑后的函数与其余水平列函数均由
 *       {@link ColumnCaches} 自动套上列缓存。</li>
 *   <li>峡谷（{@link CanyonPatches}，{@link #CANYONS}）：高地（原地面 y 95 → 110 起）沿噪声零线切出谷底约 y 80 的窄谷，沙底
 *       干谷由水系干沟规则照旧。</li>
 *   <li>冲沟（{@link ErosionFilter#ofPorted}）关闭（{@link #GULLY_STRENGTH} = 0）：滤镜只看地形偏移的坡度，沙丘不经偏移
 *       而不受影响，开启时反而让平沙抖动 1 格；沙丘修复后山地带（约 5%）开启的效果未测。</li>
 * </ul>
 */

public final class WesternDesertTerrain {

    private static final double TEMPERATURE_OFFSET = 0.6;
    private static final double EROSION_SCALE = 1.45;
    private static final double EROSION_OFFSET = 0.06;
    private static final double EROSION_CAP = 0.98;
    private static final double SPIRE_EROSION = 1.0;
    private static final double SPIRE_EROSION_TOP = 1.0E6;
    private static final String SLOPED_CHEESE = "terrain/tectonic/sloped_cheese";
    private static final String DUNES_HOOK = "guworld:terrain/hook/dunes";
    private static final String DUNE_SHAPE = "guworld:terrain/tectonic/region/diamond/dune/final";
    private static final String DUNE_SHAPE_NAME = "terrain/tectonic/region/diamond/dune/final";
    private static final String CONTINENTS = "terrain/tectonic/terrain_spline/offset/continents";
    private static final String RIDGES = "guworld:terrain/tectonic/noise/continent/ridges";
    private static final double MESA_EROSION = 0.9;
    private static final double[] MESA_SLOPED = {-0.75, 1.2, 0.0, -0.6, 0.75, -1.0, -0.42, 0.75, 0.0, -0.3, 0.45,
            -2.0, -0.2, 0.375, 0.0, -0.1, 0.03, 0.0, -0.07, 0.0125, 0.0, 0.0, -0.15, 0.0, 0.07, 0.0125, 0.0, 0.09, 0.03,
            0.0, 0.2, 0.4, 0.0, 0.3, 0.45, 2.0, 0.43, 0.8, 0.0, 0.55, 0.8, 1.0, 0.7, 1.1, 0.0};
    private static final String BASIN = "basin";
    private static final NormalNoise.NoiseParameters BASIN_NOISE = new NormalNoise.NoiseParameters(-11, 1.0, 1.0);
    private static final double[] BASIN_SPLINE = {-0.6, -0.10, -0.2, 0.0, 0.2, 0.0, 0.6, 0.18};
    private static final double BASIN_EROSION_FROM = 0.30;
    private static final double BASIN_EROSION_TO = 0.425;
    private static final int BASIN_FLOOR_Y = 64;
    private static final double DEPTH_GRADIENT_TOP = 17.0;
    private static final double DEPTH_GRADIENT_BOTTOM_Y = -2048.0;
    private static final String MICRO = "micro_relief";
    private static final NormalNoise.NoiseParameters MICRO_NOISE = new NormalNoise.NoiseParameters(-6, 1.0, 1.0);
    private static final double MICRO_XZ_SCALE = 1.5;
    private static final double MICRO_BLOCKS = 2.5;
    private static final double MICRO_EROSION_FROM = 0.45;
    private static final double MICRO_EROSION_TO = 0.55;
    private static final double OCEAN_OFFSET = -0.1;
    private static final double VERTICAL_SCALE = 0.65;
    private static final double DUNES = 1.0;
    private static final double GULLY_STRENGTH = 0.0;
    public static final Region.Hooks HOOKS = new Region.Hooks(noises -> DensityFunctions.constant(OCEAN_OFFSET),
            VERTICAL_SCALE, DUNES, ErosionFilter.ofPorted(GULLY_STRENGTH, WesternDesertTerrain::getReshaped),
            getNoises());
    private static final CanyonPatches.Settings CANYONS = new CanyonPatches.Settings(0.008, 0.016, 0.0015, 0.026,
            80.0, 4.0, 95.0, 110.0, 150.0);

    private static Map<String, NormalNoise.NoiseParameters> getNoises() {
        Map<String, NormalNoise.NoiseParameters> noises = new HashMap<>(CanyonPatches.NOISES);
        noises.put(BASIN, BASIN_NOISE);
        noises.put(MICRO, MICRO_NOISE);
        return Map.copyOf(noises);
    }

    private WesternDesertTerrain() {}

    private static JsonElement getReshaped(String name, JsonElement function) {
        if (name.equals(Reshaping.TEMPERATURE)) return Reshaping.getOperation("add", TEMPERATURE_OFFSET, function);
        if (name.equals(Reshaping.EROSION_FOLDED)) {
            JsonElement stretched = Reshaping.getOperation("add", EROSION_OFFSET,
                    Reshaping.getOperation("mul", EROSION_SCALE, function));
            JsonObject spires = new JsonObject();
            spires.addProperty("type", "minecraft:range_choice");
            spires.add("input", function);
            spires.addProperty("min_inclusive", SPIRE_EROSION);
            spires.addProperty("max_exclusive", SPIRE_EROSION_TOP);
            spires.add("when_in_range", function);
            spires.add("when_out_of_range", Reshaping.getOperation("min", stretched, EROSION_CAP));
            return spires;
        }
        if (name.equals(SLOPED_CHEESE)) return getShapedDunes(function);
        if (name.equals(DUNE_SHAPE_NAME)) return getColumnCached(function);
        if (name.equals(CONTINENTS)) return InsideCaches.apply(function, WesternDesertTerrain::getSloped);
        if (name.equals(OffsetPatches.FINAL))
            return InsideCaches.apply(function, offset -> CanyonPatches.apply(getRaised(offset), CANYONS));
        return function;
    }

    //region Dunes and mesa edges [沙丘与台地缘]
    private static JsonElement getShapedDunes(JsonElement function) {
        if (function.isJsonPrimitive() && function.getAsString().equals(DUNES_HOOK))
            return Reshaping.getOperation("mul", function, new JsonPrimitive(DUNE_SHAPE));
        if (function.isJsonArray()) {
            JsonArray shaped = new JsonArray();
            function.getAsJsonArray().forEach(element -> shaped.add(getShapedDunes(element)));
            return shaped;
        }
        if (!function.isJsonObject()) return function;
        JsonObject shaped = new JsonObject();
        function.getAsJsonObject().entrySet().forEach(entry -> shaped.add(entry.getKey(),
                getShapedDunes(entry.getValue())));
        return shaped;
    }

    private static JsonElement getColumnCached(JsonElement function) {
        JsonObject column = new JsonObject();
        column.addProperty("type", "minecraft:cache_2d");
        column.add("argument", function);
        JsonObject grid = new JsonObject();
        grid.addProperty("type", "minecraft:flat_cache");
        grid.add("argument", column);
        return grid;
    }

    private static JsonElement getSloped(JsonElement continents) {
        JsonObject sloped = continents.getAsJsonObject().deepCopy();
        replaceMesas(sloped.getAsJsonObject("spline"));
        return sloped;
    }

    private static void replaceMesas(JsonObject spline) {
        for (JsonElement element : spline.getAsJsonArray("points")) {
            JsonObject point = element.getAsJsonObject();
            if (!point.get("value").isJsonObject()) continue;
            JsonObject value = point.getAsJsonObject("value");
            if (value.get("coordinate").getAsString().equals(RIDGES)
                    && point.get("location").getAsDouble() == MESA_EROSION) {
                JsonObject[] points = new JsonObject[MESA_SLOPED.length / 3];
                for (int i = 0; i < points.length; i++)
                    points[i] = OffsetPatches.getPoint(MESA_SLOPED[i * 3], MESA_SLOPED[i * 3 + 1],
                            MESA_SLOPED[i * 3 + 2]);
                point.add("value", OffsetPatches.getNested(value.get("coordinate"), points));
            } else {
                replaceMesas(value);
            }
        }
    }
    //endregion

    //region Basins and micro relief [盆地与微起伏]
    private static JsonElement getRaised(JsonElement offset) {
        JsonObject[] points = new JsonObject[BASIN_SPLINE.length / 2];
        for (int i = 0; i < points.length; i++)
            points[i] = OffsetPatches.getPoint(BASIN_SPLINE[i * 2], BASIN_SPLINE[i * 2 + 1], 0.0);
        JsonElement shift = Reshaping.getOperation("mul", OffsetPatches.getSpline(
                OffsetPatches.getHookNoise(BASIN, 1.0), points),
                OffsetPatches.getErosionRamp(BASIN_EROSION_FROM, BASIN_EROSION_TO));
        double floor = (BASIN_FLOOR_Y - DEPTH_GRADIENT_BOTTOM_Y) / OffsetPatches.BLOCKS_PER_OFFSET - DEPTH_GRADIENT_TOP;
        JsonElement basins = Reshaping.getOperation("max", Reshaping.getOperation("add", offset, shift),
                Reshaping.getOperation("min", offset.deepCopy(), floor));
        return Reshaping.getOperation("add", basins, OffsetPatches.getMicroRelief(MICRO, MICRO_XZ_SCALE, MICRO_BLOCKS,
                MICRO_EROSION_FROM, MICRO_EROSION_TO));
    }
    //endregion
}
