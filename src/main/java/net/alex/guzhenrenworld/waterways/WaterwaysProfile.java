package net.alex.guzhenrenworld.waterways;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * 水系河段的纵向水面高程剖面计算器，为 {@link WaterwaysCourse} 整形出的每条河段逐点求解水位。
 * <ul>
 *   <li>相邻两点间线性插值且沿流向单调不升；每点水位至少低于河道中线及两侧河岸地面 {@link Waterways#INCISION} 格，确保
 *       两侧河岸始终能兜住水体。</li>
 *   <li>每隔 {@value #STATION} 格设一站（段首末必设），站上并行采样三处地面（反推细抖动偏移后的实际河道中线，以及法线方向两侧河宽外扩 1 格处）：低于海平面的采样点按
 *       海平面计（使溪流在海平面平缓入海而不向海底下切）；比规划地面低 {@link Waterways#MAX_DIP} 格以上的异常低值（如
 *       粗网格漏采的窄裂谷或崖边）会被忽略，防止单处裂缝把整段下游水位拉入谷底。</li>
 *   <li>按起头格填洼高度由高到低（自上游向下游）逐段递推：段首水位取首点规划地面减下切与所有上游汇入段末端水位的最小
 *       值，段内各站依次取前一站水位与本站采样上限的较小值，最后将段末点强制对齐到下游段的首点水位（终点格则对齐到
 *       该格的到达水位，入湖的取湖水位与段末水位的较小值），保证多支流交汇处水位严格齐平；湖出口格起头的段，段首水位
 *       不高于湖水位；两站之间的点按河长线性取水位；跌水段（两站落差至少 {@value #FALL_DROP} 格且坡度至少 {@value #FALL_GRADE}）
 *       改为逐点读地面：守住上游水位直到地面落下去，再贴地面减下切落到下游站，崖前不再先切出一段长坡（瀑布的最小实现，
 *       只在跌水段多读地面）；两站之间地面落到下游站水位以下（横穿冲沟或洞口）时水位贴着地面走，不悬在空中。
 *       入湖段末 {@value #MOUTH_STATIONS} 站改成线性降到湖水位（取与原水位的较小值），湖面压低后河口不留悬空小跌水。
 *       ⚠ 读地面是建图最贵的一步，
 *       站距减半福地建图约多 6 s。</li>
 * </ul>
 */

public final class WaterwaysProfile {

    static final double STATION = 10.0;
    static final double FALL_DROP = 3.0;
    static final double FALL_GRADE = 0.25;
    static final int MOUTH_STATIONS = 3;

    private final float[][] levels;

    private WaterwaysProfile(float[][] levels) {
        this.levels = levels;
    }

    static WaterwaysProfile of(WaterwaysPlan plan, List<WaterwaysCourse.Reach> reaches, GroundHeights ground,
            NormalNoise meander) {
        int count = reaches.size();
        double[][] readings = new double[count][];
        WaterwaysPool.forEach(count, reach -> readings[reach] = getReadings(plan, reaches.get(reach), ground,
                meander));
        double[] arrival = new double[plan.count()];
        for (int cell = 0; cell < arrival.length; cell++) {
            arrival[cell] = (plan.kind(cell) == WaterwaysPlan.Kind.WATER ? plan.seaLevel() : plan.ground(cell))
                    - Waterways.INCISION;
        }
        double[] outflow = new double[plan.count()];
        Arrays.fill(outflow, Double.POSITIVE_INFINITY);
        for (int cell = 0; cell < arrival.length; cell++) {
            if (plan.lake(cell) < 0 || Float.isNaN(plan.lakeLevel(cell))) continue;
            arrival[cell] = plan.lakeLevel(cell);
            int next = plan.receiver(cell);
            if (next >= 0 && plan.lake(next) < 0) outflow[next] = Math.min(outflow[next], plan.lakeLevel(cell));
        }
        double[] inflow = new double[count];
        for (int reach = 0; reach < count; reach++) {
            inflow[reach] = outflow[reaches.get(reach).head()];
        }
        int[] order = IntStream.range(0, count).boxed()
                .sorted(Comparator.comparingDouble((Integer reach) -> plan.filled(reaches.get(reach).head()))
                        .reversed()).mapToInt(Integer::intValue).toArray();
        float[][] levels = new float[count][];
        for (int reach : order) {
            WaterwaysCourse.Reach course = reaches.get(reach);
            float[] level = new float[course.points()];
            double current = Math.min(inflow[reach], course.planned()[0] - Waterways.INCISION);
            for (int point = 0; point < level.length; point++) {
                if (!Double.isNaN(readings[reach][point])) current = Math.min(current, readings[reach][point]);
                level[point] = (float) current;
            }
            levels[reach] = level;
            if (course.downstream() >= 0) {
                inflow[course.downstream()] = Math.min(inflow[course.downstream()], current);
            } else if (plan.lake(course.end()) < 0) {
                arrival[course.end()] = Math.min(arrival[course.end()], current);
            }
        }
        for (int reach = 0; reach < count; reach++) {
            WaterwaysCourse.Reach course = reaches.get(reach);
            int last = course.points() - 1;
            levels[reach][last] = course.downstream() >= 0 ? levels[course.downstream()][0]
                    : plan.lake(course.end()) >= 0 ? Math.min(levels[reach][last], (float) arrival[course.end()])
                    : (float) arrival[course.end()];
        }
        WaterwaysPool.forEach(count, reach -> {
            WaterwaysCourse.Reach course = reaches.get(reach);
            grade(course, readings[reach], levels[reach], ground);
            boolean mouth = course.downstream() < 0 && plan.lake(course.end()) >= 0
                    && !Float.isNaN(plan.lakeLevel(course.end()));
            if (mouth) ease(course, readings[reach], levels[reach]);
        });
        return new WaterwaysProfile(levels);
    }

    public float level(int reach, int point) {
        return levels[reach][point];
    }

    private static void ease(WaterwaysCourse.Reach course, double[] readings, float[] level) {
        int last = level.length - 1;
        int from = last;
        for (int stations = 0; from > 0 && stations < MOUTH_STATIONS; ) {
            from--;
            if (!Double.isNaN(readings[from])) stations++;
        }
        double[] along = new double[level.length];
        for (int point = from + 1; point <= last; point++) {
            along[point] = along[point - 1] + Math.hypot(course.x()[point] - course.x()[point - 1],
                    course.z()[point] - course.z()[point - 1]);
        }
        if (along[last] <= 0) return;
        for (int point = from + 1; point < last; point++) {
            double share = along[point] / along[last];
            level[point] = (float) Math.min(level[point], level[from] + share * (level[last] - level[from]));
        }
    }

    private static void grade(WaterwaysCourse.Reach course, double[] readings, float[] level, GroundHeights ground) {
        int from = 0;
        double walked = 0;
        double[] along = new double[level.length];
        for (int point = 1; point < level.length; point++) {
            walked += Math.hypot(course.x()[point] - course.x()[point - 1], course.z()[point] - course.z()[point - 1]);
            along[point] = walked;
            if (Double.isNaN(readings[point])) continue;
            double drop = level[from] - level[point];
            boolean fall = drop >= FALL_DROP && drop >= FALL_GRADE * (along[point] - along[from]);
            double held = level[from];
            for (int between = from + 1; between < point; between++) {
                if (fall) {
                    int guess = (int) Math.round(held);
                    double floor = ground.sample((int) Math.floor(course.x()[between]),
                            (int) Math.floor(course.z()[between]), guess) - Waterways.INCISION;
                    held = Math.min(held, floor);
                    level[between] = (float) Math.min(Math.max(level[point], held), floor);
                    continue;
                }
                double share = (along[between] - along[from]) / (along[point] - along[from]);
                level[between] = (float) (level[from] + share * (level[point] - level[from]));
            }
            from = point;
        }
    }

    private static double[] getReadings(WaterwaysPlan plan, WaterwaysCourse.Reach course, GroundHeights ground,
            NormalNoise meander) {
        int points = course.points();
        int sea = plan.seaLevel();
        double[] readings = new double[points];
        double since = 0;
        for (int point = 0; point < points; point++) {
            int before = Math.max(0, point - 1);
            since += Math.hypot(course.x()[point] - course.x()[before], course.z()[point] - course.z()[before]);
            if (point > 0 && point < points - 1 && since < STATION) {
                readings[point] = Double.NaN;
                continue;
            }
            since = 0;
            int after = Math.min(points - 1, point + 1);
            double dx = course.x()[after] - course.x()[before];
            double dz = course.z()[after] - course.z()[before];
            double length = Math.hypot(dx, dz);
            double normalX = length == 0 ? 0 : -dz / length;
            double normalZ = length == 0 ? 0 : dx / length;
            double lineX = course.x()[point];
            double lineZ = course.z()[point];
            double planned = course.planned()[point];
            double centerX = lineX - Waterways.getMeanderX(meander, lineX, lineZ);
            double centerZ = lineZ - Waterways.getMeanderZ(meander, lineX, lineZ);
            double reach = course.width()[point] / 2 + 1;
            double lowest = Double.POSITIVE_INFINITY;
            for (int side = -1; side <= 1; side++) {
                int height = Math.max(sea, ground.sample((int) Math.floor(centerX + side * reach * normalX),
                        (int) Math.floor(centerZ + side * reach * normalZ), (int) Math.round(planned)));
                if (height >= planned - Waterways.MAX_DIP) lowest = Math.min(lowest, height);
            }
            readings[point] = lowest - Waterways.INCISION;
        }
        return readings;
    }
}
