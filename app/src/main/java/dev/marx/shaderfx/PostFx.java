package dev.marx.shaderfx;

import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.SystemClock;
import android.util.Log;
import android.text.Layout;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * "Snapshot" post-effect (scope.md 2026-10-18): a RenderEffect on the shade WINDOW ROOT
 * (panel + notification stack + header — the notifications live outside the panel view), so post.agsl receives the panel's REAL rendered UI (backdrop, cards, text, tiles) as
 * `uniform shader iContent` and can tear / split / crack it — like colorfade-live warps the
 * real screen. Over apps only (wallpaper hidden). Every open gets a new seed (iOpenSeed) that
 * picks and places one big glitch scene, held for the whole open; iOpenTime = seconds since
 * the open (for the impact hit). Taps are unaffected (visual only).
 */
final class PostFx implements Choreographer.FrameCallback {
    static final ShaderFile FILE = new ShaderFile("qs_post.agsl", "qs_post.txt");
    private static PostFx instance;

    private final View panel;
    private final BeatSource beat;
    private boolean running;
    private float seed;
    private long openedAt;

    static final int MAX_TEXT = 48;
    private final float[] text = new float[MAX_TEXT * 4];
    private int textN;
    private int frameNo;
    private final int[] loc = new int[2];
    private final int[] rootLoc = new int[2];

    static synchronized void setActive(View panelChild, boolean on) {
        View root = panelChild.getRootView();
        if (instance == null || instance.panel != root) {
            if (instance != null) instance.stop();
            instance = new PostFx(root);
        }
        if (on) instance.start(); else instance.stop();
    }

    private PostFx(View panel) {
        this.panel = panel;
        this.beat = BeatSource.get(panel.getContext().getApplicationContext());
    }

    private void start() {
        if (running) return;
        running = true;
        seed = (float) Math.random();
        openedAt = SystemClock.elapsedRealtime();
        beat.setActive("post", true);
        Log.i(QsShaderHook.TAG, "post start, seed=" + seed);
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stop() {
        if (!running) return;
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        beat.setActive("post", false);
        panel.setRenderEffect(null);
    }

    /**
     * Tight boxes (x, y, w, h in root px) of every visible, non-empty TextView — the parts the
     * user wants to read. The shader dials the glitch back over them with a soft fall-off.
     */
    private void collectText() {
        textN = 0;
        panel.getLocationInWindow(rootLoc);
        walk(panel);
        for (int i = textN * 4; i < text.length; i++) text[i] = 0f;
    }

    private void walk(View v) {
        if (textN >= MAX_TEXT || v.getVisibility() != View.VISIBLE || v.getAlpha() < 0.05f) return;
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            CharSequence cs = tv.getText();
            Layout l = tv.getLayout();
            if (cs != null && cs.length() > 0 && l != null && tv.getWidth() > 0 && tv.isShown()) {
                float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
                for (int i = 0; i < l.getLineCount(); i++) {
                    left = Math.min(left, l.getLineLeft(i));
                    right = Math.max(right, l.getLineRight(i));
                }
                tv.getLocationInWindow(loc);
                float x = loc[0] - rootLoc[0] + tv.getCompoundPaddingLeft() + left;
                float y = loc[1] - rootLoc[1] + tv.getExtendedPaddingTop();
                float w = Math.max(0f, right - left);
                float h = Math.min(l.getHeight(), tv.getHeight());
                if (w > 1f && h > 1f) {
                    int k = textN * 4;
                    text[k] = x; text[k + 1] = y; text[k + 2] = w; text[k + 3] = h;
                    textN++;
                }
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount() && textN < MAX_TEXT; i++) walk(g.getChildAt(i));
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        RuntimeShader s = FILE.get();
        if (s == null || !FILE.has("iContent") || !panel.isAttachedToWindow()) {
            panel.setRenderEffect(null);
            Choreographer.getInstance().postFrameCallback(this); // keep polling for the file
            return;
        }
        FILE.set("iResolution", panel.getWidth(), panel.getHeight());
        if (FILE.has("iText") && (frameNo++ % 3 == 0)) collectText();
        FILE.setArray("iText", text);
        FILE.set("iTextN", textN);
        if (FILE.has("iCard")) {
            float[] c = MediaCardFx.cardOnScreen();
            if (c != null) {
                panel.getLocationOnScreen(rootLoc);
                FILE.set("iCard", c[0] - rootLoc[0], c[1] - rootLoc[1], c[2], c[3]);
            } else {
                FILE.set("iCard", 0f, 0f, 0f, 0f);
            }
        }
        FILE.set("iOpenSeed", seed);
        FILE.set("iOpenTime", (SystemClock.elapsedRealtime() - openedAt) / 1000f);
        FILE.setShared(QsShaderHook.shadeFraction(), beat.frame());
        try {
            panel.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "iContent"));
        } catch (Throwable t) {
            Log.w(QsShaderHook.TAG, "post effect failed", t);
            stop();
            return;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }
}
