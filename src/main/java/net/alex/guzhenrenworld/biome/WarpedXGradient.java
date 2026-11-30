package net.alex.guzhenrenworld.biome;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.jetbrains.annotations.NotNull;

/**
 * 横坐标先错位再渐变的 {@link XGradient}（{@code guworld:warped_x_gradient}）：按 {@code x + warp} 在
 * {@code [from_x, to_x]} 间线性插值并截断，{@code warp} 为任意密度函数（一般是二维噪声乘幅度），让东西向渐变的分界
 * 线蜿蜒而不是一条南北直线。
 * <ul>
 *   <li>{@code warp} 只应随水平坐标变：渐变挂在 {@code ocean_offset} 钩子里，钩子读在列缓存内。</li>
 *   <li>两端坐标必须不同，理由同 {@link XGradient}。</li>
 * </ul>
 */

public record WarpedXGradient(int fromX, int toX, double fromValue, double toValue, DensityFunction warp)
        implements DensityFunction {

    public static final String ID = "warped_x_gradient";
    private static final int COORDINATE_LIMIT = 30_000_000;
    private static final double VALUE_LIMIT = 1_000_000.0;
    private static final MapCodec<WarpedXGradient> FIELDS = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.intRange(-COORDINATE_LIMIT, COORDINATE_LIMIT).fieldOf("from_x").forGetter(WarpedXGradient::fromX),
            Codec.intRange(-COORDINATE_LIMIT, COORDINATE_LIMIT).fieldOf("to_x").forGetter(WarpedXGradient::toX),
            Codec.doubleRange(-VALUE_LIMIT, VALUE_LIMIT).fieldOf("from_value")
                    .forGetter(WarpedXGradient::fromValue),
            Codec.doubleRange(-VALUE_LIMIT, VALUE_LIMIT).fieldOf("to_value").forGetter(WarpedXGradient::toValue),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("warp").forGetter(WarpedXGradient::warp)
    ).apply(instance, WarpedXGradient::new));
    public static final MapCodec<WarpedXGradient> MAP_CODEC = FIELDS.validate(WarpedXGradient::validate);
    static final KeyDispatchDataCodec<WarpedXGradient> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);

    private static DataResult<WarpedXGradient> validate(WarpedXGradient gradient) {
        return gradient.fromX() == gradient.toX()
                ? DataResult.error(() -> "warped_x_gradient needs from_x != to_x") : DataResult.success(gradient);
    }

    @Override
    public double compute(@NotNull FunctionContext context) {
        return Mth.clampedMap(context.blockX() + warp.compute(context), fromX, toX, fromValue, toValue);
    }

    @Override
    public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
        provider.fillAllDirectly(array, this);
    }

    @Override
    public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
        return visitor.apply(new WarpedXGradient(fromX, toX, fromValue, toValue, warp.mapAll(visitor)));
    }

    @Override
    public double minValue() {
        return Math.min(fromValue, toValue);
    }

    @Override
    public double maxValue() {
        return Math.max(fromValue, toValue);
    }

    @Override
    public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}
