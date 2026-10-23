package dev.marx.shaderfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Status bar (scope.md 2026-10-23): a RenderEffect on PhoneStatusBarView, EVENT-DRIVEN ONLY.
 * The bar is on screen all day, so there are zero frames while idle; an event starts a short
 * burst (Choreographer loop), after which the effect is removed again.
 * Events (iEvent): 0 = notification posted, 1 = charger connected/disconnected, 2 = beat.
 * Beats only if statusbar.agsl declares iBeatPhase (the shader opts in); then a 100 ms poll on
 * the main thread watches BeatSource while a song plays and bursts on every beat.
 * Uniforms: iContent, iResolution, iTime, iEvent, iEventTime (s since), iEventSeed, iLevel
 * (battery %, 0..1, for the charger scene) + the shared beat uniforms.
 */
final class StatusBarFx implements Choreographer.FrameCallback {
    static final ShaderFile FILE = new ShaderFile("statusbar.agsl", "statusbar.txt");
    private static final long BURST_NOTIF_MS = 700, BURST_CHARGER_MS = 900, BURST_BEAT_MS = 220;
    private static final long BEAT_POLL_MS = 100;
    private static StatusBarFx instance;

    private final View bar;
    private final BeatSource beat;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean running;
    private boolean beatWatch;
    private long burstUntil;
    private long eventAt;
    private int eventKind;
    private float eventSeed;
    private double lastBeatCount = -1;
    private float battery = -1f;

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
            int n = XposedBridge.hookAllMethods(nl, "onNotificationPosted", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    StatusBarFx i = instance;
                    if (i != null) i.main.post(() -> i.event(0));
                }
            }).size();
            Log.i(ShaderFx.TAG, "statusbar: hooked onNotificationPosted x" + n);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: notification hook failed (no notification bursts)", t);
        }
        Log.i(ShaderFx.TAG, "statusbar: hooked PhoneStatusBarView constructors");
    }

    private static synchronized void attach(View v) {
        if (instance != null && instance.bar == v) return;
        if (instance != null) instance.detach();
        instance = new StatusBarFx(v);
        Log.i(ShaderFx.TAG, "statusbar: attached to " + v.getClass().getName());
    }

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
                int lv = i.getIntExtra("level", -1), sc = i.getIntExtra("scale", 100);
                if (lv >= 0 && sc > 0) battery = lv / (float) sc;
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
        main.post(this::beatPoll);
    }

    private void detach() {
        try {
            bar.getContext().getApplicationContext().unregisterReceiver(power);
        } catch (Throwable ignored) {
        }
        main.removeCallbacksAndMessages(null);
        stopBurst();
        if (beatWatch) {
            beat.setActive("statusbar", false);
            beatWatch = false;
        }
    }

    /** 100 ms poll: keeps BeatSource alive only while the shader asks for beats. */
    private void beatPoll() {
        boolean want = FILE.get() != null && FILE.has("iBeatPhase");
        if (want != beatWatch) {
            beat.setActive("statusbar", want);
            beatWatch = want;
        }
        if (want) {
            BeatSource.Frame f = beat.frame();
            if (f.on) {
                double c = Math.floor(f.count);
                if (lastBeatCount >= 0 && c != lastBeatCount) event(2);
                lastBeatCount = c;
            } else {
                lastBeatCount = -1;
            }
        }
        main.postDelayed(this::beatPoll, want ? BEAT_POLL_MS : 1000);
    }

    private void event(int kind) {
        if (FILE.get() == null) return;
        long now = SystemClock.elapsedRealtime();
        long len = kind == 0 ? BURST_NOTIF_MS : kind == 1 ? BURST_CHARGER_MS : BURST_BEAT_MS;
        // a beat never interrupts a notification/charger burst that is still running
        if (kind == 2 && running && eventKind != 2) return;
        eventKind = kind;
        eventAt = now;
        eventSeed = (float) Math.random();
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
        bar.setRenderEffect(null);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        RuntimeShader s = FILE.get();
        if (now >= burstUntil || s == null || !FILE.has("iContent") || !bar.isAttachedToWindow()) {
            stopBurst();
            return;
        }
        FILE.set("iResolution", bar.getWidth(), bar.getHeight());
        FILE.set("iEvent", eventKind);
        FILE.set("iEventTime", (now - eventAt) / 1000f);
        FILE.set("iEventSeed", eventSeed);
        FILE.set("iLevel", Math.max(0f, battery));
        FILE.setShared(QsShaderHook.shadeFraction(), beat.frame());
        try {
            bar.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "iContent"));
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "statusbar: effect failed", t);
            stopBurst();
            return;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }
}
