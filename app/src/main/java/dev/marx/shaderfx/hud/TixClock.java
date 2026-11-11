package dev.marx.shaderfx.hud;

/**
 * Tix clock state (scope.md 2026-11-10, rule fixed 2026-11-11): four pip groups [3][9][6][9] = hour tens, hour ones,
 * minute tens, minute ones; the digit is HOW MANY pips of a group are lit. Minute ticks light/unlight one pip IN PLACE.
 * The cat batting a group SCRAMBLES which of its pips are lit (same count) — nothing ever leaves the clock, so it
 * always reads the true time. Pure Java, no Android imports: JVM-tested.
 */
public final class TixClock {
    public static final int[] GROUP_SIZES = {3, 9, 6, 9};
    public static final int PIPS = 27;

    private final boolean[] lit = new boolean[PIPS];
    private final int[] digit = new int[4];

    public int group(int pip) {
        int g = 0, start = 0;
        while (g < 3 && pip >= start + GROUP_SIZES[g]) { start += GROUP_SIZES[g]; g++; }
        return g;
    }

    public static int groupStart(int g) {
        int s = 0;
        for (int i = 0; i < g; i++) s += GROUP_SIZES[i];
        return s;
    }

    public void setTime(int hour24, int minute) {
        int[] d = {hour24 / 10, hour24 % 10, minute / 10, minute % 10};
        for (int g = 0; g < 4; g++) {
            digit[g] = d[g];
            adjust(g);
        }
    }

    public int digit(int g) {
        return digit[g];
    }

    /** Light the lowest unlit pips / unlight the highest lit pips until the group reads its digit. */
    private void adjust(int g) {
        int s = groupStart(g), e = s + GROUP_SIZES[g];
        int count = litCount(g);
        for (int i = s; i < e && count < digit[g]; i++) if (!lit[i]) { lit[i] = true; count++; }
        for (int i = e - 1; i >= s && count > digit[g]; i--) if (lit[i]) { lit[i] = false; count--; }
    }

    public int litCount(int g) {
        int s = groupStart(g), e = s + GROUP_SIZES[g], n = 0;
        for (int i = s; i < e; i++) if (lit[i]) n++;
        return n;
    }

    /** True when scrambling the group can change anything (some pips lit, some dark). */
    public boolean scramblable(int g) {
        return digit[g] > 0 && digit[g] < GROUP_SIZES[g];
    }

    /** The cat's bat: pick a new random set of lit pips in group g, same count, different from the current one. */
    public void scramble(int g, java.util.Random rnd) {
        if (!scramblable(g)) return;
        int s = groupStart(g), n = GROUP_SIZES[g];
        boolean[] before = new boolean[n];
        for (int i = 0; i < n; i++) before[i] = lit[s + i];
        for (int tries = 0; tries < 16; tries++) {
            int[] idx = new int[n];
            for (int i = 0; i < n; i++) idx[i] = i;
            for (int i = n - 1; i > 0; i--) { int j = rnd.nextInt(i + 1); int t = idx[i]; idx[i] = idx[j]; idx[j] = t; }
            for (int i = 0; i < n; i++) lit[s + i] = false;
            for (int k = 0; k < digit[g]; k++) lit[s + idx[k]] = true;
            boolean same = true;
            for (int i = 0; i < n; i++) if (lit[s + i] != before[i]) { same = false; break; }
            if (!same) return;
        }
    }

    public boolean lit(int pip) {
        return lit[pip];
    }

    public float[] litPack() {
        float[] v = new float[PIPS];
        for (int i = 0; i < PIPS; i++) v[i] = lit[i] ? 1f : 0f;
        return v;
    }

    /** Kept for the shader's iTixOff uniform (same size, no shader push needed): pips never roll away now. */
    public float[] offsetPack(long nowMs) {
        return new float[PIPS];
    }
}
