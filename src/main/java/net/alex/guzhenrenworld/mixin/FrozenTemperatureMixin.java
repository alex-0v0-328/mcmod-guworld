package net.alex.guzhenrenworld.mixin;

import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 雪线上抬的另一半，复刻 Tectonic 3.0.28 {@code TemperatureModifierMixin}：冻结修正（{@code FROZEN}）读的位置抬回
 * {@link Regions#SNOW_LINE_LIFT} 格，抵消 {@link BiomeMixin} 的下移。
 */

@Mixin(targets = "net.minecraft.world.level.biome.Biome$TemperatureModifier$2")
public abstract class FrozenTemperatureMixin {

    @ModifyVariable(method = "modifyTemperature", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private BlockPos guworld$restorePosition(BlockPos pos) {
        return pos == null ? null : pos.above(Regions.SNOW_LINE_LIFT);
    }
}
