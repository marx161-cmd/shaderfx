package dev.marx.shaderfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;

import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Status bar (scope.md 2026-10-23): a RenderEffect on PhoneStatusBarView.
 *
 * Two rates, both decided by the shader file:
 *  - BURSTS (full frame rate, < 1 s) on events: iEvent 0 notification posted, 1 charger
 *    connected/disconnected, 2 beat (only if the shader declares iBeatPhase).
 *  - IDLE loop at IDLE_FPS (default 12, a tenth of the display's 120 Hz — the cost of an
 *    animated bar is the composite per frame, not the shader) only if the shader declares
 *    `iIdle`. Without it the bar costs zero frames between events (the 2026-10-23 rule).
 *
 * The shader can paint anywhere in the bar, not only on existing pixels, so it also gets the
 * geometry of what IS there: iRectN + iRects (x, y, w, h of every visible leaf view, clock,
 * icons, chips, battery — up to 24), iCutout (camera hole, x y w h) and iGap (x0, x1 of the
 * widest free horizontal stretch at mid height) for creatures that live in the empty space.
 * If the shader declares `uniform shader iSprite`, statusbar_sprite.png from the live dir is
 * bound to it (nearest-filtered, hot-reloaded) with iSpriteSize = its pixel size.
 * Uniforms: iContent, iResolution, iTime, iIdle (1 in the idle loop, 0 in a burst), iEvent,
 * iEventTime, iEventSeed, iLevel (battery 0..1) + the shared beat uniforms.
 * TEMPERATURE PILL (scope.md 2026-10-28): iTemp (battery temperature, C), iHot (1 from HOT_ON C until
 * it falls below HOT_OFF), iHotTime (s since it got hot); `uniform shader iGlyphs` binds
 * statusbar_sprite_glyphs.png (digits + degree sign, tools/make_temp_glyphs.py) with iGlyphsSize.
 * While hot, neko scratches the pill: notifications don't move her, and when it cools down she
 * stays resting next to the pill (the right end of her gap).
 */
final class StatusBarFx implements Choreographer.FrameCallback {
    static final ShaderFile FILE = new ShaderFile("statusbar.agsl", "statusbar.txt");
    private static final long BURST_NOTIF_MS = 1700, BURST_CHARGER_MS = 900, BURST_BEAT_MS = 220;
    private static final long BEAT_POLL_MS = 100;
    private static final int IDLE_FPS = 12;
    static final int MAX_RECTS = 24;
    private static StatusBarFx instance;

    private final View bar;
    private final BeatSource beat;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean running;        // burst loop (Choreographer)
    private boolean idling;         // idle loop (Handler)
    private boolean beatWatch;
    private long burstUntil;
    // Neko (scope 2026-10-23): one run per notification, own clock so beats/chargers never cut it.
    private long nekoAt = -1;
    private float lastLogGap0 = -99, lastLogGap1 = -99;
    private float nekoDir = 0, nekoF0 = 0.5f, nekoF1 = 0.5f;   // run start/end as a fraction of the gap
    private long eventAt = -1;
    private int eventKind;
    private float eventSeed;
    private double lastBeatCount = -1;
    private float battery = -1f;
    private boolean charging;
    private static final float HOT_ON = 40f, HOT_OFF = 39f;
    private float tempC = -1f;
    private boolean hot;
    private long hotAt = -1;
    private final Sprite glyphs = new Sprite("statusbar_sprite_glyphs.png");
    private final float[] rects = new float[MAX_RECTS * 4];
    private int rectN;
    private final float[] cutout = new float[4];
    private final float[] gap = new float[2];
    private final int[] loc = new int[2], barLoc = new int[2];
    private long lastGeom;
    private static final java.io.File SPRITE = new java.io.File(ShaderFile.DIR, "statusbar_sprite.png");
    private BitmapShader sprite;
    private int spriteW, spriteH;
    private long spriteMtime = -1, spriteCheck;

    /** CutoutFx (scope.md 2026-11-09): neko + the temperature pill are drawn there now. */
    static boolean nekoBusy() {
        StatusBarFx i = instance;
        if (i == null) return false;
        long now = SystemClock.elapsedRealtime();
        return i.hot || (i.nekoAt >= 0 && now - i.nekoAt < 12_000);
    }

    static View barView() { StatusBarFx i = instance; return i != null ? i.bar : null; }
    static float barHeight() { StatusBarFx i = instance; return i != null ? i.bar.getHeight() : 67f; }
    static float gapX0() { StatusBarFx i = instance; return i != null ? i.gap[0] : 0f; }
    static float gapX1() { StatusBarFx i = instance; return i != null ? i.gap[1] : 0f; }
    static boolean isHot() { StatusBarFx i = instance; return i != null && i.hot; }
    static boolean isCharging() { StatusBarFx i = instance; return i != null && i.charging; }
    static float tempC() { StatusBarFx i = instance; return i != null ? i.tempC : -1f; }
    static float batteryLevel() { StatusBarFx i = instance; return i != null ? i.battery : -1f; }
    /** SystemUI's own light/dark bar signal: 0 = dark content under the bar (light icons), 1 = bright content (dark icons).
     *  Fed by DarkIconDispatcherImpl.applyDarkIntensity (hooked below); replaces the lens capture, user 2026-11-10 13:35. */
    private static volatile float dark = 0f;
    private static int darkLogs = 0;
    static float darkIntensity() { return dark; }
    /** Left edge of the temperature pill (approximate, ~ statusbar/cutout.agsl pillX0), -1 if none. */
    static float pillLeft() {
        StatusBarFx i = instance;
        if (i == null || i.tempC < 0f || i.gap[1] - i.gap[0] < 160f) return -1f;
        return i.gap[1] - 8f - 77f;
    }

    /** Neko's clock, the bar geometry and the temperature for cutout.agsl (bar coords = screen coords). */
    static void feed(ShaderFile f) {
        StatusBarFx i = instance;
        if (i == null) return;
        long now = SystemClock.elapsedRealtime();
        i.collectGeometry();
        f.set("iBar", i.bar.getWidth(), i.bar.getHeight());
        f.setArray("iRects", i.rects);
        f.set("iRectN", i.rectN);
        f.set("iGap", i.gap[0], i.gap[1]);
        f.set("iNekoTime", i.nekoAt < 0 ? 999f : Math.min(999f, (now - i.nekoAt) / 1000f));
        f.set("iNekoDir", i.nekoDir);
        f.set("iNekoF", i.nekoF0, i.nekoF1);
        f.set("iTemp", i.tempC);
        f.set("iHot", i.hot ? 1f : 0f);
        f.set("iHotTime", i.hotAt < 0 || !i.hot ? 0f : Math.min(999f, (now - i.hotAt) / 1000f));
        f.set("iLevel", Math.max(0f, i.battery));
    }

    static void install(ClassLoader cl) {
        Class<?> psbv = XposedHelpers.findClass("com.android.systemui.statusbar.phone.PhoneStatusBarView", cl);
        XposedBridge.hookAllConstructors(psbv, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                attach((View) p.thisObject);
            }
        });
        try {
            Class<?> nl = XposedHelpers.findClass("com.android.systemui.statusbar.NotificationListener", cl);
            // only NEW, non-ongoing notifications (2026-11-12): onNotificationPosted also fires for every UPDATE
            // (media card, island progress pills ... every second), which kept startling neko + bursting the bar
            int n = XposedBridge.hookAllMethods(nl, "onNotificationPosted", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    StatusBarFx i = instance;
                    if (i == null || p.args.length == 0 || !(p.args[0] instanceof android.service.notification.StatusBarNotification)) return;
                    android.service.notification.StatusBarNotification sbn = (android.service.notification.StatusBarNotification) p.args[0];
                    boolean fresh = SEEN.add(sbn.getKey());
                    if (!fresh || sbn.isOngoing() || (sbn.getNotification().flags & android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return;
                    i.main.post(() -> i.event(0));
                }
            }).size();
            XposedBridge.hookAllMethods(nl, "onNotificationRemoved", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length > 0 && p.args[0] instanceof android.service.notification.StatusBarNotification)
                        SEEN.remove(((android.service.notification.StatusBarNotification) p.args[0]).getKey());
                }
            });
            Log.i(ShaderFx.TAG, "statusbar: hooked onNotificationPosted x" + n);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: notification hook failed (no notification bursts)", t);
        }
        try {
            Class<?> did = XposedHelpers.findClass("com.android.systemui.statusbar.phone.DarkIconDispatcherImpl", cl);
            int n = XposedBridge.hookAllMethods(did, "applyDarkIntensity", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length < 1 || !(p.args[0] instanceof Float)) return;
                    float d = Math.max(0f, Math.min(1f, (Float) p.args[0]));
                    if (Math.abs(d - dark) < 0.002f) return;
                    dark = d;
                    if (darkLogs < 5) { darkLogs++; Log.i(ShaderFx.TAG, "statusbar: dark intensity " + d); }
                    CutoutFx.onDark();
                }
            }).size();
            Log.i(ShaderFx.TAG, "statusbar: hooked applyDarkIntensity x" + n);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: dark-intensity hook failed (band slab stays dark)", t);
        }
        Log.i(ShaderFx.TAG, "statusbar: hooked PhoneStatusBarView constructors");
    }

    private static synchronized void attach(View v) {
        if (instance != null && instance.bar == v) return;
        if (instance != null) instance.detach();
        instance = new StatusBarFx(v);
        Log.i(ShaderFx.TAG, "statusbar: attached to " + v.getClass().getName());
        v.post(() -> BarHide.restore(v));                              // CLEAN BAR (2026-11-23): the remembered state
    }

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
                int lv = i.getIntExtra("level", -1), sc = i.getIntExtra("scale", 100);
                if (lv >= 0 && sc > 0) battery = lv / (float) sc;
                charging = i.getIntExtra("plugged", 0) != 0;
                int t10 = i.getIntExtra("temperature", Integer.MIN_VALUE);   // tenths of a degree C
                if (t10 != Integer.MIN_VALUE) temperature(t10 / 10f);
                return;
            }
            main.post(() -> event(1));
        }
    };

    private StatusBarFx(View bar) {
        this.bar = bar;
        Context app = bar.getContext().getApplicationContext();
        this.beat = BeatSource.get(app);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        try {
            app.registerReceiver(power, f, Context.RECEIVER_EXPORTED);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: receiver failed", t);
        }
        main.post(this::watch);
    }

    private void detach() {
        try {
            bar.getContext().getApplicationContext().unregisterReceiver(power);
        } catch (Throwable ignored) {
        }
        main.removeCallbacksAndMessages(null);
        stopBurst();
        idling = false;
        bar.setRenderEffect(null);
        if (beatWatch) {
            beat.setActive("statusbar", false);
            beatWatch = false;
        }
    }

    /** Slow watcher: file present? beats wanted? idle loop wanted? */
    private void watch() {
        RuntimeShader s = FILE.get();
        boolean wantBeat = s != null && FILE.has("iBeatPhase");
        boolean wantIdle = s != null && FILE.has("iIdle") && bar.isAttachedToWindow()
                && bar.getVisibility() == View.VISIBLE;
        if (wantBeat != beatWatch) {
            beat.setActive("statusbar", wantBeat);
            beatWatch = wantBeat;
        }
        if (wantBeat) {
            BeatSource.Frame f = beat.frame();
            if (f.on) {
                double c = Math.floor(f.count);
                if (lastBeatCount >= 0 && c != lastBeatCount) event(2);
                lastBeatCount = c;
            } else {
                lastBeatCount = -1;
            }
        }
        if (wantIdle && !idling) {
            idling = true;
            main.post(this::idleTick);
        } else if (!wantIdle && idling) {
            idling = false;
            if (!running) bar.setRenderEffect(null);
        }
        main.postDelayed(this::watch, wantBeat ? BEAT_POLL_MS : 1000);
    }

    private void idleTick() {
        if (!idling) return;
        if (!running) render(true);          // a burst owns the frames while it runs
        main.postDelayed(this::idleTick, 1000 / IDLE_FPS);
    }

    private void temperature(float c) {
        tempC = c;
        long now = SystemClock.elapsedRealtime();
        if (!hot && c >= HOT_ON) {
            hot = true;
            hotAt = now;
            Log.i(ShaderFx.TAG, "statusbar: hot " + c + " C");
        } else if (hot && c < HOT_OFF) {
            hot = false;
            nekoF0 = nekoF1 = 1f;          // she stays by the pill she was scratching ...
            nekoDir = 1f;
            nekoAt = now - 60_000;         // ... settled (idle life, not a new run)
            Log.i(ShaderFx.TAG, "statusbar: cool " + c + " C");
        }
    }

    /** Keys of notifications currently shown: a post for a known key is an update, not a new notification. */
    private static final java.util.Set<String> SEEN = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private void event(int kind) {
        if (FILE.get() == null) return;
        long now = SystemClock.elapsedRealtime();
        long len = kind == 0 ? BURST_NOTIF_MS : kind == 1 ? BURST_CHARGER_MS : BURST_BEAT_MS;
        if (kind == 2 && running && eventKind != 2) return;   // beats never cut a bigger burst
        eventKind = kind;
        eventAt = now;
        eventSeed = (float) Math.random();
        if (kind == 0) CutoutFx.onNotification();                      // top-band neko (scope.md 2026-11-09)
        if (kind == 0 && !hot && (nekoAt < 0 || now - nekoAt > 3000)) {   // a running (or scratching) neko is not restarted
            nekoF0 = nekoF1;
            nekoDir = Math.random() < 0.5 ? -1f : 1f;
            if (nekoDir > 0 ? nekoF0 > 0.8f : nekoF0 < 0.2f) nekoDir = -nekoDir;   // no room that way
            float run = 0.45f + 0.55f * (float) Math.random();
            nekoF1 = nekoDir > 0 ? nekoF0 + (1f - nekoF0) * run : nekoF0 - nekoF0 * run;
            if (nekoF1 > 0.93f) nekoF1 = 1f;
            if (nekoF1 < 0.07f) nekoF1 = 0f;
            nekoAt = now;
        }
        burstUntil = Math.max(burstUntil, now + len);
        if (!running) {
            running = true;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    private void stopBurst() {
        if (!running) return;
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        if (!idling) bar.setRenderEffect(null);
    }

    /** Geometry of what is in the bar: visible leaf views, the cutout, the widest free gap. */
    private void collectGeometry() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastGeom < 500) return;
        lastGeom = now;
        rectN = 0;
        bar.getLocationInWindow(barLoc);
        walk(bar);
        for (int i = rectN * 4; i < rects.length; i++) rects[i] = 0f;
        cutout[0] = cutout[1] = cutout[2] = cutout[3] = 0f;
        try {
            WindowInsets wi = bar.getRootWindowInsets();
            DisplayCutout dc = wi != null ? wi.getDisplayCutout() : null;
            if (dc != null) {
                List<Rect> rs = dc.getBoundingRects();
                for (Rect r : rs) {
                    if (r.top > bar.getHeight()) continue;
                    cutout[0] = r.left - barLoc[0];
                    cutout[1] = r.top - barLoc[1];
                    cutout[2] = r.width();
                    cutout[3] = r.height();
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        // widest free stretch at mid height, between occupied rects (cutout counts as occupied)
        float mid = bar.getHeight() * 0.5f, w = bar.getWidth();
        float bestX0 = 0f, bestX1 = 0f;
        float[] xs = new float[(rectN + 1) * 2 + 2];
        int n = 0;
        xs[n++] = 0f;
        for (int i = 0; i < rectN; i++) {
            float y = rects[i * 4 + 1], h = rects[i * 4 + 3];
            if (y > mid || y + h < mid) continue;
            xs[n++] = rects[i * 4];
            xs[n++] = rects[i * 4] + rects[i * 4 + 2];
        }
        if (cutout[2] > 0f) {
            xs[n++] = cutout[0];
            xs[n++] = cutout[0] + cutout[2];
        }
        xs[n++] = w;
        java.util.Arrays.sort(xs, 0, n);
        // free stretches are between consecutive edges that are not inside any rect
        for (int i = 0; i + 1 < n; i++) {
            float x0 = xs[i], x1 = xs[i + 1];
            float cx = (x0 + x1) * 0.5f;
            if (x1 - x0 < 24f || occupied(cx, mid)) continue;
            if (x1 - x0 > bestX1 - bestX0) {
                bestX0 = x0;
                bestX1 = x1;
            }
        }
        gap[0] = bestX0;
        gap[1] = bestX1;
        if (Math.abs(gap[0] - lastLogGap0) > 4f || Math.abs(gap[1] - lastLogGap1) > 4f) {
            lastLogGap0 = gap[0];
            lastLogGap1 = gap[1];
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < rectN; i++) sb.append(' ').append((int) rects[i * 4]).append(',').append((int) rects[i * 4 + 1]).append(' ').append((int) rects[i * 4 + 2]).append('x').append((int) rects[i * 4 + 3]);
            Log.i(ShaderFx.TAG, "statusbar gap " + (int) gap[0] + ".." + (int) gap[1] + " bar " + bar.getWidth() + "x" + bar.getHeight() + " rects:" + sb);
        }
    }

    private boolean occupied(float x, float y) {
        for (int i = 0; i < rectN; i++) {
            float rx = rects[i * 4], ry = rects[i * 4 + 1], rw = rects[i * 4 + 2], rh = rects[i * 4 + 3];
            if (x >= rx && x <= rx + rw && y >= ry && y <= ry + rh) return true;
        }
        return cutout[2] > 0f && x >= cutout[0] && x <= cutout[0] + cutout[2];
    }

    private void walk(View v) {
        if (rectN >= MAX_RECTS || v.getVisibility() != View.VISIBLE || v.getAlpha() < 0.05f) return;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            if (g.getChildCount() > 0) {
                for (int i = 0; i < g.getChildCount() && rectN < MAX_RECTS; i++) walk(g.getChildAt(i));
                return;
            }
        }
        if (v.getWidth() <= 0 || v.getHeight() <= 0) return;
        if (v instanceof android.widget.TextView && ((android.widget.TextView) v).length() == 0) return;
        if (v instanceof android.widget.ImageView && ((android.widget.ImageView) v).getDrawable() == null) return;
        v.getLocationInWindow(loc);
        int k = rectN * 4;
        rects[k] = loc[0] - barLoc[0];
        rects[k + 1] = loc[1] - barLoc[1];
        rects[k + 2] = v.getWidth();
        rects[k + 3] = v.getHeight();
        rectN++;
    }

    /** statusbar_sprite.png next to the shaders: a pixel-art sheet the shader samples as iSprite. */
    private void loadSprite(long now) {
        if (now - spriteCheck < 1000) return;
        spriteCheck = now;
        long m = SPRITE.exists() ? SPRITE.lastModified() : 0;
        if (m == spriteMtime) return;
        spriteMtime = m;
        sprite = null;
        spriteW = spriteH = 0;
        if (m == 0) return;
        try {
            Bitmap b = BitmapFactory.decodeFile(SPRITE.getPath());
            if (b == null) throw new IllegalArgumentException("not a bitmap");
            BitmapShader bs = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            bs.setFilterMode(BitmapShader.FILTER_MODE_NEAREST);   // hard pixels
            sprite = bs;
            spriteW = b.getWidth();
            spriteH = b.getHeight();
            Log.i(ShaderFx.TAG, "statusbar: sprite " + spriteW + "x" + spriteH);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: sprite unusable: " + t);
        }
    }

    private void render(boolean idle) {
        RuntimeShader s = FILE.get();
        if (s == null || !FILE.has("iContent") || !bar.isAttachedToWindow()) {
            bar.setRenderEffect(null);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        collectGeometry();
        if (FILE.has("iSprite")) {
            loadSprite(now);
            if (sprite == null) {
                bar.setRenderEffect(null);      // shader wants a sheet that is not there
                return;
            }
            s.setInputShader("iSprite", sprite);
            FILE.set("iSpriteSize", spriteW, spriteH);
        }
        if (FILE.has("iGlyphs")) {
            android.graphics.BitmapShader g = glyphs.get();
            if (g == null) {
                bar.setRenderEffect(null);      // shader wants the glyph sheet that is not there
                return;
            }
            s.setInputShader("iGlyphs", g);
            FILE.set("iGlyphsSize", glyphs.width(), glyphs.height());
        }
        FILE.set("iNekoElsewhere", CutoutFx.live() ? 1f : 0f);   // cutout.agsl draws her + the pill
        FILE.set("iTemp", tempC);
        FILE.set("iHot", hot ? 1f : 0f);
        FILE.set("iHotTime", hotAt < 0 || !hot ? 0f : Math.min(999f, (now - hotAt) / 1000f));
        FILE.set("iResolution", bar.getWidth(), bar.getHeight());
        FILE.set("iIdle", idle ? 1f : 0f);
        FILE.set("iEvent", eventKind);
        FILE.set("iEventTime", eventAt < 0 ? 99f : (now - eventAt) / 1000f);
        FILE.set("iEventSeed", eventSeed);
        FILE.set("iNekoTime", nekoAt < 0 ? 999f : Math.min(999f, (now - nekoAt) / 1000f));
        FILE.set("iNekoDir", nekoDir);
        FILE.set("iNekoF", nekoF0, nekoF1);
        FILE.set("iLevel", Math.max(0f, battery));
        FILE.setArray("iRects", rects);
        FILE.set("iRectN", rectN);
        FILE.set("iCutout", cutout[0], cutout[1], cutout[2], cutout[3]);
        FILE.set("iGap", gap[0], gap[1]);
        FILE.setShared(QsShaderHook.shadeFraction(), beat.frame());
        try {
            bar.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "iContent"));
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: effect failed", t);
            bar.setRenderEffect(null);
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        if (SystemClock.elapsedRealtime() >= burstUntil) {
            stopBurst();
            return;
        }
        render(false);
        Choreographer.getInstance().postFrameCallback(this);
    }
}
