package net.alex.guzhenrenworld.biome;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 侵蚀滤镜纯数学核心的测试：同种子同输入逐点一致、换种子会变；|Δh| 不超过参数给出的上限（门控超 1 也截断）；坡度为 0
 * 的平地不动，门控为 0 时不采样；另记单点耗时（µs/点，打到标准输出，不设断言）。
 */
class ErosionFilterMathTest {

    private static final ErosionFilterMath.HeightField MOUNTAINS = (x, z) -> 0.8 * Math.sin(x / 150) * Math.cos(z / 170)
            + 0.25 * Math.sin(x / 53 + z / 41) + 0.1 * Math.cos(x / 23 - z / 31);
    private static final long SEED = 0x5EEDL;
    private static final int SPAN = 1024;
    private static final int STEP = 4;

    @Test
    void sameSeedAndInputGiveTheSameDeltaEverywhere() {
        boolean differs = false;
        for (int x = 0; x < SPAN; x += STEP * 3) {
            for (int z = 0; z < SPAN; z += STEP * 3) {
                double first = ErosionFilterMath.getDelta(MOUNTAINS, x, z, 1, SEED, ErosionFilterMath.DEFAULT);
                double second = ErosionFilterMath.getDelta(MOUNTAINS, x, z, 1, SEED, ErosionFilterMath.DEFAULT);
                assertEquals(first, second, 0.0, "at " + x + ", " + z);
                differs |= first != ErosionFilterMath.getDelta(MOUNTAINS, x, z, 1, SEED + 1,
                        ErosionFilterMath.DEFAULT);
            }
        }
        assertTrue(differs, "another seed moves the gullies");
    }

    @Test
    void deltaStaysWithinTheBound() {
        for (double strength : new double[] {0.15, 0.2, 0.3}) {
            for (double fade : new double[] {0, 0.5}) {
                ErosionFilterMath.Settings settings = ErosionFilterMath.DEFAULT.withStrength(strength).withFade(fade);
                double bound = settings.getDeltaBound();
                double largest = 0;
                for (int x = 0; x < SPAN; x += STEP) {
                    for (int z = 0; z < SPAN; z += STEP) {
                        largest = Math.max(largest, Math.abs(ErosionFilterMath.getDelta(MOUNTAINS, x, z, 1.5, SEED,
                                settings)));
                    }
                }
                assertTrue(largest <= bound + 1e-12, "strength " + strength + " fade " + fade + ": " + largest
                        + " > " + bound);
                assertTrue(largest > bound * 0.25, "the gullies are not vanishingly small: " + largest);
            }
        }
    }

    @Test
    void flatGroundDoesNotMove() {
        for (double level : new double[] {-1.4, -0.3, 0, 0.6, 1.2}) {
            for (double fade : new double[] {0, 0.5, 1}) {
                ErosionFilterMath.Settings settings = ErosionFilterMath.DEFAULT.withStrength(0.3).withFade(fade);
                for (int x = 0; x < 256; x += 12) {
                    double delta = ErosionFilterMath.getDelta((px, pz) -> level, x, x * 3, 1, SEED, settings);
                    assertEquals(0, delta, 1e-12, "level " + level + " fade " + fade);
                }
            }
        }
    }

    @Test
    void aClosedGateNeitherSamplesNorMoves() {
        ErosionFilterMath.HeightField unread = (x, z) -> {
            throw new AssertionError("sampled behind a closed gate");
        };
        assertEquals(0, ErosionFilterMath.getDelta(unread, 8, 8, 0, SEED, ErosionFilterMath.DEFAULT));
        assertEquals(0, ErosionFilterMath.getDelta(unread, 8, 8, -0.5, SEED, ErosionFilterMath.DEFAULT));
        assertNotEquals(0, ErosionFilterMath.getDelta(MOUNTAINS, 100, 200, 1, SEED, ErosionFilterMath.DEFAULT));
    }

    @Test
    void timePerPoint() {
        int points = (SPAN / STEP) * (SPAN / STEP);
        double[] heights = new double[(SPAN / STEP + 1) * (SPAN / STEP + 1)];
        int width = SPAN / STEP + 1;
        for (int i = 0; i < heights.length; i++) {
            heights[i] = MOUNTAINS.sample(i % width * STEP, i / width * STEP);
        }
        ErosionFilterMath.HeightField grid = (x, z) -> heights[(int) z / STEP * width + (int) x / STEP];
        double sink = 0;
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            long start = System.nanoTime();
            for (int x = 0; x < SPAN; x += STEP) {
                for (int z = 0; z < SPAN; z += STEP) {
                    sink += ErosionFilterMath.getDelta(grid, x, z, 1, SEED, ErosionFilterMath.DEFAULT);
                }
            }
            best = Math.min(best, System.nanoTime() - start);
        }
        System.out.printf("erosion filter: %.2f us/point over %d points (best of 3, checksum %.6f)%n",
                best / 1000.0 / points, points, sink);
    }
}
