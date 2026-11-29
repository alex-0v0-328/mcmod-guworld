package net.alex.guzhenrenworld.dimension.blissfulland;

import java.util.HashSet;
import java.util.Set;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandShore.Ground;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 湖岸湖底材质按地面高度分带的测试：水线上方不换；水线一环只有沙与砾石且以沙为主；浅水只有砾石与沙；深处以黏土为主夹砾石，
 * 至多再有泥；同一位置结果不变。
 */
class BlissfulLandShoreTest {

    private static final long SEED = 12345L;
    private static final int SIDE = 96;

    @Test
    void groundAboveTheWaterlineKeepsItsSurface() {
        assertSame(Ground.KEEP, Ground.at(BlissfulLandShore.BEACH_HIGH + 1, SEED, 0, 0));
    }

    @Test
    void eachHeightBandUsesItsOwnMaterials() {
        Set<Ground> beach = sample(BlissfulLandShore.BEACH_LOW);
        assertEquals(Set.of(Ground.SAND, Ground.GRAVEL), beach);
        assertTrue(count(BlissfulLandShore.BEACH_HIGH, Ground.SAND) > SIDE * SIDE * 3 / 4, "the beach is mostly sand");
        assertEquals(Set.of(Ground.SAND, Ground.GRAVEL), sample(BlissfulLandShore.SHALLOW_LOW));
        Set<Ground> bed = sample(BlissfulLandShore.SHALLOW_LOW - 1);
        assertTrue(bed.contains(Ground.CLAY) && bed.contains(Ground.GRAVEL), "the bed mixes clay and gravel: " + bed);
        assertTrue(Set.of(Ground.CLAY, Ground.MUD, Ground.GRAVEL).containsAll(bed), "nothing else on the bed: " + bed);
        assertTrue(count(BlissfulLandShore.SHALLOW_LOW - 1, Ground.CLAY) > SIDE * SIDE / 2, "the bed is mostly clay");
    }

    @Test
    void sameColumnAlwaysGetsTheSameMaterial() {
        assertSame(Ground.at(55, SEED, 31, -47), Ground.at(55, SEED, 31, -47));
    }

    private static Set<Ground> sample(int floor) {
        Set<Ground> seen = new HashSet<>();
        for (int index = 0; index < SIDE * SIDE; index++) {
            seen.add(Ground.at(floor, SEED, index % SIDE, index / SIDE));
        }
        return seen;
    }

    private static int count(int floor, Ground ground) {
        int count = 0;
        for (int index = 0; index < SIDE * SIDE; index++) {
            if (Ground.at(floor, SEED, index % SIDE, index / SIDE) == ground) count++;
        }
        return count;
    }
}
