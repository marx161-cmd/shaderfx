package dev.marx.shaderfx;

import android.content.ContentResolver;
import android.provider.Settings;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * CLEAN BAR (2026-11-23, user): a TAP on the right part of the status bar (the dot-matrix clock) hides the WHOLE top band -- the bar's
 * own content (clock, icons, chips, battery and everything statusbar.agsl paints: cat, temperature pill), the cutout
 * ring window, the cat's follower window and crDroid's island pill -- and the same tap brings it
 * all back. Nothing brings it back by itself (user: calls and timers are heard, no visual needed while hidden).
 *
 * How: View.setTransitionAlpha(0) on PhoneStatusBarView (SystemUI animates alpha / visibility of the bar itself in
 * several places; the transition alpha multiplies on top and nobody else sets it), so the view keeps receiving the
 * touches -- pulling the shade down works as before and the corner still takes the tap while invisible.
 * The island pill: Settings.Secure ax_dynamic_bar_enabled 0 while hidden, back to what it was when shown.
 * State: Settings.Global shaderfx_bar_hidden (survives a SystemUI restart), shaderfx_bar_pill_prev.
 */
final class BarHide {
    static volatile boolean hidden;
    private static final String KEY = "shaderfx_bar_hidden", PILL = "ax_dynamic_bar_enabled", PILL_PREV = "shaderfx_bar_pill_prev";
    private static final long TAP_MS = 350, AGAIN_MS = 450;
    private static final float SLOP = 28f, ZONE_RIGHT = 0.78f;
    private static float downX, downY;
    private static long downT, lastToggle, lastEvt = -1;
    private static int lastAct = -1;
    private static boolean armed;

    static void install(ClassLoader cl) {
        try {
            Class<?> psbv = XposedHelpers.findClass("com.android.systemui.statusbar.phone.PhoneStatusBarView", cl);
            XC_MethodHook h = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args.length > 0 && p.args[0] instanceof MotionEvent && p.thisObject instanceof View)
                            onTouch((View) p.thisObject, (MotionEvent) p.args[0]);
                    } catch (Throwable t) {
                        Log.w(ShaderFx.TAG, "barhide: touch", t);
                    }
                }
            };
            int n = XposedBridge.hookAllMethods(psbv, "onInterceptTouchEvent", h).size()
                    + XposedBridge.hookAllMethods(psbv, "onTouchEvent", h).size();
            n += XposedBridge.hookAllMethods(android.view.ViewGroup.class, "dispatchTouchEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (p.thisObject == StatusBarFx.barView() && p.args.length > 0 && p.args[0] instanceof MotionEvent)
                            onTouch((View) p.thisObject, (MotionEvent) p.args[0]);   // (the pill may keep its events from the bar's own handlers)
                    } catch (Throwable t) {
                        Log.w(ShaderFx.TAG, "barhide: touch", t);
                    }
                }
            }).size();
            Log.i(ShaderFx.TAG, "barhide: hooked PhoneStatusBarView touch x" + n);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "barhide: install failed (no clean-bar tap)", t);
        }
    }

    /** the bar was (re)created: put the remembered state back */
    static void restore(View bar) {
        try {
            hidden = Settings.Global.getInt(bar.getContext().getContentResolver(), KEY, 0) == 1;
            apply(bar, false);
            watch(bar);
            Log.i(ShaderFx.TAG, "barhide: restored hidden=" + hidden);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "barhide: restore", t);
        }
    }

    /** `settings put global shaderfx_bar_hidden 0|1` from outside works too (heal-all brings a hidden bar back, 2026-12-29) */
    private static boolean watching;
    private static void watch(View bar) {
        if (watching) return;
        watching = true;
        bar.getContext().getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
            @Override public void onChange(boolean self) {
                View b = StatusBarFx.barView();
                if (b == null) return;
                boolean want = Settings.Global.getInt(b.getContext().getContentResolver(), KEY, 0) == 1;
                if (want == hidden) return;                           // our own tap wrote it
                hidden = want;
                apply(b, true);
                Log.i(ShaderFx.TAG, "barhide: " + (hidden ? "HIDDEN" : "SHOWN") + " (setting)");
            }
        });
    }

    /** left end of the tap area (screen px): the right part of the bar, where the dot-matrix clock sits */
    private static float zone(View bar) {
        return Math.max(bar.getWidth(), 1) * ZONE_RIGHT;
    }

    /** GESTURE, third try (2026-11-23, user): a TAP on the dot-matrix clock on the RIGHT side of the bar -- a big area
     *  with no gesture of its own. (First: a tap on the left corner = too small next to the island pill. Second: a
     *  swipe left from the pill's edge = it opened the notification.) Same tap hides and brings back. */
    private static void onTouch(View bar, MotionEvent e) {
        int a = e.getActionMasked();
        if (e.getEventTime() == lastEvt && a == lastAct) return;      // several hooks can see the same event
        lastEvt = e.getEventTime();
        lastAct = a;
        if (a == MotionEvent.ACTION_DOWN) {
            downX = e.getRawX(); downY = e.getRawY(); downT = e.getEventTime();
            armed = downX >= zone(bar);
        } else if (a == MotionEvent.ACTION_MOVE) {
            if (Math.abs(e.getRawX() - downX) > SLOP || Math.abs(e.getRawY() - downY) > SLOP) armed = false;
        } else if (a == MotionEvent.ACTION_UP) {
            boolean tap = armed && e.getEventTime() - downT <= TAP_MS
                    && Math.abs(e.getRawX() - downX) <= SLOP && Math.abs(e.getRawY() - downY) <= SLOP
                    && e.getEventTime() - lastToggle >= AGAIN_MS;
            armed = false;
            if (tap) {
                lastToggle = e.getEventTime();
                hidden = !hidden;
                try {
                    Settings.Global.putInt(bar.getContext().getContentResolver(), KEY, hidden ? 1 : 0);
                } catch (Throwable t) {
                    Log.w(ShaderFx.TAG, "barhide: state not saved", t);
                }
                apply(bar, true);
                Log.i(ShaderFx.TAG, "barhide: " + (hidden ? "HIDDEN" : "SHOWN"));
            }
        } else if (a == MotionEvent.ACTION_CANCEL) {
            armed = false;
        }
    }

    private static void apply(View bar, boolean pill) {
        try {
            XposedHelpers.callMethod(bar, "setTransitionAlpha", hidden ? 0f : 1f);
        } catch (Throwable t) {
            bar.setAlpha(hidden ? 0f : 1f);
        }
        bar.invalidate();
        CutoutFx.setHidden(hidden);
        if (!pill) return;                                            // a restore keeps the pill setting as it finds it
        try {
            ContentResolver cr = bar.getContext().getContentResolver();
            if (hidden) {
                Settings.Global.putInt(cr, PILL_PREV, Settings.Secure.getInt(cr, PILL, 1));
                Settings.Secure.putInt(cr, PILL, 0);
            } else {
                Settings.Secure.putInt(cr, PILL, Settings.Global.getInt(cr, PILL_PREV, 1));
            }
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "barhide: island pill setting not changed", t);
        }
    }
}
