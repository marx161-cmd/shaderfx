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
    public void scramble_keepsCount_changesPositions() {
        TixClock c = new TixClock();
        c.setTime(18, 56);
        java.util.Random r = new java.util.Random(7);
        for (int g = 0; g < 4; g++) {
            float[] before = c.litPack();
            c.scramble(g, r);
            assertArrayEquals(new int[]{1, 8, 5, 6}, litCounts(c));
            boolean moved = false;
            for (int i = 0; i < 27; i++) if (before[i] != c.litPack()[i]) moved = true;
            assertTrue("group " + g + " moved", moved);
        }
        for (float o : c.offsetPack(1000L)) assertEquals(0f, o, 0f);
    }

    @Test
    public void scrambled_thenMinuteTick_stillReadsTime() {
        TixClock c = new TixClock();
        c.setTime(18, 59);
        java.util.Random r = new java.util.Random(3);
        for (int k = 0; k < 50; k++) c.scramble(r.nextInt(4), r);
        c.setTime(19, 0);
        assertArrayEquals(new int[]{1, 9, 0, 0}, litCounts(c));
    }
}
