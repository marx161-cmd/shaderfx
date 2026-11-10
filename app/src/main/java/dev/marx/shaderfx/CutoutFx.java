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
    static final int BAND_H = 330;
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
    private long lastFrame;
    private boolean framing, idling;
    private static volatile boolean live;

    public static boolean live() {
        return live;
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
        main.post(this::watch);
    }

    /** Slow watcher: is the shader there? keep the canvas ring / bar neko in sync; idle loop. */
    private void watch() {
        BehindCapture.poll(view);                  // lens source (scope.md 2026-11-10)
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
                || cat.busy();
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
        cat.geometry(StatusBarFx.barHeight(), StatusBarFx.gapX0(), StatusBarFx.gapX1(), b,
                ring != null ? ring.strokePx() : 0f, StatusBarFx.pillLeft(), StatusBarFx.isHot());
        cat.step(dt);
        float[] r = cat.rect();
        FILE.set("iCat", cat.x, cat.feetY(), NekoBrain.SCALE, cat.flip ? 1f : 0f);
        FILE.set("iCatRect", r[0], r[1], r[2], r[3]);
        FILE.set("iCatTop", cat.onTop() ? 1f : 0f);
        FILE.set("iFloor", cat.floorX0(), cat.floorX1() + 24f, cat.floorY(), 0f);
        FILE.set("iBridge", cat.bridgeX0(), cat.bridgeX1(), cat.bridgeY(), 0f);
        FILE.setShared(QsShaderHook.shadeFraction(), BeatSource.get(ctx.getApplicationContext()).frame());
        return s;
    }
}
