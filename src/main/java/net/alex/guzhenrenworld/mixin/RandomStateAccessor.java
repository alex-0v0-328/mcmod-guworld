package net.alex.guzhenrenworld.mixin;

import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 写 {@code RandomState} 的气候取样器（{@code final} 字段），只供 {@link ChunkMapMixin} 换上按点记忆的
 * 取样器（{@code terrain.ColumnMemo#getSampler}）。
 */

@Mixin(RandomState.class)
public interface RandomStateAccessor {

    @Mutable
    @Accessor("sampler")
    void guworld$setSampler(Climate.Sampler sampler);
}
