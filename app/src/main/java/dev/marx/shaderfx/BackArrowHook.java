package dev.marx.shaderfx;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Live paint shader for the gestural-back arrow (ported 1:1 from back-arrow-live, 2026-10-23).
 *
 * BackPanel draws the arrow as a Path with a private `arrowPaint` (STROKE or FILL) and a rounded
 * background with `arrowBackgroundPaint`. Hooking onDraw before it runs attaches a RuntimeShader
 * to both Paints: the geometry stays stock, the shader supplies colour + alpha.
 * Uniforms: iResolution (view px), iTime (s), iColor (the paint's own straight RGBA).
 *
 * A missing/broken shader clears the Paint shaders, so stock drawing comes back untouched.
 */
public class BackArrowHook implements IXposedHookLoadPackage {
    static final String TAG = ShaderFx.TAG;
    private static final String SYSUI = "com.android.systemui";
    private static final File FILE = new File(ShaderFile.DIR, "back_arrow.agsl");
    private static final long CHECK_MS = 1000;
    private static final long T0 = SystemClock.elapsedRealtime();

    private static RuntimeShader arrowShader;
    private static RuntimeShader bgShader;
    private static long mtime = -1;
    private static long lastCheck;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        Class<?> panel = XposedHelpers.findClass(SYSUI + ".navigationbar.gestural.BackPanel", lp.classLoader);
        XposedHelpers.findAndHookMethod(panel, "onDraw", Canvas.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    View v = (View) p.thisObject;
                    Paint arrow = (Paint) XposedHelpers.getObjectField(v, "arrowPaint");
                    Paint bg = (Paint) XposedHelpers.getObjectField(v, "arrowBackgroundPaint");
                    if (!live()) {
                        arrow.setShader(null);
                        bg.setShader(null);
                        return;
                    }
                    float t = ((SystemClock.elapsedRealtime() - T0) % 3_600_000L) / 1000f;
                    apply(arrowShader, arrow, t, v);
                    apply(bgShader, bg, t, v);
                } catch (Throwable t) {
                    Log.w(TAG, "back arrow draw hook failed", t);
                }
            }
        });
        Log.i(TAG, "back arrow: hooked BackPanel.onDraw");
    }

    private static void apply(RuntimeShader s, Paint paint, float t, View v) {
        int c = paint.getColor();
        s.setFloatUniform("iTime", t);
        s.setFloatUniform("iResolution", v.getWidth(), v.getHeight());
        s.setFloatUniform("iColor",
                ((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f,
                ((c >>> 24) & 0xFF) / 255f);
        paint.setShader(s);
    }

    private static synchronized boolean live() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastCheck < CHECK_MS) return arrowShader != null;
        lastCheck = now;
        long m = FILE.exists() ? FILE.lastModified() : 0;
        if (m == mtime) return arrowShader != null;
        mtime = m;
        if (m == 0) {
            arrowShader = null;
            bgShader = null;
            Status.write("back_arrow", "OFF no " + FILE + " (stock arrow)");
            return false;
        }
        try {
            String src = new String(Files.readAllBytes(FILE.toPath()), StandardCharsets.UTF_8);
            arrowShader = new RuntimeShader(src);   // compile-checked; throws on error
            bgShader = new RuntimeShader(src);
            Status.write("back_arrow", "OK " + FILE + " (" + src.length() + " chars) " + Status.now());
            Log.i(TAG, "loaded " + FILE + " (" + src.length() + " chars)");
            return true;
        } catch (Throwable t) {
            arrowShader = null;
            bgShader = null;
            Status.write("back_arrow", "ERROR " + t);
            Log.w(TAG, "cannot load/compile " + FILE + "; stock arrow kept", t);
            return false;
        }
    }
}
