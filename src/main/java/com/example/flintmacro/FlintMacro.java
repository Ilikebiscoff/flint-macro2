package com.example.flintmacro;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Two modes that share the same miner:
 *   G  macro: walks the saved path and clears gravel along it
 *   N  nuker: no path; you move, it clears gravel in reach
 * Path keys: H record on/off, J add waypoint here, K clear path
 */
public class FlintMacro implements ClientModInitializer {
    private enum Mode { OFF, MACRO, NUKER }

    private static final double ARRIVE = 1.3;
    private static FlintMacro instance;

    private final PathStore path = new PathStore();
    private final Rotator rot = new Rotator();
    private final Miner miner = new Miner(rot);
    private KeyMapping macroKey, nukerKey, recordKey, addKey, clearKey;

    private Mode mode = Mode.OFF;
    private boolean recording, walking;
    private int wp, stuck;
    private Vec3 lastRec;
    private String notice;                // updater message waiting until you're in a world

    @Override
    public void onInitializeClient() {
        instance = this;
        path.load();
        macroKey = reg("toggle_macro", InputConstants.KEY_G);
        nukerKey = reg("toggle_nuker", InputConstants.KEY_N);
        recordKey = reg("toggle_recording", InputConstants.KEY_H);
        addKey = reg("add_waypoint", InputConstants.KEY_J);
        clearKey = reg("clear_path", InputConstants.KEY_K);
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        Updater.start(s -> Minecraft.getInstance().execute(() -> notice = s));
    }

    /** Called every rendered frame by MouseHandlerMixin. */
    public static void onFrame() {
        Minecraft mc = Minecraft.getInstance();
        if (instance != null && mc.player != null && instance.active(mc)) instance.rot.frame(mc.player);
    }

    private static KeyMapping reg(String name, int key) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.flintmacro." + name, InputConstants.Type.KEYBOARD, key, KeyMapping.Category.MISC));
    }

    private static void msg(LocalPlayer p, String s) { p.sendOverlayMessage(Component.literal("[Flint] " + s)); }

    /** Paused while a menu or chat is open, or the window is not focused. */
    private boolean active(Minecraft mc) { return mode != Mode.OFF && mc.mouseHandler.isMouseGrabbed(); }

    private void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) { release(mc); mode = Mode.OFF; recording = false; return; }
        if (notice != null) { p.sendSystemMessage(Component.literal("[Flint] " + notice)); notice = null; }

        keys(mc, p);
        if (recording && (lastRec == null || p.position().distanceTo(lastRec) >= 2)) addPoint(p);
        if (!active(mc)) { release(mc); return; }

        if (mode == Mode.NUKER) {
            miner.tick(mc, p, p.blockPosition().getY() - 1);
            return;
        }
        // Dig at most one block below the path, so a gravel floor doesn't become a pit.
        int minY = Mth.floor(path.points.get(nearest(p.position())).y) - 1;
        if (miner.tick(mc, p, minY)) stopWalking(mc);
        else walk(mc, p);
    }

    private void keys(Minecraft mc, LocalPlayer p) {
        while (macroKey.consumeClick()) {
            if (path.points.isEmpty()) { msg(p, "no path yet - press H and walk your route"); continue; }
            wp = nearest(p.position());
            toggle(mc, p, Mode.MACRO);
        }
        while (nukerKey.consumeClick()) toggle(mc, p, Mode.NUKER);
        while (recordKey.consumeClick()) {
            recording = !recording;
            lastRec = null;
            if (!recording) path.save();
            msg(p, recording ? "recording - walk your route" : "saved " + path.points.size() + " points");
        }
        while (addKey.consumeClick()) {
            addPoint(p);
            path.save();
            msg(p, "waypoint " + path.points.size());
        }
        while (clearKey.consumeClick()) {
            path.points.clear();
            path.save();
            if (mode == Mode.MACRO) toggle(mc, p, Mode.MACRO);
            msg(p, "path cleared");
        }
    }

    private void toggle(Minecraft mc, LocalPlayer p, Mode m) {
        release(mc);
        mode = mode == m ? Mode.OFF : m;
        msg(p, m.name().toLowerCase() + (mode == m ? " on" : " off"));
    }

    private void addPoint(LocalPlayer p) {
        lastRec = p.position();
        path.points.add(new PathStore.Waypoint(lastRec.x, lastRec.y, lastRec.z));
    }

    private void walk(Minecraft mc, LocalPlayer p) {
        if (wp >= path.points.size()) wp = 0;
        PathStore.Waypoint w = path.points.get(wp);
        Vec3 pos = p.position();
        double dx = w.x - pos.x, dz = w.z - pos.z;
        if (Math.hypot(dx, dz) < ARRIVE) {
            // "warp" waypoints: run w.command here once warps are added.
            wp++;
            stuck = 0;
            return;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        rot.follow(yaw, 15);
        walking = true;
        mc.options.keyUp.setDown(Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) < 50);

        // Hop over one-block steps; skip the waypoint if we stay wedged.
        mc.options.keyJump.setDown(p.horizontalCollision && p.onGround());
        if (!p.horizontalCollision) stuck = 0;
        else if (++stuck > 60) { wp++; stuck = 0; }
    }

    private int nearest(Vec3 pos) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < path.points.size(); i++) {
            PathStore.Waypoint w = path.points.get(i);
            double d = pos.distanceToSqr(w.x, w.y, w.z);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private void stopWalking(Minecraft mc) {
        if (!walking) return;
        walking = false;
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    /** Lets go of only the keys we are holding, so your own input is never cut off. */
    private void release(Minecraft mc) {
        stopWalking(mc);
        miner.stop(mc);
        rot.stop();
    }
}
