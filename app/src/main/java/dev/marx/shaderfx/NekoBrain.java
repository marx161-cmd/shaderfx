package dev.marx.shaderfx;

import android.graphics.RectF;
import android.os.SystemClock;

/**
 * Neko on the top band (scope.md 2026-11-09). A shader has no memory, so her life is decided here and
 * cutout.agsl only draws one sprite rect at a spot:
 *  - ONE PATH (user 2026-11-09, the wide floor was in the way in apps): a short FLOOR stub left of the ring
 *    at its bottom (the percent lives there) -> the ring's left side as a LADDER -> the BRIDGE from the top
 *    of the ring right to the temperature pill (the title scrolls under it). On the bridge (inside the bar)
 *    she only crawls (the user's two frames, cells 35-36 / 37-38, 64x32), sleeps, yawns or claws the pill:
 *    tall poses would stick out of the top of the screen. On the floor stub she runs, sits, scratches.
 *  - The ring is her LADDER: she climbs its left side upright (frames 23 -> 32 -> 31, the user's pick).
 *  - She wanders on her own; a notification startles her and sends her up; a new download sends her down
 *    to sit by the ring; a finish = a happy hop; hot battery = she goes up and claws the pill.
 * Drawn at SCALE (user: "a tad bigger") with her feet at (x, y); the sheet is the oneko atlas (32 px cells).
 *
 * HUD v1 (scope.md 2026-11-10): the FLOOR is now the RAIL right of the ring (the left stub is gone, that side
 * belongs to the island pill / PiP); the ladder is the ring's right side; the upper path stays the ring top +
 * the bar row to the right. On the rail she has two LANES (behind / in front of the hologram objects) and
 * is WILD: every 20-60 s she bats an object (it tips over), taps them in passing (glitch), hisses at a net
 * spike, sleeps on the battery while it charges, and RUNS to wherever the user taps the band; a tipped object
 * under her arrival is set upright. The events reach HudState through the Listener.
 */
final class NekoBrain {
    static final float SCALE = 2.0f;
    private static final float CELL = 32f;
    private static final float CRAWL_V = 140f, RUN_V = 360f, CLIMB_V = 110f;   // px/s
    private static final float FLOOR_W = 120f;          // the stub left of the ladder
    // oneko frame ids (same as statusbar.agsl's generated block)
    private static final int AWAKE = 4, SIT1 = 19, SIT2 = 20, SCRATCH1 = 13, SLEEP1 = 25, YAWN1 = 0, YAWN2 = 1;
    private static final int RUN_R1 = 21, RUN_L1 = 15, WALL_R1 = 23;
    private static final int CLIMB1 = 23, CLIMB2 = 32, CLIMB3 = 31;
    private static final int CRAWL_A = 1000, CRAWL_B = 1001;                   // the 64x32 cells
    static final float UPRIGHT_MIN_FEET = 29f * SCALE;                        // run frames' ink top is row 3 of 32

    enum Level { TOP, FLOOR, CURSOR }   // CURSOR = down on the screen next to a text cursor (scope.md 2026-11-11)
    enum Act { IDLE, MOVE, CLIMB, STARTLE, HOP, CLAW, BAT, TAP, NAP, HISS, RUN, JUMP, PERCH }
    enum Lane { BACK, FRONT }

    interface Listener {
        void bat(int obj);
        void tap(int obj);
        void fixed(int obj);
        void batPip();
    }

    static final long MISCHIEF_MIN_MS = 20_000L, MISCHIEF_MAX_MS = 60_000L;
    private static final int OBJECTS = 5, OBJ_BATTERY = 3, OBJ_CLOCK = 4, OBJ_NET = 1;
    private Listener listener;
    Lane lane = Lane.FRONT;
    private final float[] objX = new float[OBJECTS], objW = new float[OBJECTS], objTipped = new float[OBJECTS];
    private boolean haveObjects, charging;
    private int target = -1;                 // object of the current BAT / TAP / NAP / fix
    private float lastX;                     // for lane swaps at object gaps
    private long nextMischief;

    Level level = Level.TOP;
    Act act = Act.IDLE;
    float x = -1f;                 // feet x (screen px)
    private float tx;              // move target
    private float climbU;          // 0 = floor, 1 = top
    private boolean climbUp;
    private long actAt, idleAt, nextChoice;
    private Runnable after;        // what to do when a move/climb ends
    boolean flip;                  // face left
    private boolean dlWatch;

    // ---- cursor trips (scope.md 2026-11-11): SpectreBoard reports the text cursor, she jumps down and sits by it ----
    float screenW = 1280f;
    private float y = -1f;                         // feet y while level == CURSOR
    private float jx0, jy0, jx1, jy1, jArc;        // the current jump
    private long jumpMs;
    private Level jumpTo;
    private boolean cursorOn, cursorFresh;
    private float curX, curTop, curBottom;
    private long cursorGoneAt = -1L;
    static final long CURSOR_GONE_MS = 1500L;      // field switches / keyboard flicker: wait before going home
    // ledges (scope.md 2026-11-11 19:55): top edges of on-screen elements (LedgeService), x0,x1,y triples
    private float[] ledges = new float[0];
    private final java.util.ArrayDeque<float[]> hops = new java.util.ArrayDeque<>();
    private Level pathTo;
    static final float HOP_STEP = 520f, HOP_REACH = 380f, MIN_DROP = 140f;
    static final long PERCH_MS = 320L;

    void setLedges(float[] v) { ledges = v != null ? v : new float[0]; }

    /** Ledge stops from (sx, sy) toward (gx, gy), goal excluded: each hop ~HOP_STEP, drifting toward the goal x. */
    java.util.List<float[]> plan(float sx, float sy, float gx, float gy) {
        java.util.List<float[]> pts = new java.util.ArrayList<>();
        float half = 0.5f * CELL * SCALE;
        float px = sx, py = sy;
        boolean down = gy > sy;
        for (int k = 0; k < 10; k++) {
            float remaining = Math.abs(gy - py);
            if (remaining < HOP_STEP * 1.3f) break;
            float want = py + (down ? HOP_STEP : -HOP_STEP);
            float wantX = px + (gx - px) * Math.min(1f, HOP_STEP / remaining);
            float[] best = null;
            float bestScore = Float.MAX_VALUE;
            for (int i = 0; i + 2 < ledges.length; i += 3) {
                float x0 = ledges[i], x1 = ledges[i + 1], ly = ledges[i + 2];
                if (x1 - x0 < 2f * half) continue;
                float dy = down ? ly - py : py - ly;
                if (dy < MIN_DROP) continue;
                if (down ? ly > gy - MIN_DROP : ly < gy + MIN_DROP) continue;
                float lx = Math.max(x0 + half, Math.min(x1 - half, wantX));
                if (Math.abs(lx - px) > HOP_REACH + 0.3f * dy) continue;
                float score = Math.abs(ly - want) + 0.6f * Math.abs(lx - wantX);
                if (score < bestScore) { bestScore = score; best = new float[]{lx, ly}; }
            }
            if (best == null) break;
            pts.add(best);
            px = best[0]; py = best[1];
        }
        return pts;
    }

    private void startPath(float gx, float gy, Level to) {
        hops.clear();
        for (float[] p : plan(x, feetY(), gx, gy)) hops.add(p);
        hops.add(new float[]{gx, gy});
        pathTo = to;
        nextHop();
    }

    private void nextHop() {
        float[] h = hops.poll();
        if (h == null) { idle(); return; }
        jump(h[0], h[1], hops.isEmpty() ? pathTo : Level.CURSOR);
    }

    // geometry (refreshed each frame)
    private float barH = 67f, gap0 = 0f, gap1 = 0f, ringX, ringY, ringR, pillX = -1f;
    private boolean hot;

    // injectable for the JVM test (NekoBrainTest): the production clock is SystemClock, the dice java.util.Random
    static java.util.function.LongSupplier clock = SystemClock::elapsedRealtime;
    static java.util.Random rnd = new java.util.Random();
    private static long now() { return clock.getAsLong(); }

    void geometry(float barH, float gap0, float gap1, RectF ring, float stroke, float pillX, boolean hot) {
        this.barH = barH;
        this.gap0 = gap0;
        this.gap1 = gap1;
        if (ring != null) {
            ringX = ring.centerX();
            ringY = ring.centerY();
            ringR = ring.width() * 0.5f + 0.5f * stroke;
        }
        this.pillX = pillX;
        if (hot && !this.hot) onHot();
        this.hot = hot;
        if (x < 0f) {                                 // first frame: start on the bridge
            x = ringX;
            if (dlWatch) goWatch();                   // a download was already running (seeded at start)
            else if (act == Act.IDLE) idle();
        }
    }

    float topY() { return ringY - ringR; }                              // the top of the ring (her nap spot)
    private static final float BRIDGE_DROP = 14f;                       // user: lower the bridge
    float bridgeY() { return topY() + BRIDGE_DROP; }
    /** where the ring's right side meets the bridge height */
    float bridgeJoinDx() { float h = ringY - bridgeY(); return (float) Math.sqrt(Math.max(0f, ringR * ringR - h * h)); }
    /** her feet on the upper path: the ring's curve, then the bridge */
    float upperY(float px) {
        float dx = px - ringX;
        if (dx <= 0f) return topY();
        if (dx < bridgeJoinDx()) return ringY - (float) Math.sqrt(Math.max(0f, ringR * ringR - dx * dx));
        return bridgeY();
    }
    float floorY() { return barH - 4f; }                              // 2026-11-10 user: rail aligns with the island pill (bottom y 63 of the 67 px bar); was ring bottom + 2, then ringY + r/2
    /** the rail: from the ladder (ring's right side) to the right edge of the last object */
    float floorX0() { return ladderX(); }
    float floorX1() { return haveObjects ? objX[OBJECTS - 1] + objW[OBJECTS - 1] - 0.5f * CELL * SCALE : ladderX() + FLOOR_W; }
    float bridgeX0() { return ringX + bridgeJoinDx(); }
    float bridgeX1() { return haveObjects ? floorX1() : (gap1 > gap0 ? gap1 - 20f : ringX + 300f); }
    float ladderX() { return ringX + ringR + 0.5f * CELL * SCALE - 10f; } // her left side on the ring's right edge

    /** True while she moves (the surface then renders at full frame rate). */
    boolean busy() {
        return act != Act.IDLE || now() - idleAt < 1200;
    }

    void setListener(Listener l) { listener = l; }

    /** The five rail objects (HudState): x, width, 1 = knocked over. Called every frame. */
    void objects(float[] xs, float[] ws, float[] tipped) {
        System.arraycopy(xs, 0, objX, 0, OBJECTS);
        System.arraycopy(ws, 0, objW, 0, OBJECTS);
        System.arraycopy(tipped, 0, objTipped, 0, OBJECTS);
        haveObjects = true;
    }

    Lane lane() { return lane; }
    boolean napping() { return act == Act.NAP; }
    float napX() { return objX[OBJ_BATTERY] + 0.5f * objW[OBJ_BATTERY]; }

    void onCharging(boolean on) {
        if (on == charging) return;
        charging = on;
        if (on) { if (act != Act.CLIMB && !hot && !away()) goNap(); }
        else if (act == Act.NAP) startle(this::idle);
    }

    /** away from the band (down by a cursor or mid-jump): band events don't send her anywhere */
    boolean away() { return level == Level.CURSOR || act == Act.JUMP; }

    /** SpectreBoard: the text cursor is at screen x, its line spans top..bottom. */
    void onCursor(float cx, float top, float bottom) {
        boolean moved = !cursorOn || Math.abs(cx - curX) > 0.5f || Math.abs(bottom - curBottom) > 0.5f;
        cursorOn = true;
        cursorGoneAt = -1L;
        curX = cx; curTop = top; curBottom = bottom;
        if (moved) cursorFresh = true;
    }

    /** SpectreBoard: keyboard closed / input finished. */
    void onCursorGone() {
        if (!cursorOn) return;
        cursorOn = false;
        cursorFresh = false;
        cursorGoneAt = now();
    }

    /** where she sits: right of the cursor, feet on the line's bottom; left of it near the right edge */
    private float spotX() {
        float half = 0.5f * CELL * SCALE;
        float sx = curX + half + 6f;
        if (sx + half > screenW) sx = curX - half - 6f;
        return Math.max(half, Math.min(screenW - half, sx));
    }

    private void jump(float toX, float toY, Level to) {
        jx0 = x; jy0 = feetY(); jx1 = toX; jy1 = toY; jumpTo = to;
        float dist = (float) Math.hypot(jx1 - jx0, jy1 - jy0);
        jumpMs = (long) Math.max(480f, Math.min(1500f, 420f + dist * 0.38f));   // user 19:50: "a tad slower"
        jArc = 40f + Math.min(120f, Math.abs(jx1 - jx0) * 0.25f);
        flip = jx1 < jx0;
        act = Act.JUMP;
        actAt = now();
        after = null;
    }

    private void goCursor() {
        cursorFresh = false;
        float sx = spotX();
        if (level == Level.CURSOR && act != Act.PERCH && hops.isEmpty() && Math.abs(curBottom - y) < 6f) {
            run(sx, this::idle);                                 // same line: run along it
        } else {
            startPath(sx, curBottom, Level.CURSOR);              // ledge to ledge
        }
    }

    private void goHome() {
        cursorGoneAt = -1L;
        float half = 0.5f * CELL * SCALE;
        float hx = Math.max(floorX0() + half, Math.min(floorX1(), x));
        startPath(hx, floorY(), Level.FLOOR);
    }

    void onNetSpike() {
        if (away()) return;
        if (act == Act.IDLE || act == Act.MOVE) {
            if (level == Level.FLOOR) { target = OBJ_NET; act = Act.HISS; actAt = now(); flip = x > objX[OBJ_NET]; after = () -> moveTo(x + (flip ? 30f : -30f), this::idle); }
        }
    }

    void onHour() {
        if (away()) return;
        if (level == Level.FLOOR && (act == Act.IDLE || act == Act.MOVE) && haveObjects) goBat(OBJ_CLOCK);
    }

    /** The user tapped the band at screen x: she runs there; a tipped object under the spot gets fixed. */
    void onTap(float px) {
        if (act == Act.CLIMB || away()) return;
        if (act == Act.NAP) { act = Act.IDLE; idleAt = now(); }
        float tx = Math.max(floorX0(), Math.min(floorX1(), px));
        int hit = -1;
        for (int i = 0; i < OBJECTS; i++) if (objTipped[i] > 0.5f && px >= objX[i] - 16f && px <= objX[i] + objW[i] + 16f) hit = i;
        final int fixObj = hit;
        Runnable arrive = () -> { if (fixObj >= 0 && listener != null) listener.fixed(fixObj); idle(); };
        if (level == Level.TOP) { after = () -> run(tx, arrive); goLevel(Level.FLOOR); }
        else run(tx, arrive);
    }

    // ---- events ----
    void onNotification() {
        if (away()) { if (act != Act.JUMP) startle(hops.isEmpty() ? (Runnable) this::idle : this::nextHop); return; }   // down by the cursor: just startles in place
        if (act == Act.CLIMB || hot) return;
        startle(() -> { if (level == Level.FLOOR) goLevel(Level.TOP); else wander(); });
    }

    void onDownloadStart() {
        dlWatch = true;
        if (hot || away()) return;
        startle(() -> goWatch());
    }

    void onDownloadEnd(boolean finished) {
        dlWatch = false;
        if (finished && !away() && level == Level.FLOOR && act == Act.IDLE) { act = Act.HOP; actAt = now(); after = this::idle; }
    }

    private void onHot() {
        if (away()) return;
        if (level == Level.FLOOR) { after = this::goPill; goLadder(true); } else goPill();
    }

    // ---- plans ----
    private void startle(Runnable then) {
        act = Act.STARTLE;
        actAt = now();
        after = then;
    }

    private void goWatch() {
        if (level == Level.TOP) goLevel(Level.FLOOR);
        else moveTo(floorX0() + 0.5f * CELL * SCALE + 10f, this::idle);
    }

    private void goPill() {
        if (pillX < 0f) { idle(); return; }
        if (level != Level.TOP) { goLevel(Level.TOP); return; }
        moveTo(pillX - 0.5f * CELL * SCALE + 6f, () -> { act = Act.CLAW; actAt = now(); after = () -> moveTo(ringX, this::idle); });
    }

    /** crawl over to the pill, claw it a few seconds, crawl back to the ring top (user 2026-11-09) */
    private void goScratch() {
        if (pillX < 0f) { idle(); return; }
        moveTo(pillX - 0.5f * CELL * SCALE + 6f, () -> {
            act = Act.CLAW; actAt = now();
            after = () -> moveTo(ringX, this::idle);
        });
    }

    private void goLevel(Level target) {
        if (target == level) { idle(); return; }
        Runnable then = target == Level.FLOOR
                ? (dlWatch ? this::goWatch : (Runnable) this::idle)
                : () -> moveTo(ringX, this::idle);                       // up: onto the top of the circle first
        moveTo(ladderX(), () -> { climbUp = target == Level.TOP; climbU = climbUp ? 0f : 1f; act = Act.CLIMB; actAt = now(); after = then; });
    }

    private void goLadder(boolean up) {
        goLevel(up ? Level.TOP : Level.FLOOR);
    }

    private void wander() {
        float lo, hi;
        if (level == Level.TOP) { lo = ladderX(); hi = Math.max(lo + 1f, bridgeX1() - 0.5f * 2f * CELL * SCALE); }
        else { lo = floorX0() + 0.5f * CELL * SCALE; hi = floorX1(); }
        moveTo(lo + (float) rnd.nextDouble() * (hi - lo), this::idle);
    }

    private void moveTo(float target, Runnable then) {
        tx = target;
        act = Act.MOVE;
        actAt = now();
        after = then;
    }

    private void run(float target, Runnable then) {
        tx = target;
        act = Act.RUN;
        actAt = now();
        after = then;
    }

    /** walk up to an object and swipe at it; the clock loses a pip, anything else tips over */
    private void goBat(int obj) {
        if (!haveObjects) { idle(); return; }
        if (level != Level.FLOOR) { after = () -> goBat(obj); goLevel(Level.FLOOR); return; }
        target = obj;
        float side = x < objX[obj] ? objX[obj] - 0.5f * CELL * SCALE + 6f : objX[obj] + objW[obj] + 0.5f * CELL * SCALE - 6f;
        // target is re-set on arrival: a passing TAP (laneSwaps) on the way over clobbers it and leaves -1 (SystemUI crash loop 2026-11-10)
        moveTo(side, () -> { target = obj; act = Act.BAT; actAt = now(); flip = x > objX[obj]; after = this::idle; });
    }

    private void goNap() {
        if (!haveObjects) { idle(); return; }
        if (level != Level.FLOOR) { after = this::goNap; goLevel(Level.FLOOR); return; }
        moveTo(napX(), () -> { act = Act.NAP; actAt = now(); after = null; });
    }

    private void idle() {
        act = Act.IDLE;
        idleAt = now();
        after = null;
        nextChoice = idleAt + 8_000 + (long) (rnd.nextDouble() * 22_000);
        if (nextMischief == 0L) nextMischief = idleAt + MISCHIEF_MIN_MS + (long) (rnd.nextDouble() * (MISCHIEF_MAX_MS - MISCHIEF_MIN_MS));
    }

    // ---- per frame ----
    void step(float dt) {
        long n = now();
        if (act != Act.CLIMB && act != Act.JUMP && act != Act.STARTLE) {
            if (cursorOn && cursorFresh) goCursor();
            else if (!cursorOn && level == Level.CURSOR && cursorGoneAt > 0L && n - cursorGoneAt > CURSOR_GONE_MS) goHome();
        }
        switch (act) {
            case JUMP: {
                float u = Math.min(1f, (n - actAt) / (float) jumpMs);
                x = jx0 + (jx1 - jx0) * u;
                if (u >= 1f) {
                    x = jx1;
                    level = jumpTo;
                    y = jy1;
                    if (!hops.isEmpty()) { act = Act.PERCH; actAt = n; break; }   // a ledge on the way: short perch
                    if (level == Level.FLOOR) lane = Lane.FRONT;
                    finish();
                }
                break;
            }
            case PERCH:
                if (n - actAt > PERCH_MS) nextHop();
                break;
            case STARTLE:
                if (n - actAt > 350) finish();
                break;
            case MOVE:
            case RUN: {
                float v = level == Level.TOP && feetY() < UPRIGHT_MIN_FEET ? CRAWL_V : RUN_V;
                float d = tx - x;
                flip = d < 0f;
                float s = Math.signum(d) * Math.min(Math.abs(d), v * dt);
                float before = x;
                x += s;
                if (level == Level.FLOOR && haveObjects) laneSwaps(before, x);
                if (Math.abs(tx - x) < 0.5f) { x = tx; finish(); }
                break;
            }
            case BAT:
                if (n - actAt > 350) {
                    if (listener != null && target >= 0) { if (target == OBJ_CLOCK) listener.batPip(); else listener.bat(target); }
                    target = -1;
                    finish();
                }
                break;
            case TAP:
                if (n - actAt > 300) { if (listener != null && target >= 0) listener.tap(target); target = -1; finish(); }
                break;
            case HISS:
                if (n - actAt > 500) finish();
                break;
            case NAP:
                if (!charging) finish();                                    // woken by onCharging(false)
                break;
            case CLIMB: {
                float h = Math.max(1f, floorY() - topY());
                climbU += (climbUp ? 1f : -1f) * CLIMB_V * dt / h;
                flip = false;
                if (climbUp && climbU >= 1f) { climbU = 1f; level = Level.TOP; finish(); }
                if (!climbUp && climbU <= 0f) { climbU = 0f; level = Level.FLOOR; finish(); }
                break;
            }
            case HOP:
                if (n - actAt > 700) finish();
                break;
            case CLAW:
                if (!hot && n - actAt > 3200) finish();                    // a scratch session; hot = keeps clawing
                break;
            case IDLE:
                if (level == Level.CURSOR) break;                          // by the cursor: only idle poses
                if (haveObjects && nextMischief > 0L && n >= nextMischief && !hot && !charging && act == Act.IDLE) {
                    nextMischief = n + MISCHIEF_MIN_MS + (long) (rnd.nextDouble() * (MISCHIEF_MAX_MS - MISCHIEF_MIN_MS));
                    goBat((int) (rnd.nextDouble() * OBJECTS));
                    break;
                }
                if (n >= nextChoice && !hot) {
                    double r = rnd.nextDouble();
                    if (dlWatch && level == Level.FLOOR) { idle(); break; }       // keeps watching
                    if (level == Level.TOP && r < 0.5) {
                        if (Math.abs(x - ringX) > 4f) moveTo(ringX, this::idle);       // nap on top of the ring
                        else goScratch();
                        break;
                    }
                    if (r < 0.45) wander();
                    else if (r < 0.75) goLevel(level == Level.TOP ? Level.FLOOR : Level.TOP);
                    else idle();                                                 // keeps napping
                }
                break;
        }
    }

    /** crossing an object's left gap swaps the lane; passing an object may earn it a paw tap (30 %) */
    private void laneSwaps(float x0, float x1) {
        for (int i = 0; i < OBJECTS; i++) {
            float edge = objX[i] - 8f;
            if ((x0 < edge && x1 >= edge) || (x0 > edge && x1 <= edge)) {
                lane = lane == Lane.BACK ? Lane.FRONT : Lane.BACK;
                if (act == Act.MOVE && rnd.nextDouble() < 0.3 && listener != null) { target = i; act = Act.TAP; actAt = now(); Runnable cont = after; after = () -> moveTo(tx, cont); }
            }
        }
    }

    private void finish() {
        Runnable a = after;
        after = null;
        if (a != null) a.run(); else idle();
    }

    // ---- what to draw: feet x, feet y, atlas rect, flip ----
    float feetY() {
        if (act == Act.JUMP) {
            float u = Math.min(1f, (now() - actAt) / (float) jumpMs);
            return jy0 + (jy1 - jy0) * u - jArc * 4f * u * (1f - u);
        }
        if (level == Level.CURSOR) {
            float yy = y;
            if (act == Act.HOP) yy -= (float) Math.sin(Math.PI * Math.min(1f, (now() - actAt) / 700f)) * 40f;
            return yy;
        }
        if (act == Act.CLIMB) return floorY() + (topY() - floorY()) * climbU;
        float y = level == Level.TOP ? upperY(x) : floorY();
        if (act == Act.NAP) y -= 34f - 6f;                                   // on top of the battery (34 px tall, sags 6)
        if (act == Act.HOP) y -= (float) Math.sin(Math.PI * Math.min(1f, (now() - actAt) / 700f)) * 40f;
        return y;
    }

    /** atlas x, y, w, h (sheet px) of the current frame. */
    float[] rect() {
        int f = frame();
        if (f == CRAWL_A) return new float[]{3 * CELL, 4 * CELL, 2 * CELL, CELL};
        if (f == CRAWL_B) return new float[]{5 * CELL, 4 * CELL, 2 * CELL, CELL};
        return new float[]{(f % 8) * CELL, (f / 8) * CELL, CELL, CELL};
    }

    private int frame() {
        long n = now();
        float t = (n - actAt) / 1000f;
        switch (act) {
            case STARTLE:
            case HOP:
            case HISS:
                return AWAKE;
            case BAT:
            case TAP:
                return SCRATCH1 + ((int) (t * 8f) & 1);
            case NAP:
                return SLEEP1 + ((int) t & 1);
            case JUMP:
                return RUN_R1 + 1;                                              // stretched mid-stride pose in the air
            case PERCH:
                return SIT1;                                                    // a short sit on a ledge
            case MOVE:
            case RUN:
                // 2026-11-10 evening user: "move normally again if there is space": the upright run frames have ink
                // 29 cells (58 px at 2x) above her feet -> upright wherever that stays on screen, crawl only where the
                // ears would leave the top edge (on the ring top itself)
                if (level == Level.TOP && feetY() < UPRIGHT_MIN_FEET) return ((int) (t * 4f) & 1) == 0 ? CRAWL_A : CRAWL_B;
                return RUN_R1 + ((int) (t * (act == Act.RUN ? 12f : 8f)) & 1);     // right-facing art; the shader mirrors (flip) for left — RUN_L1 + flip was a double flip = running backwards
            case CLIMB: {
                int k = (int) (t * 6f) % 3;
                return k == 0 ? CLIMB1 : (k == 1 ? CLIMB2 : CLIMB3);
            }
            case CLAW:
                return WALL_R1 + ((int) (t * 5f) & 1);
            default: {
                float w = (n - idleAt) / 1000f;
                if (level == Level.TOP) {                                       // low poses only up there
                    float c = w % 23f;
                    if (c < 18f) return SLEEP1 + ((int) w & 1);
                    return c < 20f ? YAWN1 : YAWN2;
                }
                // idle life on the floor (as in statusbar.agsl v5): sit 3 s, scratch 2, sit, then sleep with yawns
                if (w < 3f) return SIT1;
                if (w < 5f) return SCRATCH1 + ((int) (w * 4f) & 1);
                if (w < 8f) return SIT1;
                if (w < 9f) return SIT2;
                if (dlWatch && level == Level.FLOOR) return SIT1;                 // watching the ring
                float c = (w - 9f) % 23f;
                if (c < 12f) return SLEEP1 + ((int) (w - 9f) & 1);
                if (c < 15.5f) return c - 12f < 1.5f ? YAWN1 : YAWN2;
                if (c < 19.5f) return SIT1;
                return SCRATCH1 + ((int) (w * 4f) & 1);
            }
        }
    }

    boolean onTop() {
        return level == Level.TOP && act != Act.CLIMB;
    }
}
