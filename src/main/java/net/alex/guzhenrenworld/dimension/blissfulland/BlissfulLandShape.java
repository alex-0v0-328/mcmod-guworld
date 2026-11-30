package net.alex.guzhenrenworld.dimension.blissfulland;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Arrays;
import java.util.Optional;
import net.alex.guzhenrenworld.waterways.WaterwaysDensity;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseRouter;
import org.jetbrains.annotations.NotNull;

/**
 * 福地路由的湖（{@code guworld:blissful_shape}）：一个类按 {@link Kind} 包住路由的最终密度与初估密度，把湖斑块里的地形
 * 压到只随水平位置变的湖顶面，数值见 {@link BlissfulLandTerrain}。
 * <ul>
 *   <li>湖形：湖泊噪声叠两层细节（{@link BlissfulLandTerrain#DETAIL}、{@link BlissfulLandTerrain#DETAIL_FINE}，波长
 *       各为一半、四分之一），等于 {@link BlissfulLandTerrain#LAKE_EDGE} 处是水线，细节让水线出湾和岬。</li>
 *   <li>剖面按到水线的距离定（噪声值之差除以梯度，梯度由 {@link BlissfulLandTerrain#PROBE} 格外两点差分；水线附近准，
 *       远处只偏大偏小不变号）：水线外 {@link BlissfulLandTerrain#BANK} 格内是岸坡，从不削的高度降到水面；水线内
 *       {@link BlissfulLandTerrain#SHELF} 格是浅滩，深 0 到 {@link BlissfulLandTerrain#SHELF_DEPTH} 格；再往里
 *       {@link BlissfulLandTerrain#DROP} 格降到 {@link BlissfulLandTerrain#LAKE_BED}，之后是平底。深水处小岛噪声高的
 *       地方抬出水面（{@link BlissfulLandTerrain#ISLET_TOP}）。</li>
 *   <li>{@link Kind#FINAL}：水线外 {@code min(原值, 顶面)} 只削不填，顶面 = {@link BlissfulLandTerrain#SLOPE} ×
 *       (湖顶 − y)；水线内湖顶下 {@link BlissfulLandTerrain#FILL} 格以上直接取顶面，原地形比湖底低的坑也填平（只削
 *       时湖底深浅斑驳），更深处不动，洞穴照旧。{@link Kind#INITIAL}：一律 {@code min}，湖顶再低
 *       {@link BlissfulLandTerrain#LAKE_FLAG} 格并加上 {@link BlissfulLandTerrain#PRELIMINARY}。</li>
 *   <li>{@link #find} 从路由里取出已带种子的本类实例，{@link #getInside} 给一列到水线的距离（水线内为正；不在低地
 *       或离湖太远为 NaN），湖岸地物用它认湖。</li>
 *   <li>⚠ {@link #getCap} 把“填”与“只削”编进同一个数：只削的湖顶加了 {@link #CUT}，取用时先拆开。</li>
 *   <li>⚠ 偏移是 {@code flat_cache}，噪声区块里每 4×4 列只有一个值；逐列直接取，估面成 4 格台阶，陡岸被切出贴 4 格线的
 *       直壁，所以噪声区块里取四角双线性插值（{@link #getOffset}）。</li>
 *   <li>为什么写成一个类：同样的式子用原版密度函数拼，二维辅助函数共用的子树在建噪声区块时会逐个展开映射， Tectonic 的
 *       偏移样条每区块要重复映射十来次，实测噪声填充从 34 慢到 84 ms/区块；这里偏移样条和原路由各只引用一次。</li>
 *   <li>列缓存：一区块 16×16 列各占一槽，存湖顶；原版按单元逐格填，相邻两格不在同一列，只记上一列命中不了。</li>
 *   <li>⚠ 列缓存只在上下文是噪声区块时用：噪声区块只求值它自己映射出的那份实例，那份只属于一个区块、一个线程；路由里的
 *       原实例会被多个线程单点求值，不缓存。</li>
 * </ul>
 */

public final class BlissfulLandShape implements DensityFunction {

    public static final String ID = "blissful_shape";
    private static final double LIMIT = 2048.0;
    private static final double CUT = 4096.0;
    private static final double DETAIL_SLICE = 517.0;
    private static final double ISLET_SLICE = 2063.0;
    private static final int COLUMN_BITS = 4;
    private static final int COLUMNS = 1 << (2 * COLUMN_BITS);
    private static final int COLUMN_MASK = (1 << COLUMN_BITS) - 1;
    private static final int QUART = 4;
    public static final MapCodec<BlissfulLandShape> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Kind.CODEC.fieldOf("kind").forGetter(shape -> shape.kind),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("argument").forGetter(shape -> shape.argument),
            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("offset").forGetter(shape -> shape.offset),
            NoiseHolder.CODEC.fieldOf("lakes").forGetter(shape -> shape.lakes)
    ).apply(instance, BlissfulLandShape::new));
    static final KeyDispatchDataCodec<BlissfulLandShape> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);

    private final Kind kind;
    private final DensityFunction argument;
    private final DensityFunction offset;
    private final NoiseHolder lakes;
    private int[] cachedX;
    private int[] cachedZ;
    private double[] cachedCap;

    public BlissfulLandShape(Kind kind, DensityFunction argument, DensityFunction offset, NoiseHolder lakes) {
        this.kind = kind;
        this.argument = argument;
        this.offset = offset;
        this.lakes = lakes;
    }

    @Override
    public double compute(@NotNull FunctionContext context) {
        return shape(argument.compute(context), context);
    }

    @Override
    public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
        argument.fillArray(array, provider);
        for (int index = 0; index < array.length; index++) {
            array[index] = shape(array[index], provider.forIndex(index));
        }
    }

    @Override
    public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
        return visitor.apply(new BlissfulLandShape(kind, argument.mapAll(visitor), offset.mapAll(visitor),
                visitor.visitNoise(lakes)));
    }

    @Override
    public double minValue() {
        return Math.min(argument.minValue(), -BlissfulLandTerrain.SLOPE * LIMIT);
    }

    @Override
    public double maxValue() {
        return argument.maxValue();
    }

    @Override
    public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }

    private double shape(double value, FunctionContext context) {
        double packed = context instanceof NoiseChunk ? getCachedCap(context) : getCap(context);
        if (packed == Double.POSITIVE_INFINITY) return value;

        boolean filled = packed < CUT / 2;
        double capLevel = filled ? packed : packed - CUT;
        double threshold = kind == Kind.INITIAL ? BlissfulLandTerrain.PRELIMINARY : 0.0;
        double top = BlissfulLandTerrain.SLOPE * (capLevel - context.blockY()) + threshold;
        return filled && context.blockY() > capLevel - BlissfulLandTerrain.FILL ? top : Math.min(value, top);
    }

    private double getCachedCap(FunctionContext context) {
        if (cachedX == null) {
            cachedX = new int[COLUMNS];
            cachedZ = new int[COLUMNS];
            cachedCap = new double[COLUMNS];
            Arrays.fill(cachedX, Integer.MIN_VALUE);
        }
        int x = context.blockX();
        int z = context.blockZ();
        int slot = (x & COLUMN_MASK) << COLUMN_BITS | (z & COLUMN_MASK);
        if (cachedX[slot] != x || cachedZ[slot] != z) {
            cachedCap[slot] = getCap(context);
            cachedX[slot] = x;
            cachedZ[slot] = z;
        }
        return cachedCap[slot];
    }

    private double getCap(FunctionContext context) {
        int x = context.blockX();
        int z = context.blockZ();
        if (lakes.getValue(x, 0, z) < BlissfulLandTerrain.LAKE_EDGE - BlissfulLandTerrain.LAKE_REACH) {
            return Double.POSITIVE_INFINITY;
        }
        double estimate = BlissfulLandTerrain.OFFSET_ZERO + BlissfulLandTerrain.BLOCKS_PER_OFFSET
                * getOffset(context);
        double lowland = getRamp(estimate, BlissfulLandTerrain.LOWLAND_FADE, BlissfulLandTerrain.LOWLAND_TOP);
        if (lowland <= 0) return Double.POSITIVE_INFINITY;

        double inside = getDistance(x, z);
        if (inside <= -BlissfulLandTerrain.BANK) return Double.POSITIVE_INFINITY;

        double open = estimate + BlissfulLandTerrain.SHORE + BlissfulLandTerrain.SHORE_RISE;
        double target = lowland * (getProfile(x, z, inside, estimate) - open) + open;
        if (kind == Kind.INITIAL) {
            target -= BlissfulLandTerrain.LAKE_FLAG * lowland * getRamp(inside, -BlissfulLandTerrain.BANK / 2, 0);
        }
        return inside >= 0 && lowland >= 1 ? target : target + CUT;
    }

    private double getOffset(FunctionContext context) {
        if (!(context instanceof NoiseChunk)) return offset.compute(context);
        int x = context.blockX();
        int z = context.blockZ();
        int west = x & -QUART;
        int north = z & -QUART;
        return Mth.lerp2((x - west) / (double) QUART, (z - north) / (double) QUART, getCorner(west, north),
                getCorner(west + QUART, north), getCorner(west, north + QUART), getCorner(west + QUART, north + QUART));
    }

    private double getCorner(int x, int z) {
        return offset.compute(new SinglePointContext(x, 0, z));
    }

    public static Optional<BlissfulLandShape> find(NoiseRouter router) {
        DensityFunction function = WaterwaysDensity.find(router).map(WaterwaysDensity::argument)
                .orElse(router.finalDensity());
        while (function instanceof DensityFunctions.HolderHolder(var held)) {
            function = held.value();
        }
        return function instanceof BlissfulLandShape shape ? Optional.of(shape) : Optional.empty();
    }

    public double getInside(int x, int z) {
        if (lakes.getValue(x, 0, z) < BlissfulLandTerrain.LAKE_EDGE - BlissfulLandTerrain.LAKE_REACH) return Double.NaN;

        double estimate = BlissfulLandTerrain.OFFSET_ZERO + BlissfulLandTerrain.BLOCKS_PER_OFFSET
                * offset.compute(new DensityFunction.SinglePointContext(x, 0, z));
        return estimate > BlissfulLandTerrain.LOWLAND_TOP ? Double.NaN : getDistance(x, z);
    }

    private double getDistance(int x, int z) {
        double value = getField(x, z);
        double slope = Math.max(BlissfulLandTerrain.MIN_GRADIENT, Math.hypot(
                getField(x + BlissfulLandTerrain.PROBE, z) - value,
                getField(x, z + BlissfulLandTerrain.PROBE) - value) / BlissfulLandTerrain.PROBE);
        return (value - BlissfulLandTerrain.LAKE_EDGE) / slope;
    }

    private double getField(int x, int z) {
        return lakes.getValue(x, 0, z) + BlissfulLandTerrain.DETAIL * lakes.getValue(2 * x, DETAIL_SLICE, 2 * z)
                + BlissfulLandTerrain.DETAIL_FINE * lakes.getValue(4 * x, 2 * DETAIL_SLICE, 4 * z);
    }

    private double getProfile(int x, int z, double inside, double estimate) {
        double water = BlissfulLandTerrain.WATERLINE;
        if (inside < 0) {
            double out = -inside / BlissfulLandTerrain.BANK;
            return water + (estimate + BlissfulLandTerrain.SHORE - water) * out
                    + BlissfulLandTerrain.SHORE_RISE * out * out;
        }
        double shelf = water - BlissfulLandTerrain.SHELF_DEPTH;
        if (inside < BlissfulLandTerrain.SHELF) return water + (shelf - water) * inside / BlissfulLandTerrain.SHELF;

        double fall = getRamp(inside, BlissfulLandTerrain.SHELF, BlissfulLandTerrain.SHELF + BlissfulLandTerrain.DROP);
        double bed = shelf + fall * fall * (3 - 2 * fall) * (BlissfulLandTerrain.LAKE_BED - shelf);
        if (inside < BlissfulLandTerrain.ISLET_INSET) return bed;

        double islet = getRamp(lakes.getValue(3 * x, ISLET_SLICE, 3 * z), BlissfulLandTerrain.ISLET_FROM,
                BlissfulLandTerrain.ISLET_FULL);
        return bed + islet * (BlissfulLandTerrain.ISLET_TOP - bed);
    }

    private static double getRamp(double value, double from, double to) {
        return Math.clamp((value - from) / (to - from), 0.0, 1.0);
    }

    public enum Kind implements StringRepresentable {
        FINAL("final"),
        INITIAL("initial");

        public static final Codec<Kind> CODEC = StringRepresentable.fromEnum(Kind::values);

        private final String name;

        Kind(String name) {
            this.name = name;
        }

        @Override
        public @NotNull String getSerializedName() {
            return name;
        }
    }
}
