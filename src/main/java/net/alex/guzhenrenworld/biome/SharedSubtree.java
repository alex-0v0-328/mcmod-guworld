package net.alex.guzhenrenworld.biome;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.MapCodec;
import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import org.jetbrains.annotations.NotNull;

/**
 * 具名密度函数的共享包装（{@code guworld:shared}）：数值原样透传，只让同一棵子树在一次 {@link #mapAll} 遍历里展开一次。
 * <ul>
 *   <li>来由：原版每建一个 {@code NoiseChunk} 都对整条噪声路由 {@code mapAll} 一遍，并把每个节点放进哈希表去重；引用一个
 *       具名函数几次就整棵展开几次，记录类的哈希又逐层递归。移植路由展开后约 20 万节点，各域补丁叠上去到 44–141 万，
 *       每区块光这一步就多花几十毫秒。</li>
 *   <li>{@link #mapAll} 按访问者记住本线程里已经映射过的包装：同一个访问者再遇到同一个包装直接返回上次的结果，不再往下
 *       走；访问者换了就清空。访问者用弱引用记，映射结果留到本线程下一次遍历为止（每个工作线程至多留一棵）。</li>
 *   <li>相等与哈希按对象身份（不是记录类）：上层节点算哈希时到这里为止，不再递归整棵子树。{@code NoiseChunk} 会把已映射的
 *       路由再遍历一遍并靠相等去重（插值器、列缓存不能出现两份）：子树映射后没变就返回自身，身份不变，去重照旧成立。</li>
 *   <li>{@link #wrap} 由 {@link Ports#registerDensityFunctions} 在所有补丁之后套在每个具名函数最外层；常数与纯引用不套。
 *       {@link #peel} 供按类型找路由根节点的代码剥掉这层与 {@code HolderHolder}。</li>
 *   <li>⚠ 访问者必须是纯函数（同一输入同一输出）：原版的 {@code NoiseChunk} 包装与 {@code RandomState} 接线都满足。</li>
 * </ul>
 */

public final class SharedSubtree implements DensityFunction {

    public static final String ID = "shared";
    public static final MapCodec<SharedSubtree> MAP_CODEC = DensityFunction.HOLDER_HELPER_CODEC.fieldOf("argument")
            .xmap(SharedSubtree::new, SharedSubtree::argument);
    static final KeyDispatchDataCodec<SharedSubtree> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);
    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    private final DensityFunction argument;

    public SharedSubtree(DensityFunction argument) {
        this.argument = argument;
    }

    public static JsonElement wrap(JsonElement function) {
        if (!function.isJsonObject()) return function;
        JsonObject shared = new JsonObject();
        shared.addProperty("type", GuWorld.id(ID).toString());
        shared.add("argument", function);
        return shared;
    }

    public static DensityFunction peel(DensityFunction function) {
        while (true) {
            if (function instanceof DensityFunctions.HolderHolder(var held)) {
                function = held.value();
            } else if (function instanceof SharedSubtree shared) {
                function = shared.argument;
            } else {
                return function;
            }
        }
    }

    public DensityFunction argument() {
        return argument;
    }

    @Override
    public double compute(@NotNull FunctionContext context) {
        return argument.compute(context);
    }

    @Override
    public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
        argument.fillArray(array, provider);
    }

    @Override
    public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
        Memo memo = MEMO.get();
        if (memo.visitor.get() != visitor) {
            memo.visitor = new WeakReference<>(visitor);
            memo.mapped.clear();
        }
        DensityFunction done = memo.mapped.get(this);
        if (done != null) return done;
        DensityFunction inner = argument.mapAll(visitor);
        DensityFunction mapped = visitor.apply(inner == argument ? this : new SharedSubtree(inner));
        if (memo.visitor.get() == visitor) memo.mapped.put(this, mapped);
        return mapped;
    }

    @Override
    public double minValue() {
        return argument.minValue();
    }

    @Override
    public double maxValue() {
        return argument.maxValue();
    }

    @Override
    public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }

    private static final class Memo {

        private WeakReference<Visitor> visitor = new WeakReference<>(null);
        private final Map<SharedSubtree, DensityFunction> mapped = new IdentityHashMap<>();
    }
}
