package net.alex.guzhenrenworld.waterways;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;

/**
 * 喀斯特洞网的建图：在 {@link WaterwaysIndex} 建好之后，按群系找出喀斯特区，从落水洞到河岸或湖岸出口走各向异性最短路，
 * 得到 {@link KarstNetwork} 的胶囊段。思路取自 Paris 等 2021「Synthesizing Geologically Coherent Cave Networks」（入口到出口的
 * 各向异性最短路建骨架），按本模组的网格与密度函数重写。
 * <ul>
 *   <li>喀斯特区：先在 {@value #STEP} × {@value #COARSE} 格网格上按地面高度查群系，命中处及其 8 邻再细分到
 *       {@value #STEP} 格；群系为喀斯特峰林或嶂石岩的格 8 邻连通成片，少于 {@value #MIN_CELLS} 格的片丢掉。只有南疆有这两种
 *       群系，别的域得到空网。</li>
 *   <li>出口：片内或片外 {@value #RING} 格内有湿河道（{@link WaterwaysIndex#getChannel}）或湖（{@link WaterwaysIndex#getLake}）
 *       的格，取水面最低的至多 {@value #OUTLETS} 个；没有出口的片不建网。入口（落水洞）：片内 5×5 邻域里最低、且高出最低
 *       出口水面 {@value #ROOF} 格加 {@value #INLET_RISE} 层以上的地面格（峰丛间的洼地，不是河谷底），彼此相隔至少
 *       {@value #INLET_SPACING} 格，每 {@value #CELLS_PER_INLET} 格一个，至少 2 个、至多 {@value #INLETS} 个。</li>
 *   <li>格点：片及外圈每格、出口水面下 2 格起每 {@value #LEVEL} 格一层，层高不超过该格地面下 {@value #ROOF} 格（出口
 *       {@value #RING} 格内只要 {@value #SPRING_ROOF} 格：泉口贴着河谷）。从所有出口同时做最短路：水平一步 {@value #STEP}
 *       格乘 1 + 裂隙噪声，竖直一步乘 {@value #VERTICAL}（入口格竖直不加价），水面上一层以内的水平步再乘
 *       {@value #PHREATIC}（洞道多在水面以上走，近出口才下到水里）。每个入口顺前驱走到出口即一条洞道，入口另加一口通到
 *       地表的竖井。</li>
 *   <li>同一条边被几条洞道共用，半径按根号加大（{@value #RADIUS} 起，至多 {@value #RADIUS_CAP}）；节点在格心附近按散列
 *       抖动（出口格不抖），管道不走直线网格。每段记所属出口的水面为水位，低于水位的管段即地下河，水只放在这些登记的
 *       管段里。</li>
 *   <li>只依赖地面高度、群系与水系索引，同种子同地形结果一致；在水系后台建图里紧接索引建好，不存档。</li>
 *   <li>⚠ 洞道在水面上一层附近成片水平走，纵剖面偏平；坡降与层理面留待后续。</li>
 * </ul>
 */
public final class KarstPlanner {

    static final int STEP = 16;
    private static final int COARSE = 4;
    private static final int SPRING_ROOF = 3;
    private static final int LEVEL = 8;
    private static final int ROOF = 14;
    private static final int RING = 3;
    private static final int MIN_CELLS = 24;
    private static final int OUTLETS = 3;
    private static final int INLETS = 12;
    private static final int CELLS_PER_INLET = 120;
    private static final int INLET_SPACING = 4;
    private static final int INLET_RISE = 3;
    private static final double VERTICAL = 3.0;
    private static final double FRACTURE = 0.6;
    private static final double RADIUS = 2.0;
    private static final double RADIUS_CAP = 4.5;
    private static final double SHAFT_RADIUS = 3.0;
    private static final double JITTER = 5.0;
    private static final int BANK_RISE = 6;
    private static final double WET_RUN = 320;
    private static final double GRADE = 0.04;
    private static final double MEANDER = 12;
    private static final double MEANDER_WAVE = 64;
    private static final double BEND = 7;
    private static final double RADIUS_MIN = 2;
    private static final double RADIUS_WAVE = 40;
    private static final double CHAMBER_RATE = 0.05;
    private static final double CHAMBER_RADIUS = 6;
    private static final double SPRING_RADIUS = 3.5;
    private static final int SHAFT_LIP = 4;
    private static final Set<ResourceKey<Biome>> KARST = Set.of(key("karst_peak_forest"), key("zhangshiyan_cliffs"));

    private KarstPlanner() {}

    public record Stats(int cells, int zones, int zonesWithoutBank, int zonesWithoutInlets, int zonesWithoutPath,
            int inlets, int springs, int segments, double length, double wetLength, int longPaths, double seconds) {}

    public static KarstNetwork plan(Waterways.Region region, BiomeSource biomes, GroundHeights ground,
            WaterwaysIndex index, Stats[] stats) {
        long started = System.nanoTime();
        int size = (int) (region.borderSize() / STEP);
        int origin = (int) (-region.borderSize() / 2);
        boolean[] karst = new boolean[size * size];
        int found = 0;
        int coarse = size / COARSE;
        boolean[] hit = new boolean[coarse * coarse];
        for (int row = 0; row < coarse; row++) {
            for (int column = 0; column < coarse; column++) {
                int x = origin + column * COARSE * STEP + COARSE * STEP / 2;
                int z = origin + row * COARSE * STEP + COARSE * STEP / 2;
                hit[row * coarse + column] = isKarst(biomes, ground, x, ground.sample(x, z), z);
            }
        }
        for (int row = 0; row < coarse; row++) {
            for (int column = 0; column < coarse; column++) {
                if (!isNear(hit, coarse, column, row)) continue;
                for (int dz = 0; dz < COARSE; dz++) {
                    for (int dx = 0; dx < COARSE; dx++) {
                        int cx = column * COARSE + dx;
                        int cz = row * COARSE + dz;
                        int bx = origin + cx * STEP + STEP / 2;
                        int bz = origin + cz * STEP + STEP / 2;
                        if (isKarst(biomes, ground, bx, ground.sample(bx, bz), bz)) {
                            karst[cz * size + cx] = true;
                            found++;
                        }
                    }
                }
            }
        }
        List<float[]> segments = new ArrayList<>();
        List<float[]> mouths = new ArrayList<>();
        int[] totals = new int[7];
        if (found > 0) {
            int[] zone = new int[size * size];
            Arrays.fill(zone, -1);
            int zones = 0;
            for (int cell = 0; cell < size * size; cell++) {
                if (!karst[cell] || zone[cell] >= 0) continue;
                List<Integer> members = flood(karst, zone, size, cell, zones);
                if (members.size() >= MIN_CELLS) {
                    totals[0]++;
                    build(members, karst, size, origin, ground, index, segments, mouths, totals);
                }
                zones++;
            }
        }
        float[] flat = new float[segments.size() * 8];
        double length = 0;
        double wet = 0;
        for (int s = 0; s < segments.size(); s++) {
            float[] seg = segments.get(s);
            System.arraycopy(seg, 0, flat, s * 8, 8);
            double piece = Math.sqrt(sq(seg[3] - seg[0]) + sq(seg[4] - seg[1]) + sq(seg[5] - seg[2]));
            length += piece;
            if (!Float.isNaN(seg[7]) && Math.min(seg[1], seg[4]) < seg[7]) wet += piece;
        }
        int side = (int) (region.borderSize() / KarstNetwork.CELL);
        float[] mouthArray = new float[mouths.size() * 7];
        for (int m = 0; m < mouths.size(); m++) System.arraycopy(mouths.get(m), 0, mouthArray, m * 7, 7);
        KarstNetwork network = new KarstNetwork(flat, segments.size(), origin, side,
                KarstNetwork.index(flat, segments.size(), origin, side), mouthArray);
        if (stats != null) {
            stats[0] = new Stats(found, totals[0], totals[4], totals[5], totals[6], totals[1], totals[2],
                    segments.size(), length, wet, totals[3], (System.nanoTime() - started) / 1e9);
        }
        return network;
    }

    private static boolean isNear(boolean[] hit, int coarse, int column, int row) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int c = column + dx;
                int r = row + dz;
                if (c >= 0 && r >= 0 && c < coarse && r < coarse && hit[r * coarse + c]) return true;
            }
        }
        return false;
    }

    private static boolean isKarst(BiomeSource biomes, GroundHeights ground, int x, int y, int z) {
        return biomes.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z),
                ground.climate()).is(KARST::contains);
    }

    private static List<Integer> flood(boolean[] karst, int[] zone, int size, int start, int id) {
        List<Integer> members = new ArrayList<>();
        int[] queue = new int[size * size];
        int head = 0;
        int tail = 0;
        queue[tail++] = start;
        zone[start] = id;
        while (head < tail) {
            int cell = queue[head++];
            members.add(cell);
            int column = cell % size;
            int row = cell / size;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int c = column + dx;
                    int r = row + dz;
                    if (c < 0 || r < 0 || c >= size || r >= size) continue;
                    int next = r * size + c;
                    if (!karst[next] || zone[next] >= 0) continue;
                    zone[next] = id;
                    queue[tail++] = next;
                }
            }
        }
        return members;
    }

    //region Zone [单片洞网] -- outlets, inlets, the shortest-path lattice and the merged tubes of one karst zone
    private static void build(List<Integer> members, boolean[] karst, int size, int origin, GroundHeights ground,
            WaterwaysIndex index, List<float[]> segments, List<float[]> mouths, int[] totals) {
        Map<Integer, Integer> local = new HashMap<>();
        List<Integer> cells = new ArrayList<>();
        for (int cell : members) {
            int column = cell % size;
            int row = cell / size;
            for (int dz = -RING; dz <= RING; dz++) {
                for (int dx = -RING; dx <= RING; dx++) {
                    int c = column + dx;
                    int r = row + dz;
                    if (c < 0 || r < 0 || c >= size || r >= size) continue;
                    int next = r * size + c;
                    if (!local.containsKey(next)) {
                        local.put(next, cells.size());
                        cells.add(next);
                    }
                }
            }
        }
        int n = cells.size();
        int[] height = new int[n];
        double[] water = new double[n];
        for (int i = 0; i < n; i++) {
            int x = origin + cells.get(i) % size * STEP + STEP / 2;
            int z = origin + cells.get(i) / size * STEP + STEP / 2;
            height[i] = ground.sample(x, z);
            water[i] = getWater(index, x, z);
        }
        int[] toward = new int[n];
        double[] bank = new double[n];
        Arrays.fill(toward, -1);
        Arrays.fill(bank, Double.NaN);
        List<Integer> banks = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!Double.isNaN(water[i])) continue;
            int cell = cells.get(i);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    Integer j = local.get(cell + dz * size + dx);
                    if (j == null || Double.isNaN(water[j]) || height[i] < water[j] + BANK_RISE) continue;
                    if (Double.isNaN(bank[i]) || water[j] < bank[i]) {
                        bank[i] = water[j];
                        toward[i] = j;
                    }
                }
            }
            if (toward[i] >= 0) banks.add(i);
        }
        banks.sort((a, b) -> Double.compare(bank[a], bank[b]));
        List<Integer> chosen = new ArrayList<>();
        for (int i : banks) {
            if (chosen.size() >= OUTLETS) break;
            if (chosen.stream().allMatch(j -> distance(cells.get(i), cells.get(j), size) >= INLET_SPACING)) {
                chosen.add(i);
            }
        }
        if (chosen.isEmpty()) {
            totals[4]++;
            return;
        }
        double low = chosen.stream().mapToDouble(i -> bank[i]).min().orElseThrow();
        int base = (int) Math.floor(low) - 2;
        int top = Arrays.stream(height).max().orElseThrow() - ROOF;
        int levels = Math.max(1, (top - base) / LEVEL + 1);
        List<Integer> inlets = getInlets(members, local, height, size, base + ROOF + INLET_RISE * LEVEL);
        if (inlets.size() < 2) {
            totals[5]++;
            return;
        }

        double[] cost = new double[n * levels];
        int[] previous = new int[n * levels];
        int[] outletOf = new int[n * levels];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(previous, -1);
        PriorityQueue<double[]> queue = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        for (int o : chosen) {
            int k = Math.max(0, (int) Math.floor((Math.floor(bank[o]) - 1 - base) / LEVEL));
            int node = o * levels + k;
            cost[node] = 0;
            outletOf[node] = o;
            queue.add(new double[]{0, node});
        }
        int[] roof = new int[n];
        for (int i = 0; i < n; i++) {
            int near = Integer.MAX_VALUE;
            for (int o : chosen) near = Math.min(near, distance(cells.get(i), cells.get(o), size));
            roof[i] = near <= RING ? SPRING_ROOF : ROOF;
        }
        boolean[] inletCell = new boolean[n];
        for (int i : inlets) inletCell[i] = true;
        while (!queue.isEmpty()) {
            double[] head = queue.poll();
            int node = (int) head[1];
            if (head[0] > cost[node]) continue;
            int i = node / levels;
            int k = node % levels;
            int cell = cells.get(i);
            int column = cell % size;
            int row = cell / size;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int c = column + dx;
                    int r = row + dz;
                    if (c < 0 || r < 0 || c >= size || r >= size) continue;
                    Integer j = local.get(r * size + c);
                    if (j == null || !open(j, k, base, height, roof)) continue;
                    double step = STEP * Math.sqrt(dx * dx + dz * dz) * (1 + FRACTURE * fracture(cell, cells.get(j)));
                    relax(queue, cost, previous, outletOf, node, j * levels + k, head[0] + step);
                }
            }
            for (int dk = -1; dk <= 1; dk += 2) {
                int next = k + dk;
                if (next < 0 || next >= levels || !open(i, next, base, height, roof)) continue;
                relax(queue, cost, previous, outletOf, node, i * levels + next,
                        head[0] + LEVEL * (inletCell[i] ? 1 : VERTICAL));
            }
        }

        //region Tree [洞道树] -- the union of the inlet paths, re-levelled to fall towards its spring
        Map<Integer, Integer> parent = new HashMap<>();
        Map<Integer, Integer> usage = new HashMap<>();
        List<Integer> starts = new ArrayList<>();
        List<Integer> startCells = new ArrayList<>();
        for (int inlet : inlets) {
            int k = Math.min(levels - 1, (height[inlet] - ROOF - base) / LEVEL);
            while (k >= 0 && Double.isInfinite(cost[inlet * levels + k])) k--;
            if (k < 0) continue;
            int node = inlet * levels + k;
            starts.add(node);
            startCells.add(inlet);
            usage.merge(node, 1, Integer::sum);
            while (previous[node] >= 0) {
                parent.put(node, previous[node]);
                node = previous[node];
                usage.merge(node, 1, Integer::sum);
            }
        }
        if (starts.isEmpty()) {
            totals[6]++;
            return;
        }
        totals[1] += starts.size();
        Map<Integer, Double> along = new HashMap<>();
        for (int node : usage.keySet()) getAlong(node, parent, along, cells, levels, size);
        Map<Integer, Double> y = new HashMap<>();
        for (int node : usage.keySet()) {
            int i = node / levels;
            double out = Math.floor(bank[outletOf[node]]) - 1;
            double d = along.get(node);
            double target = d <= WET_RUN ? out : out + (d - WET_RUN) * GRADE;
            y.put(node, Math.max(out, Math.min(target, height[i] - roof[i])));
        }
        List<Integer> byDistance = new ArrayList<>(usage.keySet());
        byDistance.sort((a, b) -> Double.compare(along.get(b), along.get(a)));
        for (int node : byDistance) {
            Integer up = parent.get(node);
            if (up != null) y.put(up, Math.min(y.get(up), y.get(node)));
        }
        java.util.Set<Integer> springs = new java.util.HashSet<>();
        for (int node : usage.keySet()) {
            if (!parent.containsKey(node)) springs.add(node);
            Integer up = parent.get(node);
            float[] p = place(node, y.get(node), cells, levels, size, origin, chosen);
            double level = Math.floor(bank[outletOf[node]]);
            float rp = radius(node, along.get(node), usage.get(node));
            if (up != null) {
                float[] q = place(up, y.get(up), cells, levels, size, origin, chosen);
                float rq = radius(up, along.get(up), usage.get(up));
                float[] mid = bend(p, q, node);
                float r = (rp + rq) / 2;
                segments.add(new float[]{p[0], p[1], p[2], mid[0], mid[1], mid[2], r, (float) level});
                segments.add(new float[]{mid[0], mid[1], mid[2], q[0], q[1], q[2], r, (float) level});
            }
            if (along.get(node) > WET_RUN && unit(mix(node * 0x632BE59BD9B4E019L)) < CHAMBER_RATE) {
                segments.add(new float[]{p[0], p[1], p[2], p[0], p[1] + 2, p[2], (float) CHAMBER_RADIUS, (float) level});
            }
        }
        totals[2] += springs.size();
        for (int root : springs) {
            int i = root / levels;
            float[] p = place(root, y.get(root), cells, levels, size, origin, chosen);
            float[] q = position(cells.get(toward[i]), y.get(root), size, origin, false);
            segments.add(new float[]{p[0], p[1], p[2], q[0], q[1], q[2], (float) SPRING_RADIUS, (float) Math.floor(bank[i])});
            mouths.add(new float[]{1, p[0], p[1], p[2], q[0], q[1], q[2]});
        }
        for (int s = 0; s < starts.size(); s++) {
            int node = starts.get(s);
            int inlet = startCells.get(s);
            float[] bottom = place(node, y.get(node), cells, levels, size, origin, chosen);
            int surface = Math.max(height[inlet], ground.sample(Math.round(bottom[0]), Math.round(bottom[2])));
            float[] shaftTop = new float[]{bottom[0], surface + SHAFT_LIP, bottom[2]};
            segments.add(new float[]{shaftTop[0], shaftTop[1], shaftTop[2], bottom[0], bottom[1], bottom[2],
                    (float) SHAFT_RADIUS, Float.NaN});
            mouths.add(new float[]{0, bottom[0], bottom[1], bottom[2], shaftTop[0], shaftTop[1], shaftTop[2]});
            if (along.get(node) >= 200) totals[3]++;
        }
        //endregion
    }

    private static double getAlong(int node, Map<Integer, Integer> parent, Map<Integer, Double> along,
            List<Integer> cells, int levels, int size) {
        Double known = along.get(node);
        if (known != null) return known;
        List<Integer> chain = new ArrayList<>();
        int at = node;
        while (!along.containsKey(at) && parent.containsKey(at)) {
            chain.add(at);
            at = parent.get(at);
        }
        if (!along.containsKey(at)) along.put(at, 0.0);
        for (int c = chain.size() - 1; c >= 0; c--) {
            int child = chain.get(c);
            int up = parent.get(child);
            int a = cells.get(child / levels);
            int b = cells.get(up / levels);
            double step = STEP * Math.sqrt(sq(a % size - b % size) + sq(a / size - b / size));
            along.put(child, along.get(up) + step);
        }
        return along.get(node);
    }

    private static float[] place(int node, double y, List<Integer> cells, int levels, int size, int origin,
            List<Integer> outlets) {
        int cell = cells.get(node / levels);
        double x = origin + cell % size * STEP + STEP / 2.0;
        double z = origin + cell / size * STEP + STEP / 2.0;
        if (!outlets.contains(node / levels)) {
            x += MEANDER * smooth(x / MEANDER_WAVE, z / MEANDER_WAVE, 0x51L);
            z += MEANDER * smooth(x / MEANDER_WAVE, z / MEANDER_WAVE, 0xA7L);
        }
        return new float[]{(float) x, (float) y, (float) z};
    }

    private static float[] bend(float[] p, float[] q, int node) {
        double dx = q[0] - p[0];
        double dz = q[2] - p[2];
        double length = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz));
        double side = (unit(mix(node * 0x9E3779B97F4A7C15L)) * 2 - 1) * BEND;
        return new float[]{(float) ((p[0] + q[0]) / 2 - dz / length * side), (p[1] + q[1]) / 2,
                (float) ((p[2] + q[2]) / 2 + dx / length * side)};
    }

    private static float radius(int node, double along, int usage) {
        double base = Math.min(RADIUS_CAP, RADIUS + 0.6 * Math.sqrt(usage));
        return (float) Math.max(RADIUS_MIN, base * (0.8 + 0.4 * (smooth(along / RADIUS_WAVE, node % 7, 0x3CL) + 1) / 2));
    }

    private static double smooth(double x, double z, long salt) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = x - x0;
        double fz = z - z0;
        double u = fx * fx * (3 - 2 * fx);
        double v = fz * fz * (3 - 2 * fz);
        double a = lattice(x0, z0, salt);
        double b = lattice(x0 + 1, z0, salt);
        double c = lattice(x0, z0 + 1, salt);
        double d = lattice(x0 + 1, z0 + 1, salt);
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
    }

    private static double lattice(int x, int z, long salt) {
        return unit(mix(x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ salt)) * 2 - 1;
    }

    private static double unit(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }

    private static List<Integer> getInlets(List<Integer> members, Map<Integer, Integer> local, int[] height, int size,
            int lowest) {
        List<Integer> candidates = new ArrayList<>();
        for (int cell : members) {
            int i = local.get(cell);
            if (height[i] < lowest) continue;
            boolean minimum = true;
            for (int dz = -2; dz <= 2 && minimum; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    Integer j = local.get(cell + dz * size + dx);
                    if (j != null && height[j] < height[i]) {
                        minimum = false;
                        break;
                    }
                }
            }
            if (minimum) candidates.add(i);
        }
        candidates.sort((a, b) -> Integer.compare(height[a], height[b]));
        int wanted = Math.max(2, Math.min(INLETS, members.size() / CELLS_PER_INLET));
        List<Integer> chosen = new ArrayList<>();
        Map<Integer, Integer> reverse = new HashMap<>();
        local.forEach((cell, i) -> reverse.put(i, cell));
        for (int i : candidates) {
            if (chosen.size() >= wanted) break;
            if (chosen.stream().allMatch(j -> distance(reverse.get(i), reverse.get(j), size) >= INLET_SPACING)) {
                chosen.add(i);
            }
        }
        return chosen;
    }
    //endregion

    private static boolean open(int i, int k, int base, int[] height, int[] roof) {
        return base + k * LEVEL <= height[i] - roof[i];
    }

    private static void relax(PriorityQueue<double[]> queue, double[] cost, int[] previous, int[] outletOf, int from,
            int to, double value) {
        if (value >= cost[to]) return;
        cost[to] = value;
        previous[to] = from;
        outletOf[to] = outletOf[from];
        queue.add(new double[]{value, to});
    }

    private static double getWater(WaterwaysIndex index, int x, int z) {
        double lake = index.getLake(x, z);
        if (!Double.isNaN(lake)) return lake;
        int bucket = index.getBucket(x, z);
        if (bucket < 0) return Double.NaN;
        WaterwaysIndex.Channel channel = index.getChannel(bucket, x, z);
        return channel != null && channel.wet() ? channel.level() : Double.NaN;
    }

    private static float[] position(int cell, double y, int size, int origin, boolean jitter) {
        double x = origin + cell % size * STEP + STEP / 2.0;
        double z = origin + cell / size * STEP + STEP / 2.0;
        if (jitter) {
            long hash = mix(cell * 0x9E3779B97F4A7C15L + (long) y);
            x += ((hash & 0xFFFF) / 65535.0 * 2 - 1) * JITTER;
            z += (((hash >>> 16) & 0xFFFF) / 65535.0 * 2 - 1) * JITTER;
        }
        return new float[]{(float) x, (float) y, (float) z};
    }

    private static double fracture(int a, int b) {
        return (mix(Math.min(a, b) * 0xC2B2AE3D27D4EB4FL + Math.max(a, b)) >>> 40) / (double) (1L << 24);
    }

    private static int distance(int a, int b, int size) {
        return Math.max(Math.abs(a % size - b % size), Math.abs(a / size - b / size));
    }

    private static long mix(long value) {
        value = (value ^ (value >>> 33)) * 0xFF51AFD7ED558CCDL;
        value = (value ^ (value >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return value ^ (value >>> 33);
    }

    private static double sq(double value) {
        return value * value;
    }

    private static ResourceKey<Biome> key(String path) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("guworld", path));
    }
}
