package net.alex.guzhenrenworld.feature;

import java.util.Arrays;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.GuzhenrenBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 元泉[Spirit Spring]的数值检查与格子账检查。
 * <ul>
 *   <li>{@link #basinLayersResolve}：两层石盆图层均 7×7，非保留符号皆解析为方块状态。</li>
 *   <li>{@link #clusterSizeFollowsWeights}：[0,100) 掷值按累积权重 50/20/15/10/5 定泉群大小。</li>
 *   <li>{@link #acceptedOffsetsKeepBasinsApart}：间距接受的成员偏移不让两石盆共用非保留格。</li>
 *   <li>{@link #cellHoldsOneClusterAndItsChunkRegrows}：格子账（{@link SpringCells}）记着别的区块时地物不放、场地不动；
 *       空账时放并记账；同一区块在重铺的平地上再放一次仍然放（崩溃后重新生成），换成邻区块就不放。用现建的账，不碰
 *       世界存档里的那份。</li>
 *   <li>跑在本就加载注册表的 GameTest 服务端，免 JUnit 层为几毫秒检查再启动模组；放 {@code feature} 包读包私有表。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpiritSpringGameTests {

    private static final BlockPos SITE = new BlockPos(8, 1, 8);
    private static final int FLOOR_RADIUS = 7;
    private static final int CLEAR_HEIGHT = 6;
    private static final int CHUNK = 16;
    private static final long SEED = 20261203L;

    private SpiritSpringGameTests() {}

    @GameTest(template = "empty9x9x9")
    public static void basinLayersResolve(GameTestHelper helper) {
        for (String[] layer : new String[][] { SpiritSpringBasin.LAYER_ONE, SpiritSpringBasin.LAYER_TWO }) {
            helper.assertTrue(layer.length == 7, "a layer has " + layer.length + " rows");
            for (String row : layer) {
                helper.assertTrue(row.length() == 7, "row " + row + " is not 7 wide");
                for (char symbol : row.toCharArray()) {
                    helper.assertTrue(symbol == 'x' || SpiritSpringBasin.getState(symbol) != null,
                            "symbol " + symbol + " in " + row + " resolves to no block state");
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void clusterSizeFollowsWeights(GameTestHelper helper) {
        helper.assertTrue(Arrays.stream(SpiritSpringCluster.CLUSTER_SIZE_WEIGHTS).sum() == 100,
                "the cluster weights do not sum to 100");
        helper.assertTrue(SpiritSpringCluster.CLUSTER_ROLL_BOUND == 100, "the roll bound is not 100");
        int[] firstRolls = { 0, 50, 70, 85, 95 };
        for (int size = 1; size <= firstRolls.length; size++) {
            int roll = firstRolls[size - 1];
            helper.assertTrue(SpiritSpringCluster.getClusterSize(roll) == size,
                    "roll " + roll + " misses size " + size);
            helper.assertTrue(size == 1 || SpiritSpringCluster.getClusterSize(roll - 1) == size - 1,
                    "roll " + (roll - 1) + " misses size " + (size - 1));
        }
        helper.assertTrue(SpiritSpringCluster.getClusterSize(99) == 5, "roll 99 misses size 5");
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void acceptedOffsetsKeepBasinsApart(GameTestHelper helper) {
        int reach = SpiritSpringCluster.CLUSTER_MAX_REACH;
        int accepted = 0;
        for (int offsetX = -reach; offsetX <= reach; offsetX++) {
            for (int offsetZ = -reach; offsetZ <= reach; offsetZ++) {
                if (!SpiritSpringCluster.isWithinReach(offsetX, offsetZ)
                        || !SpiritSpringCluster.isSeparationAcceptable(offsetX, offsetZ)) continue;
                accepted++;
                helper.assertFalse(hasSharedBasinCell(offsetX, offsetZ),
                        "offset " + offsetX + "," + offsetZ + " shares a basin cell");
            }
        }
        helper.assertTrue(accepted > 0, "the spacing accepts no member offset");
        helper.succeed();
    }

    @GameTest(template = "empty17x9x17", skyAccess = true)
    public static void cellHoldsOneClusterAndItsChunkRegrows(GameTestHelper helper) {
        layFloor(helper);
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(SITE.above());
        long cell = SpringCells.getCell(origin);
        BlockPos beside = origin.offset(SpringCells.getCell(origin.offset(CHUNK, 0, 0)) == cell ? CHUNK : -CHUNK, 0, 0);
        long neighbour = SpringCells.getChunk(beside);
        SpringCells taken = new SpringCells();
        taken.take(cell, neighbour);

        helper.assertFalse(SpiritSpringCluster.place(level, origin, RandomSource.create(SEED), taken),
                "a cell another chunk took grows a cluster");
        helper.assertBlockPresent(Blocks.STONE, SITE);
        helper.assertBlockPresent(Blocks.AIR, SITE.above());

        SpringCells cells = new SpringCells();
        helper.assertTrue(SpiritSpringCluster.place(level, origin, RandomSource.create(SEED), cells),
                "a free cell grows no cluster on dry level ground");
        helper.assertBlockPresent(GuzhenrenBlocks.SPIRIT_SPRING.get(), SITE.above());
        helper.assertTrue(cells.isTaken(cell, neighbour), "a placed cluster leaves its cell open");

        layFloor(helper);
        helper.assertTrue(SpiritSpringCluster.place(level, origin, RandomSource.create(SEED), cells),
                "the chunk that owns the cell cannot grow its cluster again");
        layFloor(helper);
        helper.assertFalse(SpiritSpringCluster.place(level, beside, RandomSource.create(SEED), cells),
                "the neighbouring chunk grows a second cluster in the cell");
        helper.succeed();
    }

    private static void layFloor(GameTestHelper helper) {
        for (int offsetX = -FLOOR_RADIUS; offsetX <= FLOOR_RADIUS; offsetX++) {
            for (int offsetZ = -FLOOR_RADIUS; offsetZ <= FLOOR_RADIUS; offsetZ++) {
                helper.setBlock(SITE.offset(offsetX, 0, offsetZ), Blocks.STONE);
                for (int offsetY = 1; offsetY <= CLEAR_HEIGHT; offsetY++) {
                    helper.setBlock(SITE.offset(offsetX, offsetY, offsetZ), Blocks.AIR);
                }
            }
        }
    }

    private static boolean hasSharedBasinCell(int offsetX, int offsetZ) {
        int size = SpiritSpringBasin.LAYER_TWO.length;
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                int otherRow = row - offsetZ;
                int otherColumn = column - offsetX;
                if (otherRow < 0 || otherRow >= size || otherColumn < 0 || otherColumn >= size) continue;
                if (isBasin(row, column) && isBasin(otherRow, otherColumn)) return true;
            }
        }
        return false;
    }

    private static boolean isBasin(int row, int column) {
        return SpiritSpringBasin.LAYER_ONE[row].charAt(column) != 'x'
                || SpiritSpringBasin.LAYER_TWO[row].charAt(column) != 'x';
    }
}
