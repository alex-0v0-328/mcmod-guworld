package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * 各域在移植 Tectonic 地形高度（{@value #FINAL}，即 {@code depth} 读取的最终地形偏移）上叠加高度改动时共用的 JSON 构造
 * 辅助类。
 * <ul>
 *   <li>地形偏移每 1.0 对应 {@value #BLOCKS_PER_OFFSET} 格高度（{@code depth} 的 Y 梯度为每 128 格 1.0）；叠加在
 *       {@value #FINAL} 上的改动不再乘以域的竖直缩放。</li>
 *   <li>{@link #getSpline} 构造三次样条密度函数（{@link #getPoint} 为样条点，点值可为数值或嵌套样条），
 *       {@link #getHookNoise} 引用域钩子噪声（{@code guworld:terrain/hook/<名>}，注册时改写为本域前缀），
 *       {@link #getErosionRamp} 构造按折叠侵蚀度从 0 升到 1 的门控。</li>
 *   <li>{@link #getMicroRelief} 生成只在平地带（侵蚀度门控）出现的小幅地面隆起（只抬不挖，避免把低地压到海平面或
 *       盆地底线以下），单位为格。</li>
 * </ul>
 */

public final class OffsetPatches {

    public static final String FINAL = "terrain/tectonic/terrain_spline/offset/final";
    public static final double BLOCKS_PER_OFFSET = 128.0;
    private static final String EROSION_FOLDED_ID = "guworld:terrain/tectonic/noise/continent/erosion_folded";
    private static final String HOOK_ID = "guworld:terrain/hook/";

    private OffsetPatches() {}

    public static JsonObject getSpline(JsonElement coordinate, JsonObject... points) {
        JsonObject spline = new JsonObject();
        spline.addProperty("type", "minecraft:spline");
        spline.add("spline", getNested(coordinate, points));
        return spline;
    }

    public static JsonObject getNested(JsonElement coordinate, JsonObject... points) {
        JsonObject spline = new JsonObject();
        spline.add("coordinate", coordinate);
        JsonArray list = new JsonArray();
        for (JsonObject point : points) list.add(point);
        spline.add("points", list);
        return spline;
    }

    public static JsonObject getPoint(double location, double value, double derivative) {
        return getPoint(location, new JsonPrimitive(value), derivative);
    }

    public static JsonObject getPoint(double location, JsonElement value, double derivative) {
        JsonObject point = new JsonObject();
        point.addProperty("location", location);
        point.add("value", value);
        point.addProperty("derivative", derivative);
        return point;
    }

    public static JsonObject getHookNoise(String hook, double xzScale) {
        JsonObject noise = new JsonObject();
        noise.addProperty("type", "minecraft:noise");
        noise.addProperty("noise", HOOK_ID + hook);
        noise.addProperty("xz_scale", xzScale);
        noise.addProperty("y_scale", 0.0);
        return noise;
    }

    public static JsonObject getErosionRamp(double from, double to) {
        return getSpline(new JsonPrimitive(EROSION_FOLDED_ID), getPoint(from, 0.0, 0.0), getPoint(to, 1.0, 0.0));
    }

    public static JsonObject getMicroRelief(String hook, double xzScale, double blocks, double from, double to) {
        return Reshaping.getOperation("mul", blocks / BLOCKS_PER_OFFSET, Reshaping.getOperation("mul",
                Reshaping.getOperation("max", getHookNoise(hook, xzScale), 0.0), getErosionRamp(from, to)));
    }
}
