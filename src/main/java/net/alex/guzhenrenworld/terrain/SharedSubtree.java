package net.alex.guzhenrenworld.terrain;

import com.mojang.serialization.MapCodec;
import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 具名密度函数的共享包装（{@code guworld:shared}）：数值原样透传，只让同一棵子树在一次 {@link #mapAll} 遍历里展开一次。
 * <ul>
 *   <li>来由：原版每建一个 {@code NoiseChunk} 都对整条噪声路由 {@code mapAll} 一遍，并把每个节点放进哈希表去重；引用一个
 *       具名函数几次就整棵展开几次，记录类的哈希又逐层递归；旧实现各域补丁把展开节点推到 44–141 万时，每区块光这一步
 *       就多花几十毫秒。</li>
 *   <li>{@link #mapAll} 按访问者记住本线程里已经映射过的包装：同一个访问者再遇到同一个包装直接返回上次的结果，不再往下
 *       走；访问者换了就清空。访问者用弱引用记，映射结果留到本线程下一次遍历为止（每个工作线程至多留一棵）。</li>
 *   <li>哈希按来源（{@link #origin}，数据解码出的那个包装）的身份：上层节点算哈希时到这里为止，不再递归整棵子树；相等 = 来源
 *       相同且子树相等。{@code NoiseChunk} 会把已映射的路由再遍历并靠相等去重（插值器、列缓存不能出现两份）：</li>
 *   <li>子树映射后没变就返回自身；「没变」按相等认，不只按身份，原版 {@code Clamp}、{@code Mapped}、{@code MulOrAdd} 的
 *       {@code mapAll} 每次都新建，只认身份时最终密度的插值器建成两份（实测 15 对 9）。群系阶段
 *       {@code cachedClimateSampler} 对六个气候参数各用一个新访问者再映射，每遍都新建包装，只按身份相等时列缓存去不了重
 *       （实测 205 对 105）；按来源相等后两处都与剥掉包装的路由一致（{@code SharedSubtreeGameTests}）。</li>
 *   <li>移植脚本 {@code tools/port_terrain.py} 给每个具名函数最外层套这一层；子树映射成常数时直接交出常数（旋钮接线后的
 *       {@code __constants/*}），让上层的二元运算照常折叠。</li>
 *   <li>⚠ 访问者必须是纯函数（同一输入同一输出）：原版的 {@code NoiseChunk} 包装与 {@code RandomState} 接线都满足。</li>
 * </ul>
 */

public final class SharedSubtree implements DensityFunction {

    public static final String ID = "shared";
    public static final MapCodec<SharedSubtree> MAP_CODEC = DensityFunction.HOLDER_HELPER_CODEC.fieldOf("argument")
            .xmap(SharedSubtree::new, SharedSubtree::argument);
    private static final KeyDispatchDataCodec<SharedSubtree> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);
    private static final Class<? extends DensityFunction> CONSTANT = DensityFunctions.zero().getClass();
    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    private final DensityFunction argument;
    private final SharedSubtree origin;

    public SharedSubtree(DensityFunction argument) {
        this(argument, null);
    }

    private SharedSubtree(DensityFunction argument, @Nullable SharedSubtree origin) {
        this.argument = argument;
        this.origin = origin == null ? this : origin;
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
        DensityFunction mapped = inner.getClass() == CONSTANT ? inner
                : visitor.apply(inner == argument || inner.equals(argument) ? this : new SharedSubtree(inner, origin));
        if (memo.visitor.get() == visitor) memo.mapped.put(this, mapped);
        return mapped;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof SharedSubtree shared && shared.origin == origin
                && shared.argument.equals(argument);
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(origin);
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
