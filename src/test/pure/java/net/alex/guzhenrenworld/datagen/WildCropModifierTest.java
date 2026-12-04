package net.alex.guzhenrenworld.datagen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 给农夫乐事作物丛的群系修改器与农夫乐事自带的同路径（{@code farmersdelight:patch_<名>} 由 {@code farmersdelight:<名>}
 * 追加），两份修改器排序相邻，作物丛在每个群系里落在同一位置；路径不同时南疆生成地物崩溃（地物顺序成环），见
 * {@link WildCropClimate}。
 */

class WildCropModifierTest {

    private static final String MODIFIERS = "data/guworld/neoforge/biome_modifier";
    private static final String CROP = "farmersdelight:patch_";

    @Test
    void cropModifiersShareFarmersDelightPaths() throws IOException, URISyntaxException {
        URL folder = WildCropModifierTest.class.getClassLoader().getResource(MODIFIERS);
        assertNotNull(folder, MODIFIERS + " is not on the test classpath");
        Path root = Path.of(folder.toURI());
        List<String> crops = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(file -> file.toString().endsWith(".json")).sorted().toList()) {
                String name = root.relativize(path).toString().replace('\\', '/').replaceAll("\\.json$", "");
                for (String feature : readFeatures(path)) {
                    if (!feature.startsWith(CROP)) continue;
                    crops.add(feature);
                    assertEquals(feature.substring(CROP.length()), name, feature + " is added by guworld:" + name
                            + ", not under Farmer's Delight's own modifier path");
                }
            }
        }
        assertFalse(crops.isEmpty(), "no modifier adds a Farmer's Delight crop patch");
    }

    private static List<String> readFeatures(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path)) {
            JsonObject modifier = JsonParser.parseReader(reader).getAsJsonObject();
            JsonElement features = modifier.get("features");
            if (features == null) return List.of();
            if (features.isJsonPrimitive()) return List.of(features.getAsString());
            List<String> ids = new ArrayList<>();
            features.getAsJsonArray().forEach(feature -> ids.add(feature.getAsString()));
            return ids;
        }
    }
}
