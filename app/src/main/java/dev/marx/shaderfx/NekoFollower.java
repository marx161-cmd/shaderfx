package dev.marx.shaderfx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.io.File;

/**
 * Neko off the band (scope.md 2026-11-11): while she is down by a text cursor (or jumping there / back) she is drawn
 * in this small untouchable overlay that follows her, not in cutout.agsl. Plain Canvas sprite blit from the same
 * sheet (statusbar_sprite.png), hard pixels, mirrored when she faces left. The window only moves when she does.
 */
final class NekoFollower {
    private static final int W = 160, H = 112;               // fits the 64x32 crawl cells at 2x and the 40 px jump stretch
    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private final View view;
    private final Paint paint = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private Bitmap sheet;
    private long sheetMtime = -1;
    private boolean added, shown, flip;
    private float scale = 2f;
    private final File file = new File(ShaderFile.DIR, "statusbar_sprite.png");

    NekoFollower(Context c) {
        wm = c.getSystemService(WindowManager.class);
        paint.setFilterBitmap(false);
        paint.setAntiAlias(false);
        view = new View(c) {
            @Override
            protected void onDraw(Canvas canvas) {
                if (sheet == null || src.isEmpty()) return;
                float dw = src.width() * scale, dh = src.height() * scale;
                dst.set(0.5f * W - 0.5f * dw, H - dh, 0.5f * W + 0.5f * dw, H);
                if (flip) {
                    canvas.save();
                    canvas.scale(-1f, 1f, 0.5f * W, 0f);
                    canvas.drawBitmap(sheet, src, dst, paint);
                    canvas.restore();
                } else {
                    canvas.drawBitmap(sheet, src, dst, paint);
                }
            }
        };
        lp = new WindowManager.LayoutParams(W, H,
                2015 /* TYPE_SECURE_SYSTEM_OVERLAY, as the band */,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("ShaderFxNeko");
        try {
            java.lang.reflect.Field pf = lp.getClass().getField("privateFlags");
            pf.setInt(lp, pf.getInt(lp) | 0x10 /* SHOW_FOR_ALL_USERS */ | 0x40 /* NO_MOVE_ANIMATION */);
        } catch (Throwable ignored) {
        }
    }

    private void loadSheet() {
        long m = file.exists() ? file.lastModified() : 0;
        if (m == sheetMtime) return;
        sheetMtime = m;
        sheet = null;
        if (m == 0) return;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        sheet = BitmapFactory.decodeFile(file.getPath(), o);
    }

    /** Every band frame: away = draw her here (feet at fx, fy screen px), else hide. */
    void update(boolean away, float fx, float fy, float[] rect, boolean flip, float scale) {
        try {
            if (!away || BarHide.hidden) {                             // (CLEAN BAR: she hides with the bar)
                if (shown) { view.setVisibility(View.GONE); shown = false; }
                return;
            }
            if (sheet == null) loadSheet();
            int wx = Math.round(fx - 0.5f * W), wy = Math.round(fy - H);
            boolean frameChanged = this.flip != flip || this.scale != scale
                    || src.left != (int) rect[0] || src.top != (int) rect[1]
                    || src.width() != (int) rect[2] || src.height() != (int) rect[3];
            this.flip = flip;
            this.scale = scale;
            src.set((int) rect[0], (int) rect[1], (int) (rect[0] + rect[2]), (int) (rect[1] + rect[3]));
            if (!added) {
                lp.x = wx; lp.y = wy;
                wm.addView(view, lp);
                added = true;
                shown = true;
                return;
            }
            if (!shown) { view.setVisibility(View.VISIBLE); shown = true; frameChanged = true; }
            if (wx != lp.x || wy != lp.y) {
                lp.x = wx; lp.y = wy;
                wm.updateViewLayout(view, lp);
            }
            if (frameChanged) view.invalidate();
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "neko follower: " + t);
        }
    }
}
