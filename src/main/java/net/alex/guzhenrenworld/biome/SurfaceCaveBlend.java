package net.alex.guzhenrenworld.biome;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.jetbrains.annotations.NotNull;

/**
 * 贴地洞穴的合成密度函数（{@code guworld:surface_caves}），由 {@link SurfaceCaves} 代替移植洞穴 {@code tectonic/caves}；
 * 规则与数值见 {@link SurfaceCaves}。
 * <ul>
 *   <li>移植洞穴是 {@code spline(深度) × (0.2 + 截断(深度) × (内层 − 0.2))}：样条在深度 0.1、0.2 处取 10、1（导数 0），
 *       截断为 {@code clamp(10 × (深度 − 0.1), 0, 1)}，{@code inner} 是那一层的奶酪、意面、柱子组合。本类照式计算，
 *       深度在地表深度小于 {@code shell} 时取地表深度，否则取 Tectonic 深度；截断为 0 时不算内层。</li>
 *   <li>洞口：地表深度在 {@code [0, reach)} 且偏移样条不低于 {@code raised} 时，再与
 *       {@code entrance_scale × entrances} 取小。</li>
 *   <li>为什么写成一个类：同样的式子用原版密度函数拼，地表深度要引用四次；建噪声区块时每处引用都把地形密度整棵子树
 *       映射一遍（日志里多出十几万条「non-overlapping inputs」警告），这里每个输入只引用一次。</li>
 * </ul>
 */

public record SurfaceCaveBlend(DensityFunction surfaceDepth, DensityFunction depth, DensityFunction inner,
        DensityFunction entrances, DensityFunction offset, double shell, double reach, double raised,
        double entranceScale) implements DensityFunction {

    public static final String ID = "surface_caves";
    private static final double SPLINE_FROM = 0.1;
    private static final double SPLINE_TO = 0.2;
    private static final double SPLINE_NEAR = 10.0;
    private static final double SPLINE_FAR = 1.0;
    private static final double BASE = 0.2;
    private static final double CUTOFF_RATE = 10.0;
    private static final double LIMIT = 1e6;
    public static final MapCodec<SurfaceCaveBlend> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("surface_depth").forGetter(SurfaceCaveBlend::surfaceDepth),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("depth").forGetter(SurfaceCaveBlend::depth),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("inner").forGetter(SurfaceCaveBlend::inner),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("entrances").forGetter(SurfaceCaveBlend::entrances),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("offset").forGetter(SurfaceCaveBlend::offset),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("shell").forGetter(SurfaceCaveBlend::shell),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("reach").forGetter(SurfaceCaveBlend::reach),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("raised").forGetter(SurfaceCaveBlend::raised),
            Codec.doubleRange(0.0, LIMIT).fieldOf("entrance_scale").forGetter(SurfaceCaveBlend::entranceScale)
    ).apply(instance, SurfaceCaveBlend::new));
    static final KeyDispatchDataCodec<SurfaceCaveBlend> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);

    @Override
    public double compute(@NotNull FunctionContext context) {
        double surface = surfaceDepth.compute(context);
        double reached = surface < shell ? surface : depth.compute(context);
        double cutoff = Mth.clamp(CUTOFF_RATE * (reached - SPLINE_FROM), 0.0, 1.0);
        double caves = getSpline(reached) * (BASE + (cutoff == 0.0 ? 0.0 : cutoff * (inner.compute(context) - BASE)));
        if (surface >= 0.0 && surface < reach && offset.compute(context) >= raised) {
            caves = Math.min(caves, entranceScale * entrances.compute(context));
        }
        return caves;
    }

    private static double getSpline(double depth) {
        if (depth <= SPLINE_FROM) return SPLINE_NEAR;
        if (depth >= SPLINE_TO) return SPLINE_FAR;
        double t = (depth - SPLINE_FROM) / (SPLINE_TO - SPLINE_FROM);
        return SPLINE_NEAR + (SPLINE_FAR - SPLINE_NEAR) * t * t * (3 - 2 * t);
    }

    @Override
    public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
        provider.fillAllDirectly(array, this);
    }

    @Override
    public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
        return visitor.apply(new SurfaceCaveBlend(surfaceDepth.mapAll(visitor), depth.mapAll(visitor),
                inner.mapAll(visitor), entrances.mapAll(visitor), offset.mapAll(visitor), shell, reach, raised,
                entranceScale));
    }

    @Override
    public double minValue() {
        double low = Math.min(BASE, inner.minValue());
        return Math.min(Math.min(low * SPLINE_NEAR, low * SPLINE_FAR), entranceScale * entrances.minValue());
    }

    @Override
    public double maxValue() {
        double high = Math.max(BASE, inner.maxValue());
        return Math.max(high * SPLINE_NEAR, high * SPLINE_FAR);
    }

    @Override
    public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}
