package dev.marx.shaderfx;

import android.graphics.RuntimeShader;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Live AGSL replacement for SystemUI's RippleShader (ported 1:1 from ripple-live, 2026-10-23).
 *
 * Covers BOTH ripples built from RippleShader:
 *   - charging ripple  (WiredChargingRippleController -> RippleView)  -> charging.agsl
 *   - unlock ripple    (AuthRippleView.rippleShader)                   -> unlock.agsl
 * The UDFPS dwell ring is a different class (DwellRippleShader) and is left stock.
 *
 * Hook point is the RuntimeShader(String) constructor: the release SystemUI is R8-processed and
 * RippleShader.buildShader() is gone from the dex. The uniform marker identifies the ripple
 * shader; the call stack (biometrics package) tells the two ripples apart.
 *
 * Safety: the live source is compile-checked with a throwaway RuntimeShader BEFORE it is handed
 * to the framework constructor. A failed compile leaves stock SystemUI untouched. A ThreadLocal
 * guard prevents the validation constructor from being rewritten by this same hook.
 */
public class RippleHook implements IXposedHookLoadPackage {
    static final String TAG = ShaderFx.TAG;
    private static final File DIR = ShaderFile.DIR;
    private static final long CHECK_MS = 1000;

    private static final ThreadLocal<Boolean> VALIDATING = ThreadLocal.withInitial(() -> false);
    private static final String[] NAME = {"charging", "unlock"};
    private static final String[] cached = new String[2];
    private static final long[] cachedMtime = {-1, -1};
    private static long lastCheck;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        XposedHelpers.findAndHookConstructor(RuntimeShader.class, String.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (Boolean.TRUE.equals(VALIDATING.get())) return;
                        Object a0 = p.args[0];
                        if (!(a0 instanceof String)) return;
                        String src = (String) a0;
                        if (!isRipple(src)) return;
                        int mode = mode();
                        String ours = live(mode);
                        if (ours == null) return;
                        p.args[0] = ours;
                        Log.i(TAG, NAME[mode] + " ripple shader replaced (" + ours.length() + " chars)");
                    }
                });
        Log.i(TAG, "ripple: hooked RuntimeShader(String)");
    }

    /** Both stock ripple sources (all three shapes) carry these two uniforms. */
    private static boolean isRipple(String src) {
        return src.contains("in_sparkle_strength") && src.contains("in_fadeRing");
    }

    /** 0 = charging (RippleView), 1 = unlock (AuthRippleView, biometrics package). */
    private static int mode() {
        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
            if (e.getClassName().startsWith("com.android.systemui.biometrics")) return 1;
        }
        return 0;
    }

    private static synchronized String live(int mode) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastCheck < CHECK_MS && cachedMtime[mode] >= 0) return cached[mode];
        lastCheck = now;
        File file = new File(DIR, NAME[mode] + ".agsl");
        long m = file.exists() ? file.lastModified() : 0;
        if (m == cachedMtime[mode]) return cached[mode];
        cachedMtime[mode] = m;
        if (m == 0) {
            cached[mode] = null;
            Status.write(NAME[mode], "OFF no " + file + " (stock ripple)");
            return null;
        }
        try {
            String s = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            VALIDATING.set(true);
            try {
                new RuntimeShader(s);   // real PowerVR compile; throws on error
            } finally {
                VALIDATING.set(false);
            }
            cached[mode] = s;
            Status.write(NAME[mode], "OK " + file + " (" + s.length() + " chars) " + Status.now());
            Log.i(TAG, "loaded " + file + " (" + s.length() + " chars)");
        } catch (Throwable t) {
            cached[mode] = null;
            Status.write(NAME[mode], "ERROR " + t);
            Log.w(TAG, "cannot load/compile " + file + "; stock kept", t);
        }
        return cached[mode];
    }
}
