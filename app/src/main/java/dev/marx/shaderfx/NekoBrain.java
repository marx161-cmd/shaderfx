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

    enum Level { TOP, FLOOR }
    enum Act { IDLE, MOVE, CLIMB, STARTLE, HOP, CLAW }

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

    // geometry (refreshed each frame)
    private float barH = 67f, gap0 = 0f, gap1 = 0f, ringX, ringY, ringR, pillX = -1f;
    private boolean hot;

    private static long now() { return SystemClock.elapsedRealtime(); }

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
    float floorY() { return ringY + ringR + 2f; }                      // user: "a few pixels" up (was +10)
    float floorX1() { return ladderX(); }
    float floorX0() { return ladderX() - FLOOR_W; }
    float bridgeX0() { return ringX + bridgeJoinDx(); }
    float bridgeX1() { return pillX > 0f ? pillX - 4f : (gap1 > gap0 ? gap1 - 20f : ringX + 300f); }
    float ladderX() { return ringX - ringR - 0.5f * CELL * SCALE + 10f; } // her right side on the ring's left edge

    /** True while she moves (the surface then renders at full frame rate). */
    boolean busy() {
        return act != Act.IDLE || now() - idleAt < 1200;
    }

    // ---- events ----
    void onNotification() {
        if (act == Act.CLIMB || hot) return;
        startle(() -> { if (level == Level.FLOOR) goLevel(Level.TOP); else wander(); });
    }

    void onDownloadStart() {
        dlWatch = true;
        if (hot) return;
        startle(() -> goWatch());
    }

    void onDownloadEnd(boolean finished) {
        dlWatch = false;
        if (finished && level == Level.FLOOR && act == Act.IDLE) { act = Act.HOP; actAt = now(); after = this::idle; }
    }

    private void onHot() {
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
        moveTo(lo + (float) Math.random() * (hi - lo), this::idle);
    }

    private void moveTo(float target, Runnable then) {
        tx = target;
        act = Act.MOVE;
        actAt = now();
        after = then;
    }

    private void idle() {
        act = Act.IDLE;
        idleAt = now();
        after = null;
        nextChoice = idleAt + 8_000 + (long) (Math.random() * 22_000);
    }

    // ---- per frame ----
    void step(float dt) {
        long n = now();
        switch (act) {
            case STARTLE:
                if (n - actAt > 350) finish();
                break;
            case MOVE: {
                float v = level == Level.TOP ? CRAWL_V : RUN_V;
                float d = tx - x;
                flip = d < 0f;
                float s = Math.signum(d) * Math.min(Math.abs(d), v * dt);
                x += s;
                if (Math.abs(tx - x) < 0.5f) { x = tx; finish(); }
                break;
            }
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
                if (n >= nextChoice && !hot) {
                    double r = Math.random();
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

    private void finish() {
        Runnable a = after;
        after = null;
        if (a != null) a.run(); else idle();
    }

    // ---- what to draw: feet x, feet y, atlas rect, flip ----
    float feetY() {
        if (act == Act.CLIMB) return floorY() + (topY() - floorY()) * climbU;
        float y = level == Level.TOP ? upperY(x) : floorY();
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
                return AWAKE;
            case MOVE:
                if (level == Level.TOP) return ((int) (t * 4f) & 1) == 0 ? CRAWL_A : CRAWL_B;   // crawl, flip = left
                return (flip ? RUN_L1 : RUN_R1) + ((int) (t * 8f) & 1);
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
