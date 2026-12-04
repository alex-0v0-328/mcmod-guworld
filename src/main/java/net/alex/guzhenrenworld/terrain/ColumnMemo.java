package net.alex.guzhenrenworld.terrain;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import org.jetbrains.annotations.NotNull;

/**
 * 按列或按点记忆的密度函数改写：路由里的 {@code flat_cache}、{@code cache_2d} 换成记住上一次坐标的 {@link Memo}，同一列（或
 * 同一点）重复读的子树只算一次；结果与原函数逐点一致。
 * <ul>
 *   <li>{@link #memoizer}：按值去重的访问者（路由是共享子树的有向图，不去重则每处引用各得一份记忆）。列记忆（{@code false}）
 *       给按列扫描地面用（{@code dimension.blissfulland.GroundHeights}）；点记忆（{@code true}）给气候取样器用。</li>
 *   <li>{@link #memoizeSampler}：把 {@code RandomState} 气候取样器的六个参数就地换成按点记忆的。原版取样器剥掉缓存标记，
 *       六个气候参数共用的子树（Tectonic 的大陆、侵蚀、样条链）每个参数各算一遍；{@code /locate biome}、出生点、结构群系
 *       判断都走它。区块生成填群系用 {@code NoiseChunk} 自带的缓存取样器，不受影响。</li>
 *   <li>⚠ {@link Memo} 带可变的上次坐标：每个线程一棵记忆树（{@link ThreadLocal}），六个参数共用这一棵。</li>
 *   <li>⚠ 只换参数、不换取样器实例：别的模组在 {@code RandomState} 构造尾往取样器上挂状态（Forgified Fabric API 的
 *       种子，{@code NoiseChunk} 构造时读），换实例即丢，生成第一个区块就空指针。</li>
 *   <li>⚠ 参数字段是记录的 {@code final} 字段，经 {@code mixin.ClimateSamplerMixin}（实现 {@link SamplerHook}）写入，只在
 *       {@code mixin.ChunkMapMixin} 建好 {@code RandomState}、交给维度之前写一次。</li>
 * </ul>
 */

public final class ColumnMemo {

    private static final KeyDispatchDataCodec<? extends DensityFunction> FLAT_CACHE =
            DensityFunctions.flatCache(DensityFunctions.zero()).codec();
    private static final KeyDispatchDataCodec<? extends DensityFunction> CACHE_2D =
            DensityFunctions.cache2d(DensityFunctions.zero()).codec();

    private ColumnMemo() {}

    public static DensityFunction.Visitor memoizer(boolean point) {
        Map<DensityFunction, DensityFunction> shared = new HashMap<>();
        return function -> shared.computeIfAbsent(function, key -> memoize(key, point));
    }

    public static void memoizeSampler(RandomState random) {
        NoiseRouter router = random.router();
        ThreadLocal<DensityFunction[]> local = ThreadLocal.withInitial(() -> {
            DensityFunction.Visitor visitor = memoizer(true);
            return new DensityFunction[] {router.temperature().mapAll(visitor), router.vegetation().mapAll(visitor),
                    router.continents().mapAll(visitor), router.erosion().mapAll(visitor),
                    router.depth().mapAll(visitor), router.ridges().mapAll(visitor)};
        });
        Climate.Sampler sampler = random.sampler();
        ((SamplerHook) (Object) sampler).guworld$setParameters(new Parameter(local, 0, sampler.temperature()),
                new Parameter(local, 1, sampler.humidity()), new Parameter(local, 2, sampler.continentalness()),
                new Parameter(local, 3, sampler.erosion()), new Parameter(local, 4, sampler.depth()),
                new Parameter(local, 5, sampler.weirdness()));
    }

    private static DensityFunction memoize(DensityFunction function, boolean point) {
        if (!(function instanceof DensityFunctions.MarkerOrMarked marker)) return function;
        if (marker.codec() == FLAT_CACHE) return new Memo(marker.wrapped(), point ? Memo.Kind.POINT : Memo.Kind.FLAT);
        if (marker.codec() == CACHE_2D) return new Memo(marker.wrapped(), point ? Memo.Kind.POINT : Memo.Kind.COLUMN);
        return function;
    }

    //region Sampler hook [取样器挂钩]

    public interface SamplerHook {

        void guworld$setParameters(DensityFunction temperature, DensityFunction humidity,
                DensityFunction continentalness, DensityFunction erosion, DensityFunction depth,
                DensityFunction weirdness);
    }

    //endregion

    //region Thread-local parameter [按线程的气候参数]

    private record Parameter(ThreadLocal<DensityFunction[]> local, int index, DensityFunction original)
            implements DensityFunction {

        @Override
        public double compute(@NotNull FunctionContext context) {
            return local.get()[index].compute(context);
        }

        @Override
        public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
            provider.fillAllDirectly(array, this);
        }

        @Override
        public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
            return original.mapAll(visitor);
        }

        @Override
        public double minValue() {
            return original.minValue();
        }

        @Override
        public double maxValue() {
            return original.maxValue();
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return original.codec();
        }
    }

    //endregion

    //region Memo [记忆]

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

    //endregion
}
