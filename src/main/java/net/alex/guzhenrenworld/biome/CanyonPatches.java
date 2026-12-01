package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Map;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 噪声峡谷：在最终地形偏移（{@value OffsetPatches#FINAL}）上沿一张低频噪声的零线切出贯穿山地带的窄谷，只降不升；水系规划
 * 读最终密度，大河会自己找进谷里，地形不依赖规划。南疆与西漠用（{@link Settings} 各给一份）。
 * <ul>
 *   <li>峡谷线：钩子噪声 {@value #LINE}（波长约 {@value #LINE_WAVELENGTH} 格）先按两张扭曲噪声（{@value #WARP_X}、
 *       {@value #WARP_Z}，波长约 512 格）错开至多 {@link Settings#warp()} 格，取 |n| 近零的窄带。</li>
 *   <li>截面：|n| 不到 {@link Settings#floor()} 为谷底，到 {@link Settings#edge()} 升回原地面，半深处（|n| 在
 *       {@link Settings#terrace()} 附近）留一级阶地；三次样条导数 0，壁陡。</li>
 *   <li>谷底高 {@link Settings#bottom()}（格）加 {@value #DIP} 噪声 ±{@link Settings#dip()} 格；门控：原地面从
 *       {@link Settings#gateFrom()} 到 {@link Settings#gateTo()} 格渐入，平原与低谷里下切为 0。</li>
 *   <li>下切 = 门控 × 截面 × max(0, 原偏移 − 谷底偏移)，偏移每 1.0 合 {@value OffsetPatches#BLOCKS_PER_OFFSET} 格，
 *       地表 y ≈ 128 × (1 + offset)；原偏移包一层 {@code flat_cache}，按值去重后每列只算一次。</li>
 * </ul>
 */

public final class CanyonPatches {

    public static final String LINE = "canyon";
    public static final String WARP_X = "canyon_warp_x";
    public static final String WARP_Z = "canyon_warp_z";
    public static final String DIP = "canyon_dip";
    static final int LINE_WAVELENGTH = 2048;
    public static final Map<String, NormalNoise.NoiseParameters> NOISES = Map.of(
            LINE, new NormalNoise.NoiseParameters(-11, 1.0, 0.25),
            WARP_X, new NormalNoise.NoiseParameters(-9, 1.0),
            WARP_Z, new NormalNoise.NoiseParameters(-9, 1.0),
            DIP, new NormalNoise.NoiseParameters(-10, 1.0));

    private CanyonPatches() {}

    public static JsonElement apply(JsonElement offset, Settings settings) {
        JsonObject cached = new JsonObject();
        cached.addProperty("type", "minecraft:flat_cache");
        cached.add("argument", offset);
        JsonObject gate = OffsetPatches.getSpline(cached,
                OffsetPatches.getPoint(toOffset(settings.gateFrom()), 0.0, 0.0),
                OffsetPatches.getPoint(toOffset(settings.gateTo()), 1.0, 0.0));
        JsonObject profile = OffsetPatches.getSpline(getDistance(settings),
                OffsetPatches.getPoint(settings.floor(), 1.0, 0.0),
                OffsetPatches.getPoint(settings.terrace() - settings.ledge(), 0.5, 0.0),
                OffsetPatches.getPoint(settings.terrace() + settings.ledge(), 0.5, 0.0),
                OffsetPatches.getPoint(settings.edge(), 0.0, 0.0));
        JsonElement bottom = Reshaping.getOperation("add", toOffset(settings.bottom()), Reshaping.getOperation("mul",
                settings.dip() / OffsetPatches.BLOCKS_PER_OFFSET, OffsetPatches.getHookNoise(DIP, 1.0)));
        JsonElement depth = Reshaping.getOperation("max", 0.0,
                Reshaping.getOperation("add", cached, Reshaping.getOperation("mul", -1.0, bottom)));
        JsonElement cut = Reshaping.getOperation("mul", Reshaping.getOperation("mul", gate, profile), depth);
        return Reshaping.getOperation("add", cached, Reshaping.getOperation("mul", -1.0, cut));
    }

    private static JsonObject getDistance(Settings settings) {
        JsonObject line = new JsonObject();
        line.addProperty("type", "minecraft:shifted_noise");
        line.addProperty("noise", "guworld:terrain/hook/" + LINE);
        line.addProperty("xz_scale", 1.0);
        line.addProperty("y_scale", 0.0);
        line.add("shift_x", Reshaping.getOperation("mul", settings.warp(), OffsetPatches.getHookNoise(WARP_X, 1.0)));
        line.add("shift_y", new JsonPrimitive(0.0));
        line.add("shift_z", Reshaping.getOperation("mul", settings.warp(), OffsetPatches.getHookNoise(WARP_Z, 1.0)));
        JsonObject distance = new JsonObject();
        distance.addProperty("type", "minecraft:abs");
        distance.add("argument", line);
        return distance;
    }

    private static double toOffset(double y) {
        return y / OffsetPatches.BLOCKS_PER_OFFSET - 1;
    }

    /**
     * 一个域的峡谷参数：截面三处 |n| 阈值与阶地半宽，谷底高与起伏（格），门控起止高（格），扭曲幅度（格）。
     */
    public record Settings(double floor, double terrace, double ledge, double edge, double bottom, double dip,
            double gateFrom, double gateTo, double warp) {}
}
