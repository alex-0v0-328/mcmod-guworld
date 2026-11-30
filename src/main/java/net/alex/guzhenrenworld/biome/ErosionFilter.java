package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.jetbrains.annotations.NotNull;
import java.util.function.BiFunction;

/**
 * 地表高度的侵蚀滤镜密度函数（{@code guworld:erosion_filter}）：读 {@code input}（Tectonic 的
 * {@code offset/final}，单位 offset，1 单位 = 128 格，未拉伸的地表 y ≈ 128 × (1 + offset)），在 {@code strength}（门控场，
 * 0–1，超出截断）大于 0 处加上 {@link ErosionFilterMath} 算出的冲沟与山脊。
 * <ul>
 *   <li>换算：h = (128 × offset − 76) / 80（y ≈ 124 → −1，y ≈ 284 → 1），滤镜按 h 算出 Δh，输出
 *       {@code input + 0.625 × Δh}，并截断在 {@code input ± 0.25}（32 格）内，与 {@link #minValue}/{@link #maxValue}
 *       一致。</li>
 *   <li>每次求值读 {@code input} 三次（原点、东 4 格、南 4 格，对齐噪声单元），门控为 0 时只读一次原点；只随水平坐标
 *       变，应外套 {@code flat_cache} 与 {@code cache_2d}（{@link ColumnCaches}）。</li>
 *   <li>种子取自 {@code noise}（同水系摆动噪声，由 {@code RandomState} 按世界种子与噪声键接线）在两个定点的取值：同种子
 *       同域结果一致，换种子或换域冲沟锚点随之变；未接线时种子为定值。</li>
 *   <li>{@link #ofPorted} 把滤镜接进移植的 {@code terrain/tectonic/depth}：替换其中的 {@code offset/final} 引用，外套
 *       {@code flat_cache(cache_2d(...))}；门控只看高度：偏移 −0.375 → −0.219 由 0 升到 1（未拉伸地表 y 80 → 100）。
 *       折叠侵蚀度分不开山地与平地（南疆山地格中位 0.41、其余陆地 0.29），不再参与；平地与谷底坡度近 0，滤镜按坡度
 *       淡出，几乎不动。</li>
 *   <li>⚠ 滤镜只看偏移的坡度，比实际地面缓（南疆山地中位 0.42 对 0.73，北原 0.22 对 0.60）；西漠的台地不由偏移
 *       抬起，滤镜在那里基本不起作用。</li>
 *   <li>参数缺省取 {@link ErosionFilterMath#DEFAULT}；末倍频条纹波长 {@code scale / lacunarity^(octaves−1)} 必须
 *       ≥ 8 格，否则编解码报错。</li>
 * </ul>
 */
public final class ErosionFilter implements DensityFunction {

    public static final String ID = "erosion_filter";
    private static final ErosionFilterMath.Settings DEFAULT = ErosionFilterMath.DEFAULT;
    private static final double BLOCKS_PER_OFFSET = 128;
    private static final double LEVEL = 76;
    private static final double MAX_SHIFT = 0.25;
    private static final double MIN_WAVELENGTH = 8;
    private static final int SAMPLE_DISTANCE = 4;
    private static final double SEED_X = 9157.5;
    private static final double SEED_Z = -6311.25;
    private static final String DEPTH = "terrain/tectonic/depth";
    private static final String OFFSET = "guworld:terrain/tectonic/terrain_spline/offset/final";
    private static final String SEED_NOISE = "minecraft:offset";
    private static final double OFFSET_NONE = -0.375;
    private static final double OFFSET_FULL = -0.21875;
    private static final MapCodec<ErosionFilter> FIELDS = RecordCodecBuilder.mapCodec(instance -> instance.group(
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("input").forGetter(ErosionFilter::input),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("strength").forGetter(ErosionFilter::strength),
            NoiseHolder.CODEC.fieldOf("noise").forGetter(ErosionFilter::noise),
            Codec.doubleRange(8, 1024).optionalFieldOf("scale", DEFAULT.scale())
                    .forGetter(filter -> filter.settings.scale()),
            Codec.intRange(1, 6).optionalFieldOf("octaves", DEFAULT.octaves())
                    .forGetter(filter -> filter.settings.octaves()),
            Codec.doubleRange(1, 4).optionalFieldOf("lacunarity", DEFAULT.lacunarity())
                    .forGetter(filter -> filter.settings.lacunarity()),
            Codec.doubleRange(0, 1).optionalFieldOf("persistence", DEFAULT.persistence())
                    .forGetter(filter -> filter.settings.persistence()),
            Codec.doubleRange(0, 1).optionalFieldOf("gully_strength", DEFAULT.strength())
                    .forGetter(filter -> filter.settings.strength()),
            Codec.doubleRange(0, 1).optionalFieldOf("gully_weight", DEFAULT.gullyWeight())
                    .forGetter(filter -> filter.settings.gullyWeight()),
            Codec.doubleRange(0.1, 8).optionalFieldOf("detail", DEFAULT.detail())
                    .forGetter(filter -> filter.settings.detail()),
            Codec.doubleRange(0, 1).optionalFieldOf("fade", DEFAULT.fade())
                    .forGetter(filter -> filter.settings.fade()),
            Codec.doubleRange(0.1, 2).optionalFieldOf("cell_scale", DEFAULT.cellScale())
                    .forGetter(filter -> filter.settings.cellScale()),
            Codec.doubleRange(0, 0.99).optionalFieldOf("normalization", DEFAULT.normalization())
                    .forGetter(filter -> filter.settings.normalization()),
            Codec.doubleRange(0.01, 4).optionalFieldOf("assumed_slope", DEFAULT.assumedSlope())
                    .forGetter(filter -> filter.settings.assumedSlope())
    ).apply(instance, ErosionFilter::new));
    public static final MapCodec<ErosionFilter> MAP_CODEC = FIELDS.validate(ErosionFilter::validate);
    static final KeyDispatchDataCodec<ErosionFilter> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);

    private final DensityFunction input;
    private final DensityFunction strength;
    private final NoiseHolder noise;
    private final long seed;
    private final ErosionFilterMath.Settings settings;

    public ErosionFilter(DensityFunction input, DensityFunction strength, NoiseHolder noise, double scale, int octaves,
            double lacunarity, double persistence, double gullyStrength, double gullyWeight, double detail,
            double fade, double cellScale, double normalization, double assumedSlope) {
        this(input, strength, noise, getSeed(noise), new ErosionFilterMath.Settings(scale, octaves, lacunarity, persistence,
                gullyStrength, gullyWeight, detail, DEFAULT.ridgeRounding(), DEFAULT.creaseRounding(),
                DEFAULT.roundingMultiplier(), DEFAULT.initialOnset(), DEFAULT.gullyOnset(), assumedSlope,
                DEFAULT.assumedSlopeBlending(), cellScale, normalization, SAMPLE_DISTANCE, DEFAULT.verticalScale(),
                fade));
    }

    private ErosionFilter(DensityFunction input, DensityFunction strength, NoiseHolder noise, long seed,
            ErosionFilterMath.Settings settings) {
        this.input = input;
        this.strength = strength;
        this.noise = noise;
        this.seed = seed;
        this.settings = settings;
    }

    public static BiFunction<String, JsonElement, JsonElement> ofPorted(double gullyStrength,
            BiFunction<String, JsonElement, JsonElement> reshape) {
        return (name, function) -> {
            JsonElement reshaped = reshape.apply(name, function);
            if (!name.equals(DEPTH) || !(gullyStrength > 0)) return reshaped;
            JsonObject depth = reshaped.deepCopy().getAsJsonObject();
            JsonObject sum = depth.getAsJsonObject("argument");
            if (!sum.get("argument2").equals(new JsonPrimitive(OFFSET))) {
                throw new IllegalStateException(DEPTH + " no longer adds " + OFFSET + ": " + depth);
            }
            sum.add("argument2", getFiltered(gullyStrength));
            return depth;
        };
    }

    private static JsonObject getFiltered(double gullyStrength) {
        JsonObject filter = new JsonObject();
        filter.addProperty("type", GuWorld.id(ID).toString());
        filter.addProperty("input", OFFSET);
        filter.add("strength", getRamp(OFFSET, OFFSET_NONE, 0, OFFSET_FULL, 1));
        filter.addProperty("noise", SEED_NOISE);
        filter.addProperty("gully_strength", gullyStrength);
        return getWrapped("minecraft:flat_cache", getWrapped("minecraft:cache_2d", filter));
    }

    private static JsonObject getWrapped(String type, JsonElement argument) {
        JsonObject wrapper = new JsonObject();
        wrapper.addProperty("type", type);
        wrapper.add("argument", argument);
        return wrapper;
    }

    private static JsonObject getRamp(String coordinate, double from, double fromValue, double to, double toValue) {
        JsonArray points = new JsonArray();
        points.add(getPoint(from, fromValue));
        points.add(getPoint(to, toValue));
        JsonObject spline = new JsonObject();
        spline.addProperty("coordinate", coordinate);
        spline.add("points", points);
        JsonObject ramp = new JsonObject();
        ramp.addProperty("type", "minecraft:spline");
        ramp.add("spline", spline);
        return ramp;
    }

    private static JsonObject getPoint(double location, double value) {
        JsonObject point = new JsonObject();
        point.addProperty("location", location);
        point.addProperty("value", value);
        point.addProperty("derivative", 0.0);
        return point;
    }

    private static long getSeed(NoiseHolder noise) {
        return Double.doubleToLongBits(noise.getValue(SEED_X, 0, SEED_Z)) * 0x9E3779B97F4A7C15L
                ^ Double.doubleToLongBits(noise.getValue(SEED_Z, 0, SEED_X));
    }

    private static DataResult<ErosionFilter> validate(ErosionFilter filter) {
        ErosionFilterMath.Settings settings = filter.settings;
        double wavelength = settings.scale() / Math.pow(settings.lacunarity(), settings.octaves() - 1);
        return wavelength < MIN_WAVELENGTH ? DataResult.error(() -> "erosion_filter's last octave is " + wavelength
                + " blocks wide, under the 8-block floor of the 4-block noise cells") : DataResult.success(filter);
    }

    public DensityFunction input() {
        return input;
    }

    public DensityFunction strength() {
        return strength;
    }

    public NoiseHolder noise() {
        return noise;
    }

    @Override
    public double compute(@NotNull FunctionContext context) {
        double base = input.compute(context);
        double gate = strength.compute(context);
        if (!(gate > 0)) return base;

        int x = context.blockX();
        int y = context.blockY();
        int z = context.blockZ();
        double east = input.compute(new SinglePointContext(x + SAMPLE_DISTANCE, y, z));
        double south = input.compute(new SinglePointContext(x, y, z + SAMPLE_DISTANCE));
        double delta = ErosionFilterMath.getDelta(x, z, toLevel(base), toLevel(east), toLevel(south), gate, seed,
                settings);
        return base + Mth.clamp(delta * settings.verticalScale() / BLOCKS_PER_OFFSET, -MAX_SHIFT, MAX_SHIFT);
    }

    @Override
    public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
        provider.fillAllDirectly(array, this);
    }

    @Override
    public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
        NoiseHolder wired = visitor.visitNoise(noise);
        return visitor.apply(new ErosionFilter(input.mapAll(visitor), strength.mapAll(visitor), wired,
                wired == noise ? seed : getSeed(wired), settings));
    }

    @Override
    public double minValue() {
        return input.minValue() - MAX_SHIFT;
    }

    @Override
    public double maxValue() {
        return input.maxValue() + MAX_SHIFT;
    }

    @Override
    public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }

    private double toLevel(double offset) {
        return (BLOCKS_PER_OFFSET * offset - LEVEL) / settings.verticalScale();
    }
}
