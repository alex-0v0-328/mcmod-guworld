package net.alex.guzhenrenworld.biome;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.HashCommon;
import java.util.Arrays;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.jetbrains.annotations.NotNull;

/**
 * 链状群岛的大陆度轮廓（{@code guworld:archipelago}）：只随水平坐标变，与 Tectonic 原始大陆度取大，岛处的大陆度
 * 抬到固定的陆地与浅架值，地形照 Tectonic 偏移样条长出岛与浅架，群系也跟着认作陆地与浅海。
 * <ul>
 *   <li>岛心：按 {@code spacing} 格分胞，每胞一个岛心，位置在胞内抖动；半径在 {@code min_radius} 到
 *       {@code max_radius} 之间，按随机数的 {@value #SIZE_SKEW} 次方取（多数小岛、少数中岛）；随机数取 {@code noise}
 *       在胞坐标上的值，跟着世界种子变。</li>
 *   <li>成链：同一噪声按 {@code chain_scale} 格的尺度在岛心处取值，绝对值小于 {@code chain_width} 才起岛；零线是蜿蜒的
 *       长线，岛沿线排成串。</li>
 *   <li>域扭曲：取样点先按同一噪声在 {@value #WARP_SCALE} 格与其三分之一的两个尺度上错开约 {@value #WARP_BLOCKS} 格，
 *       岛与浅架的轮廓才不是正圆与同心环。</li>
 *   <li>⚠ 每个胞的岛心、是否起岛与半径（5 次噪声取样）记在线程内的直接映射表里（{@value #CACHE_SLOTS} 槽，参数与噪声
 *       相同的实例共用，换实例清空），一列只剩 4 次域扭曲取样。</li>
 *   <li>轮廓：到岛心距离小于 {@code core × 半径} 是陆地（大陆度从岛心的 {@code peak} 降到岸边的 {@code land}），往外
 *       {@code shelf_width} 格是浅架（{@code shelf}，大小岛一样宽），再外不起作用（{@link #NONE}）；浅架外缘直接落回原
 *       大陆度，即陡坎。</li>
 *   <li>横坐标从 {@code from_x} 到 {@code to_x} 由 0 渐到 1 的权重：岛心按这个概率起岛（西侧大陆不受影响、岛往东散开），
 *       半径再乘 {@code 1 − }{@value #EAST_SHRINK}{@code  × 权重}，越往东越小。</li>
 * </ul>
 */

public record Archipelago(NoiseHolder noise, double spacing, double minRadius, double maxRadius, double core,
        double shelfWidth, double peak, double land, double shelf, double chainWidth, double chainScale, int fromX,
        int toX)
        implements DensityFunction {

    public static final String ID = "archipelago";
    public static final double NONE = -64.0;
    private static final double SEED_STRIDE = 7.31;
    private static final double SEED_SHIFT = 0.37;
    private static final double SEED_CHANNEL = 113.17;
    private static final double JITTER = 0.9;
    private static final double EAST_SHRINK = 0.5;
    private static final double SIZE_SKEW = 3.0;
    private static final int CACHE_SLOTS = 1024;
    private static final ThreadLocal<Cells> CELLS = ThreadLocal.withInitial(Cells::new);
    private static final double WARP_BLOCKS = 90.0;
    private static final double WARP_SCALE = 160.0;
    private static final double WARP_DETAIL = 3.0;
    private static final double WARP_FINE = 0.4;
    private static final double WARP_CHANNEL = 517.3;
    private static final double WARP_LAYER = 1000.0;
    private static final int LIMIT = 30_000_000;
    private static final double VALUE_LIMIT = 64.0;
    public static final MapCodec<Archipelago> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            NoiseHolder.CODEC.fieldOf("noise").forGetter(Archipelago::noise),
            Codec.doubleRange(16.0, 1e5).fieldOf("spacing").forGetter(Archipelago::spacing),
            Codec.doubleRange(1.0, 1e5).fieldOf("min_radius").forGetter(Archipelago::minRadius),
            Codec.doubleRange(1.0, 1e5).fieldOf("max_radius").forGetter(Archipelago::maxRadius),
            Codec.doubleRange(0.0, 1.0).fieldOf("core").forGetter(Archipelago::core),
            Codec.doubleRange(0.0, 1e5).fieldOf("shelf_width").forGetter(Archipelago::shelfWidth),
            Codec.doubleRange(-VALUE_LIMIT, VALUE_LIMIT).fieldOf("peak").forGetter(Archipelago::peak),
            Codec.doubleRange(-VALUE_LIMIT, VALUE_LIMIT).fieldOf("land").forGetter(Archipelago::land),
            Codec.doubleRange(-VALUE_LIMIT, VALUE_LIMIT).fieldOf("shelf").forGetter(Archipelago::shelf),
            Codec.doubleRange(0.0, 1.0).fieldOf("chain_width").forGetter(Archipelago::chainWidth),
            Codec.doubleRange(1.0, 1e5).fieldOf("chain_scale").forGetter(Archipelago::chainScale),
            Codec.intRange(-LIMIT, LIMIT).fieldOf("from_x").forGetter(Archipelago::fromX),
            Codec.intRange(-LIMIT, LIMIT).fieldOf("to_x").forGetter(Archipelago::toX)
    ).apply(instance, Archipelago::new));
    static final KeyDispatchDataCodec<Archipelago> CODEC = KeyDispatchDataCodec.of(MAP_CODEC);

    @Override
    public double compute(@NotNull FunctionContext context) {
        double weight = Mth.clampedMap(context.blockX(), fromX, toX, 0.0, 1.0);
        if (weight <= 0.0) return NONE;
        double x = context.blockX() + warp(context.blockX(), context.blockZ(), 0.0);
        double z = context.blockZ() + warp(context.blockX(), context.blockZ(), WARP_CHANNEL);
        int cellX = Mth.floor(x / spacing);
        int cellZ = Mth.floor(z / spacing);
        Cells cells = CELLS.get();
        if (cells.owner != this && !equals(cells.owner)) cells.reset(this);
        double best = NONE;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int slot = cells.find(this, cellX + dx, cellZ + dz);
                double radius = cells.data[slot * 3 + 2];
                if (radius <= 0.0) continue;
                double distance = Math.hypot(x - cells.data[slot * 3], z - cells.data[slot * 3 + 1]);
                double coast = core * radius;
                if (distance >= coast + shelfWidth) continue;
                double value = distance < coast ? Mth.lerp(distance / coast, peak, land) : shelf;
                if (value > best) best = value;
            }
        }
        return best;
    }

    private void describe(int cx, int cz, double[] data, int offset) {
        double centreX = (cx + (1 - JITTER) / 2 + JITTER * random(cx, cz, 0)) * spacing;
        double centreZ = (cz + (1 - JITTER) / 2 + JITTER * random(cx, cz, 1)) * spacing;
        data[offset] = centreX;
        data[offset + 1] = centreZ;
        data[offset + 2] = 0.0;
        if (Math.abs(noise.getValue(centreX / chainScale, 0.0, centreZ / chainScale)) >= chainWidth) return;
        double east = Mth.clampedMap(centreX, fromX, toX, 0.0, 1.0);
        if (random(cx, cz, 3) > east) return;
        double size = Math.pow(random(cx, cz, 2), SIZE_SKEW);
        data[offset + 2] = (1 - EAST_SHRINK * east) * (minRadius + (maxRadius - minRadius) * size);
    }

    private double warp(int x, int z, double channel) {
        double broad = noise.getValue(x / WARP_SCALE + channel, WARP_LAYER, z / WARP_SCALE);
        double scale = WARP_SCALE / WARP_DETAIL;
        double fine = noise.getValue(x / scale + channel, WARP_LAYER, z / scale);
        return WARP_BLOCKS * (broad + WARP_FINE * fine);
    }

    private double random(int cellX, int cellZ, int channel) {
        double value = noise.getValue(cellX * SEED_STRIDE + SEED_SHIFT + channel * SEED_CHANNEL, 0.0,
                cellZ * SEED_STRIDE + SEED_SHIFT);
        return Mth.clamp(value * 0.5 + 0.5, 0.0, 1.0);
    }

    @Override
    public void fillArray(double @NotNull [] array, @NotNull ContextProvider provider) {
        provider.fillAllDirectly(array, this);
    }

    @Override
    public @NotNull DensityFunction mapAll(@NotNull Visitor visitor) {
        return visitor.apply(new Archipelago(visitor.visitNoise(noise), spacing, minRadius, maxRadius, core, shelfWidth,
                peak, land, shelf, chainWidth, chainScale, fromX, toX));
    }

    @Override
    public double minValue() {
        return NONE;
    }

    @Override
    public double maxValue() {
        return Math.max(peak, Math.max(land, shelf));
    }

    @Override
    public @NotNull KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }

    private static final class Cells {

        private final long[] keys = new long[CACHE_SLOTS];
        private final boolean[] filled = new boolean[CACHE_SLOTS];
        private final double[] data = new double[CACHE_SLOTS * 3];
        private Archipelago owner;

        private void reset(Archipelago archipelago) {
            owner = archipelago;
            Arrays.fill(filled, false);
        }

        private int find(Archipelago archipelago, int cx, int cz) {
            long key = (long) cx << 32 | cz & 0xffffffffL;
            int slot = (int) (HashCommon.mix(key) & (CACHE_SLOTS - 1));
            if (!filled[slot] || keys[slot] != key) {
                archipelago.describe(cx, cz, data, slot * 3);
                keys[slot] = key;
                filled[slot] = true;
            }
            return slot;
        }
    }
}
