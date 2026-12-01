package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.function.BiFunction;

/**
 * 地下湖与大洞厅的移植补丁：只改三个移植函数的参数，不加新密度函数。四域与福地共用，由
 * {@link net.alex.guzhenrenworld.dimension.region.RegionBootstraps} 套在各域的移植补丁里。
 * <ul>
 *   <li>积水度（{@code noise_router/fluid_level_floodedness}）：加一条 y 梯度，y {@value #FLOOD_FROM_Y} 处
 *       +{@value #FLOOD_BIAS}、到 y {@value #FLOOD_TO_Y} 归零。原版含水层在地表 64 格以下按积水度 &gt; 0.4 给洞穴一个
 *       随机水位（每 16×40×16 一格），&gt; 0.8 灌到海平面；原值很少超过 0.4，深处几乎没有湖。</li>
 *   <li>岩浆噪声（{@code noise_router/lava}）乘 {@value #LAVA_SCALE}：水位不高于 y −10 的湖在 |岩浆噪声| &gt; 0.3 时
 *       变成岩浆，原值下深湖多半是岩浆。</li>
 *   <li>巨洞（{@code tectonic/cave/cheese} 里 Terralith 的 {@code megacave} 项）：加一条 y 梯度，y {@value #HALL_FROM_Y}
 *       以上逐渐收掉、到 y {@value #HALL_TO_Y} 加满 {@value #HALL_CAP}：大洞厅留在深处，南疆平地 y 0–40 不再被巨洞掏空。
 *       福地用原版变体，奶酪里没有巨洞项，原样不动。</li>
 * </ul>
 */
public final class UndergroundLakes {

    private static final String FLOODEDNESS = "terrain/minecraft/overworld/noise_router/fluid_level_floodedness";
    private static final String LAVA = "terrain/minecraft/overworld/noise_router/lava";
    private static final String CHEESE = "terrain/tectonic/cave/cheese";
    private static final int FLOOD_FROM_Y = -50;
    private static final int FLOOD_TO_Y = 20;
    private static final double FLOOD_BIAS = 0.25;
    private static final double LAVA_SCALE = 0.5;
    private static final int HALL_FROM_Y = -16;
    private static final int HALL_TO_Y = 24;
    private static final double HALL_CAP = 1.0;

    private UndergroundLakes() {}

    public static BiFunction<String, JsonElement, JsonElement> ofPorted() {
        return (name, function) -> switch (name) {
            case FLOODEDNESS -> getFlooded(function);
            case LAVA -> Reshaping.getOperation("mul", LAVA_SCALE, function);
            case CHEESE -> getHalls(function);
            default -> function;
        };
    }

    private static JsonElement getFlooded(JsonElement function) {
        JsonObject choice = function.deepCopy().getAsJsonObject();
        JsonElement noise = choice.get("when_out_of_range");
        choice.add("when_out_of_range", Reshaping.getOperation("add", noise,
                getGradient(FLOOD_FROM_Y, FLOOD_BIAS, FLOOD_TO_Y, 0.0)));
        return choice;
    }

    private static JsonElement getHalls(JsonElement function) {
        JsonObject clamp = function.deepCopy().getAsJsonObject();
        JsonObject minimum = clamp.getAsJsonObject("input");
        if (minimum.has("argument")) minimum = minimum.getAsJsonObject("argument");
        if (!minimum.get("type").getAsString().equals("minecraft:min")) return function;
        JsonObject megacave = minimum.getAsJsonObject("argument1");
        minimum.add("argument1", Reshaping.getOperation("add", megacave,
                getGradient(HALL_FROM_Y, 0.0, HALL_TO_Y, HALL_CAP)));
        return clamp;
    }

    private static JsonObject getGradient(int fromY, double fromValue, int toY, double toValue) {
        JsonObject gradient = new JsonObject();
        gradient.addProperty("type", "minecraft:y_clamped_gradient");
        gradient.addProperty("from_y", fromY);
        gradient.addProperty("to_y", toY);
        gradient.addProperty("from_value", fromValue);
        gradient.addProperty("to_value", toValue);
        return gradient;
    }
}
