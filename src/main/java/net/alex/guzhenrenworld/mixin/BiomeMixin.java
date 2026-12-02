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
 *   <li>⚠ 全局生效：{@code Biome} 拿不到维度，没法只限移植地形，同 Tectonic；放大化、巨型群系预设与别的模组维度的雪线
 *       也抬高 128 格。成对的另一半把冻结修正读的位置抬回原处。</li>
 * </ul>
 */

@Mixin(Biome.class)
public abstract class BiomeMixin {

    @ModifyVariable(method = "getHeightAdjustedTemperature", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private BlockPos guworld$liftSnowLine(BlockPos pos) {
        return pos == null ? null : pos.below(Regions.SNOW_LINE_LIFT);
    }
}
