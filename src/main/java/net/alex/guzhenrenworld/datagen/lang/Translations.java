package net.alex.guzhenrenworld.datagen.lang;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.TreasureYellowHeaven;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandFoxImmortal;
import net.alex.guzhenrenworld.feature.BambooSea;
import net.alex.guzhenrenworld.terrain.Region;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.dimension.LevelStem;
import net.neoforged.neoforge.common.data.LanguageProvider;

/**
 * 本模组简、繁中文翻译表的统一数据生成器；游戏内文本只有中文，英文只留在翻译键里。
 * <ul>
 *   <li>每种 {@link Language} 各自实例化并运行一次，共享同一套词条注册逻辑以保证各语言键集合严格一致：{@code en_us} 与
 *       {@code zh_cn} 写出同一份简体文本（原版只回退到 {@code en_us}，非中文客户端由此显示简体），{@code zh_tw} 与
 *       {@code zh_hk} 写出简体经 {@link TraditionalGlyphs#convert} 自动转换字形的繁体文本。</li>
 *   <li>所有翻译键均通过 {@link #getLanguageKey} 由对应的 {@link ResourceKey} 动态派生，不使用硬编码字符串，避免资源改
 *       名后残留悬空翻译键。</li>
 *   <li>移植群系的名字取 Terralith 自带简体译名（{@code src/ported/biome_names.json}），四域名单里的由 Alex 定的名字
 *       （{@link #NAMED}，旧四域定下的）覆盖之；{@code alpine_highlands} 南疆定「高山草甸」、北原定「高寒高地」，现两域
 *       共用一个群系，暂取前者，待 Alex 定。</li>
 *   <li>{@link #addDimensionName} 同时写出原版维度名与 Traveler's Titles 标题，{@link #addTitleColor} 按该模组约定写出
 *       不带 {@code #} 的 6 位小写十六进制颜色值；{@link #addBiomes} 按顺序或按各域 {@link BiomeName} 列表写出群系译
 *       名，宝黄天（{@link TreasureYellowHeaven}）的唯一群系直接沿用维度名称。</li>
 *   <li>⚠ 简体中文为手写权威定稿；若 {@link #addBiomes} 传入的译名数与群系数量不匹配，或简体文本包含
 *       {@link TraditionalGlyphs} 未收录的新汉字，都会在 {@code runData} 阶段直接抛错失败。</li>
 * </ul>
 */

public class Translations extends LanguageProvider {

    public static final String PORTED_PROPERTY = "guworld.ported";
    private static final Map<String, String> NAMED = Map.ofEntries(
            Map.entry("haze_mountain", "雾山"),
            Map.entry("cloud_forest", "云雾林"),
            Map.entry("rocky_mountains", "裸岩峰"),
            Map.entry("emerald_peaks", "翠峰"),
            Map.entry("jungle_mountains", "丛林山"),
            Map.entry("painted_mountains", "彩岩山"),
            Map.entry("granite_cliffs", "花岗岩崖"),
            Map.entry("alpine_highlands", "高山草甸"),
            Map.entry("yosemite_cliffs", "嶂石岩"),
            Map.entry("stony_spires", "喀斯特峰林"),
            Map.entry("highlands", "高原"),
            Map.entry("forested_highlands", "林间高原"),
            Map.entry("tropical_jungle", "雨林"),
            Map.entry("sakura_grove", "桃林"),
            Map.entry("orchid_swamp", "兰花沼泽"),
            Map.entry("yellowstone", "热海"),
            Map.entry("ancient_sands", "古沙海"),
            Map.entry("desert_canyon", "沙漠峡谷"),
            Map.entry("desert_oasis", "绿洲"),
            Map.entry("red_oasis", "红绿洲"),
            Map.entry("desert_spires", "沙漠石柱"),
            Map.entry("gravel_desert", "戈壁"),
            Map.entry("lush_desert", "疏林沙漠"),
            Map.entry("sandstone_valley", "砂岩谷"),
            Map.entry("arid_highlands", "旱原高地"),
            Map.entry("white_mesa", "白台地"),
            Map.entry("bryce_canyon", "石林峡谷"),
            Map.entry("hot_shrubland", "热灌丛"),
            Map.entry("brushland", "荆丛地"),
            Map.entry("mirage_isles", "蜃岛"),
            Map.entry("volcanic_peaks", "火山峰"),
            Map.entry("volcanic_crater", "火山口"),
            Map.entry("basalt_cliffs", "玄武岩崖"),
            Map.entry("white_cliffs", "白崖"),
            Map.entry("deep_warm_ocean", "深暖海"),
            Map.entry("gravel_beach", "砾滩"),
            Map.entry("steppe", "干草原"),
            Map.entry("cold_shrubland", "寒灌丛"),
            Map.entry("wintry_lowlands", "寒原低地"),
            Map.entry("wintry_forest", "寒林"),
            Map.entry("siberian_taiga", "西伯利亚针叶林"),
            Map.entry("birch_taiga", "桦木针叶林"),
            Map.entry("shield", "地盾"),
            Map.entry("snowy_shield", "雪地盾"),
            Map.entry("ice_marsh", "冰沼"),
            Map.entry("frozen_cliffs", "冰崖"),
            Map.entry("glacial_chasm", "冰川裂谷"));
    private final Language language;

    public enum Language { EN_US, ZH_CN, ZH_TW, ZH_HK }

    public Translations(PackOutput packOutput, Language language) {
        super(packOutput, GuWorld.MOD_ID, language.name().toLowerCase(Locale.ROOT));
        this.language = language;
    }

    @Override
    protected void addTranslations() {
        addDimensionName(TreasureYellowHeaven.LEVEL_STEM, "宝黄天");
        addTitleColor(TreasureYellowHeaven.LEVEL_STEM, TreasureYellowHeaven.COLOR);
        addBiomes(List.of(TreasureYellowHeaven.BIOME), "宝黄天");
        addDimensionName(BlissfulLandFoxImmortal.LEVEL_STEM, BlissfulLandFoxImmortal.TITLE);
        addTitleColor(BlissfulLandFoxImmortal.LEVEL_STEM, BlissfulLandFoxImmortal.COLOR);
        addBiomes(List.of(BambooSea.BIOME), "竹海");
        for (Region region : Regions.GENERATED) {
            if (region == Regions.BLISSFUL_LAND) continue;
            addDimensionName(ResourceKey.create(Registries.LEVEL_STEM, region.level().location()), region.title());
        }
        getPortedNames().forEach((biome, simplified) -> add(biome.toLanguageKey("biome"),
                getRendering(NAMED.getOrDefault(biome.getPath(), simplified))));
    }


    private static Map<ResourceLocation, String> getPortedNames() {
        String root = System.getProperty(PORTED_PROPERTY);
        if (root == null) throw new IllegalStateException("system property " + PORTED_PROPERTY + " is not set");
        Path file = Path.of(root, "biome_names.json");
        Map<ResourceLocation, String> names = new TreeMap<>();
        try {
            JsonParser.parseString(Files.readString(file)).getAsJsonObject().entrySet()
                    .forEach(entry -> names.put(ResourceLocation.parse(entry.getKey()),
                            entry.getValue().getAsString()));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot read " + file, exception);
        }
        return names;
    }

    private void addDimensionName(ResourceKey<LevelStem> dimension, String simplified) {
        String name = getRendering(simplified);
        add(getLanguageKey("dimension", dimension), name);
        add(getLanguageKey("travelerstitles", dimension), name);
    }

    private void addTitleColor(ResourceKey<LevelStem> dimension, int color) {
        add(getLanguageKey("travelerstitles", dimension) + ".color", "%06x".formatted(color));
    }

    private void addBiomes(List<ResourceKey<Biome>> biomes, String... simplified) {
        if (simplified.length != biomes.size()) {
            throw new IllegalArgumentException(simplified.length + " names for the " + biomes.size()
                    + " biomes " + biomes + ": each biome takes one Simplified name");
        }
        for (int index = 0; index < biomes.size(); index++) {
            add(getLanguageKey("biome", biomes.get(index)), getRendering(simplified[index]));
        }
    }

    private String getRendering(String simplified) {
        return switch (language) {
            case EN_US, ZH_CN -> simplified;
            case ZH_TW, ZH_HK -> TraditionalGlyphs.convert(simplified);
        };
    }

    private static String getLanguageKey(String type, ResourceKey<?> key) {
        return key.location().toLanguageKey(type);
    }
}
