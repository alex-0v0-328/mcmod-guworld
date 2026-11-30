package net.alex.guzhenrenworld.waterways;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import org.jetbrains.annotations.NotNull;

/**
 * 水系规划与河岸过渡使用的刻河前地表高度采样器（定义为最终密度大于零的最高实心方块上方一格），兼给规划查群系的气候采样器。
 * <ul>
 *   <li>基于剥离了水系雕刻外壳的底层最终密度函数（{@link WaterwaysDensity#getUncarved}），通过 {@link GroundScan} 在不
 *       依赖区块插值的情况下直接扫描地表高度；同时将路由中的 {@code flat_cache} 与 {@code cache_2d} 节点替换为记住上一
 *       水平列求值结果的{@link Memo}（前者在 y 0 求值，后者照原上下文），避免同一列垂直扫描时重复计算水平噪声。</li>
 *   <li>⚠ 换节点时按值去重（同原版噪声区块的包装表）：路由是共享子树的有向图（样条坐标、噪声偏移多处引用同一节点），
 *       {@code mapAll} 逐条路径重建，不去重则每处引用各得一份记忆：四域与福地实测 3.9–4.5 万份对 87–93 种，每列二维噪声
 *       实算 430–1,310 次对 41–53 次，单列取高慢 2–4 倍。</li>
 *   <li>{@link #climate()} 同样去重，但按点（x、y、z）记忆、照原上下文求值，结果与 {@code RandomState#sampler()} 逐点
 *       一致；后者剥掉缓存标记，共享节点每处引用各算一遍，查一次群系实测 21–73 µs 对 6–10 µs。不含出生点目标，只供查
 *       群系。</li>
 *   <li>规划阶段调用无猜测值的 {@link #sample(int, int)} 从顶向下扫描；河岸过渡阶段传入预估高度（水面加下切深度）调用带
 *       {@code guess} 的重载，在噪声区块内雕刻时更直接复用当前区块已填充列缓存的地形密度函数副本。</li>
 *   <li>⚠ {@link Memo} 内部持有可变的上次坐标与缓存值，因此每个工作线程必须通过 {@link #terrain} 与 {@link #climate}（
 *       {@link ThreadLocal}）各自持有独立的密度函数树副本，严禁跨线程共享。</li>
 * </ul>
 */

public final class GroundHeights {

    private static final KeyDispatchDataCodec<? extends DensityFunction> FLAT_CACHE =
            DensityFunctions.flatCache(DensityFunctions.zero()).codec();
    private static final KeyDispatchDataCodec<? extends DensityFunction> CACHE_2D =
            DensityFunctions.cache2d(DensityFunctions.zero()).codec();

    private final ThreadLocal<DensityFunction> terrain;
    private final ThreadLocal<Climate.Sampler> climate;
    private final GroundScan scan;

    public GroundHeights(NoiseRouter router, int minY, int topY) {
        DensityFunction finalDensity = WaterwaysDensity.getUncarved(router);
        this.terrain = ThreadLocal.withInitial(() -> finalDensity.mapAll(memoizer(false)));
        this.climate = ThreadLocal.withInitial(() -> {
            DensityFunction.Visitor visitor = memoizer(true);
            return new Climate.Sampler(router.temperature().mapAll(visitor), router.vegetation().mapAll(visitor),
                    router.continents().mapAll(visitor), router.erosion().mapAll(visitor),
                    router.depth().mapAll(visitor), router.ridges().mapAll(visitor), List.of());
        });
        this.scan = new GroundScan(minY, topY);
    }

    public int sample(int x, int z) {
        return scan.sample(GroundHeights::isSolid, terrain.get(), x, z);
    }

    public int sample(int x, int z, int guess) {
        return sample(terrain.get(), x, z, guess);
    }

    public int sample(DensityFunction density, int x, int z, int guess) {
        return scan.sample(GroundHeights::isSolid, density, x, z, guess);
    }

    public Climate.Sampler climate() {
        return climate.get();
    }

    private static boolean isSolid(DensityFunction density, int x, int y, int z) {
        return density.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0;
    }

    private static DensityFunction.Visitor memoizer(boolean point) {
        Map<DensityFunction, DensityFunction> shared = new HashMap<>();
        return function -> shared.computeIfAbsent(function, key -> memoize(key, point));
    }

    private static DensityFunction memoize(DensityFunction function, boolean point) {
        if (!(function instanceof DensityFunctions.MarkerOrMarked marker)) return function;
        if (marker.codec() == FLAT_CACHE) return new Memo(marker.wrapped(), point ? Memo.Kind.POINT : Memo.Kind.FLAT);
        if (marker.codec() == CACHE_2D) return new Memo(marker.wrapped(), point ? Memo.Kind.POINT : Memo.Kind.COLUMN);
        return function;
    }

    private static final class Memo implements DensityFunction {

        private final DensityFunction wrapped;
        private final Kind kind;
        private int lastX = Integer.MIN_VALUE;
        private int lastY;
        private int lastZ;
        private double last;

        private Memo(DensityFunction wrapped, Kind kind) {
            this.wrapped = wrapped;
            this.kind = kind;
        }

        @Override
        public double compute(@NotNull FunctionContext context) {
            int x = context.blockX();
            int y = kind == Kind.POINT ? context.blockY() : 0;
            int z = context.blockZ();
            if (x != lastX || y != lastY || z != lastZ) {
                last = wrapped.compute(kind == Kind.FLAT ? new SinglePointContext(x, 0, z) : context);
                lastX = x;
                lastY = y;
                lastZ = z;
            }
            return last;
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            provider.fillAllDirectly(array, this);
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            return visitor.apply(new Memo(wrapped.mapAll(visitor), kind));
        }

        @Override
        public double minValue() {
            return wrapped.minValue();
        }

        @Override
        public double maxValue() {
            return wrapped.maxValue();
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return wrapped.codec();
        }

        private enum Kind { FLAT, COLUMN, POINT }
    }
}
