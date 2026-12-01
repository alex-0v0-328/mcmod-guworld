package net.alex.guzhenrenworld.waterways;

import java.util.Arrays;
import java.util.List;

/**
 * 水系规划中的洼地填平、流向判定与汇流面积累加算法，纯内存网格数组运算而不访问世界。
 * <ul>
 *   <li>{@link #fill} 执行带微小梯度增量 {@link #EPSILON} 的 Priority-Flood 算法（Barnes 等，2014）：以水体、河口与边界
 *       格为初始种子，在八邻域网格（下标 {@code row * size + column}）上优先扩展最低格，将封闭洼地抬升至最低溢流口高度
 *       并按出队顺序记录拓扑序。可传每格权重乘到增量上（规划传 {@code 1 + 0.9 × 流向噪声}）：等权时填平区的增量按切比雪夫
 *       距离一圈圈铺开，溪流在湖面和平地上走成尺子般的 45° 直线；加权后按加权最短路铺开，平地上的流向随噪声弯曲。增量
 *       仍为万分之一格量级，不影响湖与汇点的判定。</li>
 *   <li>干旱域（{@code sinks}）每轮填洼后扫描八邻域局部最低点：若填平深度超过浅湖上限 {@link Waterways#LAKE_DEPTH}，则将该谷底格标记为内流汇点
 *       （{@link WaterwaysPlan.Kind#SINK}）并作为新种子重跑填洼（至多迭代 {@link #MAX_SINK_PASSES} 轮），使流入深谷的溪
 *       流自然终止于谷底，避免填出数十格深的人工湖或切穿高耸山脊；比较邻格时不看墙，否则贴着更低墙格的谷底永远成不了
 *       汇点。</li>
 *   <li>{@link #getLakes} 给别的域认湖：填后深至少 {@link Waterways#LAKE_MIN} 格的陆地格按八邻域连成片，片里最深处超过
 *       {@link Waterways#LAKE_DEPTH} 格（取整，留 {@value #ROUNDING} 格容去 ε 累加）的成湖，记下片内最低填洼高度作溢出口高度；
 *       流向与汇流照旧穿过湖，出口格接着成河。</li>
 *   <li>{@link #breach} 给深于 {@link Waterways#LAKE_MAX_DEPTH} 格的湖破口：从湖的出口顺流向往下走，把高于目标水位（湖底加
 *       {@link Waterways#LAKE_MAX_DEPTH}）的规划地面压到目标高，走到地面不高于目标为止；路长超过
 *       {@link Waterways#BREACH_LENGTH} 格或要切下 {@link Waterways#BREACH_CUT} 格以上（切穿山体）的不破，留作深湖。只改规划
 *       地面，刻河照出口河段的水位切出豁口（只降不升）。</li>
 *   <li>墙（{@link WaterwaysPlan.Kind#WALL}）不作种子、不被扩展，填洼高度记为正无穷，排在出队顺序末尾；被墙围死、够不
 *       到任何种子的陆地，每片最低一格设为汇点后重跑。</li>
 *   <li>{@link #getReceivers} 为每个陆地格在填洼后严格更低的八邻域中选择单位距离落差（按抖动后采样坐标计距）最大的邻居
 *       作为下游流向格；由于 Priority-Flood 保证父节点高度严格更低，所有陆地格必然存在有效流向。可另传每格的流向偏置
 *       （{@link Waterways#getRouteBias}）计入落差：只在严格更低的邻居里挑，不改填洼、湖与拓扑序，缓坡与填平的平地上
 *       几个邻居落差相近，偏置让溪流顺低频噪声的谷线汇成树状，不再成片平行直下；陡坡上真实落差远大于偏置，流向不变。</li>
 *   <li>{@link #mergeParallel} 合并并排的溪流：成河的陆地格若有严格更低、汇流更大且大于自己现流向格的邻格，改流进它
 *       （偏置后的平地上相邻两格常顺同一条谷线并排而下、一格之隔永不相交）；只改向更低的格，拓扑序不变，改完重算汇流。
 *       </li>
 *   <li>{@link #getCatchments} 按填洼出队逆序（高度由高到低）沿流向累加汇流格数，保证每个上游格必然先于其下游接收格完成
 *       统计。</li>
 * </ul>
 */

final class WaterwaysFlood {

    static final double EPSILON = 1e-4;
    private static final double ROUNDING = 0.5;
    private static final int MAX_SINK_PASSES = 8;
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] DZ = {0, 1, 1, 1, 0, -1, -1, -1};

    private WaterwaysFlood() {}

    static void fill(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int[] order, int size) {
        fill(kind, ground, filled, order, size, true);
    }

    static void fill(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int[] order, int size,
            boolean sinks) {
        fill(kind, ground, filled, order, size, sinks, null);
    }

    static void fill(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int[] order, int size,
            boolean sinks, double[] weight) {
        for (int pass = 0; ; pass++) {
            boolean[] closed = flood(kind, ground, filled, order, size, weight);
            if (addEnclosedSinks(kind, ground, closed, size)) {
                pass--;
                continue;
            }
            if (!sinks || pass == MAX_SINK_PASSES || !addSinks(kind, ground, filled, size)) break;
        }
    }

    static int[] getLakes(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int size, List<Double> spills) {
        int count = kind.length;
        int[] lake = new int[count];
        Arrays.fill(lake, -1);
        boolean[] seen = new boolean[count];
        int[] stack = new int[count];
        int[] members = new int[count];
        for (int start = 0; start < count; start++) {
            if (seen[start] || !isPit(kind, ground, filled, start)) continue;
            int top = 0;
            int found = 0;
            double deepest = 0;
            double spill = Double.POSITIVE_INFINITY;
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int cell = stack[--top];
                members[found++] = cell;
                deepest = Math.max(deepest, filled[cell] - ground[cell]);
                spill = Math.min(spill, filled[cell]);
                for (int direction = 0; direction < 8; direction++) {
                    int next = neighbor(cell, direction, size);
                    if (next < 0 || seen[next] || !isPit(kind, ground, filled, next)) continue;
                    seen[next] = true;
                    stack[top++] = next;
                }
            }
            if (deepest <= Waterways.LAKE_DEPTH + ROUNDING) continue;
            for (int member = 0; member < found; member++) {
                lake[members[member]] = spills.size();
            }
            spills.add(spill);
        }
        return lake;
    }

    static int[] breach(WaterwaysPlan.Kind[] kind, float[] ground, int[] receiver, int[] lake, List<Double> spills,
            int[] x, int[] z) {
        int lakes = spills.size();
        double[] floor = new double[lakes];
        Arrays.fill(floor, Double.POSITIVE_INFINITY);
        int[] exit = new int[lakes];
        Arrays.fill(exit, -1);
        for (int cell = 0; cell < kind.length; cell++) {
            int id = lake[cell];
            if (id < 0) continue;
            floor[id] = Math.min(floor[id], ground[cell]);
            int next = receiver[cell];
            if (next >= 0 && lake[next] != id && (exit[id] < 0 || ground[next] < ground[receiver[exit[id]]])) {
                exit[id] = cell;
            }
        }
        int breached = 0;
        int kept = 0;
        for (int id = 0; id < lakes; id++) {
            if (spills.get(id) - floor[id] <= Waterways.LAKE_MAX_DEPTH + ROUNDING || exit[id] < 0) continue;
            double target = floor[id] + Waterways.LAKE_MAX_DEPTH;
            int[] path = new int[kind.length];
            int steps = 0;
            double length = 0;
            boolean open = false;
            for (int from = exit[id], cell = receiver[from]; cell >= 0; from = cell, cell = receiver[cell]) {
                length += Math.hypot(x[cell] - x[from], z[cell] - z[from]);
                if (ground[cell] <= target) {
                    open = true;
                    break;
                }
                boolean edge = kind[cell] == WaterwaysPlan.Kind.EDGE;
                if (kind[cell] != WaterwaysPlan.Kind.LAND && !edge || length > Waterways.BREACH_LENGTH
                        || ground[cell] - target > Waterways.BREACH_CUT) {
                    break;
                }
                path[steps++] = cell;
                if (edge) {
                    open = true;
                    break;
                }
            }
            if (!open) {
                kept++;
                continue;
            }
            for (int step = 0; step < steps; step++) {
                ground[path[step]] = (float) target;
            }
            breached++;
        }
        return new int[] {breached, kept};
    }

    static int neighbor(int cell, int direction, int size) {
        int column = cell % size + DX[direction];
        int row = cell / size + DZ[direction];
        return column < 0 || row < 0 || column >= size || row >= size ? -1 : row * size + column;
    }

    private static boolean isPit(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int cell) {
        return kind[cell] == WaterwaysPlan.Kind.LAND && filled[cell] - ground[cell] >= Waterways.LAKE_MIN;
    }

    static int[] getCatchments(int[] receiver, int[] order) {
        int[] catchment = new int[receiver.length];
        Arrays.fill(catchment, 1);
        for (int index = order.length - 1; index >= 0; index--) {
            int cell = order[index];
            if (receiver[cell] >= 0) catchment[receiver[cell]] += catchment[cell];
        }
        return catchment;
    }

    static int[] getReceivers(WaterwaysPlan.Kind[] kind, double[] filled, int[] x, int[] z, int size) {
        return getReceivers(kind, filled, new double[kind.length], x, z, size);
    }

    static int[] getReceivers(WaterwaysPlan.Kind[] kind, double[] filled, double[] bias, int[] x, int[] z, int size) {
        int[] receiver = new int[kind.length];
        Arrays.fill(receiver, -1);
        WaterwaysPool.forEach(kind.length, cell -> {
            if (kind[cell] != WaterwaysPlan.Kind.LAND) return;
            double steepest = Double.NEGATIVE_INFINITY;
            for (int direction = 0; direction < 8; direction++) {
                int next = neighbor(cell, direction, size);
                if (next < 0 || filled[next] >= filled[cell]) continue;
                double fall = (filled[cell] - filled[next] + bias[cell] - bias[next])
                        / Math.hypot(x[next] - x[cell], z[next] - z[cell]);
                if (fall <= steepest) continue;
                steepest = fall;
                receiver[cell] = next;
            }
        });
        return receiver;
    }

    static int[] mergeParallel(WaterwaysPlan.Kind[] kind, double[] filled, int[] receiver, int[] catchment,
            int[] order, int threshold, int size) {
        int[] merged = receiver.clone();
        for (int cell = 0; cell < kind.length; cell++) {
            if (kind[cell] != WaterwaysPlan.Kind.LAND || catchment[cell] < threshold || receiver[cell] < 0) continue;
            int best = -1;
            int bestCatchment = catchment[receiver[cell]];
            for (int direction = 0; direction < 8; direction++) {
                int next = neighbor(cell, direction, size);
                if (next < 0 || next == receiver[cell] || filled[next] >= filled[cell]) continue;
                if (kind[next] != WaterwaysPlan.Kind.LAND && kind[next] != WaterwaysPlan.Kind.SINK) continue;
                if (catchment[next] <= Math.max(bestCatchment, catchment[cell])) continue;
                best = next;
                bestCatchment = catchment[next];
            }
            if (best >= 0) merged[cell] = best;
        }
        System.arraycopy(merged, 0, receiver, 0, receiver.length);
        return getCatchments(receiver, order);
    }

    private static boolean[] flood(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int[] order,
            int size, double[] weight) {
        int count = kind.length;
        boolean[] closed = new boolean[count];
        int popped = 0;
        Heap open = new Heap(count);
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] == WaterwaysPlan.Kind.LAND) continue;
            closed[cell] = true;
            if (kind[cell] == WaterwaysPlan.Kind.WALL) {
                filled[cell] = Double.POSITIVE_INFINITY;
                continue;
            }
            filled[cell] = ground[cell];
            open.push(filled[cell], cell);
        }
        while (!open.isEmpty()) {
            int cell = open.pop();
            order[popped++] = cell;
            for (int direction = 0; direction < 8; direction++) {
                int next = neighbor(cell, direction, size);
                if (next < 0 || closed[next]) continue;
                filled[next] = Math.max(ground[next], filled[cell] + EPSILON * (weight == null ? 1 : weight[next]));
                closed[next] = true;
                open.push(filled[next], next);
            }
        }
        for (int cell = 0; cell < count; cell++) {
            if (kind[cell] == WaterwaysPlan.Kind.WALL) order[popped++] = cell;
        }
        return closed;
    }

    private static boolean addEnclosedSinks(WaterwaysPlan.Kind[] kind, float[] ground, boolean[] closed, int size) {
        boolean added = false;
        int[] stack = null;
        for (int start = 0; start < kind.length; start++) {
            if (closed[start]) continue;
            if (stack == null) stack = new int[kind.length];
            int lowest = start;
            int top = 0;
            stack[top++] = start;
            closed[start] = true;
            while (top > 0) {
                int cell = stack[--top];
                if (ground[cell] < ground[lowest]) lowest = cell;
                for (int direction = 0; direction < 8; direction++) {
                    int next = neighbor(cell, direction, size);
                    if (next < 0 || closed[next]) continue;
                    closed[next] = true;
                    stack[top++] = next;
                }
            }
            kind[lowest] = WaterwaysPlan.Kind.SINK;
            added = true;
        }
        return added;
    }

    private static boolean addSinks(WaterwaysPlan.Kind[] kind, float[] ground, double[] filled, int size) {
        boolean added = false;
        for (int cell = 0; cell < kind.length; cell++) {
            if (kind[cell] != WaterwaysPlan.Kind.LAND || filled[cell] - ground[cell] <= Waterways.LAKE_DEPTH) continue;
            boolean lowest = true;
            for (int direction = 0; direction < 8 && lowest; direction++) {
                int next = neighbor(cell, direction, size);
                lowest = next < 0 || kind[next] == WaterwaysPlan.Kind.WALL || ground[next] >= ground[cell];
            }
            if (!lowest) continue;
            kind[cell] = WaterwaysPlan.Kind.SINK;
            added = true;
        }
        return added;
    }


    private static final class Heap {

        private final double[] keys;
        private final int[] values;
        private int size;

        private Heap(int capacity) {
            keys = new double[capacity];
            values = new int[capacity];
        }

        private boolean isEmpty() {
            return size == 0;
        }

        private void push(double key, int value) {
            int index = size++;
            while (index > 0) {
                int parent = (index - 1) >>> 1;
                if (keys[parent] <= key) break;
                keys[index] = keys[parent];
                values[index] = values[parent];
                index = parent;
            }
            keys[index] = key;
            values[index] = value;
        }

        private int pop() {
            int top = values[0];
            double key = keys[--size];
            int value = values[size];
            int index = 0;
            while (true) {
                int child = 2 * index + 1;
                if (child >= size) break;
                if (child + 1 < size && keys[child + 1] < keys[child]) child++;
                if (keys[child] >= key) break;
                keys[index] = keys[child];
                values[index] = values[child];
                index = child;
            }
            keys[index] = key;
            values[index] = value;
            return top;
        }
    }
}
