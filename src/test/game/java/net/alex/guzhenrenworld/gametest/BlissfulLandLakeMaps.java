package net.alex.guzhenrenworld.gametest;

import com.mojang.logging.LogUtils;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

/**
 * 狐仙福地湖泊的可选俯视图（种子 {@link RegionProbe#SEED}，仅噪声地形，不挂水系雕刻器）。
 * <ul>
 *   <li>仅当 GameTest 服务端带 {@code -Dguworld.lakeMaps=<directory>} 时单独成批；只在文件写不出时失败。</li>
 *   <li>先按 {@value #COARSE} 格间距扫原点 ±{@value #REACH} 格，只认湖泊噪声高于 {@value #LAKE_CORE} 且有水的点（河谷
 *       的水不算），挑这种点最多的 {@value #WINDOW} 格窗口（{@code -Dguworld.lakeMapsAt=x,z} 可指定窗口西北角，改算法
 *       前后比同一处用），再扫这个
 *       窗口，每 {@value #STEP} 格一列（逐列建噪声区块很慢，全窗约 3.7 万列）。</li>
 *   <li>日志 {@code blissful lake} 记窗口位置、水面列占比、水深分档（1、2、3–4、5–7、8 格及以上）列数、相邻两水面列湖
 *       底高差的平均值（湖底起伏）、岸线格数与圆度（岸线长的平方除以 4π 倍水面积，圆为 1，越大越曲折）。</li>
 *   <li>写 {@code lake.png}：每列 {@value #ZOOM} 像素，陆地按高度由深绿到浅绿，水按深度由浅蓝到深蓝，岸线白。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class BlissfulLandLakeMaps {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.lakeMaps";
    private static final String AT = "guworld.lakeMapsAt";
    private static final int COARSE = 64;
    private static final double LAKE_CORE = 0.6;
    private static final int REACH = 2048;
    private static final int WINDOW = 384;
    private static final int STEP = 2;
    private static final int SIDE = WINDOW / STEP;
    private static final int ZOOM = 3;

    private BlissfulLandLakeMaps() {}

    @GameTestGenerator
    public static List<TestFunction> generateMaps() {
        String directory = System.getProperty(SWITCH);
        if (directory == null || directory.isBlank()) return List.of();
        return List.of(new TestFunction("blissfulLakeMaps", "blissfullandlakemaps", GuWorld.MOD_ID + ":empty9x9x9",
                100, 0, true, helper -> draw(helper, Path.of(directory))));
    }

    private static void draw(GameTestHelper helper, Path directory) {
        System.setProperty("java.awt.headless", "true");
        RegionProbe probe = new RegionProbe(helper, BlissfulLandFoxImmortal.LEVEL_STEM, BlissfulLandFoxImmortal.MIN_Y,
                BlissfulLandFoxImmortal.HEIGHT);
        int side = 2 * REACH / COARSE;
        NormalNoise lakes = probe.getRandomState().getOrCreateNoise(GuWorld.key(Registries.NOISE,
                "terrain/" + BlissfulLandFoxImmortal.LEVEL.location().getPath() + "/lakes"));
        boolean[] wet = new boolean[side * side];
        IntStream.range(0, side * side).parallel().forEach(index -> {
            int x = -REACH + index % side * COARSE;
            int z = -REACH + index / side * COARSE;
            if (lakes.getValue(x, 0, z) < LAKE_CORE) return;
            int[] column = scan(probe, x, z);
            wet[index] = column[1] > column[0];
        });
        int span = WINDOW / COARSE;
        int best = -1;
        int originX = 0;
        int originZ = 0;
        for (int row = 0; row + span <= side; row++) {
            for (int column = 0; column + span <= side; column++) {
                int count = 0;
                for (int index = 0; index < span * span; index++) {
                    if (wet[(row + index / span) * side + column + index % span]) count++;
                }
                if (count <= best) continue;
                best = count;
                originX = -REACH + column * COARSE;
                originZ = -REACH + row * COARSE;
            }
        }
        String fixed = System.getProperty(AT);
        if (fixed != null && !fixed.isBlank()) {
            originX = Integer.parseInt(fixed.split(",")[0].trim());
            originZ = Integer.parseInt(fixed.split(",")[1].trim());
        }
        int startX = originX;
        int startZ = originZ;
        int[][] columns = IntStream.range(0, SIDE * SIDE).parallel()
                .mapToObj(index -> scan(probe, startX + index % SIDE * STEP, startZ + index / SIDE * STEP))
                .toArray(int[][]::new);
        int[] depths = new int[5];
        long water = 0;
        long shore = 0;
        long pairs = 0;
        long rough = 0;
        BufferedImage image = new BufferedImage(SIDE * ZOOM, SIDE * ZOOM, BufferedImage.TYPE_INT_RGB);
        for (int index = 0; index < columns.length; index++) {
            int x = index % SIDE;
            int z = index / SIDE;
            int depth = columns[index][1] - columns[index][0];
            boolean edge = false;
            for (int[] step : new int[][]{{1, 0}, {0, 1}}) {
                if (x + step[0] >= SIDE || z + step[1] >= SIDE) continue;
                int[] next = columns[index + step[0] + step[1] * SIDE];
                boolean nextWet = next[1] > next[0];
                if (nextWet != depth > 0) {
                    shore++;
                    edge = true;
                } else if (nextWet) {
                    pairs++;
                    rough += Math.abs(next[0] - columns[index][0]);
                }
            }
            if (depth > 0) {
                water++;
                depths[depth >= 8 ? 4 : depth >= 5 ? 3 : depth >= 3 ? 2 : depth - 1]++;
            }
            int shade = Math.clamp(columns[index][0] - 56, 0, 60);
            int rgb = depth > 0 ? 0x80B0F0 - Math.min(depth, 9) * 0x0C1014 : 0x305020 + shade * 0x020301;
            for (int pixel = 0; pixel < ZOOM * ZOOM; pixel++) {
                image.setRGB(x * ZOOM + pixel % ZOOM, z * ZOOM + pixel / ZOOM, edge ? 0xFFFFFF : rgb);
            }
        }
        LOGGER.info("blissful lake: window x {} z {}, water {}% of columns, depth 1/2/3-4/5-7/8+ {} {} {} {} {}, "
                        + "floor step {} between wet neighbours, shore {} edges, roundness {}", originX, originZ,
                "%.1f".formatted(100.0 * water / columns.length), depths[0], depths[1], depths[2], depths[3],
                depths[4], "%.2f".formatted(pairs > 0 ? (double) rough / pairs : 0.0), shore,
                "%.1f".formatted(water > 0 ? shore * (double) shore / (4 * Math.PI * water) : 0.0));
        try {
            Files.createDirectories(directory);
            ImageIO.write(image, "png", directory.resolve("lake.png").toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        helper.succeed();
    }

    private static int[] scan(RegionProbe probe, int x, int z) {
        NoiseColumn column = probe.getColumn(x, z);
        return new int[]{probe.getHeight(column, Heightmap.Types.OCEAN_FLOOR_WG),
                probe.getHeight(column, Heightmap.Types.WORLD_SURFACE_WG)};
    }
}
