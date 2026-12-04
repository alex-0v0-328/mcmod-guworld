package net.alex.guzhenrenworld.gametest;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 每个维度的生成器都排得出地物顺序：原版默认预设的三界加数据包 {@code dimension/} 下的维度（GameTest 服务端只建平坦
 * 三界，这里照 JSON 现建生成器），取生成器自己的 {@code featuresPerStep}（区块走到地物阶段才首次计算）。群系修改器
 * 追加后各群系的地物先后相反或同一步重复即成环，那个维度生成地物时崩溃。只含两仓的数据；农夫乐事等整合包模组追加的
 * 地物不在其内，见 {@code pureTest} {@code WildCropModifierTest}。
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FeatureOrderGameTests {

    private FeatureOrderGameTests() {}

    @GameTest(template = "empty9x9x9")
    public static void everyDimensionSortsItsFeatures(GameTestHelper helper) {
        Map<ResourceLocation, ChunkGenerator> generators = readGenerators(helper);
        helper.assertTrue(generators.keySet().containsAll(Regions.ALL.stream().map(region -> region.level().location())
                .toList()), "the surface dimensions are not all read: " + generators.keySet());
        Field field;
        try {
            field = ChunkGenerator.class.getDeclaredField("featuresPerStep");
            field.setAccessible(true);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("cannot read the feature order of a chunk generator", exception);
        }
        List<String> broken = new ArrayList<>();
        for (Map.Entry<ResourceLocation, ChunkGenerator> entry : generators.entrySet()) {
            try {
                ((Supplier<?>) field.get(entry.getValue())).get();
            } catch (IllegalAccessException exception) {
                throw new IllegalStateException("cannot read the feature order of a chunk generator", exception);
            } catch (RuntimeException exception) {
                broken.add(entry.getKey() + ": " + exception.getMessage());
            }
        }
        helper.assertTrue(broken.isEmpty(), String.join("; ", broken));
        helper.succeed();
    }

    private static Map<ResourceLocation, ChunkGenerator> readGenerators(GameTestHelper helper) {
        RegistryAccess registries = helper.getLevel().registryAccess();
        Map<ResourceLocation, ChunkGenerator> generators = new TreeMap<>();
        registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL).createWorldDimensions()
                .dimensions().forEach((key, stem) -> generators.put(key.location(), stem.generator()));
        Map<ResourceLocation, Resource> files = helper.getLevel().getServer().getResourceManager()
                .listResources("dimension", file -> file.getPath().endsWith(".json"));
        for (Map.Entry<ResourceLocation, Resource> file : files.entrySet()) {
            String path = file.getKey().getPath();
            ResourceLocation level = file.getKey().withPath(path.substring("dimension/".length(), path.length() - 5));
            try (Reader reader = file.getValue().openAsReader()) {
                generators.put(level, LevelStem.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, registries),
                        JsonParser.parseReader(reader)).getOrThrow(message ->
                        new IllegalStateException(level + " level stem: " + message)).generator());
            } catch (IOException exception) {
                throw new IllegalStateException("cannot read " + file.getKey(), exception);
            }
        }
        return generators;
    }
}
