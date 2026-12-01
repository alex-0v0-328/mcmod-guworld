package net.alex.guzhenrenworld.waterways;

/**
 * 南疆喀斯特洞网：建图时由 {@link KarstPlanner} 算好的胶囊段（两端点 + 半径）与 32 格网格索引，区块生成时只查索引。
 * <ul>
 *   <li>{@link #getDensity}：点到所在网格各胶囊的「距离 − 半径」取小再乘 {@link #SLOPE}，洞里为负；网格里没有胶囊时
 *       返回正无穷，调用方据此跳过。由 {@code WaterwaysDensity} 与地形密度取小，只降不升。</li>
 *   <li>{@link #getWater}：点在湿段管内且低于该段水位时返回水位，否则 {@code NaN}；水位等于这段管道所通出口处河或湖的
 *       水面，管道登记在本索引里，放水只认这里。</li>
 *   <li>同一张图只读，线程安全；网格覆盖整个区域（{@code border} 见 {@link KarstPlanner}）。</li>
 * </ul>
 */
public final class KarstNetwork {

    public static final int CELL = 32;
    public static final double SLOPE = 0.1;
    private static final int STRIDE = 8;
    private static final int[] NONE = new int[0];

    private final float[] segments;
    private final int count;
    private final int origin;
    private final int side;
    private final int[][] buckets;
    private final float[] mouths;

    KarstNetwork(float[] segments, int count, int origin, int side, int[][] buckets, float[] mouths) {
        this.segments = segments;
        this.count = count;
        this.origin = origin;
        this.side = side;
        this.buckets = buckets;
        this.mouths = mouths;
    }

    public static KarstNetwork empty() {
        return new KarstNetwork(new float[0], 0, 0, 0, new int[0][], new float[0]);
    }

    public int mouths() {
        return mouths.length / 7;
    }

    /** 第 m 个口：{@code [类型（0 落水洞、1 泉口）, 内端 x, y, z, 外端 x, y, z]}，落水洞外端是井口，泉口外端在河道里。 */
    public float[] mouth(int m) {
        return java.util.Arrays.copyOfRange(mouths, m * 7, m * 7 + 7);
    }

    public int segments() {
        return count;
    }

    public float x0(int s) {
        return segments[s * STRIDE];
    }

    public float y0(int s) {
        return segments[s * STRIDE + 1];
    }

    public float z0(int s) {
        return segments[s * STRIDE + 2];
    }

    public float x1(int s) {
        return segments[s * STRIDE + 3];
    }

    public float y1(int s) {
        return segments[s * STRIDE + 4];
    }

    public float z1(int s) {
        return segments[s * STRIDE + 5];
    }

    public float radius(int s) {
        return segments[s * STRIDE + 6];
    }

    public float level(int s) {
        return segments[s * STRIDE + 7];
    }

    public boolean touches(int x, int z) {
        return bucket(x, z).length > 0;
    }

    public double getDensity(int x, int y, int z) {
        int[] near = bucket(x, z);
        if (near.length == 0) return Double.POSITIVE_INFINITY;
        double best = Double.POSITIVE_INFINITY;
        for (int s : near) best = Math.min(best, distance(s, x, y, z) - radius(s));
        return best * SLOPE;
    }

    public double getWater(int x, int y, int z) {
        for (int s : bucket(x, z)) {
            float level = level(s);
            if (!Float.isNaN(level) && y < level && distance(s, x, y, z) < radius(s)) return level;
        }
        return Double.NaN;
    }

    public int[] getSpan(int x, int z) {
        int[] near = bucket(x, z);
        if (near.length == 0) return null;
        float low = Float.MAX_VALUE;
        float high = -Float.MAX_VALUE;
        for (int s : near) {
            low = Math.min(low, Math.min(y0(s), y1(s)) - radius(s));
            high = Math.max(high, Math.max(y0(s), y1(s)) + radius(s));
        }
        return new int[]{(int) Math.floor(low), (int) Math.ceil(high)};
    }

    private int[] bucket(int x, int z) {
        int cx = Math.floorDiv(x - origin, CELL);
        int cz = Math.floorDiv(z - origin, CELL);
        if (cx < 0 || cz < 0 || cx >= side || cz >= side) return NONE;
        int[] found = buckets[cz * side + cx];
        return found == null ? NONE : found;
    }

    private double distance(int s, double x, double y, double z) {
        int at = s * STRIDE;
        double ax = segments[at], ay = segments[at + 1], az = segments[at + 2];
        double dx = segments[at + 3] - ax, dy = segments[at + 4] - ay, dz = segments[at + 5] - az;
        double length = dx * dx + dy * dy + dz * dz;
        double t = length == 0 ? 0 : Math.clamp(((x - ax) * dx + (y - ay) * dy + (z - az) * dz) / length, 0, 1);
        double px = ax + t * dx - x, py = ay + t * dy - y, pz = az + t * dz - z;
        return Math.sqrt(px * px + py * py + pz * pz);
    }

    static int[][] index(float[] segments, int count, int origin, int side) {
        int[][] buckets = new int[side * side][];
        int[] sizes = new int[side * side];
        for (int pass = 0; pass < 2; pass++) {
            for (int s = 0; s < count; s++) {
                int at = s * STRIDE;
                float r = segments[at + 6];
                int x0 = getCell(Math.min(segments[at], segments[at + 3]) - r, origin);
                int x1 = getCell(Math.max(segments[at], segments[at + 3]) + r, origin);
                int z0 = getCell(Math.min(segments[at + 2], segments[at + 5]) - r, origin);
                int z1 = getCell(Math.max(segments[at + 2], segments[at + 5]) + r, origin);
                for (int cz = Math.max(0, z0); cz <= Math.min(side - 1, z1); cz++) {
                    for (int cx = Math.max(0, x0); cx <= Math.min(side - 1, x1); cx++) {
                        int cell = cz * side + cx;
                        if (pass == 0) {
                            sizes[cell]++;
                        } else {
                            buckets[cell][--sizes[cell]] = s;
                        }
                    }
                }
            }
            if (pass == 0) {
                for (int cell = 0; cell < sizes.length; cell++) {
                    if (sizes[cell] > 0) buckets[cell] = new int[sizes[cell]];
                }
            }
        }
        return buckets;
    }

    private static int getCell(double block, int origin) {
        return Math.floorDiv((int) Math.floor(block) - origin, CELL);
    }
}
