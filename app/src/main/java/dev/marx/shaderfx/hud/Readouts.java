package dev.marx.shaderfx.hud;

import java.util.Locale;

/**
 * Text and glyph codes for the band's projected readouts (scope.md 2026-11-10): ☭ temperature,
 * ⛧ download MB/s, flipped-⛧ upload MB/s, battery percent. Codes are cells of cutout_shapes.png
 * (tools/make_sdf_atlas.py): 0-9 digits, 10 '.', 11 ☭, 12 ⛧, 13 %, 14 °, 15 '-'. Pure Java.
 */
public final class Readouts {
    public static final int CELL_DOT = 10, SYM_TEMP = 11, SYM_DOWN = 12, SYM_UP_FLIPPED = 12,
            CELL_PERCENT = 13, CELL_DEGREE = 14, CELL_DASH = 15;

    private Readouts() {
    }

    /** MB/s: < 0.005 -> "0.00"; < 10 -> one decimal; < 1000 -> integer; capped at "999". */
    public static String mbps(double bytesPerSecond) {
        double mb = bytesPerSecond / 1_000_000.0;
        if (mb < 0.005) return "0.00";
        if (mb < 10.0) return String.format(Locale.ROOT, "%.1f", mb);
        if (mb >= 999.0) return "999";
        return String.format(Locale.ROOT, "%d", Math.round(mb));
    }

    /** Degrees C, rounded, clamped to -9..99. */
    public static String temp(float c) {
        int t = Math.round(c);
        t = Math.max(-9, Math.min(99, t));
        return Integer.toString(t);
    }

    public static String battery(int pct) {
        return Integer.toString(Math.max(0, Math.min(100, pct)));
    }

    /** Digits, '.', '-' -> atlas cells; anything else -> CELL_DASH. */
    public static int[] codes(String s) {
        int[] out = new int[s.length()];
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') out[i] = ch - '0';
            else if (ch == '.') out[i] = CELL_DOT;
            else out[i] = CELL_DASH;
        }
        return out;
    }
}
