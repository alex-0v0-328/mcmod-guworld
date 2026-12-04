package net.alex.guzhenrenworld.gametest;

import java.util.ArrayList;
import java.util.List;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.terrain.ColumnMemo;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * {@link ColumnMemo#memoizeSampler} 的回归：按点记忆只换气候参数，取样器实例不变，取样逐点一致。
 * <ul>
 *   <li>来由：整只换掉取样器时，Forgified Fabric API 在 {@code RandomState} 构造尾挂在原取样器上的种子丢失，
 *       {@code NoiseChunk} 构造读它时空指针，建新世界生成第一个区块即崩。</li>
 *   <li>取样：中州旋钮、种子 {@value #SEED}，{@value #SIDE}×{@value #SIDE} 点（间距 {@value #SPACING} 格，三个高度
 *       轮换），记忆前后各取一遍。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ColumnMemoGameTests {

    private static final long SEED = 12345L;
    private static final int SIDE = 8;
    private static final int SPACING = 97;

    private ColumnMemoGameTests() {}

    @GameTest(template = "empty9x9x9")
    public static void memoizedSamplerKeepsItsInstance(GameTestHelper helper) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        NoiseGeneratorSettings terrain = registries.registryOrThrow(Registries.NOISE_SETTINGS)
                .getOrThrow(GuWorld.key(Registries.NOISE_SETTINGS, "terrain"));
        RandomState random = Regions.createRandomState(Regions.CENTRAL.level(), terrain,
                registries.lookupOrThrow(Registries.NOISE), SEED);
        Climate.Sampler sampler = random.sampler();
        DensityFunction temperature = sampler.temperature();
        List<Climate.TargetPoint> plain = sample(sampler);
        ColumnMemo.memoizeSampler(random);
        helper.assertTrue(random.sampler() == sampler,
                "memoizing replaced the climate sampler other mods hang their state on");
        helper.assertTrue(sampler.temperature() != temperature, "memoizing left the climate parameters as they were");
        helper.assertTrue(sample(sampler).equals(plain), "the memoized climate sampler samples other values");
        helper.succeed();
    }

    private static List<Climate.TargetPoint> sample(Climate.Sampler sampler) {
        List<Climate.TargetPoint> points = new ArrayList<>();
        for (int i = 0; i < SIDE * SIDE; i++) {
            points.add(sampler.sample((i % SIDE - SIDE / 2) * SPACING, i % 3 * 16, (i / SIDE - SIDE / 2) * SPACING));
        }
        return points;
    }
}
