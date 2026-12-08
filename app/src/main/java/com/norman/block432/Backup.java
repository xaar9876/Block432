package com.norman.block432;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Settings + call history as one JSON file.
 * - Automatic copy: Download/Block432/block432-backup.json (outside the app, so it survives uninstall).
 *   Rewritten whenever settings change and once a day.
 * - "Save a copy": user picks any location (Downloads, Google Drive, ...).
 * - "Restore": user picks a backup file; settings are replaced, history is merged.
 */
public final class Backup {
    private static final String KEY_AUTO_URI = "auto_backup_uri";
    private static final String KEY_AUTO_TIME = "auto_backup_time";
    static final String AUTO_FOLDER = Environment.DIRECTORY_DOWNLOADS + "/Block432/";
    static final String AUTO_NAME = "block432-backup.json";

    private Backup() {}

    static JSONObject build(Context c) throws Exception {
        SharedPreferences p = Rules.prefs(c);
        JSONObject s = new JSONObject();
        s.put("enabled", Rules.enabled(c));
        s.put("blockPrivate", Rules.blockPrivate(c));
        s.put("blockSpoofed", Rules.blockSpoofed(c));
        s.put("repeatBypass", Rules.repeatBypass(c));
        s.put("notifySummary", Rules.notifySummary(c));
        s.put("notifyWeekly", Rules.notifyWeekly(c));
        s.put("notifyHour", Rules.notifyHour(c));
        s.put("codes", new JSONArray(Rules.blockedCodes(c)));
        s.put("allow", new JSONArray(Rules.allowList(c)));
        s.put("block", new JSONArray(Rules.denyList(c)));
        s.put("blockedCount", p.getInt(Rules.KEY_COUNT, 0));
        s.put("lastBlocked", p.getString(Rules.KEY_LAST, ""));
        JSONObject o = new JSONObject();
        o.put("app", "Block432");
        o.put("backupFormat", 1);
        o.put("created", System.currentTimeMillis());
        o.put("appVersion", BuildConfigVersion.get(c));
        o.put("settings", s);
        o.put("calls", CallStore.get(c).list(CallStore.KEEP));
        return o;
    }

    /** Write the automatic backup in the background. Safe to call often. */
    static void writeAutoAsync(Context c) {
        Context app = c.getApplicationContext();
        new Thread(() -> writeAuto(app), "backup").start();
    }

    static synchronized void writeAuto(Context c) {
        try {
            byte[] data = build(c).toString().getBytes(StandardCharsets.UTF_8);
            ContentResolver cr = c.getContentResolver();
            SharedPreferences p = Rules.prefs(c);
            String saved = p.getString(KEY_AUTO_URI, null);
            if (saved != null) {
                try (OutputStream out = cr.openOutputStream(Uri.parse(saved), "wt")) {
                    if (out != null) {
                        out.write(data);
                        p.edit().putLong(KEY_AUTO_TIME, System.currentTimeMillis()).apply();
                        return;
                    }
                } catch (Exception e) {
                    DebugLog.w(c, "BACKUP", "Old backup file gone (" + e.getClass().getSimpleName() + "); making a new one");
                }
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, AUTO_NAME);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, AUTO_FOLDER);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IllegalStateException("MediaStore insert returned null");
            try (OutputStream out = cr.openOutputStream(uri, "wt")) {
                if (out == null) throw new IllegalStateException("no output stream");
                out.write(data);
            }
            p.edit().putString(KEY_AUTO_URI, uri.toString()).putLong(KEY_AUTO_TIME, System.currentTimeMillis()).apply();
            DebugLog.i(c, "BACKUP", "Created automatic backup in Download/Block432 (" + data.length / 1024 + " KB)");
        } catch (Exception e) {
            DebugLog.e(c, "BACKUP", "Automatic backup failed", e);
        }
    }

    static long lastAutoTime(Context c) { return Rules.prefs(c).getLong(KEY_AUTO_TIME, 0); }

    static String suggestedName() {
        return "block432-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".json";
    }

    static void exportTo(Context c, Uri uri) throws Exception {
        try (OutputStream out = c.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("could not open file");
            out.write(build(c).toString(2).getBytes(StandardCharsets.UTF_8));
        }
        DebugLog.i(c, "BACKUP", "Saved a copy to " + uri);
    }

    /** Returns a short summary for the screen. */
    static String restoreFrom(Context c, Uri uri) throws Exception {
        String text;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("could not open file");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            for (int n; (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
            text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
        JSONObject o = new JSONObject(text);
        if (!"Block432".equals(o.optString("app"))) throw new IllegalArgumentException("That file is not a Block 432 backup.");
        JSONObject s = o.getJSONObject("settings");
        SharedPreferences.Editor e = Rules.prefs(c).edit();
        e.putBoolean(Rules.KEY_ENABLED, s.optBoolean("enabled", true));
        e.putBoolean(Rules.KEY_BLOCK_PRIVATE, s.optBoolean("blockPrivate", false));
        e.putBoolean(Rules.KEY_BLOCK_SPOOFED, s.optBoolean("blockSpoofed", false));
        e.putBoolean(Rules.KEY_REPEAT, s.optBoolean("repeatBypass", true));
        e.putBoolean(Rules.KEY_NOTIFY_SUMMARY, s.optBoolean("notifySummary", true));
        e.putBoolean(Rules.KEY_NOTIFY_WEEKLY, s.optBoolean("notifyWeekly", true));
        e.putInt(Rules.KEY_NOTIFY_HOUR, s.optInt("notifyHour", 20));
        e.putStringSet(Rules.KEY_CODES, set(s.optJSONArray("codes")));
        e.putStringSet(Rules.KEY_ALLOW, set(s.optJSONArray("allow")));
        e.putStringSet(Rules.KEY_DENY, set(s.optJSONArray("block")));
        int count = Math.max(s.optInt("blockedCount", 0), Rules.prefs(c).getInt(Rules.KEY_COUNT, 0));
        e.putInt(Rules.KEY_COUNT, count);
        if (!s.optString("lastBlocked", "").isEmpty()) e.putString(Rules.KEY_LAST, s.optString("lastBlocked"));
        e.putBoolean(Rules.KEY_FRESH, false);
        e.commit();
        int added = CallStore.get(c).importEntries(o.optJSONArray("calls") != null ? o.getJSONArray("calls") : new JSONArray());
        Notifier.schedule(c);
        String when = new SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US).format(new Date(o.optLong("created")));
        String msg = "Restored settings from backup made " + when + ". Added " + added + " calls to history.";
        DebugLog.i(c, "BACKUP", msg);
        writeAuto(c);
        return msg;
    }

    private static Set<String> set(JSONArray a) {
        Set<String> s = new HashSet<>();
        if (a != null) for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        return s;
    }

    /** Small helper so Backup doesn't depend on generated BuildConfig. */
    static final class BuildConfigVersion {
        static String get(Context c) {
            try {
                return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "?";
            }
        }
    }
}
