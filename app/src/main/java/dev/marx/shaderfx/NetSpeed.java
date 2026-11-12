package dev.marx.shaderfx;

import android.os.Handler;
import android.os.SystemClock;

import dev.marx.shaderfx.cutout.hook.NetworkSpeedMonitor;

/**
 * Down/up bytes per second for the band's ⛧ readouts (scope.md 2026-11-10): sampled every second on the
 * transport interface (phdp's pick: Wi-Fi/mobile, so a tailnet tunnel is not counted twice), EMA 0.5.
 * A spike = the 1 s rate above 10x the trailing 10 s average and above 1 MB/s -> one onSpike per burst.
 */
final class NetSpeed implements Runnable {
    interface SpikeListener { void onSpike(); }
    private static final long PERIOD_MS = 1000L;
    private final Handler h;
    private final SpikeListener spike;
    private String iface;
    private long rx = -1, tx = -1, at;
    private double down = -1, up = -1, trail = -1;
    private boolean inSpike;

    NetSpeed(Handler main, SpikeListener spike) {
        h = main;
        this.spike = spike;
        h.post(this);
    }

    double downBps() { return Math.max(0, down); }
    double upBps() { return Math.max(0, up); }
    /** An active network exists (Wi-Fi / mobile under the tailnet); false = offline -> HUD red. */
    boolean connected() { return iface != null; }

    @Override
    public void run() {
        try {
            String i = NetworkSpeedMonitor.ifaceNow();
            long r = NetworkSpeedMonitor.rxBytes(i), t = NetworkSpeedMonitor.txBytes(i), now = SystemClock.elapsedRealtime();
            if (i != null && i.equals(iface) && rx >= 0 && r >= rx && t >= tx && now > at) {
                double dt = (now - at) / 1000.0;
                double d = (r - rx) / dt, u = (t - tx) / dt;
                down = down < 0 ? d : 0.5 * down + 0.5 * d;
                up = up < 0 ? u : 0.5 * up + 0.5 * u;
                trail = trail < 0 ? d : 0.9 * trail + 0.1 * d;
                boolean s = d > 1_000_000 && d > 10 * Math.max(trail, 1);
                if (s && !inSpike && spike != null) spike.onSpike();
                inSpike = s;
            } else {
                down = up = -1;
            }
            iface = i; rx = r; tx = t; at = now;
        } catch (Throwable ignored) {
        }
        h.postDelayed(this, PERIOD_MS);
    }
}
