package com.example.flintmacro;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Turns the player's actual view every rendered frame, through the same Entity#turn call the mouse uses.
 * Flicks to a block follow an ease-in/ease-out curve; walking uses a smooth follow.
 */
public final class Rotator {
    private enum Mode { NONE, FLICK, FOLLOW }

    private Mode mode = Mode.NONE;
    private double yaw, pitch;          // FLICK: total turn left to spread out. FOLLOW: absolute goal.
    private double done, elapsed, duration;
    private long last;

    public void flick(LocalPlayer p, float goalYaw, float goalPitch) {
        yaw = Mth.wrapDegrees(goalYaw - p.getYRot());
        pitch = goalPitch - p.getXRot();
        double dist = Math.hypot(yaw, pitch);
        // Bigger turns take longer: about 65 ms for a nudge, up to 230 ms for a half turn.
        duration = Math.min(230, 50 + dist * 1.5) * ThreadLocalRandom.current().nextDouble(0.9, 1.1);
        done = elapsed = 0;
        mode = Mode.FLICK;
    }

    public void follow(float goalYaw, float goalPitch) {
        yaw = goalYaw;
        pitch = goalPitch;
        mode = Mode.FOLLOW;
    }

    public void stop() { mode = Mode.NONE; }

    public boolean flicking() { return mode == Mode.FLICK; }

    /** Called once per rendered frame. */
    public void frame(LocalPlayer p) {
        long now = System.nanoTime();
        double ms = Math.min(50, (now - last) / 1e6);
        last = now;
        switch (mode) {
            case FLICK -> {
                elapsed += ms;
                double t = Math.min(1, elapsed / duration);
                double eased = t * t * t * (10 - 15 * t + 6 * t * t);
                turn(p, yaw * (eased - done), pitch * (eased - done));
                done = eased;
                if (t >= 1) mode = Mode.NONE;
            }
            case FOLLOW -> {
                double k = 1 - Math.exp(-ms / 90);
                double max = 0.36 * ms;
                turn(p, cap(Mth.wrapDegrees((float) yaw - p.getYRot()) * k, max), cap((pitch - p.getXRot()) * k, max));
            }
            case NONE -> { }
        }
    }

    private static double cap(double v, double max) { return Math.clamp(v, -max, max); }

    /** Entity#turn takes mouse units, which it scales by 0.15 to get degrees. */
    private static void turn(LocalPlayer p, double dYaw, double dPitch) { p.turn(dYaw / 0.15, dPitch / 0.15); }
}
