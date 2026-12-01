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
 *   <li>壳：地表深度小于 {@value #SHELL}（约 32 格）处，洞穴与截断都改读地表深度（截断式照移植文件
 *       {@code clamp(10 × (深度 − 0.1), 0, 1)}）；再往下 {@value #SHELL_FADE}（约 16 格）内两种洞穴密度平滑过渡，更深处
 *       按 Tectonic 深度与 {@code min(地表深度, 0.2)} 的较大者算：山芯也按正常洞穴密度挖，代价是山芯里要算洞穴噪声
 *       （原版本就处处算）。</li>
 *   <li>洞口：取 {@code min(洞穴, }{@value #ENTRANCE_SCALE}{@code  × entrances)}，即原版近地表
 *       {@code min(坡面, 5 × entrances)} 的做法（入口再收窄，北原、西漠的陆地窗口就几乎没有洞口）；只在偏移样条给出的
 *       地面高于海平面 {@value #ENTRANCE_ABOVE_SEA} 格的列上、从地表到地表深度 {@value #ENTRANCE_REACH} 或到 Tectonic
 *       深度 {@value #TUNNEL_DEPTH}（偏移地面下约 77 格，取更深者）求值：意面隧道穿过实心山芯，洞口才连得进下面的洞网；贴海平面的低地开口会被含水层灌成小
 *       水坑，留 8 格是因为偏移样条给出的地面比实际平地高几格。</li>
 *   <li>竖井列：二维噪声 {@code cave_entrance}（水平 ×{@value #SHAFT_XZ_SCALE}，不随 y 变；全域分位 p50 0、p75 0.10、
 *       p95 0.24）在 {@value #SHAFT_FROM} → {@value #SHAFT_TO} 之间的列（约 1/4 列部分、1/20 列全开），洞口带以下的洞穴
 *       密度减 {@value #SHAFT_BIAS} 倍：奶酪洞在山体高度上几乎全为正，这些列里洞变大并与下面的洞网连通，不多算噪声；
 *       洞口多少按域给 {@code entrances} 加偏移（{@code Region.Hooks#entranceOffset}，负值多开，正值少开；系数只改深浅不改位置）。</li>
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
    private static final double SHELL_FADE = 0.25;
    private static final double DEPTH_SCALE = 2.0;
    private static final double ENTRANCE_SCALE = 5.0;
    private static final double TUNNEL_DEPTH = 0.6;
    private static final String SHAFT_NOISE = "minecraft:cave_entrance";
    private static final double SHAFT_XZ_SCALE = 2.0;
    private static final double SHAFT_FROM = 0.10;
    private static final double SHAFT_TO = 0.25;
    private static final double SHAFT_BIAS = 0.10;
    private static final double ENTRANCE_REACH = 0.3;
    private static final int ENTRANCE_ABOVE_SEA = 8;
    private static final double BLOCKS_PER_OFFSET = 128.0;
    private static final double OFFSET_ZERO_Y = 128.0;
    private static final double[] RECIPROCAL = {0.5, 0.75, 1.0, 1.5, 2.0, 3.0, 4.0, 5.6, 8.0};

    private SurfaceCaves() {}

    public static BiFunction<String, JsonElement, JsonElement> ofPorted(int seaLevel, double entranceOffset) {
        return (name, function) -> name.equals(CAVES) ? patch(function, seaLevel, entranceOffset) : function;
    }

    private static JsonElement patch(JsonElement caves, int seaLevel, double entranceOffset) {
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
        blend.addProperty("fade", SHELL_FADE);
        blend.addProperty("reach", ENTRANCE_REACH);
        blend.addProperty("raised", (seaLevel + ENTRANCE_ABOVE_SEA + 1 - OFFSET_ZERO_Y) / BLOCKS_PER_OFFSET);
        blend.addProperty("entrance_scale", ENTRANCE_SCALE);
        blend.addProperty("entrance_offset", entranceOffset);
        blend.addProperty("tunnel_depth", TUNNEL_DEPTH);
        blend.add("shafts", getShafts());
        blend.addProperty("shaft_from", SHAFT_FROM);
        blend.addProperty("shaft_to", SHAFT_TO);
        blend.addProperty("shaft_bias", SHAFT_BIAS);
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

    private static JsonObject getShafts() {
        JsonObject noise = new JsonObject();
        noise.addProperty("type", "minecraft:noise");
        noise.addProperty("noise", SHAFT_NOISE);
        noise.addProperty("xz_scale", SHAFT_XZ_SCALE);
        noise.addProperty("y_scale", 0.0);
        JsonObject column = new JsonObject();
        column.addProperty("type", "minecraft:flat_cache");
        column.add("argument", noise);
        return column;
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
