package dev.marx.shaderfx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Screen-off fade (ported 1:1 from colorfade-live, 2026-10-23). Runs in system_server.
 *
 *  - ColorFade.readFile(Context, int): serve screen_off.frag / screen_off.vert from the live dir
 *    instead of the framework's raw resources. Missing file -> stock source.
 *  - ColorFade.prepare(): MODE_FADE (the "Fade" setting) normally skips GL entirely; rewrite it
 *    to MODE_COOL_DOWN so the real shader path runs.
 *  - DisplayPowerController.mColorFadeOffAnimator: Fade mode only; length in ms from
 *    screen_off_ms.txt in the live dir (read at every screen change, 300..6000, default 1200;
 *    2026-12-03, so the length can be tuned without a rebuild + reboot).
 *
 * Constants are hard-coded from source: R8 folds and prunes the framework's static finals
 * (DisplayPowerController.SCREEN_OFF_FADE=0; ColorFade MODE_COOL_DOWN=1, MODE_FADE=2).
 * There is no GL context here, so compile errors surface at the next screen-off as "no
 * animation" (ColorFade.prepare fails -> plain off), never as a crash. Use CheckActivity first.
 */
public class ColorFadeHook implements IXposedHookLoadPackage {
    private static final String TAG = ShaderFx.TAG;
    private static final File FRAG = new File(ShaderFile.DIR, "screen_off.frag");
    private static final File VERT = new File(ShaderFile.DIR, "screen_off.vert");
    private static final File DURATION = new File(ShaderFile.DIR, "screen_off_ms.txt");
    private static final long DEFAULT_DURATION_MS = 1200L;
    private static final int SCREEN_OFF_FADE = 0;
    private static final int COLOR_FADE_MODE_COOL_DOWN = 1;
    private static final int COLOR_FADE_MODE_FADE = 2;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        hookAnimationDuration(lp.classLoader);
        hookShaderSource(lp.classLoader);
        hookForceGlPath(lp.classLoader);
    }

    private void hookAnimationDuration(ClassLoader cl) {
        try {
            Class<?> dpc = XposedHelpers.findClass("com.android.server.display.DisplayPowerController", cl);
            XposedBridge.hookAllMethods(dpc, "initialize", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    overrideDuration(p.thisObject);
                }
            });
            XposedHelpers.findAndHookMethod(dpc, "animateScreenStateChange",
                    int.class, int.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            overrideDuration(p.thisObject);
                        }
                    });
        } catch (Throwable t) {
            Log.e(TAG, "screen-off: duration hook failed", t);
        }
    }

    private void overrideDuration(Object dpc) {
        try {
            if (XposedHelpers.getIntField(dpc, "mScreenOffAnimation") != SCREEN_OFF_FADE) return;
            Object a = XposedHelpers.getObjectField(dpc, "mColorFadeOffAnimator");
            if (a instanceof ValueAnimator) ((ValueAnimator) a).setDuration(durationMs());
        } catch (Throwable t) {
            Log.w(TAG, "screen-off: could not set duration", t);
        }
    }

    private void hookForceGlPath(ClassLoader cl) {
        try {
            Class<?> cf = XposedHelpers.findClass("com.android.server.display.ColorFade", cl);
            XposedHelpers.findAndHookMethod(cf, "prepare", Context.class, int.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if ((Integer) p.args[1] == COLOR_FADE_MODE_FADE) {
                        p.args[1] = COLOR_FADE_MODE_COOL_DOWN;
                        Log.i(TAG, "screen-off: prepare() forced MODE_FADE -> MODE_COOL_DOWN");
                    }
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "screen-off: prepare hook failed", t);
        }
    }

    private void hookShaderSource(ClassLoader cl) {
        try {
            Class<?> cf = XposedHelpers.findClass("com.android.server.display.ColorFade", cl);
            Class<?> raw = XposedHelpers.findClass("com.android.internal.R$raw", cl);
            final int fragId = XposedHelpers.getStaticIntField(raw, "color_fade_frag");
            final int vertId = XposedHelpers.getStaticIntField(raw, "color_fade_vert");
            XposedHelpers.findAndHookMethod(cf, "readFile", Context.class, int.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    int id = (Integer) p.args[1];
                    File f = id == fragId ? FRAG : id == vertId ? VERT : null;
                    if (f == null) return;
                    String live = read(f);
                    if (live != null && !live.isEmpty()) {
                        p.setResult(live);
                        Log.i(TAG, "screen-off: served " + f.getName() + " (" + live.length() + " chars)");
                        if (f == FRAG) Status.write("screen_off", "SERVED " + f + " (" + live.length()
                                + " chars) " + Status.now() + " (compile result: see check.txt / next lock)");
                    } else {
                        Log.i(TAG, "screen-off: no live " + f + ", stock used");
                        if (f == FRAG) Status.write("screen_off", "OFF no " + f + " (stock fade)");
                    }
                }
            });
            Log.i(TAG, "screen-off: readFile hook installed");
        } catch (Throwable t) {
            Log.e(TAG, "screen-off: readFile hook failed", t);
        }
    }

    private static long durationMs() {
        String s = read(DURATION);
        if (s == null) return DEFAULT_DURATION_MS;
        try {
            long v = Long.parseLong(s.trim());
            return Math.max(300L, Math.min(6000L, v));
        } catch (NumberFormatException e) {
            return DEFAULT_DURATION_MS;
        }
    }

    private static String read(File f) {
        try {
            if (!f.exists() || !f.canRead()) return null;
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.e(TAG, "screen-off: read failed " + f, t);
            return null;
        }
    }
}
