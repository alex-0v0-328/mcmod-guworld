package net.alex.guzhenrenworld.dimension.easternsea;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.biome.Archipelago;
import net.alex.guzhenrenworld.biome.ColumnCaches;
import net.alex.guzhenrenworld.biome.ErosionFilter;
import net.alex.guzhenrenworld.biome.Ports;
import net.alex.guzhenrenworld.biome.WarpedXGradient;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.alex.guzhenrenworld.dimension.region.RegionBootstraps;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 东海维度的地形参数配置，定制本域的 Tectonic 主世界噪声路由副本。
 * <ul>
 *   <li>基于 Tectonic 与 Terralith 共存时的移植路由（{@link Ports#registerDensityFunctions}），经 {@link #HOOKS} 填充
 *       {@link RegionBootstraps} 注册的地形钩子，另重塑一处移植函数（见下）。</li>
 *   <li>{@code ocean_offset} 钩子由两个沿 X 轴渐变的 {@link WarpedXGradient} 相加而成：从西侧边界（{@link #WEST_X}）的
 *       {@link #WEST_OCEAN_OFFSET} 线性过渡到 {@link #ISLAND_EDGE_X} 处的 {@link #ISLAND_OCEAN_OFFSET}，再向东至
 *       {@link #OPEN_SEA_X} 额外下沉 {@link #OPEN_SEA_DROP}，形成西侧群岛向东侧开阔海面过渡的地势。</li>
 *   <li>两段渐变的横坐标都先加上同一个二维噪声（{@link #WARP}，约 2 km 波长）乘 {@link #WARP_BLOCKS} 格的错位：
 *       不错位时深海分界是 x ≈ 1365–2048 的一条南北直线，分界上大陆度恰好落在 Tectonic 岛屿最高的 −0.8 附近，串成一列
 *       南北向的岛。</li>
 *   <li>深海海底：Tectonic 的 {@code sloped_cheese} 按全大陆度在 −1.05 到 −1.0 处把海底噪声（{@code terrain_spline/ocean}）
 *       换成粗糙度，开阔海面下沉后大陆度远低于 −1.05，海底只剩 y 7 上下的一块平板；重塑把这两个节点挪到
 *       {@link #FLOOR_EDGE}，海底噪声一直用到最深处。</li>
 *   <li>大陆架（2026-11-30 Alex 定规格）：大陆与岛屿两条偏移样条的海洋段换成三段（{@link #CONTINENT_SHELF}、
 *       {@link #ISLAND_OFFSET_SHELF}）：近岸浅架偏移 {@link #SHELF} 到 {@link #SHELF_EDGE}（深 5–8 格），外缘在大陆度
 *       0.02 内直接陡降到 {@link #DEEP_FLOOR} 的深海平台（深约 42 格），不做海沟；海底噪声的
 *       起用节点同时挪到 {@link #SHELF_FLOOR_FROM}、{@link #SHELF_FLOOR_TO}，浅架上不起伏。</li>
 *   <li>群岛：原始大陆度与 {@link Archipelago} 的岛轮廓取大（{@link #addIslands}）：x {@link #ISLANDS_FROM_X} 起按概率
 *       出岛、到 {@link #ISLANDS_TO_X} 满，沿噪声零线成串，越往东越小；岛周是固定深度的浅架，外缘陡坎。</li>
 *   <li>其余高度上下限与特性开关与四域保持一致，并通过 {@link ColumnCaches} 为水平列函数套上列缓存。</li>
 *   <li>山地带经 {@link ErosionFilter#ofPorted} 在 {@code terrain/tectonic/depth} 上加冲沟，强度 {@link #GULLY_STRENGTH}。</li>
 * </ul>
 */

public final class EasternSeaTerrain {

    private static final int WEST_X = (int) (-Region.BORDER_SIZE / 2);
    private static final int ISLAND_EDGE_X = 1365;
    private static final int OPEN_SEA_X = 2048;
    private static final double WEST_OCEAN_OFFSET = -0.8;
    private static final double ISLAND_OCEAN_OFFSET = -1.0;
    private static final double OPEN_SEA_DROP = -0.9;
    private static final double VERTICAL_SCALE = 0.9;
    private static final double DUNES = 0.0;
    private static final String WARP = "coast_warp";
    private static final NormalNoise.NoiseParameters WARP_NOISE = new NormalNoise.NoiseParameters(-11, 1.0, 0.5);
    private static final double WARP_BLOCKS = 1600.0;
    private static final String SEEDS = "island_seeds";
    private static final NormalNoise.NoiseParameters SEEDS_NOISE = new NormalNoise.NoiseParameters(0, 1.0);
    private static final String RAW_CONTINENT_FUNCTION = "terrain/tectonic/noise/raw_continents";
    private static final double ISLAND_SPACING = 220.0;
    private static final double ISLAND_MIN_RADIUS = 70.0;
    private static final double ISLAND_MAX_RADIUS = 380.0;
    private static final double ISLAND_CORE = 0.35;
    private static final double ISLAND_SHELF_WIDTH = 80.0;
    private static final double ISLAND_PEAK = 0.1;
    private static final double ISLAND_LAND = -0.12;
    private static final double ISLAND_SHELF = -0.26;
    private static final double CHAIN_WIDTH = 0.08;
    private static final double CHAIN_SCALE = 2000.0;
    private static final int ISLANDS_FROM_X = 1000;
    private static final int ISLANDS_TO_X = 2400;
    private static final String SLOPED_CHEESE = "terrain/tectonic/sloped_cheese";
    private static final String FULL_CONTINENTS = "guworld:terrain/tectonic/noise/full_continents";
    private static final double PORTED_EDGE = -1.0;
    private static final double PORTED_OUTER_EDGE = -1.05;
    private static final double PORTED_SHELF_FROM = -0.35;
    private static final double PORTED_SHELF_TO = -0.25;
    private static final double FLOOR_EDGE = -3.0;
    private static final double GULLY_STRENGTH = 0.2;
    private static final double SHELF_FLOOR_FROM = -0.52;
    private static final double SHELF_FLOOR_TO = -0.44;
    private static final String CONTINENT_OFFSET = "terrain/tectonic/terrain_spline/offset/continents";
    private static final String ISLAND_OFFSET = "terrain/tectonic/terrain_spline/offset/islands";
    private static final String RAW_CONTINENTS = "guworld:terrain/tectonic/noise/raw_continents";
    private static final String RAW_ISLANDS = "guworld:terrain/tectonic/noise/raw_islands";
    private static final double FAR_ISLANDS = -1.07;
    private static final double SHELF = -0.04;
    private static final double SHELF_EDGE = -0.065;
    private static final double DEEP_FLOOR = -0.33;
    private static final double[][] CONTINENT_SHELF = {{-0.42, DEEP_FLOOR}, {-0.4, SHELF_EDGE}, {-0.195, SHELF}};
    private static final double[][] ISLAND_OFFSET_SHELF = {{-1.02, DEEP_FLOOR}, {-0.43, DEEP_FLOOR},
            {-0.41, SHELF_EDGE}, {-0.18, SHELF}};
    public static final Region.Hooks HOOKS = new Region.Hooks(EasternSeaTerrain::getOceanOffset, VERTICAL_SCALE, DUNES,
            ErosionFilter.ofPorted(GULLY_STRENGTH, EasternSeaTerrain::getReshaped),
            Map.of(WARP, WARP_NOISE, SEEDS, SEEDS_NOISE));

    private EasternSeaTerrain() {}

    private static DensityFunction getOceanOffset(HolderGetter<NormalNoise.NoiseParameters> noises) {
        DensityFunction warp = DensityFunctions.mul(DensityFunctions.constant(WARP_BLOCKS), DensityFunctions.noise(
                noises.getOrThrow(RegionBootstraps.getHookNoiseKey(EasternSea.NAME, WARP)), 1.0, 0.0));
        return DensityFunctions.add(
                new WarpedXGradient(WEST_X, ISLAND_EDGE_X, WEST_OCEAN_OFFSET, ISLAND_OCEAN_OFFSET, warp),
                new WarpedXGradient(ISLAND_EDGE_X, OPEN_SEA_X, 0.0, OPEN_SEA_DROP, warp));
    }

    private static JsonElement getReshaped(String name, JsonElement function) {
        if (name.equals(SLOPED_CHEESE)) return deepenFloor(function);
        if (name.equals(CONTINENT_OFFSET)) return shelve(function, RAW_CONTINENTS, CONTINENT_SHELF);
        if (name.equals(ISLAND_OFFSET)) return shelve(function, RAW_ISLANDS, ISLAND_OFFSET_SHELF);
        if (name.equals(RAW_CONTINENT_FUNCTION)) return addIslands(function);
        return function;
    }

    private static JsonElement addIslands(JsonElement function) {
        JsonObject grid = function.getAsJsonObject().deepCopy();
        JsonObject islands = new JsonObject();
        islands.addProperty("type", GuWorld.id(Archipelago.ID).toString());
        islands.addProperty("noise", GuWorld.MOD_ID + ":terrain/hook/" + SEEDS);
        islands.addProperty("spacing", ISLAND_SPACING);
        islands.addProperty("min_radius", ISLAND_MIN_RADIUS);
        islands.addProperty("max_radius", ISLAND_MAX_RADIUS);
        islands.addProperty("core", ISLAND_CORE);
        islands.addProperty("shelf_width", ISLAND_SHELF_WIDTH);
        islands.addProperty("peak", ISLAND_PEAK);
        islands.addProperty("land", ISLAND_LAND);
        islands.addProperty("shelf", ISLAND_SHELF);
        islands.addProperty("chain_width", CHAIN_WIDTH);
        islands.addProperty("chain_scale", CHAIN_SCALE);
        islands.addProperty("from_x", ISLANDS_FROM_X);
        islands.addProperty("to_x", ISLANDS_TO_X);
        JsonObject raised = new JsonObject();
        raised.addProperty("type", "minecraft:max");
        raised.add("argument1", grid.get("argument"));
        raised.add("argument2", islands);
        grid.add("argument", raised);
        return grid;
    }

    private static JsonElement shelve(JsonElement function, String coordinate, double[][] shelf) {
        if (function.isJsonArray()) {
            JsonArray reshaped = new JsonArray();
            function.getAsJsonArray().forEach(element -> reshaped.add(shelve(element, coordinate, shelf)));
            return reshaped;
        }
        if (!function.isJsonObject()) return function;
        JsonObject object = function.getAsJsonObject();
        if (object.has("coordinate") && object.get("coordinate").isJsonPrimitive()
                && object.get("coordinate").getAsString().equals(coordinate) && object.has("points")) {
            JsonObject reshaped = object.deepCopy();
            JsonArray points = new JsonArray();
            for (double[] knot : shelf) {
                JsonObject point = new JsonObject();
                point.addProperty("location", knot[0]);
                point.addProperty("value", knot[1]);
                point.addProperty("derivative", 0.0);
                points.add(point);
            }
            double landFrom = shelf[shelf.length - 1][0];
            for (JsonElement point : object.getAsJsonArray("points")) {
                double location = point.getAsJsonObject().get("location").getAsDouble();
                if (location > landFrom || location <= FAR_ISLANDS) {
                    if (location <= FAR_ISLANDS) {
                        JsonArray ordered = new JsonArray();
                        ordered.add(point);
                        ordered.addAll(points);
                        points = ordered;
                    } else {
                        points.add(point);
                    }
                }
            }
            reshaped.add("points", points);
            return reshaped;
        }
        JsonObject reshaped = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            reshaped.add(entry.getKey(), shelve(entry.getValue(), coordinate, shelf));
        }
        return reshaped;
    }

    private static JsonElement deepenFloor(JsonElement function) {
        if (function.isJsonArray()) {
            JsonArray reshaped = new JsonArray();
            function.getAsJsonArray().forEach(element -> reshaped.add(deepenFloor(element)));
            return reshaped;
        }
        if (!function.isJsonObject()) return function;
        JsonObject reshaped = new JsonObject();
        JsonObject object = function.getAsJsonObject();
        boolean floor = object.has("coordinate") && object.get("coordinate").isJsonPrimitive()
                && object.get("coordinate").getAsString().equals(FULL_CONTINENTS);
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            JsonElement value = deepenFloor(entry.getValue());
            if (floor && entry.getKey().equals("points")) {
                for (JsonElement point : value.getAsJsonArray()) {
                    JsonObject knot = point.getAsJsonObject();
                    double location = knot.get("location").getAsDouble();
                    if (location == PORTED_OUTER_EDGE) knot.addProperty("location", FLOOR_EDGE - 0.05);
                    if (location == PORTED_EDGE) knot.addProperty("location", FLOOR_EDGE);
                    if (location == PORTED_SHELF_FROM) knot.addProperty("location", SHELF_FLOOR_FROM);
                    if (location == PORTED_SHELF_TO) knot.addProperty("location", SHELF_FLOOR_TO);
                }
            }
            reshaped.add(entry.getKey(), value);
        }
        return reshaped;
    }
}
