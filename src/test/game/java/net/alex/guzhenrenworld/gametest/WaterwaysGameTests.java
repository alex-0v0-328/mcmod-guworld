package net.alex.guzhenrenworld.gametest;

import com.mojang.serialization.MapCodec;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.waterways.GroundHeights;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.NotNull;

/**
 * 水系测高（{@link GroundHeights}）的记忆检查：虚构路由里一个 {@code flat_cache(cache_2d(…))} 节点被两处不同的父节点
 * 引用（同真路由的样条坐标与噪声偏移）。最终密度自顶向下扫一列只许实算一次、换一列再算一次，地面落在线性梯度零点上方一格；
 * 气候采样器查一点只许实算一次（该节点既是大陆性又在深度里引用两处），同列换高度再算一次。
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WaterwaysGameTests {

    private static final int MIN_Y = -64;
    private static final int TOP_Y = 320;
    private static final int GROUND = 128;

    private WaterwaysGameTests() {}

    @GameTest(template = "empty9x9x9")
    public static void groundHeightsComputeASharedColumnCacheOnce(GameTestHelper helper) {
        Counting leaf = new Counting();
        DensityFunction cached = DensityFunctions.flatCache(DensityFunctions.cache2d(leaf));
        DensityFunction terrain = DensityFunctions.add(DensityFunctions.yClampedGradient(MIN_Y, TOP_Y, 1.0, -1.0),
                DensityFunctions.add(DensityFunctions.mul(cached, DensityFunctions.zero()),
                        DensityFunctions.mul(cached.abs(), DensityFunctions.zero())));
        DensityFunction zero = DensityFunctions.zero();
        GroundHeights ground = new GroundHeights(new NoiseRouter(zero, zero, zero, zero, zero, zero, zero, zero, zero,
                zero, zero, terrain, zero, zero, zero), MIN_Y, TOP_Y);
        int first = ground.sample(0, 0);
        int afterFirst = leaf.calls;
        int second = ground.sample(16, 0);
        helper.assertTrue(first == GROUND && second == GROUND,
                "ground at " + first + " and " + second + ", expected " + GROUND);
        helper.assertTrue(afterFirst == 1 && leaf.calls == 2,
                "the shared column cache ran " + afterFirst + " times in the first column and " + leaf.calls
                        + " in both, expected 1 and 2");
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void groundHeightsClimateComputesASharedCacheOnce(GameTestHelper helper) {
        Counting leaf = new Counting();
        DensityFunction continents = DensityFunctions.flatCache(DensityFunctions.cache2d(leaf));
        DensityFunction depth = DensityFunctions.add(continents,
                DensityFunctions.mul(continents.abs(), DensityFunctions.zero()));
        DensityFunction zero = DensityFunctions.zero();
        NoiseRouter router = new NoiseRouter(zero, zero, zero, zero, zero, zero, continents, zero, depth, zero, zero,
                zero, zero, zero, zero);
        Climate.Sampler climate = new GroundHeights(router, MIN_Y, TOP_Y).climate();
        climate.sample(0, 16, 0);
        int afterFirst = leaf.calls;
        climate.sample(0, 17, 0);
        helper.assertTrue(afterFirst == 1 && leaf.calls == 2,
                "the shared cache ran " + afterFirst + " times for the first point and " + leaf.calls
                        + " for both, expected 1 and 2");
        helper.succeed();
    }

    private static final class Counting implements DensityFunction.SimpleFunction {

        private int calls;

        @Override
        public double compute(@NotNull FunctionContext context) {
            calls++;
            return 0.5;
        }

        @Override
        public double minValue() {
            return 0.5;
        }

        @Override
        public double maxValue() {
            return 0.5;
        }

        @Override
        public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return KeyDispatchDataCodec.of(MapCodec.unit(this));
        }
    }
}
