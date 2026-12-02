package net.alex.guzhenrenworld.datagen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import net.alex.guzhenrenworld.SurfaceDimensionTypes;
import net.alex.guzhenrenworld.dimension.RegionGenerator;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.data.CachedOutput;
import net.minecraft.data.DataProvider;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * 四域与狐仙福地的维度 JSON（{@code data/guworld/dimension/<名>.json}）生成器：生成器 {@code guworld:region}、共用噪声设置
 * {@code guworld:terrain}、按名单换好的群系表（{@link BiomeTable#getMapped}），疆域与结构集白名单取自
 * {@link Regions}。
 * <ul>
 *   <li>不走 {@code DatapackProvider}：移植群系不在数据生成的注册表里，按对象编码时找不到；这里直接写 JSON。</li>
 *   <li>维度类型：福地 {@code guworld:blissful_land}，四域 {@code guworld:region}（{@link SurfaceDimensionTypes#REGION}）。</li>
 * </ul>
 */

public final class RegionDimensions implements DataProvider {

    private final PackOutput.PathProvider paths;

    public RegionDimensions(PackOutput output) {
        this.paths = output.createPathProvider(PackOutput.Target.DATA_PACK, "dimension");
    }

    @Override
    public @NotNull CompletableFuture<?> run(@NotNull CachedOutput output) {
        BiomeTable table = BiomeTable.read();
        return CompletableFuture.allOf(Regions.GENERATED.stream().map(region -> DataProvider.saveStable(output,
                getDimension(region, table), paths.json(region.level().location())))
                .toArray(CompletableFuture[]::new));
    }

    private static JsonObject getDimension(Region region, BiomeTable table) {
        JsonObject biomes = new JsonObject();
        biomes.addProperty("type", "minecraft:multi_noise");
        biomes.add("biomes", table.getMapped(region));
        JsonObject generator = new JsonObject();
        generator.addProperty("type", RegionGenerator.ID.toString());
        generator.addProperty("settings", "guworld:terrain");
        if (region.halfSizeChunks() > 0) generator.addProperty("half_size_chunks", region.halfSizeChunks());
        JsonArray structureSets = new JsonArray();
        region.structureSets().stream().map(ResourceLocation::toString).forEach(structureSets::add);
        if (!structureSets.isEmpty()) generator.add("structure_sets", structureSets);
        generator.add("biome_source", biomes);
        JsonObject dimension = new JsonObject();
        dimension.addProperty("type", (region.level() == BlissfulLandFoxImmortal.LEVEL
                ? BlissfulLandFoxImmortal.DIMENSION_TYPE : SurfaceDimensionTypes.REGION).location().toString());
        dimension.add("generator", generator);
        return dimension;
    }

    @Override
    public @NotNull String getName() {
        return "Gu World region dimensions";
    }
}
