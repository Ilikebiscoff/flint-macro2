package com.example.flintmacro.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/** Runs the macro in a real client world and reports how quickly it clears gravel. */
public class MacroTest implements FabricClientGameTest {
    private static final int TICKS = 400;

    @Override
    public void runTest(ClientGameTestContext ctx) {
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.waitTicks(40);
            int hand = scenario(ctx, world, "hand", null);
            int diamond = scenario(ctx, world, "diamond", "diamond_shovel");
            int eff = scenario(ctx, world, "eff5", "netherite_shovel[enchantments={efficiency:5,fortune:3}]");
            System.out.println("RESULT blocks in " + TICKS + " ticks: hand=" + hand + " diamond=" + diamond + " eff5=" + eff);
            nuker(ctx, world);
            if (hand < 5 || diamond < 10 || eff < 10) throw new AssertionError("macro barely mined anything");
        }
    }

    private int scenario(ClientGameTestContext ctx, TestSingleplayerContext world, String name, String tool) {
        var s = world.getServer();
        s.runCommand("gamemode survival @a");
        s.runCommand("clear @a");
        s.runCommand("kill @e[type=item]");
        s.runCommand("fill -12 100 -12 40 110 12 air");
        s.runCommand("fill -12 99 -12 40 99 12 stone");
        // Two gravel banks either side of a corridor, plus buried blocks behind stone it must ignore.
        s.runCommand("fill 2 100 2 30 101 4 gravel");
        s.runCommand("fill 2 100 -4 30 101 -2 gravel");
        s.runCommand("fill 2 100 2 4 101 2 stone");
        s.runCommand("tp @a 0.5 100 0.5 -90 0");
        if (tool != null) {
            s.runCommand("give @a dirt 1");
            s.runCommand("give @a " + tool);
        }
        ctx.waitTicks(20);
        press(ctx, "clear_path");
        for (int x : new int[]{1, 15, 30}) {
            s.runCommand("tp @a " + x + ".5 100 0.5 -90 0");
            ctx.waitTicks(5);
            press(ctx, "add_waypoint");
        }
        s.runCommand("tp @a 0.5 100 0.5 -90 0");
        ctx.waitTicks(10);
        int before = gravel(world);
        press(ctx, "toggle_macro");
        for (int i = 1; i <= 8; i++) {
            ctx.waitTicks(TICKS / 8);
            System.out.println("PROGRESS " + name + " t=" + i * TICKS / 8 + " mined=" + (before - gravel(world))
                    + ctx.computeOnClient(mc -> " pos=" + mc.player.blockPosition() + " grabbed=" + mc.mouseHandler.isMouseGrabbed()));
            if (i == 4) ctx.takeScreenshot("flint-" + name);
        }
        int mined = before - gravel(world);
        press(ctx, "toggle_macro");
        ctx.waitTicks(5);
        return mined;
    }

    /** Standing still in the middle of gravel and stone: gravel in reach goes, everything else stays. */
    private void nuker(ClientGameTestContext ctx, TestSingleplayerContext world) {
        var s = world.getServer();
        s.runCommand("fill -12 100 -12 40 110 12 air");
        s.runCommand("fill -12 99 -12 40 99 12 stone");
        s.runCommand("fill -2 100 -2 2 101 2 gravel");
        s.runCommand("fill -1 100 -1 1 102 1 air");
        s.runCommand("setblock 2 100 0 stone");
        s.runCommand("setblock -2 101 0 glass");
        s.runCommand("tp @a 0.5 100 0.5 -90 0");
        ctx.waitTicks(20);
        int before = gravel(world);
        press(ctx, "toggle_nuker");
        int ticks = 0;
        while (gravel(world) > 0 && ticks++ < 200) ctx.waitTick();
        press(ctx, "toggle_nuker");
        int left = gravel(world);
        boolean othersIntact = world.getServer().computeOnServer(sv ->
                sv.overworld().getBlockState(new BlockPos(2, 100, 0)).is(Blocks.STONE)
                        && sv.overworld().getBlockState(new BlockPos(-2, 101, 0)).is(Blocks.GLASS)
                        && sv.overworld().getBlockState(new BlockPos(0, 99, 0)).is(Blocks.STONE));
        boolean released = ctx.computeOnClient(mc -> !mc.options.keyAttack.isDown() && !mc.options.keyUp.isDown());
        System.out.println("RESULT nuker: " + before + " -> " + left + " gravel in " + ticks + " ticks, othersIntact="
                + othersIntact + " keysReleased=" + released);
        if (left > 0 || !othersIntact || !released) throw new AssertionError("nuker failed");
    }

    private static void press(ClientGameTestContext ctx, String key) {
        ctx.getInput().pressKey(KeyMapping.get("key.flintmacro." + key));
        ctx.waitTicks(2);
    }

    private static int gravel(TestSingleplayerContext world) {
        return world.getServer().computeOnServer(sv -> {
            int n = 0;
            for (BlockPos b : BlockPos.betweenClosed(-12, 98, -12, 40, 110, 12))
                if (sv.overworld().getBlockState(b).is(Blocks.GRAVEL)) n++;
            return n;
        });
    }
}
