package dev.marx.shaderfx;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.ColorSpace;
import android.graphics.Rect;
import android.graphics.Shader;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.io.File;

import de.robv.android.xposed.XposedHelpers;
import dev.marx.shaderfx.hud.LensPolicy;

/**
 * The band's LENS source (scope.md 2026-11-10 SPEC "Lens"): a background thread asks WindowManager for a display
 * capture of the band's rect (the same call SystemUI's own screenshot code makes) at 1/4 scale, wraps the
 * HardwareBuffer as a BitmapShader and hands it to cutout.agsl as `iBehind`. Our overlay is marked
 * skip-screenshot so we never sample ourselves (side effect: the band is absent from screenshots while on).
 * Flag file /data/local/tmp/shaderfx/hud_lens.txt: absent = off; "on" or an interval in ms (default 100 = 10 Hz).
 * setFast(true) while media plays = 33 ms. No capture for 2 s -> fresh() false -> shader falls back; logged once.
 * Stats every 60 captures: "behind: n=… avg=… max=… fail=… buf=WxH interval=…".
 */
final class BehindCapture {
    private static final File FLAG = new File(ShaderFile.DIR, "hud_lens.txt");
    private static HandlerThread thread;
    private static Handler bg;
    private static volatile BitmapShader latest;
    private static volatile int bw, bh;
    private static BitmapShader dummyShader;
    private static boolean on;
    private static final LensPolicy policy = new LensPolicy();
    private static View overlay;
    private static Object skipSc;
    private static int n, fail;
    private static double sumMs, maxMs;
    private static Rect crop = new Rect(0, 0, 1280, 330);

    private BehindCapture() {
    }

    /**
     * 2026-11-10 13:30 DISABLED (user: "we can just not do that"): every capture() handed system_server a NEW one-shot
     * IScreenCaptureListener binder (createSyncCaptureListener); at 30 Hz the live proxy count in system_server rose
     * ~28/s (5003 -> 5862 in 31 s, dumpsys activity binder-proxies) and ActivityManager killed SystemUI at 6000
     * ("Too many Binders sent to SYSTEM"), three black screens 12:32-13:29. Real fix if the lens ever comes back: ONE
     * reusable ScreenCaptureListener binder (own subclass with a per-call latch), never a fresh one per capture.
     */
    private static final boolean ENABLED = false;

    /** Called from CutoutFx.watch() on the main thread every 500 ms. */
    static void poll(View v) {
        overlay = v;
        if (v.getWidth() > 0 && v.getHeight() > 0) crop = new Rect(0, 0, v.getWidth(), v.getHeight());
        boolean want = ENABLED && FLAG.exists();
        if (want) {
            try {
                policy.setInterval(LensPolicy.intervalFromFlag(new String(java.nio.file.Files.readAllBytes(FLAG.toPath()))));
            } catch (Throwable ignored) {
            }
        }
        if (want && !on) start();
        else if (!want && on) stop();
        if (on) markSkip(v, true);
    }

    /** The latest capture, or null when off or stale (> 2 s old) — the shader then draws its plain fill. */
    static BitmapShader shader() {
        return on && fresh() ? latest : null;
    }

    static boolean fresh() {
        synchronized (policy) {
            long now = SystemClock.elapsedRealtime();
            if (policy.shouldLogStale(now)) Log.w(ShaderFx.TAG, "behind: stale, fallback to plain fill");
            return policy.fresh(now);
        }
    }

    /** Media playing -> 33 ms captures; otherwise the flag's interval (default 100 ms). */
    static void setFast(boolean fast) {
        synchronized (policy) {
            policy.setFast(fast);
        }
    }

    static int width() {
        return bw;
    }

    static int height() {
        return bh;
    }

    static BitmapShader dummy() {
        if (dummyShader == null) {
            Bitmap d = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            d.eraseColor(0xFF000000);
            dummyShader = new BitmapShader(d, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
        return dummyShader;
    }

    private static void start() {
        on = true;
        n = fail = 0;
        sumMs = maxMs = 0;
        thread = new HandlerThread("shaderfx-behind");
        thread.start();
        bg = new Handler(thread.getLooper());
        bg.post(BehindCapture::tick);
        Log.i(ShaderFx.TAG, "behind: ON, interval " + policy.effectiveInterval() + " ms, crop " + crop);
    }

    private static void stop() {
        on = false;
        if (bg != null) bg.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        thread = null;
        bg = null;
        latest = null;
        if (overlay != null) {
            markSkip(overlay, false);
            overlay.postInvalidate();
        }
        Log.i(ShaderFx.TAG, "behind: OFF");
    }

    private static void tick() {
        if (!on) return;
        long t0 = SystemClock.elapsedRealtimeNanos();
        boolean ok = capture();
        double ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6;
        n++;
        if (!ok) fail++;
        sumMs += ms;
        maxMs = Math.max(maxMs, ms);
        int interval;
        synchronized (policy) {
            if (ok) policy.captured(SystemClock.elapsedRealtime());
            interval = policy.effectiveInterval();
        }
        if (n >= 60) {
            Log.i(ShaderFx.TAG, String.format("behind: n=%d avg=%.2f ms max=%.2f ms fail=%d buf=%dx%d interval=%d",
                    n, sumMs / n, maxMs, fail, bw, bh, interval));
            n = fail = 0;
            sumMs = maxMs = 0;
        }
        if (ok && overlay != null) overlay.postInvalidate();
        if (bg != null) bg.postDelayed(BehindCapture::tick, Math.max(1, interval - (long) ms));
    }

    private static boolean capture() {
        try {
            Class<?> argsB = Class.forName("android.window.ScreenCaptureInternal$CaptureArgs$Builder");
            Object b = argsB.getConstructor().newInstance();
            XposedHelpers.callMethod(b, "setSourceCrop", crop);
            XposedHelpers.callMethod(b, "setFrameScale", 0.25f);
            Object args = XposedHelpers.callMethod(b, "build");
            Class<?> sci = Class.forName("android.window.ScreenCaptureInternal");
            Object listener = XposedHelpers.callStaticMethod(sci, "createSyncCaptureListener");
            Object wms = XposedHelpers.callStaticMethod(Class.forName("android.view.WindowManagerGlobal"), "getWindowManagerService");
            XposedHelpers.callMethod(wms, "captureDisplay", 0, args, listener);
            Object buf = XposedHelpers.callMethod(listener, "getBuffer");
            if (buf == null) return false;
            HardwareBuffer hb = (HardwareBuffer) XposedHelpers.callMethod(buf, "getHardwareBuffer");
            ColorSpace cs = (ColorSpace) XposedHelpers.callMethod(buf, "getColorSpace");
            Bitmap bm = Bitmap.wrapHardwareBuffer(hb, cs);
            if (bm == null) return false;
            BitmapShader bs = new BitmapShader(bm, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            bw = bm.getWidth();
            bh = bm.getHeight();
            latest = bs;
            return true;
        } catch (Throwable t) {
            if (fail < 3) Log.w(ShaderFx.TAG, "behind: capture failed", t);
            return false;
        }
    }

    /** Our overlay must not be in the capture: SurfaceControl.Transaction.setSkipScreenshot (hidden). */
    private static void markSkip(View v, boolean skip) {
        try {
            Object vri = XposedHelpers.callMethod(v, "getViewRootImpl");
            if (vri == null) return;
            Object sc = XposedHelpers.callMethod(vri, "getSurfaceControl");
            if (sc == null) return;
            if (skip && sc == skipSc) return;
            if (!(Boolean) XposedHelpers.callMethod(sc, "isValid")) return;
            Object tx = Class.forName("android.view.SurfaceControl$Transaction").getConstructor().newInstance();
            XposedHelpers.callMethod(tx, "setSkipScreenshot", sc, skip);
            XposedHelpers.callMethod(tx, "apply");
            skipSc = skip ? sc : null;
            Log.i(ShaderFx.TAG, "behind: overlay skip-screenshot=" + skip);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "behind: skipScreenshot failed", t);
        }
    }
}
