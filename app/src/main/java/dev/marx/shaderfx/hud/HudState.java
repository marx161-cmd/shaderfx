package dev.marx.shaderfx.hud;

import java.util.Random;

/**
 * Everything on the band's rail that is not pixels (scope.md 2026-11-10 SPEC): the five objects
 * (☭ temp, ⛧ down MB/s, flipped-⛧ up MB/s, battery icon, Tix clock) laid out left to right from the
 * ring's right edge + 24 px, their tip-over / fall / re-project state, the battery hero, and the Tix
 * glue. Time is passed in (ms), no Android imports: JVM-tested. CutoutFx packs the getters into uniforms.
 */
public final class HudState {
    public static final int OBJECTS = 5, TEMP = 0, DOWN = 1, UP = 2, BATTERY = 3, CLOCK = 4;
    public static final float GAP = 28f, GAP_MIN = 12f, EDGE_PAD = 12f;   // 2026-11-10 pad 24 -> 12: room for bigger glyphs
    public static final float GLYPH_H = 60f, ATLAS_CELL = 64f;   // 2026-11-10 user: 34 too small, clock right; the fit rule shrinks this to what the rail can hold
    public static final float BATT_W = 95f, TIX_W = 156f;      // Tix: 9 pip columns * 14 + 3 gaps * 10 (was 190)
    public static final float TIP_DEG = 70f;
    public static final long TIP_MS = 400L, FALL_MS = 4000L, REPROJECT_MS = 600L, HERO_RISE_MS = 150L, HERO_MS = 3000L;

    private final TixClock tix = new TixClock();
    private final Random rnd = new Random();
    private int[] adv = new int[19];
    private float ringRight, railY, rightEdge = 1250f, gap = GAP;
    private float glyphH = GLYPH_H;              // shrinks below GLYPH_H only when wide values would not fit at GAP_MIN
    private final float[] objX = new float[OBJECTS], objW = new float[OBJECTS];
    private int[] tempCodes = new int[0], downCodes = new int[0], upCodes = new int[0], battCodes = new int[0];
    private float battLevel, battCharging, battHot;
    private final long[] tipAt = new long[OBJECTS], fixAt = new long[OBJECTS], tapAt = new long[OBJECTS];
    public static final long TAP_MS = 300L;
    private long heroAt = -1L;
    private int hour = -1;

    public HudState() {
        java.util.Arrays.fill(adv, 32);
        java.util.Arrays.fill(tipAt, -1L);
        java.util.Arrays.fill(fixAt, -1L);
        java.util.Arrays.fill(tapAt, -1L);
    }

    /** Glyph advances from the atlas metrics row (cell px). */
    public void setAdvances(int[] advances) {
        adv = advances.clone();
        layout();
    }

    public void geometry(float ringRightX, float railYpx, float rightEdgePx) {
        ringRight = ringRightX;
        railY = railYpx;
        rightEdge = rightEdgePx;
        layout();
    }

    public void readouts(float tempC, double downBps, double upBps, int batteryPct, boolean charging, boolean hot, long nowMs) {
        tempCodes = Readouts.codes(Readouts.temp(tempC));
        downCodes = Readouts.codes(Readouts.mbps(downBps));
        upCodes = Readouts.codes(Readouts.mbps(upBps));
        battCodes = Readouts.codes(Readouts.battery(batteryPct));
        battLevel = Math.max(0, Math.min(100, batteryPct)) / 100f;
        battCharging = charging ? 1f : 0f;
        battHot = hot ? 1f : 0f;
        layout();
    }

    public void time(int h, int m, long nowMs) {
        if (hour >= 0 && h != hour) tix.hourly(nowMs);
        hour = h;
        tix.setTime(h, m);
    }

    private float textW(int sym, int[] codes, float h) {
        float s = h / ATLAS_CELL, w = adv[sym] * s;
        for (int c : codes) w += adv[c] * s;
        return w;
    }

    private void layout() {
        float start = ringRight + EDGE_PAD;
        // fit rule: the three readouts scale down together (never below 30 px) when they would push the clock past the edge
        float textAt1 = textW(Readouts.SYM_TEMP, tempCodes, GLYPH_H) + textW(Readouts.SYM_DOWN, downCodes, GLYPH_H)
                + textW(Readouts.SYM_UP_FLIPPED, upCodes, GLYPH_H);
        float roomForText = rightEdge - start - BATT_W - TIX_W - GAP_MIN * (OBJECTS - 1);
        glyphH = textAt1 > roomForText && textAt1 > 0f ? Math.max(30f, GLYPH_H * roomForText / textAt1) : GLYPH_H;
        objW[TEMP] = textW(Readouts.SYM_TEMP, tempCodes, glyphH);
        objW[DOWN] = textW(Readouts.SYM_DOWN, downCodes, glyphH);
        objW[UP] = textW(Readouts.SYM_UP_FLIPPED, upCodes, glyphH);
        objW[BATTERY] = BATT_W;
        objW[CLOCK] = TIX_W;
        float sum = 0f;
        for (float w : objW) sum += w;
        float room = rightEdge - start - sum;
        gap = Math.max(GAP_MIN, Math.min(GAP, room / (OBJECTS - 1)));
        float x = start;
        for (int i = 0; i < OBJECTS; i++) {
            objX[i] = x;
            x += objW[i] + gap;
        }
    }

    // ---- mischief ----
    public void tip(int obj, long nowMs) {
        if (obj < 0 || obj >= OBJECTS || tipAt[obj] >= 0) return;    // runs on SystemUI's main thread: never throw
        tipAt[obj] = nowMs;
        fixAt[obj] = -1L;
    }

    /** A passing paw: 300 ms of scanline jitter, nothing falls. */
    public void tap(int obj, long nowMs) {
        if (obj < 0 || obj >= OBJECTS) return;
        tapAt[obj] = nowMs;
    }

    /** 1 for objects currently knocked over (tipping, lying or re-projecting), for NekoBrain.objects(). */
    public float[] tipped(long nowMs) {
        float[] v = new float[OBJECTS];
        for (int i = 0; i < OBJECTS; i++) v[i] = tipAngle(i, nowMs) > 0f ? 1f : 0f;
        return v;
    }

    /** The cat sets it upright on arrival (or the user tapped it): re-project now, from the current angle. */
    public void fix(int obj, long nowMs) {
        if (obj < 0 || obj >= OBJECTS || tipAt[obj] < 0) return;
        fixAt[obj] = nowMs;
    }

    public void hero(long nowMs) {
        heroAt = nowMs;
    }

    public void batPip(long nowMs) {
        int g = rnd.nextInt(4), tries = 0;
        while (tries++ < 8) {
            int start = 0;
            for (int i = 0; i < g; i++) start += TixClock.GROUP_SIZES[i];
            for (int p = start; p < start + TixClock.GROUP_SIZES[g]; p++) {
                if (tix.lit(p)) { tix.bat(p, nowMs); return; }
            }
            g = (g + 1) % 4;
        }
    }

    public void recollectHour(long nowMs) {
        tix.hourly(nowMs);
    }

    private static float smooth(float u) {
        u = Math.max(0f, Math.min(1f, u));
        return u * u * (3f - 2f * u);
    }

    /** Tip angle in degrees; the fall has three phases: tip (400 ms), lie (4 s), re-project (600 ms). */
    private float tipAngle(int i, long now) {
        long t0 = tipAt[i];
        if (t0 < 0) return 0f;
        long dt = now - t0;
        float rise = TIP_DEG * smooth(dt / (float) TIP_MS);
        long reStart = fixAt[i] >= 0 ? fixAt[i] : t0 + TIP_MS + FALL_MS;
        if (now < reStart) return rise;
        float from = fixAt[i] >= 0 ? TIP_DEG * smooth((fixAt[i] - t0) / (float) TIP_MS) : TIP_DEG;
        float u = (now - reStart) / (float) REPROJECT_MS;
        if (u >= 1f) { tipAt[i] = -1L; fixAt[i] = -1L; return 0f; }
        return from * (1f - smooth(u));
    }

    public float[] objTip(long nowMs) {
        float[] v = new float[OBJECTS];
        for (int i = 0; i < OBJECTS; i++) v[i] = tipAngle(i, nowMs);
        return v;
    }

    /** 0..1 glitch strength: full while lying, fading during re-projection. */
    public float[] objGlitch(long nowMs) {
        float[] v = new float[OBJECTS];
        for (int i = 0; i < OBJECTS; i++) {
            if (tapAt[i] >= 0 && nowMs - tapAt[i] < TAP_MS) v[i] = 0.6f;
            if (tipAt[i] < 0) continue;
            long t0 = tipAt[i];
            long reStart = fixAt[i] >= 0 ? fixAt[i] : t0 + TIP_MS + FALL_MS;
            if (nowMs < t0 + TIP_MS) v[i] = 0.5f;
            else if (nowMs < reStart) v[i] = 1f;
            else v[i] = Math.max(0f, 1f - (nowMs - reStart) / (float) REPROJECT_MS);
        }
        return v;
    }

    public float heroScale(long nowMs) {
        if (heroAt < 0) return 1f;
        long dt = nowMs - heroAt;
        if (dt < 0) return 1f;
        if (dt < HERO_RISE_MS) return 1f + smooth(dt / (float) HERO_RISE_MS);
        if (dt < HERO_MS) return 2f;
        if (dt < HERO_MS + 300L) return 2f - smooth((dt - HERO_MS) / 300f);
        heroAt = -1L;
        return 1f;
    }

    /** Anything in motion (tips, hero, rolling pips) -> CutoutFx renders at full rate. */
    public boolean animating(long nowMs) {
        for (int i = 0; i < OBJECTS; i++) if (tipAt[i] >= 0 || (tapAt[i] >= 0 && nowMs - tapAt[i] < TAP_MS)) return true;
        if (heroAt >= 0 && nowMs - heroAt < HERO_MS + 300L) return true;
        for (float o : tix.offsetPack(nowMs)) if (o > 0f && o < 1f) return true;
        return false;
    }

    // ---- getters for the shader ----
    public float[] objX() { return objX.clone(); }
    public float[] objW() { return objW.clone(); }
    public float gap() { return gap; }
    public float railY() { return railY; }
    public float glyphH() { return glyphH; }
    public int[] tempCodes() { return tempCodes.clone(); }
    public int[] downCodes() { return downCodes.clone(); }
    public int[] upCodes() { return upCodes.clone(); }
    public int[] battCodes() { return battCodes.clone(); }
    public float battLevel() { return battLevel; }
    public float battCharging() { return battCharging; }
    public float battHot() { return battHot; }
    public float[] tixLit() { return tix.litPack(); }
    public float[] tixOffset(long nowMs) { return tix.offsetPack(nowMs); }
    public TixClock tix() { return tix; }
}
