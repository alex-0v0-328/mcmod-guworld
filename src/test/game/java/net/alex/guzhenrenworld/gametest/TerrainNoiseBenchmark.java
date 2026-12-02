package net.alex.guzhenrenworld.gametest;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.mixin.RandomStateAccessor;
import net.alex.guzhenrenworld.terrain.ColumnMemo;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

/**
 * 地形噪声基准（按需开启）：同机比原版主世界与移植地形（中州旋钮）的噪声填充与 {@code NoiseChunk} 构建开销。
 * <ul>
 *   <li>开关：JVM 参数 {@code -Dguworld.noiseBenchmark=true}；不设则不生成测试。</li>
 *   <li>测法：种子 12345，8×8 共 64 区块（间隔 64 区块），只调 {@code fillFromNoise}（无混合、无结构）；每种配置预热 2 轮、
 *       计时 3 轮，在 {@code check.log} 记每轮 ms/区块、最快一轮、{@code NoiseChunk.forChunk} 单独构建的 ms/区块、群系阶段
 *       （{@code createBiomes}，含建 {@code NoiseChunk} 与缓存气候取样器）ms/区块、
 *       气候取样器单点 µs（{@code /locate biome} 与群系源走它，2 万点）、{@code getBaseHeight} 单列 ms（64 列）与
 *       {@code WORLD_SURFACE_WG} 指纹（三轮指纹不一致才败）。</li>
 *   <li>配置：{@code vanilla}（原版 {@code minecraft:overworld} 噪声设置），再按 {@code terrain.Regions#ALL} 逐个维度
 *       （{@code guworld:terrain} 接上该维度的旋钮与种子盐，竖直单元 4 格、地下河与熔岩隧道全开，Alex 定）。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
public final class TerrainNoiseBenchmark {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SWITCH = "guworld.noiseBenchmark";
    private static final int GRID = 8;
    private static final int SPACING = 64;
    private static final int ORIGIN = (1 - GRID) * SPACING / 2;
    private static final int WARMUP_ROUNDS = 2;
    private static final int ROUNDS = 3;
    private static final long SEED = 12345L;
    private static final int CLIMATE_SAMPLES = 20_000;
    private static final ResourceKey<NoiseGeneratorSettings> TERRAIN =
            GuWorld.key(Registries.NOISE_SETTINGS, "terrain");

    private TerrainNoiseBenchmark() {}

    @GameTestGenerator
    public static List<TestFunction> generateBenchmark() {
        if (!Boolean.getBoolean(SWITCH)) return List.of();
        return List.of(new TestFunction("noiseBenchmark", "terrainnoisebenchmark",
                GuWorld.MOD_ID + ":empty9x9x9", 400, 0, true, TerrainNoiseBenchmark::measure));
    }

    private static void measure(GameTestHelper helper) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        Registry<NoiseGeneratorSettings> settings = registries.registryOrThrow(Registries.NOISE_SETTINGS);
        HolderGetter<NormalNoise.NoiseParameters> noises = registries.lookupOrThrow(Registries.NOISE);
        NoiseGeneratorSettings vanilla = settings.getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        NoiseGeneratorSettings terrain = settings.getOrThrow(TERRAIN);
        boolean stable = run(helper, "vanilla", vanilla, RandomState.create(vanilla, noises, SEED));
        for (Region region : Regions.ALL) {
            RandomState random = Regions.createRandomState(region.level(), terrain, noises, SEED);
            ((RandomStateAccessor) (Object) random).guworld$setSampler(ColumnMemo.getSampler(random));
            stable &= run(helper, region.name(), terrain, random);
        }
        helper.assertTrue(stable, "a configuration filled different surfaces in different rounds");
        helper.succeed();
    }

    private static boolean run(GameTestHelper helper, String name, NoiseGeneratorSettings settings,
            RandomState random) {
        Registry<Biome> biomes = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        Holder<Biome> plains = biomes.getHolderOrThrow(Biomes.PLAINS);
        NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(new FixedBiomeSource(plains),
                Holder.direct(settings));
        for (int round = 0; round < WARMUP_ROUNDS; round++) fill(generator, random, biomes, settings);
        long[] fingerprints = new long[ROUNDS];
        double[] millis = new double[ROUNDS];
        for (int round = 0; round < ROUNDS; round++) {
            long started = System.nanoTime();
            fingerprints[round] = fill(generator, random, biomes, settings);
            millis[round] = (System.nanoTime() - started) / 1e6 / (GRID * GRID);
        }
        double build = build(random, biomes, settings);
        double climate = sampleClimate(random);
        double biomeStage = createBiomes(generator, random, biomes, settings);
        double height = sampleHeight(generator, random, settings);
        LOGGER.info("terrain noise fill {}: {} chunks, ms per chunk {}, best {}, noise chunk build {} ms, "
                        + "biomes {} ms, climate sample {} µs, base height {} ms, fingerprint {}", name, GRID * GRID,
                Arrays.stream(millis).mapToObj("%.1f"::formatted).toList(),
                "%.1f".formatted(Arrays.stream(millis).min().orElseThrow()), "%.2f".formatted(build),
                "%.2f".formatted(biomeStage), "%.1f".formatted(climate), "%.2f".formatted(height), Long.toHexString(fingerprints[0]));
        return Arrays.stream(fingerprints).allMatch(value -> value == fingerprints[0]);
    }


    private static double createBiomes(NoiseBasedChunkGenerator generator, RandomState random,
            Registry<Biome> biomes, NoiseGeneratorSettings settings) {
        long elapsed = 0;
        for (int round = 0; round < WARMUP_ROUNDS + ROUNDS; round++) {
            for (int i = 0; i < GRID * GRID; i++) {
                ProtoChunk chunk = createChunk(i, biomes, settings);
                long started = System.nanoTime();
                generator.createBiomes(random, Blender.empty(), EMPTY, chunk).join();
                if (round >= WARMUP_ROUNDS) elapsed += System.nanoTime() - started;
            }
        }
        return elapsed / 1e6 / (ROUNDS * GRID * GRID);
    }

    private static double sampleClimate(RandomState random) {
        Climate.Sampler sampler = random.sampler();
        long checksum = 0;
        for (int i = 0; i < CLIMATE_SAMPLES; i++) checksum += sampler.sample(i * 37, 16, i * 53).temperature();
        long started = System.nanoTime();
        for (int i = 0; i < CLIMATE_SAMPLES; i++) checksum += sampler.sample(i * 41, 16, -i * 29).temperature();
        if (checksum == Long.MIN_VALUE) LOGGER.info("checksum {}", checksum);
        return (System.nanoTime() - started) / 1e3 / CLIMATE_SAMPLES;
    }

    private static double sampleHeight(NoiseBasedChunkGenerator generator, RandomState random,
            NoiseGeneratorSettings settings) {
        NoiseSettings noise = settings.noiseSettings();
        LevelHeightAccessor heights = LevelHeightAccessor.create(noise.minY(), noise.height());
        long started = System.nanoTime();
        for (int i = 0; i < GRID * GRID; i++) {
            generator.getBaseHeight(ORIGIN * 16 + i % GRID * 1024, ORIGIN * 16 + i / GRID * 1024,
                    Heightmap.Types.WORLD_SURFACE_WG, heights, random);
        }
        return (System.nanoTime() - started) / 1e6 / (GRID * GRID);
    }

    private static double build(RandomState random, Registry<Biome> biomes, NoiseGeneratorSettings settings) {
        Aquifer.FluidStatus water = new Aquifer.FluidStatus(settings.seaLevel(), Blocks.WATER.defaultBlockState());
        Aquifer.FluidPicker fluids = (x, y, z) -> water;
        long elapsed = 0;
        for (int round = 0; round < WARMUP_ROUNDS + ROUNDS; round++) {
            for (int i = 0; i < GRID * GRID; i++) {
                ProtoChunk chunk = createChunk(i, biomes, settings);
                long started = System.nanoTime();
                NoiseChunk.forChunk(chunk, random, Beardifier.forStructuresInChunk(EMPTY, chunk.getPos()), settings,
                        fluids, Blender.empty());
                if (round >= WARMUP_ROUNDS) elapsed += System.nanoTime() - started;
            }
        }
        return elapsed / 1e6 / (ROUNDS * GRID * GRID);
    }

    private static ProtoChunk createChunk(int index, Registry<Biome> biomes, NoiseGeneratorSettings settings) {
        NoiseSettings noise = settings.noiseSettings();
        return new ProtoChunk(new ChunkPos(ORIGIN + index % GRID * SPACING, ORIGIN + index / GRID * SPACING),
                UpgradeData.EMPTY, LevelHeightAccessor.create(noise.minY(), noise.height()), biomes, null);
    }

    private static long fill(NoiseBasedChunkGenerator generator, RandomState random, Registry<Biome> biomes,
            NoiseGeneratorSettings settings) {
        long fingerprint = 1;
        for (int i = 0; i < GRID * GRID; i++) {
            ProtoChunk chunk = createChunk(i, biomes, settings);
            generator.fillFromNoise(Blender.empty(), random, EMPTY, chunk).join();
            for (int j = 0; j < 256; j++) {
                fingerprint = fingerprint * 31 + chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, j & 15, j >> 4);
            }
        }
        return fingerprint;
    }

    private static final StructureManager EMPTY = new StructureManager(null, null, null) {

        @Override
        public @NotNull List<StructureStart> startsForStructure(@NotNull ChunkPos position,
                @NotNull Predicate<Structure> predicate) {
            return List.of();
        }
    };
}
