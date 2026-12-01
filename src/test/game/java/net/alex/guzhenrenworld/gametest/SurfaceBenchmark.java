package net.alex.guzhenrenworld.gametest;

import com.mojang.logging.LogUtils;
import java.awt.image.BufferedImage;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;
import java.util.zip.GZIPOutputStream;
import javax.imageio.ImageIO;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.dimension.easternsea.EasternSea;
import net.alex.guzhenrenworld.dimension.northernplains.NorthernPlains;
import net.alex.guzhenrenworld.dimension.region.Region;
import net.alex.guzhenrenworld.dimension.southernborder.SouthernBorder;
import net.alex.guzhenrenworld.dimension.westerndesert.WesternDesert;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

/**
 * 表层规则阶段的可选基准：按真实区块生成路径计时 {@code buildSurface}，并导出改前改后逐格对照用的方块数据。
 * <ul>
 *   <li>仅当 GameTest 服务端带 {@code -Dguworld.surfaceBenchmark=true} 时单独成批；
 *       {@code -Dguworld.surfaceBenchmarkDir=<目录>} 时另写俯视图、剖面图与方块数据。</li>
 *   <li>每个窗口取 {@value #SIDE}×{@value #SIDE} 区块，外加一圈只算群系的区块；群系先按 {@code createBiomes} 存进区块，
 *       {@code buildSurface} 的群系管理器读区块里存的群系，与 {@code WorldGenRegion} 相同（不是图集里现算气候的路径）。</li>
 *   <li>预热一轮，再计时 {@value #ROUNDS} 轮，每轮重新填噪声；只计 {@code buildSurface}，取最快一轮（Windows 线程 CPU 时钟 15.6 ms 一跳，不能用）；同时数群系查询次数（每次
 *       {@code getNoiseBiome} 即一格表层规则要群系）。</li>
 *   <li>方块数据：内圈区块全高的方块注册 ID（{@code short}，gzip），文件名 {@code <域>-<窗口>.blocks.gz}，前后两次跑的文件逐格比，
 *       看哪些方块变了。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class SurfaceBenchmark {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.surfaceBenchmark";
    private static final String DIRECTORY = "guworld.surfaceBenchmarkDir";
    private static final int SIDE = 8;
    private static final int RING = 1;
    private static final int ROUNDS = 8;
    private static final int PIXEL = 4;
    private static final String[] COUNTED = {"cobblestone", "cobbled_deepslate", "stone", "andesite", "sand",
            "red_sand", "sandstone", "terracotta", "gravel", "calcite"};

    private SurfaceBenchmark() {}

    record Window(String name, ResourceKey<LevelStem> stem, int x, int z) {}

    private static final List<Window> WINDOWS = List.of(
            new Window("western_desert-plateau", WesternDesert.REGION.levelStem(), -2048, -640),
            new Window("western_desert-flat", WesternDesert.REGION.levelStem(), 2048, -768),
            new Window("southern_border-mountain", SouthernBorder.REGION.levelStem(), -3072, -1024),
            new Window("southern_border-flat", SouthernBorder.REGION.levelStem(), -3456, 2816),
            new Window("eastern_sea-mountain", EasternSea.REGION.levelStem(), -3584, 768),
            new Window("northern_plains-centre", NorthernPlains.REGION.levelStem(), -128, -128),
            new Window("blissful_land-centre", BlissfulLandFoxImmortal.LEVEL_STEM, -128, -128));

    @GameTestGenerator
    public static List<TestFunction> generateBenchmark() {
        if (!Boolean.getBoolean(SWITCH)) return List.of();
        return List.of(new TestFunction("surfaceBenchmark", "surfacebenchmark", GuWorld.MOD_ID + ":empty9x9x9", 100, 0,
                true, SurfaceBenchmark::measure));
    }

    private static void measure(GameTestHelper helper) {
        String directory = System.getProperty(DIRECTORY);
        Map<ResourceKey<LevelStem>, RegionProbe> probes = new HashMap<>();
        for (Window window : WINDOWS) {
            RegionProbe probe = probes.computeIfAbsent(window.stem(), stem -> new RegionProbe(helper, stem, Region.MIN_Y,
                    Region.HEIGHT));
            Registry<Biome> biomes = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
            run(probe, biomes, window, null);
            double[] millis = new double[ROUNDS];
            long lookups = 0;
            Result last = null;
            for (int round = 0; round < ROUNDS; round++) {
                last = run(probe, biomes, window, round == ROUNDS - 1 ? directory : null);
                millis[round] = last.nanos() / 1e6 / (SIDE * SIDE);
                lookups = last.lookups();
            }
            LOGGER.info("surface benchmark {}: {} chunks, buildSurface ms per chunk {}, best {}, biome lookups per chunk "
                    + "{}, fingerprint {}, blocks {}", window.name(), SIDE * SIDE,
                    Arrays.stream(millis).mapToObj("%.2f"::formatted).toList(),
                    "%.2f".formatted(Arrays.stream(millis).min().orElseThrow()), lookups / (SIDE * SIDE),
                    Long.toHexString(last.fingerprint()), last.counts());
        }
        helper.succeed();
    }

    record Result(long nanos, long lookups, long fingerprint, Map<String, Long> counts) {}

    private static Result run(RegionProbe probe, Registry<Biome> biomes, Window window, String directory) {
        NoiseBasedChunkGenerator generator = probe.getGenerator();
        RandomState random = probe.getRandomState();
        LevelHeightAccessor column = LevelHeightAccessor.create(Region.MIN_Y, Region.HEIGHT);
        StructureManager structures = new StructureManager(null, null, null) {

            @Override
            public @NotNull List<StructureStart> startsForStructure(@NotNull ChunkPos position,
                    @NotNull Predicate<Structure> predicate) {
                return List.of();
            }
        };
        int width = SIDE + 2 * RING;
        int baseX = (window.x() >> 4) + 8 - SIDE / 2 - RING;
        int baseZ = (window.z() >> 4) + 8 - SIDE / 2 - RING;
        ProtoChunk[] chunks = new ProtoChunk[width * width];
        for (int i = 0; i < chunks.length; i++) {
            ProtoChunk chunk = new ProtoChunk(new ChunkPos(baseX + i % width, baseZ + i / width), UpgradeData.EMPTY,
                    column, biomes, null);
            generator.createBiomes(random, Blender.empty(), structures, chunk).join();
            chunk.setPersistedStatus(ChunkStatus.BIOMES);
            chunks[i] = chunk;
        }
        LongAdder lookups = new LongAdder();
        BiomeManager manager = new BiomeManager((x, y, z) -> {
            lookups.increment();
            int cx = (x >> 2) - baseX;
            int cz = (z >> 2) - baseZ;
            if (cx < 0 || cz < 0 || cx >= width || cz >= width) {
                return generator.getBiomeSource().getNoiseBiome(x, y, z, random.sampler());
            }
            return chunks[cz * width + cx].getNoiseBiome(x, y, z);
        }, BiomeManager.obfuscateSeed(RegionProbe.SEED));
        List<ProtoChunk> inner = new ArrayList<>();
        for (int i = 0; i < chunks.length; i++) {
            int cx = i % width;
            int cz = i / width;
            if (cx < RING || cz < RING || cx >= width - RING || cz >= width - RING) continue;
            generator.fillFromNoise(Blender.empty(), random, structures, chunks[i]).join();
            inner.add(chunks[i]);
        }
        long nanos = 0;
        for (ProtoChunk chunk : inner) {
            long started = System.nanoTime();
            generator.buildSurface(chunk, new WorldGenerationContext(generator, column), random, structures, manager,
                    biomes, Blender.empty());
            nanos += System.nanoTime() - started;
        }
        long total = lookups.sum();
        Map<String, Long> counts = new TreeMap<>();
        for (String name : COUNTED) counts.put(name, 0L);
        long fingerprint = 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (ProtoChunk chunk : inner) {
            for (int y = Region.MIN_Y; y < Region.TOP_Y; y++) {
                for (int j = 0; j < 256; j++) {
                    BlockState state = chunk.getBlockState(pos.set(chunk.getPos().getMinBlockX() + (j & 15), y,
                            chunk.getPos().getMinBlockZ() + (j >> 4)));
                    fingerprint = fingerprint * 31 + Block.getId(state);
                    String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                    counts.computeIfPresent(name, (key, value) -> value + 1);
                }
            }
        }
        if (directory != null) write(Path.of(directory), window, chunks, width, inner);
        return new Result(nanos, total, fingerprint, counts);
    }

    //region Output [输出]

    private static void write(Path directory, Window window, ProtoChunk[] chunks, int width, List<ProtoChunk> inner) {
        int blocks = SIDE * 16;
        int minX = inner.getFirst().getPos().getMinBlockX();
        int minZ = inner.getFirst().getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BufferedImage top = new BufferedImage(blocks * PIXEL, blocks * PIXEL, BufferedImage.TYPE_INT_RGB);
        BufferedImage section = new BufferedImage(blocks * PIXEL / 2, Region.HEIGHT * 2, BufferedImage.TYPE_INT_RGB);
        try {
            Files.createDirectories(directory);
            try (OutputStream file = Files.newOutputStream(directory.resolve(window.name() + ".blocks.gz"));
                    DataOutputStream out = new DataOutputStream(new GZIPOutputStream(file))) {
                out.writeInt(blocks);
                out.writeInt(Region.HEIGHT);
                for (int z = 0; z < blocks; z++) {
                    for (int x = 0; x < blocks; x++) {
                        ProtoChunk chunk = inner.get((z >> 4) * SIDE + (x >> 4));
                        int height = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15);
                        int colour = 0;
                        for (int y = Region.MIN_Y; y < Region.TOP_Y; y++) {
                            BlockState state = chunk.getBlockState(pos.set(minX + x, y, minZ + z));
                            out.writeShort(BuiltInRegistries.BLOCK.getId(state.getBlock()));
                            if (y == height) colour = shade(state);
                        }
                        fill(top, x * PIXEL, z * PIXEL, PIXEL, PIXEL, colour);
                    }
                }
            }
            int z = blocks / 2;
            for (int x = 0; x < blocks; x++) {
                ProtoChunk chunk = inner.get((z >> 4) * SIDE + (x >> 4));
                for (int y = Region.MIN_Y; y < Region.TOP_Y; y++) {
                    BlockState state = chunk.getBlockState(pos.set(minX + x, y, minZ + z));
                    int colour = state.isAir() ? 0xFFFFFF : shade(state);
                    fill(section, x * PIXEL / 2, (Region.TOP_Y - 1 - y) * 2, PIXEL / 2, 2, colour);
                }
            }
            ImageIO.write(top, "png", directory.resolve(window.name() + "-top.png").toFile());
            ImageIO.write(section, "png", directory.resolve(window.name() + "-section.png").toFile());
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write the surface benchmark output for " + window.name(),
                    exception);
        }
    }

    private static int shade(BlockState state) {
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (name.equals("cobblestone")) return 0xC0306A;
        if (name.equals("cobbled_deepslate")) return 0x6A1F5A;
        MapColor colour = state.getMapColor(null, BlockPos.ZERO);
        int rgb = colour == null ? 0 : colour.col;
        return rgb == 0 ? 0x202020 : rgb;
    }

    private static void fill(BufferedImage image, int x, int y, int w, int h, int colour) {
        for (int dy = 0; dy < h; dy++) {
            for (int dx = 0; dx < w; dx++) {
                if (x + dx < image.getWidth() && y + dy < image.getHeight()) image.setRGB(x + dx, y + dy, colour);
            }
        }
    }

    //endregion
}
