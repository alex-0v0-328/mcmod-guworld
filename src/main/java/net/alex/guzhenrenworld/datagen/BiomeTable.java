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
 *       自制群系的行在 {@link #EXTRA_ROWS}（扩展口：新群系 = 群系 JSON + 这里一行气候区间 + 名单一行）。</li>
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
    private static final List<String> PARAMETERS = List.of("temperature", "humidity", "continentalness", "erosion",
            "weirdness", "depth");
    private static final Set<String> OCEANS = Set.of("minecraft:ocean", "minecraft:deep_ocean",
            "minecraft:warm_ocean", "minecraft:lukewarm_ocean", "minecraft:deep_lukewarm_ocean", "minecraft:cold_ocean",
            "minecraft:deep_cold_ocean", "minecraft:frozen_ocean", "minecraft:deep_frozen_ocean",
            "guworld:deep_warm_ocean");
    private static final Set<String> RIVERS = Set.of("minecraft:river", "minecraft:frozen_river", "guworld:warm_river");
    private static final List<String> EXTRA_ROWS = List.of("""
            {"biome": "guworld:bamboo_sea", "parameters": {"temperature": [0.55, 1.0], "humidity": [0.3, 1.0],
             "continentalness": [-0.11, 0.55], "erosion": [-0.375, 0.05], "weirdness": [-1.0, 1.0], "depth": 0.0,
             "offset": 0.0}}""");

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
            EXTRA_ROWS.forEach(row -> rows.add(JsonParser.parseString(row).getAsJsonObject()));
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
        Set<String> seen = new LinkedHashSet<>();
        JsonArray mapped = new JsonArray();
        for (JsonObject row : rows) {
            ResourceLocation biome = getBiome(row);
            ResourceLocation kept = roster.contains(biome) ? biome
                    : replacements.computeIfAbsent(biome, key -> getNearest(key, getCategory(key) == Category.LAND
                            && !region.fill().isEmpty() ? Set.copyOf(region.fill()) : roster));
            JsonObject copy = row.deepCopy();
            copy.addProperty("biome", kept.toString());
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
