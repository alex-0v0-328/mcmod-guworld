package net.alex.guzhenrenworld.waterways;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 把水文规划（{@link WaterwaysPlan}）的格点折线整形成弯曲河道：一条河段（{@link Reach}）是两个汇流点之间的一串点。
 * <ul>
 *   <li>分段：成河格里上游来水不是恰好一条的（源头、汇流点）各起一段，顺流向走到下一个汇流点或终点（水、河口、汇点、
 *       边缘）为止。汇流点 J 流向 c 时，流入 J 的各段都以 J 为控制点、止于 J 与 c 的中点，J 起头的下游段从同一中点起，
 *       所以支流顺着干流方向并入。</li>
 *   <li>磨圆：控制点做 {@value #ROUNDS} 轮切角（两端不动），再按 {@value #PIECE} 格等距重采样；每点带河宽与规划地面高
 *       （海平面以下按海平面）。</li>
 *   <li>弯曲：沿河长在法线方向横向偏移，三种波长（网格边长的 {@link #WAVES} 倍）的噪声叠加；幅度上限为网格边长的
 *       {@link Waterways#SWAY} 倍，坡度到 {@value #STEEP} 时收到 {@value #FLAT_FLOOR} 倍，段两端
 *       {@value #PIN} 个网格内收到零。⚠ 另受让位限制：离别的河段越近越小（间距减两河半宽与 {@value #CLEARANCE} 格后
 *       取一半），所以相邻两条河各自摆动也碰不到，汇流点附近自然不动。</li>
 *   <li>约束：每 {@value #CONFINE_EVERY} 个点查一次中线与两岸外 {@value #SIDE} 格的地面，哪侧比中线低 {@value #PERCH} 格
 *       以上（岸兜不住水）就在法线上让位范围内每 {@value #CONFINE_STEP} 格找最低地面并挪过去，未查的点在前后两个查过
 *       的点之间线性取偏移，段两端不动。⚠ 读地面是建图最贵的一步（福地每次约 13 µs × 线程数），查得更密会直接拖长
 *       建图。</li>
 *   <li>收尾：再切角两轮，然后按弯曲程度取点（偏离连线不过 {@value #BEND} 格的点并掉，一段至多
 *       {@value #MAX_PIECE} 格，弯处密、直处疏）；同一段上两点近到两河宽以内、沿河却绕了更远的，截掉中间的圈；河宽乘一层
 *       {@value #PINCH_WAVE} 格尺度的噪声（±{@value #PINCH}，夹在源头宽与顶宽之间），干旱域不变宽以免有水段断续。</li>
 *   <li>坡度与截面：每点坡度取前后各 {@value #GRADE_SPAN} 个网格内规划地面的落差除以河长（入水段不计最后
 *       {@value #FLARE_STEP} 格落差）；按 {@link Waterways#getNarrow} 收窄河宽，按 {@link Waterways#getDepth} 与
 *       {@link Waterways#getFlat} 给水深；干旱域画宽 {@link Waterways#DRY_SPREAD} 倍，只有水力河宽够
 *       {@link Waterways#DRY_WIDTH} 的点记有水。</li>
 *   <li>河口与弯度：止于水、河口或湖的段（干旱域除外）最后 {@value #FLARE_CELLS} 个网格逐渐展宽到 {@value #FLARE} 倍
 *       （这一段规划地面除去入水的 {@value #FLARE_STEP} 格落差，坡度超过 {@value #FLARE_GRADE} 就不展：
 *       陡岸上展宽会把更低的地面圈进河道，水放不下），
 *       至多 {@link Waterways#getMouth} 格；每点的弯度取前后各两点的转角除以走过的长度，转弯半径
 *       {@value #BEND_RADIUS} 格及以内记满（±1），供刻河做内弯浅滩。</li>
 *   <li>噪声只用世界种子与格点下标散列，同一规划整形结果不变；影响结果的常量都拼进 {@link #PARAMETERS}。</li>
 * </ul>
 */

final class WaterwaysCourse {

    static final double PIECE = 6.0;
    static final double MAX_PIECE = 8.0;
    static final double BEND = 0.35;
    static final int ROUNDS = 2;
    static final double PIN = 1.5;
    static final double STEEP = 0.08;
    static final double FLAT_FLOOR = 0.15;
    static final double CLEARANCE = 3.0;
    static final double SIDE = 3.0;
    static final double PERCH = 1.0;
    static final double CONFINE_STEP = 2.0;
    static final int CONFINE_EVERY = 4;
    static final double PINCH = 0.3;
    static final double PINCH_WAVE = 14.0;
    private static final double PIN_SHARE = 0.3;
    private static final double GAIN = 1.7;
    private static final double[] WAVES = {1.25, 2.8, 6.25};
    private static final double[] WEIGHTS = {0.2, 0.4, 0.4};
    private static final double LOOP_SPAN = 48.0;
    private static final double LOOP_WIDTHS = 12.0;
    private static final int GRID = 16;
    private static final int X = 0;
    private static final int Z = 1;
    private static final int WIDTH = 2;
    private static final int PLANNED = 3;
    private static final int BENDS = 4;
    static final double FLARE = 2.0;
    static final double FLARE_GRADE = 0.04;
    static final double FLARE_STEP = 2.0;
    static final double FLARE_CELLS = 1.5;
    static final double BEND_RADIUS = 10.0;
    static final double GRADE_SPAN = 1.0;
    static final String PARAMETERS = String.join("/", String.valueOf(PIECE), String.valueOf(MAX_PIECE),
            String.valueOf(BEND), String.valueOf(ROUNDS),
            String.valueOf(PIN), String.valueOf(STEEP), String.valueOf(CLEARANCE), String.valueOf(PERCH),
            String.valueOf(CONFINE_EVERY),
            String.valueOf(PINCH), Arrays.toString(WAVES), String.valueOf(FLARE),
            String.valueOf(FLARE_GRADE), String.valueOf(FLARE_STEP),
            String.valueOf(FLARE_CELLS),
            String.valueOf(BEND_RADIUS), String.valueOf(GRADE_SPAN));

    private WaterwaysCourse() {}

    static List<Reach> of(WaterwaysPlan plan, Ground ground) {
        int count = plan.count();
        int[] feeders = new int[count];
        for (int cell = 0; cell < count; cell++) {
            if (WaterwaysIndex.isSegment(plan, cell)) feeders[plan.receiver(cell)]++;
        }
        int[] reachOf = new int[count];
        Arrays.fill(reachOf, -1);
        List<int[]> chains = new ArrayList<>();
        for (int cell = 0; cell < count; cell++) {
            if (!WaterwaysIndex.isSegment(plan, cell) || feeders[cell] == 1) continue;
            reachOf[cell] = chains.size();
            chains.add(getChain(plan, cell, feeders));
        }
        double[][][] bases = new double[chains.size()][][];
        WaterwaysPool.forEach(bases.length, reach -> bases[reach] = getBase(plan, chains.get(reach), feeders));
        double[][] room = getRoom(plan.region(), bases);
        Reach[] reaches = new Reach[bases.length];
        WaterwaysPool.forEach(bases.length, reach -> {
            int[] chain = chains.get(reach);
            int end = chain[chain.length - 1];
            boolean entry = plan.kind(end) == WaterwaysPlan.Kind.WATER || plan.kind(end) == WaterwaysPlan.Kind.OUTLET
                    || plan.lake(end) >= 0;
            reaches[reach] = shape(plan, bases[reach], room[reach], chain, ground, entry,
                    WaterwaysIndex.isSegment(plan, end) ? reachOf[end] : -1);
        });
        return List.of(reaches);
    }

    private static int[] getChain(WaterwaysPlan plan, int head, int[] feeders) {
        int length = 2;
        for (int cell = plan.receiver(head); WaterwaysIndex.isSegment(plan, cell) && feeders[cell] == 1;
                cell = plan.receiver(cell)) {
            length++;
        }
        int[] chain = new int[length];
        chain[0] = head;
        for (int index = 1; index < length; index++) {
            chain[index] = plan.receiver(chain[index - 1]);
        }
        return chain;
    }

    private static double[][] getBase(WaterwaysPlan plan, int[] chain, int[] feeders) {
        int last = chain.length - 1;
        boolean onward = WaterwaysIndex.isSegment(plan, chain[last]);
        double[][] control = new double[4][chain.length + (onward ? 1 : 0)];
        for (int index = 0; index <= last; index++) {
            setNode(plan, control, index, chain[index], chain[Math.max(0, index - 1)]);
        }
        if (onward) {
            setNode(plan, control, last + 1, plan.receiver(chain[last]), chain[last]);
            setMiddle(control, last + 1, last);
        }
        if (feeders[chain[0]] >= 2) {
            double[][] next = new double[4][1];
            setNode(plan, next, 0, chain[1], chain[0]);
            for (int row = 0; row < 4; row++) {
                control[row][0] = (control[row][0] + next[row][0]) / 2;
            }
        }
        for (int round = 0; round < ROUNDS; round++) {
            control = cutCorners(control);
        }
        return resample(control);
    }

    private static void setNode(WaterwaysPlan plan, double[][] control, int index, int cell, int previous) {
        int threshold = plan.region().minCatchment();
        control[X][index] = plan.x(cell);
        control[Z][index] = plan.z(cell);
        control[WIDTH][index] = plan.width(plan.isStream(cell, threshold) ? cell : previous, threshold);
        control[PLANNED][index] = plan.kind(cell) == WaterwaysPlan.Kind.WATER ? plan.seaLevel()
                : plan.lake(cell) >= 0 && !Float.isNaN(plan.lakeLevel(cell))
                ? Math.max(plan.lakeLevel(cell) + Waterways.INCISION, plan.seaLevel())
                : Math.max(plan.ground(cell), plan.seaLevel());
    }

    private static void setMiddle(double[][] control, int index, int other) {
        for (int row = 0; row < 4; row++) {
            control[row][index] = (control[row][index] + control[row][other]) / 2;
        }
    }

    private static double[][] cutCorners(double[][] curve) {
        int points = curve[X].length;
        if (points < 3) return curve;
        double[][] cut = new double[4][2 * points];
        for (int row = 0; row < 4; row++) {
            cut[row][0] = curve[row][0];
            for (int index = 0; index < points - 1; index++) {
                cut[row][1 + 2 * index] = 0.75 * curve[row][index] + 0.25 * curve[row][index + 1];
                cut[row][2 + 2 * index] = 0.25 * curve[row][index] + 0.75 * curve[row][index + 1];
            }
            cut[row][2 * points - 1] = curve[row][points - 1];
        }
        return cut;
    }

    private static double[] getLengths(double[][] curve) {
        double[] along = new double[curve[X].length];
        for (int index = 1; index < along.length; index++) {
            along[index] = along[index - 1] + Math.hypot(curve[X][index] - curve[X][index - 1],
                    curve[Z][index] - curve[Z][index - 1]);
        }
        return along;
    }

    private static double[][] resample(double[][] curve) {
        double[] along = getLengths(curve);
        double total = along[along.length - 1];
        int pieces = Math.max(1, (int) Math.round(total / PIECE));
        double[][] even = new double[4][pieces + 1];
        int from = 0;
        for (int index = 0; index <= pieces; index++) {
            double at = total * index / pieces;
            while (from < along.length - 2 && along[from + 1] < at) from++;
            double span = along[from + 1] - along[from];
            double share = span <= 0 ? 0 : Math.clamp((at - along[from]) / span, 0.0, 1.0);
            for (int row = 0; row < 4; row++) {
                even[row][index] = curve[row][from] + share * (curve[row][from + 1] - curve[row][from]);
            }
        }
        for (int row = 0; row < 4; row++) {
            even[row][0] = curve[row][0];
            even[row][pieces] = curve[row][along.length - 1];
        }
        return even;
    }

    private static double[][] thin(double[][] curve) {
        int points = curve[X].length;
        double[] along = getLengths(curve);
        int[] kept = new int[points];
        int size = 0;
        for (int index = 0; index < points - 1; ) {
            kept[size++] = index;
            int next = index + 1;
            while (next + 1 < points && along[next + 1] - along[index] <= MAX_PIECE
                    && isStraight(curve, index, next + 1)) {
                next++;
            }
            index = next;
        }
        kept[size++] = points - 1;
        return pick(curve, kept, size);
    }

    private static boolean isStraight(double[][] curve, int from, int to) {
        double dx = curve[X][to] - curve[X][from];
        double dz = curve[Z][to] - curve[Z][from];
        double length = Math.hypot(dx, dz);
        for (int index = from + 1; index < to; index++) {
            double offX = curve[X][index] - curve[X][from];
            double offZ = curve[Z][index] - curve[Z][from];
            double away = length < 1e-9 ? Math.hypot(offX, offZ) : Math.abs(offX * dz - offZ * dx) / length;
            if (away > BEND) return false;
        }
        return true;
    }

    private static double[][] pick(double[][] curve, int[] kept, int size) {
        double[][] picked = new double[4][size];
        for (int row = 0; row < 4; row++) {
            for (int index = 0; index < size; index++) {
                picked[row][index] = curve[row][kept[index]];
            }
        }
        return picked;
    }

    private static double[][] getRoom(Waterways.Region region, double[][][] bases) {
        int size = (int) Math.ceil(region.borderSize() / GRID);
        int[] start = new int[size * size + 1];
        int total = 0;
        for (double[][] base : bases) {
            total += base[X].length;
            for (int index = 0; index < base[X].length; index++) {
                start[getBucket(region, size, base[X][index], base[Z][index]) + 1]++;
            }
        }
        for (int bucket = 0; bucket < size * size; bucket++) {
            start[bucket + 1] += start[bucket];
        }
        int[] owner = new int[total];
        int[] point = new int[total];
        int[] next = start.clone();
        for (int reach = 0; reach < bases.length; reach++) {
            for (int index = 0; index < bases[reach][X].length; index++) {
                int slot = next[getBucket(region, size, bases[reach][X][index], bases[reach][Z][index])]++;
                owner[slot] = reach;
                point[slot] = index;
            }
        }
        double reachLimit = 2 * region.sway() + CLEARANCE + Waterways.MAX_WIDTH;
        int span = (int) Math.ceil(reachLimit / GRID);
        double[][] room = new double[bases.length][];
        WaterwaysPool.forEach(bases.length, reach -> {
            double[][] base = bases[reach];
            room[reach] = new double[base[X].length];
            for (int index = 0; index < room[reach].length; index++) {
                int column = getColumn(region, size, base[X][index]);
                int row = getColumn(region, size, base[Z][index]);
                double nearest = region.sway();
                for (int bucketRow = Math.max(0, row - span); bucketRow <= Math.min(size - 1, row + span);
                        bucketRow++) {
                    for (int bucketColumn = Math.max(0, column - span);
                            bucketColumn <= Math.min(size - 1, column + span); bucketColumn++) {
                        int bucket = bucketRow * size + bucketColumn;
                        for (int slot = start[bucket]; slot < start[bucket + 1]; slot++) {
                            if (owner[slot] == reach) continue;
                            double[][] other = bases[owner[slot]];
                            double gap = Math.hypot(other[X][point[slot]] - base[X][index],
                                    other[Z][point[slot]] - base[Z][index])
                                    - (other[WIDTH][point[slot]] + base[WIDTH][index]) / 2 - CLEARANCE;
                            nearest = Math.min(nearest, Math.max(0.0, gap / 2));
                        }
                    }
                }
                room[reach][index] = nearest;
            }
        });
        return room;
    }

    private static int getColumn(Waterways.Region region, int size, double coordinate) {
        return Math.clamp(Math.floorDiv((int) Math.floor(coordinate) - region.origin(), GRID), 0, size - 1);
    }

    private static int getBucket(Waterways.Region region, int size, double x, double z) {
        return getColumn(region, size, z) * size + getColumn(region, size, x);
    }

    private static Reach shape(WaterwaysPlan plan, double[][] base, double[] room, int[] chain, Ground ground,
            boolean entry, int downstream) {
        int points = base[X].length;
        double[] push = new double[points];
        double[][] curve = base;
        boolean dry = plan.region().dry();
        if (points >= 3) {
            curve = sway(plan, base, room, chain[0], push);
            curve = confine(plan, curve, room, push, ground);
            curve = cutLoops(thin(cutCorners(cutCorners(curve))));
        }
        int count = curve[X].length;
        double[] grade = getGrades(curve, GRADE_SPAN * plan.region().cell(), entry);
        double[] depth = new double[count];
        boolean[] wet = new boolean[count];
        for (int index = 0; index < count; index++) {
            double hydraulic = curve[WIDTH][index];
            if (!dry) {
                double share = 1 + PINCH * getNoise(plan.seed(), curve[X][index] / PINCH_WAVE,
                        curve[Z][index] / PINCH_WAVE);
                hydraulic = Math.clamp(hydraulic * share, Waterways.WIDTH_SCALE, Waterways.MAX_WIDTH);
            }
            wet[index] = !dry || hydraulic >= Waterways.DRY_WIDTH;
            double spread = hydraulic * (dry ? Waterways.DRY_SPREAD : 1);
            double drawn = spread * Waterways.getNarrow(spread, grade[index]);
            curve[WIDTH][index] = Math.clamp(drawn, Waterways.WIDTH_SCALE, Waterways.MAX_WIDTH);
            depth[index] = Waterways.getDepth(hydraulic)
                    * (1 - Waterways.FLAT_SHALLOW * Waterways.getFlat(grade[index]));
            if (!wet[index]) depth[index] = Math.min(depth[index], Waterways.DRY_DEPTH);
            depth[index] = Math.max(Waterways.MIN_DEPTH, depth[index]);
        }
        if (entry && !dry) flare(curve, plan.region().cell());
        return new Reach(chain[0], chain[chain.length - 1], downstream, curve[X], curve[Z], curve[WIDTH],
                curve[PLANNED], getBends(curve), depth, grade, wet);
    }

    private static double[] getGrades(double[][] curve, double span, boolean entry) {
        double[] along = getLengths(curve);
        int points = along.length;
        double floor = entry ? curve[PLANNED][points - 1] + FLARE_STEP : Double.NEGATIVE_INFINITY;
        double[] grade = new double[points];
        int back = 0;
        int ahead = 0;
        for (int index = 0; index < points; index++) {
            while (back < index && along[index] - along[back] > span) back++;
            while (ahead < points - 1 && along[ahead] - along[index] < span) ahead++;
            double run = along[ahead] - along[back];
            double drop = Math.max(curve[PLANNED][back], floor) - Math.max(curve[PLANNED][ahead], floor);
            grade[index] = run <= 0 ? 0 : Math.max(0, drop) / run;
        }
        return grade;
    }

    private static void flare(double[][] curve, int cell) {
        double[] along = getLengths(curve);
        double total = along[along.length - 1];
        double span = Math.min(total, FLARE_CELLS * cell);
        if (span <= 0) return;
        int from = 0;
        while (from < along.length - 1 && along[from + 1] < total - span) from++;
        if (curve[PLANNED][from] - curve[PLANNED][along.length - 1] > FLARE_GRADE * span + FLARE_STEP) return;
        for (int index = 0; index < along.length; index++) {
            double share = Math.clamp((along[index] - (total - span)) / span, 0.0, 1.0);
            curve[WIDTH][index] = Math.min(Waterways.getMouth(curve[WIDTH][index]),
                    curve[WIDTH][index] * (1 + (FLARE - 1) * share * share));
        }
    }

    private static double[] getBends(double[][] curve) {
        int points = curve[X].length;
        double[] bends = new double[points];
        for (int index = 1; index < points - 1; index++) {
            int before = Math.max(0, index - 2);
            int after = Math.min(points - 1, index + 2);
            double inX = curve[X][index] - curve[X][before];
            double inZ = curve[Z][index] - curve[Z][before];
            double outX = curve[X][after] - curve[X][index];
            double outZ = curve[Z][after] - curve[Z][index];
            double walked = Math.hypot(inX, inZ) + Math.hypot(outX, outZ);
            if (walked < 1e-6) continue;
            double turn = Math.atan2(inX * outZ - inZ * outX, inX * outX + inZ * outZ);
            bends[index] = Math.clamp(BEND_RADIUS * turn / (walked / 2), -1.0, 1.0);
        }
        return bends;
    }

    private static double[][] sway(WaterwaysPlan plan, double[][] base, double[] room, int head, double[] push) {
        int points = base[X].length;
        double[] along = getLengths(base);
        double total = along[points - 1];
        double reach = plan.region().sway();
        int cell = plan.region().cell();
        double pin = Math.min(PIN_SHARE * total, PIN * cell);
        long seed = plan.seed() ^ head * 0x9E3779B97F4A7C15L;
        double[][] curve = copy(base);
        for (int index = 1; index < points - 1; index++) {
            double dx = base[X][index + 1] - base[X][index - 1];
            double dz = base[Z][index + 1] - base[Z][index - 1];
            double length = Math.hypot(dx, dz);
            if (length < 1e-6 || pin <= 0) continue;
            double fade = Math.clamp(Math.min(along[index], total - along[index]) / pin, 0.0, 1.0);
            fade = fade * fade * (3 - 2 * fade);
            double slope = Math.abs(base[PLANNED][index + 1] - base[PLANNED][index - 1]) / length;
            double flat = Math.clamp(1 - slope / STEEP, FLAT_FLOOR, 1.0);
            double wave = 0;
            for (int band = 0; band < WAVES.length; band++) {
                wave += WEIGHTS[band] * getNoise(seed + band, along[index] / (WAVES[band] * cell), 0.0);
            }
            double limit = Math.min(reach * flat, room[index]);
            if (limit <= 0) continue;
            push[index] = limit * Math.tanh(GAIN * reach * flat * wave / limit) * fade;
            curve[X][index] = base[X][index] - dz / length * push[index];
            curve[Z][index] = base[Z][index] + dx / length * push[index];
        }
        return curve;
    }

    private static double[][] confine(WaterwaysPlan plan, double[][] curve, double[] room, double[] push,
            Ground ground) {
        int points = curve[X].length;
        int sea = plan.seaLevel();
        double[] shift = new double[points];
        double[] normalX = new double[points];
        double[] normalZ = new double[points];
        for (int index = 1; index < points - 1; index++) {
            double dx = curve[X][index + 1] - curve[X][index - 1];
            double dz = curve[Z][index + 1] - curve[Z][index - 1];
            double length = Math.hypot(dx, dz);
            normalX[index] = length < 1e-6 ? 0 : -dz / length;
            normalZ[index] = length < 1e-6 ? 0 : dx / length;
        }
        int[] checked = new int[points / CONFINE_EVERY + 2];
        int checks = 1;
        for (int index = CONFINE_EVERY / 2; index < points - 2; index += CONFINE_EVERY) {
            checked[checks++] = index;
            double bound = Math.min(plan.region().sway(), room[index]);
            if (bound < CONFINE_STEP) continue;
            int guess = (int) Math.round(curve[PLANNED][index]);
            double side = curve[WIDTH][index] / 2 + SIDE;
            int lowest = read(ground, sea, curve, index, normalX, normalZ, 0, guess);
            int banks = Math.min(read(ground, sea, curve, index, normalX, normalZ, -side, guess),
                    read(ground, sea, curve, index, normalX, normalZ, side, guess));
            if (banks >= lowest - PERCH) continue;
            for (double offset = -bound - push[index]; offset <= bound - push[index]; offset += CONFINE_STEP) {
                int height = read(ground, sea, curve, index, normalX, normalZ, offset, guess);
                if (height >= lowest) continue;
                lowest = height;
                shift[index] = offset;
            }
        }
        checked[checks++] = points - 1;
        double[][] moved = copy(curve);
        for (int check = 1; check < checks; check++) {
            int from = checked[check - 1];
            int to = checked[check];
            for (int index = from + 1; index < to; index++) {
                double share = (index - from) / (double) (to - from);
                shift[index] = shift[from] + share * (shift[to] - shift[from]);
            }
        }
        for (int index = 1; index < points - 1; index++) {
            moved[X][index] += normalX[index] * shift[index];
            moved[Z][index] += normalZ[index] * shift[index];
        }
        return moved;
    }

    private static int read(Ground ground, int sea, double[][] curve, int index, double[] normalX, double[] normalZ,
            double offset, int guess) {
        return Math.max(sea, ground.at((int) Math.floor(curve[X][index] + normalX[index] * offset),
                (int) Math.floor(curve[Z][index] + normalZ[index] * offset), guess));
    }

    private static double[][] cutLoops(double[][] curve) {
        int points = curve[X].length;
        double[] along = getLengths(curve);
        int[] kept = new int[points];
        int size = 0;
        for (int index = 0; index < points; ) {
            kept[size++] = index;
            int jump = -1;
            for (int ahead = index + 2; ahead < points; ahead++) {
                double near = curve[WIDTH][index] + curve[WIDTH][ahead] + 2;
                double walked = along[ahead] - along[index];
                if (walked > Math.max(LOOP_SPAN, LOOP_WIDTHS * near)) break;
                double apart = Math.hypot(curve[X][ahead] - curve[X][index], curve[Z][ahead] - curve[Z][index]);
                if (apart < near && walked - apart > near) jump = ahead;
            }
            index = jump > 0 ? jump : index + 1;
        }
        return size == points ? curve : pick(curve, kept, size);
    }

    private static double[][] copy(double[][] curve) {
        double[][] copy = new double[4][];
        for (int row = 0; row < 4; row++) {
            copy[row] = curve[row].clone();
        }
        return copy;
    }

    private static double getNoise(long seed, double x, double z) {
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

    /** 整形时查地面高度的入口：{@code guess} 是预估高度，只用来加速扫描。 */
    @FunctionalInterface
    interface Ground {

        int at(int x, int z, int guess);
    }

    /**
     * 一条河段：{@code head} 起头格，{@code end} 末格（汇流格或终点格），{@code downstream} 是 {@code end} 起头的下游
     * 段下标（终点为 -1）；各点有坐标、河宽、规划地面高与弯度（−1 到 1，正负是转向哪一侧），末点与下游段首点重合。
     */
    record Reach(int head, int end, int downstream, double[] x, double[] z, double[] width, double[] planned,
            double[] bend, double[] depth, double[] grade, boolean[] wet) {

        int points() {
            return x.length;
        }
    }
}
