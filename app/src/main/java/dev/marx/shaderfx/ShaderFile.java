package dev.marx.shaderfx;

import android.graphics.RuntimeShader;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One live AGSL file: mtime-checked hot reload (at most once a second), compile errors to a
 * readable status file, and uniform setters that only touch uniforms the shader declares.
 * Shared uniforms (same values on every surface, so they react together):
 *   iTime, iShade, iHome (1 = wallpaper visible behind the shade), iBeatOn, iBeatPhase, iBeatCount, iBpm, iBarPhase, iBeatsPerBar.
 */
final class ShaderFile {
    /** The one live directory for every surface (scope.md 2026-10-23). */
    static final File DIR = new File("/data/local/tmp/shaderfx");
    static final File STATUS_DIR = new File(DIR, "status");
    static final File BEAT_DIR = new File(DIR, "beat");
    /** One clock for every surface. */
    static final long T0 = SystemClock.elapsedRealtime();
    private static final long CHECK_MS = 1000;
    private static final Pattern UNIFORM = Pattern.compile(
            "uniform\\s+(?:float|half|float2|half2|float3|half3|float4|half4|shader)\\s+(\\w+)");

    private final File src;
    private final File status;
    private RuntimeShader shader;
    private Set<String> uniforms = new HashSet<>();
    private long mtime = -1;
    private long lastCheck;
    private long incMtime;
    private long commonMtime = -1;
    private static final File COMMON = new File(DIR, "qs_common.agsl");

    ShaderFile(String name, String statusName) {
        src = new File(DIR, name);
        status = new File(STATUS_DIR, statusName);
    }

    /** Current shader (reloaded if the file changed), or null if missing / failed. */
    RuntimeShader get() {
        long now = SystemClock.elapsedRealtime();
        if (mtime < 0 || now - lastCheck >= CHECK_MS) {
            lastCheck = now;
            reload();
        }
        return shader;
    }

    boolean has(String name) {
        return uniforms.contains(name);
    }

    void set(String name, float v) {
        if (shader != null && uniforms.contains(name)) shader.setFloatUniform(name, v);
    }

    void set(String name, float a, float b) {
        if (shader != null && uniforms.contains(name)) shader.setFloatUniform(name, a, b);
    }

    void set(String name, float a, float b, float c, float d) {
        if (shader != null && uniforms.contains(name)) shader.setFloatUniform(name, a, b, c, d);
    }

    void setArray(String name, float[] v) {
        if (shader != null && uniforms.contains(name)) shader.setFloatUniform(name, v);
    }

    /** The uniforms every surface shares. */
    void setShared(float shade, BeatSource.Frame f) {
        set("iTime", ((SystemClock.elapsedRealtime() - T0) % 3_600_000L) / 1000f);
        set("iShade", shade);
        set("iHome", QsShaderHook.wallpaperVisible() ? 1f : 0f);
        set("iBeatOn", f.on ? 1f : 0f);
        set("iBeatPhase", (float) f.phase);
        set("iBeatCount", (float) (f.count % 1024.0));
        set("iBpm", (float) f.bpm);
        set("iBarPhase", (float) f.barPhase);
        set("iBeatsPerBar", (float) f.beatsPerBar);
    }

    private void reload() {
        long m = src.exists() ? src.lastModified() : 0;
        long common = COMMON.exists() ? COMMON.lastModified() : 0;
        if (m == mtime && common == commonMtime) return;
        commonMtime = common;
        mtime = m;
        if (m == 0) {
            shader = null;
            return;
        }
        try {
            String code = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
            // `//#include name.agsl` pulls a shared helper file from the same folder.
            Matcher inc = Pattern.compile("(?m)^//#include\\s+(\\S+)\\s*$").matcher(code);
            StringBuffer sb = new StringBuffer();
            while (inc.find()) {
                File f = new File(DIR, inc.group(1));
                incMtime = Math.max(incMtime, f.lastModified());
                inc.appendReplacement(sb, Matcher.quoteReplacement(
                        new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
            }
            inc.appendTail(sb);
            code = sb.toString();
            RuntimeShader s = new RuntimeShader(code);
            Set<String> names = new HashSet<>();
            Matcher mm = UNIFORM.matcher(code);
            while (mm.find()) names.add(mm.group(1));
            uniforms = names;
            shader = s;
            writeStatus("OK " + src + " uniforms=" + names + "\n");
            Log.i(QsShaderHook.TAG, src.getName() + " loaded, uniforms=" + names);
        } catch (Throwable t) {
            shader = null; // compile error -> surface falls back to stock drawing
            writeStatus("ERROR " + t + "\n");
            Log.w(QsShaderHook.TAG, src.getName() + " compile failed", t);
        }
    }

    private void writeStatus(String msg) {
        STATUS_DIR.mkdirs();
        try (FileOutputStream o = new FileOutputStream(status)) {
            o.write(msg.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
        status.setReadable(true, false);
    }
}
