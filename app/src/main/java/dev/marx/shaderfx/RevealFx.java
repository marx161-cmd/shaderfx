package dev.marx.shaderfx;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RuntimeShader;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Screen-on reveal (scope.md 2026-10-23, C1b): SystemUI's LightRevealScrim is the black mask
 * that opens up when the screen wakes (circle from the fingerprint sensor, sweep from the
 * power button, lift from the bottom). Its onDraw paints one RadialGradient rect; while a
 * reveal is in progress (0 < revealAmount < 1) this hook draws `reveal.agsl` instead and skips
 * the stock draw. The shader gets the same geometry the stock gradient would use:
 *   iResolution, iTime, iReveal (raw amount), iInterp (interpolated amount),
 *   iCenter (gradient centre px), iSize (gradient radius x/y px), iEndAlpha, iStartAlpha,
 *   iEndColor (rgb). Outside a reveal the stock scrim draws as usual; no file / broken file =
 * stock. The scrim cannot see content (it sits above everything), so this is a mask shader.
 */
final class RevealFx {
    static final ShaderFile FILE = new ShaderFile("reveal.agsl", "reveal.txt");
    private static final Paint PAINT = new Paint();
    private static float lastAmount = -1f;

    static void install(ClassLoader cl) {
        Class<?> scrim = XposedHelpers.findClass("com.android.systemui.statusbar.LightRevealScrim", cl);
        XposedHelpers.findAndHookMethod(scrim, "onDraw", Canvas.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    if (draw((View) p.thisObject, (Canvas) p.args[0])) p.setResult(null);
                } catch (Throwable t) {
                    Log.w(ShaderFx.TAG, "reveal: draw failed, stock scrim", t);
                }
            }
        });
        Log.i(ShaderFx.TAG, "reveal: hooked LightRevealScrim.onDraw");
    }

    /** Kotlin properties whose backing field R8 may have dropped (interpolatedRevealAmount is one). */
    private static float optFloat(View v, String field, float dflt) {
        try {
            return XposedHelpers.getFloatField(v, field);
        } catch (Throwable t) {
            return dflt;
        }
    }

    /** @return true when we drew the scrim ourselves. */
    private static boolean draw(View v, Canvas c) {
        float amount = XposedHelpers.getFloatField(v, "revealAmount");
        if (amount != lastAmount) {
            if (lastAmount <= 0f || lastAmount >= 1f) Log.i(ShaderFx.TAG, "reveal: started, amount=" + amount);
            lastAmount = amount;
        }
        if (amount <= 0f || amount >= 1f) return false;
        RuntimeShader s = FILE.get();
        if (s == null) return false;
        float gw = XposedHelpers.getFloatField(v, "revealGradientWidth");
        float gh = XposedHelpers.getFloatField(v, "revealGradientHeight");
        if (gw <= 0f || gh <= 0f) return false;
        PointF center = (PointF) XposedHelpers.getObjectField(v, "revealGradientCenter");
        int endColor = XposedHelpers.getIntField(v, "revealGradientEndColor");
        FILE.set("iResolution", v.getWidth(), v.getHeight());
        FILE.set("iTime", ((SystemClock.elapsedRealtime() - ShaderFile.T0) % 3_600_000L) / 1000f);
        FILE.set("iReveal", amount);
        FILE.set("iInterp", optFloat(v, "interpolatedRevealAmount", amount));
        FILE.set("iCenter", center.x, center.y);
        FILE.set("iSize", gw, gh);
        FILE.set("iEndAlpha", optFloat(v, "revealGradientEndColorAlpha", 1f));
        FILE.set("iStartAlpha", optFloat(v, "startColorAlpha", 0f));
        FILE.set("iEndColor", ((endColor >> 16) & 0xFF) / 255f, ((endColor >> 8) & 0xFF) / 255f,
                (endColor & 0xFF) / 255f, 1f);
        PAINT.setShader(s);
        c.drawRect(0f, 0f, v.getWidth(), v.getHeight(), PAINT);
        v.postInvalidateOnAnimation();   // keep the tick running between amount updates
        return true;
    }
}
