package com.example.flintmacro;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The "legit nuker": chains through every gravel block that is in reach and in sight. It turns to each block and
 * holds the normal attack key, so mining speed is whatever the tool allows, with no wasted ticks in between.
 */
public final class Miner {
    private record Aim(BlockPos pos, float yaw, float pitch) {}

    private final Rotator rot;
    private final Map<BlockPos, Integer> skip = new HashMap<>();   // blocks that would not break -> retry tick
    private BlockPos target;
    private int tick, deadline, misses;
    private boolean attacking;

    public Miner(Rotator rot) { this.rot = rot; }

    /** Runs before the game's own input handling. Returns true while there is gravel to break. */
    public boolean tick(Minecraft mc, LocalPlayer p, int minY) {
        tick++;
        skip.values().removeIf(t -> t <= tick);

        if (target != null && !gravel(mc, target)) target = null;
        if (target != null && tick > deadline) giveUp();
        if (target == null) acquire(mc, p, minY);

        // Same raycast the game does a moment later: attack whenever real gravel is under the crosshair.
        BlockPos hit = p.pick(p.blockInteractionRange(), 1f, false) instanceof BlockHitResult h
                && h.getType() == HitResult.Type.BLOCK ? h.getBlockPos() : null;
        boolean onGravel = hit != null && allowed(mc, p, hit, minY);

        if (target != null && !rot.flicking() && !target.equals(hit)) {
            // The turn finished but we moved or something is in the way: aim again, or try another block.
            Aim a = ++misses > 3 ? null : aimFor(mc, p, target);
            if (a == null) giveUp(); else rot.flick(p, a.yaw, a.pitch);
        }
        if (onGravel || attacking) setAttack(mc, onGravel);
        return target != null;
    }

    public void stop(Minecraft mc) {
        if (attacking) setAttack(mc, false);
        if (target != null) rot.stop();
        target = null;
    }

    private void setAttack(Minecraft mc, boolean down) {
        mc.options.keyAttack.setDown(down);
        attacking = down;
    }

    private void giveUp() {
        skip.put(target, tick + 60);
        target = null;
    }

    private void acquire(Minecraft mc, LocalPlayer p, int minY) {
        Vec3 eye = p.getEyePosition();
        double range = p.blockInteractionRange();
        int r = (int) Math.ceil(range);
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos b : BlockPos.betweenClosed(BlockPos.containing(eye).offset(-r, -r, -r), BlockPos.containing(eye).offset(r, r, r))) {
            if (allowed(mc, p, b, minY) && !skip.containsKey(b) && eye.distanceTo(Vec3.atCenterOf(b)) < range + 0.5)
                found.add(b.immutable());
        }
        found.sort(Comparator.comparingDouble(b -> cost(p, eye, b)));

        for (BlockPos b : found) {
            Aim a = aimFor(mc, p, b);
            if (a == null) continue;
            target = b;
            misses = 0;
            holdBestTool(mc, p, mc.level.getBlockState(b));
            float perTick = mc.level.getBlockState(b).getDestroyProgress(p, mc.level, b);
            deadline = tick + 30 + (perTick > 0 ? (int) Math.min(200, 1 / perTick) : 0);
            rot.flick(p, a.yaw, a.pitch);
            return;
        }
    }

    /** Smallest turn first, so it sweeps through a bank instead of whipping back and forth. */
    private static double cost(LocalPlayer p, Vec3 eye, BlockPos b) {
        Vec3 c = Vec3.atCenterOf(b);
        double turn = Math.hypot(Mth.wrapDegrees(yawTo(eye, c) - p.getYRot()), pitchTo(eye, c) - p.getXRot());
        return turn + eye.distanceTo(c) * 4 + (b.getY() < p.getY() ? 60 : 0);
    }

    /** Finds a spot on a visible face of the block, or null if it is covered or out of reach. */
    private static Aim aimFor(Minecraft mc, LocalPlayer p, BlockPos b) {
        Vec3 eye = p.getEyePosition(), c = Vec3.atCenterOf(b);
        double range = p.blockInteractionRange() - 0.05;
        var rnd = ThreadLocalRandom.current();
        for (Direction d : Direction.values()) {
            Vec3 n = d.getUnitVec3();
            if (eye.subtract(c).dot(n) <= 0.5) continue;
            double u = rnd.nextDouble(-0.25, 0.25), v = rnd.nextDouble(-0.25, 0.25);
            Vec3 pt = c.add(n.scale(0.5)).add(n.x != 0 ? 0 : u, n.y != 0 ? 0 : v, n.z != 0 ? 0 : n.x != 0 ? u : v);
            Vec3 dir = pt.subtract(eye).normalize();
            if (pt.distanceTo(eye) > range) continue;
            BlockHitResult h = mc.level.clip(new ClipContext(eye, eye.add(dir.scale(range)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            if (h.getType() == HitResult.Type.BLOCK && h.getBlockPos().equals(b))
                return new Aim(b, yawTo(eye, pt), pitchTo(eye, pt));
        }
        return null;
    }

    /** Gravel, not below the allowed depth, and not the block we are standing on. */
    private static boolean allowed(Minecraft mc, LocalPlayer p, BlockPos b, int minY) {
        return b.getY() >= minY && gravel(mc, b) && !b.equals(p.blockPosition().below());
    }

    private static boolean gravel(Minecraft mc, BlockPos b) { return mc.level.getBlockState(b).is(Blocks.GRAVEL); }

    static float yawTo(Vec3 from, Vec3 to) { return (float) Math.toDegrees(Math.atan2(from.x - to.x, to.z - from.z)); }

    static float pitchTo(Vec3 from, Vec3 to) {
        return (float) -Math.toDegrees(Math.atan2(to.y - from.y, Math.hypot(to.x - from.x, to.z - from.z)));
    }

    /** Picks the hotbar slot with the most flint per tick: digging speed x drop chance. Silk Touch gives none. */
    private static void holdBestTool(Minecraft mc, LocalPlayer p, BlockState gravel) {
        var inv = p.getInventory();
        int best = inv.getSelectedSlot();
        double bestScore = flintRate(mc, inv.getItem(best), gravel);
        for (int i = 0; i < 9; i++) {
            double s = flintRate(mc, inv.getItem(i), gravel);
            if (s > bestScore * 1.01) { bestScore = s; best = i; }
        }
        if (best != inv.getSelectedSlot()) inv.setSelectedSlot(best);
    }

    private static double flintRate(Minecraft mc, ItemStack s, BlockState gravel) {
        if (level(mc, s, Enchantments.SILK_TOUCH) > 0) return 0;
        double speed = s.getDestroySpeed(gravel);
        int eff = level(mc, s, Enchantments.EFFICIENCY);
        if (speed > 1 && eff > 0) speed += eff * eff + 1;
        double chance = switch (level(mc, s, Enchantments.FORTUNE)) { case 0 -> 0.1; case 1 -> 1 / 7.0; case 2 -> 0.25; default -> 1; };
        double ticks = speed >= 18 ? 1 : Math.ceil(18 / speed) + 5;   // gravel hardness 0.6; 5 = vanilla gap between blocks
        return chance / ticks;
    }

    private static int level(Minecraft mc, ItemStack s, ResourceKey<Enchantment> key) {
        if (s.isEmpty()) return 0;
        Holder<Enchantment> h = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(key).orElse(null);
        return h == null ? 0 : EnchantmentHelper.getItemEnchantmentLevel(h, s);
    }
}
