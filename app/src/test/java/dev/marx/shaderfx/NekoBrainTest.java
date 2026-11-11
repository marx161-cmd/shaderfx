package dev.marx.shaderfx;

import static org.junit.Assert.*;

import dev.marx.shaderfx.hud.HudState;
import org.junit.Before;
import org.junit.Test;

/**
 * Regression for the 2026-11-10 SystemUI crash loop: ArrayIndexOutOfBoundsException length=5 index=-1 at
 * HudState.tip <- CutoutFx$2.bat <- NekoBrain.step. goBat() set target, the walk over there earned a passing
 * TAP (laneSwaps, 30 %) which reset target to -1, and the BAT then fired on -1. The listener here is wired
 * exactly like CutoutFx wires it, so the un-fixed brain throws the production exception.
 */
public class NekoBrainTest {
    private final long[] t = {1_000L};
    private NekoBrain cat;
    private HudState hud;
    private int bats, pips;

    @Before
    public void setUp() {
        NekoBrain.clock = () -> t[0];
        NekoBrain.rnd = new java.util.Random() {                       // every dice roll low: a TAP at every object edge
            @Override public double nextDouble() { return 0.1; }
        };
        cat = new NekoBrain();
        hud = new HudState();
        cat.setListener(new NekoBrain.Listener() {
            @Override public void bat(int obj) { bats++; hud.tip(obj, t[0]); }
            @Override public void tap(int obj) { hud.tap(obj, t[0]); }
            @Override public void fixed(int obj) { hud.fix(obj, t[0]); }
            @Override public void batPip() { pips++; hud.batPip(t[0]); }
        });
        cat.geometry(67f, 0f, 0f, null, 0f, -1f, false);              // no ring: ladder at x=22, floor y=63
        cat.objects(new float[] {100f, 200f, 300f, 400f, 500f}, new float[] {60f, 60f, 60f, 60f, 60f}, new float[5]);
    }

    private void frames(int n) {
        for (int i = 0; i < n; i++) { t[0] += 100L; cat.step(0.1f); }
    }

    private void toFloor() {
        cat.onTap(30f);                                                 // TOP -> ladder -> FLOOR
        for (int i = 0; i < 200 && !(cat.level == NekoBrain.Level.FLOOR && cat.act == NekoBrain.Act.IDLE); i++) frames(1);
        assertEquals(NekoBrain.Level.FLOOR, cat.level);
        assertEquals(NekoBrain.Act.IDLE, cat.act);
    }

    @Test
    public void bat_afterPassingTaps_hitsTheTargetNotMinusOne() {
        toFloor();
        cat.onHour();                                                   // goBat(clock): walks from x=22 past four object edges
        assertEquals(NekoBrain.Act.MOVE, cat.act);
        for (int i = 0; i < 400 && pips + bats == 0; i++) frames(1);  // walk + passing taps + the swipe (the next mischief is 24 s later)
        assertEquals("the clock loses a pip exactly once", 1, pips);
        assertEquals("bat(obj) is for the other objects only", 0, bats);
        assertEquals(NekoBrain.Act.IDLE, cat.act);
    }

    @Test
    public void cursor_jumpsDown_runsAlongLine_jumpsHomeAfterGone() {
        toFloor();
        cat.onCursor(400f, 1400f, 1450f);
        frames(1);
        assertEquals(NekoBrain.Act.JUMP, cat.act);
        assertTrue(cat.away());
        for (int i = 0; i < 30 && cat.act == NekoBrain.Act.JUMP; i++) frames(1);
        assertEquals(NekoBrain.Level.CURSOR, cat.level);
        assertEquals(1450f, cat.feetY(), 0.01f);
        assertTrue("sits right of the cursor", cat.x > 400f);
        cat.onCursor(300f, 1400f, 1450f);                               // same line: runs, no jump
        frames(1);
        assertEquals(NekoBrain.Act.RUN, cat.act);
        assertTrue("faces left running left, running frames not mirrored twice", cat.flip);
        for (int i = 0; i < 30 && cat.act != NekoBrain.Act.IDLE; i++) frames(1);
        cat.onNotification();                                           // band events don't pull her up
        frames(10);
        assertEquals(NekoBrain.Level.CURSOR, cat.level);
        cat.onCursorGone();
        frames(10);                                                     // 1 s: still waiting (keyboard flicker)
        assertEquals(NekoBrain.Level.CURSOR, cat.level);
        frames(10);
        for (int i = 0; i < 30 && cat.act == NekoBrain.Act.JUMP; i++) frames(1);
        assertEquals(NekoBrain.Level.FLOOR, cat.level);
        assertFalse(cat.away());
        assertEquals(63f, cat.feetY(), 0.01f);
    }

    @Test
    public void ledges_pathHopsDownViaLedges_perchesThenLandsByCursor() {
        toFloor();
        // text lines every 60 px from y 300 to 2400, full width
        float[] l = new float[36 * 3];
        for (int k = 0; k < 36; k++) { l[k * 3] = 40f; l[k * 3 + 1] = 1200f; l[k * 3 + 2] = 300f + 60f * k; }
        cat.setLedges(l);
        java.util.List<float[]> p = cat.plan(300f, 63f, 600f, 2500f);
        assertTrue("several stops, got " + p.size(), p.size() >= 3);
        float prevY = 63f;
        for (float[] q : p) {
            assertTrue("each stop lower", q[1] > prevY + NekoBrain.MIN_DROP - 0.01f);
            assertTrue("hop ~ step", q[1] - prevY < NekoBrain.HOP_STEP + 80f);
            prevY = q[1];
        }
        cat.onCursor(600f, 2450f, 2500f);
        frames(1);
        assertEquals(NekoBrain.Act.JUMP, cat.act);
        int perches = 0;
        NekoBrain.Act last = cat.act;
        for (int i = 0; i < 200 && !(cat.level == NekoBrain.Level.CURSOR && cat.act == NekoBrain.Act.IDLE); i++) {
            frames(1);
            if (cat.act == NekoBrain.Act.PERCH && last != NekoBrain.Act.PERCH) perches++;
            last = cat.act;
        }
        assertEquals(p.size(), perches);
        assertEquals(2500f, cat.feetY(), 0.01f);
    }

    @Test
    public void ledges_noLedges_singleJump() {
        assertTrue(cat.plan(300f, 63f, 600f, 2500f).isEmpty());
    }
}
