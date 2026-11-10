package dev.marx.shaderfx.hud;

import static org.junit.Assert.*;

import org.junit.Test;

public class TixClockTest {

    private static int[] litCounts(TixClock c) {
        int[] n = new int[4];
        for (int p = 0; p < TixClock.PIPS; p++) if (c.lit(p)) n[c.group(p)]++;
        return n;
    }

    private static int firstLit(TixClock c, int group) {
        for (int p = 0; p < TixClock.PIPS; p++) if (c.group(p) == group && c.lit(p)) return p;
        return -1;
    }

    @Test
    public void setTime_23_45_lightsCounts() {
        TixClock c = new TixClock();
        c.setTime(23, 45);
        assertArrayEquals(new int[]{2, 3, 4, 5}, litCounts(c));
    }

    @Test
    public void setTime_00_00_allDark_and27Pips() {
        TixClock c = new TixClock();
        c.setTime(0, 0);
        assertArrayEquals(new int[]{0, 0, 0, 0}, litCounts(c));
        int sum = 0;
        for (int s : TixClock.GROUP_SIZES) sum += s;
        assertEquals(27, sum);
        assertEquals(27, TixClock.PIPS);
    }

    @Test
    public void minuteTick_changesOnePipInPlace() {
        TixClock c = new TixClock();
        c.setTime(10, 8);
        float[] before = c.litPack();
        c.setTime(10, 9);
        float[] after = c.litPack();
        int changed = 0;
        for (int i = 0; i < 27; i++) if (before[i] != after[i]) changed++;
        assertEquals(1, changed);
    }

    @Test
    public void bat_rollsOutAndUnlights() {
        TixClock c = new TixClock();
        c.setTime(23, 45);
        int p = firstLit(c, 3);
        c.bat(p, 0L);
        assertFalse(c.lit(p));
        float mid = c.offsetPack(500L)[p];
        assertTrue("mid offset " + mid, mid > 0.3f && mid < 0.7f);
        assertEquals(1f, c.offsetPack(1000L)[p], 1e-6f);
        assertEquals(4, litCounts(c)[3]);
    }

    @Test
    public void recollect_restoresDigit() {
        TixClock c = new TixClock();
        c.setTime(23, 45);
        int p = firstLit(c, 3);
        c.bat(p, 0L);
        c.recollect(3, 2000L);
        assertEquals(5, litCounts(c)[3]);
        assertEquals(0f, c.offsetPack(2000L)[p], 1e-6f);
    }

    @Test
    public void hourly_recollectsAll() {
        TixClock c = new TixClock();
        c.setTime(23, 45);
        c.bat(firstLit(c, 1), 0L);
        c.bat(firstLit(c, 3), 0L);
        assertArrayEquals(new int[]{2, 2, 4, 4}, litCounts(c));
        c.hourly(5000L);
        assertArrayEquals(new int[]{2, 3, 4, 5}, litCounts(c));
    }
}
