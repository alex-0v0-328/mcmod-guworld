package net.alex.guzhenrenworld.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Tectonic 地下河装饰（灯笼、地衣）用的两个放置修饰器，复刻 Lithostitched 1.7.2 的同名类型，移植脚本改名接上。
 * <ul>
 *   <li>{@link NoiseSlope}（{@code guworld:noise_slope}）：放置次数 = ⌈噪声 × {@code slope}⌉ + {@code offset}，噪声取本维度
 *       {@code RandomState} 的实例（与地形同种子、同盐）。</li>
 *   <li>{@link SampleDensity}（{@code guworld:sample_density}，取代 {@code lithostitched:condition} 包
 *       {@code sample_density}）：该点密度函数值落在区间内才放。函数按维度接线一次（旋钮换成本维度的常量、噪声接上本维度
 *       的实例，{@link TerrainFunctions.Wiring}），按 {@code RandomState} 弱引用缓存；Lithostitched 每次判断都整树重接一遍。
 *       </li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class RiverPlacements {

    private static final Map<RandomState, Map<Holder<DensityFunction>, DensityFunction>> WIRED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private RiverPlacements() {}

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.PLACEMENT_MODIFIER_TYPE, GuWorld.id("noise_slope"), () -> NoiseSlope.TYPE);
        event.register(Registries.PLACEMENT_MODIFIER_TYPE, GuWorld.id("sample_density"), () -> SampleDensity.TYPE);
    }

    private static RandomState getRandom(PlacementContext context) {
        return context.getLevel().getLevel().getChunkSource().randomState();
    }

    public static final class NoiseSlope extends PlacementModifier {

        static final MapCodec<NoiseSlope> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                ResourceKey.codec(Registries.NOISE).fieldOf("noise").forGetter(slope -> slope.noise),
                Codec.INT.fieldOf("slope").forGetter(slope -> slope.slope),
                Codec.INT.optionalFieldOf("offset", 0).forGetter(slope -> slope.offset),
                Codec.DOUBLE.fieldOf("xz_scale").forGetter(slope -> slope.xzScale),
                Codec.DOUBLE.fieldOf("y_scale").forGetter(slope -> slope.yScale)
        ).apply(instance, NoiseSlope::new));
        static final PlacementModifierType<NoiseSlope> TYPE = () -> CODEC;

        private final ResourceKey<NormalNoise.NoiseParameters> noise;
        private final int slope;
        private final int offset;
        private final double xzScale;
        private final double yScale;

        NoiseSlope(ResourceKey<NormalNoise.NoiseParameters> noise, int slope, int offset, double xzScale,
                double yScale) {
            this.noise = noise;
            this.slope = slope;
            this.offset = offset;
            this.xzScale = xzScale;
            this.yScale = yScale;
        }

        @Override
        public @NotNull Stream<BlockPos> getPositions(@NotNull PlacementContext context,
                @NotNull RandomSource random, @NotNull BlockPos pos) {
            double value = getRandom(context).getOrCreateNoise(noise).getValue(pos.getX() * xzScale,
                    pos.getY() * yScale, pos.getZ() * xzScale);
            return IntStream.range(0, (int) Math.ceil(value * slope) + offset).mapToObj(index -> pos);
        }

        @Override
        public @NotNull PlacementModifierType<?> type() {
            return TYPE;
        }
    }

    public static final class SampleDensity extends PlacementFilter {

        static final MapCodec<SampleDensity> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                DensityFunction.CODEC.fieldOf("density_function").forGetter(filter -> filter.function),
                Codec.DOUBLE.optionalFieldOf("min_inclusive", -Double.MAX_VALUE).forGetter(filter -> filter.min),
                Codec.DOUBLE.optionalFieldOf("max_inclusive", Double.MAX_VALUE).forGetter(filter -> filter.max)
        ).apply(instance, SampleDensity::new));
        static final PlacementModifierType<SampleDensity> TYPE = () -> CODEC;

        private final Holder<DensityFunction> function;
        private final double min;
        private final double max;

        SampleDensity(Holder<DensityFunction> function, double min, double max) {
            this.function = function;
            this.min = min;
            this.max = max;
        }

        @Override
        protected boolean shouldPlace(@NotNull PlacementContext context, @NotNull RandomSource random,
                @NotNull BlockPos pos) {
            RandomState state = getRandom(context);
            Region region = Regions.of(context.getLevel().getLevel().dimension());
            DensityFunction wired = WIRED.computeIfAbsent(state, key -> new ConcurrentHashMap<>())
                    .computeIfAbsent(function, key -> key.value().mapAll(new TerrainFunctions.Wiring(region, state)));
            double value = wired.compute(new DensityFunction.SinglePointContext(pos.getX(), pos.getY(), pos.getZ()));
            return value >= min && value <= max;
        }

        @Override
        public @NotNull PlacementModifierType<?> type() {
            return TYPE;
        }
    }
}
