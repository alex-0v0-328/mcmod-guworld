package net.alex.guzhenrenworld.biome;

/**
 * 侵蚀滤镜的纯数学核心：给任意高度场叠一层顺坡分叉的冲沟与山脊，逐点独立求值，不做水滴模拟，可分区块生成；
 * {@link ErosionFilter} 把它包成密度函数。
 * <ul>
 *   <li>出处：runevision（Rune Skovbo Johansen）「Fast and Gorgeous Erosion Filter」（2026，代码 MPL-2.0）与 Verday 的
 *       Hytale 移植 {@code ErosionDensity}（Hytale_Worldgen_Additions，MIT）；本类按原文重写，未拷贝源码。</li>
 *   <li>算法：用有限差分求坡向，每个倍频把平面切成格子，每格一个随机锚点，锚点处画顺坡方向的余弦条纹（Phacelle 噪声），
 *       相邻 5×5 格按高斯权重混合并做部分归一化；条纹侧坡按正负号（直沟）并入下一倍频的坡向，使小沟从大沟两侧斜着分
 *       叉；掩码在坡度为 0 处（峰、谷、上一倍频的脊与沟底）把条纹淡出到淡出目标，逐倍频相乘收窄小沟可作用的范围。</li>
 *   <li>单位与原文一致：高度、坡度按格计（输入 h 乘 {@link Settings#verticalScale}），首个倍频条纹波长等于
 *       {@link Settings#scale} 格，振幅为 {@code strength × scale × gullyWeight} 格；Verday 移植把坡度乘 scale 而不放大
 *       振幅、末尾再按总强度放大差值，单位不一致，这里不跟。</li>
 *   <li>与原文不同：淡出目标取 {@code fade × clamp(h)}，并减去平地在该目标下的整体抬降，所以坡度为 0 处（平地、峰顶、
 *       谷底）高度原样不动；{@code fade = 0} 时冲沟上下对称，山体平均高度不变。坡度低于 {@link #FLAT_SLOPE}（0.08 格/格）
 *       一律当平地，掩码从这里才起算，免得缓坡平原被抖动 1 格。</li>
 *   <li>随机锚点由 {@code (格 x, 格 z, 倍频, 种子)} 整数散列得出，同种子同输入逐点一致；差值上限见
 *       {@link Settings#getDeltaBound()}。</li>
 *   <li>⚠ 第 4 倍频的条纹波长是 {@code scale / 8}：噪声单元水平 4 格，波长低于 8 格只会变成噪点，加倍频前先算波长。</li>
 * </ul>
 */
public final class ErosionFilterMath {

    public static final Settings DEFAULT = new Settings(48, 3, 2, 0.5, 0.2, 0.5, 1.5, 0.1, 0, 0.1, 1.25, 1.25, 0.7,
            1, 0.7, 0.5, 4, 80, 0);
    private static final double TAU = Math.PI * 2;
    private static final double STRIPE_OFFSET = 0.25 * TAU;
    private static final double WEIGHT_FLOOR = 0.01111;
    private static final double REACH_SQUARED = 2.25;
    private static final double EPSILON = 1e-10;
    private static final double UNIT = 0x1.0p-24;
    public static final double FLAT_SLOPE = 0.08;

    private ErosionFilterMath() {}

    /** 返回 {@code (x, z)} 处侵蚀后的高度差 Δh（与输入 h 同单位）；{@code strengthScale ≤ 0} 时不采样直接返回 0。 */
    public static double getDelta(HeightField field, double x, double z, double strengthScale, long seed,
            Settings settings) {
        if (!(strengthScale > 0)) return 0;

        double distance = settings.sampleDistance();
        return getDelta(x, z, field.sample(x, z), field.sample(x + distance, z), field.sample(x, z + distance),
                strengthScale, seed, settings);
    }

    /** 同上，三个采样由调用方给出：{@code (x, z)}、东侧 {@code (x + d, z)} 与南侧 {@code (x, z + d)}，d 为采样距离。 */
    public static double getDelta(double x, double z, double origin, double east, double south, double strengthScale,
            long seed, Settings settings) {
        if (!(strengthScale > 0)) return 0;

        double vertical = settings.verticalScale();
        double slopeX = (east - origin) * vertical / settings.sampleDistance();
        double slopeZ = (south - origin) * vertical / settings.sampleDistance();
        return erode(x, z, origin * vertical, slopeX, slopeZ, Math.min(strengthScale, 1), seed, settings)
                / vertical;
    }

    //region Filter [滤镜] -- one column in blocks: the octave loop over the stripe noise, masks and fade target
    private static double erode(double x, double z, double height, double slopeX, double slopeZ,
            double strengthScale, long seed, Settings settings) {
        double gullyWeight = settings.gullyWeight();
        double strength = settings.strength() * settings.scale() * strengthScale;
        double fadeTarget = settings.fade() * clamp(height / settings.verticalScale(), -1, 1);
        double inputFade = fadeTarget;
        double frequency = 1 / (settings.scale() * settings.cellScale());
        double slope = Math.hypot(slopeX, slopeZ);
        double slopeLength = Math.max(slope, EPSILON);
        double magnitude = 0;
        double offset = 0;
        double roundingMultiplier = 1;
        double inputRounding = mix(settings.creaseRounding(), settings.ridgeRounding(), clamp(fadeTarget + 0.5, 0, 1))
                * settings.roundingMultiplier();
        double mask = easeOut(smoothStart(Math.max(0, slope - FLAT_SLOPE) * settings.initialOnset(),
                inputRounding * settings.initialOnset()));
        double gullyX = mix(slopeX, slopeX / slopeLength * settings.assumedSlope(), settings.assumedSlopeBlending());
        double gullyZ = mix(slopeZ, slopeZ / slopeLength * settings.assumedSlope(), settings.assumedSlopeBlending());
        double[] stripe = new double[4];
        for (int octave = 0; octave < settings.octaves(); octave++) {
            double length = Math.hypot(gullyX, gullyZ);
            double directionX = length > EPSILON ? gullyX / length : 0;
            double directionZ = length > EPSILON ? gullyZ / length : 0;
            sampleStripes(stripe, x * frequency, z * frequency, directionX, directionZ, settings.cellScale(),
                    settings.normalization(), seed, octave);
            double sideX = stripe[2] * -frequency;
            double sideZ = stripe[3] * -frequency;
            double sine = stripe[1];
            double turn = Math.signum(sine) * strength * gullyWeight;
            gullyX += sideX * turn;
            gullyZ += sideZ * turn;

            double gullies = mix(fadeTarget, stripe[0] * gullyWeight, mask);
            offset += gullies * strength;
            magnitude += strength;
            fadeTarget = gullies;

            double rounding = mix(settings.creaseRounding(), settings.ridgeRounding(), clamp(stripe[0] + 0.5, 0, 1))
                    * roundingMultiplier;
            double octaveMask = easeOut(smoothStart(Math.abs(sine) * settings.gullyOnset(),
                    rounding * settings.gullyOnset()));
            mask = powInverse(mask, settings.detail()) * octaveMask;
            strength *= settings.persistence();
            frequency *= settings.lacunarity();
            roundingMultiplier *= settings.lacunarity();
        }
        return offset - inputFade * magnitude;
    }
    //endregion

    //region Stripes [条纹噪声] -- Phacelle noise: blended cosine stripes along a direction, partly normalized
    private static void sampleStripes(double[] out, double x, double z, double directionX, double directionZ,
            double cellScale, double normalization, long seed, int octave) {
        double sideX = -directionZ * cellScale * TAU;
        double sideZ = directionX * cellScale * TAU;
        double cellX = Math.floor(x);
        double cellZ = Math.floor(z);
        double fractionX = x - cellX;
        double fractionZ = z - cellZ;
        long baseX = (long) cellX;
        long baseZ = (long) cellZ;
        double cosine = 0;
        double sine = 0;
        double weights = 0;
        for (int i = -2; i <= 2; i++) {
            for (int j = -2; j <= 2; j++) {
                long hash = hash(baseX + i, baseZ + j, octave, seed);
                double fromX = fractionX - i - (hash >>> 40) * UNIT;
                double fromZ = fractionZ - j - ((hash >>> 16) & 0xFFFFFF) * UNIT;
                double distanceSquared = fromX * fromX + fromZ * fromZ;
                if (distanceSquared >= REACH_SQUARED) continue;

                double weight = Math.exp(-2 * distanceSquared) - WEIGHT_FLOOR;
                if (weight <= 0) continue;

                double wave = fromX * sideX + fromZ * sideZ + STRIPE_OFFSET;
                cosine += Math.cos(wave) * weight;
                sine += Math.sin(wave) * weight;
                weights += weight;
            }
        }
        double blendedCosine = weights > 0 ? cosine / weights : 0;
        double blendedSine = weights > 0 ? sine / weights : 0;
        double length = Math.max(1 - normalization, Math.hypot(blendedCosine, blendedSine));
        out[0] = blendedCosine / length;
        out[1] = blendedSine / length;
        out[2] = sideX;
        out[3] = sideZ;
    }

    private static long hash(long cellX, long cellZ, int octave, long seed) {
        return mix64(seed ^ mix64(cellX * 0x9E3779B97F4A7C15L + cellZ * 0xC2B2AE3D27D4EB4FL + octave));
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }
    //endregion

    //region Shaping [整形函数] -- the easing curves from the article
    private static double mix(double from, double to, double weight) {
        return from * (1 - weight) + to * weight;
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    private static double easeOut(double t) {
        double rest = 1 - clamp(t, 0, 1);
        return 1 - rest * rest;
    }

    private static double smoothStart(double t, double smoothing) {
        return t >= smoothing ? t - 0.5 * smoothing : 0.5 * t * t / smoothing;
    }

    private static double powInverse(double t, double power) {
        return 1 - Math.pow(1 - clamp(t, 0, 1), power);
    }
    //endregion

    /** 按水平坐标取归一化高度 h。 */
    @FunctionalInterface
    public interface HeightField {

        double sample(double x, double z);
    }

    /**
     * 滤镜参数：{@code scale} 首倍频条纹波长（格），{@code strength} 振幅系数（振幅 = strength × scale × gullyWeight 格，
     * 每倍频乘 {@code persistence}、波长除 {@code lacunarity}），{@code detail} 越小小沟越只留在陡坡，{@code *Rounding}
     * 脊与沟底的圆滑度，{@code *Onset} 坡度掩码的起势，{@code assumedSlope}/{@code assumedSlopeBlending} 把输入坡度当成
     * 定值的程度，{@code cellScale} 格子相对条纹波长的大小，{@code normalization} 条纹振幅部分归一化的阈值（0.5 即长度
     * 超过 0.5 的才拉到 1），{@code sampleDistance} 有限差分距离（格），{@code verticalScale} h 每单位多少格，
     * {@code fade} 淡出目标随 h 的系数。
     */
    public record Settings(double scale, int octaves, double lacunarity, double persistence, double strength,
            double gullyWeight, double detail, double ridgeRounding, double creaseRounding,
            double roundingMultiplier, double initialOnset, double gullyOnset, double assumedSlope,
            double assumedSlopeBlending, double cellScale, double normalization, double sampleDistance,
            double verticalScale, double fade) {

        public Settings withStrength(double value) {
            return new Settings(scale, octaves, lacunarity, persistence, value, gullyWeight, detail, ridgeRounding,
                    creaseRounding, roundingMultiplier, initialOnset, gullyOnset, assumedSlope, assumedSlopeBlending,
                    cellScale, normalization, sampleDistance, verticalScale, fade);
        }

        public Settings withFade(double value) {
            return new Settings(scale, octaves, lacunarity, persistence, strength, gullyWeight, detail, ridgeRounding,
                    creaseRounding, roundingMultiplier, initialOnset, gullyOnset, assumedSlope, assumedSlopeBlending,
                    cellScale, normalization, sampleDistance, verticalScale, value);
        }

        /** 各倍频强度之和（格），即 {@code strength × scale × Σ persistence^k}。 */
        public double getMagnitude() {
            double sum = 0;
            double octaveStrength = strength * scale;
            for (int octave = 0; octave < octaves; octave++) {
                sum += octaveStrength;
                octaveStrength *= persistence;
            }
            return sum;
        }

        /** |Δh| 的上限（h 单位）：每倍频淡出后的条纹不超过 {@code max(gullyWeight, fade)}，再减去的平地抬降不超过 fade。 */
        public double getDeltaBound() {
            return getMagnitude() * (Math.max(gullyWeight, fade) + fade) / verticalScale;
        }
    }
}
