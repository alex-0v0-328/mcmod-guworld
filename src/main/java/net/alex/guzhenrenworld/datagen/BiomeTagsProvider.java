package net.alex.guzhenrenworld.datagen;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.feature.BambooSea;
import net.alex.guzhenrenworld.feature.IntimateGrass;
import net.alex.guzhenrenworld.feature.SpiritSpring;
import net.alex.guzhenrenworld.secretrealm.SoulsunderMountain;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.PackOutput;
import net.minecraft.data.tags.TagsProvider;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.neoforged.neoforge.common.data.ExistingFileHelper;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 本模组手写的生物群系标签的唯一数据生成器；移植来的原版与通用群系标签由 {@code tools/port_terrain.py} 直接写出。
 * <ul>
 *   <li>{@link #LAND}（{@code guworld:land}）：六个地表维度能生成的全部陆地群系（{@link BiomeTable} 的陆地类），主模组的
 *       野生蛊刷怪标签按 ID 可选引用它，Gu World 改名单时主模组不必跟着改。</li>
 *   <li>元泉（{@link SpiritSpring#BIOMES}）= 原版陆地名单（{@link SpiritSpring#LAND_BIOMES}）+ {@link #LAND}；野生知心草
 *       （{@link IntimateGrass#BIOMES}）= 原版陆地名单 + 南疆与狐仙福地的陆地群系（Alex 定）。标签按群系不按维度，别的域
 *       共用这些群系时也挂上；沙漠、雪原等没有草方块处长不出。</li>
 *   <li>荡魂山的结构群系标签（{@link SoulsunderMountain#BIOMES}）是狐仙福地全部群系；只有福地的生成器放行它的结构集。</li>
 *   <li>农夫乐事气候标签（{@link WildCropClimate}）只收自制群系（竹海）：移植群系都在 Terralith 写的
 *       {@code #minecraft:is_overworld} 等标签里，农夫乐事自带的修改器已经覆盖，再挂一遍野生作物会翻倍。</li>
 *   <li>⚠ 每个注册表在同一模组的数据生成周期内只能注册一个标签 Provider；新增群系标签统一在 {@link #addTags} 中追加。
 *       移植群系不在数据生成的注册表里，靠 data 运行的 {@code --existing src/ported/resources} 校验存在。</li>
 * </ul>
 */

public class BiomeTagsProvider extends TagsProvider<Biome> {

    public static final TagKey<Biome> LAND = TagKey.create(Registries.BIOME, GuWorld.id("land"));

    public BiomeTagsProvider(PackOutput packOutput, CompletableFuture<HolderLookup.Provider> lookupProvider,
            @Nullable ExistingFileHelper existingFileHelper) {
        super(packOutput, Registries.BIOME, lookupProvider, GuWorld.MOD_ID, existingFileHelper);
    }

    @Override
    protected void addTags(HolderLookup.@NotNull Provider registries) {
        BiomeTable table = BiomeTable.read();
        Set<ResourceLocation> land = new TreeSet<>();
        Regions.ALL.forEach(region -> land.addAll(table.getLand(region)));
        TagAppender<Biome> landTag = tag(LAND);
        land.forEach(biome -> landTag.add(getKey(biome)));
        TagAppender<Biome> spiritSpring = tag(SpiritSpring.BIOMES);
        SpiritSpring.LAND_BIOMES.forEach(spiritSpring::add);
        spiritSpring.addTag(LAND);
        Set<ResourceKey<Biome>> grassland = new LinkedHashSet<>(SpiritSpring.LAND_BIOMES);
        for (Region region : new Region[] {Regions.SOUTHERN_BORDER, Regions.BLISSFUL_LAND}) {
            table.getLand(region).stream().sorted().map(BiomeTagsProvider::getKey).forEach(grassland::add);
        }
        TagAppender<Biome> intimateGrass = tag(IntimateGrass.BIOMES);
        grassland.forEach(intimateGrass::add);
        TagAppender<Biome> mountain = tag(SoulsunderMountain.BIOMES);
        Regions.BLISSFUL_LAND.roster().stream().sorted(Comparator.naturalOrder()).map(BiomeTagsProvider::getKey)
                .forEach(mountain::add);
        for (WildCropClimate climate : WildCropClimate.values()) {
            TagAppender<Biome> crops = tag(climate.tag());
            if (climate == WildCropClimate.WET) crops.add(BambooSea.BIOME);
        }
    }

    private static ResourceKey<Biome> getKey(ResourceLocation biome) {
        return ResourceKey.create(Registries.BIOME, biome);
    }
}
