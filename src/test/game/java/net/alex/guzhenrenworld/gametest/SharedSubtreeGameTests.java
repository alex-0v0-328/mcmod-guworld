package net.alex.guzhenrenworld.gametest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.terrain.Regions;
import net.alex.guzhenrenworld.terrain.SharedSubtree;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.NotNull;

/**
 * {@link SharedSubtree} 的回归：带共享包装的移植路由建 {@code NoiseChunk} 时，插值器个数须与剥掉包装的同结构路由相同。
 * <ul>
 *   <li>来由：{@code NoiseChunk} 对已映射的路由再 {@code mapAll} 一遍并按相等去重；原版 {@code Clamp} 等节点每次都新建，
 *       包装若只按身份认「子树没变」，第二遍会拿到新身份，最终密度的插值器建两份，第一份没人读却每个切片照填。</li>
 *   <li>群系阶段 {@code cachedClimateSampler} 对六个气候参数各用一个新访问者再映射一遍：列缓存（{@code flat_cache}、
 *       {@code cache_2d}）个数也须与剥掉包装的同结构路由相同。</li>
 * </ul>
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SharedSubtreeGameTests {

    private static final long SEED = 12345L;

    private SharedSubtreeGameTests() {}

    @GameTest(template = "empty9x9x9")
    public static void noiseChunkBuildsEachInterpolatorOnce(GameTestHelper helper) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        NoiseGeneratorSettings terrain = registries.registryOrThrow(Registries.NOISE_SETTINGS)
                .getOrThrow(GuWorld.key(Registries.NOISE_SETTINGS, "terrain"));
        NoiseGeneratorSettings wired = Regions.getWired(terrain, Regions.CENTRAL);
        NoiseGeneratorSettings plain = strip(wired);
        int shared = countInterpolators(helper, wired);
        int stripped = countInterpolators(helper, plain);
        helper.assertTrue(shared == stripped, "a noise chunk builds " + shared + " interpolators with shared subtrees "
                + "and " + stripped + " without them");
        helper.succeed();
    }

    @GameTest(template = "empty9x9x9")
    public static void climateSamplerAddsNoDuplicateCaches(GameTestHelper helper) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        NoiseGeneratorSettings terrain = registries.registryOrThrow(Registries.NOISE_SETTINGS)
                .getOrThrow(GuWorld.key(Registries.NOISE_SETTINGS, "terrain"));
        NoiseGeneratorSettings wired = Regions.getWired(terrain, Regions.CENTRAL);
        NoiseGeneratorSettings plain = strip(wired);
        int shared = countCaches(helper, wired);
        int stripped = countCaches(helper, plain);
        helper.assertTrue(shared == stripped, "a noise chunk and its climate sampler hold " + shared
                + " column caches with shared subtrees and " + stripped + " without them");
        helper.succeed();
    }

    private static NoiseGeneratorSettings strip(NoiseGeneratorSettings settings) {
        return withRouter(settings, settings.noiseRouter().mapAll(new DensityFunction.Visitor() {

            @Override
            public @NotNull DensityFunction apply(@NotNull DensityFunction function) {
                return function instanceof SharedSubtree shared ? shared.argument() : function;
            }
        }));
    }

    @SuppressWarnings("deprecation")
    private static NoiseGeneratorSettings withRouter(NoiseGeneratorSettings settings,
            NoiseRouter router) {
        return new NoiseGeneratorSettings(settings.noiseSettings(), settings.defaultBlock(), settings.defaultFluid(),
                router, settings.surfaceRule(), settings.spawnTarget(), settings.seaLevel(),
                settings.disableMobGeneration(), settings.aquifersEnabled(), settings.oreVeinsEnabled(),
                settings.useLegacyRandomSource());
    }

    private static int countCaches(GameTestHelper helper, NoiseGeneratorSettings settings) {
        RandomState random = RandomState.create(settings,
                helper.getLevel().registryAccess().lookupOrThrow(Registries.NOISE), SEED);
        NoiseChunk noise = createNoiseChunk(helper, settings, random);
        try {
            Method sampler = NoiseChunk.class.getDeclaredMethod("cachedClimateSampler", NoiseRouter.class, List.class);
            sampler.setAccessible(true);
            sampler.invoke(noise, random.router(), List.of());
            Field field = NoiseChunk.class.getDeclaredField("wrapped");
            field.setAccessible(true);
            return (int) ((Map<?, ?>) field.get(noise)).values().stream().map(value -> value.getClass().getSimpleName())
                    .filter(name -> name.equals("FlatCache") || name.equals("Cache2D")).count();
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("cannot read the caches of a noise chunk", exception);
        }
    }

    private static NoiseChunk createNoiseChunk(GameTestHelper helper, NoiseGeneratorSettings settings,
            RandomState random) {
        Registry<Biome> biomes = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        ProtoChunk chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY,
                LevelHeightAccessor.create(settings.noiseSettings().minY(), settings.noiseSettings().height()), biomes,
                null);
        Aquifer.FluidStatus water = new Aquifer.FluidStatus(settings.seaLevel(), Blocks.WATER.defaultBlockState());
        return NoiseChunk.forChunk(chunk, random, Beardifier.forStructuresInChunk(EMPTY, chunk.getPos()),
                settings, (x, y, z) -> water, Blender.empty());
    }

    private static int countInterpolators(GameTestHelper helper, NoiseGeneratorSettings settings) {
        RandomState random = RandomState.create(settings,
                helper.getLevel().registryAccess().lookupOrThrow(Registries.NOISE), SEED);
        NoiseChunk noise = createNoiseChunk(helper, settings, random);
        try {
            Field field = NoiseChunk.class.getDeclaredField("interpolators");
            field.setAccessible(true);
            return ((List<?>) field.get(noise)).size();
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("cannot read the interpolators of a noise chunk", exception);
        }
    }

    private static final StructureManager EMPTY = new StructureManager(null, null, null) {

        @Override
        public @NotNull List<StructureStart> startsForStructure(@NotNull ChunkPos position,
                @NotNull Predicate<Structure> predicate) {
            return List.of();
        }
    };
}
