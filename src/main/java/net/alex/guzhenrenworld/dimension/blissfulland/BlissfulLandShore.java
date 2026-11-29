package net.alex.guzhenrenworld.dimension.blissfulland;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.neoforged.neoforge.common.Tags;
import org.jetbrains.annotations.NotNull;

/**
 * 福地湖岸与湖底的地物，两个实例各管一步：{@link Kind#GROUND}（{@code guworld:lake_shore}，首个装饰步）换材质，
 * {@link Kind#FLORA}（{@code guworld:lake_flora}，植被步）种水生植物；每区块执行一次。
 * <ul>
 *   <li>认湖：只处理 {@link BlissfulLandShape#getInside} 不小于 −{@value #REACH} 的列（水线外 {@value #REACH} 格以内），
 *       河谷的水不归这里管；路由里找不到湖成形函数的维度直接跳过。</li>
 *   <li>材质按地面高度（{@code OCEAN_FLOOR_WG} 最高实心块）定，见 {@link Ground#at}：水线上下的一环（y
 *       {@value #BEACH_LOW}–{@value #BEACH_HIGH}）是沙滩，夹少量砾石，换顶上两格；浅水（到 y {@value #SHALLOW_LOW}）砾石
 *       夹沙；更深以黏土为主，砾石成大片相间，偶有泥，各换顶上一格（斑块 {@value #PATCH} 格尺度，太碎看着像湖底深浅不平）。小岛的水边也在这个高度，所以也有沙环。只换泥土类、
 *       基岩石类与沙砾黏土，矿石与方块实体不动。</li>
 *   <li>植物：贴水的沙滩或草地（顶面恰在水面那一格）种甘蔗当芦苇；浅滩水面放睡莲；水下长海草，够深处偶有高海草。
 *       概率见各常量，随机数用地物自带的那一份。</li>
 * </ul>
 */

public final class BlissfulLandShore extends Feature<NoneFeatureConfiguration> {

    public static final String GROUND_ID = "lake_shore";
    public static final String FLORA_ID = "lake_flora";
    static final int BEACH_HIGH = 63;
    static final int BEACH_LOW = 61;
    static final int SHALLOW_LOW = 59;
    private static final double REACH = 3.0;
    private static final int WATER_TOP = 62;
    private static final double PATCH = 16.0;
    private static final double BEACH_GRAVEL = 0.6;
    private static final double SHALLOW_SAND = 0.1;
    private static final double BED_CLAY = -0.15;
    private static final double BED_MUD = -0.6;
    private static final float REED = 0.18F;
    private static final float LILY = 0.05F;
    private static final float SEAGRASS = 0.12F;
    private static final float TALL_SEAGRASS = 0.04F;

    private final Kind kind;

    public BlissfulLandShore(Kind kind) {
        super(NoneFeatureConfiguration.CODEC);
        this.kind = kind;
    }

    @Override
    public boolean place(@NotNull FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        BlissfulLandShape shape = BlissfulLandShape.find(level.getLevel().getChunkSource().randomState().router())
                .orElse(null);
        if (shape == null) return false;

        ChunkPos chunk = new ChunkPos(context.origin());
        boolean placed = false;
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                double inside = shape.getInside(x, z);
                if (Double.isNaN(inside) || inside < -REACH) continue;
                int floor = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
                placed |= kind == Kind.GROUND ? pave(level, x, floor, z) : plant(level, context.random(), x, floor, z);
            }
        }
        return placed;
    }

    private static boolean pave(WorldGenLevel level, int x, int floor, int z) {
        Ground ground = Ground.at(floor, level.getSeed(), x, z);
        if (ground == Ground.KEEP) return false;
        Block material = ground.getBlock();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int depth = 0; depth < (floor >= BEACH_LOW ? 2 : 1); depth++) {
            if (!isGround(level.getBlockState(pos.set(x, floor - depth, z)))) break;
            level.setBlock(pos, material.defaultBlockState(), Block.UPDATE_CLIENTS);
            placed = true;
        }
        return placed;
    }

    private static boolean plant(WorldGenLevel level, RandomSource random, int x, int floor, int z) {
        BlockPos ground = new BlockPos(x, floor, z);
        BlockPos above = ground.above();
        if (floor == WATER_TOP && level.isEmptyBlock(above)) {
            if (random.nextFloat() >= REED || !isReedGround(level.getBlockState(ground))
                    || !touchesWater(level, ground)) {
                return false;
            }
            for (int height = 0, tall = 2 + random.nextInt(2); height < tall && level.isEmptyBlock(above); height++) {
                level.setBlock(above, Blocks.SUGAR_CANE.defaultBlockState(), Block.UPDATE_CLIENTS);
                above = above.above();
            }
            return true;
        }
        if (floor >= WATER_TOP || !isSource(level, above)) return false;
        int depth = WATER_TOP - floor;
        BlockPos surface = new BlockPos(x, WATER_TOP + 1, z);
        if (depth <= 2 && level.isEmptyBlock(surface) && isSource(level, surface.below())
                && random.nextFloat() < LILY) {
            level.setBlock(surface, Blocks.LILY_PAD.defaultBlockState(), Block.UPDATE_CLIENTS);
            return true;
        }
        if (depth >= 3 && isSource(level, above.above()) && random.nextFloat() < TALL_SEAGRASS) {
            BlockState tall = Blocks.TALL_SEAGRASS.defaultBlockState();
            level.setBlock(above, tall.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER), Block.UPDATE_CLIENTS);
            level.setBlock(above.above(), tall.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER),
                    Block.UPDATE_CLIENTS);
            return true;
        }
        if (depth >= 2 && random.nextFloat() < SEAGRASS) {
            level.setBlock(above, Blocks.SEAGRASS.defaultBlockState(), Block.UPDATE_CLIENTS);
            return true;
        }
        return false;
    }

    private static boolean touchesWater(WorldGenLevel level, BlockPos ground) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (level.getFluidState(ground.relative(direction)).is(FluidTags.WATER)) return true;
        }
        return false;
    }

    private static boolean isSource(WorldGenLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(Blocks.WATER) && level.getFluidState(pos).isSource();
    }

    private static boolean isReedGround(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND);
    }

    private static boolean isGround(BlockState state) {
        if (state.hasBlockEntity() || state.is(Tags.Blocks.ORES)) return false;
        return state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.SAND)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY);
    }

    public enum Kind {
        GROUND,
        FLORA
    }

    /** 一列该换成的材质；不引用方块注册表的部分可在未引导的环境里求值。 */
    enum Ground {
        KEEP,
        SAND,
        GRAVEL,
        CLAY,
        MUD;

        static Ground at(int floor, long seed, int x, int z) {
            if (floor > BEACH_HIGH) return KEEP;
            double patch = getPatch(seed, x / PATCH, z / PATCH);
            if (floor >= BEACH_LOW) return patch > BEACH_GRAVEL ? GRAVEL : SAND;
            if (floor >= SHALLOW_LOW) return patch > SHALLOW_SAND ? SAND : GRAVEL;
            return patch > BED_CLAY ? CLAY : patch < BED_MUD ? MUD : GRAVEL;
        }

        Block getBlock() {
            return switch (this) {
                case KEEP -> throw new IllegalStateException("no material above the waterline");
                case SAND -> Blocks.SAND;
                case GRAVEL -> Blocks.GRAVEL;
                case CLAY -> Blocks.CLAY;
                case MUD -> Blocks.MUD;
            };
        }

        private static double getPatch(long seed, double x, double z) {
            long column = (long) Math.floor(x);
            long row = (long) Math.floor(z);
            double shareX = x - column;
            double shareZ = z - row;
            shareX = shareX * shareX * (3 - 2 * shareX);
            shareZ = shareZ * shareZ * (3 - 2 * shareZ);
            double near = getLattice(seed, column, row) + shareX * (getLattice(seed, column + 1, row)
                    - getLattice(seed, column, row));
            double far = getLattice(seed, column, row + 1) + shareX * (getLattice(seed, column + 1, row + 1)
                    - getLattice(seed, column, row + 1));
            return near + shareZ * (far - near);
        }

        private static double getLattice(long seed, long column, long row) {
            long hash = seed ^ column * 0x9E3779B97F4A7C15L ^ row * 0xC2B2AE3D27D4EB4FL;
            hash = (hash ^ hash >>> 30) * 0xBF58476D1CE4E5B9L;
            hash = (hash ^ hash >>> 27) * 0x94D049BB133111EBL;
            hash ^= hash >>> 31;
            return (hash >>> 11) * 0x1.0p-52 - 1;
        }
    }
}
