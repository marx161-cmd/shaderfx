package dev.marx.shaderfx;

import android.app.Dialog;
import android.content.Context;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Volume dialog (scope.md 2026-10-23, C2 from SHADER_SPOTS): a RenderEffect on the dialog's
 * root view (R.id.volume_dialog) while the dialog is showing.
 *
 * This ROM runs the NEW dialog (`com.android.systemui.volume.dialog.VolumeDialog`, a Dialog
 * subclass whose slider is Compose), not the legacy VolumeDialogImpl (absent from the dex,
 * checked 2026-10-23). Hooks its onStart (start) / onStop (stop). Levels come from
 * AudioManager, not from the Compose slider: every frame the main streams are read and any
 * change is a hit. `volume.agsl` gets the REAL rendered dialog as iContent, plus
 *   iOpenSeed / iOpenTime  — one scene per open, seconds since open
 *   iLevel                 — the stream that changed last (music until then), 0..1
 *   iHit / iHitDir         — seconds since the last change (99 = none), +1 up / -1 down
 *   the shared beat uniforms from BeatSource.
 * No dialog = no frames. Missing/broken shader = stock dialog.
 */
final class VolumeFx implements Choreographer.FrameCallback {
    static final ShaderFile FILE = new ShaderFile("volume.agsl", "volume.txt");
    private static final int[] STREAMS = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM, AudioManager.STREAM_VOICE_CALL,
            AudioManager.STREAM_ACCESSIBILITY};
    private static VolumeFx instance;

    private final View root;
    private final AudioManager audio;
    private final BeatSource beat;
    private final int[] last = new int[STREAMS.length];
    private boolean running;
    private float seed;
    private long openedAt;
    private long hitAt = -1;
    private float hitDir;
    private int levelStream = AudioManager.STREAM_MUSIC;

    static void install(ClassLoader cl) {
        Class<?> vd = XposedHelpers.findClass("com.android.systemui.volume.dialog.VolumeDialog", cl);
        int n = XposedBridge.hookAllMethods(vd, "onStart", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                start((Dialog) p.thisObject);
            }
        }).size();
        int m = XposedBridge.hookAllMethods(vd, "onStop", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                stopAll();
            }
        }).size();
        Log.i(ShaderFx.TAG, "volume: hooked VolumeDialog.onStart x" + n + ", onStop x" + m);
    }

    private static synchronized void start(Dialog d) {
        try {
            int id = d.getContext().getResources().getIdentifier("volume_dialog", "id", "com.android.systemui");
            View v = id != 0 ? d.findViewById(id) : null;
            if (v == null) {
                Log.w(ShaderFx.TAG, "volume: no volume_dialog view");
                return;
            }
            if (instance == null || instance.root != v) {
                if (instance != null) instance.stop();
                instance = new VolumeFx(v);
            }
            instance.begin();
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "volume: start failed", t);
        }
    }

    private static synchronized void stopAll() {
        if (instance != null) instance.stop();
    }

    private VolumeFx(View root) {
        this.root = root;
        Context app = root.getContext().getApplicationContext();
        this.audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        this.beat = BeatSource.get(app);
    }

    private void begin() {
        if (running) return;
        running = true;
        seed = (float) Math.random();
        openedAt = SystemClock.elapsedRealtime();
        hitAt = -1;
        for (int i = 0; i < STREAMS.length; i++) last[i] = audio.getStreamVolume(STREAMS[i]);
        beat.setActive("volume", true);
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stop() {
        if (!running) return;
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        beat.setActive("volume", false);
        root.setRenderEffect(null);
    }

    private void pollLevels(long now) {
        for (int i = 0; i < STREAMS.length; i++) {
            int v = audio.getStreamVolume(STREAMS[i]);
            if (v != last[i]) {
                hitAt = now;
                hitDir = v > last[i] ? 1f : -1f;
                last[i] = v;
                levelStream = STREAMS[i];
            }
        }
    }

    private float level() {
        int max = Math.max(1, audio.getStreamMaxVolume(levelStream) - audio.getStreamMinVolume(levelStream));
        return (audio.getStreamVolume(levelStream) - audio.getStreamMinVolume(levelStream)) / (float) max;
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        RuntimeShader s = FILE.get();
        if (s == null || !FILE.has("iContent") || !root.isAttachedToWindow()) {
            root.setRenderEffect(null);
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        pollLevels(now);
        FILE.set("iResolution", root.getWidth(), root.getHeight());
        FILE.set("iOpenSeed", seed);
        FILE.set("iOpenTime", (now - openedAt) / 1000f);
        FILE.set("iLevel", level());
        FILE.set("iHit", hitAt < 0 ? 99f : (now - hitAt) / 1000f);
        FILE.set("iHitDir", hitDir);
        FILE.setShared(QsShaderHook.shadeFraction(), beat.frame());
        try {
            root.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "iContent"));
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "volume: effect failed", t);
            stop();
            return;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }
}
