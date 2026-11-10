package dev.marx.shaderfx;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;

/**
 * One sprite sheet from the live dir (scope.md 2026-10-24): nearest-filtered so the pixels stay
 * hard, hot-reloaded by mtime at most once a second, null when the file is missing or broken.
 * Same rules as the status bar's sheet, but usable from any surface that draws sprites.
 */
final class Sprite {
    private final File file;
    private BitmapShader shader;
    private int w, h;
    private long mtime = -1, lastCheck;
    private final boolean linear;

    Sprite(String name) {
        this(name, false);
    }

    /** linear = bilinear sampling (distance-field atlases); default = hard pixels (sprites). */
    Sprite(String name, boolean linear) {
        file = new File(ShaderFile.DIR, name);
        this.linear = linear;
    }

    BitmapShader get() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastCheck < 1000) return shader;
        lastCheck = now;
        long m = file.exists() ? file.lastModified() : 0;
        if (m == mtime) return shader;
        mtime = m;
        shader = null;
        w = h = 0;
        if (m == 0) return null;
        try {
            Bitmap b = BitmapFactory.decodeFile(file.getPath());
            if (b == null) throw new IllegalArgumentException("not a bitmap");
            BitmapShader bs = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            bs.setFilterMode(linear ? BitmapShader.FILTER_MODE_LINEAR : BitmapShader.FILTER_MODE_NEAREST);
            shader = bs;
            w = b.getWidth();
            h = b.getHeight();
            Log.i(ShaderFx.TAG, "sprite " + file.getName() + " " + w + "x" + h);
        } catch (Throwable t) {
            Log.w(ShaderFx.TAG, "sprite " + file.getName() + " unusable: " + t);
        }
        return shader;
    }

    int width() {
        return w;
    }

    int height() {
        return h;
    }
}
