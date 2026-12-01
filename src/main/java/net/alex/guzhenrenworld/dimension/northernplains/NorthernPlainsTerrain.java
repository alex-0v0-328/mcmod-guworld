package net.alex.guzhenrenworld.dimension.northernplains;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Map;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.biome.ColumnCaches;
import net.alex.guzhenrenworld.biome.ErosionFilter;
import net.alex.guzhenrenworld.biome.InsideCaches;
import net.alex.guzhenrenworld.biome.OffsetPatches;
import net.alex.guzhenrenworld.biome.Ports;
import net.alex.guzhenrenworld.biome.Reshaping;
import net.alex.guzhenrenworld.biome.ZGradient;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 北原维度的地形参数配置，定制本域的 Tectonic 主世界噪声路由副本。
 * <ul>
 *   <li>基于 Tectonic 与 Terralith 共存时的移植路由（{@link Ports#registerDensityFunctions}），除填充 {@link #HOOKS} 地
 *       形钩子外，还通过 {@link #getReshaped} 重塑温度与折叠侵蚀度两个底层密度函数。</li>
 *   <li>折叠侵蚀度（{@value Reshaping#EROSION_FOLDED}，值越低地势越陡峭）先乘以 {@link #EROSION_SCALE} 再加上
 *       {@link #EROSION_OFFSET}，将山地带收窄到过零线附近并略微展宽丘陵带，最后以 {@link #EROSION_CAP} 封顶以防大面积落
 *       入冰川裂谷或触发尖柱地形。</li>
 *   <li>温度函数（{@value Reshaping#TEMPERATURE}）将原有噪声缩放 {@link #TEMPERATURE_SCALE} 后叠加沿 Z 轴变化的
 *       {@link ZGradient}，使 Z ≤ {@code -}{@link #GRADIENT_EDGE}（北侧）基准温度为 {@link #NORTH_TEMPERATURE}、Z ≥
 *       {@link #GRADIENT_EDGE}（南侧）基准温度为 {@link #SOUTH_TEMPERATURE}。</li>
 *   <li>平原带地貌分区（{@link #REGIONS}：侵蚀度 0.425 处的弱分区与 0.5–0.8 处的分区，即 Tectonic 高台、谷地与缓丘的
 *       绝对高度）在缓存内整体乘以 {@link #REGION_RELIEF}，缓丘幅度常量（{@value #ROLLING_HILLS}）改为
 *       {@link #ROLLING_HILLS_AMPLITUDE}；大陆地形样条（{@value #CONTINENTS}）内陆三档（{@link #INLAND}）在折叠侵蚀度
 *       {@link #HILL_EROSION} 两点的丘陵高度与山脊样条同样乘以 {@link #REGION_RELIEF}，使平原带与丘陵带压平而山地带与
 *       冰崖不变。</li>
 *   <li>微起伏：最终地形高度（{@value OffsetPatches#FINAL}）叠加钩子噪声 {@value #MICRO} 的 0…+{@value #MICRO_BLOCKS}
 *       格隆起（约 40 格波长，只抬不挖），只在折叠侵蚀度达到平地带（{@link #MICRO_EROSION_FROM} →
 *       {@link #MICRO_EROSION_TO}）后出现。
 *       </li>
 *   <li>重塑后的函数与其余水平列函数均由 {@link ColumnCaches} 自动套上列缓存，确保每个水平列仅求值一次。</li>
 *   <li>山地带经 {@link ErosionFilter#ofPorted} 在 {@code terrain/tectonic/depth} 上加冲沟，强度 {@link #GULLY_STRENGTH}。</li>
 *   <li>洞口偏移 {@link #ENTRANCE_OFFSET} 取 0（同别域）：取 −0.08 多开洞口时，北原矮山两侧大片通天洞口把地面读到洞底，
 *       陡崖（16 格落差 ≥ 24 格）占陆地 3%、33 格以上落差 1%，取 0 后约 1% 与 0.2%。</li>
 * </ul>
 */

public final class NorthernPlainsTerrain {

    private static final int GRADIENT_EDGE = 2048;
    private static final double NORTH_TEMPERATURE = -0.75;
    private static final double SOUTH_TEMPERATURE = -0.05;
    private static final double TEMPERATURE_SCALE = 0.55;
    private static final double EROSION_SCALE = 0.8;
    private static final double EROSION_OFFSET = 0.038;
    private static final double EROSION_CAP = 0.8;
    private static final java.util.Set<String> REGIONS = java.util.Set.of(
            "terrain/tectonic/terrain_spline/offset/regions", "terrain/tectonic/terrain_spline/offset/regions_weak");
    private static final double REGION_RELIEF = 0.35;
    private static final String CONTINENTS = "terrain/tectonic/terrain_spline/offset/continents";
    private static final double[] INLAND = {0.0, 0.1, 0.8};
    private static final double[] HILL_EROSION = {0.3, 0.375};
    private static final String ROLLING_HILLS = "terrain/tectonic/__constants/rolling_hills";
    private static final double ROLLING_HILLS_AMPLITUDE = 0.4;
    private static final double OCEAN_OFFSET = -0.1;
    private static final double VERTICAL_SCALE = 0.70;
    private static final double DUNES = 0.0;
    private static final String MICRO = "micro_relief";
    private static final NormalNoise.NoiseParameters MICRO_NOISE = new NormalNoise.NoiseParameters(-6, 1.0, 1.0);
    private static final double MICRO_XZ_SCALE = 1.5;
    private static final double MICRO_BLOCKS = 2.5;
    private static final double MICRO_EROSION_FROM = 0.45;
    private static final double MICRO_EROSION_TO = 0.55;
    private static final double ENTRANCE_OFFSET = 0.0;
    private static final double GULLY_STRENGTH = 0.2;
    public static final Region.Hooks HOOKS = new Region.Hooks(noises -> DensityFunctions.constant(OCEAN_OFFSET),
            VERTICAL_SCALE, DUNES, ErosionFilter.ofPorted(GULLY_STRENGTH, NorthernPlainsTerrain::getReshaped),
            Map.of(MICRO, MICRO_NOISE)).withEntranceOffset(ENTRANCE_OFFSET);

    private NorthernPlainsTerrain() {}

    private static JsonElement getReshaped(String name, JsonElement function) {
        if (name.equals(Reshaping.TEMPERATURE)) {
            JsonObject latitude = new JsonObject();
            latitude.addProperty("type", GuWorld.id(ZGradient.ID).toString());
            latitude.addProperty("from_z", -GRADIENT_EDGE);
            latitude.addProperty("to_z", GRADIENT_EDGE);
            latitude.addProperty("from_value", NORTH_TEMPERATURE);
            latitude.addProperty("to_value", SOUTH_TEMPERATURE);
            JsonObject noise = function.getAsJsonObject();
            return Reshaping.getOperation("add", latitude,
                    Reshaping.getOperation("mul", TEMPERATURE_SCALE, noise.get("argument2")));
        }
        if (name.equals(Reshaping.EROSION_FOLDED)) {
            JsonElement stretched = Reshaping.getOperation("add", EROSION_OFFSET,
                    Reshaping.getOperation("mul", EROSION_SCALE, function));
            return Reshaping.getOperation("min", stretched, EROSION_CAP);
        }
        if (REGIONS.contains(name))
            return InsideCaches.apply(function, regions -> Reshaping.getOperation("mul", REGION_RELIEF, regions));
        if (name.equals(OffsetPatches.FINAL)) return InsideCaches.apply(function, offset -> Reshaping.getOperation(
                "add", offset, OffsetPatches.getMicroRelief(MICRO, MICRO_XZ_SCALE, MICRO_BLOCKS, MICRO_EROSION_FROM,
                        MICRO_EROSION_TO)));
        if (name.equals(CONTINENTS)) return InsideCaches.apply(function, NorthernPlainsTerrain::getLowerHills);
        if (name.equals(ROLLING_HILLS)) return new JsonPrimitive(ROLLING_HILLS_AMPLITUDE);
        return function;
    }

    //region Hill band [丘陵带]
    private static JsonElement getLowerHills(JsonElement continents) {
        JsonObject lowered = continents.getAsJsonObject().deepCopy();
        for (JsonElement inland : lowered.getAsJsonObject("spline").getAsJsonArray("points")) {
            JsonObject point = inland.getAsJsonObject();
            if (!isAt(point, INLAND) || !point.get("value").isJsonObject()) continue;
            for (JsonElement band : point.getAsJsonObject("value").getAsJsonArray("points"))
                if (isAt(band.getAsJsonObject(), HILL_EROSION)) scale(band.getAsJsonObject());
        }
        return lowered;
    }

    private static boolean isAt(JsonObject point, double[] locations) {
        double location = point.get("location").getAsDouble();
        for (double wanted : locations) if (location == wanted) return true;
        return false;
    }

    private static void scale(JsonObject point) {
        point.addProperty("derivative", point.get("derivative").getAsDouble() * REGION_RELIEF);
        JsonElement value = point.get("value");
        if (value.isJsonPrimitive()) {
            point.addProperty("value", value.getAsDouble() * REGION_RELIEF);
            return;
        }
        for (JsonElement nested : value.getAsJsonObject().getAsJsonArray("points")) scale(nested.getAsJsonObject());
    }
    //endregion
}
