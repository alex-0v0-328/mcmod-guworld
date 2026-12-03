package net.alex.guzhenrenworld.datagen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.alex.guzhenrenworld.terrain.Region;
import net.minecraft.resources.ResourceLocation;

/**
 * 移植来的 Terralith 多噪声群系表（中州那张，1,713 行）加自制群系的行，按各域名单换成该域的表；数据生成专用。
 * <ul>
 *   <li>表从 {@code src/ported/resources} 的默认世界预设读（系统属性 {@value #PORTED_PROPERTY} 给出 {@code src/ported}），
 *       自制群系的行在 {@link #EXTRA_ROWS}（扩展口：新群系 = 群系 JSON + 这里一行气候区间 + 名单一行）。带 {@code region}
 *       的行只进该域的表：名单里有几个 Terralith 群系的行落在该域取不到的气候里（侵蚀 ≥ 0.565、大陆性 ≤ −0.11 或 ≥ 0.62、
 *       西漠湿度 ≥ 0.1），永远生成不出来，各补一行挪进该域地面实际取到的范围（见 {@code RegionGameTests} 的可达性检查）。</li>
 *   <li>同一域里两个不同群系的扩展行不得共占气候（{@link #shares}，数据生成时报错）：两行打平时多噪声取上一次查到的那行，
 *       同一种子的结果随生成顺序变；不带 {@code region} 的扩展行只进名单里有该群系的域。</li>
 *   <li>扩展行在自己的范围内优先：表里每处气候都有行覆盖，点落在几行内时多噪声取哪行是任意的，新加的行争不过；所以本域表里
 *       与扩展行（群系在名单内）重叠的其他行 {@code offset} 记 {@value #YIELD}，重叠区内扩展行胜出，别处几乎不变。</li>
 *   <li>四类（{@link Category}）：洞穴 = 每一行深度下限都大于 {@value #CAVE_DEPTH} 的群系；海、河按 ID 名单
 *       （{@link #OCEANS}、{@link #RIVERS}）；其余是陆地。</li>
 *   <li>换表（{@link #getMapped}）：名单内的行原样留；名单外的行换成同类名单内气候最近的群系（各群系所有行六个参数区间中点
 *       的平均值之间的欧氏距离）；该域设了 {@code Region#fill} 时名单外的陆地只在其中挑；该域没有同类群系时海退到河、河与
 *       洞穴退到陆地。只换群系不删行，所以表的格子形状不变：
 *       洞穴群系不会因为附近的地表行被删而浮到地表，海也不会多吞陆地。</li>
 *   <li>⚠ 名单里的群系必须在表里（或自制行里）出现过，否则直接报错：多半是拼错 ID。</li>
 * </ul>
 */

public final class BiomeTable {

    public static final String PORTED_PROPERTY = "guworld.ported";
    private static final double CAVE_DEPTH = 0.05;
    private static final String EXTRA = "extra";
    private static final double YIELD = 0.001;
    private static final List<String> PARAMETERS = List.of("temperature", "humidity", "continentalness", "erosion",
            "weirdness", "depth");
    private static final Set<String> OCEANS = Set.of("minecraft:ocean", "minecraft:deep_ocean",
            "minecraft:warm_ocean", "minecraft:lukewarm_ocean", "minecraft:deep_lukewarm_ocean", "minecraft:cold_ocean",
            "minecraft:deep_cold_ocean", "minecraft:frozen_ocean", "minecraft:deep_frozen_ocean",
            "guworld:deep_warm_ocean");
    private static final Set<String> RIVERS = Set.of("minecraft:river", "minecraft:frozen_river", "guworld:warm_river");
    private static final List<String> EXTRA_ROWS = List.of(
            """
            {"biome": "guworld:bamboo_sea", "parameters": {"temperature": [0.55, 1.0], "humidity": [0.3, 1.0],
             "continentalness": [-0.11, 0.55], "erosion": [-0.375, 0.05], "weirdness": [-1.0, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "southern_border", "biome": "guworld:haze_mountain", "parameters": {"temperature": [-0.155, 0.42], "humidity": [0.1, 0.88],
             "continentalness": [0.3, 0.52], "erosion": [0.15, 0.3], "weirdness": [-0.2, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "southern_border", "biome": "guworld:granite_cliffs", "parameters": {"temperature": [0.0, 0.42], "humidity": [0.09, 0.88],
             "continentalness": [-0.1, 0.1], "erosion": [-1.0, -0.2], "weirdness": [-1.0, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "southern_border", "biome": "guworld:yosemite_cliffs", "parameters": {"temperature": [-0.45, 0.2], "humidity": [0.09, 0.5],
             "continentalness": [0.03, 0.4], "erosion": [0.0, 0.3], "weirdness": [-1.0, -0.2], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "southern_border", "biome": "guworld:orchid_swamp", "parameters": {"temperature": [-0.45, 0.2], "humidity": [0.5, 0.88],
             "continentalness": [-0.1, 0.03], "erosion": [0.0, 0.3], "weirdness": [-1.0, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "western_desert", "biome": "guworld:red_oasis", "parameters": {"temperature": [0.2, 0.55], "humidity": [-1.0, 1.0],
             "continentalness": [-0.2, 1.0], "erosion": [-1.0, 1.0], "weirdness": [-0.05, 0.05], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "western_desert", "biome": "guworld:desert_oasis", "parameters": {"temperature": [0.55, 1.31], "humidity": [-1.0, 1.0],
             "continentalness": [-0.2, 1.0], "erosion": [-1.0, 1.0], "weirdness": [-0.05, 0.05], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "western_desert", "biome": "guworld:desert_spires", "parameters": {"temperature": [0.55, 1.31], "humidity": [-1.0, 1.0],
             "continentalness": [0.03, 0.3], "erosion": [0.35, 0.5], "weirdness": [-1.0, -0.05], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "western_desert", "biome": "guworld:desert_spires", "parameters": {"temperature": [0.55, 1.31], "humidity": [-1.0, 1.0],
             "continentalness": [0.03, 0.3], "erosion": [0.35, 0.5], "weirdness": [0.05, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "western_desert", "biome": "guworld:bryce_canyon", "parameters": {"temperature": [0.55, 1.31], "humidity": [-1.0, -0.2],
             "continentalness": [0.03, 0.52], "erosion": [-1.0, -0.45], "weirdness": [-1.0, -0.05], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "western_desert", "biome": "guworld:bryce_canyon", "parameters": {"temperature": [0.55, 1.31], "humidity": [-1.0, -0.2],
             "continentalness": [0.03, 0.52], "erosion": [-1.0, -0.45], "weirdness": [0.05, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "southern_border", "biome": "guworld:cloud_forest", "parameters": {"temperature": [-0.45, -0.1], "humidity": [0.5, 1.0],
             "continentalness": [0.3, 0.52], "erosion": [-0.2, 0.15], "weirdness": [-1.0, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "southern_border", "biome": "guworld:bamboo_sea", "parameters": {"temperature": [-0.05, 0.45], "humidity": [0.3, 0.56],
             "continentalness": [0.03, 0.5], "erosion": [-0.2, 0.15], "weirdness": [-0.2, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "northern_plains", "biome": "guworld:glacial_chasm", "parameters": {"temperature": [-1.4, -1.05], "humidity": [-1.0, 1.0],
             "continentalness": [0.03, 1.0], "erosion": [-0.42, -0.34], "weirdness": [-1.0, 1.0], "depth": 0.0, "offset": 0.0}}""",
            """
            {"region": "northern_plains", "biome": "guworld:frozen_cliffs", "parameters": {"temperature": [-1.4, -0.45], "humidity": [-1.0, 1.0],
             "continentalness": [-0.09, 0.0], "erosion": [-1.0, -0.375], "weirdness": [-1.0, 1.0], "depth": 0.0, "offset": 0.0}}""");

    private final List<JsonObject> rows;
    private final Map<ResourceLocation, Category> categories = new LinkedHashMap<>();
    private final Map<ResourceLocation, double[]> centres = new HashMap<>();

    public enum Category { CAVE, OCEAN, RIVER, LAND }

    private BiomeTable(List<JsonObject> rows) {
        this.rows = rows;
        Map<ResourceLocation, double[]> sums = new HashMap<>();
        Map<ResourceLocation, Boolean> deep = new HashMap<>();
        for (JsonObject row : rows) {
            ResourceLocation biome = getBiome(row);
            JsonObject parameters = row.getAsJsonObject("parameters");
            double[] sum = sums.computeIfAbsent(biome, key -> new double[PARAMETERS.size() + 1]);
            for (int i = 0; i < PARAMETERS.size(); i++) sum[i] += getMiddle(parameters.get(PARAMETERS.get(i)));
            sum[PARAMETERS.size()]++;
            deep.merge(biome, getLow(parameters.get("depth")) > CAVE_DEPTH, Boolean::logicalAnd);
        }
        sums.forEach((biome, sum) -> {
            double[] centre = new double[PARAMETERS.size()];
            for (int i = 0; i < centre.length; i++) centre[i] = sum[i] / sum[PARAMETERS.size()];
            centres.put(biome, centre);
        });
        rows.stream().map(BiomeTable::getBiome).distinct().forEach(biome -> categories.put(biome,
                deep.get(biome) ? Category.CAVE : OCEANS.contains(biome.toString()) ? Category.OCEAN
                        : RIVERS.contains(biome.toString()) ? Category.RIVER : Category.LAND));
    }

    public static BiomeTable read() {
        String root = System.getProperty(PORTED_PROPERTY);
        if (root == null) throw new IllegalStateException("system property " + PORTED_PROPERTY + " is not set");
        Path preset = Path.of(root, "resources/data/minecraft/worldgen/world_preset/normal.json");
        try {
            JsonArray table = JsonParser.parseString(Files.readString(preset)).getAsJsonObject()
                    .getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld").getAsJsonObject("generator")
                    .getAsJsonObject("biome_source").getAsJsonArray("biomes");
            List<JsonObject> rows = new ArrayList<>();
            table.forEach(row -> rows.add(row.getAsJsonObject()));
            for (String text : EXTRA_ROWS) {
                JsonObject row = JsonParser.parseString(text).getAsJsonObject();
                row.addProperty(EXTRA, true);
                rows.add(row);
            }
            return new BiomeTable(rows);
        } catch (IOException exception) {
            throw new IllegalStateException("cannot read " + preset, exception);
        }
    }

    public Category getCategory(ResourceLocation biome) {
        Category category = categories.get(biome);
        if (category == null) throw new IllegalArgumentException(biome + " is not in the biome table");
        return category;
    }

    public Set<ResourceLocation> getBiomes() {
        return categories.keySet();
    }

    public JsonArray getMapped(Region region) {
        Map<ResourceLocation, ResourceLocation> replacements = new HashMap<>();
        Set<ResourceLocation> roster = new LinkedHashSet<>(region.roster());
        roster.forEach(this::getCategory);
        List<JsonObject> claims = rows.stream().filter(row -> row.has(EXTRA) && isActive(row, region)
                && roster.contains(getBiome(row))).toList();
        Set<String> seen = new LinkedHashSet<>();
        JsonArray mapped = new JsonArray();
        for (int i = 0; i < claims.size(); i++) {
            for (JsonObject other : claims.subList(i + 1, claims.size())) {
                if (!getBiome(claims.get(i)).equals(getBiome(other)) && shares(claims.get(i), other)) {
                    throw new IllegalStateException(region.name() + " rows of " + getBiome(claims.get(i)) + " and "
                            + getBiome(other) + " share climate; which one grows there would depend on query order");
                }
            }
        }
        for (JsonObject row : rows) {
            ResourceLocation biome = getBiome(row);
            if (!isActive(row, region) || row.has(EXTRA) && !roster.contains(biome)) continue;
            ResourceLocation kept = roster.contains(biome) ? biome
                    : replacements.computeIfAbsent(biome, key -> getNearest(key, getCategory(key) == Category.LAND
                            && !region.fill().isEmpty() ? Set.copyOf(region.fill()) : roster));
            JsonObject copy = row.deepCopy();
            copy.addProperty("biome", kept.toString());
            copy.remove("region");
            copy.remove(EXTRA);
            if (!row.has(EXTRA) && claims.stream().anyMatch(claim -> overlaps(claim, row))) {
                copy.getAsJsonObject("parameters").addProperty("offset", YIELD);
            }
            if (seen.add(copy.toString())) mapped.add(copy);
        }
        return mapped;
    }

    public Set<ResourceLocation> getLand(Region region) {
        Set<ResourceLocation> land = new LinkedHashSet<>();
        for (ResourceLocation biome : region.roster().isEmpty() ? getBiomes() : region.roster()) {
            if (getCategory(biome) == Category.LAND) land.add(biome);
        }
        return land;
    }

    private static boolean isActive(JsonObject row, Region region) {
        return !row.has("region") || row.get("region").getAsString().equals(region.name());
    }

    private static boolean shares(JsonObject first, JsonObject second) {
        for (String parameter : PARAMETERS) {
            JsonElement one = first.getAsJsonObject("parameters").get(parameter);
            JsonElement two = second.getAsJsonObject("parameters").get(parameter);
            double low = Math.max(getLow(one), getLow(two));
            double high = Math.min(getHigh(one), getHigh(two));
            boolean points = getLow(one) == getHigh(one) && getLow(two) == getHigh(two);
            if (high < low || high == low && !points) return false;
        }
        return true;
    }

    private static boolean overlaps(JsonObject claim, JsonObject row) {
        JsonObject first = claim.getAsJsonObject("parameters");
        JsonObject second = row.getAsJsonObject("parameters");
        for (String parameter : PARAMETERS) {
            if (getHigh(first.get(parameter)) < getLow(second.get(parameter))
                    || getHigh(second.get(parameter)) < getLow(first.get(parameter))) {
                return false;
            }
        }
        return true;
    }

    private static double getHigh(JsonElement span) {
        return span.isJsonArray() ? span.getAsJsonArray().get(1).getAsDouble() : span.getAsDouble();
    }

    private ResourceLocation getNearest(ResourceLocation biome, Set<ResourceLocation> roster) {
        for (Category category : getFallbacks(getCategory(biome))) {
            double[] centre = centres.get(biome);
            ResourceLocation nearest = roster.stream().filter(candidate -> getCategory(candidate) == category)
                    .min(Comparator.comparingDouble(candidate -> getDistance(centre, centres.get(candidate))))
                    .orElse(null);
            if (nearest != null) return nearest;
        }
        throw new IllegalStateException("the roster " + roster + " has no land biome");
    }

    private static List<Category> getFallbacks(Category category) {
        return switch (category) {
            case OCEAN -> List.of(Category.OCEAN, Category.RIVER, Category.LAND);
            case RIVER -> List.of(Category.RIVER, Category.LAND);
            case CAVE -> List.of(Category.CAVE, Category.LAND);
            case LAND -> List.of(Category.LAND);
        };
    }

    private static double getDistance(double[] from, double[] to) {
        double sum = 0;
        for (int i = 0; i < from.length; i++) sum += (from[i] - to[i]) * (from[i] - to[i]);
        return sum;
    }

    private static ResourceLocation getBiome(JsonObject row) {
        return ResourceLocation.parse(row.get("biome").getAsString());
    }

    private static double getMiddle(JsonElement span) {
        if (span.isJsonArray()) return (span.getAsJsonArray().get(0).getAsDouble()
                + span.getAsJsonArray().get(1).getAsDouble()) / 2;
        return span.getAsDouble();
    }

    private static double getLow(JsonElement span) {
        return span.isJsonArray() ? span.getAsJsonArray().get(0).getAsDouble() : span.getAsDouble();
    }
}
