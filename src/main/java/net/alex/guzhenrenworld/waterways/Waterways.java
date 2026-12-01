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
 *   <li>水文几何（{@link #getWidth}）：汇流面积达到 {@link #MIN_CATCHMENT} 格起形成溪流，河宽随汇流面积平方根从
 *       {@link #WIDTH_SCALE} 增长至 {@link #STREAM_WIDTH}；汇流 {@link #TRUNK_CATCHMENT} 格（按 16 格网格计）起为主干，
 *       按幂律 {@code 7 × (A / 1024)^0.34} 加宽，{@link #TRUNK_TOP} 格到顶宽 {@link #MAX_WIDTH}（指数由两端定，约合每翻
 *       一倍宽 1.27 倍，介于水力几何常见的 0.5 次方与对数之间）。水深（{@link #getDepth}）7 格宽 {@link #STREAM_DEPTH} 格、
 *       顶宽 {@link #MAX_DEPTH} 格。深度不超过 {@link #LAKE_DEPTH} 格的封闭洼地刻穿；更深的成湖（{@link WaterwaysPlan#lake}，
 *       干旱域仍在谷底设汇点 {@code SINK}）。</li>
 *   <li>坡度分型（照 Génevaux 2013 按坡度给河段分型）：整形按规划地面算每点坡度（前后各一个网格），缓坡权重
 *       {@link #getFlat}（{@link #FLAT_GRADE} 上下换档）与陡坡权重 {@link #getSteep}（{@link #STEEP_GRADE} 上下换档）；陡段
 *       河宽收窄至多 {@link #STEEP_NARROW}（{@link #getNarrow}：宽 {@link #NARROW_FROM} 格以下不收、
 *       {@link #NARROW_FULL} 格起收满，细溪不再更细）、水深不减，截面 V 形；缓段水深减至多 {@link #FLAT_SHALLOW}、平底，两岸各留
 *       {@link #PLAIN} 倍河宽的漫滩（高出水位 {@link #PLAIN_RISE} 格）；中间段为抛物线槽（{@link #getShape} 为截面指数
 *       1/2/4）。</li>
 *   <li>岸与弯：岸带宽 {@code max(5, min(2w, 14))}（{@link #getBank}），随下切加宽（每切深 1 格宽 {@link #BANK_SLOPE}
 *       格，至多 {@link #BANK_MAX}），平地上岸坡更缓；
 *       弯度（{@link WaterwaysCourse} 按转弯半径给，−1 到 1）不小于 {@link #SHOAL} 的弯道，内弯一侧的河底垫浅
 *       （至多垫去 {@link #SHOAL_FILL} 的水深），内岸贴水 {@link #SHOAL_BANK} 格由 {@link WaterwaysFeature} 削到与水面
 *       齐平并铺沙；汇入水体或湖的最后一段展宽成喇叭口，至多 {@link #getMouth}（{@link #MOUTH_WIDTH} 格与河宽
 *       {@link #MOUTH_SPREAD} 倍取大）。</li>
 *   <li>剖面与横截面：水面至少低于两岸地面 {@link #INCISION} 格且向流向单调不升（{@link WaterwaysProfile} 在每段取
 *       {@link #KNOTS} + 1 个节点采样并跳过深于 {@link #MAX_DIP} 格的窄裂缝）；河底保证全宽至少 1 格水深、中线水深在
 *       {@link #MIN_DEPTH} 至 {@link #MAX_DEPTH} 间插值，两岸平滑过渡带宽 {@link #getBank} 并抬升至扫描地面上方
 *       {@link #BANK_MARGIN} 格以吸收离散扫描误差。</li>
 *   <li>河道大弯由 {@link WaterwaysCourse} 在建图时定：横向摆动至多网格边长的 {@link #SWAY} 倍
 *       （{@link Region#sway()}）。取块时再叠一层细抖动：摆动噪声 {@link #MEANDER_NOISE} 在 X/Z 轴各偏至多
 *       {@link #MEANDER} 格；该噪声实例在运行时兼作 {@link WaterwaysRuntime} 识别所属维度 {@code RandomState} 的唯一
 *       身份键。同一噪声按 {@link #ROUTE_SCALE} 放大（约 256 格波长）给出 ±{@link #ROUTE_BIAS} 格的流向偏置
 *       （{@link #getRouteBias}），只在填洼后严格更低的邻格里挑流向，让平地溪流汇成树状。</li>
 *   <li>干旱域（{@link Region#dry()} 为 {@code true}，如西漠）的河槽是沙底干沟：画出的宽度为水力河宽的
 *       {@link #DRY_SPREAD} 倍（顶宽封顶），只有水力河宽达到 {@link #DRY_WIDTH} 格的主干注水；干沟平底、深至多
 *       {@link #DRY_DEPTH} 格；不成湖；成河阈值是别的域的 {@link #DRY_CATCHMENT} 倍（汇点约 600 处）；汇流达标的汇点做成
 *       干涸浅盘：半径 {@link #getPan}（{@link #PAN_MIN}–{@link #PAN_MAX} 格，随汇流加大），盘底取汇点地面削平，外
 *       {@link #PAN_RIM} 格起坡回原地面，沙夹黏土铺底，不放水。</li>
 *   <li>湖深上限 {@link #LAKE_MAX_DEPTH} 格：更深的湖在出口破口（{@link WaterwaysFlood#breach}，路长至多
 *       {@link #BREACH_LENGTH} 格、切深至多 {@link #BREACH_CUT} 格），破不了的留作深湖。</li>
 *   <li>石槛：宽 {@link #WEIR_WIDTH} 格及以上的有水河道，水面每降一格处由 {@link WaterwaysFeature} 在下游第一排列垫一道与
 *       上游水面齐平的河床方块，宽河的水面台阶不露空。</li>
 *   <li>网格边长按区域给（{@link Region#cell()}，默认 {@link #CELL}）：抖动随之放大，成河的汇流格数按面积换算
 *       （{@link Region#minCatchment()}），使网格放粗后溪流仍从同样大的集水面积起头，每段的水面节点数不变。</li>
 *   <li>禁区与墙（狐仙福地用）：{@link Region#keepOut()} 大于 0 时，离禁区中心（{@link #getKeepOutCentre}：生成器实现
 *       {@link KeepOutAnchor} 时由它给出，狐仙福地是荡魂山山心；否则为原点）不到这么多格的网格是墙；
 *       {@link Region#walled()} 时最外一圈也是墙而非出口。墙不进填洼、不收汇流，溪流绕开禁区，也不流向疆域断面；
 *       {@link #KEEP_OUT_REACH} 为最宽河口半宽、漫滩、岸带与两轴细抖动之和再留 8 格，加上 {@link Region#sway()} 后，禁区内更深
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
    public static final double STREAM_WIDTH = 7.0;
    public static final double MAX_WIDTH = 18.0;
    public static final double TRUNK_CATCHMENT = 1024.0;
    public static final double TRUNK_TOP = 16_384.0;
    private static final double TRUNK_EXPONENT = Math.log(MAX_WIDTH / STREAM_WIDTH)
            / Math.log(TRUNK_TOP / TRUNK_CATCHMENT);
    public static final double LAKE_DEPTH = 4.0;
    public static final double LAKE_MIN = 2.0;
    public static final double FREEBOARD = 1.0;
    public static final double LAKE_MAX_DEPTH = 24.0;
    public static final double BREACH_LENGTH = 200.0;
    public static final double BREACH_CUT = 32.0;
    public static final double LAKE_KEEP = 0.4;
    public static final double RIM_QUANTILE = 0.15;
    public static final int OUTLET_REACH = 2;
    public static final double DRY_CATCHMENT = 2.25;
    public static final double PAN_MIN = 6.0;
    public static final double PAN_MAX = 20.0;
    public static final double PAN_SCALE = 2.0;
    public static final double PAN_RIM = 8.0;
    public static final double PAN_LIFT = 16.0;
    public static final double INCISION = 1.0;
    public static final double MIN_DEPTH = 1.0;
    public static final double STREAM_DEPTH = 3.0;
    public static final double MAX_DEPTH = 5.0;
    public static final double DRY_DEPTH = 2.0;
    public static final double FLAT_GRADE = 0.01;
    public static final double STEEP_GRADE = 0.04;
    public static final double STEEP_NARROW = 0.4;
    public static final double NARROW_FROM = 3.0;
    public static final double NARROW_FULL = 7.0;
    public static final double FLAT_SHALLOW = 0.25;
    public static final double PLAIN = 0.5;
    public static final double PLAIN_RISE = 1.0;
    public static final double BANK_MIN = 5.0;
    public static final double BANK_FACTOR = 2.0;
    public static final double BANK_WIDE = 14.0;
    public static final double BANK_MARGIN = 3.0;
    public static final double BANK_SLOPE = 3.0;
    public static final double BANK_MAX = 12.0;
    public static final double MOUTH_WIDTH = 10.0;
    public static final double MOUTH_SPREAD = 4.0 / 3.0;
    public static final double MAX_MOUTH = MOUTH_SPREAD * MAX_WIDTH;
    public static final double SHOAL = 0.35;
    public static final double SHOAL_BANK = 2.5;
    public static final double SHOAL_FILL = 0.8;
    public static final double MEANDER = 2.5;
    public static final double SWAY = 0.4;
    public static final int KNOTS = 1;
    public static final double MAX_DIP = 4.0;
    public static final double DRY_WIDTH = 5.0;
    public static final double DRY_SPREAD = 1.5;
    public static final double WEIR_WIDTH = 3.0;
    public static final double KEEP_OUT_REACH = MAX_MOUTH / 2 + PLAIN * MAX_MOUTH + Math.max(BANK_MAX, BANK_WIDE)
            + MEANDER * Math.sqrt(2) + 8.0;
    public static final ResourceKey<NormalNoise.NoiseParameters> MEANDER_NOISE =
            GuWorld.key(Registries.NOISE, "waterways/meander");
    private static final int MEANDER_OCTAVE = -6;
    private static final double MEANDER_OFFSET = 4096.0;
    public static final double ROUTE_BIAS = 1.5;
    public static final double ROUTE_SCALE = 0.25;
    public static final double FLAT_WEIGHT = 0.9;
    private static final double CLAY = 0.4;
    private static final double SANDY = 0.2;
    private static final double LAKE_GRAVEL = 0.3;
    public static final int BEACH_DEPTH = 1;
    public static final int SHALLOW_DEPTH = 3;
    public static final String PARAMETERS = String.join("/", "v11", String.valueOf(LAKE_KEEP),
            String.valueOf(OUTLET_REACH), String.valueOf(RIM_QUANTILE),
            String.valueOf(WaterwaysProfile.MOUTH_STATIONS), String.valueOf(CELL), String.valueOf(JITTER),
            String.valueOf(MIN_CATCHMENT), String.valueOf(WIDTH_SCALE), String.valueOf(STREAM_WIDTH),
            String.valueOf(MAX_WIDTH), String.valueOf(TRUNK_CATCHMENT), String.valueOf(TRUNK_TOP),
            String.valueOf(LAKE_DEPTH), String.valueOf(LAKE_MIN), String.valueOf(INCISION), String.valueOf(MEANDER),
            String.valueOf(MEANDER_OCTAVE), String.valueOf(KNOTS), String.valueOf(MAX_DIP), String.valueOf(SWAY),
            String.valueOf(WaterwaysProfile.STATION), String.valueOf(WaterwaysProfile.FALL_DROP),
            String.valueOf(WaterwaysProfile.FALL_GRADE), String.valueOf(BANK_SLOPE), String.valueOf(BANK_MAX),
            String.valueOf(BANK_WIDE), String.valueOf(MOUTH_WIDTH), String.valueOf(MOUTH_SPREAD),
            String.valueOf(SHOAL), String.valueOf(SHOAL_BANK), String.valueOf(SHOAL_FILL),
            String.valueOf(STREAM_DEPTH), String.valueOf(MAX_DEPTH), String.valueOf(DRY_DEPTH),
            String.valueOf(FLAT_GRADE), String.valueOf(STEEP_GRADE), String.valueOf(STEEP_NARROW),
            String.valueOf(FLAT_SHALLOW), String.valueOf(PLAIN), String.valueOf(PLAIN_RISE),
            String.valueOf(DRY_SPREAD), String.valueOf(FREEBOARD), String.valueOf(NARROW_FROM),
            String.valueOf(LAKE_MAX_DEPTH), String.valueOf(BREACH_LENGTH), String.valueOf(BREACH_CUT),
            String.valueOf(DRY_CATCHMENT), String.valueOf(PAN_MIN), String.valueOf(PAN_MAX), String.valueOf(PAN_SCALE),
            String.valueOf(PAN_RIM), String.valueOf(PAN_LIFT), String.valueOf(ROUTE_BIAS), String.valueOf(ROUTE_SCALE),
            String.valueOf(FLAT_WEIGHT),
            WaterwaysCourse.PARAMETERS);

    private Waterways() {}

    public static void registerNoises(BootstrapContext<NormalNoise.NoiseParameters> context) {
        context.register(MEANDER_NOISE, new NormalNoise.NoiseParameters(MEANDER_OCTAVE, 1.0, 1.0));
    }

    public static BlockPos getKeepOutCentre(NoiseBasedChunkGenerator generator, RandomState random) {
        return generator instanceof KeepOutAnchor anchor ? anchor.getKeepOutCentre(random) : BlockPos.ZERO;
    }

    public static double getWidth(double ratio) {
        double trunk = ratio * MIN_CATCHMENT / TRUNK_CATCHMENT;
        if (trunk < 1) return Math.min(STREAM_WIDTH, WIDTH_SCALE * Math.sqrt(ratio));
        return Math.min(MAX_WIDTH, STREAM_WIDTH * Math.pow(trunk, TRUNK_EXPONENT));
    }

    public static double getDepth(double width) {
        if (width <= STREAM_WIDTH) {
            double share = Math.clamp((width - WIDTH_SCALE) / (STREAM_WIDTH - WIDTH_SCALE), 0.0, 1.0);
            return MIN_DEPTH + (STREAM_DEPTH - MIN_DEPTH) * share;
        }
        double share = Math.clamp((width - STREAM_WIDTH) / (MAX_WIDTH - STREAM_WIDTH), 0.0, 1.0);
        return STREAM_DEPTH + (MAX_DEPTH - STREAM_DEPTH) * share;
    }

    public static double getFlat(double grade) {
        return 1 - smooth((grade - FLAT_GRADE / 2) / FLAT_GRADE);
    }

    public static double getSteep(double grade) {
        return smooth((grade - 0.75 * STEEP_GRADE) / (0.5 * STEEP_GRADE));
    }

    public static double getNarrow(double width, double grade) {
        double share = Math.clamp((width - NARROW_FROM) / (NARROW_FULL - NARROW_FROM), 0.0, 1.0);
        return 1 - STEEP_NARROW * share * getSteep(grade);
    }

    public static double getShape(double grade) {
        return 2 - getSteep(grade) + 2 * getFlat(grade);
    }

    public static double getPlain(double width, double grade) {
        return PLAIN * width * getFlat(grade);
    }

    public static double getMouth(double width) {
        return Math.max(MOUTH_WIDTH, MOUTH_SPREAD * width);
    }

    public static double getBank(double width) {
        return Math.max(BANK_MIN, Math.min(BANK_FACTOR * width, BANK_WIDE));
    }

    private static double smooth(double share) {
        double clamped = Math.clamp(share, 0.0, 1.0);
        return clamped * clamped * (3 - 2 * clamped);
    }

    public static double getMeanderX(NormalNoise meander, double x, double z) {
        return MEANDER * Math.clamp(meander.getValue(x, 0, z), -1.0, 1.0);
    }

    public static double getMeanderZ(NormalNoise meander, double x, double z) {
        return MEANDER * Math.clamp(meander.getValue(x, MEANDER_OFFSET, z), -1.0, 1.0);
    }

    public static double getRouteBias(NormalNoise meander, double x, double z) {
        return ROUTE_BIAS * Math.clamp(meander.getValue(x * ROUTE_SCALE, 5 * MEANDER_OFFSET, z * ROUTE_SCALE), -1.0,
                1.0);
    }

    public static double getPan(double ratio) {
        return Math.clamp(PAN_MIN + PAN_SCALE * Math.sqrt(ratio), PAN_MIN, PAN_MAX);
    }

    public static BlockState getPanBed(NormalNoise meander, int x, int z) {
        return meander.getValue(x, 4 * MEANDER_OFFSET, z) > LAKE_GRAVEL ? Blocks.CLAY.defaultBlockState()
                : Blocks.SAND.defaultBlockState();
    }

    public static BlockState getLakeBed(Bed bed, NormalNoise meander, int x, int z, int depth) {
        if (depth <= BEACH_DEPTH) return Blocks.SAND.defaultBlockState();
        if (depth <= SHALLOW_DEPTH) return bed.getBlock(meander, x, z);
        return meander.getValue(x, 4 * MEANDER_OFFSET, z) > LAKE_GRAVEL ? Blocks.GRAVEL.defaultBlockState()
                : Blocks.CLAY.defaultBlockState();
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
            int scaled = Math.max(1, MIN_CATCHMENT * CELL * CELL / (cell * cell));
            return dry ? (int) Math.round(scaled * DRY_CATCHMENT) : scaled;
        }

        public int origin() {
            return (int) (-borderSize / 2);
        }
    }
}
