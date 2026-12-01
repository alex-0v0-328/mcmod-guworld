package net.alex.guzhenrenworld.waterways;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 小网格上水系规划的排水各步测试：盆地填到最低出口，比湖深的盆地改作汇点（关汇点时成湖，湖面到出口）；每个陆地格流向更低邻格；汇流顺流向逐级累加；
 * 墙不收汇流，被墙围死的陆地终于最低格的汇点；缓坡上的流向偏置让平行直溪汇成少数几条，流向仍指向更低邻格；
 * 并排的小溪并进旁边更低更大的溪流；按噪声加权的填洼仍让每格顺流而下、增量仍是万分之一格量级。
 */
class WaterwaysFloodTest {

    private static final int SIZE = 5;

    @Test
    void shallowBasinFillsToItsLowestRimWhileDeepBasinBecomesSink() {
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.EDGE);
        float[] ground = new float[SIZE * SIZE];
        Arrays.fill(ground, 10F);
        ground[12] = 8F;
        double[] filled = new double[SIZE * SIZE];
        WaterwaysFlood.fill(kind, ground, filled, new int[SIZE * SIZE], SIZE);
        assertEquals(WaterwaysPlan.Kind.LAND, kind[12]);
        assertEquals(10.0 + 2 * WaterwaysFlood.EPSILON, filled[12], 1e-9, "a 2-block basin fills to just over its rim");

        ground[12] = 10F - (float) Waterways.LAKE_DEPTH - 1F;
        kind = border(SIZE, WaterwaysPlan.Kind.EDGE);
        WaterwaysFlood.fill(kind, ground, filled, new int[SIZE * SIZE], SIZE);
        assertEquals(WaterwaysPlan.Kind.SINK, kind[12], "a basin deeper than a lake ends the stream at its floor");
        assertEquals(ground[12], filled[12], 1e-9);
    }

    @Test
    void withoutSinksADeepBasinFillsToItsRimAndBecomesALake() {
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.EDGE);
        float[] ground = new float[SIZE * SIZE];
        Arrays.fill(ground, 10F);
        ground[12] = 10F - (float) Waterways.LAKE_DEPTH - 1F;
        ground[13] = 9F;
        double[] filled = new double[SIZE * SIZE];
        WaterwaysFlood.fill(kind, ground, filled, new int[SIZE * SIZE], SIZE, false);
        assertEquals(WaterwaysPlan.Kind.LAND, kind[12], "no sink without sinks");
        List<Double> spills = new ArrayList<>();
        int[] lake = WaterwaysFlood.getLakes(kind, ground, filled, SIZE, spills);
        assertEquals(1, spills.size());
        assertEquals(0, lake[12], "the deep floor is the lake");
        assertEquals(-1, lake[13], "a cell only 1 block below the rim stays out of the core");
        assertEquals(10.0, spills.getFirst(), 1e-3, "the lake fills to its rim");
    }

    @Test
    void aLakeDeeperThanTheCapIsBreachedAtItsOutletUnlessTheCutIsTooDeep() {
        assertEquals(1, breach(100F)[0], "a 16-block cut through the rim is breached");
        assertEquals(1, breach(100F + (float) Waterways.BREACH_CUT)[1], "a rim that needs a deeper cut stays");
    }

    private static int[] breach(float rim) {
        int size = 7;
        int count = size * size;
        WaterwaysPlan.Kind[] kind = border(size, WaterwaysPlan.Kind.EDGE);
        float[] ground = new float[count];
        Arrays.fill(ground, rim);
        int floor = 3 * size + 3;
        ground[floor] = 60F;
        double[] filled = new double[count];
        int[] order = new int[count];
        WaterwaysFlood.fill(kind, ground, filled, order, size, false);
        int[] x = grid(size, true);
        int[] z = grid(size, false);
        int[] receiver = WaterwaysFlood.getReceivers(kind, filled, x, z, size);
        List<Double> spills = new ArrayList<>();
        int[] lake = WaterwaysFlood.getLakes(kind, ground, filled, size, spills);
        int[] result = WaterwaysFlood.breach(kind, ground, receiver, lake, spills, x, z);
        if (result[0] == 0) return result;
        WaterwaysFlood.fill(kind, ground, filled, order, size, false);
        assertEquals(60F + Waterways.LAKE_MAX_DEPTH, filled[floor], 0.01, "the breached lake is capped");
        return result;
    }

    @Test
    void aBasinNoDeeperThanALakeIsNoLake() {
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.EDGE);
        float[] ground = new float[SIZE * SIZE];
        Arrays.fill(ground, 10F);
        ground[12] = 10F - (float) Waterways.LAKE_DEPTH;
        double[] filled = new double[SIZE * SIZE];
        WaterwaysFlood.fill(kind, ground, filled, new int[SIZE * SIZE], SIZE, false);
        List<Double> spills = new ArrayList<>();
        WaterwaysFlood.getLakes(kind, ground, filled, SIZE, spills);
        assertTrue(spills.isEmpty(), "a " + Waterways.LAKE_DEPTH + "-block basin is cut through instead");
    }

    @Test
    void everyLandCellDrainsDownhillAndCatchmentsSumDownTheFlow() {
        int count = SIZE * SIZE;
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.OUTLET);
        float[] ground = new float[count];
        int[] x = new int[count];
        int[] z = new int[count];
        for (int cell = 0; cell < count; cell++) {
            int row = cell / SIZE;
            x[cell] = cell % SIZE * Waterways.CELL;
            z[cell] = row * Waterways.CELL;
            ground[cell] = 20F + row * 5F + (cell % SIZE == 2 ? 0F : 2F);
        }
        double[] filled = new double[count];
        int[] order = new int[count];
        WaterwaysFlood.fill(kind, ground, filled, order, SIZE);
        int[] receiver = WaterwaysFlood.getReceivers(kind, filled, x, z, SIZE);
        int[] catchment = WaterwaysFlood.getCatchments(receiver, order);

        int land = 0;
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] != WaterwaysPlan.Kind.LAND) {
                assertEquals(-1, receiver[cell]);
                continue;
            }
            land++;
            assertTrue(receiver[cell] >= 0 && filled[receiver[cell]] < filled[cell], "cell " + cell + " drains down");
        }
        int reaching = 0;
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] == WaterwaysPlan.Kind.LAND) continue;
            reaching += catchment[cell] - 1;
        }
        assertEquals(land, reaching, "every land cell ends in exactly one non-land cell");
    }

    @Test
    void wallsTakeNoFlowAndTheLandDrainsAroundThemToTheOutlet() {
        int count = SIZE * SIZE;
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.WALL);
        int outlet = 2 * SIZE;
        kind[outlet] = WaterwaysPlan.Kind.OUTLET;
        float[] ground = new float[count];
        Arrays.fill(ground, 10F);
        ground[outlet] = 5F;
        ground[12] = 12F;
        double[] filled = new double[count];
        int[] order = new int[count];
        WaterwaysFlood.fill(kind, ground, filled, order, SIZE);
        int[] receiver = WaterwaysFlood.getReceivers(kind, filled, grid(SIZE, true), grid(SIZE, false), SIZE);
        int[] catchment = WaterwaysFlood.getCatchments(receiver, order);
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] == WaterwaysPlan.Kind.WALL) {
                assertEquals(Double.POSITIVE_INFINITY, filled[cell]);
                assertEquals(1, catchment[cell], "wall " + cell + " takes flow");
            }
        }
        assertEquals(10, catchment[outlet], "all 9 land cells drain to the single outlet");
        assertEquals(count, Arrays.stream(order).distinct().count(), "every cell is ordered once");
    }

    @Test
    void landWalledOffFromEverySeedEndsInASinkAtItsLowestCell() {
        int count = SIZE * SIZE;
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.WALL);
        float[] ground = new float[count];
        Arrays.fill(ground, 10F);
        ground[18] = 7F;
        double[] filled = new double[count];
        int[] order = new int[count];
        WaterwaysFlood.fill(kind, ground, filled, order, SIZE);
        int[] receiver = WaterwaysFlood.getReceivers(kind, filled, grid(SIZE, true), grid(SIZE, false), SIZE);
        int[] catchment = WaterwaysFlood.getCatchments(receiver, order);
        assertEquals(WaterwaysPlan.Kind.SINK, kind[18]);
        assertEquals(9, catchment[18], "the 8 other land cells end in the sink");
    }

    @Test
    void aDeepBasinBesideALowerWallStillBecomesASink() {
        int count = SIZE * SIZE;
        WaterwaysPlan.Kind[] kind = border(SIZE, WaterwaysPlan.Kind.WALL);
        int outlet = 2 * SIZE + SIZE - 1;
        kind[outlet] = WaterwaysPlan.Kind.OUTLET;
        float[] ground = new float[count];
        Arrays.fill(ground, 0F);
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] == WaterwaysPlan.Kind.LAND) ground[cell] = 20F;
        }
        ground[outlet] = 5F;
        int floor = SIZE + 1;
        ground[floor] = 20F - (float) Waterways.LAKE_DEPTH - 6F;
        WaterwaysFlood.fill(kind, ground, new double[count], new int[count], SIZE);
        assertEquals(WaterwaysPlan.Kind.SINK, kind[floor], "walls lower than the basin floor do not count as outlets");
    }

    @Test
    void aLandCellDrainsIntoTheNeighborWithTheSteepestFallPerBlock() {
        assertEquals(5, drain(new float[] {100, 100, 100, 100, 100, 92, 100, 100, 90}),
                "east falls 8 over 16 blocks, south-east 10 over 22.6: the longer drop is shallower");
        assertEquals(8, drain(new float[] {100, 100, 100, 100, 100, 95, 100, 100, 84}),
                "south-east falls 16 over 22.6, east 5 over 16");
    }

    @Test
    void equalFallsGoToTheFirstDirectionInOrder() {
        assertEquals(3, drain(new float[] {100, 94, 100, 94, 100, 100, 100, 100, 100}),
                "west comes before north in the direction order");
        assertEquals(5, drain(new float[] {100, 100, 100, 100, 100, 94, 100, 94, 100}),
                "east comes before south in the direction order");
    }

    @Test
    void aRoutingBiasGathersParallelRillsOnAGentlePlaneIntoFewStreams() {
        int size = 33;
        int count = size * size;
        WaterwaysPlan.Kind[] kind = border(size, WaterwaysPlan.Kind.WALL);
        for (int column = 1; column < size - 1; column++) kind[(size - 1) * size + column] = WaterwaysPlan.Kind.OUTLET;
        float[] ground = new float[count];
        double[] bias = new double[count];
        int[] x = grid(size, true);
        int[] z = grid(size, false);
        for (int cell = 0; cell < count; cell++) {
            ground[cell] = (float) Math.floor(80 - (cell / size) * 0.3);
            bias[cell] = Waterways.ROUTE_BIAS * Math.cos(2 * Math.PI * (cell % size) / 8.0);
        }
        int plain = streams(kind.clone(), ground, null, x, z, size);
        int biased = streams(kind.clone(), ground, bias, x, z, size);
        assertTrue(plain >= 20, "a gentle plane drains in parallel rills: " + plain);
        assertTrue(biased * 2 < plain, "the bias gathers " + plain + " rills into " + biased + " streams");
    }

    private static int streams(WaterwaysPlan.Kind[] kind, float[] ground, double[] bias, int[] x, int[] z, int size) {
        int count = size * size;
        double[] filled = new double[count];
        int[] order = new int[count];
        WaterwaysFlood.fill(kind, ground, filled, order, size, false);
        int[] receiver = bias == null ? WaterwaysFlood.getReceivers(kind, filled, x, z, size)
                : WaterwaysFlood.getReceivers(kind, filled, bias, x, z, size);
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] != WaterwaysPlan.Kind.LAND) continue;
            assertTrue(receiver[cell] >= 0 && filled[receiver[cell]] < filled[cell], "cell " + cell + " drains down");
        }
        int[] catchment = WaterwaysFlood.getCatchments(receiver, order);
        int fed = 0;
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] == WaterwaysPlan.Kind.OUTLET && catchment[cell] > 8) fed++;
        }
        return fed;
    }

    @Test
    void aStreamBesideALargerLowerStreamJoinsIt() {
        int size = 5;
        int count = size * size;
        WaterwaysPlan.Kind[] kind = border(size, WaterwaysPlan.Kind.OUTLET);
        double[] filled = new double[count];
        int[] receiver = new int[count];
        Arrays.fill(receiver, -1);
        int[] catchment = new int[count];
        Arrays.fill(catchment, 1);
        filled[12] = 8;
        filled[13] = 7;
        filled[8] = 9;
        receiver[12] = 17;
        receiver[13] = 18;
        receiver[8] = 13;
        catchment[12] = 5;
        catchment[13] = 10;
        catchment[8] = 9;
        int[] order = IntStream.range(0, count).boxed().sorted(Comparator.comparingDouble(cell -> filled[cell]))
                .mapToInt(Integer::intValue).toArray();
        WaterwaysFlood.mergeParallel(kind, filled, receiver, catchment, order, 4, size);
        assertEquals(13, receiver[12], "the smaller stream beside a larger lower one joins it");
        assertEquals(13, receiver[8], "a stream already flowing into the larger one keeps its course");
    }

    @Test
    void aWeightedFillStillDrainsEveryCellAndStaysWithinItsIncrements() {
        int size = 41;
        int count = size * size;
        WaterwaysPlan.Kind[] kind = border(size, WaterwaysPlan.Kind.WALL);
        kind[(size - 1) * size + size / 2] = WaterwaysPlan.Kind.OUTLET;
        float[] ground = new float[count];
        Arrays.fill(ground, 100F);
        double[] weight = new double[count];
        for (int cell = 0; cell < count; cell++) {
            weight[cell] = 1 + Waterways.FLAT_WEIGHT * Math.sin(2 * Math.PI * (cell % size) / 10.0)
                    * Math.sin(2 * Math.PI * (cell / size) / 10.0);
        }
        double[] filled = new double[count];
        int[] order = new int[count];
        WaterwaysFlood.fill(kind, ground, filled, order, size, false, weight);
        int[] receiver = WaterwaysFlood.getReceivers(kind, filled, grid(size, true), grid(size, false), size);
        int[] catchment = WaterwaysFlood.getCatchments(receiver, order);
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] != WaterwaysPlan.Kind.LAND) continue;
            assertTrue(receiver[cell] >= 0 && filled[receiver[cell]] < filled[cell], "cell " + cell + " drains down");
            assertTrue(filled[cell] - ground[cell] <= size * (1 + Waterways.FLAT_WEIGHT) * WaterwaysFlood.EPSILON,
                    "the weighted increments stay tiny");
        }
        assertEquals((size - 2) * (size - 2) + 1, catchment[(size - 1) * size + size / 2],
                "every land cell still reaches the outlet");
    }

    @Test
    void catchmentsFollowTheReceiversInReversePopOrder() {
        int[] receiver = {-1, 0, 1, 1};
        int[] order = {0, 1, 2, 3};
        assertArrayEquals(new int[] {4, 3, 1, 1}, WaterwaysFlood.getCatchments(receiver, order));
    }

    private static int drain(float[] ground) {
        WaterwaysPlan.Kind[] kind = border(3, WaterwaysPlan.Kind.OUTLET);
        int[] x = new int[9];
        int[] z = new int[9];
        for (int cell = 0; cell < 9; cell++) {
            x[cell] = cell % 3 * Waterways.CELL;
            z[cell] = cell / 3 * Waterways.CELL;
        }
        double[] filled = new double[9];
        WaterwaysFlood.fill(kind, ground, filled, new int[9], 3);
        return WaterwaysFlood.getReceivers(kind, filled, x, z, 3)[4];
    }

    private static int[] grid(int size, boolean x) {
        int[] coordinates = new int[size * size];
        for (int cell = 0; cell < coordinates.length; cell++) {
            coordinates[cell] = (x ? cell % size : cell / size) * Waterways.CELL;
        }
        return coordinates;
    }

    private static WaterwaysPlan.Kind[] border(int size, WaterwaysPlan.Kind rim) {
        WaterwaysPlan.Kind[] kind = new WaterwaysPlan.Kind[size * size];
        for (int cell = 0; cell < kind.length; cell++) {
            int column = cell % size;
            int row = cell / size;
            boolean edge = column == 0 || row == 0 || column == size - 1 || row == size - 1;
            kind[cell] = edge ? rim : WaterwaysPlan.Kind.LAND;
        }
        return kind;
    }
}
