package net.alex.guzhenrenworld.waterways;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 小网格上河道整形的测试：一条干流带一条支流的 Y 形河网分成三段，支流与干流上游止于同一点并顺干流方向并入；整形后没有
 * 硬折角、线段不超长；同一规划结果不变；一侧地面更低时河道挪向低处；干旱域不变宽，其余域河宽夹在源头宽与河口宽之间；
 * 入水的那段末端展宽，拐进干流的支流记出弯度。
 */
class WaterwaysCourseTest {

    private static final int SIZE = 16;
    private static final int ROW = 8;
    private static final int JUNCTION = 6;
    private static final int MOUTH = 14;
    private static final float GROUND = 70F;
    private static final int SEA = 69;

    @Test
    void tributaryAndTrunkEndAtOnePointAndFlowOnTogether() {
        List<WaterwaysCourse.Reach> reaches = WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND);
        assertEquals(3, reaches.size(), "trunk above the junction, tributary, trunk below");
        int below = find(reaches, cell(JUNCTION, ROW));
        WaterwaysCourse.Reach onward = reaches.get(below);
        assertEquals(-1, onward.downstream(), "the trunk ends in the water cell");
        assertEquals(cell(MOUTH, ROW), onward.end());
        for (int reach = 0; reach < reaches.size(); reach++) {
            if (reach == below) continue;
            WaterwaysCourse.Reach course = reaches.get(reach);
            int last = course.points() - 1;
            assertEquals(below, course.downstream());
            assertEquals(onward.x()[0], course.x()[last], 0.0, "feeders end exactly where the trunk goes on");
            assertEquals(onward.z()[0], course.z()[last], 0.0);
            assertEquals(onward.width()[0], course.width()[last], 0.0);
            double turn = turn(course.x()[last - 1], course.z()[last - 1], course.x()[last], course.z()[last],
                    onward.x()[1], onward.z()[1]);
            assertTrue(turn < 50, "a feeder bends into the trunk instead of hitting it square: " + turn);
        }
    }

    @Test
    void shapedReachesHaveNoHardCornersAndShortPieces() {
        for (WaterwaysCourse.Reach course : WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND)) {
            for (int point = 1; point < course.points(); point++) {
                double piece = Math.hypot(course.x()[point] - course.x()[point - 1],
                        course.z()[point] - course.z()[point - 1]);
                assertTrue(piece > 0 && piece <= WaterwaysCourse.MAX_PIECE + 1e-9, "piece length " + piece);
                if (point == course.points() - 1) continue;
                double turn = turn(course.x()[point - 1], course.z()[point - 1], course.x()[point],
                        course.z()[point], course.x()[point + 1], course.z()[point + 1]);
                assertTrue(turn < 50, "turn at point " + point + ": " + turn);
            }
        }
    }

    @Test
    void samePlanShapesTheSameWay() {
        List<WaterwaysCourse.Reach> first = WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND);
        List<WaterwaysCourse.Reach> second = WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND);
        for (int reach = 0; reach < first.size(); reach++) {
            assertArrayEquals(first.get(reach).x(), second.get(reach).x());
            assertArrayEquals(first.get(reach).z(), second.get(reach).z());
            assertArrayEquals(first.get(reach).width(), second.get(reach).width());
        }
    }

    @Test
    void perchedCourseMovesToTheLowerSide() {
        int below = find(WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND), cell(JUNCTION, ROW));
        double level = mean(WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND).get(below).z());
        double tilted = mean(WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) (GROUND + z)).get(below).z());
        assertTrue(tilted < level - 1, "ground falling towards -z pulls the course that way: " + level + " -> "
                + tilted);
    }

    @Test
    void widthVariesOnlyOutsideDryRegions() {
        double source = Waterways.WIDTH_SCALE;
        boolean varied = false;
        for (WaterwaysCourse.Reach course : WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND)) {
            for (int point = 0; point < course.points(); point++) {
                assertTrue(course.width()[point] >= source && course.width()[point] <= Waterways.MOUTH_WIDTH);
                varied |= point > 0 && course.width()[point] < course.width()[point - 1];
            }
        }
        assertTrue(varied, "a wet region pinches and broadens along the course");
        for (WaterwaysCourse.Reach course : WaterwaysCourse.of(plan(true), (x, z, guess) -> (int) GROUND)) {
            for (int point = 1; point < course.points(); point++) {
                assertTrue(course.width()[point] >= course.width()[point - 1] - 1e-9,
                        "a dry region keeps the planned width, which only grows downstream");
            }
        }
    }

    @Test
    void mouthFlaresAndBendsAreMarked() {
        List<WaterwaysCourse.Reach> reaches = WaterwaysCourse.of(plan(false), (x, z, guess) -> (int) GROUND);
        int below = find(reaches, cell(JUNCTION, ROW));
        double[] width = reaches.get(below).width();
        assertTrue(width[width.length - 1] > 1.5 * width[width.length / 2] && width[width.length - 1]
                <= Waterways.MOUTH_WIDTH, "the reach that ends in water flares out: " + width[width.length / 2] + " -> "
                + width[width.length - 1]);
        double sharpest = 0;
        for (WaterwaysCourse.Reach course : reaches) {
            for (double bend : course.bend()) {
                assertTrue(bend >= -1 && bend <= 1, "bend " + bend);
                if (course.head() == cell(JUNCTION, 2)) sharpest = Math.max(sharpest, Math.abs(bend));
            }
        }
        assertTrue(sharpest >= Waterways.SHOAL, "the tributary turning into the trunk is a marked bend: " + sharpest);
    }

    private static WaterwaysPlan plan(boolean dry) {
        Waterways.Region region = new Waterways.Region("course_test", SIZE * Waterways.CELL, dry,
                Waterways.Bed.GRAVEL);
        int count = SIZE * SIZE;
        int[] x = new int[count];
        int[] z = new int[count];
        float[] ground = new float[count];
        double[] filled = new double[count];
        int[] receiver = new int[count];
        int[] catchment = new int[count];
        WaterwaysPlan.Kind[] kind = new WaterwaysPlan.Kind[count];
        Arrays.fill(ground, GROUND);
        Arrays.fill(filled, GROUND);
        Arrays.fill(receiver, -1);
        Arrays.fill(catchment, 1);
        Arrays.fill(kind, WaterwaysPlan.Kind.LAND);
        for (int cell = 0; cell < count; cell++) {
            x[cell] = region.origin() + cell % SIZE * Waterways.CELL + Waterways.CELL / 2;
            z[cell] = region.origin() + cell / SIZE * Waterways.CELL + Waterways.CELL / 2;
        }
        int flow = Waterways.MIN_CATCHMENT;
        double height = GROUND + 50;
        for (int column = 2; column < MOUTH; column++) {
            int cell = cell(column, ROW);
            receiver[cell] = cell(column + 1, ROW);
            catchment[cell] = column < JUNCTION ? flow + column : 4 * flow + column;
            filled[cell] = height - column;
        }
        for (int row = 2; row < ROW; row++) {
            int cell = cell(JUNCTION, row);
            receiver[cell] = cell(JUNCTION, row + 1);
            catchment[cell] = flow + row;
            filled[cell] = height + ROW - row;
        }
        kind[cell(MOUTH, ROW)] = WaterwaysPlan.Kind.WATER;
        return new WaterwaysPlan(region, SEA, 12345L, x, z, ground, filled, receiver, catchment, kind);
    }

    private static int cell(int column, int row) {
        return row * SIZE + column;
    }

    private static int find(List<WaterwaysCourse.Reach> reaches, int head) {
        for (int reach = 0; reach < reaches.size(); reach++) {
            if (reaches.get(reach).head() == head) return reach;
        }
        throw new AssertionError("no reach starts at cell " + head);
    }

    private static double mean(double[] values) {
        return Arrays.stream(values).average().orElseThrow();
    }

    private static double turn(double x0, double z0, double x1, double z1, double x2, double z2) {
        double turn = Math.toDegrees(Math.atan2(z2 - z1, x2 - x1) - Math.atan2(z1 - z0, x1 - x0));
        return Math.abs((turn + 540) % 360 - 180);
    }
}
