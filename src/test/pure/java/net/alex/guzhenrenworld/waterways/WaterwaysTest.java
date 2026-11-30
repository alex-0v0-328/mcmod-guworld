package net.alex.guzhenrenworld.waterways;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 水系河宽、水深与坡度分型的数值测试：溪流段照旧按汇流平方根加宽到 7 格，汇流 1,024 格起主干按幂律加宽，16,384 格到
 * 18 格封顶，全程连续、只增不减；水深 7 格宽 3 格、18 格宽 5 格；缓坡权重与陡坡权重各在 Génevaux 的 0.01 与 0.04 附近换档。
 */
class WaterwaysTest {

    private static final double RATIO = Waterways.MIN_CATCHMENT;

    @Test
    void trunkWidthGrowsFromSevenAtTheTrunkToEighteenAtTheTop() {
        assertEquals(Waterways.WIDTH_SCALE, Waterways.getWidth(1), 1e-9, "a source is 1.5 wide");
        assertEquals(Waterways.STREAM_WIDTH, Waterways.getWidth(Waterways.TRUNK_CATCHMENT / RATIO), 1e-9);
        assertEquals(Waterways.MAX_WIDTH, Waterways.getWidth(Waterways.TRUNK_TOP / RATIO), 1e-9);
        assertEquals(Waterways.MAX_WIDTH, Waterways.getWidth(4 * Waterways.TRUNK_TOP / RATIO), 1e-9);
        double previous = Waterways.getWidth(1);
        for (double ratio = 1; ratio <= 2 * Waterways.TRUNK_TOP / RATIO; ratio *= 1.05) {
            double width = Waterways.getWidth(ratio);
            assertTrue(width >= previous - 1e-9 && width - previous < 0.5, "width " + width + " after " + previous);
            previous = width;
        }
    }

    @Test
    void depthReachesThreeAtSevenWideAndFiveAtEighteen() {
        assertEquals(Waterways.MIN_DEPTH, Waterways.getDepth(Waterways.WIDTH_SCALE), 1e-9);
        assertEquals(Waterways.STREAM_DEPTH, Waterways.getDepth(Waterways.STREAM_WIDTH), 1e-9);
        assertEquals(Waterways.MAX_DEPTH, Waterways.getDepth(Waterways.MAX_WIDTH), 1e-9);
    }

    @Test
    void gradeTypesSwitchAroundTheGenevauxThresholds() {
        assertEquals(1.0, Waterways.getFlat(0.0), 1e-9);
        assertEquals(0.0, Waterways.getFlat(2 * Waterways.FLAT_GRADE), 1e-9);
        assertEquals(0.0, Waterways.getSteep(Waterways.FLAT_GRADE), 1e-9);
        assertEquals(1.0, Waterways.getSteep(1.5 * Waterways.STEEP_GRADE), 1e-9);
        assertEquals(4.0, Waterways.getShape(0.0), 1e-9, "a flat reach has a flat floor");
        assertEquals(2.0, Waterways.getShape(0.025), 1e-9, "a middle reach is a trough");
        assertEquals(1.0, Waterways.getShape(0.1), 1e-9, "a steep reach is a V");
    }
}
