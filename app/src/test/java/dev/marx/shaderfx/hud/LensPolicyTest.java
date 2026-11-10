package dev.marx.shaderfx.hud;

import static org.junit.Assert.*;

import org.junit.Test;

public class LensPolicyTest {

    @Test
    public void flagText_parsesInterval_defaultsTo100() {
        assertEquals(100, LensPolicy.intervalFromFlag("on"));
        assertEquals(100, LensPolicy.intervalFromFlag(""));
        assertEquals(100, LensPolicy.intervalFromFlag("  "));
        assertEquals(250, LensPolicy.intervalFromFlag("250\n"));
        assertEquals(8, LensPolicy.intervalFromFlag("1"));            // floor at 8 ms
        assertEquals(100, LensPolicy.intervalFromFlag("garbage"));
    }

    @Test
    public void fast_overridesInterval() {
        LensPolicy p = new LensPolicy();
        p.setInterval(100);
        assertEquals(100, p.effectiveInterval());
        p.setFast(true);
        assertEquals(33, p.effectiveInterval());
        p.setFast(false);
        assertEquals(100, p.effectiveInterval());
    }

    @Test
    public void fresh_untilTwoSecondsWithoutCapture() {
        LensPolicy p = new LensPolicy();
        assertFalse(p.fresh(0L));                 // nothing captured yet
        p.captured(1000L);
        assertTrue(p.fresh(1000L));
        assertTrue(p.fresh(2999L));
        assertFalse(p.fresh(3001L));
    }

    @Test
    public void staleLog_firesOncePerOutage() {
        LensPolicy p = new LensPolicy();
        p.captured(0L);
        assertFalse(p.shouldLogStale(1000L));
        assertTrue(p.shouldLogStale(2500L));
        assertFalse(p.shouldLogStale(4000L));     // same outage, already logged
        p.captured(5000L);
        assertTrue(p.shouldLogStale(8000L));      // new outage logs again
    }
}
