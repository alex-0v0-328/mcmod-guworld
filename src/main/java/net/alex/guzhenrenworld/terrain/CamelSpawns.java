package net.alex.guzhenrenworld.terrain;

import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;

/**
 * 给骆驼登记自然刷怪位置：Terralith 的沙漠类群系（移植后 8 个）把骆驼写进了刷怪表，原版只在村庄放骆驼、没登记刷怪位置，
 * NeoForge 启服时为此报一条 ERROR 并让骆驼不受位置限制。
 * <ul>
 *   <li>谓词照原版地面动物，但脚下认 {@code #minecraft:sand} 或 {@code #minecraft:animals_spawnable_on}（后者连 Terralith
 *       补的条目也没有沙，沙漠里骆驼就刷不出），亮度同原版动物（原始亮度大于 {@value #MIN_LIGHT}）。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class CamelSpawns {

    private static final int MIN_LIGHT = 8;

    private CamelSpawns() {}

    @SubscribeEvent
    public static void onRegisterSpawnPlacements(RegisterSpawnPlacementsEvent event) {
        event.register(EntityType.CAMEL, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (type, level, reason, pos, random) -> {
                    BlockState ground = level.getBlockState(pos.below());
                    return (ground.is(BlockTags.SAND) || ground.is(BlockTags.ANIMALS_SPAWNABLE_ON))
                            && level.getRawBrightness(pos, 0) > MIN_LIGHT;
                }, RegisterSpawnPlacementsEvent.Operation.REPLACE);
    }
}
