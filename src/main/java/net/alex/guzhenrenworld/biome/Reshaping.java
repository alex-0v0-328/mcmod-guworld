package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 各域注册地形密度函数前改写移植 JSON 的公共辅助类。提供两个常被各域重塑的移植函数路径常量：{@link #TEMPERATURE}（同时
 * 被Terralith 多噪声群系表、Tectonic 地貌分区与沙丘读取）与 {@link #EROSION_FOLDED}（Tectonic 折叠侵蚀度，决定地形样条
 * 走势与Terralith 群系表读取的侵蚀度），并通过 {@link #getOperation} 构造原版二元算术节点（如 {@code add}、{@code mul}
 * 、{@code min}）。
 * <p>{@link #fillValleys} 关掉 Tectonic 的海平面河谷（河全交给水系）：坐标为大陆山脊 {@code ridges} /
 * {@code ridges_folded} 的样条里，|位置| ≤ {@value #VALLEY} 的河谷点改取同侧最近的外侧点（多为 0.07–0.1，个别 0.15–0.175）
 * 的值、导数置 0；群系参数、熔岩隧道、山脊风化与沙丘的同坐标样条不动（不是河谷）。四域与狐仙福地都经
 * {@code RegionBootstraps} 的移植补丁调用。</p>
 */

public final class Reshaping {

    public static final String TEMPERATURE = "terrain/minecraft/overworld/temperature";
    public static final String EROSION_FOLDED = "terrain/tectonic/noise/continent/erosion_folded";

    public static final double VALLEY = 0.03;
    private static final Set<String> RIDGES = Set.of("guworld:terrain/tectonic/noise/continent/ridges",
            "guworld:terrain/tectonic/noise/continent/ridges_folded");
    private static final List<String> KEPT = List.of("biome_parameter/", "lava_tunnel/", "mountain_ridges/",
            "region/diamond/dune/");

    private Reshaping() {}

    public static JsonElement fillValleys(String name, JsonElement function) {
        if (KEPT.stream().anyMatch(name::contains)) return function;
        JsonElement copy = function.deepCopy();
        fill(copy);
        return copy;
    }

    private static void fill(JsonElement element) {
        if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(Reshaping::fill);
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        object.entrySet().forEach(entry -> fill(entry.getValue()));
        if (!object.has("points") || !object.has("coordinate") || !object.get("coordinate").isJsonPrimitive()
                || !RIDGES.contains(object.get("coordinate").getAsString())) {
            return;
        }
        JsonArray points = object.getAsJsonArray("points");
        List<JsonObject> outer = new ArrayList<>();
        for (JsonElement point : points) {
            if (Math.abs(getLocation(point)) > VALLEY) outer.add(point.getAsJsonObject());
        }
        if (outer.isEmpty()) return;
        for (JsonElement point : points) {
            double location = getLocation(point);
            if (Math.abs(location) > VALLEY) continue;
            JsonObject nearest = outer.stream().min(Comparator.comparingDouble((JsonObject other) ->
                    Math.abs(getLocation(other) - location) + (Math.signum(getLocation(other)) == Math.signum(location)
                            || location == 0 ? 0 : 10))).orElseThrow();
            point.getAsJsonObject().add("value", nearest.get("value").deepCopy());
            point.getAsJsonObject().addProperty("derivative", 0.0);
        }
    }

    private static double getLocation(JsonElement point) {
        return point.getAsJsonObject().get("location").getAsDouble();
    }

    public static JsonObject getOperation(String type, double first, JsonElement second) {
        return getOperation(type, new JsonPrimitive(first), second);
    }

    public static JsonObject getOperation(String type, JsonElement first, double second) {
        return getOperation(type, first, new JsonPrimitive(second));
    }

    public static JsonObject getOperation(String type, JsonElement first, JsonElement second) {
        JsonObject operation = new JsonObject();
        operation.addProperty("type", "minecraft:" + type);
        operation.add("argument1", first);
        operation.add("argument2", second);
        return operation;
    }
}
