package net.alex.guzhenrenworld.waterways;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.jetbrains.annotations.NotNull;

/**
 * 溪流岸边植被的地物（{@code guworld:waterways_flora}），挂在植被装饰步，每区块执行一次；维度没挂
 * {@link WaterwaysCarver} 时跳过。
 * <ul>
 *   <li>只看紧贴有水河道的岸列：自己不在河道里、四邻里有一列是有水河道（干沟不算）。</li>
 *   <li>岸顶是泥土或沙且同一格高处挨着水、上方空着时，按 {@value #REED} 的概率种 2–3 格甘蔗当芦苇，冷到下雪的群系不种。
 *       其余草方块岸顶按 {@value #FERN}、{@value #GRASS} 的概率长蕨与矮草。</li>
 * </ul>
 */

public final class WaterwaysFlora extends Feature<NoneFeatureConfiguration> {

    public static final String ID = "waterways_flora";
    private static final float REED = 0.1F;
    private static final float FERN = 0.06F;
    private static final float GRASS = 0.3F;

    public WaterwaysFlora() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(@NotNull FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        WaterwaysCarver carver = WaterwaysRuntime.get(level.getLevel());
        if (carver == null) return false;

        ChunkPos chunk = new ChunkPos(context.origin());
        RandomSource random = context.random();
        boolean placed = false;
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                if (carver.getChannel(x, z) != null || !isBank(carver, x, z)) continue;
                BlockPos ground = new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1, z);
                if (level.isEmptyBlock(ground.above())) placed |= plant(level, random, ground);
            }
        }
        return placed;
    }

    private static boolean isBank(WaterwaysCarver carver, int x, int z) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            WaterwaysIndex.Channel channel = carver.getChannel(x + direction.getStepX(), z + direction.getStepZ());
            if (channel != null && channel.wet()) return true;
        }
        return false;
    }

    private static boolean plant(WorldGenLevel level, RandomSource random, BlockPos ground) {
        BlockState state = level.getBlockState(ground);
        BlockPos above = ground.above();
        float roll = random.nextFloat();
        if (roll < REED && (state.is(BlockTags.DIRT) || state.is(BlockTags.SAND)) && touchesWater(level, ground)
                && !level.getBiome(ground).value().coldEnoughToSnow(above)) {
            for (int height = 0, tall = 2 + random.nextInt(2); height < tall && level.isEmptyBlock(above); height++) {
                level.setBlock(above, Blocks.SUGAR_CANE.defaultBlockState(), Block.UPDATE_CLIENTS);
                above = above.above();
            }
            return true;
        }
        if (!state.is(Blocks.GRASS_BLOCK) || roll >= REED + FERN + GRASS) return false;
        level.setBlock(above, (roll < REED + FERN ? Blocks.FERN : Blocks.SHORT_GRASS).defaultBlockState(),
                Block.UPDATE_CLIENTS);
        return true;
    }

    private static boolean touchesWater(WorldGenLevel level, BlockPos ground) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (level.getFluidState(ground.relative(direction)).is(FluidTags.WATER)) return true;
        }
        return false;
    }
}
