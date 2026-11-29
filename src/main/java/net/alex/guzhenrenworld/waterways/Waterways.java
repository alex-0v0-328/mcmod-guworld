package net.alex.guzhenrenworld.waterways;

import com.mojang.serialization.Codec;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jetbrains.annotations.NotNull;

/**
 * 四域水系生成系统的全局参数、河床材质与区域配置定义。
 * <ul>
 *   <li>算法基于 Davis 板块局部河流生成论文（arXiv:2610.00301，参考实现采用 CC BY 4.0 协议），将 8192×8192 格的有限域
 *       整体视作单个水文板块一次性规划水网。</li>
 *   <li>全流程串联参数：{@link WaterwaysPlanner} 在带随机抖动（≤ {@link #JITTER} 格）的 {@link #CELL} 格网格上构建水文
 *       规划{@link WaterwaysPlan}，{@link WaterwaysCourse} 把格点折线整形成弯曲河段，{@link WaterwaysIndex} 将其转换
 *       为分桶线段索引，{@link WaterwaysDensity} 包裹域最终密度并委托{@link WaterwaysCarver} 在地形上刻出河槽，最后由
 *       {@link WaterwaysFeature} 填充水体与河床方块（{@link Bed}）；所有影响规划结果的常量拼入版本串
 *       {@link #PARAMETERS}，供 {@link WaterwaysData} 校验存档索引是否失效。</li>
 *   <li>水文几何：汇流面积达到 {@link #MIN_CATCHMENT} 格起形成溪流，河宽随汇流面积平方根从 {@link #WIDTH_SCALE} 增长至
 *       上限{@link #MAX_WIDTH}；深度不超过 {@link #LAKE_DEPTH} 格的封闭洼地填平为浅湖并刻穿，更深的洼地则在谷底设为汇点
 *       （{@code SINK}）作为内流河终点。</li>
 *   <li>岸与弯：岸带宽随下切加宽（每切深 1 格宽 {@link #BANK_SLOPE} 格，至多 {@link #BANK_MAX}），平地上岸坡更缓；
 *       弯度（{@link WaterwaysCourse} 按转弯半径给，−1 到 1）不小于 {@link #SHOAL} 的弯道，内弯一侧的河底垫浅
 *       （至多垫去 {@link #SHOAL_FILL} 的水深），内岸贴水 {@link #SHOAL_BANK} 格由 {@link WaterwaysFeature} 削到与水面
 *       齐平并铺沙；汇入水体的最后一段展宽成喇叭口，至多 {@link #MOUTH_WIDTH} 格。</li>
 *   <li>剖面与横截面：水面至少低于两岸地面 {@link #INCISION} 格且向流向单调不升（{@link WaterwaysProfile} 在每段取
 *       {@link #KNOTS} + 1 个节点采样并跳过深于 {@link #MAX_DIP} 格的窄裂缝）；河底保证全宽至少 1 格水深、中线水深在
 *       {@link #MIN_DEPTH} 至 {@link #MAX_DEPTH} 间插值，两岸平滑过渡带宽 {@link #getBank} 并抬升至扫描地面上方
 *       {@link #BANK_MARGIN} 格以吸收离散扫描误差。</li>
 *   <li>河道大弯由 {@link WaterwaysCourse} 在建图时定：横向摆动至多网格边长的 {@link #SWAY} 倍
 *       （{@link Region#sway()}）。取块时再叠一层细抖动：摆动噪声 {@link #MEANDER_NOISE} 在 X/Z 轴各偏至多
 *       {@link #MEANDER} 格；该噪声实例在运行时兼作 {@link WaterwaysRuntime} 识别所属维度 {@code RandomState} 的唯一
 *       身份键。</li>
 *   <li>干旱域（{@link Region#dry()} 为 {@code true}，如西漠）同样刻出全套河槽并铺设河床，但仅在河宽达到
 *       {@link #DRY_WIDTH} 格的主干河道中注水，其余支流保持为干涸河谷。</li>
 *   <li>网格边长按区域给（{@link Region#cell()}，默认 {@link #CELL}）：抖动随之放大，成河的汇流格数按面积换算
 *       （{@link Region#minCatchment()}），使网格放粗后溪流仍从同样大的集水面积起头，每段的水面节点数不变。</li>
 *   <li>禁区与墙（狐仙福地用）：{@link Region#keepOut()} 大于 0 时，离禁区中心（{@link #getKeepOutCentre}：生成器实现
 *       {@link KeepOutAnchor} 时由它给出，狐仙福地是荡魂山山心；否则为原点）不到这么多格的网格是墙；
 *       {@link Region#walled()} 时最外一圈也是墙而非出口。墙不进填洼、不收汇流，溪流绕开禁区，也不流向疆域断面；
 *       {@link #KEEP_OUT_REACH} 为河道半宽、岸带与两轴细抖动之和再留 8 格，加上 {@link Region#sway()} 后，禁区内更深
 *       处碰不到任何线段（随河宽或岸带联动）。</li>
 *   <li>数据包里的区域边长与禁区半径上限为 {@link #MAX_BORDER_SIZE}：规划按网格数平方开数组，边长再大会让 int 溢出、
 *       内存失控（现有最大的狐仙福地 19,584 格）。</li>
 * </ul>
 */

public final class Waterways {

    public static final int CELL = 16;
    public static final double MAX_BORDER_SIZE = 65_536.0;
    public static final int JITTER = 5;
    public static final int MIN_CATCHMENT = 32;
    public static final double WIDTH_SCALE = 1.5;
    public static final double MAX_WIDTH = 7.0;
    public static final double LAKE_DEPTH = 4.0;
    public static final double INCISION = 1.0;
    public static final double MIN_DEPTH = 1.0;
    public static final double MAX_DEPTH = 3.0;
    public static final double BANK_MIN = 5.0;
    public static final double BANK_FACTOR = 2.0;
    public static final double BANK_MARGIN = 3.0;
    public static final double BANK_SLOPE = 3.0;
    public static final double BANK_MAX = 12.0;
    public static final double MOUTH_WIDTH = 10.0;
    public static final double SHOAL = 0.35;
    public static final double SHOAL_BANK = 2.5;
    public static final double SHOAL_FILL = 0.8;
    public static final double MEANDER = 2.5;
    public static final double SWAY = 0.4;
    public static final int KNOTS = 1;
    public static final double MAX_DIP = 4.0;
    public static final double DRY_WIDTH = 5.0;
    public static final double KEEP_OUT_REACH = MOUTH_WIDTH / 2 + Math.max(BANK_MAX, BANK_FACTOR * MOUTH_WIDTH)
            + MEANDER * Math.sqrt(2) + 8.0;
    public static final ResourceKey<NormalNoise.NoiseParameters> MEANDER_NOISE =
            GuWorld.key(Registries.NOISE, "waterways/meander");
    private static final int MEANDER_OCTAVE = -6;
    private static final double MEANDER_OFFSET = 4096.0;
    private static final double CLAY = 0.4;
    private static final double SANDY = 0.2;
    public static final String PARAMETERS = String.join("/", "v5", String.valueOf(CELL), String.valueOf(JITTER),
            String.valueOf(MIN_CATCHMENT), String.valueOf(WIDTH_SCALE), String.valueOf(MAX_WIDTH),
            String.valueOf(LAKE_DEPTH), String.valueOf(INCISION), String.valueOf(MEANDER),
            String.valueOf(MEANDER_OCTAVE), String.valueOf(KNOTS), String.valueOf(MAX_DIP), String.valueOf(SWAY),
            String.valueOf(WaterwaysProfile.STATION), String.valueOf(BANK_SLOPE), String.valueOf(BANK_MAX),
            String.valueOf(MOUTH_WIDTH), String.valueOf(SHOAL), String.valueOf(SHOAL_BANK), String.valueOf(SHOAL_FILL),
            WaterwaysCourse.PARAMETERS);

    private Waterways() {}

    public static void registerNoises(BootstrapContext<NormalNoise.NoiseParameters> context) {
        context.register(MEANDER_NOISE, new NormalNoise.NoiseParameters(MEANDER_OCTAVE, 1.0, 1.0));
    }

    public static BlockPos getKeepOutCentre(NoiseBasedChunkGenerator generator, RandomState random) {
        return generator instanceof KeepOutAnchor anchor ? anchor.getKeepOutCentre(random) : BlockPos.ZERO;
    }

    public static double getDepth(double width) {
        double share = Math.clamp((width - WIDTH_SCALE) / (MAX_WIDTH - WIDTH_SCALE), 0.0, 1.0);
        return MIN_DEPTH + (MAX_DEPTH - MIN_DEPTH) * share;
    }

    public static double getBank(double width) {
        return Math.max(BANK_MIN, BANK_FACTOR * width);
    }

    public static double getMeanderX(NormalNoise meander, double x, double z) {
        return MEANDER * Math.clamp(meander.getValue(x, 0, z), -1.0, 1.0);
    }

    public static double getMeanderZ(NormalNoise meander, double x, double z) {
        return MEANDER * Math.clamp(meander.getValue(x, MEANDER_OFFSET, z), -1.0, 1.0);
    }

    public enum Bed implements StringRepresentable {
        GRAVEL_CLAY("gravel_clay"),
        GRAVEL("gravel"),
        SAND("sand"),
        GRAVEL_CLAY_SAND("gravel_clay_sand");

        public static final Codec<Bed> CODEC = StringRepresentable.fromEnum(Bed::values);

        private final String name;

        Bed(String name) {
            this.name = name;
        }

        @Override
        public @NotNull String getSerializedName() {
            return name;
        }

        public BlockState getBlock(NormalNoise meander, int x, int z) {
            return switch (this) {
                case GRAVEL_CLAY -> meander.getValue(x, 2 * MEANDER_OFFSET, z) > CLAY
                        ? Blocks.CLAY.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
                case SAND -> Blocks.SAND.defaultBlockState();
                case GRAVEL_CLAY_SAND -> meander.getValue(x, 2 * MEANDER_OFFSET, z) > CLAY
                        ? Blocks.CLAY.defaultBlockState() : meander.getValue(x, 3 * MEANDER_OFFSET, z) > SANDY
                        ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
            };
        }
    }

    /** 给出水系禁区中心的生成器；中心只能依赖种子与刻河前的地形，否则与建图互相等待。 */
    public interface KeepOutAnchor {

        BlockPos getKeepOutCentre(RandomState random);
    }

    public record Region(String name, double borderSize, boolean dry, Bed bed, double keepOut, boolean walled,
            int cell) {

        public Region(String name, double borderSize, boolean dry, Bed bed) {
            this(name, borderSize, dry, bed, 0.0, false, CELL);
        }

        public int cells() {
            return (int) (borderSize / cell);
        }

        public int jitter() {
            return JITTER * cell / CELL;
        }

        public double sway() {
            return SWAY * cell;
        }

        public int minCatchment() {
            return Math.max(1, MIN_CATCHMENT * CELL * CELL / (cell * cell));
        }

        public int origin() {
            return (int) (-borderSize / 2);
        }
    }
}
