package dev.marx.shaderfx.hud;

/**
 * Tix clock state (scope.md 2026-11-10): four pip groups [3][9][6][9] = hour tens, hour ones, minute tens,
 * minute ones; the digit is HOW MANY pips of a group are lit. Minute ticks light/unlight one pip IN PLACE.
 * Positions only change when the cat bats a pip: it rolls off along the rail (offset 0..1, eased, 1 s) and
 * counts as unlit until its group is recollected (by her next bat on that group, or on the hour).
 * Pure Java, no Android imports: JVM-tested.
 */
public final class TixClock {
    public static final int[] GROUP_SIZES = {3, 9, 6, 9};
    public static final int PIPS = 27;
    private static final long ROLL_MS = 1000L;

    private final boolean[] lit = new boolean[PIPS];
    private final long[] batAt = new long[PIPS];        // -1 = in place
    private final int[] digit = new int[4];

    public TixClock() {
        for (int i = 0; i < PIPS; i++) batAt[i] = -1L;
    }

    public int group(int pip) {
        int g = 0, start = 0;
        while (g < 3 && pip >= start + GROUP_SIZES[g]) { start += GROUP_SIZES[g]; g++; }
        return g;
    }

    private int groupStart(int g) {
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

    /** Light the lowest unlit (in-place) pips / unlight the highest lit pips until the group reads its digit. */
    private void adjust(int g) {
        int s = groupStart(g), e = s + GROUP_SIZES[g];
        int count = litCount(g);
        while (count < digit[g]) {
            int p = -1;
            for (int i = s; i < e; i++) if (!lit[i] && batAt[i] < 0) { p = i; break; }
            if (p < 0) break;                              // every unlit pip is rolled away
            lit[p] = true;
            count++;
        }
        while (count > digit[g]) {
            int p = -1;
            for (int i = e - 1; i >= s; i--) if (lit[i]) { p = i; break; }
            if (p < 0) break;
            lit[p] = false;
            count--;
        }
    }

    private int litCount(int g) {
        int s = groupStart(g), e = s + GROUP_SIZES[g], n = 0;
        for (int i = s; i < e; i++) if (lit[i]) n++;
        return n;
    }

    public void bat(int pip, long nowMs) {
        if (pip < 0 || pip >= PIPS || batAt[pip] >= 0) return;
        lit[pip] = false;
        batAt[pip] = nowMs;
    }

    public void recollect(int group, long nowMs) {
        int s = groupStart(group), e = s + GROUP_SIZES[group];
        for (int i = s; i < e; i++) batAt[i] = -1L;
        adjust(group);
    }

    public void hourly(long nowMs) {
        for (int g = 0; g < 4; g++) recollect(g, nowMs);
    }

    public boolean lit(int pip) {
        return lit[pip];
    }

    public float offset(int pip, long nowMs) {
        if (batAt[pip] < 0) return 0f;
        float u = (nowMs - batAt[pip]) / (float) ROLL_MS;
        if (u <= 0f) return 0f;
        if (u >= 1f) return 1f;
        return u * u * (3f - 2f * u);                      // smoothstep
    }

    public float[] litPack() {
        float[] v = new float[PIPS];
        for (int i = 0; i < PIPS; i++) v[i] = lit[i] ? 1f : 0f;
        return v;
    }

    public float[] offsetPack(long nowMs) {
        float[] v = new float[PIPS];
        for (int i = 0; i < PIPS; i++) v[i] = offset(i, nowMs);
        return v;
    }
}
