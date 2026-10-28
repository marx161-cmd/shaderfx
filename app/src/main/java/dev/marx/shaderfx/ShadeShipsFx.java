package dev.marx.shaderfx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/**
 * A TIE fighter crossing the open shade (scope.md 2026-10-24), drawn by qs_ships.agsl. The droid
 * is on the media card (qs_media.agsl + MediaCardFx).
 *
 * This is its OWN view on top of the panel, so the approved qs_backdrop / qs_post / qs_media /
 * qs_notif looks are not modified: they keep doing exactly what they did, the ships are drawn
 * over the real panel afterwards (and therefore also go through qs_post's snapshot while that
 * one is running, which is what "keep the effects, add sprites" means).
 *
 * Cost: nothing while the shade is closed. The tick only runs at FPS and onDraw returns before
 * touching the shader unless the shade is more than SHOW open and both sheets loaded.
 */
final class ShadeShipsFx extends View {
    static final ShaderFile FILE = new ShaderFile("qs_ships.agsl", "qs_ships.txt");
    private static final float SHOW = 0.75f;    // fully open only
    private static final int FPS = 15;
    private final Paint paint = new Paint();
    private final Sprite tie = new Sprite("qs_ships_sprite.png");
    private final Handler main = new Handler(Looper.getMainLooper());

    ShadeShipsFx(Context c) {
        super(c);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setAntiAlias(false);      // edges stay as hard as the art
        main.postDelayed(this::tick, 1000 / FPS);
    }

    private void tick() {
        if (!isAttachedToWindow()) return;      // stops when the panel is re-inflated; the new view ticks
        invalidate();
        main.postDelayed(this::tick, 1000 / FPS);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float shade = QsShaderHook.shadeFraction();
        if (shade <= SHOW) return;
        RuntimeShader s = FILE.get();
        if (s == null || getWidth() <= 0) return;
        if (tie.get() == null) return;              // no sheet -> no ship, panel untouched
        FILE.set("iResolution", getWidth(), getHeight());
        FILE.setShared(shade, BeatSource.get(getContext()).frame());
        s.setInputShader("iSprite", tie.get());
        FILE.set("iSpriteSize", tie.width(), tie.height());
        paint.setShader(s);
        paint.setAlpha((int) (Math.min(1f, (shade - SHOW) / (1f - SHOW)) * 255f));
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
    }
}
