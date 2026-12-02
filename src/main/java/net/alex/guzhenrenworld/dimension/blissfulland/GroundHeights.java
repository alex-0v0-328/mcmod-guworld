package net.alex.guzhenrenworld.dimension.blissfulland;

import net.alex.guzhenrenworld.terrain.ColumnMemo;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseRouter;

/**
 * 荡魂山挑址与地形测试用的地表高度采样器：最终密度大于零的最高实心方块上方一格，不经区块插值直接扫描（{@link GroundScan}）。
 * <ul>
 *   <li>路由的 {@code flat_cache}、{@code cache_2d} 换成按列记忆（{@link ColumnMemo#memoizer}），同一列自顶向下扫描时水平噪声
 *       只算一次；旧实现实测每列二维噪声实算 430–1,310 次降到 41–53 次。</li>
 *   <li>⚠ 记忆带可变的上次坐标，每个工作线程一棵树（{@link #terrain}，{@link ThreadLocal}），严禁跨线程共享。</li>
 * </ul>
 */

public final class GroundHeights {

    private final ThreadLocal<DensityFunction> terrain;
    private final GroundScan scan;

    public GroundHeights(NoiseRouter router, int minY, int topY) {
        DensityFunction finalDensity = router.finalDensity();
        this.terrain = ThreadLocal.withInitial(() -> finalDensity.mapAll(ColumnMemo.memoizer(false)));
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

    private static boolean isSolid(DensityFunction density, int x, int y, int z) {
        return density.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0;
    }
}
