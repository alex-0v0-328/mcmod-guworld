package net.alex.guzhenrenworld.gametest;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.alex.guzhenrenworld.waterways.GroundHeights;
import net.alex.guzhenrenworld.waterways.WaterwaysCarver;
import net.alex.guzhenrenworld.waterways.WaterwaysFeature;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.CanyonWorldCarver;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.BlackholeTickAccess;
import org.jetbrains.annotations.NotNull;

/**
 * {@link TerrainAtlasMaps} 的地下部分：每个 256 格窗口跑一遍真实区块生成，出竖直剖面与按 y 统计。
 * <ul>
 *   <li>窗口 16×16 区块外加一圈邻区块（装饰要读写相邻区块），照原版阶段顺序填进 {@link ProtoChunk}：群系、噪声填充、
 *       表层、雕刻器（照 {@code NoiseBasedChunkGenerator#applyCarvers} 抄的循环，以便把峡谷单独记进掩码）、水系放水
 *       （{@link WaterwaysFeature#fill}）、装饰（{@code applyBiomeDecoration}）。前四步各区块并行；装饰按区块坐标模 3
 *       分九批，同批区块的 3×3 写入范围互不重叠，批内并行。</li>
 *   <li>装饰用的世界是 {@link WorldGenLevel} 的动态代理（{@link AtlasLevel}）：读写落到这批区块，写入只许在当前区块
 *       ±1 区块内（同 {@code WorldGenRegion}），计划刻与实体丢弃，光照借 GameTest 主世界的光照引擎（窗口区块未加载，
 *       读出的亮度不是真值）；某区块装饰抛异常只记原因不中断。</li>
 *   <li>结构：按结构集放置规则（不含同心环，即要塞）与群系在窗口 ±8 区块内求起点，窗口内起点按结构 ID 计数；只把
 *       {@link GenerationStep.Decoration#UNDERGROUND_STRUCTURES} 一步的结构（废弃矿井等）放进区块；噪声填充不加结构
 *       地形适配（beardifier）。</li>
 *   <li>剖面 {@code <region>-section-<n>.png}：过窗口中心的东西向、南北向两条，每格 2 像素；天空浅蓝，地下空洞黑，水蓝，
 *       岩浆橙，矿石分色（图例在图内），其余方块取地图色；红线为海平面。</li>
 *   <li>按 y 统计的“地下”指噪声填充后、雕刻前那列最高实心方块及以下；每 8 格一档记空洞、含水、含岩浆、雕刻器刻过的
 *       占比与矿石数，另记空洞占比超过 0.5% 的最高一档与平均地表。</li>
 *   <li>洞口不看高度图（噪声洞口本身就压低高度图）：头顶有整格实心地形（不算树叶、原木）的空气算洞内，从窗口顶面经空气
 *       连通的算通天；洞内通天空气横向挨着露天空气的列记为洞口列，8 邻接成簇计数，另分出不含雕刻器挖过方块的簇。另记
 *       雕刻器与峡谷命中列占比、通天的洞内空气占比。</li>
 *   <li>地表水：自顶向下第一个非空气方块是水的列；面积小于 64 格、不碰窗口边的孤立水体数，另与同窗口“地面低于海平面”
 *       的估计对比（含水层只给挨着深谷的低洼灌水，估计偏差大）。</li>
 * </ul>
 */

final class TerrainAtlasSections {

    static final int WINDOW = 256;
    private static final int CHUNKS = WINDOW / 16;
    private static final int SIDE = CHUNKS + 2;
    private static final int STRUCTURE_REACH = 8;
    private static final int BAND = 8;
    private static final int SCALE = 2;
    private static final int GAP = 24;
    private static final int TOP_MARGIN = 20;
    private static final int LEFT_MARGIN = 34;
    private static final int SOLID_LIST = 16;
    private static final int SMALL_WATER = 64;
    private static final byte SKY = 0;
    private static final byte VOID = 1;
    private static final byte SOLID = 2;
    private static final byte WATER = 3;
    private static final byte LAVA = 4;
    private static final byte ORE = 5;
    private static final Map<String, Integer> ORE_COLORS = Map.of("coal", 0x5A3C8C, "iron", 0xD7A06E, "copper",
            0x3CBE96, "gold", 0xFFDC00, "redstone", 0xE60000, "lapis", 0x7800C8, "emerald", 0x00E650, "diamond",
            0x5AF0FF);
    private static final int OTHER_ORE = 0xFF00FF;

    private TerrainAtlasSections() {}

    record Window(int number, String kind, int x, int z) {}

    static List<String> run(GameTestHelper helper, RegionProbe probe, WaterwaysCarver carver, String name, int minY,
            int height, List<Window> windows, Path directory) {
        ServerLevel server = helper.getLevel();
        RegistryAccess registries = server.registryAccess();
        NoiseBasedChunkGenerator generator = probe.getGenerator();
        RandomState random = probe.getRandomState();
        LevelHeightAccessor column = LevelHeightAccessor.create(minY, height);
        Registry<Biome> biomes = registries.registryOrThrow(Registries.BIOME);
        BiomeManager biomeManager = new BiomeManager((x, y, z) -> generator.getBiomeSource().getNoiseBiome(x, y, z,
                random.sampler()), BiomeManager.obfuscateSeed(RegionProbe.SEED));
        Terrain terrain = new Terrain(server, registries, generator, random, column, biomes, biomeManager, carver);
        List<String> lines = new ArrayList<>();
        for (Window window : windows) {
            long started = System.nanoTime();
            List<String> text = new ArrayList<>();
            try {
                window(terrain, window, name, directory, text);
            } catch (RuntimeException exception) {
                text.add("window %d failed: %s".formatted(window.number(), exception));
                throw exception;
            } finally {
                lines.add("section window %d %s at x %d z %d: %.1f s".formatted(window.number(), window.kind(),
                        window.x(), window.z(), (System.nanoTime() - started) / 1e9));
                lines.addAll(text);
            }
        }
        return lines;
    }

    //region Generation [生成]

    private static void window(Terrain terrain, Window window, String name, Path directory, List<String> lines) {
        int baseX = (window.x() >> 4) - 1;
        int baseZ = (window.z() >> 4) - 1;
        List<StructureStart> starts = new ArrayList<>();
        Map<String, Integer> startCounts = structureStarts(terrain, window, starts);
        StructureManager structures = structures(starts);
        ProtoChunk[] chunks = new ProtoChunk[SIDE * SIDE];
        int[] surface = new int[WINDOW * WINDOW];
        boolean[] canyon = new boolean[WINDOW * WINDOW];
        long[] carvedBlocks = new long[(terrain.column().getHeight() + BAND - 1) / BAND];
        boolean[] carved = new boolean[WINDOW * WINDOW];
        boolean[] carvedVoxels = new boolean[WINDOW * WINDOW * terrain.column().getHeight()];
        long phase = System.nanoTime();
        LongAdder[] phases = {new LongAdder(), new LongAdder(), new LongAdder(), new LongAdder()};
        IntStream.range(0, SIDE * SIDE).parallel().forEach(i -> {
            ChunkPos pos = new ChunkPos(baseX + i % SIDE, baseZ + i / SIDE);
            ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, terrain.column(), terrain.biomes(), null);
            long started = System.nanoTime();
            terrain.generator().createBiomes(terrain.random(), Blender.empty(), structures, chunk).join();
            long biomes = System.nanoTime();
            phases[0].add(biomes - started);
            terrain.generator().fillFromNoise(Blender.empty(), terrain.random(), structures, chunk).join();
            phases[1].add(System.nanoTime() - biomes);
            boolean inner = isInner(i);
            if (inner) {
                for (int dz = 0; dz < 16; dz++) {
                    for (int dx = 0; dx < 16; dx++) {
                        surface[cell(i, dx, dz)] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, dx, dz) + 1;
                    }
                }
            }
            long surfaced = System.nanoTime();
            terrain.generator().buildSurface(chunk, new WorldGenerationContext(terrain.generator(), terrain.column()),
                    terrain.random(), structures, terrain.biomeManager(), terrain.biomes(), Blender.empty());
            long carving = System.nanoTime();
            phases[2].add(carving - surfaced);
            carve(terrain, chunk, inner ? canyon : null, i);
            phases[3].add(System.nanoTime() - carving);
            if (inner) {
                CarvingMask mask = chunk.getOrCreateCarvingMask(GenerationStep.Carving.AIR);
                for (int dz = 0; dz < 16; dz++) {
                    for (int dx = 0; dx < 16; dx++) {
                        for (int y = terrain.column().getMinBuildHeight(); y < terrain.column().getMaxBuildHeight();
                                y++) {
                            if (!mask.get(dx, y, dz)) continue;
                            carved[cell(i, dx, dz)] = true;
                            carvedVoxels[(y - terrain.column().getMinBuildHeight()) * WINDOW * WINDOW
                                    + cell(i, dx, dz)] = true;
                            synchronized (carvedBlocks) {
                                carvedBlocks[(y - terrain.column().getMinBuildHeight()) / BAND]++;
                            }
                        }
                    }
                }
            }
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            chunks[i] = chunk;
        });
        double terrainSeconds = (System.nanoTime() - phase) / 1e9;
        boolean[] earlyWet = new boolean[WINDOW * WINDOW];
        for (int i = 0; i < SIDE * SIDE; i++) {
            if (!isInner(i)) continue;
            ProtoChunk chunk = chunks[i];
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
                    BlockPos pos = new BlockPos(chunk.getPos().getMinBlockX() + dx, top, chunk.getPos().getMinBlockZ()
                            + dz);
                    earlyWet[cell(i, dx, dz)] = chunk.getBlockState(pos).getFluidState().is(FluidTags.WATER);
                }
            }
        }

        //region Features [地物]
        phase = System.nanoTime();
        Map<Long, ProtoChunk> byPos = new ConcurrentHashMap<>();
        for (ProtoChunk chunk : chunks) byPos.put(chunk.getPos().toLong(), chunk);
        AtlasLevel handler = new AtlasLevel(terrain, byPos);
        WorldGenLevel level = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, handler);
        handler.biomeManager = new BiomeManager(level, BiomeManager.obfuscateSeed(RegionProbe.SEED));
        for (int i = 0; i < SIDE * SIDE; i++) {
            if (!isInner(i)) continue;
            ProtoChunk chunk = chunks[i];
            handler.center.set(chunk.getPos());
            if (terrain.carver() != null) {
                WaterwaysFeature.fill(terrain.carver(), chunk.getPos(), level, (pos, state) -> level.setBlock(pos,
                        state, 2));
            }
            Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.MOTION_BLOCKING,
                    Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Heightmap.Types.OCEAN_FLOOR,
                    Heightmap.Types.WORLD_SURFACE));
        }
        Map<String, Integer> failures = new ConcurrentHashMap<>();
        for (int batch = 0; batch < 9; batch++) {
            int bx = batch % 3;
            int bz = batch / 3;
            IntStream.range(0, SIDE * SIDE).parallel()
                    .filter(i -> isInner(i) && (i % SIDE) % 3 == bx && (i / SIDE) % 3 == bz)
                    .forEach(i -> {
                        ProtoChunk chunk = chunks[i];
                        handler.center.set(chunk.getPos());
                        try {
                            terrain.generator().applyBiomeDecoration(level, chunk, structures);
                        } catch (RuntimeException exception) {
                            Throwable cause = exception;
                            while (cause.getCause() != null) cause = cause.getCause();
                            failures.merge(cause.getClass().getSimpleName() + ": " + cause.getMessage(), 1,
                                    Integer::sum);
                        } finally {
                            handler.center.remove();
                        }
                    });
        }
        double featureSeconds = (System.nanoTime() - phase) / 1e9;
        //endregion

        //region Statistics [统计]
        Blocks3 blocks = classify(terrain, chunks);
        lines.add("  terrain + surface + carvers %.1f s, water + features %.1f s, %d chunks filled, %d decorated"
                .formatted(terrainSeconds, featureSeconds, SIDE * SIDE, CHUNKS * CHUNKS));
        lines.add("  thread time per chunk: biomes %.1f ms, noise %.1f ms, surface %.1f ms, carvers %.1f ms".formatted(
                phases[0].sum() / 1e6 / (SIDE * SIDE), phases[1].sum() / 1e6 / (SIDE * SIDE),
                phases[2].sum() / 1e6 / (SIDE * SIDE), phases[3].sum() / 1e6 / (SIDE * SIDE)));
        lines.add("  structure starts in window (start chunk inside; underground step placed): "
                + (startCounts.isEmpty() ? "none" : startCounts) + "; starts touching window " + starts.size());
        lines.add("  feature failures: " + (failures.isEmpty() ? "none" : failures));
        statistics(terrain, blocks, surface, carved, carvedVoxels, canyon, carvedBlocks, lines);
        surfaceWater(terrain, blocks, window, earlyWet, lines);
        //endregion

        TerrainAtlasMaps.write(sections(terrain, blocks, surface, window),
                directory.resolve(name + "-section-" + window.number() + ".png"));
    }

    private static boolean isInner(int i) {
        int x = i % SIDE;
        int z = i / SIDE;
        return x >= 1 && z >= 1 && x <= CHUNKS && z <= CHUNKS;
    }

    private static int cell(int chunkIndex, int dx, int dz) {
        int cx = chunkIndex % SIDE - 1;
        int cz = chunkIndex / SIDE - 1;
        return (cz * 16 + dz) * WINDOW + cx * 16 + dx;
    }

    private static void carve(Terrain terrain, ProtoChunk chunk, boolean[] canyon, int chunkIndex) {
        NoiseBasedChunkGenerator generator = terrain.generator();
        NoiseChunk noise = chunk.getOrCreateNoiseChunk(access -> {
            throw new IllegalStateException("noise chunk missing after fill at " + access.getPos());
        });
        CarvingContext context = new CarvingContext(generator, terrain.registries(),
                chunk.getHeightAccessorForGeneration(), noise, terrain.random(),
                generator.generatorSettings().value().surfaceRule());
        CarvingMask mask = chunk.getOrCreateCarvingMask(GenerationStep.Carving.AIR);
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        ChunkPos center = chunk.getPos();
        for (int j = -8; j <= 8; j++) {
            for (int k = -8; k <= 8; k++) {
                ChunkPos source = new ChunkPos(center.x + j, center.z + k);
                BiomeGenerationSettings settings = generator.getBiomeGenerationSettings(generator.getBiomeSource()
                        .getNoiseBiome(QuartPos.fromBlock(source.getMinBlockX()), 0,
                                QuartPos.fromBlock(source.getMinBlockZ()), terrain.random().sampler()));
                int index = 0;
                for (Holder<ConfiguredWorldCarver<?>> holder : settings.getCarvers(GenerationStep.Carving.AIR)) {
                    ConfiguredWorldCarver<?> carver = holder.value();
                    random.setLargeFeatureSeed(RegionProbe.SEED + index, source.x, source.z);
                    if (carver.isStartChunk(random)) {
                        boolean isCanyon = canyon != null && carver.worldCarver() instanceof CanyonWorldCarver;
                        long[] before = isCanyon ? mask.toArray() : null;
                        carver.carve(context, chunk, terrain.biomeManager()::getBiome, random, noise.aquifer(),
                                source, mask);
                        if (isCanyon) markCanyon(before, mask.toArray(), canyon, chunkIndex);
                    }
                    index++;
                }
            }
        }
    }

    private static void markCanyon(long[] before, long[] after, boolean[] canyon, int chunkIndex) {
        for (int word = 0; word < after.length; word++) {
            long added = after[word] & ~(word < before.length ? before[word] : 0L);
            while (added != 0) {
                int bit = word * 64 + Long.numberOfTrailingZeros(added);
                added &= added - 1;
                canyon[cell(chunkIndex, bit & 15, bit >> 4 & 15)] = true;
            }
        }
    }

    //endregion

    //region Structures [结构]

    private static Map<String, Integer> structureStarts(Terrain terrain, Window window, List<StructureStart> starts) {
        ChunkGeneratorStructureState state = terrain.generator().createState(
                terrain.registries().lookupOrThrow(Registries.STRUCTURE_SET), terrain.random(), RegionProbe.SEED);
        Registry<Structure> registry = terrain.registries().registryOrThrow(Registries.STRUCTURE);
        int minX = (window.x() >> 4) - STRUCTURE_REACH;
        int minZ = (window.z() >> 4) - STRUCTURE_REACH;
        int span = CHUNKS + 2 * STRUCTURE_REACH;
        Map<String, Integer> counts = new TreeMap<>();
        for (Holder<StructureSet> set : state.possibleStructureSets()) {
            StructurePlacement placement = set.value().placement();
            if (placement instanceof ConcentricRingsStructurePlacement) continue;
            for (int i = 0; i < span * span; i++) {
                int cx = minX + i % span;
                int cz = minZ + i / span;
                if (!placement.isStructureChunk(state, cx, cz)) continue;
                for (StructureSet.StructureSelectionEntry entry : set.value().structures()) {
                    Structure structure = entry.structure().value();
                    StructureStart start = structure.generate(terrain.registries(), terrain.generator(),
                            terrain.generator().getBiomeSource(), terrain.random(),
                            terrain.server().getServer().getStructureManager(), RegionProbe.SEED,
                            new ChunkPos(cx, cz), 0, terrain.column(), structure.biomes()::contains);
                    if (!start.isValid()) continue;
                    boolean inside = cx >= (window.x() >> 4) && cz >= (window.z() >> 4)
                            && cx < (window.x() >> 4) + CHUNKS && cz < (window.z() >> 4) + CHUNKS;
                    String id = String.valueOf(registry.getKey(structure));
                    if (inside) counts.merge(id, 1, Integer::sum);
                    if (structure.step() == GenerationStep.Decoration.UNDERGROUND_STRUCTURES
                            && start.getBoundingBox().intersects(window.x(), window.z(), window.x() + WINDOW - 1,
                            window.z() + WINDOW - 1)) {
                        starts.add(start);
                    }
                    break;
                }
            }
        }
        return counts;
    }

    private static StructureManager structures(List<StructureStart> starts) {
        return new StructureManager(null, null, null) {

            @Override
            public @NotNull List<StructureStart> startsForStructure(@NotNull ChunkPos position,
                    @NotNull Predicate<Structure> predicate) {
                return List.of();
            }

            @Override
            public @NotNull List<StructureStart> startsForStructure(@NotNull SectionPos section,
                    @NotNull Structure structure) {
                int x = section.minBlockX();
                int z = section.minBlockZ();
                return starts.stream().filter(start -> start.getStructure() == structure
                        && start.getBoundingBox().intersects(x, z, x + 15, z + 15)).toList();
            }

            @Override
            public boolean shouldGenerateStructures() {
                return true;
            }
        };
    }

    //endregion

    //region Statistics [统计]

    private static Blocks3 classify(Terrain terrain, ProtoChunk[] chunks) {
        int minY = terrain.column().getMinBuildHeight();
        int height = terrain.column().getHeight();
        byte[] kinds = new byte[WINDOW * WINDOW * height];
        boolean[] roof = new boolean[WINDOW * WINDOW * height];
        int[][] colors = new int[2][WINDOW * height];
        int middle = WINDOW / 2;
        Map<String, long[]> ores = new ConcurrentHashMap<>();
        long[] mineshaft = new long[2];
        Map<String, Long> solids = new ConcurrentHashMap<>();
        IntStream.range(0, SIDE * SIDE).parallel().filter(TerrainAtlasSections::isInner).forEach(i -> {
            ProtoChunk chunk = chunks[i];
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            Map<Block, long[]> local = new HashMap<>();
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int cell = cell(i, dx, dz);
                    int wx = cell % WINDOW;
                    int wz = cell / WINDOW;
                    for (int y = minY; y < minY + height; y++) {
                        cursor.set(chunk.getPos().getMinBlockX() + dx, y, chunk.getPos().getMinBlockZ() + dz);
                        BlockState state = chunk.getBlockState(cursor);
                        int index = (y - minY) * WINDOW * WINDOW + cell;
                        String ore = oreName(state);
                        FluidState fluid = state.getFluidState();
                        if (ore != null) {
                            kinds[index] = ORE;
                            roof[index] = true;
                            paint(colors, wx, wz, y - minY, ORE_COLORS.getOrDefault(ore, OTHER_ORE));
                            ores.computeIfAbsent(ore, key -> new long[(height + BAND - 1) / BAND]);
                            long[] bands = ores.get(ore);
                            synchronized (bands) {
                                bands[(y - minY) / BAND]++;
                            }
                        } else if (state.isAir()) {
                            kinds[index] = VOID;
                        } else if (fluid.is(FluidTags.WATER) && !state.hasProperty(BlockStateProperties.WATERLOGGED)) {
                            kinds[index] = WATER;
                        } else if (fluid.is(FluidTags.LAVA)) {
                            kinds[index] = LAVA;
                        } else {
                            kinds[index] = SOLID;
                            roof[index] = !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)
                                    && state.isCollisionShapeFullBlock(chunk, cursor);
                            local.computeIfAbsent(state.getBlock(), block -> new long[1])[0]++;
                            if (wx == middle || wz == middle) {
                                paint(colors, wx, wz, y - minY, state.getMapColor(chunk, cursor).col);
                            }
                            if (state.is(Blocks.RAIL) || state.is(Blocks.COBWEB)) {
                                synchronized (mineshaft) {
                                    mineshaft[state.is(Blocks.RAIL) ? 0 : 1]++;
                                }
                            }
                        }
                    }
                }
            }
            local.forEach((block, count) -> solids.merge(BuiltInRegistries.BLOCK.getKey(block).toString(), count[0],
                    Long::sum));
        });
        return new Blocks3(minY, height, kinds, roof, colors, ores, mineshaft, solids);
    }

    private static void paint(int[][] colors, int x, int z, int y, int rgb) {
        int middle = WINDOW / 2;
        if (z == middle) colors[0][y * WINDOW + x] = rgb;
        if (x == middle) colors[1][y * WINDOW + z] = rgb;
    }

    private static String oreName(BlockState state) {
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (path.equals("ancient_debris")) return "debris";
        if (path.startsWith("raw_") && path.endsWith("_block")) return path.substring(4, path.length() - 6);
        if (!path.endsWith("_ore")) return null;
        String name = path.substring(0, path.length() - 4);
        if (name.startsWith("deepslate_")) name = name.substring("deepslate_".length());
        return name;
    }

    private static void statistics(Terrain terrain, Blocks3 blocks, int[] surface, boolean[] carved,
            boolean[] carvedVoxels, boolean[] canyon, long[] carvedBlocks, List<String> lines) {
        int minY = blocks.minY();
        int height = blocks.height();
        int plane = WINDOW * WINDOW;
        int bands = (height + BAND - 1) / BAND;
        long[] under = new long[bands];
        long[] voids = new long[bands];
        long[] water = new long[bands];
        long[] lava = new long[bands];
        for (int cell = 0; cell < plane; cell++) {
            for (int y = minY; y < surface[cell] && y < minY + height; y++) {
                int b = (y - minY) / BAND;
                byte kind = blocks.kinds()[(y - minY) * plane + cell];
                under[b]++;
                if (kind == VOID) voids[b]++;
                if (kind == WATER) water[b]++;
                if (kind == LAVA) lava[b]++;
            }
        }

        //region Sky [天空连通]
        byte[] kinds = blocks.kinds();
        boolean[] reached = new boolean[kinds.length];
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int cell = 0; cell < plane; cell++) {
            int index = (height - 1) * plane + cell;
            if (kinds[index] != VOID) continue;
            reached[index] = true;
            queue.enqueue(index);
        }
        while (!queue.isEmpty()) {
            int index = queue.dequeueInt();
            int y = index / plane;
            int cell = index % plane;
            int x = cell % WINDOW;
            int z = cell / WINDOW;
            if (x > 0) visit(index - 1, kinds, reached, queue);
            if (x < WINDOW - 1) visit(index + 1, kinds, reached, queue);
            if (z > 0) visit(index - WINDOW, kinds, reached, queue);
            if (z < WINDOW - 1) visit(index + WINDOW, kinds, reached, queue);
            if (y > 0) visit(index - plane, kinds, reached, queue);
            if (y < height - 1) visit(index + plane, kinds, reached, queue);
        }
        boolean[] roofed = new boolean[kinds.length];
        long voidTotal = 0;
        long voidSky = 0;
        for (int cell = 0; cell < plane; cell++) {
            boolean covered = false;
            for (int y = height - 1; y >= 0; y--) {
                int index = y * plane + cell;
                if (blocks.roof()[index]) covered = true;
                if (kinds[index] != VOID || !covered) continue;
                roofed[index] = true;
                voidTotal++;
                if (reached[index]) voidSky++;
            }
        }
        boolean[] mouth = new boolean[plane];
        boolean[] noiseMouth = new boolean[plane];
        int mouthColumns = 0;
        for (int index = 0; index < kinds.length; index++) {
            if (!roofed[index] || !reached[index]) continue;
            int cell = index % plane;
            int x = cell % WINDOW;
            int z = cell / WINDOW;
            boolean open = x > 0 && isOpenSky(index - 1, kinds, roofed, reached)
                    || x < WINDOW - 1 && isOpenSky(index + 1, kinds, roofed, reached)
                    || z > 0 && isOpenSky(index - WINDOW, kinds, roofed, reached)
                    || z < WINDOW - 1 && isOpenSky(index + WINDOW, kinds, roofed, reached);
            if (!open || mouth[cell]) continue;
            mouth[cell] = true;
            mouthColumns++;
            noiseMouth[cell] = !carvedVoxels[index];
        }
        int[] clusters = clusters(mouth);
        int[] noiseClusters = clusters(noiseMouth);
        //endregion

        //region Cavities [连通空腔] -- r6 snapshot only: 6-connected roofed void and roofed water bodies
        lines.add(r6Bodies("cavities (roofed void)", kinds, roofed, reached, VOID, plane, height, minY));
        boolean[] roofedWater = new boolean[kinds.length];
        for (int cell = 0; cell < plane; cell++) {
            boolean covered = false;
            for (int y = height - 1; y >= 0; y--) {
                int index = y * plane + cell;
                if (blocks.roof()[index]) covered = true;
                if (covered && kinds[index] == WATER) roofedWater[index] = true;
            }
        }
        lines.add(r6Bodies("underground water (roofed)", kinds, roofedWater, reached, WATER, plane, height, minY));
        boolean[] wetReached = new boolean[kinds.length];
        IntArrayFIFOQueue wetQueue = new IntArrayFIFOQueue();
        for (int cell = 0; cell < plane; cell++) {
            int index = (height - 1) * plane + cell;
            if (kinds[index] != VOID) continue;
            wetReached[index] = true;
            wetQueue.enqueue(index);
        }
        while (!wetQueue.isEmpty()) {
            int index = wetQueue.dequeueInt();
            int y = index / plane;
            int cell = index % plane;
            int x = cell % WINDOW;
            int z = cell / WINDOW;
            int[] next = {x > 0 ? index - 1 : -1, x < WINDOW - 1 ? index + 1 : -1, z > 0 ? index - WINDOW : -1,
                    z < WINDOW - 1 ? index + WINDOW : -1, y > 0 ? index - plane : -1, y < height - 1 ? index + plane : -1};
            for (int other : next) {
                if (other < 0 || wetReached[other] || (kinds[other] != VOID && kinds[other] != WATER)) continue;
                wetReached[other] = true;
                wetQueue.enqueue(other);
            }
        }
        long wetSky = 0;
        for (int index = 0; index < kinds.length; index++) if (roofed[index] && wetReached[index]) wetSky++;
        lines.add("  sky-connected share of roofed void if water were passable: %.1f%%".formatted(
                voidTotal > 0 ? 100.0 * wetSky / voidTotal : 0.0));
        long[] floors = new long[24];
        for (int cell = 0; cell < plane; cell++) {
            for (int y = 1; y < height; y++) {
                int index = y * plane + cell;
                if (!roofed[index] || kinds[index - plane] == VOID || kinds[index - plane] == SKY) continue;
                int below = surface[cell] - (minY + y);
                if (below >= 0 && below < 96) floors[below / 4]++;
            }
        }
        StringBuilder floorLine = new StringBuilder("  cave floors by depth below the pre-carve surface (4-block bins from 0):");
        for (long count : floors) floorLine.append(' ').append(count);
        lines.add(floorLine.toString());
        //endregion

        long carvedColumns = 0;
        long canyonColumns = 0;
        for (int cell = 0; cell < plane; cell++) {
            if (carved[cell]) carvedColumns++;
            if (canyon[cell]) canyonColumns++;
        }
        lines.add(("  carver columns %.2f%%, canyon columns %.2f%%; underground (roofed) void %d blocks, %.1f%% of it "
                + "sky-connected; mouths (roofed sky-connected air beside open-sky air): %d columns in %d "
                + "clusters (%d of >= 4 columns; not dug by carvers: %d clusters, %d of >= 4); mineshaft rails "
                + "%d, cobwebs %d")
                .formatted(100.0 * carvedColumns / plane, 100.0 * canyonColumns / plane, voidTotal,
                        voidTotal > 0 ? 100.0 * voidSky / voidTotal : 0.0, mouthColumns, clusters[0],
                        clusters[1], noiseClusters[0], noiseClusters[1], blocks.mineshaft()[0],
                        blocks.mineshaft()[1]));
        int highest = Integer.MIN_VALUE;
        long surfaceSum = 0;
        for (int b = 0; b < bands; b++) {
            if (under[b] > 0 && voids[b] * 200 > under[b]) highest = minY + b * BAND;
        }
        for (int cell = 0; cell < plane; cell++) surfaceSum += surface[cell];
        lines.add("  highest 8-y band with > 0.5%% void: %d; mean pre-carve surface %.1f".formatted(highest,
                (double) surfaceSum / plane));
        Map<String, Long> oreTotals = blocks.ores().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                entry -> Arrays.stream(entry.getValue()).sum(), (a, b) -> a, TreeMap::new));
        lines.add("  ores in window: " + (oreTotals.isEmpty() ? "none" : oreTotals));
        lines.add("  solid blocks (top %d): ".formatted(SOLID_LIST) + blocks.solids().entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(SOLID_LIST)
                .map(entry -> entry.getKey() + " " + entry.getValue()).collect(Collectors.joining(", ")));
        lines.add("  per 8 y (underground = at or below the pre-carve top solid): y | blocks | void% | water% | lava%"
                + " | carved% | ores");
        for (int b = 0; b < bands; b++) {
            if (under[b] == 0) continue;
            StringBuilder ore = new StringBuilder();
            for (Map.Entry<String, long[]> entry : new TreeMap<>(blocks.ores()).entrySet()) {
                if (entry.getValue()[b] > 0) ore.append(' ').append(entry.getKey()).append(' ')
                        .append(entry.getValue()[b]);
            }
            lines.add("  %4d | %8d | %5.1f | %5.1f | %5.1f | %5.1f |%s".formatted(minY + b * BAND, under[b],
                    100.0 * voids[b] / under[b], 100.0 * water[b] / under[b], 100.0 * lava[b] / under[b],
                    100.0 * carvedBlocks[b] / under[b], ore));
        }
    }

    private static void surfaceWater(Terrain terrain, Blocks3 blocks, Window window, boolean[] earlyWet,
            List<String> lines) {
        int plane = WINDOW * WINDOW;
        int height = blocks.height();
        boolean[] wet = new boolean[plane];
        int[] level = new int[plane];
        long wetColumns = 0;
        for (int cell = 0; cell < plane; cell++) {
            for (int y = height - 1; y >= 0; y--) {
                byte kind = blocks.kinds()[y * plane + cell];
                if (kind == VOID) continue;
                wet[cell] = kind == WATER;
                level[cell] = blocks.minY() + y;
                break;
            }
            if (wet[cell]) wetColumns++;
        }
        long[] real = TerrainAtlasMaps.bodies(wet, WINDOW, WINDOW, 1);
        GroundHeights heights = new GroundHeights(terrain.random().router(), blocks.minY(), blocks.minY() + height);
        int sea = terrain.generator().getSeaLevel();
        boolean[] low = new boolean[plane];
        IntStream.range(0, plane).parallel().forEach(cell -> low[cell] = heights.sample(window.x() + cell % WINDOW,
                window.z() + cell / WINDOW) < sea);
        long[] proxy = TerrainAtlasMaps.bodies(low, WINDOW, WINDOW, 1);
        long[] early = TerrainAtlasMaps.bodies(earlyWet, WINDOW, WINDOW, 1);
        long earlyColumns = 0;
        for (boolean wetColumn : earlyWet) if (wetColumn) earlyColumns++;
        double area = plane / 1e6;
        lines.add(("  surface water: %.1f%% of columns; isolated bodies under 64 blocks2 %.0f / km2 (%d bodies in "
                + "all); before water fill and features %.1f%%, %.0f / km2; ground-below-sea proxy %.0f / km2 (%d in "
                + "all)").formatted(100.0 * wetColumns / plane, real[0] / area, real[1],
                100.0 * earlyColumns / plane, early[0] / area, proxy[0] / area, proxy[1]));
        lines.add("  isolated bodies under 64 blocks2 by biome and water level (sea = top water block at y %d): %s"
                .formatted(sea - 1, smallBodySources(terrain, wet, level, window, sea)));
    }

    private static Map<String, Integer> smallBodySources(Terrain terrain, boolean[] wet, int[] level, Window window,
            int sea) {
        boolean[] seen = new boolean[wet.length];
        Map<String, Integer> sources = new TreeMap<>();
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int start = 0; start < wet.length; start++) {
            if (!wet[start] || seen[start]) continue;
            int size = 0;
            boolean edge = false;
            seen[start] = true;
            queue.enqueue(start);
            while (!queue.isEmpty()) {
                int cell = queue.dequeueInt();
                size++;
                int x = cell % WINDOW;
                int z = cell / WINDOW;
                if (x == 0 || z == 0 || x == WINDOW - 1 || z == WINDOW - 1) edge = true;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = x + d[0];
                    int nz = z + d[1];
                    if (nx < 0 || nz < 0 || nx >= WINDOW || nz >= WINDOW) continue;
                    int next = nz * WINDOW + nx;
                    if (!wet[next] || seen[next]) continue;
                    seen[next] = true;
                    queue.enqueue(next);
                }
            }
            if (edge || size >= SMALL_WATER) continue;
            int x = window.x() + start % WINDOW;
            int z = window.z() + start / WINDOW;
            String biome = terrain.generator().getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),
                    QuartPos.fromBlock(level[start]), QuartPos.fromBlock(z), terrain.random().sampler()).unwrapKey()
                    .map(key -> key.location().getPath()).orElse("?");
            String at = level[start] == sea - 1 ? "@sea" : level[start] > sea - 1 ? "@above" : "@below";
            sources.merge(biome + at, 1, Integer::sum);
        }
        return sources;
    }

    // r6 snapshot only: 6-connected bodies of one block kind inside the mask. Reports the count of bodies of >= 64
    // blocks, the volume share held by bodies of >= 10,000 blocks, the share of volume in bodies that never reach the
    // sky, and the five largest bodies with their footprint, y range and whether they touch the window side.
    private static String r6Bodies(String label, byte[] kinds, boolean[] mask, boolean[] reached, byte kind,
            int plane, int height, int minY) {
        int[] label3 = new int[kinds.length];
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        List<long[]> bodies = new ArrayList<>();
        boolean[] footprint = new boolean[plane];
        int[] touched = new int[plane];
        int touchedCount;
        long total = 0;
        for (int start = 0; start < kinds.length; start++) {
            if (!mask[start] || kinds[start] != kind || label3[start] != 0) continue;
            int id = bodies.size() + 1;
            label3[start] = id;
            queue.enqueue(start);
            long volume = 0;
            boolean sky = false;
            boolean side = false;
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            touchedCount = 0;
            while (!queue.isEmpty()) {
                int index = queue.dequeueInt();
                volume++;
                sky |= reached[index];
                int y = index / plane;
                int cell = index % plane;
                int x = cell % WINDOW;
                int z = cell / WINDOW;
                low = Math.min(low, y);
                high = Math.max(high, y);
                if (!footprint[cell]) {
                    footprint[cell] = true;
                    touched[touchedCount++] = cell;
                }
                if (x == 0 || z == 0 || x == WINDOW - 1 || z == WINDOW - 1) side = true;
                int[] next = {x > 0 ? index - 1 : -1, x < WINDOW - 1 ? index + 1 : -1, z > 0 ? index - WINDOW : -1,
                        z < WINDOW - 1 ? index + WINDOW : -1, y > 0 ? index - plane : -1,
                        y < height - 1 ? index + plane : -1};
                for (int other : next) {
                    if (other < 0 || label3[other] != 0 || !mask[other] || kinds[other] != kind) continue;
                    label3[other] = id;
                    queue.enqueue(other);
                }
            }
            for (int i = 0; i < touchedCount; i++) footprint[touched[i]] = false;
            bodies.add(new long[]{volume, touchedCount, sky ? 1 : 0, side ? 1 : 0, low, high});
            total += volume;
        }
        long big = 0;
        long sealed = 0;
        int counted = 0;
        for (long[] body : bodies) {
            if (body[0] >= 64) counted++;
            if (body[0] >= 10_000) big += body[0];
            if (body[2] == 0) sealed += body[0];
        }
        bodies.sort(Comparator.comparingLong((long[] body) -> body[0]).reversed());
        String top = bodies.stream().limit(5).map(body -> "%d (footprint %d, y %d..%d%s%s)".formatted(body[0], body[1],
                body[4] + minY, body[5] + minY, body[2] == 1 ? ", sky" : "", body[3] == 1 ? ", window side" : ""))
                .collect(Collectors.joining("; "));
        return "  %s: %d blocks in %d bodies of >= 64; %.1f%% in bodies of >= 10000, %.1f%% never reach the sky; largest: %s"
                .formatted(label, total, counted, total > 0 ? 100.0 * big / total : 0.0,
                        total > 0 ? 100.0 * sealed / total : 0.0, top.isEmpty() ? "none" : top);
    }

    private static boolean isOpenSky(int index, byte[] kinds, boolean[] roofed, boolean[] reached) {
        return kinds[index] == VOID && reached[index] && !roofed[index];
    }

    private static void visit(int index, byte[] kinds, boolean[] reached, IntArrayFIFOQueue queue) {
        if (reached[index] || kinds[index] != VOID && kinds[index] != SKY) return;
        reached[index] = true;
        queue.enqueue(index);
    }

    private static int[] clusters(boolean[] mouth) {
        int[] label = new int[mouth.length];
        int count = 0;
        int large = 0;
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        for (int start = 0; start < mouth.length; start++) {
            if (!mouth[start] || label[start] != 0) continue;
            count++;
            int size = 0;
            label[start] = count;
            queue.enqueue(start);
            while (!queue.isEmpty()) {
                int cell = queue.dequeueInt();
                size++;
                int x = cell % WINDOW;
                int z = cell / WINDOW;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        int nz = z + dz;
                        if (nx < 0 || nz < 0 || nx >= WINDOW || nz >= WINDOW) continue;
                        int next = nz * WINDOW + nx;
                        if (!mouth[next] || label[next] != 0) continue;
                        label[next] = count;
                        queue.enqueue(next);
                    }
                }
            }
            if (size >= 4) large++;
        }
        return new int[]{count, large};
    }

    //endregion

    //region Image [图]

    private static BufferedImage sections(Terrain terrain, Blocks3 blocks, int[] surface, Window window) {
        int height = blocks.height();
        int panel = WINDOW * SCALE;
        int legend = 150;
        BufferedImage image = new BufferedImage(LEFT_MARGIN + 2 * panel + GAP + legend,
                TOP_MARGIN + height * SCALE + 4, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        int middle = WINDOW / 2;
        for (int line = 0; line < 2; line++) {
            int left = LEFT_MARGIN + line * (panel + GAP);
            for (int k = 0; k < WINDOW; k++) {
                int cell = line == 0 ? middle * WINDOW + k : k * WINDOW + middle;
                for (int y = 0; y < height; y++) {
                    int index = y * WINDOW * WINDOW + cell;
                    int worldY = blocks.minY() + y;
                    int rgb = switch (blocks.kinds()[index]) {
                        case VOID -> worldY >= surface[cell] ? 0xD7E6F5 : 0x141414;
                        case WATER -> 0x325ADC;
                        case LAVA -> 0xFF6E00;
                        case ORE, SOLID -> blocks.colors()[line][y * WINDOW + k];
                        default -> 0xD7E6F5;
                    };
                    int py = TOP_MARGIN + (height - 1 - y) * SCALE;
                    for (int p = 0; p < SCALE * SCALE; p++) {
                        image.setRGB(left + k * SCALE + p % SCALE, py + p / SCALE, rgb);
                    }
                }
            }
            int seaY = TOP_MARGIN + (height - 1 - (terrain.generator().getSeaLevel() - blocks.minY())) * SCALE;
            graphics.setColor(new Color(255, 0, 0, 150));
            graphics.drawLine(left, seaY, left + panel, seaY);
        }
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        graphics.setColor(Color.BLACK);
        graphics.drawString("W-E at z %d (x %d..%d)".formatted(window.z() + middle, window.x(),
                window.x() + WINDOW - 1), LEFT_MARGIN, 14);
        graphics.drawString("N-S at x %d (z %d..%d)".formatted(window.x() + middle, window.z(),
                window.z() + WINDOW - 1), LEFT_MARGIN + panel + GAP, 14);
        for (int y = Math.floorDiv(blocks.minY(), 32) * 32; y < blocks.minY() + height; y += 32) {
            int py = TOP_MARGIN + (height - 1 - (y - blocks.minY())) * SCALE;
            if (py < TOP_MARGIN) continue;
            graphics.drawString(Integer.toString(y), 2, py + 4);
            graphics.drawLine(LEFT_MARGIN - 4, py, LEFT_MARGIN, py);
        }
        int lx = LEFT_MARGIN + 2 * panel + GAP + 10;
        int ly = TOP_MARGIN + 10;
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(new TreeMap<>(ORE_COLORS).entrySet());
        entries.add(Map.entry("other ore", OTHER_ORE));
        entries.add(Map.entry("cave void", 0x141414));
        entries.add(Map.entry("water", 0x325ADC));
        entries.add(Map.entry("lava", 0xFF6E00));
        entries.add(Map.entry("sky", 0xD7E6F5));
        for (Map.Entry<String, Integer> entry : entries) {
            graphics.setColor(new Color(entry.getValue()));
            graphics.fillRect(lx, ly, 12, 12);
            graphics.setColor(Color.BLACK);
            graphics.drawRect(lx, ly, 12, 12);
            graphics.drawString(entry.getKey(), lx + 16, ly + 11);
            ly += 16;
        }
        graphics.setColor(Color.RED);
        graphics.drawString("red line: sea level", lx, ly + 12);
        graphics.dispose();
        return image;
    }

    //endregion

    private record Terrain(ServerLevel server, RegistryAccess registries, NoiseBasedChunkGenerator generator,
                           RandomState random, LevelHeightAccessor column, Registry<Biome> biomes,
                           BiomeManager biomeManager, WaterwaysCarver carver) {}

    private record Blocks3(int minY, int height, byte[] kinds, boolean[] roof, int[][] colors, Map<String, long[]> ores,
                           long[] mineshaft, Map<String, Long> solids) {}

    /**
     * 装饰阶段的 {@link WorldGenLevel} 代理：读写落到窗口区块表，写入限当前区块（{@link #center}）±1 区块；接口默认方法
     * 照原样调用，其余未列的方法返回空值。
     */
    private static final class AtlasLevel implements InvocationHandler {

        private final Terrain terrain;
        private final Map<Long, ProtoChunk> chunks;
        private final ThreadLocal<ChunkPos> center = new ThreadLocal<>();
        private final ThreadLocal<RandomSource> random = ThreadLocal.withInitial(RandomSource::create);
        private volatile BiomeManager biomeManager;

        private AtlasLevel(Terrain terrain, Map<Long, ProtoChunk> chunks) {
            this.terrain = terrain;
            this.chunks = chunks;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Object invoke(Object proxy, Method method, Object[] arguments) throws Throwable {
            int count = arguments == null ? 0 : arguments.length;
            switch (method.getName()) {
                case "getChunk" -> {
                    if (count == 4) {
                        ProtoChunk chunk = chunks.get(ChunkPos.asLong((int) arguments[0], (int) arguments[1]));
                        if (chunk == null && (boolean) arguments[3]) {
                            throw new IllegalStateException("chunk outside the atlas window: " + arguments[0] + ", "
                                    + arguments[1]);
                        }
                        return chunk;
                    }
                }
                case "hasChunk" -> {
                    return chunks.containsKey(ChunkPos.asLong((int) arguments[0], (int) arguments[1]));
                }
                case "getBlockState" -> {
                    return blockState((BlockPos) arguments[0]);
                }
                case "getFluidState" -> {
                    return blockState((BlockPos) arguments[0]).getFluidState();
                }
                case "isStateAtPosition" -> {
                    return ((Predicate<BlockState>) arguments[1]).test(blockState((BlockPos) arguments[0]));
                }
                case "isFluidAtPosition" -> {
                    return ((Predicate<FluidState>) arguments[1]).test(blockState((BlockPos) arguments[0])
                            .getFluidState());
                }
                case "getBlockEntity" -> {
                    if (count == 1) {
                        ProtoChunk chunk = chunkAt((BlockPos) arguments[0]);
                        return chunk == null ? null : chunk.getBlockEntity((BlockPos) arguments[0]);
                    }
                }
                case "setBlock" -> {
                    if (count == 4) return setBlock((BlockPos) arguments[0], (BlockState) arguments[1]);
                }
                case "removeBlock" -> {
                    BlockPos pos = (BlockPos) arguments[0];
                    return setBlock(pos, blockState(pos).getFluidState().createLegacyBlock());
                }
                case "destroyBlock" -> {
                    BlockPos pos = (BlockPos) arguments[0];
                    return setBlock(pos, blockState(pos).getFluidState().createLegacyBlock());
                }
                case "ensureCanWrite" -> {
                    return canWrite((BlockPos) arguments[0]);
                }
                case "getHeight" -> {
                    if (count == 0) return terrain.column().getHeight();
                    if (count == 3) {
                        int x = (int) arguments[1];
                        int z = (int) arguments[2];
                        ProtoChunk chunk = chunks.get(ChunkPos.asLong(x >> 4, z >> 4));
                        return chunk == null ? terrain.column().getMinBuildHeight()
                                : chunk.getHeight((Heightmap.Types) arguments[0], x & 15, z & 15) + 1;
                    }
                }
                case "getMinBuildHeight" -> {
                    return terrain.column().getMinBuildHeight();
                }
                case "getSeaLevel" -> {
                    return terrain.generator().getSeaLevel();
                }
                case "getSeed" -> {
                    return RegionProbe.SEED;
                }
                case "getRandom" -> {
                    return random.get();
                }
                case "registryAccess" -> {
                    return terrain.registries();
                }
                case "enabledFeatures" -> {
                    return terrain.server().enabledFeatures();
                }
                case "getLevel" -> {
                    return terrain.server();
                }
                case "getServer" -> {
                    return terrain.server().getServer();
                }
                case "getBiomeManager" -> {
                    return biomeManager;
                }
                case "getNoiseBiome" -> {
                    int x = (int) arguments[0];
                    int y = (int) arguments[1];
                    int z = (int) arguments[2];
                    ProtoChunk chunk = chunks.get(ChunkPos.asLong(QuartPos.toSection(x), QuartPos.toSection(z)));
                    return chunk != null ? chunk.getNoiseBiome(x, y, z) : terrain.generator().getBiomeSource()
                            .getNoiseBiome(x, y, z, terrain.random().sampler());
                }
                case "getUncachedNoiseBiome" -> {
                    return terrain.generator().getBiomeSource().getNoiseBiome((int) arguments[0], (int) arguments[1],
                            (int) arguments[2], terrain.random().sampler());
                }
                case "getBlockTicks", "getFluidTicks" -> {
                    return BlackholeTickAccess.emptyLevelList();
                }
                case "scheduleTick", "setCurrentlyGenerating", "blockUpdated", "updateNeighborsAt", "levelEvent",
                     "gameEvent", "playSound", "addParticle" -> {
                    return null;
                }
                case "isClientSide" -> {
                    return false;
                }
                case "addFreshEntity" -> {
                    return true;
                }
                case "getWorldBorder" -> {
                    return terrain.server().getWorldBorder();
                }
                case "dimensionType" -> {
                    return terrain.server().dimensionType();
                }
                case "getLevelData" -> {
                    return terrain.server().getLevelData();
                }
                case "getLightEngine" -> {
                    return terrain.server().getLightEngine();
                }
                case "hashCode" -> {
                    return System.identityHashCode(proxy);
                }
                case "equals" -> {
                    return proxy == arguments[0];
                }
                case "toString" -> {
                    return "TerrainAtlasLevel";
                }
                default -> {
                }
            }
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, arguments);
            return empty(method.getReturnType());
        }

        private ProtoChunk chunkAt(BlockPos pos) {
            return chunks.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        }

        private BlockState blockState(BlockPos pos) {
            ProtoChunk chunk = chunkAt(pos);
            return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
        }

        private boolean canWrite(BlockPos pos) {
            ChunkPos origin = center.get();
            if (origin == null) return chunkAt(pos) != null;
            return Math.abs((pos.getX() >> 4) - origin.x) <= 1 && Math.abs((pos.getZ() >> 4) - origin.z) <= 1
                    && chunkAt(pos) != null && !terrain.column().isOutsideBuildHeight(pos);
        }

        private boolean setBlock(BlockPos pos, BlockState state) {
            if (!canWrite(pos)) return false;
            ProtoChunk chunk = chunkAt(pos);
            BlockState previous = chunk.setBlockState(pos, state, false);
            if (state.hasBlockEntity() && state.getBlock() instanceof EntityBlock entityBlock) {
                BlockEntity entity = entityBlock.newBlockEntity(pos.immutable(), state);
                if (entity != null) chunk.setBlockEntity(entity);
            } else if (previous != null && previous.hasBlockEntity()) {
                chunk.removeBlockEntity(pos);
            }
            return true;
        }

        private static Object empty(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == long.class) return 0L;
            if (type == float.class) return 0f;
            if (type == double.class) return 0.0;
            if (type == short.class) return (short) 0;
            if (type == byte.class) return (byte) 0;
            if (type == char.class) return (char) 0;
            if (type == Optional.class) return Optional.empty();
            if (type == List.class) return List.of();
            if (type == Stream.class) return Stream.empty();
            return null;
        }
    }
}
