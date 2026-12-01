package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.function.UnaryOperator;

/**
 * 各域重塑补丁改写移植函数时保留其外层缓存的辅助类：{@link #apply} 跳过外层的 {@code flat_cache}、{@code cache_2d} 与
 * {@code cache_once}，只把补丁套在最内层的计算节点上，使改写后的函数仍按原样逐列只求值一次。
 */

public final class InsideCaches {

    private InsideCaches() {}

    public static JsonElement apply(JsonElement function, UnaryOperator<JsonElement> patch) {
        if (!isCache(function)) return patch.apply(function);
        JsonObject cache = function.getAsJsonObject().deepCopy();
        cache.add("argument", apply(cache.get("argument"), patch));
        return cache;
    }

    private static boolean isCache(JsonElement function) {
        if (!function.isJsonObject() || !function.getAsJsonObject().has("type")) return false;
        String type = function.getAsJsonObject().get("type").getAsString().replace("minecraft:", "");
        return type.equals("flat_cache") || type.equals("cache_2d") || type.equals("cache_once");
    }
}
