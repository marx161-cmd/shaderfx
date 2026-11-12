package dev.marx.shaderfx.hud;

import static org.junit.Assert.*;

import org.junit.Test;

public class ReadoutsTest {

    @Test
    public void mbps_examples() {
        assertEquals("5.2", Readouts.rate(5_200_000));
        assertEquals("100", Readouts.rate(100_000));
        assertEquals("4", Readouts.rate(4_000));
        assertEquals("0", Readouts.rate(300));
        assertEquals("999", Readouts.rate(999_000));
        assertEquals("1.0", Readouts.rate(1_000_000));
        assertEquals("12", Readouts.rate(12_300_000));
        assertEquals("999", Readouts.rate(2e9));
        assertEquals("-", Readouts.rate(-1));
        assertEquals(0f, Readouts.rateBand(34_000), 0f);
        assertEquals(1f, Readouts.rateBand(5_200_000), 0f);
        assertEquals(2f, Readouts.rateBand(-1), 0f);
    }

    @Test
    public void temp_rounds_clamps() {
        assertEquals("32", Readouts.temp(31.6f));
        assertEquals("99", Readouts.temp(120f));
        assertEquals("-9", Readouts.temp(-20f));
    }

    @Test
    public void battery_100() {
        assertEquals("100", Readouts.battery(100));
        assertEquals("64", Readouts.battery(64));
    }

    @Test
    public void codes_mapsDigitsDotDash() {
        assertArrayEquals(new int[]{5, 10, 2}, Readouts.codes("5.2"));
        assertArrayEquals(new int[]{15, 3}, Readouts.codes("-3"));
        assertArrayEquals(new int[]{15}, Readouts.codes("x"));
    }

    @Test
    public void symbol_cells() {
        assertEquals(11, Readouts.SYM_TEMP);
        assertEquals(12, Readouts.SYM_DOWN);
        assertEquals(12, Readouts.SYM_UP_FLIPPED);
    }
}
