package net.alex.guzhenrenworld.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.alex.guzhenrenworld.terrain.Regions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 只在移植地形里让海底神殿下沉：建神殿片时按生成器设 {@link Regions#SINKING}，{@link StructurePieceMixin} 读它。
 * <ul>
 *   <li>新生成（{@code generatePieces}）：生成器的噪声设置是 {@code guworld:terrain}（中州与四域、福地）才下沉；放大化、
 *       巨型群系预设与别的模组维度照原版高度。</li>
 *   <li>读档重建（{@code regeneratePiecesAfterLoad}）：没有生成器可看，按存档里原神殿片的底高认（原版 y 39，下沉后
 *       y 39 − {@link Regions#MONUMENT_SINK}），与当初生成时一致。</li>
 *   <li>⚠ 标记是线程局部的，两处都在 try/finally 里设、清。</li>
 * </ul>
 */

@Mixin(OceanMonumentStructure.class)
public abstract class OceanMonumentMixin {

    @WrapMethod(method = "generatePieces")
    private static void guworld$sinkInPortedTerrain(StructurePiecesBuilder builder,
            Structure.GenerationContext context, Operation<Void> original) {
        Regions.SINKING.set(Regions.isPorted(context.chunkGenerator()));
        try {
            original.call(builder, context);
        } finally {
            Regions.SINKING.remove();
        }
    }

    @WrapMethod(method = "regeneratePiecesAfterLoad")
    private static PiecesContainer guworld$sinkAsSaved(ChunkPos chunk, long seed, PiecesContainer pieces,
            Operation<PiecesContainer> original) {
        Regions.SINKING.set(!pieces.isEmpty()
                && pieces.pieces().getFirst().getBoundingBox().minY() == Regions.MONUMENT_FLOOR - Regions.MONUMENT_SINK);
        try {
            return original.call(chunk, seed, pieces);
        } finally {
            Regions.SINKING.remove();
        }
    }
}
