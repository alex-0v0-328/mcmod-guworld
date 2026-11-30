package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.alex.guzhenrenworld.GuWorld;
import java.util.function.BiFunction;

/**
 * 移植洞穴的贴地补丁：实际地表下一层壳里的洞穴按实际地表截断，地表另开原版式洞口。四域与福地共用，由
 * {@link net.alex.guzhenrenworld.dimension.region.RegionBootstraps} 套在各域的移植补丁里。
 * <ul>
 *   <li>Tectonic 的洞穴（{@code tectonic/caves}）与其深度截断（{@code __constants/cave/depth_cutoff}）读
 *       {@code tectonic/depth}，即 {@code (128 − y) / 128} 加偏移样条，只认偏移给出的地面：山脊（jaggedness）、沙丘、
 *       Terralith 地形把地面抬高后，洞穴仍停在偏移地面下 13–26 格，山体与台地里整片实心，地表也没有洞口。</li>
 *   <li>地表深度：地形密度 {@code tectonic/base_terrain}（不含洞穴）乘 {@code DEPTH_SCALE / (4 × factor)}。坡面密度是
 *       {@code 4 × factor × 深度} 加上沙丘、粗糙度等，除下来就是按实际地表算的深度，单位同 {@code tectonic/depth}；
 *       山体里这样估出的深度偏小，按 1 倍取时山地窗口洞顶仍离地表 77 格，故乘 {@value #DEPTH_SCALE}（实测洞顶贴到地表）。
 *       {@code factor} 照 {@code sloped_cheese} 取大陆或岛屿那支（两支都已列缓存），倒数用 {@link #RECIPROCAL} 各点
 *       连成的样条近似（{@code factor} 在 0.6–5.6 之间），外套 {@code flat_cache}。</li>
 *   <li>壳：地表深度小于 {@value #SHELL} 处，洞穴与截断都改读地表深度（截断式照移植文件
 *       {@code clamp(10 × (深度 − 0.1), 0, 1)}）；更深处原样用 Tectonic 的洞穴。只多算这层壳：山体芯部的截断仍为 0，
 *       原版 {@code mul} 遇 0 不算第二项，洞穴噪声照旧跳过，不必为整块山体算洞穴。代价是山体里洞穴止于壳底。</li>
 *   <li>洞口：取 {@code min(洞穴, }{@value #ENTRANCE_SCALE}{@code  × entrances)}，即原版近地表
 *       {@code min(坡面, 5 × entrances)} 的做法（入口再收窄，北原、西漠的陆地窗口就几乎没有洞口）；只在地表深度 0 到
 *       {@value #ENTRANCE_REACH} 之间、且偏移样条给出的地面高于海平面 {@value #ENTRANCE_ABOVE_SEA} 格的列上求值：贴海
 *       平面的低地开口会被含水层灌成小水坑，留 8 格是因为偏移样条给出的地面比实际平地高几格。</li>
 *   <li>补丁把移植洞穴整个换成 {@link SurfaceCaveBlend}，内层（奶酪、意面、柱子）原样取自移植文件；
 *       {@code __constants/cave/depth_cutoff} 不再被引用，可达性裁剪后不再注册。</li>
 *   <li>不加雕刻器（四域全群系不雕洞穴，见 Wiki《Gu World 维护说明》），只改密度函数。</li>
 * </ul>
 */

public final class SurfaceCaves {

    static final String CAVES = "terrain/tectonic/caves";
    private static final String DEPTH = "guworld:terrain/tectonic/depth";
    private static final String BASE_TERRAIN = "guworld:terrain/tectonic/base_terrain";
    private static final String OFFSET = "guworld:terrain/tectonic/terrain_spline/offset/final";
    private static final String SELECTOR = "guworld:terrain/tectonic/continent_selector";
    private static final String CONTINENT_FACTOR = "guworld:terrain/tectonic/terrain_spline/factor/continents";
    private static final String ISLAND_FACTOR = "guworld:terrain/tectonic/terrain_spline/factor/islands";
    private static final String ENTRANCES = "minecraft:overworld/caves/entrances";
    private static final double SHELL = 0.5;
    private static final double DEPTH_SCALE = 2.0;
    private static final double ENTRANCE_SCALE = 5.0;
    private static final double ENTRANCE_REACH = 0.3;
    private static final int ENTRANCE_ABOVE_SEA = 8;
    private static final double BLOCKS_PER_OFFSET = 128.0;
    private static final double OFFSET_ZERO_Y = 128.0;
    private static final double[] RECIPROCAL = {0.5, 0.75, 1.0, 1.5, 2.0, 3.0, 4.0, 5.6, 8.0};

    private SurfaceCaves() {}

    public static BiFunction<String, JsonElement, JsonElement> ofPorted(int seaLevel) {
        return (name, function) -> name.equals(CAVES) ? patch(function, seaLevel) : function;
    }

    private static JsonElement patch(JsonElement caves, int seaLevel) {
        JsonElement inner = caves.getAsJsonObject().getAsJsonObject("argument2").getAsJsonObject("argument2")
                .getAsJsonObject("argument2").get("argument2");
        JsonObject blend = new JsonObject();
        blend.addProperty("type", GuWorld.id(SurfaceCaveBlend.ID).toString());
        blend.add("surface_depth", getSurfaceDepth());
        blend.addProperty("depth", DEPTH);
        blend.add("inner", inner);
        blend.addProperty("entrances", ENTRANCES);
        blend.addProperty("offset", OFFSET);
        blend.addProperty("shell", SHELL);
        blend.addProperty("reach", ENTRANCE_REACH);
        blend.addProperty("raised", (seaLevel + ENTRANCE_ABOVE_SEA + 1 - OFFSET_ZERO_Y) / BLOCKS_PER_OFFSET);
        blend.addProperty("entrance_scale", ENTRANCE_SCALE);
        return blend;
    }

    private static JsonObject getRange(JsonElement input, double min, double max, JsonElement inside,
            JsonElement outside) {
        JsonObject range = new JsonObject();
        range.addProperty("type", "minecraft:range_choice");
        range.add("input", input);
        range.addProperty("min_inclusive", min);
        range.addProperty("max_exclusive", max);
        range.add("when_in_range", inside);
        range.add("when_out_of_range", outside);
        return range;
    }

    private static JsonObject getSurfaceDepth() {
        JsonObject factor = getRange(new JsonPrimitive(SELECTOR), 0.9, 1.1, new JsonPrimitive(CONTINENT_FACTOR),
                new JsonPrimitive(ISLAND_FACTOR));
        JsonArray points = new JsonArray();
        for (double value : RECIPROCAL) {
            JsonObject point = new JsonObject();
            point.addProperty("location", value);
            point.addProperty("value", DEPTH_SCALE / (4 * value));
            point.addProperty("derivative", -DEPTH_SCALE / (4 * value * value));
            points.add(point);
        }
        JsonObject spline = new JsonObject();
        spline.add("coordinate", factor);
        spline.add("points", points);
        JsonObject reciprocal = new JsonObject();
        reciprocal.addProperty("type", "minecraft:spline");
        reciprocal.add("spline", spline);
        JsonObject column = new JsonObject();
        column.addProperty("type", "minecraft:flat_cache");
        column.add("argument", reciprocal);
        JsonObject depth = new JsonObject();
        depth.addProperty("type", "minecraft:cache_once");
        depth.add("argument", Reshaping.getOperation("mul", new JsonPrimitive(BASE_TERRAIN), column));
        return depth;
    }
}
