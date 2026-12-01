package net.alex.guzhenrenworld.waterways;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.Tags;
import org.jetbrains.annotations.Nullable;

/**
 * 为单个区块的水系河槽注入水体并铺设河床材质的地物实现（{@code guworld:waterways}）。
 * <ul>
 *   <li>挂载在首个装饰阶段 {@code RAW_GENERATION}（表层规则执行完毕后、任何湖泊与植被装饰之前），每个区块执行一次；若当
 *       前维度未挂载 {@link WaterwaysCarver} 则直接跳过。</li>
 *   <li>对命中河道的水平列（{@link WaterwaysCarver#getChannel}），从目标水面顶层水块（{@code ceil(level) - 1}）向下穿过
 *       至多 {@link #WATER_CAP} 格开放方块（空气，或无碰撞、无流体且无方块实体的植物）寻找河底。</li>
 *   <li>探测到的底面必须不低于理论刻河河底以下 1 格；更低（刻河削穿了洞顶、下方是洞穴或深坑）时在理论河底下一格垫一块
 *       河床方块封口，水照常放在上面，不再整列跳过让河水漏进洞里。</li>
 *   <li>若河底方块为可替换实心方块（非矿石、非方块实体）且其下方能托住重力方块，则将其替换为本域配置的河床方块（
 *       {@link WaterwaysCarver#getBed}）；有水河道随后从河底上方填充水源至水面，干涸河道则仅铺设河床；若探测停止在原有
 *       水体（海洋或含水层）上，则直接以该水体为底。</li>
 *   <li>内弯滩：弯道内侧的浅水河床（{@link WaterwaysIndex.Channel#shoal()}）与内岸贴水一带（
 *       {@link WaterwaysCarver#getShoal}）铺沙，不用本域河床方块。内岸那一带在这里整到与水面齐平：高一格的削掉
 *       一格（旁边有更高一级的水时不削，那是给上游水垫的岸）、矮一格的补上，再高再矮的不动；齐平了岸边植被的甘蔗才种得上。不在刻河时削，是因为噪声每 4 格取一
 *       次再插值，2–3 格宽的平岸会被旁边的河槽拉低，水就漫到岸上。</li>
 *   <li>垫岸：顶层水块四邻里河道外的列，若该格开放而下一格是可替换实心方块（岸恰好矮一格），就把下一格的方块照样垫上
 *       一格。水面每降一格的台阶处，岸是按它自己那一截的水位削的，比上游紧邻的水块低一格，不垫水就从侧面漏出河道；
 *       矮两格以上的不垫，照旧流下去（崖边）。⚠ 会写到相邻区块的列，只能在可写邻区块的地物阶段里调用。</li>
 *   <li>石槛：宽至少 {@link Waterways#WEIR_WIDTH} 格的有水河道列，四邻里有更高一到 {@value #WEIR_RISE} 格的有水河道、
 *       又没有更低的（不是连续跌水）时，不放水，从底上垫河床方块到上游顶层水块的高度：宽河水面每降一格的台阶面挨着
 *       石槛而不露空，连降几格的陡段照旧跌水。河道查询按区块外扩一格算一次（{@link Channels}），放水、石槛与垫岸共用。</li>
 *   <li>湖：不在河道内的湖区列（{@link WaterwaysCarver#getLake}）从湖面顶层水块向下穿过开放方块（至多
 *       {@value #LAKE_CAP} 格，到底为止，找不到底的整列不放水）放水，底按水深分带换材质（借鉴福地湖岸的分带：贴水一格沙、
 *       三格内本域河床、更深黏土夹砾石，{@link Waterways#getLakeBed}）；湖面那一格已是实地的岸列，顶面在水面或高一格处铺沙滩。
 *       水位由建图时整湖统一定好（{@link WaterwaysPlanner}），这里不再逐列压低。邻格在别的区块且按索引是湖区列的，一律当作同湖照放
 *       （邻区块的方块此时可能已放水、结冰或还没放，不看）。每格水先看四邻：邻格开放而它不是河道或湖区列、或高过
 *       邻湖水面（岸矮了），矮至多 {@value #LAKE_PAD} 格的照垫岸那样垫上湖底方块（会写到相邻区块的列）；邻格是湖区列但这一格在它的湖底以下（贴着洞穴空腔），
 *       从原来的底到这一格整段封实（不留水层下的空腔），水只放在上面。湖底以下 {@value #LAKE_SOLID} 格内的空气（贴着湖底的洞顶）
 *       填石头，湖底不薄于这么多格。</li>
 *   <li>干盘：干旱域汇点盘内（{@link WaterwaysCarver#getPan}）的列，盘底上下 {@value #PAN_REACH} 格内的顶面换沙夹黏土
 *       （{@link Waterways#getPanBed}），不放水。</li>
 *   <li>新放置或充当底面的水源方块若水平四邻接存在开放方块（如顺流而下的河道台阶），会立即调度一次水流体刻，使区块加载
 *       后水流自然衔接。</li>
 *   <li>喀斯特地下河：只在 {@link KarstNetwork} 登记的湿管段里、低于该段水位的空气格放水（{@link KarstNetwork#getWater}）。</li>
 * </ul>
 */

public final class WaterwaysFeature extends Feature<NoneFeatureConfiguration> {

    public static final String ID = "waterways";
    private static final int WATER_CAP = 8;
    private static final int NONE = 0;
    private static final int CAVE = 2;
    private static final int LAKE_CAP = 128;
    private static final int LAKE_SOLID = 8;
    private static final int LAKE_PAD = 2;
    private static final int WEIR_RISE = 2;
    private static final int GRID = 18;
    private static final int PAN_REACH = 3;

    public WaterwaysFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        WaterwaysCarver carver = WaterwaysRuntime.get(level.getLevel());
        if (carver == null) return false;
        List<BlockPos> water = fill(carver, new ChunkPos(context.origin()), level,
                (pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
        for (BlockPos source : water) {
            if (touchesOpen(level, source)) level.scheduleTick(source, Fluids.WATER, 0);
        }
        return !water.isEmpty();
    }

    public static List<BlockPos> fill(WaterwaysCarver carver, ChunkPos chunk, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter) {
        List<BlockPos> water = new ArrayList<>();
        Channels channels = new Channels(carver, chunk.getMinBlockX() - 1, chunk.getMinBlockZ() - 1);
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                fill(carver, channels, x, z, level, setter, water);
                fillKarst(carver.getKarst(), x, z, level, setter, water);
            }
        }
        return water;
    }

    private static void fillKarst(KarstNetwork karst, int x, int z, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter, List<BlockPos> water) {
        int[] span = karst.getSpan(x, z);
        if (span == null) return;
        BlockPos.MutableBlockPos column = new BlockPos.MutableBlockPos(x, 0, z);
        for (int y = span[0]; y <= span[1]; y++) {
            if (Double.isNaN(karst.getWater(x, y, z))) continue;
            if (!level.getBlockState(column.setY(y)).isAir()) continue;
            BlockPos pos = column.immutable();
            setter.accept(pos, Blocks.WATER.defaultBlockState());
            water.add(pos);
        }
    }

    public static boolean touchesOpen(BlockGetter level, BlockPos pos) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (isOpen(level.getBlockState(pos.relative(direction)))) return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    public static boolean isOpen(BlockState state) {
        return state.isAir() || !state.isSolid() && state.getFluidState().isEmpty() && !state.hasBlockEntity();
    }

    private static void fill(WaterwaysCarver carver, Channels channels, int x, int z, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter, List<BlockPos> water) {
        WaterwaysIndex.Channel channel = channels.at(x, z);
        if (channel == null) {
            double lake = carver.getLake(x, z);
            double pan = carver.getPan(x, z);
            if (!Double.isNaN(pan)) {
                pavePan(carver, x, z, pan, level, setter);
            } else if (Double.isNaN(lake)) {
                paveShoal(carver, x, z, level, setter);
            } else {
                fillLake(carver, channels, x, z, lake, level, setter, water);
            }
            return;
        }
        int top = Mth.ceil(channel.level()) - 1;
        BlockPos.MutableBlockPos column = new BlockPos.MutableBlockPos(x, top, z);
        int floor = top;
        while (floor > top - WATER_CAP && isOpen(level.getBlockState(column.setY(floor)))) floor--;
        BlockState bed = level.getBlockState(column.setY(floor));
        if (floor >= top) return;
        if (floor < Mth.ceil(channel.bottom()) - 2 || isOpen(bed)) {
            floor = Mth.ceil(channel.bottom()) - 1;
            if (floor >= top) return;
            bed = getPlug(carver.getBed(x, z), level.getBlockState(column.setY(floor - 1)));
            setter.accept(column.setY(floor).immutable(), bed);
        }
        boolean supported = !FallingBlock.isFree(level.getBlockState(column.setY(floor - 1)));
        if (isReplaceable(bed) && isOpen(level.getBlockState(column.setY(floor + 1))) && supported) {
            setter.accept(column.setY(floor), channel.shoal() ? Blocks.SAND.defaultBlockState() : carver.getBed(x, z));
        }
        if (!channel.wet()) return;
        int weir = getWeir(channels, x, z, channel, top);
        if (weir > top && bed.getFluidState().isEmpty() && supported) {
            for (int y = floor + 1; y <= weir; y++) {
                setter.accept(column.setY(y).immutable(), carver.getBed(x, z));
            }
            return;
        }
        if (bed.getFluidState().is(FluidTags.WATER)) water.add(column.setY(floor).immutable());
        for (int y = floor + 1; y <= top; y++) {
            BlockPos source = column.setY(y).immutable();
            setter.accept(source, Blocks.WATER.defaultBlockState());
            water.add(source);
        }
        raiseBanks(channels, column.setY(top).immutable(), level, setter);
    }

    private static int getLeak(WaterwaysCarver carver, Channels channels, int x, int y, int z, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter) {
        BlockPos.MutableBlockPos side = new BlockPos.MutableBlockPos();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            int nx = x + direction.getStepX();
            int nz = z + direction.getStepZ();
            if (channels.at(nx, nz) != null) continue;
            double next = carver.getLake(nx, nz);
            if (!Double.isNaN(next) && !channels.inside(nx, nz)) continue;
            if (!isOpen(level.getBlockState(side.set(nx, y, nz)))) continue;
            int nextTop = Double.isNaN(next) ? Integer.MIN_VALUE : Mth.ceil(next) - 1;
            if (y <= nextTop) {
                for (int above = y + 1; above <= nextTop; above++) {
                    if (!isOpen(level.getBlockState(side.setY(above)))) return CAVE;
                }
                continue;
            }
            int gap = 0;
            while (gap < LAKE_PAD && isOpen(level.getBlockState(side.setY(y - gap - 1)))) gap++;
            if (gap == LAKE_PAD || !level.getBlockState(side.setY(y - gap - 1)).getFluidState().isEmpty()) continue;
            BlockState below = level.getBlockState(side.setY(y - gap - 1));
            for (int pad = y - gap; pad <= y; pad++) {
                setter.accept(new BlockPos(nx, pad, nz), getPlug(carver.getLakeBed(nx, nz, 0), below));
                below = Blocks.STONE.defaultBlockState();
            }
        }
        return NONE;
    }

    private static BlockState getPlug(BlockState bed, BlockState below) {
        return bed.getBlock() instanceof FallingBlock && FallingBlock.isFree(below) ? Blocks.STONE.defaultBlockState()
                : bed;
    }

    private static int getWeir(Channels channels, int x, int z, WaterwaysIndex.Channel channel, int top) {
        if (channel.width() < Waterways.WEIR_WIDTH) return Integer.MIN_VALUE;
        int upper = Integer.MIN_VALUE;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            WaterwaysIndex.Channel next = channels.at(x + direction.getStepX(), z + direction.getStepZ());
            if (next == null || !next.wet()) continue;
            int nextTop = Mth.ceil(next.level()) - 1;
            if (nextTop < top) return Integer.MIN_VALUE;
            upper = Math.max(upper, nextTop);
        }
        return upper > top && upper <= top + WEIR_RISE ? upper : Integer.MIN_VALUE;
    }

    private static void fillLake(WaterwaysCarver carver, Channels channels, int x, int z, double lake,
            BlockGetter level, BiConsumer<BlockPos, BlockState> setter, List<BlockPos> water) {
        int top = Mth.ceil(lake) - 1;
        BlockPos.MutableBlockPos column = new BlockPos.MutableBlockPos(x, top, z);
        BlockState surface = level.getBlockState(column);
        if (!isOpen(surface)) {
            if (surface.getFluidState().isEmpty()) paveBeach(column, top, level, setter);
            return;
        }
        int floor = top;
        while (floor > top - LAKE_CAP && isOpen(level.getBlockState(column.setY(floor)))) floor--;
        BlockState bed = level.getBlockState(column.setY(floor));
        if (isOpen(bed)) return;
        boolean sealed = false;
        int base = floor;
        for (int y = floor + 1; y <= top; y++) {
            if (getLeak(carver, channels, x, y, z, level, setter) == CAVE) {
                floor = y;
                sealed = true;
            }
        }
        if (top <= floor) return;
        for (int y = Math.min(base, floor) - 1; y >= Math.min(base, floor) - LAKE_SOLID; y--) {
            if (level.getBlockState(column.setY(y)).isAir()) {
                setter.accept(column.setY(y).immutable(), Blocks.STONE.defaultBlockState());
            }
        }
        if (sealed) {
            BlockState below = level.getBlockState(column.setY(base));
            for (int y = base + 1; y <= floor; y++) {
                BlockState here = level.getBlockState(column.setY(y));
                if (isOpen(here)) {
                    BlockState plug = y == floor ? carver.getLakeBed(x, z, top - floor)
                            : Blocks.STONE.defaultBlockState();
                    setter.accept(column.setY(y).immutable(), getPlug(plug, below));
                }
                below = Blocks.STONE.defaultBlockState();
            }
        } else if (bed.getFluidState().is(FluidTags.WATER)) {
            water.add(column.setY(floor).immutable());
        } else if (isReplaceable(bed) && !FallingBlock.isFree(level.getBlockState(column.setY(floor - 1)))) {
            setter.accept(column.setY(floor).immutable(), carver.getLakeBed(x, z, top - floor));
        }
        for (int y = floor + 1; y <= top; y++) {
            BlockPos source = column.setY(y).immutable();
            setter.accept(source, Blocks.WATER.defaultBlockState());
            water.add(source);
        }
    }

    private static void pavePan(WaterwaysCarver carver, int x, int z, double pan, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter) {
        BlockPos.MutableBlockPos column = new BlockPos.MutableBlockPos(x, Mth.ceil(pan) + PAN_REACH, z);
        while (column.getY() > pan - PAN_REACH && isOpen(level.getBlockState(column))) column.move(0, -1, 0);
        BlockState top = level.getBlockState(column);
        if (!isReplaceable(top) || !isOpen(level.getBlockState(column.above()))
                || FallingBlock.isFree(level.getBlockState(column.below()))) {
            return;
        }
        setter.accept(column.immutable(), carver.getPanBed(x, z));
    }

    private static void paveBeach(BlockPos.MutableBlockPos column, int top, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter) {
        for (int y = top; y <= top + 1; y++) {
            BlockState state = level.getBlockState(column.setY(y));
            if (!isReplaceable(state) || !isOpen(level.getBlockState(column.setY(y + 1)))) continue;
            if (FallingBlock.isFree(level.getBlockState(column.setY(y - 1)))) return;
            setter.accept(column.setY(y).immutable(), Blocks.SAND.defaultBlockState());
            return;
        }
    }

    private static void paveShoal(WaterwaysCarver carver, int x, int z, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter) {
        double shoal = carver.getShoal(x, z);
        if (Double.isNaN(shoal)) return;
        BlockPos top = new BlockPos(x, Mth.ceil(shoal) - 1, z);
        BlockState state = level.getBlockState(top);
        BlockState above = level.getBlockState(top.above());
        if (!isReplaceable(state) && !isOpen(state) || !isReplaceable(level.getBlockState(top.below()))) return;
        if (isReplaceable(above) && isOpen(level.getBlockState(top.above(2)))) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                if (level.getFluidState(top.above().relative(direction)).is(FluidTags.WATER)) return;
            }
            setter.accept(top.above(), Blocks.AIR.defaultBlockState());
        } else if (!isOpen(above)) {
            return;
        }
        setter.accept(top, Blocks.SAND.defaultBlockState());
    }

    private static void raiseBanks(Channels channels, BlockPos top, BlockGetter level,
            BiConsumer<BlockPos, BlockState> setter) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos bank = top.relative(direction);
            if (!isOpen(level.getBlockState(bank))) continue;
            BlockState ground = level.getBlockState(bank.below());
            if (!isReplaceable(ground) || channels.at(bank.getX(), bank.getZ()) != null) continue;
            setter.accept(bank, ground);
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean isReplaceable(BlockState state) {
        return state.getFluidState().isEmpty() && state.isSolid() && !state.hasBlockEntity()
                && !state.is(Tags.Blocks.ORES);
    }

    /** 区块及外圈一格的河道查询结果，放水、石槛与垫岸共用，每列只查一次。 */
    private static final class Channels {

        private final WaterwaysIndex.Channel[] channels = new WaterwaysIndex.Channel[GRID * GRID];
        private final int minX;
        private final int minZ;

        private Channels(WaterwaysCarver carver, int minX, int minZ) {
            this.minX = minX;
            this.minZ = minZ;
            for (int dz = 0; dz < GRID; dz++) {
                for (int dx = 0; dx < GRID; dx++) {
                    channels[dz * GRID + dx] = carver.getChannel(minX + dx, minZ + dz);
                }
            }
        }

        private boolean inside(int x, int z) {
            return x > minX && z > minZ && x < minX + GRID - 1 && z < minZ + GRID - 1;
        }

        private WaterwaysIndex.@Nullable Channel at(int x, int z) {
            return channels[(z - minZ) * GRID + x - minX];
        }
    }
}
