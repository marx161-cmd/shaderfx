package dev.marx.shaderfx;

import android.os.Process;
import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Entry point (scope.md 2026-10-23): one module, every live shader surface on the phone.
 *   android (system_server)  -> ColorFadeHook   (screen-off fade, screen_off.frag/.vert)
 *   com.android.systemui     -> QsShaderHook    (qs_backdrop / qs_post / qs_media / qs_notif)
 *                               RippleHook      (charging.agsl / unlock.agsl)
 *                               BackArrowHook   (back_arrow.agsl)
 *                               VolumeFx        (volume.agsl, the volume dialog)
 *                               StatusBarFx     (statusbar.agsl, event bursts on the status bar)
 *                               RevealFx        (reveal.agsl, the screen-on reveal mask)
 *                               CutoutHook      (phdp download ring + cutout tap -> dev.marx.guake.TOGGLE)
 * Each hook set is the 1:1 port of the module it replaces; a shader that fails to compile
 * leaves that surface stock. status/hooks_<process>.txt proves the hooks are resident.
 */
public class ShaderFx implements IXposedHookLoadPackage {
    static final String TAG = "ShaderFx";
    private static boolean sysUiInstalled;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if ("android".equals(lp.packageName)) {
            Log.i(TAG, "loading into system_server");
            run("ColorFadeHook", () -> new ColorFadeHook().handleLoadPackage(lp));
            Status.write("hooks_android", "loaded " + Status.now() + " pid=" + Process.myPid());
        } else if ("com.android.systemui".equals(lp.packageName) && lp.isFirstApplication) {
            // handleLoadPackage runs twice in SystemUI (a second class loader without the
            // SystemUI classes); install once per process.
            synchronized (ShaderFx.class) {
                if (sysUiInstalled) return;
                sysUiInstalled = true;
            }
            Log.i(TAG, "loading into SystemUI");
            run("QsShaderHook", () -> new QsShaderHook().handleLoadPackage(lp));
            run("RippleHook", () -> new RippleHook().handleLoadPackage(lp));
            run("BackArrowHook", () -> new BackArrowHook().handleLoadPackage(lp));
            run("VolumeFx", () -> VolumeFx.install(lp.classLoader));
            run("StatusBarFx", () -> StatusBarFx.install(lp.classLoader));
            run("BarHide", () -> BarHide.install(lp.classLoader));
            run("RevealFx", () -> RevealFx.install(lp.classLoader));
            run("CutoutHook", () -> dev.marx.shaderfx.cutout.hook.CutoutHook.install(lp.classLoader));
            Status.write("hooks_systemui", "loaded " + Status.now() + " pid=" + Process.myPid());
        }
    }

    private static void run(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            Log.e(TAG, what + " failed to install", t);
        }
    }
}
