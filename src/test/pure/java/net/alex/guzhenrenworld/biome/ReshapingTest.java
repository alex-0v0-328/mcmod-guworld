package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 关河谷的样条手术测试：山脊坐标的样条里 |位置| ≤ 0.03 的点取同侧最近外侧点的值、导数置 0，嵌套样条一样改；别的坐标与
 * 群系参数函数不动。
 */
class ReshapingTest {

    private static final String SPLINE = """
            {"type": "minecraft:spline", "spline": {"coordinate": "guworld:terrain/tectonic/noise/continent/ridges",
              "points": [
                {"location": -0.1, "value": 0.01, "derivative": 0.0},
                {"location": -0.03, "value": -0.06, "derivative": 0.5},
                {"location": 0.03, "value": -0.06, "derivative": 0.5},
                {"location": 0.075, "value": {"coordinate": "guworld:terrain/tectonic/noise/continent/ridges_folded",
                  "points": [{"location": 0.0, "value": -0.1, "derivative": 0.0},
                             {"location": 0.15, "value": 0.15, "derivative": 0.0}]}, "derivative": 0.0},
                {"location": 0.5, "value": 0.3, "derivative": 0.0}]}}""";

    @Test
    void valleyPointsTakeTheNearestOuterPointOnTheirSide() {
        JsonElement filled = Reshaping.fillValleys("terrain_spline/offset/continents", JsonParser.parseString(SPLINE));
        var points = filled.getAsJsonObject().getAsJsonObject("spline").getAsJsonArray("points");
        assertEquals(0.01, points.get(1).getAsJsonObject().get("value").getAsDouble(), 1e-9);
        assertEquals(0.0, points.get(1).getAsJsonObject().get("derivative").getAsDouble(), 1e-9);
        assertEquals(points.get(3).getAsJsonObject().get("value"), points.get(2).getAsJsonObject().get("value"),
                "the +0.03 point copies the nested spline at +0.075");
        var nested = points.get(3).getAsJsonObject().getAsJsonObject("value").getAsJsonArray("points");
        assertEquals(0.15, nested.get(0).getAsJsonObject().get("value").getAsDouble(), 1e-9,
                "a valley point with no 0.07-0.1 neighbour takes the nearest outer one");
    }

    @Test
    void biomeParametersAndOtherCoordinatesStay() {
        JsonElement spline = JsonParser.parseString(SPLINE);
        assertEquals(spline, Reshaping.fillValleys("biome_parameter/ridges", spline));
        JsonElement other = JsonParser.parseString(SPLINE.replace("continent/ridges\"", "island/ridges\""));
        assertEquals(other.getAsJsonObject().getAsJsonObject("spline").getAsJsonArray("points").get(1),
                Reshaping.fillValleys("terrain_spline/offset/islands", other).getAsJsonObject()
                        .getAsJsonObject("spline").getAsJsonArray("points").get(1));
    }
}
