package dev.marx.shaderfx.hud;

/**
 * Policy for the band's lens capture (scope.md 2026-11-10 SPEC "Lens"): the flag file's text gives the
 * interval (default 100 ms = 10 Hz, floor 8), "fast" (media playing) overrides to 33 ms, and a capture older
 * than STALE_MS means the shader falls back to its plain fill; the outage is logged once. Pure Java.
 */
public final class LensPolicy {
    public static final int DEFAULT_MS = 100, FAST_MS = 33, MIN_MS = 8;
    public static final long STALE_MS = 2000L;

    private int interval = DEFAULT_MS;
    private boolean fast;
    private long lastOk = -1L;
    private boolean staleLogged;

    public static int intervalFromFlag(String text) {
        if (text == null) return DEFAULT_MS;
        String t = text.trim();
        if (t.isEmpty()) return DEFAULT_MS;
        try {
            return Math.max(MIN_MS, Integer.parseInt(t));
        } catch (NumberFormatException e) {
            return DEFAULT_MS;
        }
    }

    public void setInterval(int ms) {
        interval = Math.max(MIN_MS, ms);
    }

    public void setFast(boolean on) {
        fast = on;
    }

    public int effectiveInterval() {
        return fast ? FAST_MS : interval;
    }

    public void captured(long nowMs) {
        lastOk = nowMs;
        staleLogged = false;
    }

    public boolean fresh(long nowMs) {
        return lastOk >= 0 && nowMs - lastOk < STALE_MS;
    }

    /** True exactly once per outage, the first time the capture is seen stale. */
    public boolean shouldLogStale(long nowMs) {
        if (lastOk < 0 || fresh(nowMs) || staleLogged) return false;
        staleLogged = true;
        return true;
    }
}
