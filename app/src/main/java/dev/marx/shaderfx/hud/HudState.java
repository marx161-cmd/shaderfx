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
    // 2026-11-10 12:40 user: "all too big, clock shoved out of the rounded corner, sizes keep changing": ONE fixed small size
    // for everything (the old fit-rule floor), objects bunched left of the rail with a small gap, no fit rule any more.
    public static final float GAP = 14f, GAP_MIN = 8f, EDGE_PAD = 12f;    // gap shrinks to GAP_MIN only if the rail would overflow
    public static final float GLYPH_H = 30f, ATLAS_CELL = 64f;   // fixed (was 60 with a fit rule down to 30)
    // HUD_K (2026-11-14, user: "make them larger, they only use half the available height"): one scale for every
    // object on the rail; the readout digits (GLYPH_H) stay. cutout.agsl PIP_* must be the same multiple (10 / 3.5 / 7).
    public static final float HUD_K = 1.4f;
    public static final float SYM_H = 34f * HUD_K, BATT_H = 28f * HUD_K, NET_GAP = 6f;
    // FaintUI battery 24x15 units at BATT_H tall; Tix 9 pip columns * PIP_PITCH + 3 group gaps (10 / 7 at HUD_K 1) = 111, 30 tall
    public static final float BATT_W = 24f * BATT_H / 15f, TIX_W = (9f * 10f + 3f * 7f) * HUD_K;
    // HUD v2 (scope.md 2026-11-10 evening): the ROM's crDroid icon styles, drawn analytically in cutout.agsl.
    // SYM_H = ink height px of the tank and the dot triangle; the battery is landscape, BATT_H px tall.
    // Ink boxes (vector units): Origami 16.45 x 12.21 (temp since 2026-11-14, landscape -> BATT_H tall; was the Aquarium
    // tank 16.88 x 16.34 at SYM_H), Nothing dots 12.75 x 12.55, FaintUI battery 24 x 15.
    public static final float TEMP_W = 16.45f * BATT_H / 12.21f, NET_W = 12.75f * SYM_H / 12.55f;
    public static final long SHOW_IN_MS = 250L, SHOW_MS = 3000L, SHOW_OUT_MS = 350L;
    public static final float TIP_DEG = 70f;
    public static final long TIP_MS = 400L, FALL_MS = 4000L, REPROJECT_MS = 600L, HERO_RISE_MS = 150L, HERO_MS = 3000L;

    private final TixClock tix = new TixClock();
    private final Random rnd = new Random();
    private int[] adv = new int[19];
    private float ringRight, railY, rightEdge = 1250f, gap = GAP;
    private float glyphH = GLYPH_H;              // constant since 2026-11-10 12:40 (no fit rule)
    private final float[] objX = new float[OBJECTS], objW = new float[OBJECTS];
    private int[] tempCodes = new int[0], downCodes = new int[0], upCodes = new int[0], battCodes = new int[0];
    private float battLevel, battCharging, battHot, tempFill, tempBand, downFill, upFill, downBand, upBand;
    private final long[] showAt = {-1L, -1L, -1L, -1L};   // tap -> the exact number drops below the bar (temp, down, up, battery)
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
        tempCodes = append(Readouts.codes(Readouts.temp(tempC)), Readouts.CELL_DEGREE);
        int t = Math.round(tempC);
        tempBand = t < 30 ? 0f : (t < 40 ? 1f : 2f);                        // 0 blue (20s), 1 green (30s), 2 red (40+)
        tempFill = t < 20 ? 0.1f : (t >= 50 ? 1f : (Math.floorMod(t, 10) + 1) / 10f);   // 30 = 10 % sliver .. 39 = full
        downFill = netFill(downBps);
        upFill = netFill(upBps);
        downCodes = Readouts.codes(Readouts.rate(downBps));        // < 0 = no connection
        downBand = Readouts.rateBand(downBps);
        upBand = Readouts.rateBand(upBps);
        upCodes = Readouts.codes(Readouts.rate(upBps));
        battCodes = append(Readouts.codes(Readouts.battery(batteryPct)), Readouts.CELL_PERCENT);
        battLevel = Math.max(0, Math.min(100, batteryPct)) / 100f;
        battCharging = charging ? 1f : 0f;
        battHot = hot ? 1f : 0f;
        layout();
    }

    private static int[] append(int[] a, int c) {
        int[] o = java.util.Arrays.copyOf(a, a.length + 1);
        o[a.length] = c;
        return o;
    }

    /** Log fill: 3.2 KB/s -> 0 .. 100 MB/s -> 1 (each 10x ~ 22 %). */
    public static float netFill(double bps) {
        if (bps <= 0) return 0f;
        return (float) Math.max(0.0, Math.min(1.0, (Math.log10(bps) - 3.5) / 4.5));
    }

    /** User tapped symbol obj (TEMP..BATTERY): its exact number drops out below the bar for SHOW_MS. */
    public void show(int obj, long nowMs) {
        if (obj < 0 || obj > BATTERY) return;
        showAt[obj] = nowMs;
    }

    /** Index of the object under screen x, or -1. */
    public int objectAt(float x) {
        for (int i = 0; i < OBJECTS; i++) if (x >= objX[i] - gap * 0.5f && x <= objX[i] + objW[i] + gap * 0.5f) return i;
        return -1;
    }

    /** 0..1 envelope per readout (temp, down, up, battery): in 250 ms, hold to 3 s, out 350 ms. */
    public float[] showEnv(long nowMs) {
        float[] v = new float[4];
        for (int i = 0; i < 4; i++) {
            long t0 = showAt[i];
            if (t0 < 0) continue;
            long dt = nowMs - t0;
            if (dt < 0) continue;
            if (dt < SHOW_IN_MS) v[i] = smooth(dt / (float) SHOW_IN_MS);
            else if (dt < SHOW_MS) v[i] = 1f;
            else if (dt < SHOW_MS + SHOW_OUT_MS) v[i] = 1f - smooth((dt - SHOW_MS) / (float) SHOW_OUT_MS);
            else showAt[i] = -1L;
        }
        return v;
    }

    public void time(int h, int m, long nowMs) {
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
        glyphH = GLYPH_H;                        // one fixed size: the user does not want the readouts to change size
        objW[TEMP] = TEMP_W;                     // HUD v2: symbols only, fixed widths
        objW[DOWN] = NET_W;
        objW[UP] = NET_W;
        objW[BATTERY] = BATT_W;
        objW[CLOCK] = TIX_W;
        float sum = 0f;
        for (float w : objW) sum += w;
        float room = rightEdge - start - sum - NET_GAP;
        gap = Math.max(GAP_MIN, Math.min(GAP, room / (OBJECTS - 2)));
        // 2026-11-10 evening user: "align them right side as before we took over" -> the group ends at the right edge
        // (stock layout), the left of the rail stays free; never starts left of the ring.
        float total = sum + NET_GAP + gap * (OBJECTS - 2);
        float x = Math.max(start, rightEdge - total);
        for (int i = 0; i < OBJECTS; i++) {
            objX[i] = x;
            x += objW[i] + (i == DOWN ? NET_GAP : gap);   // the net pair sits close together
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

    public void batPip(long nowMs) {                                // the cat scrambles one group (same digit)
        int g = rnd.nextInt(4);
        for (int tries = 0; tries < 4; tries++, g = (g + 1) % 4) {
            if (tix.scramblable(g)) { tix.scramble(g, rnd); return; }
        }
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
        for (long t0 : showAt) if (t0 >= 0 && nowMs - t0 < SHOW_MS + SHOW_OUT_MS + 50L) return true;
        for (float o : tix.offsetPack(nowMs)) if (o > 0f && o < 1f) return true;
        return false;
    }

    // ---- getters for the shader ----
    public float[] objX() { return objX.clone(); }
    public float[] objW() { return objW.clone(); }
    public float gap() { return gap; }
    public float railY() { return railY; }
    public float glyphH() { return glyphH; }
    public float symH() { return SYM_H; }
    /** temp fill, temp band (0 blue, 1 green, 2 red), down fill, up fill */
    public float[] fills() { return new float[] {tempFill, tempBand, downFill, upFill}; }
    /** down, up: 0 = KB/s (blue), 1 = MB/s (green), 2 = no connection (red) - the unit is the colour. */
    public float[] netBands() { return new float[] {downBand, upBand}; }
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
