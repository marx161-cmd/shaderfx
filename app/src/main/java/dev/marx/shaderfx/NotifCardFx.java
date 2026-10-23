package dev.marx.shaderfx;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.view.View;
import android.view.ViewParent;

import de.robv.android.xposed.XposedHelpers;

/**
 * Notification cards (third surface, scope.md 2026-10-18). Draws notif.agsl on top of each
 * card's stock background, inside the same clip (live height) and rounded corners. Every card
 * is a window onto one shared field: iOrigin = the card's top-left on screen, iScreen = screen
 * size. Skipped for pinned heads-up pop-ups and on the lock screen (bar state KEYGUARD).
 */
final class NotifCardFx {
    static final ShaderFile FILE = new ShaderFile("qs_notif.agsl", "qs_notif.txt");
    private static final Paint PAINT = new Paint();
    private static final Path PATH = new Path();
    private static final RectF RECT = new RectF();
    private static final int[] LOC = new int[2];
    private static final int KEYGUARD = 1;

    private static long lastLog;
    private static int calls, drawn;
    private static boolean loggedErr;

    /** Draws our card; returns true when it did (then the stock background is skipped). */
    static boolean draw(View bg, Canvas canvas) {
        calls++;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastLog > 1000) {
            lastLog = now;
            android.util.Log.i(QsShaderHook.TAG, "notif onDraw calls=" + calls + " drawn=" + drawn
                    + " shade=" + QsShaderHook.shadeFraction() + " bar=" + QsShaderHook.barState());
            calls = 0;
            drawn = 0;
        }
        RuntimeShader s = FILE.get();
        if (s == null) return false;
        float shade = QsShaderHook.shadeFraction();
        if (shade <= 0.001f || QsShaderHook.barState() == KEYGUARD || pinnedHeadsUp(bg)) return false;
        try {
            int clipTop = Math.max(XposedHelpers.getIntField(bg, "mClipTopAmount"),
                    XposedHelpers.getIntField(bg, "mTopOverlap"));
            int clipBottom = Math.max(XposedHelpers.getIntField(bg, "mClipBottomAmount"),
                    XposedHelpers.getIntField(bg, "mBottomOverlap"));
            int h = XposedHelpers.getIntField(bg, "mActualHeight");
            int w = XposedHelpers.getIntField(bg, "mActualWidth");
            if (h < 0) h = bg.getHeight();
            if (w <= 0) w = bg.getWidth();
            if (clipTop + clipBottom >= h || w <= 0) return true;
            float[] radii = (float[]) XposedHelpers.getObjectField(bg, "mCornerRadii");

            bg.getLocationOnScreen(LOC);
            View root = bg.getRootView();
            FILE.set("iResolution", w, h);
            FILE.set("iOrigin", LOC[0], LOC[1]);
            FILE.set("iScreen", root.getWidth(), root.getHeight());
            FILE.set("iRadius", radii != null && radii.length > 0 ? radii[0] : 0f);
            FILE.set("iSeed", (System.identityHashCode(bg) % 997) / 997f);
            FILE.setShared(shade, BeatSource.get(bg.getContext().getApplicationContext()).frame());

            canvas.save();
            canvas.clipRect(0, clipTop, w, h - clipBottom);
            RECT.set(0, 0, w, h);
            PATH.reset();
            PATH.addRoundRect(RECT, radii, Path.Direction.CW);
            canvas.clipPath(PATH);
            PAINT.setShader(s);
            canvas.drawRect(RECT, PAINT);
            canvas.restore();
            drawn++;
            bg.postInvalidateOnAnimation();
            return true;
        } catch (Throwable t) {
            // field layout changed on this build: stay stock (logged once)
            if (!loggedErr) {
                loggedErr = true;
                android.util.Log.w(QsShaderHook.TAG, "notif draw failed", t);
            }
            return false;
        }
    }

    private static boolean pinnedHeadsUp(View bg) {
        ViewParent p = bg.getParent();
        if (p == null) return false;
        try {
            Object r = XposedHelpers.callMethod(p, "isPinned");
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) {
            return false;
        }
    }
}
