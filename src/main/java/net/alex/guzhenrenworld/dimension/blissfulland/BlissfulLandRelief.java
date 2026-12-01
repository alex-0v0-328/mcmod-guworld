package net.alex.guzhenrenworld.dimension.blissfulland;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import net.alex.guzhenrenworld.biome.Reshaping;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 福地平原化：在福地 Tectonic 副本（原版群系那一版）的移植函数上改写，压低山地、拉平高台、减少环形山脊，再叠一层
 * 千米尺度的大起伏。
 * <ul>
 *   <li>折叠侵蚀度（{@value Reshaping#EROSION_FOLDED}）按分段样条重映射（{@link #EROSION_FROM} → {@link #EROSION_TO}），
 *       封顶 {@link #EROSION_CAP}：山核（侵蚀 0.04 以下，Tectonic 山峰的尖刺只在 0.125 以下）原样保留成几片低山，山坡带
 *       压进丘陵与平原段，封顶避开 0.875 以上那几档环形山脊。</li>
 *   <li>平原带地貌分区（{@link #REGIONS}：侵蚀 0.425 的弱分区与 0.5–0.825 的分区，Tectonic 高台与谷地的绝对高度）乘
 *       {@link #REGION_RELIEF}。</li>
 *   <li>大陆地形样条（{@value #CONTINENTS}）里侵蚀 {@link #RIDGE_EROSION} 那一档的山脊样条（满图细环形山脊）整体乘
 *       {@link #RIDGE_RELIEF}。</li>
 *   <li>山地遮罩：大起伏噪声低于 {@link #MOUNTAIN_SWELL} 处侵蚀度加至多 {@link #MASK_LIFT}（渐变宽 {@link #MASK_FADE}），
 *       山核只留在噪声最高的几片，不再满图连成山链。</li>
 *   <li>山峰尖刺（{@value #JAGGED}）乘 {@link #JAGGEDNESS}，留下的几片山压成低山。</li>
 *   <li>大起伏：最终地形偏移（{@value #FINAL}）加钩子噪声 {@value #SWELL}（波长约 4 km 与 2 km 两层）折成
 *       0–1 再乘 {@link #SWELL_OFFSET}，只抬不压（海平面附近的平原压下去就成了海），让不同方位高低有别；每 1.0 偏移约
 *       128 格。</li>
 * </ul>
 */

public final class BlissfulLandRelief {

    static final double[] EROSION_FROM = {0.0, 0.04, 0.1, 0.3, 0.6, 1.2};
    static final double[] EROSION_TO = {0.0, 0.04, 0.25, 0.42, 0.6, 0.8};
    static final double EROSION_CAP = 0.8;
    static final double REGION_RELIEF = 0.35;
    static final double RIDGE_RELIEF = 1.0;
    static final double SWELL_OFFSET = 0.08;
    static final double MASK_LIFT = 0.25;
    static final double MOUNTAIN_SWELL = 0.0;
    static final double MASK_FADE = 0.3;
    static final double JAGGEDNESS = 0.6;
    static final double RIDGE_EROSION = 0.375;
    static final String SWELL = "swell";
    static final Map<String, NormalNoise.NoiseParameters> NOISES = Map.of(SWELL,
            new NormalNoise.NoiseParameters(-12, 1.0, 0.5));
    private static final Set<String> REGIONS = Set.of("terrain/tectonic/terrain_spline/offset/regions",
            "terrain/tectonic/terrain_spline/offset/regions_weak");
    private static final String CONTINENTS = "terrain/tectonic/terrain_spline/offset/continents";
    private static final String JAGGED = "terrain/tectonic/terrain_spline/jaggedness/continents";
    private static final String FINAL = "terrain/tectonic/terrain_spline/offset/final";
    private static final String HOOK = "guworld:terrain/hook/";

    private BlissfulLandRelief() {}

    static BiFunction<String, JsonElement, JsonElement> of(BiFunction<String, JsonElement, JsonElement> ported) {
        return (name, function) -> reshape(name, ported.apply(name, function));
    }

    private static JsonElement reshape(String name, JsonElement function) {
        if (name.equals(Reshaping.EROSION_FOLDED)) return getErosion(Reshaping.getOperation("add", function,
                Reshaping.getOperation("mul", MASK_LIFT, getMask())));
        if (name.equals(JAGGED)) return Reshaping.getOperation("mul", JAGGEDNESS, function);
        if (REGIONS.contains(name)) return Reshaping.getOperation("mul", REGION_RELIEF, function);
        if (name.equals(CONTINENTS)) return lowerRidges(function);
        if (name.equals(FINAL)) return Reshaping.getOperation("add", function, Reshaping.getOperation("mul",
                SWELL_OFFSET / 2, Reshaping.getOperation("add", 1.0, getSwell())));
        return function;
    }

    private static JsonElement getErosion(JsonElement erosion) {
        JsonArray points = new JsonArray();
        for (int index = 0; index < EROSION_FROM.length; index++) {
            int before = Math.max(0, index - 1);
            int after = Math.min(EROSION_FROM.length - 1, index + 1);
            JsonObject point = new JsonObject();
            point.addProperty("location", EROSION_FROM[index]);
            point.addProperty("value", EROSION_TO[index]);
            point.addProperty("derivative", (EROSION_TO[after] - EROSION_TO[before])
                    / (EROSION_FROM[after] - EROSION_FROM[before]));
            points.add(point);
        }
        JsonObject spline = new JsonObject();
        spline.add("coordinate", erosion);
        spline.add("points", points);
        JsonObject remap = new JsonObject();
        remap.addProperty("type", "minecraft:spline");
        remap.add("spline", spline);
        return Reshaping.getOperation("min", remap, EROSION_CAP);
    }

    private static JsonElement lowerRidges(JsonElement continents) {
        JsonElement copy = continents.deepCopy();
        lower(copy, false);
        return copy;
    }

    private static void lower(JsonElement element, boolean inside) {
        if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(child -> lower(child, inside));
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        if (inside && object.has("value") && object.get("value").isJsonPrimitive()) {
            object.addProperty("value", object.get("value").getAsDouble() * RIDGE_RELIEF);
            if (object.has("derivative")) {
                object.addProperty("derivative", object.get("derivative").getAsDouble() * RIDGE_RELIEF);
            }
        }
        boolean erosion = object.has("coordinate") && object.get("coordinate").isJsonPrimitive()
                && object.get("coordinate").getAsString().endsWith("erosion_folded");
        for (var entry : object.entrySet()) {
            if (erosion && entry.getKey().equals("points")) {
                for (JsonElement point : entry.getValue().getAsJsonArray()) {
                    boolean ridge = Math.abs(point.getAsJsonObject().get("location").getAsDouble() - RIDGE_EROSION) < 1e-6;
                    lower(point.getAsJsonObject().get("value"), inside || ridge);
                }
            } else if (!entry.getKey().equals("value") || !inside) {
                lower(entry.getValue(), inside);
            } else {
                lower(entry.getValue(), true);
            }
        }
    }

    private static JsonObject getMask() {
        JsonObject clamp = new JsonObject();
        clamp.addProperty("type", "minecraft:clamp");
        clamp.add("input", Reshaping.getOperation("add", MOUNTAIN_SWELL / MASK_FADE,
                Reshaping.getOperation("mul", -1.0 / MASK_FADE, getSwell())));
        clamp.addProperty("min", 0.0);
        clamp.addProperty("max", 1.0);
        return clamp;
    }

    private static JsonObject getSwell() {
        JsonObject noise = new JsonObject();
        noise.addProperty("type", "minecraft:noise");
        noise.addProperty("noise", HOOK + SWELL);
        noise.addProperty("xz_scale", 1.0);
        noise.addProperty("y_scale", 0.0);
        return noise;
    }
}
