package dev.marx.shaderfx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.util.Log;
import android.view.View;

import java.io.File;

/**
 * Full-panel backdrop. Draws the live AGSL shader only while the shade is open AND the
 * wallpaper is hidden; otherwise draws nothing and schedules no frames, so the stock blurred
 * wallpaper shows and nothing costs GPU time.
 *
 * Extra uniform for reacting together: float4 iCard = the media card's rect in this view's
 * pixels (x, y, w, h), all zero when no card is on screen.
 */
public class BackdropView extends View {
    static final File DIR = ShaderFile.DIR;

    private final Paint paint = new Paint();
    private final ShaderFile file = new ShaderFile("qs_backdrop.agsl", "qs_backdrop.txt");
    private final BeatSource beat;
    private final int[] loc = new int[2];
    private boolean loggedNoNav = false;
    private boolean wasActive = false;

    public BackdropView(Context context) {
        super(context);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
        beat = BeatSource.get(context.getApplicationContext());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float shade = QsShaderHook.shadeFraction();
        boolean wp = QsShaderHook.wallpaperVisible();
        if (QsShaderHook.navBarHelper == null && !loggedNoNav) {
            loggedNoNav = true;
            Log.w(QsShaderHook.TAG, "NavBarHelper not captured yet: treating wallpaper as hidden");
        }
        boolean active = shade > 0.001f && !wp && getWidth() > 0;
        if (active != wasActive) {
            wasActive = active;
            beat.setActive("backdrop", active);
            // The snapshot post-effect lives on the panel (our parent) and follows the backdrop:
            // over apps only, new seed per open. Posted: never touch the parent mid-draw.
            final View panel = (View) getParent();
            final boolean on = active;
            if (panel != null) post(() -> PostFx.setActive(panel, on));
            Log.i(QsShaderHook.TAG, "backdrop active=" + active + " shade=" + shade + " wallpaperVisible=" + wp);
        }
        if (!active) return;

        RuntimeShader s = file.get();
        if (s == null) return;

        file.set("iResolution", getWidth(), getHeight());
        getLocationOnScreen(loc);
        file.set("iOrigin", loc[0], loc[1]);
        file.set("iScreen", getRootView().getWidth(), getRootView().getHeight());
        file.setShared(shade, beat.frame());
        if (file.has("iCard")) {
            float[] c = MediaCardFx.cardOnScreen();
            if (c != null) {
                getLocationOnScreen(loc);
                file.set("iCard", c[0] - loc[0], c[1] - loc[1], c[2], c[3]);
            } else {
                file.set("iCard", 0f, 0f, 0f, 0f);
            }
        }
        paint.setShader(s);
        paint.setAlpha((int) (Math.min(1f, shade) * 255f));
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        postInvalidateOnAnimation();
    }
}
