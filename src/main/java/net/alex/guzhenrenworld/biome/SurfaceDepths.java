package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.level.levelgen.SurfaceRules;
import org.jetbrains.annotations.Nullable;

/**
 * 表层规则按方块深度的两处改写：深处方块跳过只管表面几格的规则（{@link #getGated}），{@code rocky_peaks} 的圆石只铺表面几格
 * （{@link #getSkinned}）。
 * <ul>
 *   <li>起因：初估地表（{@code initial_density_without_jaggedness}）不含山峰的 jaggedness，Tectonic 高山与高台的整列常在初估
 *       地表以上 70–140 格；表层系统对其中每格石头走一遍整棵规则树，逐格查群系。</li>
 *   <li>{@link #getGated}：把规则改成「浅处走原树，深处走只含整列规则的子树」。浅叶即路径上有未取反的
 *       {@code stone_depth}（{@code floor}）且 {@code offset + secondary_depth_range ≤ }{@value #SHALLOW} 的叶；深处的判据取所有
 *       浅叶上限加 {@value #MARGIN} 格余量，再加地表深度，必不早于任何浅叶失效，故每格结果与原树逐格一致。</li>
 *   <li>{@link #getSkinned}：Terralith 的 {@code rocky_peaks} 在初估地表以上整列放圆石，套到 Tectonic 山体即整座山是圆石；
 *       改成表面 {@value #SKIN_OFFSET}{@code  + 1 + 地表深度} 格内陡处深板岩圆石、其余按噪声圆石与石头混合；更深处不再匹配，保持默认石头（其后只剩
 *       贴底的基岩与深板岩渐变，够不到山体）。</li>
 *   <li>⚠ 竖直崖面在列里深处，{@link #getSkinned} 后是石头；整列规则（恶地条带、花岗岩崖等）不受影响。</li>
 * </ul>
 */

public final class SurfaceDepths {

    private static final int SHALLOW = 8;
    private static final int MARGIN = 8;
    private static final String STONE_DEPTH = "minecraft:stone_depth";
    private static final String ROCKY_PEAKS = "guworld:rocky_peaks";
    private static final int SKIN_OFFSET = 1;
    private static final String SKIN_NOISE = "guworld:highlands/gravel";
    private static final double SKIN_COBBLE_FROM = -0.25;

    private SurfaceDepths() {}

    public static SurfaceRules.RuleSource getGated(SurfaceRules.RuleSource rule) {
        JsonElement tree = SurfaceRuleJson.encode(rule, "surface rule");
        int[] bound = {-1, 0};
        collectShallow(tree, bound);
        if (bound[0] < 0) return rule;
        JsonElement deep = getDeep(tree.deepCopy());
        JsonObject gate = new JsonObject();
        gate.addProperty("type", STONE_DEPTH);
        gate.addProperty("surface_type", "floor");
        gate.addProperty("offset", bound[0] + MARGIN + (bound[1] + 1) / 2);
        gate.addProperty("add_surface_depth", true);
        gate.addProperty("secondary_depth_range", bound[1]);
        JsonArray sequence = new JsonArray();
        sequence.add(condition(gate, tree));
        if (deep != null) sequence.add(deep);
        JsonObject gated = new JsonObject();
        gated.addProperty("type", "minecraft:sequence");
        gated.add("sequence", sequence);
        return SurfaceRuleJson.decode(gated, "gated surface rule");
    }

    public static SurfaceRules.RuleSource getSkinned(SurfaceRules.RuleSource rule) {
        JsonElement tree = SurfaceRuleJson.encode(rule, "surface rule");
        return skin(tree) ? SurfaceRuleJson.decode(tree, "skinned surface rule") : rule;
    }

    //region Gate [深处跳过]

    private static void collectShallow(JsonElement rule, int[] bound) {
        if (!rule.isJsonObject()) return;
        JsonObject object = rule.getAsJsonObject();
        String type = getType(object);
        if (type.equals("minecraft:sequence")) {
            object.getAsJsonArray("sequence").forEach(child -> collectShallow(child, bound));
        } else if (type.equals("minecraft:condition")) {
            JsonObject condition = object.getAsJsonObject("if_true");
            if (isShallow(condition)) {
                bound[0] = Math.max(bound[0], condition.get("offset").getAsInt());
                bound[1] = Math.max(bound[1], getSecondary(condition));
            }
            collectShallow(object.get("then_run"), bound);
        }
    }

    private static @Nullable JsonElement getDeep(JsonElement rule) {
        if (!rule.isJsonObject()) return rule;
        JsonObject object = rule.getAsJsonObject();
        String type = getType(object);
        if (type.equals("minecraft:sequence")) {
            JsonArray kept = new JsonArray();
            for (JsonElement child : object.getAsJsonArray("sequence")) {
                JsonElement deep = getDeep(child);
                if (deep != null) kept.add(deep);
            }
            if (kept.isEmpty()) return null;
            object.add("sequence", kept);
        } else if (type.equals("minecraft:condition")) {
            if (isShallow(object.getAsJsonObject("if_true"))) return null;
            JsonElement then = getDeep(object.get("then_run"));
            if (then == null) return null;
            object.add("then_run", then);
        }
        return object;
    }

    private static boolean isShallow(JsonObject condition) {
        if (!getType(condition).equals(STONE_DEPTH)) return false;
        if (!condition.get("surface_type").getAsString().equals("floor")) return false;
        return condition.get("offset").getAsInt() + getSecondary(condition) <= SHALLOW;
    }

    private static int getSecondary(JsonObject condition) {
        return condition.has("secondary_depth_range") ? condition.get("secondary_depth_range").getAsInt() : 0;
    }

    //endregion

    //region Skin [表皮]

    private static boolean skin(JsonElement rule) {
        if (!rule.isJsonObject()) return false;
        JsonObject object = rule.getAsJsonObject();
        String type = getType(object);
        boolean changed = false;
        if (type.equals("minecraft:sequence")) {
            for (JsonElement child : object.getAsJsonArray("sequence")) changed |= skin(child);
        } else if (type.equals("minecraft:condition")) {
            JsonObject condition = object.getAsJsonObject("if_true");
            if (isRockyPeaks(condition)) {
                object.add("then_run", getRockySkin());
                return true;
            }
            changed = skin(object.get("then_run"));
        }
        return changed;
    }

    private static boolean isRockyPeaks(JsonObject condition) {
        if (!getType(condition).equals("minecraft:biome")) return false;
        JsonArray biomes = condition.getAsJsonArray("biome_is");
        return biomes.size() == 1 && biomes.get(0).getAsString().equals(ROCKY_PEAKS);
    }

    private static JsonObject getRockySkin() {
        JsonObject depth = new JsonObject();
        depth.addProperty("type", STONE_DEPTH);
        depth.addProperty("surface_type", "floor");
        depth.addProperty("offset", SKIN_OFFSET);
        depth.addProperty("add_surface_depth", true);
        depth.addProperty("secondary_depth_range", 0);
        JsonObject steep = new JsonObject();
        steep.addProperty("type", "minecraft:steep");
        JsonObject patch = new JsonObject();
        patch.addProperty("type", "minecraft:noise_threshold");
        patch.addProperty("noise", SKIN_NOISE);
        patch.addProperty("min_threshold", SKIN_COBBLE_FROM);
        patch.addProperty("max_threshold", Double.MAX_VALUE);
        JsonArray skin = new JsonArray();
        skin.add(condition(steep, block("minecraft:cobbled_deepslate")));
        skin.add(condition(patch, block("minecraft:cobblestone")));
        skin.add(block("minecraft:stone"));
        return condition(depth, sequence(skin));
    }

    //endregion

    private static JsonObject condition(JsonObject test, JsonElement then) {
        JsonObject condition = new JsonObject();
        condition.addProperty("type", "minecraft:condition");
        condition.add("if_true", test);
        condition.add("then_run", then);
        return condition;
    }

    private static JsonObject sequence(JsonArray rules) {
        JsonObject sequence = new JsonObject();
        sequence.addProperty("type", "minecraft:sequence");
        sequence.add("sequence", rules);
        return sequence;
    }

    private static JsonObject block(String name) {
        JsonObject state = new JsonObject();
        state.addProperty("Name", name);
        JsonObject block = new JsonObject();
        block.addProperty("type", "minecraft:block");
        block.add("result_state", state);
        return block;
    }

    private static String getType(JsonObject rule) { return rule.has("type") ? rule.get("type").getAsString() : ""; }
}
