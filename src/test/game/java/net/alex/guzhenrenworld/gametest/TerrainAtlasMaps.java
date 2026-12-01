package net.alex.guzhenrenworld.gametest;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.dimension.easternsea.EasternSea;
import net.alex.guzhenrenworld.dimension.northernplains.NorthernPlains;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.alex.guzhenrenworld.dimension.southernborder.SouthernBorder;
import net.alex.guzhenrenworld.dimension.westerndesert.WesternDesert;
import net.alex.guzhenrenworld.waterways.GroundHeights;
import net.alex.guzhenrenworld.waterways.KarstNetwork;
import net.alex.guzhenrenworld.waterways.WaterwaysCarver;
import net.alex.guzhenrenworld.waterways.WaterwaysDensity;
import net.alex.guzhenrenworld.waterways.WaterwaysIndex;
import net.alex.guzhenrenworld.waterways.WaterwaysRuntime;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

/**
 * 四域、狐仙福地与原版主世界参考的可选地貌诊断图集（种子 {@link RegionProbe#SEED}），供世界生成多轮优化前后用同一套图
 * 对比。
 * <ul>
 *   <li>仅当 GameTest 服务端带 {@code -Dguworld.terrainAtlas=<directory>} 时单独成批；只在读区域或写文件出错时失败。
 *       {@code -Dguworld.terrainAtlasRegions=<名字,…>} 只跑列出的域（{@code overworld} 为原版主世界，以同种子的原版
 *       噪声设置与群系表现建生成器），{@code -Dguworld.terrainAtlasSections=false} 跳过地下部分，供快速迭代；
 *       {@code -Dguworld.terrainAtlasWindowsFrom=<上一轮目录>} 沿用那一轮 {@code <region>-stats.txt} 记的地下窗口，
 *       改地形后仍比同一处。</li>
 *   <li>地面：经 {@link GroundHeights#sample(int, int)}（刻河前最终密度自顶向下扫描）在全域网格取高，四域与原版每
 *       {@value #REGION_STEP} 格一点（1024 点映 8192 格），福地每 {@value #BLISSFUL_STEP} 格一点（按其边界）；水面另取
 *       {@link WaterwaysCarver#getSurface(int, int)}，河段按索引画线。低于海平面且连到网格边缘的算海，不连的算内陆洼地。
 *       </li>
 *   <li>写 {@code <region>-relief.png}（晕渲 + 每 16 格一档的等高分层设色、64 格等高线、海按深浅、内陆洼地青、河湖蓝，
 *       1024 格网格线、地下窗口框号）、{@code <region>-biome.png}（群系设色，右侧图例带面积占比）、
 *       {@code <region>-slope.png}（坡度：落差除以水平距离分档设色）。</li>
 *   <li>统计写进 {@code check.log} 与 {@code <region>-stats.txt}：海陆比、高程分布（16 格一档 + 分位）、沿 X、Z 每
 *       {@value #PROFILE_BAND} 格一带的平均地面与陆地占比（看梯度钩子留下的直线）、相邻 16 格落差分档、
 *       平地占比（64 格方块内落差 ≤ {@value #FLAT_RANGE} 格）、陡崖占比（16 格落差 ≥ {@value #CLIFF_DROP} 格）、海深分布、
 *       离岸距离分带平均海深与大陆架宽度估计（海深到 {@value #SHELF_DEPTH} 格处的离岸距离中位）、群系面积占比、
 *       16/64/256/1024 格的高差均方根与标准差（看噪声各倍频是否失衡）。</li>
 *   <li>海：按 X 三等分的水面占比；海占全域 5% 以上时另记东 1/3 海深分档，与沿 Z 每 {@value #BOUNDARY_BAND} 格一带的
 *       深海分界（每行最后一段多半浅于 {@value #DEEP_SEA} 格的 {@value #BOUNDARY_BAND} 格的东端，取带内中位）及其标准差；
 *       另记离岸 {@value #NEAR_SHORE} 格内平均海深与 {@value #FAR_SHORE} 格外海深分位，陆块（网格四连通）按面积分档的数目
 *       与东 1/3 不小于 {@value #ISLAND_AREA} 格的岛数，并写 {@code <region>-seafloor.png}：沿 {@link #PROFILE_ROWS} 两行
 *       的海底剖面。</li>
 *   <li>小水坑：在 {@value #FINE_TILES}×{@value #FINE_TILES} 块 {@value #FINE_TILE} 格方块里每 {@value #FINE_STEP} 格取
 *       地面，数低于海平面、不碰方块边、面积小于 {@value #SMALL_WATER} 格的孤立洼地（每平方千米），{@link #PIT_AREAS}
 *       列出的坑群区域另数一遍；另记网格上不小于 {@value #BIG_BODY_CELLS} 格的内陆洼地（河谷与湖）占比。地面低于海平面
 *       不等于有水（含水层只给挨着深谷的低洼灌水），真水看地下窗口的地表水统计。</li>
 *   <li>地下：按地面网格挑山地、平地、海岸各一个 256 格窗口（有坑群区域的域另加区域中心一个），交
 *       {@link TerrainAtlasSections} 跑真实区块生成并出剖面与按 y 统计；挂上本域的水系雕刻器
 *       （{@link WaterwaysRuntime#attach}），跑完卸下。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class TerrainAtlasMaps {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.terrainAtlas";
    private static final int HIGH_LAND = 120;
    private static final String ONLY = "guworld.terrainAtlasRegions";
    private static final String SECTIONS = "guworld.terrainAtlasSections";
    private static final String WINDOWS_FROM = "guworld.terrainAtlasWindowsFrom";
    private static final Pattern WINDOW_LINE = Pattern.compile(
            "^window (\\d+) (\\w+): x (-?\\d+)\\.\\.-?\\d+ z (-?\\d+)");
    private static final String OVERWORLD = "overworld";
    private static final int DEEP_SEA = 30;
    private static final int BOUNDARY_BAND = 256;
    private static final int FINE_STEP = 2;
    private static final int FINE_TILE = 512;
    private static final int FINE_TILES = 4;
    private static final int SMALL_WATER = 64;
    private static final int BIG_BODY_CELLS = 16;
    private static final int REGION_STEP = 8;
    private static final int BLISSFUL_STEP = 16;
    private static final int BAND = 16;
    private static final int CONTOUR = 64;
    private static final int FLAT_SPAN = 64;
    private static final int FLAT_RANGE = 4;
    private static final int DROP_SPAN = 16;
    private static final int CLIFF_DROP = 24;
    private static final int SHELF_DEPTH = 25;
    private static final int NEAR_SHORE = 64;
    private static final int FAR_SHORE = 128;
    private static final int ISLAND_AREA = 1000;
    private static final long[] ISLAND_EDGES = {1000, 10_000, 100_000};
    private static final String[] ISLAND_BINS = {"<1k", "1k-10k", "10k-100k", ">=100k"};
    private static final int[] PROFILE_ROWS = {-2560, 1024};
    private static final int PROFILE_TOP = 160;
    private static final int GRID_LINE = 1024;
    private static final int PROFILE_BAND = 512;
    private static final int WINDOW = 256;
    private static final int WINDOW_STRIDE = 128;
    private static final int WINDOW_MARGIN = 512;
    private static final int LEGEND = 420;
    private static final int LEGEND_ROWS = 48;
    private static final int[] SCALES = {16, 64, 256, 1024};
    private static final int[] DROP_EDGES = {1, 2, 3, 5, 9, 17, 33};
    private static final String[] DROP_BINS = {"0", "1", "2", "3-4", "5-8", "9-16", "17-32", "33+"};
    private static final int[] DEPTH_EDGES = {4, 8, 16, 24, 32, 48, 64};
    private static final String[] DEPTH_BINS = {"1-3", "4-7", "8-15", "16-23", "24-31", "32-47", "48-63", "64+"};
    private static final int[] DISTANCE_EDGES = {32, 64, 128, 256, 512, 1024, 2048};
    private static final String[] DISTANCE_BINS = {"0-31", "32-63", "64-127", "128-255", "256-511", "512-1023",
            "1024-2047", "2048+"};
    private static final double[] QUANTILES = {0.01, 0.05, 0.25, 0.5, 0.75, 0.95, 0.99};
    private static final double[] SLOPE_EDGES = {0.05, 0.15, 0.3, 0.6, 1.0, 2.0};
    private static final int[] SLOPE_COLORS = {0xEEF2E6, 0xB9DB9A, 0xF0DC6E, 0xF0A040, 0xD8452B, 0x8C1420,
            0x3C0A28};
    private static final int[] PALETTE = {0x1F77B4, 0xFF7F0E, 0x2CA02C, 0xD62728, 0x9467BD, 0x8C564B, 0xE377C2,
            0x7F7F7F, 0xBCBD22, 0x17BECF, 0xAEC7E8, 0xFFBB78, 0x98DF8A, 0xFF9896, 0xC5B0D5, 0xC49C94, 0xF7B6D2,
            0x393B79, 0xDBDB8D, 0x9EDAE5, 0x637939, 0xE7BA52, 0x843C39, 0x7B4173, 0x3182BD, 0x31A354, 0xFDAE6B,
            0x000000};
    private static final List<Atlas> ATLASES = List.of(
            new Atlas(SouthernBorder.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT, REGION_STEP),
            new Atlas(WesternDesert.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT, REGION_STEP),
            new Atlas(EasternSea.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT, REGION_STEP),
            new Atlas(NorthernPlains.REGION.levelStem(), Region.MIN_Y, Region.HEIGHT, REGION_STEP),
            new Atlas(BlissfulLandFoxImmortal.LEVEL_STEM, BlissfulLandFoxImmortal.MIN_Y, BlissfulLandFoxImmortal.HEIGHT,
                    BLISSFUL_STEP),
            new Atlas(null, Region.MIN_Y, Region.HEIGHT, REGION_STEP));
    private static final Map<String, int[]> PIT_AREAS = Map.of("southern_border", new int[]{2000, -4096, 3896, -904},
            "northern_plains", new int[]{-3000, -800, -2000, 300});

    private TerrainAtlasMaps() {}

    @GameTestGenerator
    public static List<TestFunction> generateMaps() {
        String directory = System.getProperty(SWITCH);
        if (directory == null || directory.isBlank()) return List.of();
        return List.of(new TestFunction("terrainAtlas", "terrainatlasmaps", GuWorld.MOD_ID + ":empty9x9x9", 1200, 0,
                true, helper -> draw(helper, Path.of(directory))));
    }

    private static void draw(GameTestHelper helper, Path directory) {
        System.setProperty("java.awt.headless", "true");
        long total = System.nanoTime();
        Set<String> only = Arrays.stream(System.getProperty(ONLY, "").split(",")).map(String::trim)
                .filter(name -> !name.isEmpty()).collect(Collectors.toSet());
        boolean sections = !"false".equals(System.getProperty(SECTIONS));
        for (Atlas atlas : ATLASES) {
            if (!only.isEmpty() && !only.contains(atlas.name())) continue;
            long started = System.nanoTime();
            RegionProbe probe = atlas.stem() == null ? overworld(helper) : new RegionProbe(helper, atlas.stem(),
                    atlas.minY(), atlas.height());
            Optional<WaterwaysDensity> density = WaterwaysDensity.find(probe.getRouter());
            double border = density.map(found -> found.region().borderSize()).orElse(Region.BORDER_SIZE);
            String name = atlas.name();
            List<String> lines = new ArrayList<>();

            //region Carver [雕刻器]
            WaterwaysCarver carver = density.map(found -> WaterwaysCarver.create(found.region(), probe.getGenerator(),
                    probe.getRandomState(), RegionProbe.SEED)).orElse(null);
            WaterwaysIndex index = carver == null ? null : carver.getIndex();
            double carverSeconds = (System.nanoTime() - started) / 1e9;
            if (carver != null) karst(carver, directory.resolve(name + "-karst.txt"), lines);
            //endregion

            //region Grid [网格]
            long sampling = System.nanoTime();
            Grid grid = sample(probe, carver, border, atlas);
            double gridSeconds = (System.nanoTime() - sampling) / 1e9;
            long biomeStarted = System.nanoTime();
            Biomes biomes = biomes(probe, grid);
            double biomeSeconds = (System.nanoTime() - biomeStarted) / 1e9;
            //endregion

            //region Statistics [统计]
            lines.add("region %s, seed %d, step %d blocks, grid %d x %d from (%d, %d), sea level %d".formatted(name,
                    RegionProbe.SEED, grid.step(), grid.n(), grid.n(), grid.origin(), grid.origin(), grid.sea()));
            lines.add("timing: carver index %.1f s (%d segments), ground grid %.1f s, biome grid %.1f s"
                    .formatted(carverSeconds, index == null ? 0 : index.segments(), gridSeconds, biomeSeconds));
            statistics(grid, lines);
            seaBoundary(grid, lines);
            islands(grid, lines);
            smallWaters(probe, grid, name, atlas, lines);
            biomeShares(biomes, lines);
            biomeWater(biomes, grid, lines);
            List<TerrainAtlasSections.Window> windows = windows(grid, lines);
            String reuse = System.getProperty(WINDOWS_FROM);
            if (reuse != null && !reuse.isBlank()) windows = reused(Path.of(reuse).resolve(name + "-stats.txt"),
                    windows, lines);
            int[] pits = PIT_AREAS.get(name);
            if (pits != null && windows.stream().noneMatch(window -> window.kind().equals("pits"))) {
                int x = Math.floorDiv((pits[0] + pits[2]) / 2 - WINDOW / 2, 16) * 16;
                int z = Math.floorDiv((pits[1] + pits[3]) / 2 - WINDOW / 2, 16) * 16;
                windows.add(new TerrainAtlasSections.Window(windows.size() + 1, "pits", x, z));
                lines.add("window %d pits: x %d..%d z %d..%d (centre of the pit area)".formatted(windows.size(), x,
                        x + WINDOW - 1, z, z + WINDOW - 1));
            }
            //endregion

            //region Images [图]
            write(relief(grid, index, windows), directory.resolve(name + "-relief.png"));
            write(biomeImage(grid, biomes), directory.resolve(name + "-biome.png"));
            write(slopeImage(grid), directory.resolve(name + "-slope.png"));
            write(seafloor(grid), directory.resolve(name + "-seafloor.png"));
            //endregion

            //region Sections [地下]
            if (sections) {
                if (carver != null) WaterwaysRuntime.attach(probe.getRandomState(), carver);
                try {
                    if (carver != null) karstSky(carver, probe, atlas.minY() + atlas.height(), lines);
                    lines.addAll(TerrainAtlasSections.run(helper, probe, carver, name, atlas.minY(), atlas.height(),
                            windows, directory));
                } finally {
                    if (carver != null) WaterwaysRuntime.detach(probe.getRandomState());
                }
            }
            //endregion

            lines.add("region total %.1f s".formatted((System.nanoTime() - started) / 1e9));
            LOGGER.info("terrain atlas {}:\n  {}", name, String.join("\n  ", lines));
            writeText(lines, directory.resolve(name + "-stats.txt"));
        }
        LOGGER.info("terrain atlas: all regions {} s", "%.1f".formatted((System.nanoTime() - total) / 1e9));
        helper.succeed();
    }

    //region Sampling [取样]

    private static RegionProbe overworld(GameTestHelper helper) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        BiomeSource biomes = MultiNoiseBiomeSource.createFromPreset(registries
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
        NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomes,
                registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD));
        return new RegionProbe(helper, generator, Region.MIN_Y, Region.HEIGHT);
    }

    private static Grid sample(RegionProbe probe, WaterwaysCarver carver, double border, Atlas atlas) {
        int step = atlas.step();
        int n = (int) (border / step);
        int origin = (int) (-border / 2);
        GroundHeights heights = new GroundHeights(probe.getRouter(), atlas.minY(), atlas.minY() + atlas.height());
        int[] ground = new int[n * n];
        float[] river = new float[n * n];
        IntStream.range(0, n * n).parallel().forEach(cell -> {
            int x = origin + cell % n * step + step / 2;
            int z = origin + cell / n * step + step / 2;
            ground[cell] = heights.sample(x, z);
            double surface = carver == null ? Double.NaN : carver.getSurface(x, z);
            river[cell] = Double.isFinite(surface) && surface > ground[cell] ? (float) surface : Float.NaN;
        });
        int sea = probe.getSeaLevel();
        byte[] water = new byte[n * n];
        int[] queue = new int[n * n];
        int head = 0;
        int tail = 0;
        for (int cell = 0; cell < n * n; cell++) {
            int x = cell % n;
            int z = cell / n;
            if (ground[cell] >= sea) continue;
            water[cell] = Grid.BASIN;
            if (x == 0 || z == 0 || x == n - 1 || z == n - 1) {
                water[cell] = Grid.OCEAN;
                queue[tail++] = cell;
            }
        }
        while (head < tail) {
            int cell = queue[head++];
            int x = cell % n;
            int z = cell / n;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + d[0];
                int nz = z + d[1];
                if (nx < 0 || nz < 0 || nx >= n || nz >= n) continue;
                int next = nz * n + nx;
                if (water[next] != Grid.BASIN) continue;
                water[next] = Grid.OCEAN;
                queue[tail++] = next;
            }
        }
        for (int cell = 0; cell < n * n; cell++) {
            if (water[cell] == Grid.DRY && !Float.isNaN(river[cell])) water[cell] = Grid.RIVER;
        }
        return new Grid(n, step, origin, sea, atlas.minY(), atlas.minY() + atlas.height(), ground, water);
    }

    private static Biomes biomes(RegionProbe probe, Grid grid) {
        int n = grid.n() / 2;
        int step = grid.step() * 2;
        String[] names = new String[n * n];
        IntStream.range(0, n * n).parallel().forEach(cell -> {
            int gx = cell % n * 2;
            int gz = cell / n * 2;
            int x = grid.origin() + gx * grid.step() + grid.step() / 2;
            int z = grid.origin() + gz * grid.step() + grid.step() / 2;
            int y = Math.max(grid.ground()[gz * grid.n() + gx] - 1, grid.sea() - 1);
            names[cell] = probe.getBiome(x, y, z).unwrapKey().map(key -> key.location().toString()).orElse("?");
        });
        Map<String, Integer> ids = new HashMap<>();
        int[] cells = new int[n * n];
        for (int cell = 0; cell < n * n; cell++) {
            cells[cell] = ids.computeIfAbsent(names[cell], key -> ids.size());
        }
        String[] byId = new String[ids.size()];
        ids.forEach((key, id) -> byId[id] = key);
        long[] counts = new long[byId.length];
        for (int id : cells) counts[id]++;
        return new Biomes(n, step, cells, byId, counts);
    }

    //endregion

    //region Statistics [统计]

    private static void statistics(Grid grid, List<String> lines) {
        int n = grid.n();
        int[] ground = grid.ground();
        long ocean = 0;
        long basin = 0;
        long river = 0;
        for (int cell = 0; cell < n * n; cell++) {
            switch (grid.water()[cell]) {
                case Grid.OCEAN -> ocean++;
                case Grid.BASIN -> basin++;
                case Grid.RIVER -> river++;
                default -> {
                }
            }
        }
        double area = (double) n * n;
        lines.add("water: ocean %.2f%%, inland below sea level %.2f%%, river/lake surface above sea %.2f%%, land %.2f%%"
                .formatted(100 * ocean / area, 100 * basin / area, 100 * river / area,
                        100 * (area - ocean - basin) / area));

        //region Elevation [高程]
        int bands = (grid.top() - grid.minY()) / BAND;
        long[] histogram = new long[bands];
        int[] land = Arrays.stream(ground).filter(h -> h >= grid.sea()).sorted().toArray();
        int[] all = Arrays.stream(ground).sorted().toArray();
        for (int h : ground) histogram[Math.clamp((h - grid.minY()) / BAND, 0, bands - 1)]++;
        long highLand = Arrays.stream(land).filter(h -> h >= HIGH_LAND).count();
        lines.add("land at or above y %d: %.2f%% of land cells".formatted(HIGH_LAND,
                land.length > 0 ? 100.0 * highLand / land.length : 0.0));
        StringBuilder text = new StringBuilder("elevation per 16 blocks (ground y, share of all cells):");
        for (int b = 0; b < bands; b++) {
            if (histogram[b] == 0) continue;
            text.append(" [%d,%d) %.2f%%;".formatted(grid.minY() + b * BAND, grid.minY() + (b + 1) * BAND,
                    100 * histogram[b] / area));
        }
        lines.add(text.toString());
        lines.add("elevation quantiles all " + quantiles(all) + "; land " + quantiles(land) + "; mean land "
                + "%.1f".formatted(Arrays.stream(land).average().orElse(0)));
        //endregion

        //region Profiles [东西、南北剖面]
        int bandCells = PROFILE_BAND / grid.step();
        for (boolean alongX : new boolean[]{true, false}) {
            text = new StringBuilder("mean ground / land share per %d blocks along %s:".formatted(PROFILE_BAND,
                    alongX ? "x" : "z"));
            for (int start = 0; start + bandCells <= n; start += bandCells) {
                long sum = 0;
                long dry = 0;
                for (int a = start; a < start + bandCells; a++) {
                    for (int b = 0; b < n; b++) {
                        int cell = alongX ? b * n + a : a * n + b;
                        sum += ground[cell];
                        if (isLand(grid, cell)) dry++;
                    }
                }
                double cells = (double) bandCells * n;
                text.append(" %d %.0f/%.0f%%;".formatted(grid.origin() + start * grid.step(), sum / cells,
                        100 * dry / cells));
            }
            lines.add(text.toString());
        }
        //endregion

        //region Drops [落差]
        int k16 = Math.max(1, DROP_SPAN / grid.step());
        long[] drops = new long[DROP_BINS.length];
        long pairs = 0;
        long cliffs = 0;
        long landCells = 0;
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int cell = z * n + x;
                if (grid.water()[cell] == Grid.OCEAN || grid.water()[cell] == Grid.BASIN) continue;
                landCells++;
                int worst = 0;
                if (x + k16 < n && isLand(grid, cell + k16)) {
                    int drop = Math.abs(ground[cell + k16] - ground[cell]);
                    drops[bin(drop, DROP_EDGES)]++;
                    pairs++;
                    worst = drop;
                }
                if (z + k16 < n && isLand(grid, cell + k16 * n)) {
                    int drop = Math.abs(ground[cell + k16 * n] - ground[cell]);
                    drops[bin(drop, DROP_EDGES)]++;
                    pairs++;
                    worst = Math.max(worst, drop);
                }
                if (worst >= CLIFF_DROP) cliffs++;
            }
        }
        text = new StringBuilder("drop between land points %d blocks apart (share of pairs):".formatted(k16
                * grid.step()));
        for (int b = 0; b < DROP_BINS.length; b++) {
            text.append(" %s %.2f%%;".formatted(DROP_BINS[b], pairs > 0 ? 100.0 * drops[b] / pairs : 0.0));
        }
        lines.add(text.toString());
        lines.add("cliffs (a %d-block step of >= %d blocks): %.2f%% of land cells".formatted(k16 * grid.step(),
                CLIFF_DROP, landCells > 0 ? 100.0 * cliffs / landCells : 0.0));
        //endregion

        //region Flat [平地]
        int k64 = Math.max(1, FLAT_SPAN / grid.step());
        long tiles = 0;
        long flat = 0;
        long landTiles = 0;
        long landFlat = 0;
        for (int tz = 0; tz + k64 < n; tz += k64) {
            for (int tx = 0; tx + k64 < n; tx += k64) {
                int low = Integer.MAX_VALUE;
                int high = Integer.MIN_VALUE;
                boolean dry = true;
                for (int z = tz; z <= tz + k64; z++) {
                    for (int x = tx; x <= tx + k64; x++) {
                        int cell = z * n + x;
                        low = Math.min(low, ground[cell]);
                        high = Math.max(high, ground[cell]);
                        if (!isLand(grid, cell)) dry = false;
                    }
                }
                tiles++;
                boolean level = high - low <= FLAT_RANGE;
                if (level) flat++;
                if (dry) {
                    landTiles++;
                    if (level) landFlat++;
                }
            }
        }
        lines.add(("flat (%d-block tile spans <= %d blocks): %.2f%% of all tiles, %.2f%% of all-land tiles (%d land "
                + "tiles)").formatted(k64 * grid.step(), FLAT_RANGE, 100.0 * flat / tiles,
                landTiles > 0 ? 100.0 * landFlat / landTiles : 0.0, landTiles));
        //endregion

        //region Ocean [海洋]
        float[] distance = coastDistance(grid);
        long[] depths = new long[DEPTH_BINS.length];
        double[] depthSum = new double[DISTANCE_BINS.length];
        long[] depthCount = new long[DISTANCE_BINS.length];
        List<Float> shelf = new ArrayList<>();
        List<Integer> far = new ArrayList<>();
        long nearSum = 0;
        long nearCount = 0;
        long shallow = 0;
        for (int cell = 0; cell < n * n; cell++) {
            if (grid.water()[cell] != Grid.OCEAN) continue;
            int depth = grid.sea() - ground[cell];
            depths[bin(depth, DEPTH_EDGES)]++;
            int band = bin((int) distance[cell], DISTANCE_EDGES);
            depthSum[band] += depth;
            depthCount[band]++;
            if (Math.abs(depth - SHELF_DEPTH) <= 2) shelf.add(distance[cell]);
            if (distance[cell] < NEAR_SHORE) {
                nearSum += depth;
                nearCount++;
            }
            if (distance[cell] >= FAR_SHORE) far.add(depth);
            if (depth <= 10) shallow++;
        }
        if (ocean > 0) {
            text = new StringBuilder("ocean depth (share of ocean cells):");
            for (int b = 0; b < DEPTH_BINS.length; b++) {
                text.append(" %s %.2f%%;".formatted(DEPTH_BINS[b], 100.0 * depths[b] / ocean));
            }
            lines.add(text.toString());
            text = new StringBuilder("mean ocean depth by distance to land:");
            for (int b = 0; b < DISTANCE_BINS.length; b++) {
                if (depthCount[b] == 0) continue;
                text.append(" %s %.1f (%d cells);".formatted(DISTANCE_BINS[b], depthSum[b] / depthCount[b],
                        depthCount[b]));
            }
            lines.add(text.toString());
            shelf.sort(Float::compare);
            lines.add(("shelf: depth %d +- 2 reached at median %.0f blocks from land (p25 %.0f, p75 %.0f, %d cells); "
                    + "%.1f%% of ocean is <= 10 deep").formatted(SHELF_DEPTH,
                    shelf.isEmpty() ? Double.NaN : shelf.get(shelf.size() / 2),
                    shelf.isEmpty() ? Double.NaN : shelf.get(shelf.size() / 4),
                    shelf.isEmpty() ? Double.NaN : shelf.get(shelf.size() * 3 / 4), shelf.size(),
                    100.0 * shallow / ocean));
            far.sort(Integer::compare);
            lines.add(("shore profile: mean depth %.1f within %d blocks of land (%d cells); depth beyond %d blocks "
                    + "p25 %d p50 %d p75 %d (%d cells)").formatted(
                    nearCount > 0 ? (double) nearSum / nearCount : Double.NaN, NEAR_SHORE, nearCount, FAR_SHORE,
                    far.isEmpty() ? -1 : far.get(far.size() / 4),
                    far.isEmpty() ? -1 : far.get(far.size() / 2), far.isEmpty() ? -1 : far.get(far.size() * 3 / 4),
                    far.size()));
        } else {
            lines.add("ocean: none");
        }
        //endregion

        //region Roughness [粗糙度]
        text = new StringBuilder("roughness (height difference at lag d: rms / std; land pairs | all pairs):");
        double previous = Double.NaN;
        for (int scale : SCALES) {
            int k = scale / grid.step();
            if (k < 1 || k >= n) continue;
            double[] landStats = new double[3];
            double[] allStats = new double[3];
            for (int z = 0; z < n; z++) {
                for (int x = 0; x < n; x++) {
                    int cell = z * n + x;
                    if (x + k < n) accumulate(grid, cell, cell + k, landStats, allStats);
                    if (z + k < n) accumulate(grid, cell, cell + k * n, landStats, allStats);
                }
            }
            double rms = Math.sqrt(landStats[2] / Math.max(1, landStats[0]));
            text.append(" d=%d %.1f / %.1f | %.1f / %.1f;".formatted(scale, rms, std(landStats),
                    Math.sqrt(allStats[2] / Math.max(1, allStats[0])), std(allStats)));
            if (!Double.isNaN(previous)) text.append(" (x%.2f vs d/4)".formatted(rms / previous));
            previous = rms;
        }
        lines.add(text.toString());
        //endregion
    }

    private static void accumulate(Grid grid, int a, int b, double[] land, double[] all) {
        double difference = grid.ground()[b] - grid.ground()[a];
        all[0]++;
        all[1] += difference;
        all[2] += difference * difference;
        if (!isLand(grid, a) || !isLand(grid, b)) return;
        land[0]++;
        land[1] += difference;
        land[2] += difference * difference;
    }

    private static double std(double[] stats) {
        if (stats[0] < 2) return 0;
        double mean = stats[1] / stats[0];
        return Math.sqrt(Math.max(0, stats[2] / stats[0] - mean * mean));
    }

    private static float[] coastDistance(Grid grid) {
        int n = grid.n();
        float[] distance = new float[n * n];
        float far = Float.MAX_VALUE / 4;
        for (int cell = 0; cell < n * n; cell++) distance[cell] = isLand(grid, cell) ? 0 : far;
        float straight = grid.step();
        float diagonal = (float) (grid.step() * Math.sqrt(2));
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int cell = z * n + x;
                float best = distance[cell];
                if (x > 0) best = Math.min(best, distance[cell - 1] + straight);
                if (z > 0) best = Math.min(best, distance[cell - n] + straight);
                if (x > 0 && z > 0) best = Math.min(best, distance[cell - n - 1] + diagonal);
                if (x < n - 1 && z > 0) best = Math.min(best, distance[cell - n + 1] + diagonal);
                distance[cell] = best;
            }
        }
        for (int z = n - 1; z >= 0; z--) {
            for (int x = n - 1; x >= 0; x--) {
                int cell = z * n + x;
                float best = distance[cell];
                if (x < n - 1) best = Math.min(best, distance[cell + 1] + straight);
                if (z < n - 1) best = Math.min(best, distance[cell + n] + straight);
                if (x < n - 1 && z < n - 1) best = Math.min(best, distance[cell + n + 1] + diagonal);
                if (x > 0 && z < n - 1) best = Math.min(best, distance[cell + n - 1] + diagonal);
                distance[cell] = best;
            }
        }
        return distance;
    }

    private static void biomeShares(Biomes biomes, List<String> lines) {
        double area = (double) biomes.n() * biomes.n();
        StringBuilder text = new StringBuilder("biomes (share of area, %d-block cells):".formatted(biomes.step()));
        for (int id : biomes.ranked()) {
            text.append(" %s %.2f%%;".formatted(biomes.names()[id], 100 * biomes.counts()[id] / area));
        }
        lines.add(text.toString());
    }

    private static void biomeWater(Biomes biomes, Grid grid, List<String> lines) {
        long[] wet = new long[biomes.names().length];
        long[] seen = new long[biomes.names().length];
        for (int cell = 0; cell < biomes.cells().length; cell++) {
            int bx = cell % biomes.n() * 2;
            int bz = cell / biomes.n() * 2;
            int id = biomes.cells()[cell];
            for (int dz = 0; dz < 2; dz++) {
                for (int dx = 0; dx < 2; dx++) {
                    seen[id]++;
                    if (grid.water()[(bz + dz) * grid.n() + bx + dx] != Grid.DRY) wet[id]++;
                }
            }
        }
        StringBuilder text = new StringBuilder("water by biome (share of the biome's cells under water):");
        for (int id : biomes.ranked()) {
            text.append(" %s %.1f%%;".formatted(biomes.names()[id], 100.0 * wet[id] / Math.max(1, seen[id])));
        }
        lines.add(text.toString());
    }

    private static String quantiles(int[] sorted) {
        if (sorted.length == 0) return "-";
        StringBuilder text = new StringBuilder();
        for (double q : QUANTILES) {
            text.append(" p%d %d".formatted(Math.round(q * 100), sorted[(int) Math.min(sorted.length - 1,
                    q * sorted.length)]));
        }
        return text.toString().trim();
    }

    private static int bin(int value, int[] edges) {
        int bin = 0;
        while (bin < edges.length && value >= edges[bin]) bin++;
        return bin;
    }

    private static boolean isLand(Grid grid, int cell) {
        return grid.water()[cell] == Grid.DRY || grid.water()[cell] == Grid.RIVER;
    }

    //endregion

    private static void seaBoundary(Grid grid, List<String> lines) {
        int n = grid.n();
        int third = n / 3;
        StringBuilder text = new StringBuilder("water surface share by x third (west / middle / east):");
        long totalWet = 0;
        for (int part = 0; part < 3; part++) {
            long wet = 0;
            for (int z = 0; z < n; z++) {
                for (int x = part * third; x < (part == 2 ? n : (part + 1) * third); x++) {
                    if (grid.water()[z * n + x] != Grid.DRY) wet++;
                }
            }
            totalWet += wet;
            text.append(" %.1f%%".formatted(100.0 * wet / ((double) n * ((part == 2 ? n : (part + 1) * third)
                    - part * third))));
        }
        text.append("; all %.1f%%".formatted(100.0 * totalWet / ((double) n * n)));
        lines.add(text.toString());
        long[] depths = new long[DEPTH_BINS.length];
        long ocean = 0;
        for (int z = 0; z < n; z++) {
            for (int x = 2 * third; x < n; x++) {
                int cell = z * n + x;
                if (grid.water()[cell] != Grid.OCEAN) continue;
                depths[bin(grid.sea() - grid.ground()[cell], DEPTH_EDGES)]++;
                ocean++;
            }
        }
        if (ocean < (long) n * n / 20) return;
        text = new StringBuilder("east third ocean depth:");
        for (int b = 0; b < DEPTH_BINS.length; b++) {
            text.append(" %s %.1f%%;".formatted(DEPTH_BINS[b], 100.0 * depths[b] / ocean));
        }
        lines.add(text.toString());
        int span = BOUNDARY_BAND / grid.step();
        List<Double> bands = new ArrayList<>();
        text = new StringBuilder(("deep-sea boundary (east edge of the last %d-block run that is mostly shallower than"
                + " %d) per %d blocks of z:").formatted(BOUNDARY_BAND, DEEP_SEA, BOUNDARY_BAND));
        for (int start = 0; start + span <= n; start += span) {
            List<Integer> rows = new ArrayList<>();
            for (int z = start; z < start + span; z++) {
                int shallow = 0;
                int edge = 0;
                for (int x = 0; x < n; x++) {
                    int cell = z * n + x;
                    boolean deep = grid.water()[cell] == Grid.OCEAN && grid.sea() - grid.ground()[cell] >= DEEP_SEA;
                    if (!deep) shallow++;
                    if (x >= span) {
                        int old = z * n + x - span;
                        boolean oldDeep = grid.water()[old] == Grid.OCEAN
                                && grid.sea() - grid.ground()[old] >= DEEP_SEA;
                        if (!oldDeep) shallow--;
                    }
                    if (x + 1 >= span && shallow * 2 > span) edge = x + 1;
                }
                rows.add(grid.origin() + edge * grid.step());
            }
            rows.sort(Integer::compare);
            double median = rows.get(rows.size() / 2);
            bands.add(median);
            text.append(" %d:%.0f".formatted(grid.origin() + start * grid.step(), median));
        }
        double mean = bands.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double std = Math.sqrt(bands.stream().mapToDouble(value -> (value - mean) * (value - mean)).average()
                .orElse(0));
        lines.add(text.append("; mean %.0f, std %.0f".formatted(mean, std)).toString());
    }

    private static void islands(Grid grid, List<String> lines) {
        int n = grid.n();
        int[] label = new int[n * n];
        long[] bins = new long[ISLAND_BINS.length];
        long[] eastBins = new long[ISLAND_BINS.length];
        int eastLarge = 0;
        int count = 0;
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        long cellArea = (long) grid.step() * grid.step();
        for (int start = 0; start < n * n; start++) {
            if (!isLand(grid, start) || label[start] != 0) continue;
            count++;
            long size = 0;
            long sumX = 0;
            label[start] = count;
            queue.enqueue(start);
            while (!queue.isEmpty()) {
                int cell = queue.dequeueInt();
                size++;
                sumX += cell % n;
                int x = cell % n;
                int z = cell / n;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = x + d[0];
                    int nz = z + d[1];
                    if (nx < 0 || nz < 0 || nx >= n || nz >= n) continue;
                    int next = nz * n + nx;
                    if (!isLand(grid, next) || label[next] != 0) continue;
                    label[next] = count;
                    queue.enqueue(next);
                }
            }
            long area = size * cellArea;
            int b = 0;
            while (b < ISLAND_EDGES.length && area >= ISLAND_EDGES[b]) b++;
            bins[b]++;
            if (sumX / size >= 2L * n / 3) {
                eastBins[b]++;
                if (area >= ISLAND_AREA) eastLarge++;
            }
        }
        StringBuilder text = new StringBuilder("land masses (4-connected on the grid, blocks2): %d in all;".formatted(
                count));
        for (int b = 0; b < ISLAND_BINS.length; b++) text.append(" %s %d;".formatted(ISLAND_BINS[b], bins[b]));
        text.append(" east third:");
        for (int b = 0; b < ISLAND_BINS.length; b++) text.append(" %s %d;".formatted(ISLAND_BINS[b], eastBins[b]));
        lines.add(text.append(" east third islands >= %d blocks2: %d".formatted(ISLAND_AREA, eastLarge)).toString());
    }

    private static BufferedImage seafloor(Grid grid) {
        int n = grid.n();
        int rows = PROFILE_ROWS.length;
        int panel = (PROFILE_TOP - grid.minY()) / 2;
        BufferedImage image = new BufferedImage(n, rows * (panel + 20), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        for (int r = 0; r < rows; r++) {
            int z = Math.clamp((PROFILE_ROWS[r] - grid.origin()) / grid.step(), 0, n - 1);
            int top = r * (panel + 20) + 16;
            int seaY = top + (PROFILE_TOP - grid.sea()) / 2;
            for (int x = 0; x < n; x++) {
                int h = grid.ground()[z * n + x];
                int groundY = top + Math.max(0, PROFILE_TOP - h) / 2;
                graphics.setColor(new Color(60, 120, 220));
                if (groundY > seaY) graphics.drawLine(x, seaY, x, groundY);
                graphics.setColor(h >= grid.sea() ? new Color(90, 140, 60) : new Color(120, 110, 90));
                graphics.drawLine(x, groundY, x, top + panel);
            }
            graphics.setColor(Color.RED);
            graphics.drawLine(0, seaY, n, seaY);
            graphics.setColor(Color.BLACK);
            graphics.drawString("seafloor along z %d (x %d..%d); 1 px = %d blocks across, 2 blocks up; lines every 16 "
                    .formatted(PROFILE_ROWS[r], grid.origin(), grid.origin() + n * grid.step(), grid.step())
                    + "below sea level", 2, top - 4);
            graphics.setColor(new Color(0, 0, 0, 60));
            for (int depth = 16; depth <= 64; depth += 16) {
                int y = seaY + depth / 2;
                graphics.drawLine(0, y, n, y);
            }
        }
        graphics.dispose();
        return image;
    }

    private static void smallWaters(RegionProbe probe, Grid grid, String name, Atlas atlas, List<String> lines) {
        GroundHeights heights = new GroundHeights(probe.getRouter(), atlas.minY(), atlas.minY() + atlas.height());
        int border = grid.n() * grid.step();
        int gap = (border - 2 * WINDOW_MARGIN - FINE_TILE) / (FINE_TILES - 1);
        long[] sum = new long[3];
        double area = 0;
        for (int i = 0; i < FINE_TILES * FINE_TILES; i++) {
            int x = grid.origin() + WINDOW_MARGIN + i % FINE_TILES * gap;
            int z = grid.origin() + WINDOW_MARGIN + i / FINE_TILES * gap;
            long[] counts = smallBodies(heights, x, z, x + FINE_TILE, z + FINE_TILE, grid.sea());
            for (int k = 0; k < 3; k++) sum[k] += counts[k];
            area += FINE_TILE * (double) FINE_TILE / 1e6;
        }
        lines.add(("isolated below-sea bodies (step %d, %d tiles of %d, ground < sea): %.1f / km2 under %d blocks2, "
                + "%.1f / km2 in all, below-sea share %.2f%%").formatted(FINE_STEP, FINE_TILES * FINE_TILES,
                FINE_TILE, sum[0] / area, SMALL_WATER, sum[1] / area, 100.0 * sum[2] * FINE_STEP * FINE_STEP
                        / (area * 1e6)));
        int[] pits = PIT_AREAS.get(name);
        if (pits != null) {
            long[] counts = smallBodies(heights, pits[0], pits[1], pits[2], pits[3], grid.sea());
            double pitArea = (pits[2] - pits[0]) * (double) (pits[3] - pits[1]) / 1e6;
            lines.add(("pit area x %d..%d z %d..%d: %.1f / km2 under %d blocks2, %.1f / km2 in all, below-sea "
                    + "share %.2f%%").formatted(pits[0], pits[2], pits[1], pits[3], counts[0] / pitArea, SMALL_WATER,
                    counts[1] / pitArea, 100.0 * counts[2] * FINE_STEP * FINE_STEP / (pitArea * 1e6)));
        }
        int n = grid.n();
        int[] label = new int[n * n];
        long big = 0;
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int start = 0; start < n * n; start++) {
            if (grid.water()[start] != Grid.BASIN || label[start] != 0) continue;
            List<Integer> body = new ArrayList<>();
            label[start] = 1;
            queue.enqueue(start);
            while (!queue.isEmpty()) {
                int cell = queue.dequeueInt();
                body.add(cell);
                int x = cell % n;
                int z = cell / n;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = x + d[0];
                    int nz = z + d[1];
                    if (nx < 0 || nz < 0 || nx >= n || nz >= n) continue;
                    int next = nz * n + nx;
                    if (grid.water()[next] != Grid.BASIN || label[next] != 0) continue;
                    label[next] = 1;
                    queue.enqueue(next);
                }
            }
            if (body.size() >= BIG_BODY_CELLS) big += body.size();
        }
        lines.add("inland below-sea water in bodies of >= %d cells (%d blocks2): %.2f%% of area".formatted(
                BIG_BODY_CELLS, BIG_BODY_CELLS * grid.step() * grid.step(), 100.0 * big / ((double) n * n)));
    }

    private static long[] smallBodies(GroundHeights heights, int minX, int minZ, int maxX, int maxZ, int sea) {
        int w = (maxX - minX) / FINE_STEP;
        int h = (maxZ - minZ) / FINE_STEP;
        boolean[] wet = new boolean[w * h];
        IntStream.range(0, w * h).parallel().forEach(cell -> wet[cell] = heights.sample(minX + cell % w * FINE_STEP,
                minZ + cell / w * FINE_STEP) < sea);
        return bodies(wet, w, h, FINE_STEP * FINE_STEP);
    }

    static long[] bodies(boolean[] wet, int w, int h, int cellArea) {
        boolean[] seen = new boolean[w * h];
        long small = 0;
        long all = 0;
        long cells = 0;
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int start = 0; start < w * h; start++) {
            if (!wet[start]) continue;
            cells++;
            if (seen[start]) continue;
            int size = 0;
            boolean edge = false;
            seen[start] = true;
            queue.enqueue(start);
            while (!queue.isEmpty()) {
                int cell = queue.dequeueInt();
                size++;
                int x = cell % w;
                int z = cell / w;
                if (x == 0 || z == 0 || x == w - 1 || z == h - 1) edge = true;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = x + d[0];
                    int nz = z + d[1];
                    if (nx < 0 || nz < 0 || nx >= w || nz >= h) continue;
                    int next = nz * w + nx;
                    if (!wet[next] || seen[next]) continue;
                    seen[next] = true;
                    queue.enqueue(next);
                }
            }
            if (edge) continue;
            all++;
            if (size * cellArea < SMALL_WATER) small++;
        }
        return new long[]{small, all, cells};
    }

    //region Windows [窗口]

    private static List<TerrainAtlasSections.Window> windows(Grid grid, List<String> lines) {
        int n = grid.n();
        int span = WINDOW / grid.step();
        int stride = WINDOW_STRIDE / grid.step();
        int margin = WINDOW_MARGIN / grid.step();
        WindowScore mountain = null;
        WindowScore flat = null;
        WindowScore coast = null;
        for (int wz = margin; wz + span <= n - margin; wz += stride) {
            for (int wx = margin; wx + span <= n - margin; wx += stride) {
                long dry = 0;
                long sum = 0;
                long squares = 0;
                long shore = 0;
                for (int z = wz; z < wz + span; z++) {
                    for (int x = wx; x < wx + span; x++) {
                        int cell = z * n + x;
                        int h = grid.ground()[cell];
                        sum += h;
                        squares += (long) h * h;
                        boolean land = isLand(grid, cell);
                        if (land) dry++;
                        if (x + 1 < wx + span && land != isLand(grid, cell + 1)) shore++;
                        if (z + 1 < wz + span && land != isLand(grid, cell + n)) shore++;
                    }
                }
                double cells = (double) span * span;
                double mean = sum / cells;
                double std = Math.sqrt(Math.max(0, squares / cells - mean * mean));
                double landShare = dry / cells;
                WindowScore score = new WindowScore(wx, wz, landShare, mean, std, shore);
                if (landShare >= 0.95 && (mountain == null || mean > mountain.mean())) mountain = score;
                if (landShare >= 0.98 && mean > grid.sea() + 2 && (flat == null || std < flat.std())) flat = score;
                if (coast == null || betterCoast(score, coast)) coast = score;
            }
        }
        List<TerrainAtlasSections.Window> windows = new ArrayList<>();
        for (Map.Entry<String, WindowScore> entry : List.of(Map.entry("mountain", mountain), Map.entry("flat", flat),
                Map.entry("coast", coast))) {
            if (entry.getValue() == null) continue;
            WindowScore score = entry.getValue();
            int x = Math.floorDiv(grid.origin() + score.x() * grid.step(), 16) * 16;
            int z = Math.floorDiv(grid.origin() + score.z() * grid.step(), 16) * 16;
            windows.add(new TerrainAtlasSections.Window(windows.size() + 1, entry.getKey(), x, z));
            lines.add("window %d %s: x %d..%d z %d..%d, land %.0f%%, mean ground %.1f, std %.1f, shore edges %d"
                    .formatted(windows.size(), entry.getKey(), x, x + WINDOW - 1, z, z + WINDOW - 1,
                            100 * score.land(), score.mean(), score.std(), score.shore()));
        }
        return windows;
    }

    private static List<TerrainAtlasSections.Window> reused(Path file, List<TerrainAtlasSections.Window> picked,
            List<String> lines) {
        if (!Files.exists(file)) return picked;
        List<TerrainAtlasSections.Window> windows = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                Matcher matcher = WINDOW_LINE.matcher(line);
                if (!matcher.find()) continue;
                windows.add(new TerrainAtlasSections.Window(Integer.parseInt(matcher.group(1)), matcher.group(2),
                        Integer.parseInt(matcher.group(3)), Integer.parseInt(matcher.group(4))));
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot read " + file, exception);
        }
        lines.add("sections reuse the windows of " + file + ": " + windows);
        return windows.isEmpty() ? picked : windows;
    }

    private static boolean betterCoast(WindowScore candidate, WindowScore best) {
        boolean inside = Math.abs(candidate.land() - 0.5) <= 0.2;
        boolean bestInside = Math.abs(best.land() - 0.5) <= 0.2;
        if (inside != bestInside) return inside;
        if (inside) return candidate.shore() > best.shore();
        return Math.abs(candidate.land() - 0.5) < Math.abs(best.land() - 0.5);
    }

    //endregion

    //region Images [图]

    private static BufferedImage relief(Grid grid, WaterwaysIndex index, List<TerrainAtlasSections.Window> windows) {
        int n = grid.n();
        int[] ground = grid.ground();
        BufferedImage image = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int cell = z * n + x;
                int h = ground[cell];
                int rgb;
                switch (grid.water()[cell]) {
                    case Grid.OCEAN -> {
                        double t = Math.clamp((grid.sea() - h) / 64.0, 0, 1);
                        rgb = rgb(110 - 85 * t, 170 - 120 * t, 230 - 110 * t, 1);
                    }
                    case Grid.BASIN -> rgb = rgb(60, 175, 175, 1);
                    case Grid.RIVER -> rgb = rgb(40, 100, 230, 1);
                    default -> {
                        int band = Math.floorDiv(h - grid.sea(), BAND) * BAND + BAND / 2;
                        double shade = hillshade(grid, x, z);
                        rgb = hypsometric(band, shade);
                        boolean contour = false;
                        if (x + 1 < n && Math.floorDiv(ground[cell + 1], CONTOUR) != Math.floorDiv(h, CONTOUR)) {
                            contour = true;
                        }
                        if (z + 1 < n && Math.floorDiv(ground[cell + n], CONTOUR) != Math.floorDiv(h, CONTOUR)) {
                            contour = true;
                        }
                        if (contour) rgb = darken(rgb, 0.7);
                    }
                }
                image.setRGB(x, z, rgb);
            }
        }
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(new Color(30, 90, 230));
        double scale = 1.0 / grid.step();
        for (int s = 0; index != null && s < index.segments(); s++) {
            double width = (index.width0(s) + index.width1(s)) / 2.0;
            graphics.setStroke(new BasicStroke((float) Math.max(0.8, width * scale)));
            double origin = grid.origin();
            graphics.draw(new Line2D.Double((index.x0(s) - origin) * scale, (index.z0(s) - origin) * scale,
                    (index.x1(s) - origin) * scale, (index.z1(s) - origin) * scale));
        }
        overlay(graphics, grid, windows);
        graphics.dispose();
        return image;
    }

    private static double hillshade(Grid grid, int x, int z) {
        int n = grid.n();
        int[] ground = grid.ground();
        int left = ground[z * n + Math.max(0, x - 1)];
        int right = ground[z * n + Math.min(n - 1, x + 1)];
        int up = ground[Math.max(0, z - 1) * n + x];
        int down = ground[Math.min(n - 1, z + 1) * n + x];
        double dx = (right - left) / (2.0 * grid.step());
        double dz = (down - up) / (2.0 * grid.step());
        double length = Math.sqrt(dx * dx + dz * dz + 1);
        double light = (dx * 0.6 + dz * 0.6 + 1.0) / length / Math.sqrt(1.72);
        return Math.clamp(1.15 - (1 - light) * 2.2, 0.35, 1.2);
    }

    private static int hypsometric(int above, double shade) {
        double[][] stops = {{0, 72, 128, 64}, {24, 118, 162, 82}, {48, 172, 188, 106}, {80, 206, 186, 120},
                {120, 178, 140, 96}, {170, 150, 130, 118}, {230, 236, 236, 236}};
        double[] low = stops[0];
        double[] high = stops[stops.length - 1];
        for (int i = 0; i + 1 < stops.length; i++) {
            if (above >= stops[i][0] && above <= stops[i + 1][0]) {
                low = stops[i];
                high = stops[i + 1];
                break;
            }
        }
        if (above > stops[stops.length - 1][0]) low = high;
        double t = high[0] == low[0] ? 0 : (above - low[0]) / (high[0] - low[0]);
        return rgb(low[1] + (high[1] - low[1]) * t, low[2] + (high[2] - low[2]) * t, low[3] + (high[3] - low[3]) * t,
                shade);
    }

    private static void overlay(Graphics2D graphics, Grid grid, List<TerrainAtlasSections.Window> windows) {
        int n = grid.n();
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        graphics.setStroke(new BasicStroke(1));
        for (int coordinate = Math.floorDiv(grid.origin(), GRID_LINE) * GRID_LINE;
                coordinate <= grid.origin() + n * grid.step(); coordinate += GRID_LINE) {
            int pixel = (coordinate - grid.origin()) / grid.step();
            if (pixel < 0 || pixel >= n) continue;
            graphics.setColor(new Color(0, 0, 0, 70));
            graphics.drawLine(pixel, 0, pixel, n);
            graphics.drawLine(0, pixel, n, pixel);
            graphics.setColor(Color.BLACK);
            graphics.drawString(Integer.toString(coordinate), pixel + 2, 12);
            graphics.drawString(Integer.toString(coordinate), 2, pixel - 2);
        }
        graphics.setStroke(new BasicStroke(2));
        for (TerrainAtlasSections.Window window : windows) {
            int px = (window.x() - grid.origin()) / grid.step();
            int pz = (window.z() - grid.origin()) / grid.step();
            int side = WINDOW / grid.step();
            graphics.setColor(Color.MAGENTA);
            graphics.drawRect(px, pz, side, side);
            graphics.drawString(window.number() + " " + window.kind(), px + 2, pz - 3);
        }
    }

    private static BufferedImage biomeImage(Grid grid, Biomes biomes) {
        int n = biomes.n();
        int pixel = 2;
        int rows = Math.min(LEGEND_ROWS, biomes.names().length);
        BufferedImage image = new BufferedImage(n * pixel + LEGEND, Math.max(n * pixel, rows * 18 + 30),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        int[] colors = new int[biomes.names().length];
        List<Integer> ranked = biomes.ranked();
        for (int rank = 0; rank < ranked.size(); rank++) {
            int id = ranked.get(rank);
            colors[id] = rank < PALETTE.length ? PALETTE[rank] : biomeColor(biomes.names()[id]);
        }
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int rgb = colors[biomes.cells()[z * n + x]];
                for (int p = 0; p < pixel * pixel; p++) image.setRGB(x * pixel + p % pixel, z * pixel + p / pixel, rgb);
            }
        }
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        graphics.setColor(Color.BLACK);
        graphics.drawString("biome (share of area) - %d blocks per cell".formatted(biomes.step()), n * pixel + 10, 16);
        double area = (double) n * n;
        int row = 0;
        for (int id : biomes.ranked()) {
            if (row >= rows) break;
            int y = 30 + row * 18;
            graphics.setColor(new Color(colors[id]));
            graphics.fillRect(n * pixel + 10, y, 14, 14);
            graphics.setColor(Color.BLACK);
            graphics.drawRect(n * pixel + 10, y, 14, 14);
            graphics.drawString("%s %.1f%%".formatted(biomes.names()[id], 100 * biomes.counts()[id] / area),
                    n * pixel + 30, y + 12);
            row++;
        }
        graphics.dispose();
        return image;
    }

    private static int biomeColor(String name) {
        int hash = name.hashCode() * 0x9E3779B1;
        float hue = ((hash >>> 8) & 0xFFFF) / 65536f;
        float saturation = 0.45f + ((hash >>> 4) & 0xF) / 40f;
        float brightness = 0.65f + (hash & 0xF) / 50f;
        if (name.contains("ocean") || name.contains("sea")) {
            hue = 0.55f + hue * 0.1f;
        } else if (name.contains("river") || name.contains("lake")) {
            hue = 0.5f + hue * 0.05f;
            brightness = 0.95f;
        }
        return Color.HSBtoRGB(hue, Math.min(saturation, 0.85f), Math.min(brightness, 0.95f));
    }

    private static BufferedImage slopeImage(Grid grid) {
        int n = grid.n();
        int[] ground = grid.ground();
        BufferedImage image = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int cell = z * n + x;
                if (grid.water()[cell] == Grid.OCEAN || grid.water()[cell] == Grid.BASIN) {
                    image.setRGB(x, z, 0x6E8CA8);
                    continue;
                }
                int left = ground[z * n + Math.max(0, x - 1)];
                int right = ground[z * n + Math.min(n - 1, x + 1)];
                int up = ground[Math.max(0, z - 1) * n + x];
                int down = ground[Math.min(n - 1, z + 1) * n + x];
                double slope = Math.hypot(right - left, down - up) / (2.0 * grid.step());
                image.setRGB(x, z, SLOPE_COLORS[bin(slope, SLOPE_EDGES)]);
            }
        }
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        String[] labels = {"<0.05", "0.05-0.15", "0.15-0.3", "0.3-0.6", "0.6-1", "1-2", ">=2 rise/run"};
        for (int i = 0; i < labels.length; i++) {
            graphics.setColor(new Color(SLOPE_COLORS[i]));
            graphics.fillRect(6, n - 20 - (labels.length - i) * 15, 12, 12);
            graphics.setColor(Color.BLACK);
            graphics.drawRect(6, n - 20 - (labels.length - i) * 15, 12, 12);
            graphics.drawString(labels[i], 22, n - 10 - (labels.length - i) * 15);
        }
        graphics.dispose();
        return image;
    }

    private static int bin(double value, double[] edges) {
        int bin = 0;
        while (bin < edges.length && value >= edges[bin]) bin++;
        return bin;
    }

    private static int rgb(double red, double green, double blue, double shade) {
        return new Color((int) Math.clamp(red * shade, 0, 255), (int) Math.clamp(green * shade, 0, 255),
                (int) Math.clamp(blue * shade, 0, 255)).getRGB();
    }

    private static int darken(int rgb, double factor) {
        return rgb((rgb >> 16 & 0xFF), (rgb >> 8 & 0xFF), (rgb & 0xFF), factor);
    }

    static void write(BufferedImage image, Path file) {
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot write " + file, exception);
        }
    }

    private static void writeText(List<String> lines, Path file) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot write " + file, exception);
        }
    }

    //endregion

    private record Atlas(ResourceKey<LevelStem> stem, int minY, int height, int step) {

        private String name() {
            return stem == null ? OVERWORLD : stem.location().getPath();
        }
    }

    private record Grid(int n, int step, int origin, int sea, int minY, int top, int[] ground, byte[] water) {

        private static final byte DRY = 0;
        private static final byte OCEAN = 1;
        private static final byte BASIN = 2;
        private static final byte RIVER = 3;
    }

    private record Biomes(int n, int step, int[] cells, String[] names, long[] counts) {

        private List<Integer> ranked() {
            List<Integer> ids = new ArrayList<>(IntStream.range(0, names.length).boxed().toList());
            ids.sort(Comparator.<Integer>comparingLong(id -> counts[id]).reversed());
            return ids;
        }
    }

    private record WindowScore(int x, int z, double land, double mean, double std, long shore) {}

    private static void karst(WaterwaysCarver carver, Path file, List<String> lines) {
        long started = System.nanoTime();
        KarstNetwork karst = carver.getKarst();
        double seconds = (System.nanoTime() - started) / 1e9;
        if (karst.segments() == 0) return;
        double length = 0;
        double wet = 0;
        StringBuilder rows = new StringBuilder("x0 y0 z0 x1 y1 z1 radius level%n".formatted());
        for (int s = 0; s < karst.segments(); s++) {
            double piece = Math.sqrt(Math.pow(karst.x1(s) - karst.x0(s), 2) + Math.pow(karst.y1(s) - karst.y0(s), 2)
                    + Math.pow(karst.z1(s) - karst.z0(s), 2));
            length += piece;
            if (!Float.isNaN(karst.level(s)) && Math.min(karst.y0(s), karst.y1(s)) < karst.level(s)) wet += piece;
            rows.append("%.1f %.1f %.1f %.1f %.1f %.1f %.1f %.1f%n".formatted(karst.x0(s), karst.y0(s),
                    karst.z0(s), karst.x1(s), karst.y1(s), karst.z1(s), karst.radius(s), karst.level(s)));
        }
        lines.add("karst: %d segments, %.0f blocks of tubes, %.0f of them under water, built in %.2f s".formatted(
                karst.segments(), length, wet, seconds));
        try {
            Files.writeString(file, rows);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    // Whether each karst mouth reaches open sky through the carved terrain: a sinkhole when its shaft column is air from
    // the shaft bottom up to the build limit, a spring when a point just above the water on its last segment is air
    // with only air above it.
    private static void karstSky(WaterwaysCarver carver, RegionProbe probe, int top, List<String> lines) {
        KarstNetwork karst = carver.getKarst();
        if (karst.mouths() == 0) return;
        DensityFunction terrain = probe.getRouter().finalDensity();
        int[] open = new int[2];
        int[] total = new int[2];
        StringBuilder where = new StringBuilder();
        for (int m = 0; m < karst.mouths(); m++) {
            float[] mouth = karst.mouth(m);
            int type = (int) mouth[0];
            total[type]++;
            boolean sky = false;
            if (type == 0) {
                sky = isOpen(terrain, Math.round(mouth[4]), Math.round(mouth[2]) + 2, Math.round(mouth[6]), top);
            } else {
                for (int step = 0; step <= 6 && !sky; step++) {
                    double t = step / 6.0;
                    int x = (int) Math.round(mouth[1] + (mouth[4] - mouth[1]) * t);
                    int z = (int) Math.round(mouth[3] + (mouth[6] - mouth[3]) * t);
                    sky = isOpen(terrain, x, Math.round(mouth[2]) + 1, z, top);
                }
            }
            if (sky) open[type]++;
            where.append(" %s(%.0f %.0f %.0f)%s".formatted(type == 0 ? "sink" : "spring", mouth[4], mouth[5],
                    mouth[6], sky ? "+" : "-"));
        }
        lines.add("karst mouths open to the sky: sinkholes %d of %d, springs %d of %d;%s".formatted(open[0], total[0],
                open[1], total[1], where));
    }

    private static boolean isOpen(DensityFunction terrain, int x, int from, int z, int top) {
        for (int y = from; y < top; y++) {
            if (terrain.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0) return false;
        }
        return true;
    }
}
