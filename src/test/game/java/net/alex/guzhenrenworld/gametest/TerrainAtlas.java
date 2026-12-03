package net.alex.guzhenrenworld.gametest;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.JsonOps;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.GuzhenrenBlocks;
import net.alex.guzhenrenworld.dimension.blissfulland.GroundHeights;
import net.alex.guzhenrenworld.feature.SpiritSpring;
import net.alex.guzhenrenworld.feature.SpiritSpringGround;
import net.alex.guzhenrenworld.feature.WildGrass;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.locale.Language;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;

/**
 * 地形图集（按需开启）：六个地表维度各出一张群系图 + 地势图，四域与福地另出一张真实生成区块的俯视普查图。
 * <ul>
 *   <li>开关：JVM 参数 {@code -Dguworld.atlas=<输出目录>}；不设则不生成测试。{@code -Dguworld.atlas.census=<区块边长>}
 *       （默认 0 不普查），{@code -Dguworld.atlas.censusOf=<域,域>} 只普查点名的域。</li>
 *   <li>图集（{@code <域>-atlas.png}）：种子 12345，{@value #SIDE}×{@value #SIDE} 列铺满疆域（无界的域取原点
 *       ±{@value #HALF} 格），地面高度用 {@link GroundHeights}、群系取地面那格；左图按群系上色、右图按高度上色，都叠山体
 *       阴影；图例列占比最高的群系与其是否在野生知心草、元泉的生成标签里。</li>
 *   <li>试参（{@code -Dguworld.atlas.variants=<域>:<项>,<项>;...}，出 {@code <域>-v<序号>-atlas.png}）：在该域现值上临时改
 *       旋钮再出图，不动代码与数据；项写作 {@code 键=值}（旋钮或噪声偏移，该键原有的渐变随之去掉）、
 *       {@code 键@x=西..东}、{@code 键@z=北..南}（渐变）、{@code 键~缩放}（噪声缩放）、{@code 键*倍率}（噪声倍率）；
 *       群系名单仍是数据包里的。</li>
 *   <li>局部（{@code -Dguworld.atlas.zoom=<域>:<x>,<z>[,<间距>];...}，出 {@code <域>-z<序号>-atlas.png}）：以该点为中心按
 *       间距（默认 1 格）取同样大小的一幅，看单列现象（洞口、断崖）用。</li>
 *   <li>普查（{@code <域>-census.png}）：在陆地最多、不积雪的群系优先、离原点最近的一块上
 *       （{@value #WINDOWS}×{@value #WINDOWS} 个候选）把区块生成到完整状态，按地图色画俯视图，标出野生知心草、野生蓝度草、
 *       元泉，以及每个区块按元泉找点规则（{@link SpiritSpringGround}，原点列 + 32 次重试）能否落下泉眼（最外一圈区块
 *       不算：找点要读窗口外的高度图）；数字记进 {@code check.log}。GameTest 服务端只有超平坦主世界，普查的维度是
 *       现建的（不进服务端的维度表、不存盘），世界种子随服务端；中州取离原点 {@value #CENTRAL_OFFSET} 格外的一块，避开超平坦
 *       主世界存过盘的区块。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class TerrainAtlas {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.atlas";
    private static final String CENSUS = "guworld.atlas.census";
    private static final String VARIANTS = "guworld.atlas.variants";
    private static final String ZOOMS = "guworld.atlas.zoom";
    private static final String CENSUS_OF = "guworld.atlas.censusOf";
    private static final long SEED = 12345L;
    private static final int SIDE = 256;
    private static final int HALF = 4096;
    private static final int SEA_LEVEL = 63;
    private static final int SCALE = 3;
    private static final int PANEL = SIDE * SCALE;
    private static final int LEGEND = 470;
    private static final int HEADER = 44;
    private static final int LEGEND_ROWS = 16;
    private static final int ANCHOR_ATTEMPTS = 32;
    private static final int ANCHOR_REACH = 9;
    private static final int WINDOWS = 8;
    private static final float MILD = 0.15f;
    private static final int CENTRAL_OFFSET = 12288;
    private static final Font FONT = new Font("Microsoft YaHei", Font.PLAIN, 15);
    private static final Font TITLE = new Font("Microsoft YaHei", Font.BOLD, 18);
    private static final String[][] PALETTE = {
            {"cave/", "8a5fbf"}, {"_caves", "7a5a9a"}, {"deep_dark", "2b1f3f"},
            {"deep_warm", "1d6b8f"}, {"deep_", "1b4a86"}, {"warm_ocean", "35b5c5"}, {"lukewarm", "3498c8"},
            {"frozen_ocean", "a5c8ea"}, {"cold_ocean", "2d68a8"}, {"ocean", "2e78c8"},
            {"frozen_river", "b8d6f2"}, {"river", "58a8e8"}, {"beach", "e6d898"}, {"shore", "8f8f8f"},
            {"volcanic_crater", "7a3a28"}, {"volcanic", "5a2a22"}, {"basalt", "3c3c44"}, {"white_cliffs", "e8e8e0"},
            {"ice_spikes", "d8f0ff"}, {"glacial", "c0e4f8"}, {"frozen", "e4f0f8"}, {"snowy_shield", "d0dcd8"},
            {"snowy_taiga", "c4d8d0"}, {"snowy", "eef4f8"}, {"wintry_forest", "b8d0c8"}, {"wintry", "d4e4ec"},
            {"ice_marsh", "a8c8c8"}, {"sakura", "f2a8c8"}, {"cherry", "f4b4d0"}, {"orchid", "c88ad0"},
            {"bamboo", "6fc23a"}, {"jungle_mountains", "3a8a48"}, {"jungle", "2f9e2a"}, {"tropical", "38a838"},
            {"rainforest", "2a8a3a"}, {"cloud_forest", "4a9a6a"}, {"mirage", "60d0a0"},
            {"oasis", "8ac850"}, {"ancient_sands", "e0b060"}, {"desert_canyon", "c87838"},
            {"desert_spires", "d89850"}, {"gravel_desert", "b0a898"}, {"lush_desert", "c8c060"},
            {"sandstone", "d8b878"}, {"desert", "e8d080"}, {"white_mesa", "e8e0d0"}, {"bryce", "d06038"},
            {"eroded_badlands", "c85a28"}, {"wooded_badlands", "a86838"}, {"badlands", "d87030"},
            {"arid", "c0a060"}, {"hot_shrubland", "b8a850"}, {"brushland", "a8a858"}, {"savanna", "b8b040"},
            {"siberian", "3a6a5a"}, {"birch_taiga", "7aa87a"}, {"taiga", "3f7558"}, {"shield", "6a8a68"},
            {"steppe", "c8cc78"}, {"cold_shrubland", "a8b088"}, {"haze_mountain", "7aa0a0"}, {"rocky", "8a8478"},
            {"emerald_peaks", "4ab08a"}, {"painted", "c89a6a"}, {"granite", "a09088"},
            {"alpine_highlands", "9ab87a"}, {"yosemite", "9a9a90"}, {"stony_spires", "787878"},
            {"forested_highlands", "5a8a4a"}, {"highlands", "8aa860"}, {"yellowstone", "c8b060"},
            {"peaks", "b0b0b8"}, {"cliffs", "989088"}, {"windswept", "8a9a80"},
            {"mangrove", "4a7a40"}, {"swamp", "5a7a48"}, {"marsh", "6a8a70"},
            {"dark_forest", "2a5a22"}, {"flower_forest", "68b858"}, {"birch", "88c070"}, {"old_growth", "4a8040"},
            {"forest", "48983a"}, {"grove", "80b890"}, {"sunflower", "d8d848"}, {"meadow", "88d070"},
            {"plains", "98d058"}, {"mushroom", "b080a0"}};
    private static final Map<String, String> VANILLA_NAMES = Map.ofEntries(
            Map.entry("plains", "平原"), Map.entry("sunflower_plains", "向日葵平原"), Map.entry("meadow", "草甸"),
            Map.entry("forest", "森林"), Map.entry("flower_forest", "繁花森林"), Map.entry("birch_forest", "桦木森林"),
            Map.entry("old_growth_birch_forest", "原始桦木森林"), Map.entry("dark_forest", "黑森林"),
            Map.entry("cherry_grove", "樱花树林"), Map.entry("taiga", "针叶林"),
            Map.entry("old_growth_pine_taiga", "原始松木针叶林"),
            Map.entry("old_growth_spruce_taiga", "原始云杉针叶林"), Map.entry("windswept_hills", "风袭丘陵"),
            Map.entry("swamp", "沼泽"), Map.entry("river", "河流"), Map.entry("lush_caves", "繁茂洞穴"),
            Map.entry("dripstone_caves", "溶洞"), Map.entry("desert", "沙漠"), Map.entry("badlands", "恶地"),
            Map.entry("eroded_badlands", "风蚀恶地"), Map.entry("wooded_badlands", "疏林恶地"),
            Map.entry("warm_ocean", "暖水海洋"), Map.entry("lukewarm_ocean", "温水海洋"), Map.entry("ocean", "海洋"),
            Map.entry("deep_ocean", "深海"), Map.entry("beach", "沙滩"), Map.entry("stony_shore", "石岸"),
            Map.entry("jungle", "丛林"), Map.entry("snowy_plains", "雪原"), Map.entry("ice_spikes", "冰刺之地"),
            Map.entry("snowy_taiga", "积雪针叶林"), Map.entry("frozen_river", "冻河"),
            Map.entry("deep_lukewarm_ocean", "温水深海"), Map.entry("cold_ocean", "冷水海洋"),
            Map.entry("deep_cold_ocean", "冷水深海"), Map.entry("frozen_ocean", "冻洋"),
            Map.entry("deep_frozen_ocean", "冰冻深海"), Map.entry("mushroom_fields", "蘑菇岛"),
            Map.entry("savanna", "热带草原"), Map.entry("savanna_plateau", "热带高原"),
            Map.entry("windswept_savanna", "风袭热带草原"), Map.entry("sparse_jungle", "稀疏丛林"),
            Map.entry("bamboo_jungle", "竹林"), Map.entry("snowy_beach", "积雪沙滩"), Map.entry("grove", "雪林"),
            Map.entry("snowy_slopes", "积雪山坡"), Map.entry("frozen_peaks", "冰封山峰"),
            Map.entry("jagged_peaks", "尖峭山峰"), Map.entry("stony_peaks", "裸岩山峰"),
            Map.entry("windswept_forest", "风袭森林"), Map.entry("windswept_gravelly_hills", "风袭沙砾丘陵"),
            Map.entry("mangrove_swamp", "红树林沼泽"), Map.entry("deep_dark", "深暗之域"));

    private TerrainAtlas() {}

    @GameTestGenerator
    public static List<TestFunction> generateAtlas() {
        if (System.getProperty(SWITCH) == null) return List.of();
        List<TestFunction> tests = new ArrayList<>();
        for (Region region : Regions.ALL) {
            tests.add(new TestFunction("atlas", "atlas_" + region.name(), GuWorld.MOD_ID + ":empty9x9x9", 400, 0,
                    true, helper -> draw(helper, region)));
        }
        String[] variants = System.getProperty(VARIANTS, "").split(";");
        for (int i = 0; i < variants.length && !variants[i].isBlank(); i++) {
            String spec = variants[i].trim();
            String file = spec.substring(0, spec.indexOf(':')) + "-v" + (i + 1);
            tests.add(new TestFunction("atlas", "atlas_variant_" + (i + 1), GuWorld.MOD_ID + ":empty9x9x9", 400, 0,
                    true, helper -> drawVariant(helper, spec, file)));
        }
        String[] zooms = System.getProperty(ZOOMS, "").split(";");
        for (int i = 0; i < zooms.length && !zooms[i].isBlank(); i++) {
            String spec = zooms[i].trim();
            String file = spec.substring(0, spec.indexOf(':')) + "-z" + (i + 1);
            tests.add(new TestFunction("atlas", "atlas_zoom_" + (i + 1), GuWorld.MOD_ID + ":empty9x9x9", 400, 0,
                    true, helper -> drawZoom(helper, spec, file)));
        }
        return tests;
    }

    private static void drawZoom(GameTestHelper helper, String spec, String file) {
        String name = spec.substring(0, spec.indexOf(':'));
        Region region = Regions.ALL.stream().filter(entry -> entry.name().equals(name)).findFirst().orElseThrow();
        int[] numbers = Arrays.stream(spec.substring(spec.indexOf(':') + 1).split(","))
                .mapToInt(part -> Integer.parseInt(part.trim())).toArray();
        try {
            Path directory = Files.createDirectories(Path.of(System.getProperty(SWITCH)));
            Grid grid = Grid.of(helper, region, region, numbers[0], numbers[1], numbers.length > 2 ? numbers[2] : 1);
            ImageIO.write(grid.render("中心 (%d, %d)，间距 %d 格".formatted(numbers[0], numbers[1], grid.spacing())),
                    "png", directory.resolve(file + "-atlas.png").toFile());
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write the atlas zoom " + spec, exception);
        }
        helper.succeed();
    }

    private static void drawVariant(GameTestHelper helper, String spec, String file) {
        String name = spec.substring(0, spec.indexOf(':'));
        Region base = Regions.ALL.stream().filter(region -> region.name().equals(name)).findFirst().orElseThrow();
        Region region = base;
        for (String token : spec.substring(spec.indexOf(':') + 1).split(",")) {
            String part = token.trim();
            if (part.contains("~")) {
                String key = part.substring(0, part.indexOf('~'));
                region = region.withNoise(key, Double.parseDouble(part.substring(part.indexOf('~') + 1)),
                        region.getNoise(key).multiplier(), region.getNoise(key).offset());
                continue;
            }
            if (part.contains("*")) {
                String key = part.substring(0, part.indexOf('*'));
                region = region.withNoise(key, region.getNoise(key).scale(),
                        Double.parseDouble(part.substring(part.indexOf('*') + 1)), region.getNoise(key).offset());
                continue;
            }
            String key = part.substring(0, part.indexOf('='));
            String value = part.substring(part.indexOf('=') + 1);
            if (key.contains("@")) {
                String[] ends = value.split("\\.\\.");
                region = region.withRamp(key.substring(0, key.indexOf('@')),
                        key.endsWith("@x") ? Region.Axis.X : Region.Axis.Z, Double.parseDouble(ends[0]),
                        Double.parseDouble(ends[1]));
            } else if (Region.DEFAULTS.containsKey(key)) {
                region = getFlat(region, key).withKnob(key, Double.parseDouble(value));
            } else {
                region = getFlat(region, key).withNoise(key, region.getNoise(key).scale(),
                        region.getNoise(key).multiplier(), Double.parseDouble(value));
            }
        }
        try {
            Path directory = Files.createDirectories(Path.of(System.getProperty(SWITCH)));
            Grid grid = Grid.of(helper, region, base);
            LOGGER.info("atlas variant {} = {}", file, spec);
            ImageIO.write(grid.render(spec), "png", directory.resolve(file + "-atlas.png").toFile());
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write the atlas variant " + spec, exception);
        }
        helper.succeed();
    }

    private static Region getFlat(Region region, String key) {
        Map<String, Region.Ramp> ramps = new HashMap<>(region.ramps());
        ramps.remove(key);
        return new Region(region.name(), region.title(), region.level(), region.salt(), region.knobs(),
                region.noises(), ramps, region.roster(), region.fill(), region.halfSizeChunks(),
                region.structureSets(), region.borderSize());
    }

    private static void draw(GameTestHelper helper, Region region) {
        try {
            Path directory = Files.createDirectories(Path.of(System.getProperty(SWITCH)));
            Grid grid = Grid.of(helper, region, region);
            ImageIO.write(grid.render(""), "png", directory.resolve(region.name() + "-atlas.png").toFile());
            int census = Integer.getInteger(CENSUS, 0);
            if (census > 0 && System.getProperty(CENSUS_OF, region.name()).contains(region.name())) {
                ImageIO.write(count(createLevel(helper, region), region, census), "png",
                        directory.resolve(region.name() + "-census.png").toFile());
            }
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write the atlas of " + region.name(), exception);
        }
        helper.succeed();
    }

    //region Atlas [图集] -- the sampled grid and its two shaded panels

    private record Grid(Region region, int spacing, int[] heights, List<Holder<Biome>> biomes) {

        static Grid of(GameTestHelper helper, Region region, Region base) {
            int half = region.halfSizeChunks() > 0 ? region.halfSizeChunks() * 16 : HALF;
            return of(helper, region, base, 0, 0, half * 2 / SIDE);
        }

        static Grid of(GameTestHelper helper, Region region, Region base, int centreX, int centreZ, int spacing) {
            RegistryAccess registries = helper.getLevel().registryAccess();
            NoiseBasedChunkGenerator generator = readGenerator(helper, base);
            NoiseGeneratorSettings settings = generator.generatorSettings().value();
            RandomState random = RandomState.create(Regions.getWired(settings, region),
                    registries.lookupOrThrow(Registries.NOISE), SEED ^ region.salt());
            NoiseSettings noise = settings.noiseSettings();
            GroundHeights ground = new GroundHeights(random.router(), noise.minY(), noise.minY() + noise.height());
            int[] heights = IntStream.range(0, SIDE * SIDE).parallel()
                    .map(i -> ground.sample(centreX + getX(spacing, i), centreZ + getZ(spacing, i))).toArray();
            List<Holder<Biome>> biomes = IntStream.range(0, SIDE * SIDE).mapToObj(i -> generator.getBiomeSource()
                    .getNoiseBiome(QuartPos.fromBlock(centreX + getX(spacing, i)), QuartPos.fromBlock(heights[i]),
                            QuartPos.fromBlock(centreZ + getZ(spacing, i)), random.sampler())).toList();
            return new Grid(region, spacing, heights, biomes);
        }

        BufferedImage render(String note) {
            BufferedImage image = new BufferedImage(PANEL * 2 + LEGEND, PANEL + HEADER, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = createGraphics(image);
            Map<ResourceLocation, Integer> counts = new HashMap<>();
            int land = 0;
            for (int i = 0; i < heights.length; i++) {
                ResourceLocation id = getId(biomes.get(i));
                counts.merge(id, 1, Integer::sum);
                boolean dry = heights[i] >= SEA_LEVEL;
                if (dry) land++;
                double shade = getShade(i);
                int biome = getColor(id);
                if (!dry && !isWater(id)) biome = mix(biome, 0x3a80c8, 0.6);
                fill(image, i % SIDE, i / SIDE, 0, shade(biome, shade));
                fill(image, i % SIDE, i / SIDE, PANEL, shade(getRelief(heights[i]), shade));
            }
            int[] sorted = heights.clone();
            Arrays.sort(sorted);
            graphics.setFont(TITLE);
            graphics.setColor(Color.WHITE);
            graphics.drawString("%s（%s）｜种子 %d｜范围 %d×%d 格，每像素 %.1f 格｜陆地 %d%%｜地面 p10/p50/p90/最高 %d/%d/%d/%d"
                    .formatted(region.title(), region.name(), SEED, spacing * SIDE, spacing * SIDE,
                            (double) spacing / SCALE, 100 * land / heights.length, sorted[sorted.length / 10],
                            sorted[sorted.length / 2], sorted[sorted.length * 9 / 10], sorted[sorted.length - 1]),
                    12, 29);
            graphics.setFont(FONT);
            graphics.drawString(note, PANEL * 2 + 14, PANEL + HEADER - 10);
            drawLegend(graphics, counts);
            graphics.dispose();
            LOGGER.info("atlas {}: land {}%, {} biomes on the ground", region.name(), 100 * land / heights.length,
                    counts.size());
            return image;
        }

        private void drawLegend(Graphics2D graphics, Map<ResourceLocation, Integer> counts) {
            int left = PANEL * 2 + 14;
            int y = HEADER + 22;
            graphics.setFont(FONT);
            graphics.setColor(Color.WHITE);
            graphics.drawString("左：群系　右：地势　草/泉 = 在野生草/元泉标签里", left, y);
            y += 12;
            Map<ResourceLocation, Holder<Biome>> holders = new HashMap<>();
            biomes.forEach(biome -> holders.putIfAbsent(getId(biome), biome));
            List<Map.Entry<ResourceLocation, Integer>> top = counts.entrySet().stream()
                    .sorted(Map.Entry.<ResourceLocation, Integer>comparingByValue().reversed()).toList();
            int shown = 0;
            for (Map.Entry<ResourceLocation, Integer> entry : top.subList(0, Math.min(LEGEND_ROWS, top.size()))) {
                y += 24;
                graphics.setColor(new Color(getColor(entry.getKey())));
                graphics.fillRect(left, y - 14, 20, 16);
                graphics.setColor(Color.WHITE);
                Holder<Biome> holder = holders.get(entry.getKey());
                graphics.drawString("%s %.1f%% %s%s".formatted(getName(entry.getKey()),
                        100.0 * entry.getValue() / heights.length, holder.is(WildGrass.BIOMES) ? "草" : "",
                        holder.is(SpiritSpring.BIOMES) ? "泉" : ""), left + 28, y);
                shown += entry.getValue();
            }
            y += 26;
            graphics.drawString("其余 %d 个群系合 %.1f%%".formatted(Math.max(0, top.size() - LEGEND_ROWS),
                    100.0 * (heights.length - shown) / heights.length), left, y);
            y += 12;
            for (String band : getBands()) {
                y += 22;
                graphics.drawString(band, left, y);
            }
            y += 34;
            graphics.drawString("地势色标（y）", left, y);
            int[] stops = {0, 40, 62, 64, 100, 150, 200, 260, 310};
            y += 8;
            for (int i = 0; i < stops.length; i++) {
                graphics.setColor(new Color(getRelief(stops[i])));
                graphics.fillRect(left + i * 48, y, 44, 14);
                graphics.setColor(Color.WHITE);
                graphics.drawString(String.valueOf(stops[i]), left + i * 48 + 6, y + 32);
            }
        }

        private List<String> getBands() {
            String[][] names = {{"西", "中", "东"}, {"北", "中", "南"}};
            List<String> bands = new ArrayList<>();
            for (int axis = 0; axis < 2; axis++) {
                for (int band = 0; band < 3; band++) {
                    Map<ResourceLocation, Integer> counts = new HashMap<>();
                    List<Integer> grounds = new ArrayList<>();
                    for (int i = 0; i < heights.length; i++) {
                        if ((axis == 0 ? i % SIDE : i / SIDE) * 3 / SIDE != band) continue;
                        grounds.add(heights[i]);
                        counts.merge(getId(biomes.get(i)), 1, Integer::sum);
                    }
                    grounds.sort(null);
                    long land = grounds.stream().filter(ground -> ground >= SEA_LEVEL).count();
                    String top = counts.entrySet().stream()
                            .sorted(Map.Entry.<ResourceLocation, Integer>comparingByValue().reversed()).limit(2)
                            .map(entry -> getName(entry.getKey()) + " " + 100 * entry.getValue() / grounds.size() + "%")
                            .collect(Collectors.joining("、"));
                    String line = "%s：陆 %d%%，高 %d/%d，%s".formatted(names[axis][band],
                            100 * land / grounds.size(), grounds.get(grounds.size() / 2),
                            grounds.get(grounds.size() * 9 / 10), top);
                    bands.add(line);
                    LOGGER.info("atlas {} band {}", region.name(), line);
                }
            }
            return bands;
        }

        private double getShade(int index) {
            int x = index % SIDE;
            int z = index / SIDE;
            int east = heights[z * SIDE + Math.min(SIDE - 1, x + 1)] - heights[z * SIDE + Math.max(0, x - 1)];
            int south = heights[Math.min(SIDE - 1, z + 1) * SIDE + x] - heights[Math.max(0, z - 1) * SIDE + x];
            return Math.clamp(1.0 - (east + south) * 1.6 / (2.0 * spacing), 0.55, 1.35);
        }

        private static int getX(int spacing, int index) {
            return (index % SIDE - SIDE / 2) * spacing + spacing / 2;
        }

        private static int getZ(int spacing, int index) {
            return (index / SIDE - SIDE / 2) * spacing + spacing / 2;
        }
    }

    private static NoiseBasedChunkGenerator readGenerator(GameTestHelper helper, Region region) {
        return (NoiseBasedChunkGenerator) readStem(helper, region).generator();
    }

    private static LevelStem readStem(GameTestHelper helper, Region region) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        if (region == Regions.CENTRAL) {
            return registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                    .createWorldDimensions().dimensions().get(LevelStem.OVERWORLD);
        }
        ResourceLocation file = region.level().location().withPath(path -> "dimension/" + path + ".json");
        try (Reader reader = helper.getLevel().getServer().getResourceManager().openAsReader(file)) {
            return LevelStem.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, registries),
                            JsonParser.parseReader(reader))
                    .getOrThrow(message -> new IllegalStateException(region.name() + " level stem: " + message));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot read " + file, exception);
        }
    }

    //endregion

    //region Census [普查] -- real chunks seen from above with the natural resources marked

    private static ServerLevel createLevel(GameTestHelper helper, Region region) {
        MinecraftServer server = helper.getLevel().getServer();
        Executor executor = ObfuscationReflectionHelper.getPrivateValue(MinecraftServer.class, server, "executor");
        LevelStorageSource.LevelStorageAccess storage = ObfuscationReflectionHelper.getPrivateValue(
                MinecraftServer.class, server, "storageSource");
        WorldData data = server.getWorldData();
        return new ServerLevel(server, Objects.requireNonNull(executor), Objects.requireNonNull(storage),
                new DerivedLevelData(data, data.overworldData()), region.level(), readStem(helper, region),
                new ChunkProgressListener() {

                    @Override
                    public void updateSpawnPos(@NotNull ChunkPos center) {}

                    @Override
                    public void onStatusChange(@NotNull ChunkPos position, @Nullable ChunkStatus status) {}

                    @Override
                    public void start() {}

                    @Override
                    public void stop() {}
                }, false, BiomeManager.obfuscateSeed(data.worldGenOptions().seed()), List.of(), false, null);
    }

    private static int[] getLandCentre(ServerLevel level, Region region, int size) {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        RandomState random = level.getChunkSource().randomState();
        int base = region == Regions.CENTRAL ? CENTRAL_OFFSET : 0;
        int half = region.halfSizeChunks() > 0 ? region.halfSizeChunks() * 16 - size : HALF;
        int step = half * 2 / WINDOWS;
        int[] best = {base, base};
        double bestScore = -1;
        for (int i = 0; i < WINDOWS * WINDOWS; i++) {
            int centreX = (i % WINDOWS - WINDOWS / 2) * step + step / 2;
            int centreZ = (i / WINDOWS - WINDOWS / 2) * step + step / 2;
            int land = 0;
            for (int j = 0; j < 16; j++) {
                int x = base + centreX + (j % 4 - 2) * size / 4 + size / 8;
                int z = base + centreZ + (j / 4 - 2) * size / 4 + size / 8;
                int y = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
                if (y <= SEA_LEVEL) continue;
                land += 2;
                if (generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y),
                        QuartPos.fromBlock(z), random.sampler()).value().getBaseTemperature() > MILD) land++;
            }
            double score = land / 48.0 - Math.hypot(centreX, centreZ) / (half * 2.0) * 0.2;
            if (score > bestScore) {
                bestScore = score;
                best = new int[] {base + centreX, base + centreZ};
            }
        }
        return best;
    }

    private static BufferedImage count(ServerLevel level, Region region, int side) {
        int[] centre = getLandCentre(level, region, side * 16);
        int centreX = centre[0];
        int centreZ = centre[1];
        int firstX = (centreX >> 4) - side / 2;
        int firstZ = (centreZ >> 4) - side / 2;
        ServerChunkCache chunks = level.getChunkSource();
        CompletableFuture<?> generated = CompletableFuture.allOf(IntStream.range(0, side * side)
                .mapToObj(i -> chunks.getChunkFuture(firstX + i % side, firstZ + i / side, ChunkStatus.FULL, true))
                .toArray(CompletableFuture[]::new));
        while (!generated.isDone()) {
            if (!chunks.pollTask()) Thread.onSpinWait();
        }
        int blocks = side * 16;
        int scale = Math.max(1, 1024 / blocks);
        BufferedImage image = new BufferedImage(blocks * scale + LEGEND, blocks * scale + HEADER,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = createGraphics(image);
        Block intimate = GuzhenrenBlocks.INTIMATE_GRASS.get();
        Block spring = GuzhenrenBlocks.SPIRIT_SPRING.get();
        Block blue = GuzhenrenBlocks.BLUE_DEGREE_GRASS.get();
        List<int[]> grassMarks = new ArrayList<>();
        List<int[]> blueMarks = new ArrayList<>();
        List<int[]> springMarks = new ArrayList<>();
        int grassBlocks = 0;
        int land = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int[] tops = new int[blocks * blocks];
        for (int i = 0; i < blocks * blocks; i++) {
            int x = firstX * 16 + i % blocks;
            int z = firstZ * 16 + i / blocks;
            int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            BlockState state = level.getBlockState(cursor.set(x, y, z));
            if (state.is(intimate)) grassMarks.add(new int[] {i % blocks, i / blocks});
            if (state.is(blue)) blueMarks.add(new int[] {i % blocks, i / blocks});
            if (state.is(spring)) springMarks.add(new int[] {i % blocks, i / blocks});
            if (state.is(Blocks.GRASS_BLOCK) || !state.isCollisionShapeFullBlock(level, cursor)
                    && level.getBlockState(cursor.set(x, y - (state.is(intimate) || state.is(blue) ? 2 : 1), z))
                            .is(Blocks.GRASS_BLOCK)) {
                grassBlocks++;
            }
            cursor.set(x, y, z);
            MapColor colour = state.getMapColor(level, cursor);
            while (colour == MapColor.NONE && y > level.getMinBuildHeight()) {
                state = level.getBlockState(cursor.set(x, --y, z));
                colour = state.getMapColor(level, cursor);
            }
            if (state.getFluidState().isEmpty()) land++;
            tops[i] = y;
            int north = i >= blocks ? tops[i - blocks] : y;
            double shade = state.getFluidState().isEmpty() ? (y > north ? 1.15 : y < north ? 0.8 : 1.0) : 0.9;
            graphics.setColor(new Color(shade(colour.col, shade)));
            graphics.fillRect(i % blocks * scale, HEADER + i / blocks * scale, scale, scale);
        }
        int tagged = 0;
        int open = 0;
        int inner = (side - 2) * (side - 2);
        List<int[]> openMarks = new ArrayList<>();
        for (int i = 0; i < side * side; i++) {
            if (i % side == 0 || i % side == side - 1 || i / side == 0 || i / side == side - 1) continue;
            RandomSource random = RandomSource.create(SEED + i);
            int x = (firstX + i % side) * 16 + random.nextInt(16);
            int z = (firstZ + i / side) * 16 + random.nextInt(16);
            int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            if (!level.getBiome(cursor.set(x, y, z)).is(SpiritSpring.BIOMES)) continue;
            tagged++;
            BlockPos ground = SpiritSpringGround.findSurfaceGround(level, x, z);
            for (int attempt = 0; ground == null && attempt < ANCHOR_ATTEMPTS; attempt++) {
                ground = SpiritSpringGround.findSurfaceGround(level,
                        x + random.nextIntBetweenInclusive(-ANCHOR_REACH, ANCHOR_REACH),
                        z + random.nextIntBetweenInclusive(-ANCHOR_REACH, ANCHOR_REACH));
            }
            if (ground == null) continue;
            open++;
            openMarks.add(new int[] {ground.getX() - firstX * 16, ground.getZ() - firstZ * 16});
        }
        mark(graphics, openMarks, scale, new Color(0xffe040), 5, true);
        mark(graphics, grassMarks, scale, new Color(0xff40c0), 5, true);
        mark(graphics, blueMarks, scale, new Color(0x40a0ff), 5, true);
        mark(graphics, springMarks, scale, new Color(0x00ffff), 9, true);
        graphics.setFont(TITLE);
        graphics.setColor(Color.WHITE);
        graphics.drawString("%s 普查｜世界种子 %d｜%d×%d 区块（%d×%d 格），中心 (%d, %d)｜陆地 %d%%".formatted(region.title(),
                level.getSeed(), side, side, blocks, blocks, centreX, centreZ, 100 * land / (blocks * blocks)), 12, 29);
        int left = blocks * scale + 14;
        String[] lines = {
                "粉：野生知心草 %d 株，%d 个区块有".formatted(grassMarks.size(), countChunks(grassMarks)),
                "蓝：野生蓝度草 %d 株".formatted(blueMarks.size()),
                "青：元泉 %d 格".formatted(springMarks.size()),
                "黄：按元泉规则能落泉眼的区块（不含最外一圈）",
                "　　%d / %d = %.1f%%（%d 个在标签内）".formatted(open, inner, 100.0 * open / inner, tagged),
                "草方块地表 %d%%".formatted(100 * grassBlocks / (blocks * blocks)),
                SpiritSpring.REGIONS.contains(region)
                        ? "一格出泉概率 %.0f%%".formatted(100 * (1 - Math.pow(1 - (double) open / inner, 128)))
                        : "本维度不生成元泉",
                "（32×32 区块一格至多 1 处，每格约试 128 次）"};
        graphics.setFont(FONT);
        for (int i = 0; i < lines.length; i++) graphics.drawString(lines[i], left, HEADER + 26 + i * 26);
        graphics.dispose();
        LOGGER.info("census {}: centre {}, {}; land {}%, grass blocks {}%, intimate grass {} plants in {} chunks, "
                        + "blue degree grass {}, spirit spring blocks {}, spring-ready chunks {} of {} tagged of {}",
                region.name(), centreX, centreZ, 100 * land / (blocks * blocks),
                100 * grassBlocks / (blocks * blocks), grassMarks.size(), countChunks(grassMarks), blueMarks.size(),
                springMarks.size(), open, tagged, inner);
        return image;
    }

    private static long countChunks(List<int[]> marks) {
        return marks.stream().map(mark -> (mark[0] >> 4) + "," + (mark[1] >> 4)).distinct().count();
    }

    private static void mark(Graphics2D graphics, List<int[]> marks, int scale, Color colour, int size,
            boolean outlined) {
        for (int[] mark : marks) {
            int x = mark[0] * scale - size / 2;
            int y = HEADER + mark[1] * scale - size / 2;
            if (outlined) {
                graphics.setColor(Color.BLACK);
                graphics.fillRect(x - 1, y - 1, size + 2, size + 2);
            }
            graphics.setColor(colour);
            graphics.fillRect(x, y, size, size);
        }
    }

    //endregion

    //region Colours [上色] -- biome colours by keyword, relief ramp, shading and names

    private static Graphics2D createGraphics(BufferedImage image) {
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setColor(new Color(0x1e1e2e));
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        return graphics;
    }

    private static void fill(BufferedImage image, int x, int z, int left, int colour) {
        for (int dz = 0; dz < SCALE; dz++) {
            for (int dx = 0; dx < SCALE; dx++) image.setRGB(left + x * SCALE + dx, HEADER + z * SCALE + dz, colour);
        }
    }

    private static ResourceLocation getId(Holder<Biome> biome) {
        return biome.unwrapKey().orElseThrow().location();
    }

    private static boolean isWater(ResourceLocation id) {
        return id.getPath().contains("ocean") || id.getPath().contains("river");
    }

    private static String getName(ResourceLocation id) {
        if (id.getNamespace().equals("minecraft")) return VANILLA_NAMES.getOrDefault(id.getPath(), id.getPath());
        String key = "biome." + id.getNamespace() + "." + id.getPath().replace('/', '.');
        String name = Language.getInstance().getOrDefault(key);
        return name.equals(key) ? id.getPath() : name;
    }

    private static int getColor(ResourceLocation id) {
        for (String[] entry : PALETTE) {
            if (id.getPath().contains(entry[0])) return Integer.parseInt(entry[1], 16);
        }
        return Color.HSBtoRGB((id.hashCode() & 0xff) / 255f, 0.45f, 0.8f) & 0xffffff;
    }

    private static int getRelief(int y) {
        if (y < SEA_LEVEL) return mix(0xa8d8f0, 0x10305c, Math.clamp((SEA_LEVEL - y) / 60.0, 0, 1));
        int[] stops = {63, 100, 150, 200, 260, 310};
        int[] colours = {0x5aa050, 0xb8c868, 0xc8a868, 0x8a6a4a, 0xb0b0b0, 0xffffff};
        for (int i = 1; i < stops.length; i++) {
            if (y > stops[i]) continue;
            return mix(colours[i - 1], colours[i], (double) (y - stops[i - 1]) / (stops[i] - stops[i - 1]));
        }
        return colours[colours.length - 1];
    }

    private static int mix(int first, int second, double share) {
        int mixed = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int channel = (int) Math.round((first >> shift & 0xff) * (1 - share) + (second >> shift & 0xff) * share);
            mixed |= channel << shift;
        }
        return mixed;
    }

    private static int shade(int colour, double shade) {
        int shaded = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            shaded |= Math.clamp(Math.round((colour >> shift & 0xff) * shade), 0, 255) << shift;
        }
        return shaded;
    }

    //endregion
}
