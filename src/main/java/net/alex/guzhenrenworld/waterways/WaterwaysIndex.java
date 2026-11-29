package net.alex.guzhenrenworld.waterways;

import java.util.List;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jetbrains.annotations.Nullable;

/**
 * 由 {@link WaterwaysPlan} 构建的水系河道线段空间索引：规划经 {@link WaterwaysCourse} 整形成弯曲河段，段上相邻两点
 * 连成一条有向短线段（至多 {@value WaterwaysCourse#MAX_PIECE} 格）。
 * <ul>
 *   <li>每条线段保存首尾两端的河宽以及由 {@link WaterwaysProfile} 计算的首尾水位（{@link Waterways#KNOTS} + 1 个节
 *       点）；初始化时按区域网格（{@link Waterways.Region#cell()}）建立空间分桶，
 *       将每条线段注册到其河宽、岸带与蜿蜒偏移（{@link #getReach}）所能触及的全部网格桶中，使单列查询只需遍历所在桶的紧
 *       凑数组。</li>
 *   <li>{@link #getSurface} 对桶内各线段计算刻河目标高度并取最小值（不同于论文公式 31 的反距离加权，取最小值可确保干支
 *       流交汇口必定挖通）：落入河宽内时返回抛物线河底高度，落入岸带内时按 Smoothstep 从水面平滑抬升至原地面上方
 *       {@link Waterways#BANK_MARGIN} 格。</li>
 *   <li>河底横截面（{@link #getBottom}）在河岸边缘处对齐顶层水块底面（{@code ceil(level) - 1}，保证边缘至少有 1 格水
 *       深），向内按抛物线加深至 {@link Waterways#getDepth}；弯度够大的线段内弯一侧垫浅（
 *       {@link Channel#shoal()}），{@link #getShoal} 给内岸贴水一带的水位（别处 NaN）。岸带宽随下切加宽，要先读到
 *       地面高才知道，所以岸带列按最宽的可能进桶、取地面后再裁；岸坡近水处抬得快、往外放缓。
 *       ⚠ 噪声每 4 格取一次再插值：截面几格内落差大、或贴水的岸抬得慢，实际地面都会比设计低一两格，水就放不
 *       下或漏出河道（试过外弯加深与平滑起坡，漏出河道的水块多了两倍）。</li>
 *   <li>{@link #getChannel} 查询某水平点命中的河道参数：取所有覆盖线段的最低河底；在干旱域中仅河宽 ≥
 *       {@link Waterways#DRY_WIDTH}的线段视为有水，交汇处优先取有水线段的最低水位。</li>
 *   <li>线段字段数组支持通过 {@link #save} 与 {@link #load} 以原始浮点位模式序列化到维度存档，加载时自动校验数值有限性
 *       并重建空间分桶。</li>
 * </ul>
 */

public final class WaterwaysIndex {

    private static final String[] FIELDS = Stream.concat(Stream.of("x0", "z0", "x1", "z1", "width0", "width1", "bend"),
            IntStream.rangeClosed(0, Waterways.KNOTS).mapToObj(knot -> "level" + knot)).toArray(String[]::new);
    private static final int BEND = 6;
    private static final int LEVELS = 7;

    private final Waterways.Region region;
    private final float[][] fields;
    private final int segments;
    private final int size;
    private final int[] start;
    private final int[] members;

    private WaterwaysIndex(Waterways.Region region, float[][] fields) {
        this.region = region;
        this.fields = fields;
        this.segments = fields[0].length;
        this.size = region.cells();
        this.start = new int[size * size + 1];
        int[] reach = new int[segments * 4];
        for (int segment = 0; segment < segments; segment++) {
            double margin = getReach(segment);
            reach[segment * 4] = bucketOf(Math.min(x0(segment), x1(segment)) - margin);
            reach[segment * 4 + 1] = bucketOf(Math.max(x0(segment), x1(segment)) + margin);
            reach[segment * 4 + 2] = bucketOf(Math.min(z0(segment), z1(segment)) - margin);
            reach[segment * 4 + 3] = bucketOf(Math.max(z0(segment), z1(segment)) + margin);
            for (int row = reach[segment * 4 + 2]; row <= reach[segment * 4 + 3]; row++) {
                for (int column = reach[segment * 4]; column <= reach[segment * 4 + 1]; column++) {
                    start[row * size + column + 1]++;
                }
            }
        }
        for (int bucket = 0; bucket < size * size; bucket++) {
            start[bucket + 1] += start[bucket];
        }
        this.members = new int[start[size * size]];
        int[] next = start.clone();
        for (int segment = 0; segment < segments; segment++) {
            for (int row = reach[segment * 4 + 2]; row <= reach[segment * 4 + 3]; row++) {
                for (int column = reach[segment * 4]; column <= reach[segment * 4 + 1]; column++) {
                    members[next[row * size + column]++] = segment;
                }
            }
        }
    }

    public static WaterwaysIndex of(WaterwaysPlan plan, GroundHeights ground, NormalNoise meander) {
        List<WaterwaysCourse.Reach> reaches = WaterwaysCourse.of(plan, ground::sample);
        WaterwaysProfile profile = WaterwaysProfile.of(plan, reaches, ground, meander);
        int count = 0;
        for (WaterwaysCourse.Reach reach : reaches) {
            count += reach.points() - 1;
        }
        float[][] fields = new float[FIELDS.length][count];
        int segment = 0;
        for (int reach = 0; reach < reaches.size(); reach++) {
            WaterwaysCourse.Reach course = reaches.get(reach);
            for (int point = 0; point < course.points() - 1; point++, segment++) {
                fields[0][segment] = (float) course.x()[point];
                fields[1][segment] = (float) course.z()[point];
                fields[2][segment] = (float) course.x()[point + 1];
                fields[3][segment] = (float) course.z()[point + 1];
                fields[4][segment] = (float) course.width()[point];
                fields[5][segment] = (float) course.width()[point + 1];
                fields[BEND][segment] = (float) ((course.bend()[point] + course.bend()[point + 1]) / 2);
                fields[LEVELS][segment] = profile.level(reach, point);
                fields[LEVELS + 1][segment] = profile.level(reach, point + 1);
            }
        }
        return new WaterwaysIndex(plan.region(), fields);
    }

    public static WaterwaysIndex empty(Waterways.Region region) {
        return new WaterwaysIndex(region, new float[FIELDS.length][0]);
    }

    public static WaterwaysIndex load(CompoundTag tag, Waterways.Region region) {
        float[][] fields = new float[FIELDS.length][];
        for (int field = 0; field < FIELDS.length; field++) {
            int[] bits = tag.getIntArray(FIELDS[field]);
            fields[field] = new float[bits.length];
            for (int segment = 0; segment < bits.length; segment++) {
                fields[field][segment] = Float.intBitsToFloat(bits[segment]);
                if (!Float.isFinite(fields[field][segment])) {
                    throw new IllegalArgumentException("waterways index value");
                }
            }
            if (bits.length != fields[0].length) throw new IllegalArgumentException("ragged waterways index");
        }
        return new WaterwaysIndex(region, fields);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        for (int field = 0; field < FIELDS.length; field++) {
            int[] bits = new int[segments];
            for (int segment = 0; segment < segments; segment++) {
                bits[segment] = Float.floatToRawIntBits(fields[field][segment]);
            }
            tag.putIntArray(FIELDS[field], bits);
        }
        return tag;
    }

    public int segments() {
        return segments;
    }

    public float x0(int segment) {
        return fields[0][segment];
    }

    public float z0(int segment) {
        return fields[1][segment];
    }

    public float x1(int segment) {
        return fields[2][segment];
    }

    public float z1(int segment) {
        return fields[3][segment];
    }

    public float width0(int segment) {
        return fields[4][segment];
    }

    public float width1(int segment) {
        return fields[5][segment];
    }

    public float bend(int segment) {
        return fields[BEND][segment];
    }

    public float level(int segment, int knot) {
        return fields[LEVELS + knot][segment];
    }

    public int getBucket(int x, int z) {
        int column = Math.floorDiv(x - region.origin(), region.cell());
        int row = Math.floorDiv(z - region.origin(), region.cell());
        if (column < 0 || row < 0 || column >= size || row >= size) return -1;
        int bucket = row * size + column;
        return start[bucket] == start[bucket + 1] ? -1 : bucket;
    }

    public double getSurface(int bucket, double x, double z, DoubleUnaryOperator ground) {
        double surface = Double.POSITIVE_INFINITY;
        double groundHeight = Double.NaN;
        for (int member = start[bucket]; member < start[bucket + 1]; member++) {
            int segment = members[member];
            double along = getAlong(segment, x, z);
            double distance = getDistance(segment, along, x, z);
            double width = width0(segment) + along * (width1(segment) - width0(segment));
            double half = width / 2;
            double bank = Waterways.getBank(width);
            double widest = Math.max(bank, Waterways.BANK_MAX);
            if (distance >= half + widest) continue;
            double level = getLevel(segment, along);
            double inner = getInner(segment, x, z);
            double target;
            if (distance <= half) {
                target = getBottom(level, width, inner * distance / half, Math.abs(bend(segment)));
            } else {
                if (Double.isNaN(groundHeight)) groundHeight = ground.applyAsDouble(level + Waterways.INCISION);
                double reach = Math.clamp(Waterways.BANK_SLOPE * (groundHeight - level), bank, widest);
                double share = (distance - half) / reach;
                if (share >= 1) continue;
                double rise = share * (2 - share);
                target = level + rise * (groundHeight + Waterways.BANK_MARGIN - level);
            }
            surface = Math.min(surface, target);
        }
        return surface;
    }

    public @Nullable Channel getChannel(int bucket, double x, double z) {
        double bottom = Double.POSITIVE_INFINITY;
        double wetLevel = Double.POSITIVE_INFINITY;
        double dryLevel = Double.POSITIVE_INFINITY;
        boolean shoal = false;
        for (int member = start[bucket]; member < start[bucket + 1]; member++) {
            int segment = members[member];
            double along = getAlong(segment, x, z);
            double width = width0(segment) + along * (width1(segment) - width0(segment));
            double distance = getDistance(segment, along, x, z);
            if (distance > width / 2) continue;
            double level = getLevel(segment, along);
            double lateral = getInner(segment, x, z) * distance / (width / 2);
            double floor = getBottom(level, width, lateral, Math.abs(bend(segment)));
            if (floor < bottom) {
                bottom = floor;
                shoal = Math.abs(bend(segment)) >= Waterways.SHOAL && lateral > Waterways.SHOAL;
            }
            if (!region.dry() || width >= Waterways.DRY_WIDTH) {
                wetLevel = Math.min(wetLevel, level);
            } else {
                dryLevel = Math.min(dryLevel, level);
            }
        }
        if (bottom == Double.POSITIVE_INFINITY) return null;
        boolean wet = wetLevel != Double.POSITIVE_INFINITY;
        return new Channel(wet ? wetLevel : dryLevel, bottom, wet, shoal);
    }

    public double getShoal(int bucket, double x, double z) {
        double shoal = Double.NaN;
        for (int member = start[bucket]; member < start[bucket + 1]; member++) {
            int segment = members[member];
            double along = getAlong(segment, x, z);
            double half = (width0(segment) + along * (width1(segment) - width0(segment))) / 2;
            double distance = getDistance(segment, along, x, z);
            if (distance <= half) return Double.NaN;
            if (distance > half + Waterways.SHOAL_BANK || Math.abs(bend(segment)) < Waterways.SHOAL
                    || getInner(segment, x, z) <= 0 || region.dry() && 2 * half < Waterways.DRY_WIDTH) {
                continue;
            }
            double level = getLevel(segment, along);
            shoal = Double.isNaN(shoal) ? level : Math.min(shoal, level);
        }
        return shoal;
    }

    private static double getBottom(double level, double width, double lateral, double bend) {
        double filled = bend >= Waterways.SHOAL && lateral > 0 ? Waterways.SHOAL_FILL * bend * lateral : 0;
        return Math.ceil(level) - 1 - (Waterways.getDepth(width) - 1) * (1 - lateral * lateral) * (1 - filled);
    }

    private double getInner(int segment, double x, double z) {
        double side = (x1(segment) - x0(segment)) * (z - z0(segment)) - (z1(segment) - z0(segment)) * (x - x0(segment));
        return Math.signum(side) * (bend(segment) < 0 ? -1 : 1);
    }

    private double getLevel(int segment, double along) {
        double scaled = along * Waterways.KNOTS;
        int knot = Math.min((int) scaled, Waterways.KNOTS - 1);
        double from = level(segment, knot);
        return from + (scaled - knot) * (level(segment, knot + 1) - from);
    }

    private double getAlong(int segment, double x, double z) {
        double dx = x1(segment) - x0(segment);
        double dz = z1(segment) - z0(segment);
        double lengthSquared = dx * dx + dz * dz;
        return lengthSquared == 0 ? 0
                : Math.clamp(((x - x0(segment)) * dx + (z - z0(segment)) * dz) / lengthSquared, 0.0, 1.0);
    }

    private double getDistance(int segment, double along, double x, double z) {
        double offsetX = x - x0(segment) - along * (x1(segment) - x0(segment));
        double offsetZ = z - z0(segment) - along * (z1(segment) - z0(segment));
        return Math.sqrt(offsetX * offsetX + offsetZ * offsetZ);
    }

    private double getReach(int segment) {
        double width = Math.max(width0(segment), width1(segment));
        return width / 2 + Math.max(Waterways.getBank(width), Waterways.BANK_MAX) + Waterways.MEANDER + 1;
    }

    private int bucketOf(double coordinate) {
        return Math.clamp(Math.floorDiv((int) Math.floor(coordinate) - region.origin(), region.cell()), 0, size - 1);
    }

    static boolean isSegment(WaterwaysPlan plan, int cell) {
        return plan.isStream(cell, plan.region().minCatchment()) && plan.receiver(cell) >= 0;
    }

    public record Channel(double level, double bottom, boolean wet, boolean shoal) {}
}
