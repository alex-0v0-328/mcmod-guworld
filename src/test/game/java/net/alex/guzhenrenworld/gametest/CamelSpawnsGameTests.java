package net.alex.guzhenrenworld.gametest;

import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 骆驼刷怪位置（{@code terrain.CamelSpawns}）：露天的沙与草方块上能刷，石头上不能。
 */

@GameTestHolder(GuWorld.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CamelSpawnsGameTests {

    private static final BlockPos GROUND = new BlockPos(4, 1, 4);

    private CamelSpawnsGameTests() {}

    @GameTest(template = "empty17x9x17", skyAccess = true)
    public static void camelsSpawnOnSandAndGrassButNotStone(GameTestHelper helper) {
        helper.setDayTime(6000);
        helper.assertTrue(canSpawnOn(helper, Blocks.SAND), "camels do not spawn on sand");
        helper.assertTrue(canSpawnOn(helper, Blocks.RED_SAND), "camels do not spawn on red sand");
        helper.assertTrue(canSpawnOn(helper, Blocks.GRASS_BLOCK), "camels do not spawn on grass");
        helper.assertFalse(canSpawnOn(helper, Blocks.STONE), "camels spawn on stone");
        helper.succeed();
    }

    private static boolean canSpawnOn(GameTestHelper helper, Block ground) {
        helper.setBlock(GROUND, ground);
        return SpawnPlacements.checkSpawnRules(EntityType.CAMEL, helper.getLevel(), MobSpawnType.NATURAL,
                helper.absolutePos(GROUND.above()), helper.getLevel().getRandom());
    }
}
