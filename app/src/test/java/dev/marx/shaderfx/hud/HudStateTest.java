package dev.marx.shaderfx.hud;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

public class HudStateTest {
    private HudState h;

    @Before
    public void setUp() {
        h = new HudState();
        int[] adv = new int[19];
        java.util.Arrays.fill(adv, 16);                 // 16 px per glyph at bar scale
        h.setAdvances(adv);
        h.geometry(701f, 63f, 1208f);                   // ring right edge, rail y, right edge (CutoutFx.RIGHT_EDGE)
    }

    @Test
    public void layout_order_and_noOverlap() {
        h.readouts(32f, 5_200_000, 100_000, 64, false, false, 0L);
        h.time(23, 45, 0L);
        float[] x = h.objX(), w = h.objW();
        assertEquals(5, x.length);
        assertEquals("right-aligned: clock ends at the right edge", 1208f, x[4] + w[4], 0.01f);
        assertTrue("never left of the ring", x[0] >= 701f + HudState.EDGE_PAD);
        for (int i = 0; i + 1 < 5; i++) {
            float g = i == HudState.DOWN ? HudState.NET_GAP : HudState.GAP;
            assertTrue("object " + i + " overlaps " + (i + 1), x[i] + w[i] + g <= x[i + 1] + 0.01f);
        }
        assertTrue("clock past the right edge", x[4] + w[4] <= 1208f + 0.01f);
        assertEquals(HudState.TIX_W, w[4], 0.01f);
        assertEquals(HudState.BATT_W, w[3], 0.01f);
        assertEquals(HudState.TEMP_W, w[0], 0.01f);
        assertEquals(HudState.NET_W, w[1], 0.01f);
    }

    @Test
    public void symbols_fixedWidth_whateverTheValues() {
        h.readouts(99f, 999_000_000, 999_000_000, 100, false, false, 0L);
        float[] w1 = h.objW();
        h.readouts(5f, 0, 0, 3, false, false, 0L);
        assertArrayEquals(w1, h.objW(), 0.001f);
        assertEquals(HudState.GAP, h.gap(), 0.01f);
    }

    @Test
    public void tempFill_decadeColours() {
        h.readouts(34f, 0, 0, 50, false, false, 0L);
        assertEquals(0.5f, h.fills()[0], 1e-4f);  assertEquals(1f, h.fills()[1], 0f);   // 30s green, 34 = 50 %
        h.readouts(39f, 0, 0, 50, false, false, 0L);
        assertEquals(1f, h.fills()[0], 1e-4f);
        h.readouts(40f, 0, 0, 50, false, false, 0L);
        assertEquals(0.1f, h.fills()[0], 1e-4f);  assertEquals(2f, h.fills()[1], 0f);   // 40 = red sliver
        h.readouts(27f, 0, 0, 50, false, false, 0L);
        assertEquals(0.8f, h.fills()[0], 1e-4f);  assertEquals(0f, h.fills()[1], 0f);   // 20s blue
        h.readouts(55f, 0, 0, 50, false, false, 0L);
        assertEquals(1f, h.fills()[0], 1e-4f);
        h.readouts(12f, 0, 0, 50, false, false, 0L);
        assertEquals(0.1f, h.fills()[0], 1e-4f);  assertEquals(0f, h.fills()[1], 0f);
    }

    @Test
    public void netFill_log() {
        assertEquals(0f, HudState.netFill(0), 0f);
        assertEquals(0f, HudState.netFill(1000), 0f);
        assertEquals(1f, HudState.netFill(100_000_000), 1e-4f);
        float a = HudState.netFill(100_000), b = HudState.netFill(1_000_000);
        assertTrue(a > 0f && b > a && b < 1f);
    }

    @Test
    public void tap_show_envelope_and_objectAt() {
        h.readouts(32f, 0, 0, 50, false, false, 0L);
        float[] x = h.objX(), w = h.objW();
        assertEquals(HudState.BATTERY, h.objectAt(x[3] + w[3] * 0.5f));
        assertEquals(HudState.TEMP, h.objectAt(x[0] + 1f));
        assertEquals(-1, h.objectAt(100f));
        h.show(HudState.DOWN, 1000L);
        assertEquals(0f, h.showEnv(1000L)[1], 1e-4f);
        assertEquals(1f, h.showEnv(2000L)[1], 0f);
        assertTrue(h.animating(2000L));
        assertEquals(0f, h.showEnv(1000L + 3400L)[1], 0f);
        h.show(HudState.CLOCK, 0L);                     // the clock has no number to drop: ignored, no throw
        h.show(-1, 0L);
    }

    @Test
    public void tip_timeline() {
        h.readouts(32f, 0, 0, 50, false, false, 0L);
        h.tip(1, 0L);
        float a200 = h.objTip(200L)[1];
        assertTrue("angle at 200 ms " + a200, a200 > 20f && a200 < 50f);
        assertEquals(70f, h.objTip(400L)[1], 0.01f);
        assertEquals(70f, h.objTip(4400L)[1], 0.01f);
        assertTrue(h.objGlitch(4400L)[1] > 0f);
        assertEquals(0f, h.objTip(5200L)[1], 0.01f);
        assertEquals(0f, h.objGlitch(5200L)[1], 0.01f);
    }

    @Test
    public void fix_reprojectsImmediately() {
        h.tip(2, 0L);
        h.fix(2, 1000L);
        assertTrue(h.objTip(1300L)[2] < 70f);
        assertEquals(0f, h.objTip(1700L)[2], 0.01f);
    }

    @Test
    public void hero_scale() {
        h.hero(0L);
        assertEquals(1f, h.heroScale(0L), 0.01f);
        assertEquals(2f, h.heroScale(150L), 0.01f);
        assertEquals(2f, h.heroScale(2900L), 0.01f);
        assertEquals(1f, h.heroScale(3400L), 0.01f);
    }

    @Test
    public void hourChange_recollects() {
        h.time(10, 59, 0L);
        h.batPip(0L);
        float[] lit = h.tixLit();
        int n = 0;
        for (float v : lit) n += v > 0.5f ? 1 : 0;
        assertEquals(1 + 0 + 5 + 9 - 1, n);                         // 10:59 = 1+0+5+9 lit, minus the batted one
        h.time(11, 0, 60_000L);
        n = 0;
        for (float v : h.tixLit()) n += v > 0.5f ? 1 : 0;
        assertEquals(1 + 1 + 0 + 0, n);                              // 11:00, all recollected
        for (float o : h.tixOffset(60_000L)) assertEquals(0f, o, 0.01f);
    }

    @Test
    public void codes_followReadouts() {
        h.readouts(31.6f, 5_200_000, 100_000, 100, true, true, 0L);
        assertArrayEquals(new int[]{3, 2, Readouts.CELL_DEGREE}, h.tempCodes());
        assertArrayEquals(new int[]{5, 10, 2}, h.downCodes());
        assertArrayEquals(new int[]{0, 10, 1}, h.upCodes());
        assertArrayEquals(new int[]{1, 0, 0, Readouts.CELL_PERCENT}, h.battCodes());
        assertEquals(1f, h.battCharging(), 0.01f);
        assertEquals(1f, h.battHot(), 0.01f);
        assertEquals(1f, h.battLevel(), 0.01f);
    }

    @Test
    public void tap_glitchPulse_300ms() {
        h.tap(2, 1000L);
        assertTrue(h.objGlitch(1100L)[2] > 0.3f);
        assertEquals(0f, h.objTip(1100L)[2], 0.01f);                 // a tap never tips
        assertEquals(0f, h.objGlitch(1400L)[2], 0.01f);
        float[] tipped = h.tipped(1100L);
        assertEquals(0f, tipped[2], 0.01f);
        h.tip(1, 1000L);
        assertEquals(1f, h.tipped(1500L)[1], 0.01f);
    }

    @Test
    public void tip_tap_fix_outOfRange_ignored() {
        h.tip(-1, 0L);                                   // the 2026-11-10 SystemUI crash: must not throw
        h.tap(-1, 0L);
        h.fix(-1, 0L);
        h.tip(HudState.OBJECTS, 0L);
        for (float v : h.tipped(500L)) assertEquals(0f, v, 0.01f);
    }
}
