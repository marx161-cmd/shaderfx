package dev.marx.shaderfx;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RenderEffect;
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
 * Gestural-back arrow (scope.md 2026-10-23, v2): a RenderEffect on the whole BackPanel view.
 *
 * BackPanel draws the arrow Path and its rounded background block itself; a RuntimeShader
 * RenderEffect receives that rendered content as `iContent`, so the shader can tear and
 * chroma-split the REAL arrow (v1 only painted a pattern inside the thin stroke, which could
 * not be seen). Set from the onDraw before-hook, with postInvalidateOnAnimation() while the
 * shader is live so the flicker gets frames even when the arrow's springs are at rest; when
 * the panel is GONE nothing runs. Uniforms: iContent, iResolution (view px), iTime (s).
 *
 * A missing/broken shader -> setRenderEffect(null) = stock arrow.
 */
public class BackArrowHook implements IXposedHookLoadPackage {
    static final String TAG = ShaderFx.TAG;
    private static final String SYSUI = "com.android.systemui";
    private static final File FILE = new File(ShaderFile.DIR, "back_arrow.agsl");
    private static final long CHECK_MS = 1000;
    private static final long T0 = SystemClock.elapsedRealtime();

    private static RuntimeShader shader;
    private static boolean hasContent;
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
                    if (!live()) {
                        v.setRenderEffect(null);
                        return;
                    }
                    shader.setFloatUniform("iTime", ((SystemClock.elapsedRealtime() - T0) % 3_600_000L) / 1000f);
                    shader.setFloatUniform("iResolution", v.getWidth(), v.getHeight());
                    v.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "iContent"));
                    v.postInvalidateOnAnimation();
                } catch (Throwable t) {
                    Log.w(TAG, "back arrow draw hook failed", t);
                }
            }
        });
        Log.i(TAG, "back arrow: hooked BackPanel.onDraw (RenderEffect)");
    }

    private static synchronized boolean live() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastCheck < CHECK_MS) return shader != null;
        lastCheck = now;
        long m = FILE.exists() ? FILE.lastModified() : 0;
        if (m == mtime) return shader != null;
        mtime = m;
        if (m == 0) {
            shader = null;
            Status.write("back_arrow", "OFF no " + FILE + " (stock arrow)");
            return false;
        }
        try {
            String src = new String(Files.readAllBytes(FILE.toPath()), StandardCharsets.UTF_8);
            if (!src.contains("iContent")) throw new IllegalArgumentException(
                    "back_arrow.agsl must declare `uniform shader iContent` (v2 is a RenderEffect on the panel)");
            shader = new RuntimeShader(src);   // compile-checked; throws on error
            Status.write("back_arrow", "OK " + FILE + " (" + src.length() + " chars) " + Status.now());
            Log.i(TAG, "loaded " + FILE + " (" + src.length() + " chars)");
            return true;
        } catch (Throwable t) {
            shader = null;
            Status.write("back_arrow", "ERROR " + t);
            Log.w(TAG, "cannot load/compile " + FILE + "; stock arrow kept", t);
            return false;
        }
    }
}
