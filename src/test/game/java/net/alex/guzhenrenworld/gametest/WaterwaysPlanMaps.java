package net.alex.guzhenrenworld.gametest;

import com.mojang.logging.LogUtils;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.imageio.ImageIO;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.alex.guzhenrenworld.dimension.easternsea.EasternSea;
import net.alex.guzhenrenworld.dimension.northernplains.NorthernPlains;
import net.alex.guzhenrenworld.dimension.southernborder.SouthernBorder;
import net.alex.guzhenrenworld.dimension.westerndesert.WesternDesert;
import net.alex.guzhenrenworld.waterways.GroundHeights;
import net.alex.guzhenrenworld.waterways.Waterways;
import net.alex.guzhenrenworld.waterways.WaterwaysDensity;
import net.alex.guzhenrenworld.waterways.WaterwaysIndex;
import net.alex.guzhenrenworld.waterways.WaterwaysPlan;
import net.alex.guzhenrenworld.waterways.WaterwaysPlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.LevelStem;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

/**
 * 水系规划的可选俯视图。
 * <ul>
 *   <li>仅当 GameTest 服务端带 {@code -Dguworld.waterwaysMaps=<directory>} 时单独成批；读区域或写图出错才失败。</li>
 *   <li>四域与狐仙福地各经 {@link RegionProbe}（种子 12345）建一次规划，记建图耗时，水、出口、边缘与墙格占比；再由规划
 *       整形并建索引（{@link WaterwaysIndex#of}），记耗时与线段数。</li>
 *   <li>{@link #THRESHOLDS} 各汇流阈值（按 16 格网格计，粗网格按面积换算）记河段格数与总长、河道刻去的区域占比、每侧
 *       {@code max(5, 2w)} 格岸带碰到的占比、湖中河段格数及最深者、溪流终止的汇点数；另记湖数、湖面积、最大湖与湖深（水面减规划地面）、破口与留作深湖的个数、区域成河阈值下的汇点数与干盘数；有禁区的记禁区中心（荡魂山山心）。</li>
 *   <li>写 {@code <region>.png}（1024 像素对应全区边长）：地面晕渲，水蓝，出口青（干旱区域土黄），墙灰，湖浅蓝，
 *       区域成河阈值（{@link Waterways.Region#minCatchment()}）的溪流画成随宽度加粗的线，穿过深于 1 格的湖处品红点，终止的汇点橙点。</li>
 *   <li>平行扇：按 64 格窗口记区域成河阈值河段的流向一致性（单位流向矢量和的模除以段数）与间距（窗口面积除以河段
 *       总长），一致性至少 0.85、间距不超过 40 格的窗口记为平行扇，记窗口数与面积，并在俯视图上用红框标出；另记顺流连续 8 步同向的河段起点占比（平行直溪与 45° 长直线都算）；带
 *       {@code -Dguworld.waterwaysFanBox=<区域>:x0,z0,x1,z1} 时另记框内的窗口数、平均一致性、平行扇数、河段总长与连续 8 步同向的起点占比，
 *       并写 {@code <region>-fan.png}（框内放大，1024 像素对应框边长）。</li>
 *   <li>记湖区外有水线段起点水面高出地面的段数与最高处（悬空水）。</li>
 *   <li>写 {@code <region>-fall.png}：水位降得最陡的线段前后各至多 {@value #FALL_SEGMENTS} 段的纵剖面，每格
 *       {@value #FALL_PIXELS} 像素；褐为刻前地面，蓝为现行水位（站间线性），红为瀑布方案（守住上游水位直到地面低下去，
 *       再贴地面落下，不低于现行水位）。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class WaterwaysPlanMaps {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.waterwaysMaps";
    private static final int[] THRESHOLDS = {32, 64, 128, 256};
    private static final int IMAGE = 1024;
    private static final double DEEP = 1.0;
    private static final int FALL_SEGMENTS = 12;
    private static final double SURROUNDING = 1024.0;
    private static final int FALL_PIXELS = 4;
    private static final int FALL_STRIDE = 4;
    private static final int FAN_WINDOW = 64;
    private static final double FAN_ALIGNMENT = 0.85;
    private static final double FAN_SPACING = 40.0;
    private static final int FAN_MIN_CELLS = 4;
    private static final String FAN_BOX = "guworld.waterwaysFanBox";
    private static final int STRAIGHT_RUN = 8;
    private static final double FLAT_DEPRESSION = 0.01;
    private static final List<ResourceKey<LevelStem>> STEMS = List.of(SouthernBorder.REGION.levelStem(),
            WesternDesert.REGION.levelStem(), EasternSea.REGION.levelStem(), NorthernPlains.REGION.levelStem(),
            BlissfulLandFoxImmortal.LEVEL_STEM);

    private WaterwaysPlanMaps() {}

    @GameTestGenerator
    public static List<TestFunction> generateMaps() {
        String directory = System.getProperty(SWITCH);
        if (directory == null || directory.isBlank()) return List.of();
        return List.of(new TestFunction("waterwaysMaps", "waterwaysplanmaps", GuWorld.MOD_ID + ":empty9x9x9", 100,
                0, true, helper -> draw(helper, Path.of(directory))));
    }

    private static void draw(GameTestHelper helper, Path directory) {
        System.setProperty("java.awt.headless", "true");
        for (ResourceKey<LevelStem> stem : STEMS) {
            RegionProbe probe = new RegionProbe(helper, stem, Region.MIN_Y, Region.HEIGHT);
            Waterways.Region region = WaterwaysDensity.find(probe.getRouter())
                    .orElseThrow(() -> new IllegalStateException(stem.location() + " has no waterways")).region();
            long started = System.nanoTime();
            WaterwaysPlan plan = WaterwaysPlanner.plan(region, probe.getGenerator(), probe.getRandomState(),
                    RegionProbe.SEED);
            double seconds = (System.nanoTime() - started) / 1e9;
            LOGGER.info("waterways plan {}: {} s, sea level {}, {}\n  {}\n  {}", region.name(),
                    "%.1f".formatted(seconds), plan.seaLevel(), kinds(plan), lakes(plan),
                    String.join("\n  ", thresholds(plan)));
            long shaping = System.nanoTime();
            GroundHeights ground = new GroundHeights(probe.getRouter(), Region.MIN_Y, Region.MIN_Y + Region.HEIGHT);
            WaterwaysIndex index = WaterwaysIndex.of(plan, ground,
                    probe.getRandomState().getOrCreateNoise(Waterways.MEANDER_NOISE));
            LOGGER.info("waterways index {}: {} s, {} segments, {} lake cells", region.name(),
                    "%.1f".formatted((System.nanoTime() - shaping) / 1e9), index.segments(), index.lakeCells());
            Fans fans = fans(plan);
            LOGGER.info("waterways fans {}: {}", region.name(), fans.summary());
            write(plan, fans, directory.resolve(region.name() + ".png"));
            zoom(plan, directory.resolve(region.name() + "-fan.png"));
            fall(region.name(), plan.seaLevel(), index, ground, directory.resolve(region.name() + "-fall.png"));
            hanging(region.name(), plan.seaLevel(), index, ground);
            if (region.keepOut() > 0) {
                BlockPos centre = Waterways.getKeepOutCentre(probe.getGenerator(), probe.getRandomState());
                float highest = Float.NEGATIVE_INFINITY;
                for (int cell = 0; cell < plan.count(); cell++) {
                    double away = Math.hypot(plan.x(cell) - centre.getX(), plan.z(cell) - centre.getZ());
                    if (away >= region.keepOut() && away <= SURROUNDING) highest = Math.max(highest, plan.ground(cell));
                }
                LOGGER.info("waterways keep-out {}: centre {}, highest ground {} between {} and {} blocks out",
                        region.name(), centre.toShortString(), highest, region.keepOut(), SURROUNDING);
            }
            LOGGER.info("waterways pans {}: {}", region.name(), index.pans());
        }
        helper.succeed();
    }

    private static String kinds(WaterwaysPlan plan) {
        int[] counts = new int[WaterwaysPlan.Kind.values().length];
        for (int cell = 0; cell < plan.count(); cell++) {
            counts[plan.kind(cell).ordinal()]++;
        }
        List<String> parts = new ArrayList<>();
        for (WaterwaysPlan.Kind kind : WaterwaysPlan.Kind.values()) {
            parts.add("%s %.1f%%".formatted(kind.name().toLowerCase(), 100.0 * counts[kind.ordinal()] / plan.count()));
        }
        return String.join(", ", parts);
    }

    private static void hanging(String name, int sea, WaterwaysIndex index, GroundHeights ground) {
        int hanging = 0;
        double worst = 0;
        int worstX = 0;
        int worstZ = 0;
        for (int segment = 0; segment < index.segments(); segment++) {
            if (!index.wet(segment)) continue;
            double level = index.level(segment, 0);
            if (level <= sea) continue;
            int x = (int) Math.floor(index.x0(segment));
            int z = (int) Math.floor(index.z0(segment));
            if (!Double.isNaN(index.getLake(x, z))) continue;
            double above = level - ground.sample(x, z, (int) Math.round(level));
            if (above <= 0) continue;
            hanging++;
            if (above > worst) {
                worst = above;
                worstX = x;
                worstZ = z;
            }
        }
        LOGGER.info("waterways hanging {}: {} wet segment starts with the water above the ground, highest {} at "
                + "x {} z {}", name, hanging, "%.1f".formatted(worst), worstX, worstZ);
    }

    private static void fall(String name, int sea, WaterwaysIndex index, GroundHeights ground, Path file) {
        int steepest = -1;
        double best = 0;
        for (int segment = 0; segment < index.segments(); segment++) {
            double length = Math.hypot(index.x1(segment) - index.x0(segment), index.z1(segment) - index.z0(segment));
            if (length < 1 || index.level(segment, 1) <= sea + 1) continue;
            double grade = (index.level(segment, 0) - index.level(segment, 1)) / length;
            if (grade > best) {
                best = grade;
                steepest = segment;
            }
        }
        if (steepest < 0) return;
        int first = steepest;
        int last = steepest;
        while (first > 0 && steepest - first < FALL_SEGMENTS && joins(index, first - 1)) first--;
        while (last < index.segments() - 1 && last - steepest < FALL_SEGMENTS && joins(index, last)) last++;
        List<double[]> line = new ArrayList<>();
        for (int segment = first; segment <= last; segment++) {
            double length = Math.hypot(index.x1(segment) - index.x0(segment), index.z1(segment) - index.z0(segment));
            for (double walked = 0; walked < length; walked += 1) {
                double share = walked / length;
                double x = index.x0(segment) + share * (index.x1(segment) - index.x0(segment));
                double z = index.z0(segment) + share * (index.z1(segment) - index.z0(segment));
                double level = index.level(segment, 0) + share * (index.level(segment, 1) - index.level(segment, 0));
                line.add(new double[] {x, z, level, ground.sample((int) Math.floor(x), (int) Math.floor(z),
                        (int) Math.round(level))});
            }
        }
        int count = line.size();
        double[] held = new double[count];
        double lowest = Double.POSITIVE_INFINITY;
        for (int point = 0; point < count; point++) {
            lowest = Math.min(lowest, line.get(point)[3] - Waterways.INCISION);
            held[point] = Math.max(line.get(point)[2], Math.min(lowest, line.get(0)[2]));
        }
        double top = Double.NEGATIVE_INFINITY;
        double bottom = Double.POSITIVE_INFINITY;
        for (double[] point : line) {
            top = Math.max(top, Math.max(point[2], point[3]));
            bottom = Math.min(bottom, Math.min(point[2], point[3]));
        }
        int height = (int) Math.ceil(top - bottom) + 8;
        BufferedImage image = new BufferedImage(count * FALL_PIXELS, height * FALL_PIXELS, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        double base = top + 4;
        for (int point = 0; point < count; point++) {
            int px = point * FALL_PIXELS;
            graphics.setColor(new Color(150, 120, 90));
            int groundY = (int) ((base - line.get(point)[3]) * FALL_PIXELS);
            graphics.fillRect(px, groundY, FALL_PIXELS, image.getHeight() - groundY);
            graphics.setColor(new Color(40, 90, 220));
            graphics.fillRect(px, (int) ((base - line.get(point)[2]) * FALL_PIXELS), FALL_PIXELS, 2);
            graphics.setColor(new Color(230, 60, 40));
            graphics.fillRect(px, (int) ((base - held[point]) * FALL_PIXELS) - 2, FALL_PIXELS, 2);
        }
        graphics.dispose();
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot write " + file, exception);
        }
        StringBuilder levels = new StringBuilder();
        for (int point = 0; point < count; point += FALL_STRIDE) {
            levels.append(" %.0f/%.1f/%.1f".formatted(line.get(point)[3], line.get(point)[2], held[point]));
        }
        LOGGER.info("waterways fall {}: steepest segment {} at x {} z {}, {} per block over {} blocks; every {} "
                        + "blocks ground/level now/level held:{}", name, steepest, "%.0f".formatted(line.get(0)[0]),
                "%.0f".formatted(line.get(0)[1]), "%.2f".formatted(best), count, FALL_STRIDE, levels);
    }

    private static boolean joins(WaterwaysIndex index, int segment) {
        return index.x1(segment) == index.x0(segment + 1) && index.z1(segment) == index.z0(segment + 1);
    }

    private static String lakes(WaterwaysPlan plan) {
        Map<Integer, double[]> lakes = new TreeMap<>();
        int footprint = 0;
        for (int cell = 0; cell < plan.count(); cell++) {
            if (!Float.isNaN(plan.lakeLevel(cell))) footprint++;
            int lake = plan.lake(cell);
            if (lake < 0 || Float.isNaN(plan.lakeLevel(cell))) continue;
            double[] stats = lakes.computeIfAbsent(lake, key -> new double[3]);
            double depth = plan.lakeLevel(cell) + Waterways.INCISION - plan.ground(cell);
            stats[0]++;
            stats[1] = Math.max(stats[1], depth);
            stats[2] += depth;
        }
        double area = plan.region().cell() * plan.region().cell() / 1e6;
        double cells = lakes.values().stream().mapToDouble(stats -> stats[0]).sum();
        double largest = lakes.values().stream().mapToDouble(stats -> stats[0]).max().orElse(0);
        double deepest = lakes.values().stream().mapToDouble(stats -> stats[1]).max().orElse(0);
        double depthSum = lakes.values().stream().mapToDouble(stats -> stats[2]).sum();
        int threshold = plan.region().minCatchment();
        int sinks = 0;
        for (int cell = 0; cell < plan.count(); cell++) {
            if (plan.kind(cell) == WaterwaysPlan.Kind.SINK && plan.catchment(cell) >= threshold) sinks++;
        }
        return ("lakes %d, area %.2f km2 (largest %.3f km2), footprint cells %d, depth max %.0f mean %.1f, breached %d, "
                + "kept deep %d; threshold %d, sinks there %d").formatted(lakes.size(), cells * area, largest * area,
                footprint, deepest, cells > 0 ? depthSum / cells : 0.0, plan.breached(), plan.deepLakes(), threshold,
                sinks);
    }

    private static List<String> thresholds(WaterwaysPlan plan) {
        double area = plan.region().borderSize() * plan.region().borderSize();
        List<String> lines = new ArrayList<>();
        for (int sixteen : THRESHOLDS) {
            int threshold = Math.max(1, sixteen * Waterways.CELL * Waterways.CELL
                    / (plan.region().cell() * plan.region().cell()));
            int streams = 0;
            int fedSinks = 0;
            int deep = 0;
            double deepest = 0;
            double length = 0;
            double carved = 0;
            double corridor = 0;
            for (int cell = 0; cell < plan.count(); cell++) {
                if (plan.kind(cell) == WaterwaysPlan.Kind.SINK && plan.catchment(cell) >= threshold) fedSinks++;
                if (!plan.isStream(cell, threshold)) continue;
                streams++;
                double width = plan.width(cell, threshold);
                double run = plan.length(cell);
                length += run;
                carved += run * width;
                corridor += run * (width + 2 * Math.max(5, 2 * width));
                if (plan.depression(cell) > DEEP) deep++;
                deepest = Math.max(deepest, plan.depression(cell));
            }
            lines.add("catchment >= %3d: %6d stream cells, %6.1f km, carved %.2f%%, corridor %.1f%%, in lakes %d "
                    .formatted(sixteen, streams, length / 1000, 100 * carved / area, 100 * corridor / area, deep)
                    + "(deepest %.1f), ending in sinks %d".formatted(deepest, fedSinks));
        }
        return lines;
    }

    private record Fans(int windows, boolean[] fan, double[] alignment, double[] spacing, String summary) {}

    private static Fans fans(WaterwaysPlan plan) {
        int threshold = plan.region().minCatchment();
        double origin = plan.region().origin();
        int windows = (int) Math.ceil(plan.region().borderSize() / FAN_WINDOW);
        double[] sumX = new double[windows * windows];
        double[] sumZ = new double[windows * windows];
        double[] length = new double[windows * windows];
        int[] cells = new int[windows * windows];
        for (int cell = 0; cell < plan.count(); cell++) {
            if (!plan.isStream(cell, threshold) || plan.receiver(cell) < 0) continue;
            int next = plan.receiver(cell);
            double dx = plan.x(next) - plan.x(cell);
            double dz = plan.z(next) - plan.z(cell);
            double run = Math.hypot(dx, dz);
            if (run <= 0) continue;
            int wx = (int) Math.clamp((plan.x(cell) - origin) / FAN_WINDOW, 0, windows - 1);
            int wz = (int) Math.clamp((plan.z(cell) - origin) / FAN_WINDOW, 0, windows - 1);
            int window = wz * windows + wx;
            sumX[window] += dx / run;
            sumZ[window] += dz / run;
            length[window] += run;
            cells[window]++;
        }
        boolean[] fan = new boolean[windows * windows];
        double[] alignment = new double[windows * windows];
        double[] spacing = new double[windows * windows];
        int streamWindows = 0;
        int fanWindows = 0;
        double alignmentSum = 0;
        for (int window = 0; window < fan.length; window++) {
            if (cells[window] == 0) continue;
            alignment[window] = Math.hypot(sumX[window], sumZ[window]) / cells[window];
            spacing[window] = FAN_WINDOW * FAN_WINDOW / length[window];
            if (cells[window] < FAN_MIN_CELLS) continue;
            streamWindows++;
            alignmentSum += alignment[window];
            fan[window] = alignment[window] >= FAN_ALIGNMENT && spacing[window] <= FAN_SPACING;
            if (fan[window]) fanWindows++;
        }
        int straight = 0;
        int streamCells = 0;
        boolean[] straightStart = new boolean[plan.count()];
        for (int cell = 0; cell < plan.count(); cell++) {
            if (!plan.isStream(cell, threshold) || plan.receiver(cell) < 0) continue;
            streamCells++;
            int step = plan.receiver(cell) - cell;
            int run = 1;
            for (int down = plan.receiver(cell); run < STRAIGHT_RUN; run++) {
                int next = plan.receiver(down);
                if (next < 0 || next - down != step || !plan.isStream(down, threshold)) break;
                down = next;
            }
            if (run >= STRAIGHT_RUN) {
                straight++;
                straightStart[cell] = true;
            }
        }
        double km2 = FAN_WINDOW * FAN_WINDOW / 1e6;
        String summary = ("%d windows of %d blocks with >= %d stream cells, mean alignment %.3f; parallel fans "
                + "(alignment >= %.2f, spacing <= %.0f) %d windows, %.2f km2 (%.1f%% of stream windows)").formatted(
                streamWindows, FAN_WINDOW, FAN_MIN_CELLS, streamWindows > 0 ? alignmentSum / streamWindows : 0.0,
                FAN_ALIGNMENT, FAN_SPACING, fanWindows, fanWindows * km2,
                streamWindows > 0 ? 100.0 * fanWindows / streamWindows : 0.0)
                + "; stream cells starting a straight run of >= %d same-direction steps %.1f%%".formatted(STRAIGHT_RUN,
                streamCells > 0 ? 100.0 * straight / streamCells : 0.0);
        String box = System.getProperty(FAN_BOX, "");
        if (box.startsWith(plan.region().name() + ":")) {
            String[] parts = box.substring(plan.region().name().length() + 1).split(",");
            int x0 = Integer.parseInt(parts[0]);
            int z0 = Integer.parseInt(parts[1]);
            int x1 = Integer.parseInt(parts[2]);
            int z1 = Integer.parseInt(parts[3]);
            int inside = 0;
            int inFans = 0;
            double inAlignment = 0;
            double inLength = 0;
            for (int window = 0; window < fan.length; window++) {
                double wx = origin + (window % windows + 0.5) * FAN_WINDOW;
                double wz = origin + (window / windows + 0.5) * FAN_WINDOW;
                if (wx < x0 || wx > x1 || wz < z0 || wz > z1 || cells[window] < FAN_MIN_CELLS) continue;
                inside++;
                inAlignment += alignment[window];
                inLength += length[window];
                if (fan[window]) inFans++;
            }
            int boxCells = 0;
            int boxStraight = 0;
            int boxFilled = 0;
            for (int cell = 0; cell < plan.count(); cell++) {
                if (!plan.isStream(cell, threshold) || plan.receiver(cell) < 0) continue;
                if (plan.x(cell) < x0 || plan.x(cell) > x1 || plan.z(cell) < z0 || plan.z(cell) > z1) continue;
                boxCells++;
                if (straightStart[cell]) boxStraight++;
                if (straightStart[cell] && plan.depression(cell) > FLAT_DEPRESSION) boxFilled++;
            }
            summary += "; box x %d..%d z %d..%d: %d stream windows, mean alignment %.3f, fans %d, stream length %.1f km"
                    .formatted(x0, x1, z0, z1, inside, inside > 0 ? inAlignment / inside : 0.0, inFans,
                            inLength / 1000)
                    + ", straight-run starts %.1f%% of %d stream cells (%d of them on filled flats)".formatted(
                    boxCells > 0 ? 100.0 * boxStraight / boxCells : 0.0, boxCells, boxFilled);
        }
        return new Fans(windows, fan, alignment, spacing, summary);
    }

    private static void write(WaterwaysPlan plan, Fans fans, Path file) {
        BufferedImage image = new BufferedImage(IMAGE, IMAGE, BufferedImage.TYPE_INT_RGB);
        int size = plan.size();
        boolean dry = plan.region().dry();
        for (int py = 0; py < IMAGE; py++) {
            for (int px = 0; px < IMAGE; px++) {
                image.setRGB(px, py, ground(plan, py * size / IMAGE * size + px * size / IMAGE, dry));
            }
        }
        for (int py = 0; py < IMAGE; py++) {
            for (int px = 0; px < IMAGE; px++) {
                if (plan.lake(py * size / IMAGE * size + px * size / IMAGE) >= 0) {
                    image.setRGB(px, py, new Color(90, 190, 230).getRGB());
                }
            }
        }
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double scale = IMAGE / plan.region().borderSize();
        double origin = plan.region().origin();
        graphics.setColor(dry ? new Color(150, 90, 40) : new Color(20, 50, 220));
        for (int cell = 0; cell < plan.count(); cell++) {
            if (!plan.isStream(cell, plan.region().minCatchment()) || plan.receiver(cell) < 0) continue;
            int next = plan.receiver(cell);
            graphics.setStroke(new BasicStroke((float) (0.8 + plan.width(cell, plan.region().minCatchment()) / 3)));
            graphics.draw(new Line2D.Double((plan.x(cell) - origin) * scale, (plan.z(cell) - origin) * scale,
                    (plan.x(next) - origin) * scale, (plan.z(next) - origin) * scale));
        }
        graphics.setColor(Color.RED);
        graphics.setStroke(new BasicStroke(1.5f));
        double box = FAN_WINDOW * scale;
        for (int window = 0; window < fans.fan().length; window++) {
            if (!fans.fan()[window]) continue;
            graphics.draw(new Rectangle2D.Double(window % fans.windows() * box, window / fans.windows() * box, box,
                    box));
        }
        graphics.setColor(Color.MAGENTA);
        for (int cell = 0; cell < plan.count(); cell++) {
            if (!plan.isStream(cell, plan.region().minCatchment()) || plan.depression(cell) <= DEEP) continue;
            graphics.fill(new Ellipse2D.Double((plan.x(cell) - origin) * scale - 1.5,
                    (plan.z(cell) - origin) * scale - 1.5, 3, 3));
        }
        graphics.setColor(Color.ORANGE);
        for (int cell = 0; cell < plan.count(); cell++) {
            if (plan.kind(cell) != WaterwaysPlan.Kind.SINK) continue;
            if (plan.catchment(cell) < plan.region().minCatchment()) continue;
            graphics.fill(new Ellipse2D.Double((plan.x(cell) - origin) * scale - 2.5,
                    (plan.z(cell) - origin) * scale - 2.5, 5, 5));
        }
        graphics.dispose();
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot write " + file, exception);
        }
    }

    private static void zoom(WaterwaysPlan plan, Path file) {
        String box = System.getProperty(FAN_BOX, "");
        if (!box.startsWith(plan.region().name() + ":")) return;
        String[] parts = box.substring(plan.region().name().length() + 1).split(",");
        double x0 = Integer.parseInt(parts[0]);
        double z0 = Integer.parseInt(parts[1]);
        double side = Math.max(Integer.parseInt(parts[2]) - x0, Integer.parseInt(parts[3]) - z0);
        double scale = IMAGE / side;
        BufferedImage image = new BufferedImage(IMAGE, IMAGE, BufferedImage.TYPE_INT_RGB);
        double origin = plan.region().origin();
        int size = plan.size();
        for (int py = 0; py < IMAGE; py++) {
            for (int px = 0; px < IMAGE; px++) {
                int column = (int) Math.clamp((x0 + px / scale - origin) / plan.region().cell(), 0, size - 1);
                int row = (int) Math.clamp((z0 + py / scale - origin) / plan.region().cell(), 0, size - 1);
                image.setRGB(px, py, ground(plan, row * size + column, plan.region().dry()));
            }
        }
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(new Color(20, 50, 220));
        int threshold = plan.region().minCatchment();
        for (int cell = 0; cell < plan.count(); cell++) {
            if (!plan.isStream(cell, threshold) || plan.receiver(cell) < 0) continue;
            int next = plan.receiver(cell);
            graphics.setStroke(new BasicStroke((float) (1.5 + plan.width(cell, threshold) / 2)));
            graphics.draw(new Line2D.Double((plan.x(cell) - x0) * scale, (plan.z(cell) - z0) * scale,
                    (plan.x(next) - x0) * scale, (plan.z(next) - z0) * scale));
        }
        graphics.dispose();
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot write " + file, exception);
        }
    }

    private static int ground(WaterwaysPlan plan, int cell, boolean dry) {
        switch (plan.kind(cell)) {
            case WATER -> {
                return new Color(40, 80, 170).getRGB();
            }
            case OUTLET -> {
                return dry ? new Color(205, 170, 110).getRGB() : new Color(70, 160, 210).getRGB();
            }
            case WALL -> {
                return new Color(110, 110, 110).getRGB();
            }
            default -> {
            }
        }
        int size = plan.size();
        int northwest = cell - size - 1;
        double fall = northwest >= 0 ? plan.ground(cell) - plan.ground(northwest) : 0;
        double shade = Math.clamp(0.8 + fall * 0.06, 0.45, 1.15);
        double rise = Math.clamp((plan.ground(cell) - plan.seaLevel()) / 200.0, 0, 1);
        int red = (int) Math.clamp((80 + 130 * rise) * shade, 0, 255);
        int green = (int) Math.clamp((125 + 80 * rise) * shade, 0, 255);
        int blue = (int) Math.clamp((65 + 125 * rise) * shade, 0, 255);
        return new Color(red, green, blue).getRGB();
    }
}
