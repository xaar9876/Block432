package com.norman.block432;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Plain-text debug log kept in the app's private storage.
 * Rotates at ~256 KB (keeps one older file), so it never grows without limit.
 */
public final class DebugLog {
    private static final String TAG = "Block432";
    private static final long MAX_BYTES = 256 * 1024;
    private static final Object LOCK = new Object();

    private DebugLog() {}

    private static File current(Context c) { return new File(c.getFilesDir(), "debug.log"); }
    private static File old(Context c) { return new File(c.getFilesDir(), "debug.old.log"); }

    public static void i(Context c, String area, String msg) { write(c, "INFO ", area, msg, null); }
    public static void w(Context c, String area, String msg) { write(c, "WARN ", area, msg, null); }
    public static void e(Context c, String area, String msg, Throwable t) { write(c, "ERROR", area, msg, t); }

    private static void write(Context c, String level, String area, String msg, Throwable t) {
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        StringBuilder line = new StringBuilder()
                .append(stamp).append(' ').append(level).append(" [").append(area).append("] ").append(msg);
        if (t != null) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            line.append('\n').append(sw);
        }
        Log.println(t != null ? Log.ERROR : Log.INFO, TAG, line.toString());
        synchronized (LOCK) {
            try {
                File f = current(c);
                if (f.length() > MAX_BYTES) {
                    File o = old(c);
                    //noinspection ResultOfMethodCallIgnored
                    o.delete();
                    //noinspection ResultOfMethodCallIgnored
                    f.renameTo(o);
                    f = current(c);
                }
                try (FileWriter fw = new FileWriter(f, true)) {
                    fw.write(line.append('\n').toString());
                }
            } catch (Exception ignored) {
                // Logging must never crash the app.
            }
        }
    }

    /** Older file first, then the current one. */
    public static String readAll(Context c) {
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            for (File f : new File[]{old(c), current(c)}) {
                try {
                    if (f.exists()) sb.append(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                } catch (Exception ignored) { }
            }
            return sb.toString();
        }
    }

    public static void clear(Context c) {
        synchronized (LOCK) {
            //noinspection ResultOfMethodCallIgnored
            old(c).delete();
            //noinspection ResultOfMethodCallIgnored
            current(c).delete();
        }
    }
}
