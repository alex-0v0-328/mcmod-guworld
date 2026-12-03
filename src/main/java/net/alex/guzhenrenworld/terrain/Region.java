package net.alex.guzhenrenworld.terrain;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * 一个地表维度的地形取值：移植地形（Tectonic + Terralith，一份数据六个维度共用）在本维度里的旋钮、种子盐、群系名单与疆域。
 * <ul>
 *   <li>旋钮（{@link #knobs}）：Tectonic 配置项，键同 Tectonic 3.0.28 {@code ConfigState.getValue}，移植数据里每个键只在
 *       一个 {@code guworld:__constants/*} 函数里出现（{@link TerrainFunctions.Knob}）；没写的键取 {@link #DEFAULTS}。</li>
 *   <li>噪声旋钮（{@link #noises}）：Tectonic {@code getNoiseState} 的 6 个噪声（大陆、岛屿、侵蚀、山脊、温度、湿度）的缩放、
 *       倍率与偏移（{@link TerrainFunctions.KnobNoise}）；没写的取 {@link #NOISE_DEFAULTS}。温度、湿度的偏移把整域的气候往
 *       一头推，群系表随之偏向热、冷、干、湿。</li>
 *   <li>渐变（{@link #ramps}）：键是旋钮键或噪声键，该旋钮的值（噪声则是偏移）不取常量，改为沿 x 或 z 从疆域一端的
 *       {@code from} 线性变到另一端的 {@code to}（x 轴西 → 东，z 轴北 → 南；疆域外夹在两端值），由
 *       {@link TerrainFunctions.Ramp} 算；一个域的方向性（东海越东海越多、北原越北越冷）靠它，只有带边界的域能用；
 *       {@code min_y}、{@code max_y} 不能渐变（它们是 {@link TerrainFunctions.KnobClamp} 的上下限，接线时折成常数）。</li>
 *   <li>{@link #title} 是维度的简体中文显示名，繁体由语言表生成器转换。</li>
 *   <li>种子盐（{@link #salt}）与世界种子异或后建本维度的 {@code RandomState}：同一世界种子下各域的噪声互不相同；由
 *       {@link #name} 定出（{@link #getSalt}），中州为 0。</li>
 *   <li>群系名单（{@link #roster}）：本维度生成的全部群系 ID；空表示照用整张 Terralith 表（中州）。名单外的表项由数据生成按
 *       洞穴、海、河、陆地四类换成同类名单内气候最近的群系（{@code datagen.RegionDimensions}）；{@link #fill} 非空时名单
 *       外的陆地只换成其中的群系（福地：名单外群系一律不添林子，Alex 定）。</li>
 *   <li>疆域（{@link #halfSizeChunks}，0 为无界）与结构集白名单（{@link #structureSets}）写进本维度的生成器
 *       （{@code dimension.RegionGenerator}）；世界边界边长 {@link #borderSize}（0 为不设）由
 *       {@code dimension.RegionBorders} 施加。</li>
 *   <li>默认值照抄 Tectonic 3.0.28 默认配置的实际取值：{@code spaghetti_enabled} 在其 {@code getValue} 里漏了，实际为 0
 *       （意面洞关），这里照旧。</li>
 * </ul>
 */

public record Region(String name, String title, ResourceKey<Level> level, long salt, Map<String, Double> knobs,
        Map<String, Noise> noises, Map<String, Ramp> ramps, List<ResourceLocation> roster,
        List<ResourceLocation> fill, int halfSizeChunks, List<ResourceLocation> structureSets, double borderSize) {

    public static final Map<String, Double> DEFAULTS = Map.ofEntries(
            Map.entry("vertical_scale", 1.125), Map.entry("elevation_boost", 0.0),
            Map.entry("min_y", -64.0), Map.entry("max_y", 320.0),
            Map.entry("lava_tunnels", 1.0), Map.entry("ocean_offset", -0.8),
            Map.entry("underground_rivers", -1.0), Map.entry("flat_terrain_skew", 0.1),
            Map.entry("rolling_hills", 1.0), Map.entry("jungle_pillars", 1.0),
            Map.entry("ocean_depth", -0.22), Map.entry("deep_ocean_depth", -0.45),
            Map.entry("depth_cutoff_start", 0.1), Map.entry("depth_cutoff_size", 0.1),
            Map.entry("cheese_enabled", 1.0), Map.entry("cheese_additive", 0.27),
            Map.entry("noodle_enabled", 1.0), Map.entry("noodle_additive", -0.075),
            Map.entry("spaghetti_enabled", 0.0));
    private static final List<String> CLAMP_BOUNDS = List.of("min_y", "max_y");
    public static final Map<String, Noise> NOISE_DEFAULTS = Map.of(
            "continents", new Noise(0.13), "island", new Noise(0.11), "erosion", new Noise(0.25),
            "ridge", new Noise(0.25), "temperature", new Noise(0.25), "vegetation", new Noise(0.25));

    public Region {
        knobs = getChecked(knobs, DEFAULTS);
        noises = getChecked(noises, NOISE_DEFAULTS);
        for (String key : ramps.keySet()) {
            if (!DEFAULTS.containsKey(key) && !NOISE_DEFAULTS.containsKey(key) || CLAMP_BOUNDS.contains(key)) {
                throw new IllegalArgumentException("no ramp on the terrain knob " + key);
            }
        }
        ramps = Map.copyOf(ramps);
        roster = List.copyOf(roster);
        fill = List.copyOf(fill);
        structureSets = List.copyOf(structureSets);
    }

    public static Region of(String name, String title, List<String> roster) {
        return new Region(name, title, GuWorld.key(Registries.DIMENSION, name), getSalt(name), Map.of(), Map.of(),
                Map.of(), roster.stream().map(ResourceLocation::parse).toList(), List.of(), 0, List.of(), 0.0);
    }

    public static Region central() {
        return new Region("central", "中州", Level.OVERWORLD, 0L, Map.of(), Map.of(), Map.of(), List.of(), List.of(), 0,
                List.of(), 0.0);
    }

    public Region withKnob(String key, double value) {
        Map<String, Double> changed = new HashMap<>(knobs);
        changed.put(key, value);
        return new Region(name, title, level, salt, changed, noises, ramps, roster, fill, halfSizeChunks,
                structureSets, borderSize);
    }

    public Region withRamp(String key, Axis axis, double from, double to) {
        Map<String, Ramp> changed = new HashMap<>(ramps);
        changed.put(key, new Ramp(axis, from, to));
        return new Region(name, title, level, salt, knobs, noises, changed, roster, fill, halfSizeChunks,
                structureSets, borderSize);
    }

    public Region withNoise(String key, double scale, double offset) {
        return withNoise(key, scale, 1.0, offset);
    }

    public Region withNoise(String key, double scale, double multiplier, double offset) {
        Map<String, Noise> changed = new HashMap<>(noises);
        changed.put(key, new Noise(scale, multiplier, offset));
        return new Region(name, title, level, salt, knobs, changed, ramps, roster, fill, halfSizeChunks,
                structureSets, borderSize);
    }

    public Region withBounds(int halfSizeChunks, List<String> structureSets) {
        return new Region(name, title, level, salt, knobs, noises, ramps, roster, fill, halfSizeChunks,
                structureSets.stream().map(ResourceLocation::parse).toList(), halfSizeChunks * 2 * 16.0);
    }

    public Region withFill(List<String> biomes) {
        return new Region(name, title, level, salt, knobs, noises, ramps, roster,
                biomes.stream().map(ResourceLocation::parse).toList(), halfSizeChunks, structureSets, borderSize);
    }

    public Region withBorder(double size) {
        return new Region(name, title, level, salt, knobs, noises, ramps, roster, fill, halfSizeChunks,
                structureSets, size);
    }

    public double getKnob(String key) {
        return knobs.getOrDefault(key, getDefault(key));
    }

    public Noise getNoise(String key) {
        Noise noise = noises.get(key);
        return noise != null ? noise : getDefaultNoise(key);
    }

    public static double getDefault(String key) {
        Double value = DEFAULTS.get(key);
        if (value == null) throw new IllegalArgumentException("unknown terrain knob " + key);
        return value;
    }

    public static Noise getDefaultNoise(String key) {
        Noise noise = NOISE_DEFAULTS.get(key);
        if (noise == null) throw new IllegalArgumentException("unknown terrain noise knob " + key);
        return noise;
    }

    private static long getSalt(String name) {
        long hash = 0xcbf29ce484222325L;
        for (byte part : name.getBytes(StandardCharsets.UTF_8)) hash = (hash ^ part) * 0x100000001b3L;
        return hash;
    }

    private static <T> Map<String, T> getChecked(Map<String, T> values, Map<String, T> defaults) {
        for (String key : values.keySet()) {
            if (!defaults.containsKey(key)) throw new IllegalArgumentException("unknown terrain knob " + key);
        }
        return Map.copyOf(values);
    }

    public enum Axis { X, Z }

    public record Ramp(Axis axis, double from, double to) {}

    public record Noise(double scale, double multiplier, double offset) {

        public Noise(double scale) {
            this(scale, 1.0, 0.0);
        }
    }
}
