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
 *       深度在地表深度小于 {@code shell} 时取地表深度，深于 {@code shell + fade} 时取 Tectonic 深度与
 *       {@code min(地表深度, 0.2)} 中的较大者，其间把两种取法得出的洞穴密度按平滑插值过渡（不是插深度）。较大者让山芯
 *       （壳下、Tectonic 洞穴带以上）也按正常洞穴密度算，不再有截断斜坡造成的实心层：南疆偏移地面高，壳底正好落在
 *       Tectonic 截断 0.1–0.2 上，壳里的洞与下面的洞网被一层 16–25 格的实心隔开。截断为 0 时不算内层，内层每点最多算
 *       一次。</li>
 *   <li>竖井列：地表深度不小于 {@code reach}（洞口带以下）时，按 {@code shafts} 在 {@code [shaft_from, shaft_to]} 的
 *       位置（0–1）把洞穴密度减去 {@code shaft_bias} 倍该值：Tectonic 的奶酪洞在山体高度上几乎全为正（实心），这样只在
 *       这些列里让洞变大、上下连通。</li>
 *   <li>洞口：偏移样条不低于 {@code raised}、地表深度不小于 0，且地表深度小于 {@code reach} 或 Tectonic 深度小于
 *       {@code tunnel_depth} 时，再与 {@code entrance_scale × (entrances + entrance_offset)} 取小（负偏移多开，洞口带与
 *       下面的隧道一起放宽；正偏移少开，只收 {@code reach} 以内的洞口带，隧道不变）：原版洞口的意面隧道穿过实心
 *       山芯，把地表洞口接到下面的 Tectonic 洞网。</li>
 *   <li>为什么写成一个类：同样的式子用原版密度函数拼，地表深度要引用四次；建噪声区块时每处引用都把地形密度整棵子树
 *       映射一遍（日志里多出十几万条「non-overlapping inputs」警告），这里每个输入只引用一次。</li>
 * </ul>
 */

public record SurfaceCaveBlend(DensityFunction surfaceDepth, DensityFunction depth, DensityFunction inner,
        DensityFunction entrances, DensityFunction offset, double shell, double fade, double reach, double raised,
        double entranceScale, double entranceOffset, double tunnelDepth, DensityFunction shafts, double shaftFrom,
        double shaftTo, double shaftBias) implements DensityFunction {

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
            Codec.doubleRange(0.0, LIMIT).fieldOf("fade").forGetter(SurfaceCaveBlend::fade),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("reach").forGetter(SurfaceCaveBlend::reach),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("raised").forGetter(SurfaceCaveBlend::raised),
            Codec.doubleRange(0.0, LIMIT).fieldOf("entrance_scale").forGetter(SurfaceCaveBlend::entranceScale),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("entrance_offset").forGetter(SurfaceCaveBlend::entranceOffset),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("tunnel_depth").forGetter(SurfaceCaveBlend::tunnelDepth),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("shafts").forGetter(SurfaceCaveBlend::shafts),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("shaft_from").forGetter(SurfaceCaveBlend::shaftFrom),
            Codec.doubleRange(-LIMIT, LIMIT).fieldOf("shaft_to").forGetter(SurfaceCaveBlend::shaftTo),
            Codec.doubleRange(0.0, LIMIT).fieldOf("shaft_bias").forGetter(SurfaceCaveBlend::shaftBias)
    ).apply(instance, SurfaceCaveBlend::new));
    static final KeyDispatchDataCodec<SurfaceCaveBlend> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);

    @Override
    public double compute(@NotNull FunctionContext context) {
        double surface = surfaceDepth.compute(context);
        double tectonic = surface < shell && surface < reach ? Double.NaN : depth.compute(context);
        double deep = Double.isNaN(tectonic) ? tectonic : Math.max(tectonic, Math.min(surface, SPLINE_TO));
        double[] innerValue = {Double.NaN};
        double caves;
        if (surface < shell) {
            caves = getCaves(surface, innerValue, context);
        } else if (surface < shell + fade) {
            double t = (surface - shell) / fade;
            double weight = t * t * (3 - 2 * t);
            caves = getCaves(surface, innerValue, context) * (1 - weight)
                    + getCaves(deep, innerValue, context) * weight;
        } else {
            caves = getCaves(deep, innerValue, context);
        }
        if (surface >= reach) {
            double shaft = Mth.clamp((shafts.compute(context) - shaftFrom) / (shaftTo - shaftFrom), 0.0, 1.0);
            if (shaft > 0.0) {
                caves -= shaftBias * shaft;
            }
        }
        if (surface >= 0.0 && (surface < reach || tectonic < tunnelDepth) && offset.compute(context) >= raised) {
            double shift = surface < reach ? entranceOffset : Math.min(entranceOffset, 0.0);
            caves = Math.min(caves, entranceScale * (entrances.compute(context) + shift));
        }
        return caves;
    }

    private double getCaves(double reached, double[] innerValue, FunctionContext context) {
        double cutoff = Mth.clamp(CUTOFF_RATE * (reached - SPLINE_FROM), 0.0, 1.0);
        if (cutoff == 0.0) return getSpline(reached) * BASE;
        if (Double.isNaN(innerValue[0])) innerValue[0] = inner.compute(context);
        return getSpline(reached) * (BASE + cutoff * (innerValue[0] - BASE));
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
                inner.mapAll(visitor), entrances.mapAll(visitor), offset.mapAll(visitor), shell, fade, reach, raised,
                entranceScale, entranceOffset, tunnelDepth, shafts.mapAll(visitor), shaftFrom, shaftTo, shaftBias));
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
