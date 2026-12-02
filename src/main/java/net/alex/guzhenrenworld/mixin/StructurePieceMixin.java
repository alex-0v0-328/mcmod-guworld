package net.alex.guzhenrenworld.mixin;

import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 海底神殿下沉 {@link Regions#MONUMENT_SINK} 格，复刻 Tectonic 3.0.28 {@code StructurePieceMixin}：Tectonic 的海比原版
 * 深（海洋深度 −0.22、深海 −0.45），原高度的神殿会悬在海底上方。
 * <ul>
 *   <li>只在 {@link Regions#SINKING} 为真时下沉，由 {@link OceanMonumentMixin} 按生成器设（只限移植地形，Tectonic 是全局的）。
 *       </li>
 * </ul>
 */

@Mixin(StructurePiece.class)
public abstract class StructurePieceMixin {

    @ModifyVariable(method = "<init>(Lnet/minecraft/world/level/levelgen/structure/pieces/StructurePieceType;"
            + "ILnet/minecraft/world/level/levelgen/structure/BoundingBox;)V", at = @At("HEAD"), ordinal = 0,
            argsOnly = true)
    private static BoundingBox guworld$sinkMonument(BoundingBox box, StructurePieceType type) {
        return type == StructurePieceType.OCEAN_MONUMENT_BUILDING && Regions.SINKING.get()
                ? box.moved(0, -Regions.MONUMENT_SINK, 0) : box;
    }
}
