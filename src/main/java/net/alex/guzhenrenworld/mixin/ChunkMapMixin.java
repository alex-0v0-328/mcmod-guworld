package net.alex.guzhenrenworld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.alex.guzhenrenworld.terrain.ColumnMemo;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.core.HolderGetter;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 建维度区块管理器时改由 {@link Regions#createRandomState} 建 {@code RandomState}：按维度换旋钮、给种子加盐，
 * 见 {@link net.alex.guzhenrenworld.terrain.Region}；表内维度再换上按点记忆的气候取样器（{@link ColumnMemo#getSampler}）。
 * <ul>
 *   <li>⚠ 只换这一处：原版每个维度只在这里建一次 {@code RandomState}，生成器、群系源与结构状态都从它取；紧接着的
 *       {@code createState} 仍传原世界种子，结构放置不受盐影响。</li>
 * </ul>
 */

@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {

    @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/"
            + "RandomState;create(Lnet/minecraft/world/level/levelgen/NoiseGeneratorSettings;"
            + "Lnet/minecraft/core/HolderGetter;J)Lnet/minecraft/world/level/levelgen/RandomState;"))
    private RandomState guworld$wireRegion(NoiseGeneratorSettings settings,
            HolderGetter<NormalNoise.NoiseParameters> noises, long seed, Operation<RandomState> original,
            @Local(argsOnly = true) ServerLevel level) {
        RandomState random = Regions.createRandomState(level.dimension(), settings, noises, seed);
        if (Regions.of(level.dimension()) != null) {
            ((RandomStateAccessor) (Object) random).guworld$setSampler(ColumnMemo.getSampler(random));
        }
        return random;
    }
}
