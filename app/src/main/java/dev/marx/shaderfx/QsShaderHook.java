package dev.marx.shaderfx;

import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * SystemUI hooks (scope.md 2026-10-18):
 *  - NotificationPanelViewController onFinishInflate/reInflateViews: put a BackdropView at the
 *    bottom of the notification panel (index 0, full size).
 *  - setExpandedHeightInternal: the shade moved -> invalidate (starts/stops the frame loop).
 *  - NavBarHelper: capture the instance; its mWallpaperVisible field (fed by WM's wallpaper
 *    visibility listener) decides shader vs. "draw nothing, let the blurred wallpaper show".
 */
public class QsShaderHook implements IXposedHookLoadPackage {
    static final String TAG = "ShaderFx";
    private static final String SYSUI = "com.android.systemui";
    private static final String VIEW_TAG = "qs_shader_live_backdrop";
    private static final String SHIPS_TAG = "qs_shader_live_ships";

    static volatile Object panelController;
    static volatile Object navBarHelper;
    static volatile BackdropView backdrop;
    private static boolean installed;
    private static int albumArtId;
    private static int notifScrimId;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (!SYSUI.equals(lp.packageName) || !lp.isFirstApplication || installed) return;
        installed = true;
        Log.i(TAG, "loading into SystemUI");
        ClassLoader cl = lp.classLoader;

        try {
            Class<?> npvc = XposedHelpers.findClass(SYSUI + ".shade.NotificationPanelViewController", cl);
            XC_MethodHook attach = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    attachBackdrop(p.thisObject);
                }
            };
            XposedBridge.hookAllMethods(npvc, "onFinishInflate", attach);
            XposedBridge.hookAllMethods(npvc, "reInflateViews", attach);
            XposedBridge.hookAllMethods(npvc, "setExpandedHeightInternal", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    panelController = p.thisObject;
                    BackdropView v = backdrop;
                    if (v != null) v.invalidate();
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "panel hooks failed", t);
        }

        try {
            // Attach by view id: SystemUI binds art with setImageDrawable on every song, so this
            // catches each card however its holder was created.
            XposedHelpers.findAndHookMethod(android.widget.ImageView.class, "setImageDrawable",
                    android.graphics.drawable.Drawable.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            View v = (View) p.thisObject;
                            if (albumArtId == 0) {
                                albumArtId = v.getResources().getIdentifier("album_art", "id", SYSUI);
                            }
                            if (albumArtId != 0 && v.getId() == albumArtId) MediaCardFx.attach(v);
                        }
                    });
            Class<?> mvh = XposedHelpers.findClass(SYSUI + ".media.controls.ui.view.MediaViewHolder", cl);
            int n = XposedBridge.hookAllConstructors(mvh, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        MediaCardFx.attach((View) XposedHelpers.getObjectField(p.thisObject, "albumView"));
                    } catch (Throwable t) {
                        Log.e(TAG, "media attach failed", t);
                    }
                }
            }).size();
            Log.i(TAG, "MediaViewHolder constructors hooked: " + n);
            // Stock turbulence noise would stack on top of our art effect: skip it while a
            // media shader is loaded.
            Class<?> tnv = XposedHelpers.findClass(
                    SYSUI + ".surfaceeffects.turbulencenoise.TurbulenceNoiseView", cl);
            XposedBridge.hookAllMethods(tnv, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (MediaCardFx.shaderLoaded()) p.setResult(null);
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "media hooks failed", t);
        }

        try {
            Class<?> nbv = XposedHelpers.findClass(
                    SYSUI + ".statusbar.notification.row.NotificationBackgroundView", cl);
            // We own the card: when our shader is active the stock background is NOT drawn.
            XposedBridge.hookAllMethods(nbv, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (NotifCardFx.draw((View) p.thisObject, (android.graphics.Canvas) p.args[0])) {
                        p.setResult(null);
                    }
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "notification hooks failed", t);
        }

        try {
            // We own the notification area: while notif.agsl is loaded, SystemUI's notification
            // scrim (black ~50 % panel behind the stack) is not drawn. scrim_behind stays.
            Class<?> sv = XposedHelpers.findClass(SYSUI + ".scrim.ScrimView", cl);
            XposedBridge.hookAllMethods(sv, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    View v = (View) p.thisObject;
                    if (notifScrimId == 0) {
                        notifScrimId = v.getResources().getIdentifier("scrim_notifications", "id", SYSUI);
                    }
                    if (notifScrimId != 0 && v.getId() == notifScrimId && NotifCardFx.FILE.get() != null) {
                        p.setResult(null);
                    }
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "scrim hook failed", t);
        }

        try {
            Class<?> nbh = XposedHelpers.findClass(SYSUI + ".navigationbar.NavBarHelper", cl);
            XposedBridge.hookAllConstructors(nbh, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    navBarHelper = p.thisObject;
                    Log.i(TAG, "NavBarHelper captured");
                }
            });
            // Private; may be inlined by R8 — the field read in wallpaperVisible() is the
            // source of truth, this only wakes the view up quicker.
            XposedBridge.hookAllMethods(nbh, "dispatchWallpaperVisibilityChanged", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    navBarHelper = p.thisObject;
                    BackdropView v = backdrop;
                    if (v != null) v.post(v::invalidate);
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "NavBarHelper hooks failed (wallpaper visibility unknown)", t);
        }
    }

    private static void attachBackdrop(Object controller) {
        try {
            panelController = controller;
            ViewGroup panel = (ViewGroup) XposedHelpers.getObjectField(controller, "mView");
            View old = panel.findViewWithTag(VIEW_TAG);
            if (old != null) panel.removeView(old);
            BackdropView v = new BackdropView(panel.getContext());
            v.setTag(VIEW_TAG);
            panel.addView(v, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            backdrop = v;
            // Ships live on the shade WINDOW ROOT, not on the panel: the notification stack is a
            // sibling drawn AFTER the panel, so a panel child ends up under the cards. Root = above
            // everything. Their own view, so the backdrop/post/media/notif shaders are untouched
            // (scope.md 2026-10-24).
            ViewGroup root = panel.getRootView() instanceof ViewGroup
                    ? (ViewGroup) panel.getRootView() : panel;
            View oldShips = root.findViewWithTag(SHIPS_TAG);
            if (oldShips != null) root.removeView(oldShips);
            ShadeShipsFx ships = new ShadeShipsFx(panel.getContext());
            ships.setTag(SHIPS_TAG);
            root.addView(ships, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Log.i(TAG, "backdrop on " + panel.getClass().getName() + ", ships on " + root.getClass().getName());
        } catch (Throwable t) {
            Log.e(TAG, "attach failed", t);
        }
    }

    /** 0..1 shade expansion; 0 when unknown. */
    static float shadeFraction() {
        Object c = panelController;
        if (c == null) return 0f;
        try {
            Object f = XposedHelpers.callMethod(c, "getExpandedFraction");
            if (f instanceof Float) return (Float) f;
        } catch (Throwable ignored) {
        }
        try {
            Object hc = XposedHelpers.getObjectField(c, "mShadeHeaderController");
            return XposedHelpers.getFloatField(hc, "shadeExpandedFraction");
        } catch (Throwable ignored) {
        }
        return 0f;
    }

    /** StatusBarState of the shade (0 SHADE, 1 KEYGUARD, 2 SHADE_LOCKED); -1 unknown. */
    static int barState() {
        Object c = panelController;
        if (c == null) return -1;
        try {
            return XposedHelpers.getIntField(c, "mBarState");
        } catch (Throwable t) {
            return -1;
        }
    }

    /** True when the wallpaper is visible behind the shade (home / lock screen). */
    static boolean wallpaperVisible() {
        Object h = navBarHelper;
        if (h == null) return false; // unknown -> shader shows (logged once by the view)
        try {
            return XposedHelpers.getBooleanField(h, "mWallpaperVisible");
        } catch (Throwable t) {
            return false;
        }
    }
}
