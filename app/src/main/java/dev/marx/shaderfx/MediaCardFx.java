package dev.marx.shaderfx;

import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Media card shader (scope.md 2026-10-18, second surface). The album-art view gets a
 * RenderEffect built from /data/local/tmp/shaderfx/qs_media.agsl; the GPU hands the view's own
 * rendered art to the shader as `uniform shader iArt`, so shaders warp/pulse the real art.
 * Runs wherever the card is actually on screen (not only with the backdrop); one Choreographer
 * loop per visible card, stopped as soon as it is not visible. While a media shader is loaded
 * SystemUI's own turbulence-noise effect is suppressed (hook in QsShaderHook).
 *
 * Shares iTime / beat / iShade with the backdrop and publishes its on-screen rect, which the
 * backdrop gets as iCard — the two surfaces react together.
 */
final class MediaCardFx implements Choreographer.FrameCallback, ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener {
    static final ShaderFile FILE = new ShaderFile("qs_media.agsl", "qs_media.txt");
    private static final Map<View, MediaCardFx> ALL = new WeakHashMap<>();
    private static volatile float[] card;          // x, y, w, h on screen
    private static volatile MediaCardFx publisher;
    private static int nextId;

    private final View art;
    private final Sprite droid = new Sprite("qs_media_sprite.png");
    private final String clientId;
    private final BeatSource beat;
    private final Rect vis = new Rect();
    private final int[] loc = new int[2];
    private boolean running;
    private boolean warnedNoInput;
    private int frames;
    private static float radiusPx = -1f;

    static void attach(View albumView) {
        synchronized (ALL) {
            if (ALL.containsKey(albumView)) return;
            ALL.put(albumView, new MediaCardFx(albumView));
        }
    }

    /** The visible card's rect on screen, or null. */
    static float[] cardOnScreen() {
        return card;
    }

    /** True while a media shader is loaded (suppresses the stock turbulence effect). */
    static boolean shaderLoaded() {
        return FILE.get() != null;
    }

    private MediaCardFx(View art) {
        this.art = art;
        this.clientId = "media" + (nextId++);
        this.beat = BeatSource.get(art.getContext().getApplicationContext());
        art.addOnAttachStateChangeListener(this);
        if (art.isAttachedToWindow()) art.getViewTreeObserver().addOnPreDrawListener(this);
        Log.i(QsShaderHook.TAG, "media card hooked (" + clientId + ")");
    }

    @Override
    public void onViewAttachedToWindow(View v) {
        v.getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override
    public void onViewDetachedFromWindow(View v) {
        v.getViewTreeObserver().removeOnPreDrawListener(this);
        stop();
    }

    @Override
    public boolean onPreDraw() {
        if (!running && visible() && FILE.get() != null) start();
        return true;
    }

    private boolean visible() {
        return art.isAttachedToWindow() && art.isShown() && art.getWidth() > 0
                && art.getGlobalVisibleRect(vis) && vis.width() > art.getWidth() / 2;
    }

    private void start() {
        Log.i(QsShaderHook.TAG, clientId + " start " + art.getWidth() + "x" + art.getHeight());
        frames = 0;
        running = true;
        beat.setActive(clientId, true);
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stop() {
        if (!running) return;
        Log.i(QsShaderHook.TAG, clientId + " stop after " + frames + " frames (attached="
                + art.isAttachedToWindow() + " shown=" + art.isShown() + " vis=" + vis.toShortString() + ")");
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        beat.setActive(clientId, false);
        art.setRenderEffect(null);
        if (publisher == this) {
            publisher = null;
            card = null;
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        RuntimeShader s = FILE.get();
        if (s == null || !visible()) {
            stop();
            return;
        }
        if (!FILE.has("iArt")) {
            if (!warnedNoInput) {
                warnedNoInput = true;
                Log.w(QsShaderHook.TAG, "media.agsl must declare `uniform shader iArt;`");
            }
            stop();
            return;
        }
        warnedNoInput = false;
        FILE.set("iResolution", art.getWidth(), art.getHeight());
        if (radiusPx < 0 && art.getOutlineProvider() != null) {
            android.graphics.Outline o = new android.graphics.Outline();
            art.getOutlineProvider().getOutline(art, o);
            radiusPx = o.getRadius();
            if (radiusPx <= 0) radiusPx = 14f * art.getResources().getDisplayMetrics().density;
            Log.i(QsShaderHook.TAG, "media card radius " + radiusPx + "px");
        }
        FILE.set("iRadius", radiusPx);
        art.getLocationOnScreen(loc);
        FILE.set("iOrigin", loc[0], loc[1]);
        View root = art.getRootView();
        FILE.set("iScreen", root.getWidth(), root.getHeight());
        FILE.setShared(QsShaderHook.shadeFraction(), beat.frame());
        if (FILE.has("iSprite")) {                     // droid sheet, if the shader asks for it
            android.graphics.BitmapShader sheet = droid.get();
            if (sheet != null) {
                s.setInputShader("iSprite", sheet);
                FILE.set("iSpriteSize", droid.width(), droid.height());
            } else {
                FILE.set("iSpriteSize", 0f, 0f);       // tells the shader to skip the droid
            }
        }
        try {
            art.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "iArt"));
        } catch (Throwable t) {
            Log.w(QsShaderHook.TAG, "media effect failed", t);
            stop();
            return;
        }
        card = new float[]{loc[0], loc[1], art.getWidth(), art.getHeight()};
        publisher = this;
        frames++;
        Choreographer.getInstance().postFrameCallback(this);
    }
}
