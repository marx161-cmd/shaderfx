package dev.marx.shaderfx;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** status/<name>.txt in the live dir: one readable line per surface, world-readable. */
final class Status {
    static final File DIR = new File("/data/local/tmp/shaderfx/status");

    static void write(String name, String msg) {
        try {
            DIR.mkdirs();
            File f = new File(DIR, name + ".txt");
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write((msg.endsWith("\n") ? msg : msg + "\n").getBytes(StandardCharsets.UTF_8));
            }
            f.setReadable(true, false);
        } catch (Throwable ignored) {
        }
    }

    static String now() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
    }
}
