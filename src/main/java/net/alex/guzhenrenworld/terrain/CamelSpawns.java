package net.alex.guzhenrenworld.terrain;

import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;

/**
 * 给骆驼登记自然刷怪位置：Terralith 的沙漠类群系（移植后 8 个）把骆驼写进了刷怪表，原版只在村庄放骆驼、没登记刷怪位置，
 * NeoForge 启服时为此报一条 ERROR 并让骆驼不受位置限制。照原版地面动物登记：地面、不含树叶的最高方块、
 * {@code Animal#checkAnimalSpawnRules}（草地且亮度够）。
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class CamelSpawns {

    private CamelSpawns() {}

    @SubscribeEvent
    public static void onRegisterSpawnPlacements(RegisterSpawnPlacementsEvent event) {
        event.register(EntityType.CAMEL, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                Animal::checkAnimalSpawnRules, RegisterSpawnPlacementsEvent.Operation.REPLACE);
    }
}
