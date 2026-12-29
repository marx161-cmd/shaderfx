package dev.marx.shaderfx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;

import dev.marx.shaderfx.hud.HudState;
import android.view.WindowManager;

/**
 * Top-band surface (scope.md 2026-11-09 "ONE top-band shader"): cutout.agsl draws the download ring, its
 * percent + filename text and NEKO (moved out of statusbar.agsl so she can reach the ring: the bar is only
 * 67 px tall, the ring sits around y 23..180). A full-width, untouchable overlay from the top of the screen
 * down to BAND_H. No file / compile error = phdp's canvas ring + statusbar.agsl's neko as before.
 *
 * Data: download state is pushed in by CutoutHook (phdp's tracker), neko's clock/geometry/temperature is
 * read from StatusBarFx (which still decides her runs). Frames: full rate while something moves (progress
 * easing, finish/error effect, neko running, a fresh download), otherwise IDLE_FPS if the shader declares
 * iIdle, otherwise none.
 */
public final class CutoutFx implements Choreographer.FrameCallback {
    static final ShaderFile FILE = new ShaderFile("cutout.agsl", "cutout.txt");
    public static final int BAND_H = 330;
    // HUD rail end inside the screen's 157 px top-right corner arc, at the height of the tallest object's top row
    // (2026-11-14: HUD_K 1.4 raised the clock's top pips to y ~18, where the glass ends at x ~1198 -> its top-right pip
    // was clipped at the old fixed 1208; was 1268 before 2026-11-10 12:40). Keep CORNER_MARGIN px clear of the arc.
    static final float CORNER_R = 157f, SCREEN_W = 1280f, CORNER_MARGIN = 6f;
    private float hudRight = 1192f;
    static float rightEdge(float topY) {
        float dy = Math.max(0f, CORNER_R - topY);
        float glass = SCREEN_W - CORNER_R + (float) Math.sqrt(Math.max(0f, CORNER_R * CORNER_R - dy * dy));
        return glass - CORNER_MARGIN;
    }
    private static final int IDLE_FPS = 12;
    private static final int MAX_CHARS = 64;      // full filename, it scrolls (user 2026-11-09)
    private static CutoutFx instance;

    // ---- download state (main thread, set by CutoutHook) ----
    private static int progress = -1;           // -1 none, 0..100
    private static int count;
    private static String name = "";
    private static long dlAt = -1, finishAt = -1, errorAt = -1, changeAt = -1;
    private static RingSource ring;

    // ---- SpectreBoard dictation (scope.md 2026-11-09): on/off ring, red rec, grey busy, green done ----
    private static int dict;                    // 0 none, 1 recording, 2 transcribing
    private static long dictAt = -1, dictDoneAt = -1;

    /** Ring geometry from the canvas indicator (calibrated phdp circle). */
    public interface RingSource {
        RectF bounds();      // screen px, null if unknown
        float strokePx();
        int ringColor();
        int bgColor();
        void redraw();       // the canvas ring must clear itself when the shader takes over (and back)
    }

    private final Context ctx;
    private final View view;
    private final Paint paint = new Paint();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Sprite font = new Sprite("cutout_font.png");
    private final Sprite neko = new Sprite("statusbar_sprite.png");
    private final Sprite glyphs = new Sprite("statusbar_sprite_glyphs.png");
    private final float[] codes = new float[MAX_CHARS];
    private float shown = -1f;                 // eased progress 0..1 (or -1)
    private static final NekoBrain cat = new NekoBrain();
    static final String ACTION_CURSOR = "dev.marx.shaderfx.NEKO_CURSOR";
    private NekoFollower follower;
    private float[] pendingCursor;
    private long ledgeId;
    private final Runnable ledgeTimeout = this::releaseCursor;

    private void requestLedges() {
        ledgeId = SystemClock.elapsedRealtime();
        try {
            ctx.sendBroadcast(new android.content.Intent(LedgeService.ACTION_REQUEST)
                    .setPackage("dev.marx.shaderfx").putExtra("id", ledgeId));
        } catch (Throwable ignored) {
        }
    }

    /** ledges arrived (or 300 ms passed): she sets off toward the pending cursor */
    private void releaseCursor() {
        main.removeCallbacks(ledgeTimeout);
        float[] p = pendingCursor;
        pendingCursor = null;
        if (p != null) cat.onCursor(p[0], p[1], p[2]);
        startFrames();
    }
    // ---- HUD v1 (scope.md 2026-11-10) ----
    private final HudState hud = new HudState();
    private final Sprite shapes = new Sprite("cutout_shapes.png", true);
    private final NetSpeed net;
    private int[] shapeAdv;
    private long shapeAdvMtime = -1;
    private boolean lastCharging, chargingKnown;
    private int lastHour = -1;
    private boolean shapesWarned;
    // debug overrides (/data/local/tmp/shaderfx/hud_debug.txt)
    private static final java.io.File DEBUG = new java.io.File(ShaderFile.DIR, "hud_debug.txt");
    private long debugMtime = -1;
    private int[] dbgTime;             // {h, m}
    private Integer dbgBatt;
    private Boolean dbgCharging;
    private Float dbgTemp;
    private double[] dbgNet;           // {down, up} bytes/s
    private long lastFrame;
    private boolean framing, idling;
    private static volatile boolean live;

    public static boolean live() {
        return live;
    }

    /** CLEAN BAR (BarHide): the ring window and the cat's follower window go with the bar */
    static void setHidden(boolean h) {
        CutoutFx i = instance;
        if (i == null) return;
        i.view.post(() -> {
            try {
                i.view.setAlpha(h ? 0f : 1f);
            } catch (Throwable ignored) {
            }
        });
    }

    public static void attach(Context c, RingSource src) {
        ring = src;
        if (instance != null) return;
        instance = new CutoutFx(c);
        Log.i(ShaderFx.TAG, "cutoutfx: attached");
    }

    // ---- events from CutoutHook (main thread) ----
    public static void onProgress(int p) {
        long now = SystemClock.elapsedRealtime();
        if (p >= 100) {
            if (progress >= 0 && progress < 100) { finishAt = now; cat.onDownloadEnd(true); }
            progress = -1;
        } else if (p <= 0) {
            if (progress >= 0) cat.onDownloadEnd(false);
            progress = -1;
        } else {
            if (progress < 0) { dlAt = now; cat.onDownloadStart(); }
            progress = p;
        }
        changeAt = now;
        kick();
    }

    /** Cutout tap target (CutoutHook, 2026-11-12): true = Float video, false = Termux; the idle ring shows it. */
    private static volatile boolean tapPlayer;
    public static void onTapTarget(boolean player) { tapPlayer = player; kick(); }

    public static void onCount(int c) {
        count = c;
        if (c == 0 && progress >= 0 && progress < 100) { progress = -1; cat.onDownloadEnd(false); }
        kick();
    }

    public static void onName(String n) {
        name = n == null ? "" : n;
        kick();
    }

    /** A notification was posted (StatusBarFx): neko is startled. */
    static void onNotification() {
        cat.onNotification();
        kick();
    }

    /** rec | busy | done | fail | null (notification gone). */
    public static void onDictation(String st) {
        long now = SystemClock.elapsedRealtime();
        if ("rec".equals(st)) { if (dict != 1) dictAt = now; dict = 1; }
        else if ("busy".equals(st)) { if (dict != 2) dictAt = now; dict = 2; }
        else if ("done".equals(st)) { if (dict != 0) dictDoneAt = now; dict = 0; }
        else if ("fail".equals(st)) { if (dict != 0) errorAt = now; dict = 0; }
        else dict = 0;
        kick();
    }

    public static void onError() {
        errorAt = SystemClock.elapsedRealtime();
        progress = -1;
        kick();
    }

    private static void kick() {
        if (instance != null) instance.startFrames();
    }

    private CutoutFx(Context c) {
        ctx = c;
        view = new View(c) {
            @Override
            protected void onDraw(Canvas canvas) {
                RuntimeShader s = prepare();
                if (s == null) return;
                paint.setShader(s);
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            }
        };
        WindowManager wm = c.getSystemService(WindowManager.class);
        int w = wm.getMaximumWindowMetrics().getBounds().width();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, BAND_H,
                2015 /* TYPE_SECURE_SYSTEM_OVERLAY (hidden), as phdp */,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("ShaderFxCutout");
        try {
            java.lang.reflect.Field pf = lp.getClass().getField("privateFlags");
            pf.setInt(lp, pf.getInt(lp) | 0x10 /* SHOW_FOR_ALL_USERS */);
        } catch (Throwable ignored) {
        }
        wm.addView(view, lp);
        cat.setListener(new NekoBrain.Listener() {
            @Override public void bat(int obj) { hud.tip(obj, SystemClock.elapsedRealtime()); startFrames(); }
            @Override public void tap(int obj) { hud.tap(obj, SystemClock.elapsedRealtime()); startFrames(); }
            @Override public void fixed(int obj) { hud.fix(obj, SystemClock.elapsedRealtime()); startFrames(); }
            @Override public void batPip() { hud.batPip(SystemClock.elapsedRealtime()); startFrames(); }
        });
        follower = new NekoFollower(c);
        cat.screenW = w;
        // SpectreBoard -> text cursor position (scope.md 2026-11-11): explicit broadcast to SystemUI
        android.content.IntentFilter cf = new android.content.IntentFilter(ACTION_CURSOR);
        c.getApplicationContext().registerReceiver(new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context cc, android.content.Intent in) {
                if (in.getBooleanExtra("on", false)) {
                    float x = in.getFloatExtra("x", 0f), top = in.getFloatExtra("top", 0f), bottom = in.getFloatExtra("bottom", 0f);
                    if (cat.away()) { cat.onCursor(x, top, bottom); startFrames(); return; }
                    // leaving the band: fetch the screen's ledges first (LedgeService), at most 300 ms
                    pendingCursor = new float[]{x, top, bottom};
                    requestLedges();
                    main.removeCallbacks(ledgeTimeout);
                    main.postDelayed(ledgeTimeout, 300);
                } else {
                    pendingCursor = null;
                    cat.onCursorGone();
                    main.postDelayed(CutoutFx.this::requestLedges, 1000);   // fresh ledges for the way home
                    startFrames();
                }
            }
        }, cf, Context.RECEIVER_EXPORTED);
        c.getApplicationContext().registerReceiver(new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context cc, android.content.Intent in) {
                if (in.getLongExtra("id", -1L) != ledgeId) return;
                cat.setLedges(in.getFloatArrayExtra("ledges"));
                releaseCursor();
            }
        }, new android.content.IntentFilter(LedgeService.ACTION_REPLY), Context.RECEIVER_EXPORTED);
        net = new NetSpeed(main, () -> main.post(() -> { cat.onNetSpike(); startFrames(); }));
        main.post(this::watch);
    }

    /** StatusBarFx: SystemUI's dark intensity changed -> the slab tint animates with it. */
    static void onDark() {
        CutoutFx i = instance;
        if (i == null) return;
        i.main.post(i::startFrames);
    }

    /** CutoutHook: a quick tap in the band outside the ring -> neko runs there (a tap on the battery = hero). */
    public static void onBandTap(float x) {
        CutoutFx i = instance;
        if (i == null) return;
        i.main.post(() -> {
            long now = SystemClock.elapsedRealtime();
            int obj = i.hud.objectAt(x);
            if (obj == HudState.BATTERY) i.hud.hero(now);
            i.hud.show(obj, now);                            // HUD v2: the tapped symbol drops its exact number below the bar
            cat.onTap(x);
            i.startFrames();
        });
    }

    /** hud_debug.txt: one `key value` per line — time HH:MM, batt N, charging 0|1, temp C, net DOWN UP,
     *  tip I, hero, bat, tap X, clear. Persistent keys override live data until `clear` / the file goes. */
    private void readDebug() {
        long m = DEBUG.exists() ? DEBUG.lastModified() : 0;
        if (m == debugMtime) return;
        debugMtime = m;
        if (m == 0) { dbgTime = null; dbgBatt = null; dbgCharging = null; dbgTemp = null; dbgNet = null; return; }
        long now = SystemClock.elapsedRealtime();
        try {
            for (String line : new String(java.nio.file.Files.readAllBytes(DEBUG.toPath())).split("\n")) {
                String[] w = line.trim().split("\s+");
                if (w.length == 0 || w[0].isEmpty()) continue;
                switch (w[0]) {
                    case "time": { String[] hm = w[1].split(":"); dbgTime = new int[]{Integer.parseInt(hm[0]), Integer.parseInt(hm[1])}; break; }
                    case "batt": dbgBatt = Integer.parseInt(w[1]); break;
                    case "charging": dbgCharging = !"0".equals(w[1]); break;
                    case "temp": dbgTemp = Float.parseFloat(w[1]); break;
                    case "net": dbgNet = new double[]{Double.parseDouble(w[1]), Double.parseDouble(w[2])}; break;
                    case "tip": hud.tip(Integer.parseInt(w[1]), now); break;
                    case "hero": hud.hero(now); break;
                    case "bat": hud.batPip(now); break;
                    case "tap": { float tx = Float.parseFloat(w[1]); hud.show(hud.objectAt(tx), now); cat.onTap(tx); break; }
                    case "clear": dbgTime = null; dbgBatt = null; dbgCharging = null; dbgTemp = null; dbgNet = null; break;
                    default: break;
                }
            }
            Log.i(ShaderFx.TAG, "hud: debug file applied");
            startFrames();
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "hud: debug file unreadable: " + t);
        }
    }

    /** glyph advances from the SDF atlas metrics row (re-read when the PNG changes) */
    private void refreshShapeAdvances() {
        java.io.File f = new java.io.File(ShaderFile.DIR, "cutout_shapes.png");
        long m = f.lastModified();
        if (m == shapeAdvMtime) return;
        shapeAdvMtime = m;
        try {
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
            if (b != null) {
                int cells = (b.getPixel(101, 0) >> 16) & 255;
                shapeAdv = new int[Math.max(19, cells)];
                for (int i = 0; i < cells; i++) shapeAdv[i] = (b.getPixel(i, 0) >> 16) & 255;
                hud.setAdvances(shapeAdv);
            }
        } catch (Throwable ignored) {
        }
    }

    private void codesU(String name, String nName, int[] codes, int cap) {
        float[] v = new float[cap];
        for (int i = 0; i < Math.min(cap, codes.length); i++) v[i] = codes[i];
        FILE.setArray(name, v);
        FILE.set(nName, Math.min(cap, codes.length));
    }

    /** Slow watcher: is the shader there? keep the canvas ring / bar neko in sync; idle loop. */
    private void watch() {
        BehindCapture.poll(view);                  // lens source (scope.md 2026-11-10)
        readDebug();
        refreshShapeAdvances();
        RuntimeShader s = FILE.get();
        boolean ok = s != null && font.get() != null && neko.get() != null;
        if (ok != live) {
            live = ok;
            Log.i(ShaderFx.TAG, "cutoutfx: " + (ok ? "LIVE (canvas ring + bar neko off)" : "off (canvas ring + bar neko on)"));
            view.invalidate();
            if (ring != null) ring.redraw();
        }
        boolean wantIdle = ok && FILE.has("iIdle");
        if (wantIdle && !idling) {
            idling = true;
            main.post(this::idleTick);
        } else if (!wantIdle) {
            idling = false;
        }
        if (ok && busy()) startFrames();
        main.postDelayed(this::watch, 500);
    }

    private void idleTick() {
        if (!idling) return;
        if (!framing) view.invalidate();
        main.postDelayed(this::idleTick, 1000 / IDLE_FPS);
    }

    private boolean busy() {
        long now = SystemClock.elapsedRealtime();
        float target = progress >= 0 ? progress / 100f : -1f;
        return Math.abs(shown - target) > 0.002f
                || (finishAt >= 0 && now - finishAt < 2500)
                || (errorAt >= 0 && now - errorAt < 1500)
                || dict != 0 || (dictDoneAt >= 0 && now - dictDoneAt < 1200)
                || (dlAt >= 0 && progress >= 0 && now - dlAt < 4000)
                || cat.busy() || hud.animating(now);
    }

    private void startFrames() {
        if (framing || !live) return;
        framing = true;
        lastFrame = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    public void doFrame(long nanos) {
        view.invalidate();
        if (busy()) {
            Choreographer.getInstance().postFrameCallback(this);
        } else {
            framing = false;
        }
    }

    // advance widths from the font atlas' metrics row (re-read when the PNG changes)
    private int[] adv;
    private long advMtime = -1;
    private int[] advances() {
        java.io.File f = new java.io.File(ShaderFile.DIR, "cutout_font.png");
        long m = f.lastModified();
        if (m != advMtime) {
            advMtime = m;
            adv = null;
            try {
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
                if (b != null) {
                    adv = new int[97];
                    for (int i = 0; i < 97; i++) adv[i] = (b.getPixel(i, 0) >> 16) & 255;
                }
            } catch (Throwable ignored) {
            }
        }
        return adv;
    }

    private static float age(long at, long now) {
        return at < 0 ? 999f : Math.min(999f, (now - at) / 1000f);
    }

    private RuntimeShader prepare() {
        if (!live) return null;
        RuntimeShader s = FILE.get();
        if (s == null) return null;
        long now = SystemClock.elapsedRealtime();
        float dt = lastFrame == 0 ? 0f : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float target = progress >= 0 ? progress / 100f : -1f;
        if (target < 0f) shown = -1f;
        else if (shown < 0f) shown = 0f;
        else shown += (target - shown) * Math.min(1f, dt * 5f);

        android.graphics.BitmapShader f = font.get(), n = neko.get(), g = glyphs.get();
        if (f == null || n == null) return null;
        s.setInputShader("iFont", f);
        FILE.set("iFontSize", font.width(), font.height());
        s.setInputShader("iSprite", n);
        FILE.set("iSpriteSize", neko.width(), neko.height());
        if (FILE.has("iGlyphs") && g != null) {
            s.setInputShader("iGlyphs", g);
            FILE.set("iGlyphsSize", glyphs.width(), glyphs.height());
        }
        FILE.set("iResolution", view.getWidth(), view.getHeight());
        FILE.set("iIdle", framing ? 0f : 1f);
        if (FILE.has("iBehind")) {                       // the lens: what is under the band, or the plain fill
            android.graphics.BitmapShader bh = BehindCapture.shader();
            s.setInputShader("iBehind", bh != null ? bh : BehindCapture.dummy());
            FILE.set("iBehindOn", bh != null ? 1f : 0f);
            FILE.set("iBehindSize", bh != null ? BehindCapture.width() : 1f, bh != null ? BehindCapture.height() : 1f);
        }

        RectF b = ring != null ? ring.bounds() : null;
        if (b != null) FILE.set("iRing", b.centerX(), b.centerY(), b.width() * 0.5f, ring.strokePx());
        else FILE.set("iRing", 0f, 0f, 0f, 0f);
        int rc = ring != null ? ring.ringColor() : 0xFF00FFA3, bc = ring != null ? ring.bgColor() : 0x3BFF004B;
        FILE.set("iRingColor", ((rc >> 16) & 255) / 255f, ((rc >> 8) & 255) / 255f, (rc & 255) / 255f, ((rc >>> 24) & 255) / 255f);
        FILE.set("iBgColor", ((bc >> 16) & 255) / 255f, ((bc >> 8) & 255) / 255f, (bc & 255) / 255f, ((bc >>> 24) & 255) / 255f);
        FILE.set("iProgress", shown);
        FILE.set("iPercent", progress);
        FILE.set("iCount", count);
        FILE.set("iDlTime", progress >= 0 ? age(dlAt, now) : 999f);
        FILE.set("iFinishTime", age(finishAt, now));
        FILE.set("iErrorTime", age(errorAt, now));
        FILE.set("iChangeTime", age(changeAt, now));
        FILE.set("iDict", dict);
        FILE.set("iDictTime", dict != 0 ? age(dictAt, now) : 999f);
        FILE.set("iDictDone", age(dictDoneAt, now));

        String nm = name;
        int nn = Math.min(nm.length(), MAX_CHARS);
        for (int i = 0; i < MAX_CHARS; i++) {
            int c = i < nn ? nm.charAt(i) : 32;
            if (c == 0xB7 || c == 0x2022) c = 127;                        // middle dot / bullet -> atlas '·'
            else if (c == 0x2026) c = 128;                                 // ellipsis -> atlas '…'
            else if (c == 0x2013 || c == 0x2014) c = '-';
            codes[i] = (c < 32 || c > 128) ? '?' : c;
        }
        FILE.setArray("iName", codes);
        float nw = 0f;
        int[] adv = advances();
        for (int i = 0; i < nn && adv != null; i++) nw += adv[(int) codes[i] - 32];
        FILE.set("iNameW", nw);
        FILE.set("iNameN", progress >= 0 ? nn : 0);

        StatusBarFx.feed(FILE);                 // bar geometry + temperature (+ the old neko clock, unused here)
        FILE.set("iDark", StatusBarFx.darkIntensity());   // 0 dark content under the bar .. 1 bright (slab tint, no capture)
        cat.geometry(StatusBarFx.barHeight(), StatusBarFx.gapX0(), StatusBarFx.gapX1(), b,
                ring != null ? ring.strokePx() : 0f, StatusBarFx.pillLeft(), StatusBarFx.isHot());
        cat.step(dt);
        float[] r = cat.rect();
        boolean away = cat.away();
        float fy = cat.feetY();
        if (follower != null) follower.update(away, cat.x, fy, r, cat.flip, NekoBrain.SCALE);
        FILE.set("iCat", cat.x, fy, NekoBrain.SCALE, cat.flip ? 1f : 0f);
        if (away) FILE.set("iCatRect", 0f, 0f, 0f, 0f);         // drawn by the follower window instead
        else FILE.set("iCatRect", r[0], r[1], r[2], r[3]);
        FILE.set("iCatTop", cat.onTop() ? 1f : 0f);
        FILE.set("iFloor", cat.floorX0(), cat.floorX1() + 24f, cat.floorY(), 0f);
        FILE.set("iBridge", cat.bridgeX0(), cat.bridgeX1(), cat.bridgeY(), 0f);

        // ---- HUD v1: data -> HudState -> uniforms (scope.md 2026-11-10) ----
        float ringRight = b != null ? b.right : 701f;
        // the clock is the object in the corner: its top pip row starts 3 pip pitches (10 px x HUD_K) above its base
        hudRight = rightEdge(cat.floorY() - 2f - 30f * dev.marx.shaderfx.hud.HudState.HUD_K);
        hud.geometry(ringRight, cat.floorY(), hudRight);
        float temp = dbgTemp != null ? dbgTemp : StatusBarFx.tempC();
        boolean online = dbgNet != null || net.connected();
        double dn = dbgNet != null ? dbgNet[0] : online ? net.downBps() : -1, upv = dbgNet != null ? dbgNet[1] : online ? net.upBps() : -1;
        int pct = dbgBatt != null ? dbgBatt : Math.round(Math.max(0f, StatusBarFx.batteryLevel()) * 100f);
        boolean chg = dbgCharging != null ? dbgCharging : StatusBarFx.isCharging();
        hud.readouts(temp, dn, upv, pct, chg, StatusBarFx.isHot(), now);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int hh = dbgTime != null ? dbgTime[0] : cal.get(java.util.Calendar.HOUR_OF_DAY);
        int mm = dbgTime != null ? dbgTime[1] : cal.get(java.util.Calendar.MINUTE);
        hud.time(hh, mm, now);
        if (lastHour >= 0 && hh != lastHour) cat.onHour();
        lastHour = hh;
        if (!chargingKnown || chg != lastCharging) {
            if (chargingKnown) hud.hero(now);
            cat.onCharging(chg);
            lastCharging = chg;
            chargingKnown = true;
        }
        float[] ox = hud.objX(), ow = hud.objW();
        cat.objects(ox, ow, hud.tipped(now));
        android.graphics.BitmapShader sh = shapes.get();
        if (FILE.has("iShapes")) {
            if (sh == null) { if (!shapesWarned) { Log.w(ShaderFx.TAG, "hud: cutout_shapes.png missing, HUD not drawn"); shapesWarned = true; } return null; }
            s.setInputShader("iShapes", sh);
            FILE.set("iShapesSize", shapes.width(), shapes.height());
        }
        FILE.set("iRail", ox[0] - 10f, hudRight, cat.floorY(), 0.85f);
        FILE.setArray("iObjX", ox);
        FILE.set("iGlyphH", hud.symH());                 // HUD v2: symbol INK height
        float[] fl = hud.fills(), shw = hud.showEnv(now);
        FILE.set("iFill", fl[0], fl[1], fl[2], fl[3]);
        FILE.set("iTapPlayer", tapPlayer ? 1f : 0f);
        float[] nb = hud.netBands();
        FILE.set("iNetBand", nb[0], nb[1]);
        FILE.set("iShow", shw[0], shw[1], shw[2], shw[3]);
        FILE.setArray("iObjW", ow);
        FILE.setArray("iObjTip", hud.objTip(now));
        FILE.setArray("iObjGlitch", hud.objGlitch(now));
        codesU("iTempCodes", "iTempN", hud.tempCodes(), 3);
        codesU("iDownCodes", "iDownN", hud.downCodes(), 4);
        codesU("iUpCodes", "iUpN", hud.upCodes(), 4);
        codesU("iBattCodes", "iBattN", hud.battCodes(), 4);
        FILE.set("iBatt", hud.battLevel(), hud.battCharging(), hud.battHot(), hud.heroScale(now));
        FILE.setArray("iTixLit", hud.tixLit());
        FILE.setArray("iTixOff", hud.tixOffset(now));
        FILE.set("iCatLane", cat.lane() == NekoBrain.Lane.FRONT ? 1f : 0f);
        BeatSource.Frame bf = BeatSource.get(ctx.getApplicationContext()).frame();
        BehindCapture.setFast(bf.on);
        FILE.setShared(QsShaderHook.shadeFraction(), bf);
        return s;
    }
}
