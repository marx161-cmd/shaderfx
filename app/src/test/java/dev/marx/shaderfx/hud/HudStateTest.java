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
        assertEquals(701f + HudState.EDGE_PAD, x[0], 0.01f);          // temp first, EDGE_PAD off the ring
        for (int i = 0; i + 1 < 5; i++) {
            assertTrue("object " + i + " overlaps " + (i + 1), x[i] + w[i] + HudState.GAP <= x[i + 1] + 0.01f);
        }
        assertTrue("clock past the right edge", x[4] + w[4] <= 1208f + 0.01f);
        assertEquals(HudState.TIX_W, w[4], 0.01f);
        assertEquals(HudState.BATT_W, w[3], 0.01f);
    }

    @Test
    public void layout_wideValues_sizeFixed_bunchedLeft() {
        int[] adv = new int[19];
        java.util.Arrays.fill(adv, 30);                 // real Storopia digits measure 28-30 px per 64 px cell
        h.setAdvances(adv);
        h.readouts(99f, 999_000_000, 999_000_000, 100, false, false, 0L);
        float[] x = h.objX(), w = h.objW();
        assertEquals("one fixed size, never a fit rule", HudState.GLYPH_H, h.glyphH(), 0.01f);
        assertEquals("objects stay bunched at the small gap", HudState.GAP, h.gap(), 0.01f);
        assertTrue("clock inside the corner arc", x[4] + w[4] <= 1208f + 0.01f);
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
        assertArrayEquals(new int[]{3, 2}, h.tempCodes());
        assertArrayEquals(new int[]{5, 10, 2}, h.downCodes());
        assertArrayEquals(new int[]{0, 10, 1}, h.upCodes());
        assertArrayEquals(new int[]{1, 0, 0}, h.battCodes());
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
