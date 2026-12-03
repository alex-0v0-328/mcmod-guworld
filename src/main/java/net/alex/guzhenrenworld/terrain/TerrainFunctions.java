package net.alex.guzhenrenworld.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Arrays;
import java.util.Set;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.RandomState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 移植地形用到的自定义密度函数类型及其注册：旋钮三种、倒数与共享包装（{@link SharedSubtree}）。
 * <ul>
 *   <li>旋钮取代 Tectonic 的配置函数（{@code tectonic:config_constant}、{@code config_noise}、{@code config_clamp}，
 *       移植脚本 {@code tools/port_terrain.py} 改名）：Tectonic 在解码时读全局配置，六个维度共用一份数据就只能有一套值；
 *       这里保留键，建维度的 {@code RandomState} 前由 {@link Regions#getWired} 用 {@link Wiring} 走一遍路由，按该维度的
 *       {@link Region} 换成常量。</li>
 *   <li>{@link Knob}（{@code guworld:knob}）换成常量；{@link KnobNoise}（{@code guworld:knob_noise}）换成原版
 *       {@code shifted_noise} 乘倍率加偏移；{@link KnobClamp}（{@code guworld:knob_clamp}）先换上下限再夹成原版
 *       {@code clamp}。别的访问者（没经 {@link Wiring}）取 Tectonic 默认值，同 Tectonic 本身。</li>
 *   <li>{@link Wiring} 带上 {@code RandomState} 时还给噪声接上该维度的实例（{@code RiverPlacements} 在放置时取样密度函数用），
 *       不带时只换旋钮（建 {@code RandomState} 之前）。</li>
 *   <li>{@link Wiring} 顺带剥掉具名引用（{@code HolderHolder}，只转交；JFR 里自耗约 6%），并把取值区间收成一点的
 *       二元运算折成常数：开关旋钮为 0 时（如 {@code lava_tunnels}）整条
 *       {@code mul(开关, 分支)} 变常数，分支不再算；原版不折乘 0。只折二元运算，不碰标记（{@code beardifier} 的区间
 *       也是一点，折掉就没了结构地基）。</li>
 *   <li>{@link Ramp}（{@code guworld:ramp}）：沿 x 或 z 在疆域两端之间线性渐变的值；域里某个旋钮（或噪声偏移）设了渐变
 *       （{@code Region#ramps}）时接线换上它而不是常量，数据文件里不出现。</li>
 *   <li>{@link Invert}（{@code guworld:invert}）取倒数，照 Tectonic {@code tectonic:invert}，只用在洞穴深度截断。</li>
 *   <li>⚠ 解码时的取值范围按默认值算；样条与二元运算在 {@code mapAll} 里按换上的常量重算，原版 {@code clamp} 的上下限是
 *       字段，所以 {@link KnobClamp} 必须先换上下限再建 {@code clamp}。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class TerrainFunctions {

    private TerrainFunctions() {}

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id("knob"), () -> Knob.CODEC.codec());
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id("knob_noise"), () -> KnobNoise.CODEC.codec());
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id("knob_clamp"), () -> KnobClamp.CODEC.codec());
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id("invert"), () -> Invert.CODEC.codec());
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id("ramp"), () -> Ramp.CODEC.codec());
        event.register(Registries.DENSITY_FUNCTION_TYPE, GuWorld.id(SharedSubtree.ID), () -> SharedSubtree.MAP_CODEC);
    }

    private static Region getRegion(DensityFunction.Visitor visitor) {
        return visitor instanceof Wiring wiring ? wiring.region() : null;
    }

    private static DensityFunction getValue(Region region, String key, double constant) {
        Region.Ramp ramp = region.ramps().get(key);
        if (ramp == null) return DensityFunctions.constant(constant);
        if (region.borderSize() <= 0) throw new IllegalStateException(region.name() + " has a ramp but no border");
        return new Ramp(ramp.axis() == Region.Axis.X, ramp.from(), ramp.to(), region.borderSize() / 2);
    }

    //region Wiring [接线]

    public record Wiring(Region region, @Nullable RandomState random) implements DensityFunction.Visitor {

        private static final DensityFunction SAMPLE = DensityFunctions.blendAlpha();
        private static final Set<Class<?>> ARITHMETIC = Set.of(DensityFunctions.mul(SAMPLE, SAMPLE).getClass(),
                DensityFunctions.mul(DensityFunctions.constant(2.0), SAMPLE).getClass());

        @Override
        public @NotNull DensityFunction apply(@NotNull DensityFunction function) {
            if (function instanceof DensityFunctions.HolderHolder(var held)) return held.value();
            boolean collapsed = function.minValue() == function.maxValue() && Double.isFinite(function.minValue());
            return collapsed && ARITHMETIC.contains(function.getClass())
                    ? DensityFunctions.constant(function.minValue()) : function;
        }

        @Override
        public @NotNull DensityFunction.NoiseHolder visitNoise(@NotNull DensityFunction.NoiseHolder noise) {
            if (random == null) return noise;
            return new DensityFunction.NoiseHolder(noise.noiseData(),
                    random.getOrCreateNoise(noise.noiseData().unwrapKey().orElseThrow()));
        }
    }

    //endregion

    //region Knobs [旋钮]

    public record Knob(String key, double value) implements DensityFunction {

        static final KeyDispatchDataCodec<Knob> CODEC = KeyDispatchDataCodec.of(Codec.STRING.fieldOf("key")
                .xmap(key -> new Knob(key, Region.getDefault(key)), Knob::key));

        @Override
        public double compute(@NotNull FunctionContext context) {
            return value;
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            Arrays.fill(array, value);
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            Region region = getRegion(visitor);
            return visitor.apply(region == null ? DensityFunctions.constant(value)
                    : getValue(region, key, region.getKnob(key)));
        }

        @Override
        public double minValue() {
            return value;
        }

        @Override
        public double maxValue() {
            return value;
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return CODEC;
        }
    }

    public record KnobNoise(String key, NoiseHolder noise, DensityFunction shiftX, DensityFunction shiftZ)
            implements DensityFunction {

        static final KeyDispatchDataCodec<KnobNoise> CODEC = KeyDispatchDataCodec.of(RecordCodecBuilder.mapCodec(
                instance -> instance.group(
                        Codec.STRING.validate(key -> {
                            Region.getDefaultNoise(key);
                            return DataResult.success(key);
                        }).fieldOf("key").forGetter(KnobNoise::key),
                        NoiseHolder.CODEC.fieldOf("noise").forGetter(KnobNoise::noise),
                        DensityFunction.HOLDER_HELPER_CODEC.fieldOf("shift_x").forGetter(KnobNoise::shiftX),
                        DensityFunction.HOLDER_HELPER_CODEC.fieldOf("shift_z").forGetter(KnobNoise::shiftZ))
                        .apply(instance, KnobNoise::new)));

        private DensityFunction expand(Region.Noise state, DensityFunction offset) {
            return DensityFunctions.add(DensityFunctions.mul(
                    DensityFunctions.shiftedNoise2d(shiftX, shiftZ, state.scale(), noise.noiseData()),
                    DensityFunctions.constant(state.multiplier())), offset);
        }

        private DensityFunction expand(Region.Noise state) {
            return expand(state, DensityFunctions.constant(state.offset()));
        }

        @Override
        public double compute(@NotNull FunctionContext context) {
            return expand(Region.getDefaultNoise(key)).compute(context);
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            provider.fillAllDirectly(array, this);
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            Region region = getRegion(visitor);
            if (region == null) return expand(Region.getDefaultNoise(key)).mapAll(visitor);
            Region.Noise state = region.getNoise(key);
            return expand(state, getValue(region, key, state.offset())).mapAll(visitor);
        }

        @Override
        public double minValue() {
            return -maxValue();
        }

        @Override
        public double maxValue() {
            Region.Noise state = Region.getDefaultNoise(key);
            return noise.maxValue() * Math.abs(state.multiplier()) + Math.abs(state.offset());
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return CODEC;
        }
    }

    public record KnobClamp(DensityFunction input, DensityFunction min, DensityFunction max)
            implements DensityFunction {

        static final KeyDispatchDataCodec<KnobClamp> CODEC = KeyDispatchDataCodec.of(RecordCodecBuilder.mapCodec(
                instance -> instance.group(
                        DensityFunction.HOLDER_HELPER_CODEC.fieldOf("input").forGetter(KnobClamp::input),
                        DensityFunction.HOLDER_HELPER_CODEC.fieldOf("min").forGetter(KnobClamp::min),
                        DensityFunction.HOLDER_HELPER_CODEC.fieldOf("max").forGetter(KnobClamp::max))
                        .apply(instance, KnobClamp::new)));

        @Override
        public double compute(@NotNull FunctionContext context) {
            return Math.min(Math.max(input.compute(context), min.compute(context)), max.compute(context));
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            provider.fillAllDirectly(array, this);
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            DensityFunction low = min.mapAll(visitor);
            DensityFunction high = max.mapAll(visitor);
            return visitor.apply(input.mapAll(visitor).clamp(low.maxValue(), high.minValue()));
        }

        @Override
        public double minValue() {
            return min.minValue();
        }

        @Override
        public double maxValue() {
            return max.maxValue();
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return CODEC;
        }
    }

    //endregion

    //region Ramp [渐变]

    public record Ramp(boolean alongX, double from, double to, double half) implements DensityFunction.SimpleFunction {

        static final KeyDispatchDataCodec<Ramp> CODEC = KeyDispatchDataCodec.of(RecordCodecBuilder.mapCodec(
                instance -> instance.group(
                        Codec.BOOL.fieldOf("along_x").forGetter(Ramp::alongX),
                        Codec.DOUBLE.fieldOf("from").forGetter(Ramp::from),
                        Codec.DOUBLE.fieldOf("to").forGetter(Ramp::to),
                        Codec.DOUBLE.fieldOf("half").forGetter(Ramp::half))
                        .apply(instance, Ramp::new)));

        @Override
        public double compute(@NotNull FunctionContext context) {
            int coordinate = alongX ? context.blockX() : context.blockZ();
            return Mth.lerp(Mth.clamp((coordinate + half) / (half * 2), 0.0, 1.0), from, to);
        }

        @Override
        public double minValue() {
            return Math.min(from, to);
        }

        @Override
        public double maxValue() {
            return Math.max(from, to);
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return CODEC;
        }
    }

    //endregion

    //region Invert [倒数]

    public record Invert(DensityFunction argument, double minValue, double maxValue) implements DensityFunction {

        static final KeyDispatchDataCodec<Invert> CODEC = KeyDispatchDataCodec.of(
                DensityFunction.HOLDER_HELPER_CODEC.fieldOf("argument").xmap(Invert::of, Invert::argument));

        static Invert of(DensityFunction argument) {
            double low = argument.minValue();
            double high = argument.maxValue();
            return low < 0.0 && high > 0.0
                    ? new Invert(argument, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)
                    : new Invert(argument, 1.0 / high, 1.0 / low);
        }

        @Override
        public double compute(@NotNull FunctionContext context) {
            return 1.0 / argument.compute(context);
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            argument.fillArray(array, provider);
            for (int i = 0; i < array.length; i++) array[i] = 1.0 / array[i];
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            return visitor.apply(of(argument.mapAll(visitor)));
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return CODEC;
        }
    }

    //endregion
}
