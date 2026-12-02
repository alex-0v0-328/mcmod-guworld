package net.alex.guzhenrenworld.mixin;

import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 雪线上抬，复刻 Tectonic 3.0.28 {@code BiomeMixin}：按高度降温时把位置下移 {@link Regions#SNOW_LINE_LIFT} 格，
 * 与 {@link FrozenTemperatureMixin} 成对。
 * <ul>
 *   <li>⚠ 全局生效（群系不知道维度），同 Tectonic；成对的另一半把冻结修正读的位置抬回原处。</li>
 * </ul>
 */

@Mixin(Biome.class)
public abstract class BiomeMixin {

    @ModifyVariable(method = "getHeightAdjustedTemperature", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private BlockPos guworld$liftSnowLine(BlockPos pos) {
        return pos == null ? null : pos.below(Regions.SNOW_LINE_LIFT);
    }
}
