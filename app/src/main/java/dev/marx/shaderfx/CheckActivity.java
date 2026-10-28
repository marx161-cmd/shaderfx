package dev.marx.shaderfx;

import android.app.Activity;
import android.graphics.RuntimeShader;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Bundle;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compile-checks every live shader on the real driver, in a real app process (a bare native
 * binary cannot get an EGL context on this device). Writes status/check.txt and logs under
 * ShaderFxCheck. Launch: am start -n dev.marx.shaderfx/.CheckActivity   (force-stop first to
 * re-run). AGSL files: RuntimeShader (same compiler SystemUI uses; //#include resolved like
 * the module does). screen_off.frag/.vert: GLES2 compile + link, exactly what ColorFade does.
 */
public class CheckActivity extends Activity {
    private static final String TAG = "ShaderFxCheck";
    private static final File DIR = new File("/data/local/tmp/shaderfx");
    private static final String[] AGSL = {"qs_backdrop", "qs_post", "qs_media", "qs_notif",
            "charging", "unlock", "back_arrow", "volume", "statusbar", "reveal", "qs_ships"};
    private final StringBuilder report = new StringBuilder();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setTextIsSelectable(true);
        tv.setPadding(32, 32, 32, 32);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        setContentView(sv);

        boolean pass = true;
        for (String n : AGSL) pass &= checkAgsl(n);
        pass &= checkGles();
        line("RESULT: " + (pass ? "PASS" : "FAIL") + " " + Status.now());
        tv.setText(report.toString());
        Log.i(TAG, report.toString());
        Status.write("check", report.toString());
    }

    private boolean checkAgsl(String name) {
        File f = new File(DIR, name + ".agsl");
        if (!f.exists()) {
            line("[" + name + "] off (no file)");
            return true;
        }
        try {
            String code = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            Matcher inc = Pattern.compile("(?m)^//#include\\s+(\\S+)\\s*$").matcher(code);
            StringBuffer sb = new StringBuffer();
            while (inc.find()) {
                inc.appendReplacement(sb, Matcher.quoteReplacement(new String(
                        Files.readAllBytes(new File(DIR, inc.group(1)).toPath()), StandardCharsets.UTF_8)));
            }
            inc.appendTail(sb);
            new RuntimeShader(sb.toString());
            line("[" + name + "] OK");
            return true;
        } catch (Throwable t) {
            line("[" + name + "] FAIL " + t.getMessage());
            return false;
        }
    }

    private boolean checkGles() {
        File frag = new File(DIR, "screen_off.frag");
        File vert = new File(DIR, "screen_off.vert");
        if (!frag.exists()) {
            line("[screen_off] off (no file)");
            return true;
        }
        EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] ver = new int[2];
        if (d == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(d, ver, 0, ver, 1)) return fail("[screen_off] EGL init failed");
        int[] attr = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE};
        EGLConfig[] cfg = new EGLConfig[1];
        int[] n = new int[1];
        if (!EGL14.eglChooseConfig(d, attr, 0, cfg, 0, 1, n, 0) || n[0] < 1) return fail("[screen_off] eglChooseConfig failed");
        EGLSurface s = EGL14.eglCreatePbufferSurface(d, cfg[0], new int[]{EGL14.EGL_WIDTH, 4, EGL14.EGL_HEIGHT, 4, EGL14.EGL_NONE}, 0);
        EGLContext c = EGL14.eglCreateContext(d, cfg[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (s == EGL14.EGL_NO_SURFACE || c == EGL14.EGL_NO_CONTEXT || !EGL14.eglMakeCurrent(d, s, s, c)) return fail("[screen_off] EGL context failed");
        line("[screen_off] " + GLES20.glGetString(GLES20.GL_RENDERER) + " / " + GLES20.glGetString(GLES20.GL_VERSION));
        try {
            int fs = compile(GLES20.GL_FRAGMENT_SHADER, new String(Files.readAllBytes(frag.toPath()), StandardCharsets.UTF_8), "frag");
            if (fs == 0) return false;
            if (!vert.exists()) {
                line("[screen_off] no screen_off.vert: frag-only check OK");
                return true;
            }
            int vs = compile(GLES20.GL_VERTEX_SHADER, new String(Files.readAllBytes(vert.toPath()), StandardCharsets.UTF_8), "vert");
            if (vs == 0) return false;
            int prog = GLES20.glCreateProgram();
            GLES20.glAttachShader(prog, vs);
            GLES20.glAttachShader(prog, fs);
            GLES20.glLinkProgram(prog);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) return fail("[screen_off] LINK FAILED: " + GLES20.glGetProgramInfoLog(prog));
            line("[screen_off] OK (frag + vert compile, link)");
            return true;
        } catch (Throwable t) {
            return fail("[screen_off] " + t);
        }
    }

    private int compile(int type, String src, String label) {
        int sh = GLES20.glCreateShader(type);
        GLES20.glShaderSource(sh, src);
        GLES20.glCompileShader(sh);
        int[] st = new int[1];
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, st, 0);
        if (st[0] == 0) {
            fail("[screen_off " + label + "] COMPILE FAILED: " + GLES20.glGetShaderInfoLog(sh));
            return 0;
        }
        return sh;
    }

    private void line(String s) {
        report.append(s).append('\n');
    }

    private boolean fail(String s) {
        line(s);
        return false;
    }
}
