package net.alex.guzhenrenworld.mixin;

import net.alex.guzhenrenworld.terrain.ColumnMemo;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 就地改写气候取样器的六个参数（记录的 {@code final} 字段），只供 {@link ColumnMemo#memoizeSampler} 换上按点记忆的
 * 参数；为何不整只换取样器见 {@link ColumnMemo}。
 */

@Mixin(Climate.Sampler.class)
@SuppressWarnings("unused")
public abstract class ClimateSamplerMixin implements ColumnMemo.SamplerHook {

    @Shadow @Final @Mutable private DensityFunction temperature;
    @Shadow @Final @Mutable private DensityFunction humidity;
    @Shadow @Final @Mutable private DensityFunction continentalness;
    @Shadow @Final @Mutable private DensityFunction erosion;
    @Shadow @Final @Mutable private DensityFunction depth;
    @Shadow @Final @Mutable private DensityFunction weirdness;

    @Override
    public void guworld$setParameters(DensityFunction temperature, DensityFunction humidity,
            DensityFunction continentalness, DensityFunction erosion, DensityFunction depth,
            DensityFunction weirdness) {
        this.temperature = temperature;
        this.humidity = humidity;
        this.continentalness = continentalness;
        this.erosion = erosion;
        this.depth = depth;
        this.weirdness = weirdness;
    }
}
