package com.norman.block432;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Blocking settings and the area-code-to-state table (assets/codes.json). */
public final class Rules {
    static final String PREFS = "block432";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_CODES = "blocked_codes";
    static final String KEY_COUNT = "blocked_count";
    static final String KEY_LAST = "last_blocked";

    private static Map<String, String> codeToState;

    private Rules() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized Map<String, String> codeToState(Context c) {
        if (codeToState == null) {
            Map<String, String> m = new HashMap<>();
            try (InputStream in = c.getAssets().open("codes.json")) {
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                for (int n; (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
                JSONObject o = new JSONObject(new String(buf.toByteArray(), StandardCharsets.UTF_8));
                for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String st = it.next();
                    JSONArray a = o.getJSONArray(st);
                    for (int i = 0; i < a.length(); i++) m.put(a.getString(i), st);
                }
            } catch (Exception e) {
                DebugLog.e(c, "RULES", "Could not read codes.json", e);
            }
            codeToState = m;
        }
        return codeToState;
    }

    /** First install of this version: block every Texas area code. */
    static Set<String> blockedCodes(Context c) {
        SharedPreferences p = prefs(c);
        Set<String> saved = p.getStringSet(KEY_CODES, null);
        if (saved != null) return new HashSet<>(saved);
        Set<String> tx = new HashSet<>();
        for (Map.Entry<String, String> e : codeToState(c).entrySet()) {
            if ("TX".equals(e.getValue())) tx.add(e.getKey());
        }
        tx.add("432");
        p.edit().putStringSet(KEY_CODES, tx).apply();
        DebugLog.i(c, "RULES", "First run: blocking all " + tx.size() + " Texas area codes");
        return tx;
    }

    static void setBlockedCodes(Context c, Set<String> codes) {
        prefs(c).edit().putStringSet(KEY_CODES, new HashSet<>(codes)).apply();
    }

    static final String KEY_BLOCK_PRIVATE = "block_private";
    static final String KEY_BLOCK_SPOOFED = "block_spoofed";

    static boolean enabled(Context c) { return prefs(c).getBoolean(KEY_ENABLED, true); }
    static boolean blockPrivate(Context c) { return prefs(c).getBoolean(KEY_BLOCK_PRIVATE, false); }
    static boolean blockSpoofed(Context c) { return prefs(c).getBoolean(KEY_BLOCK_SPOOFED, false); }

    /** Returns the 3-digit area code of a US/Canada number, or null. */
    static String areaCode(String number) {
        if (number == null) return null;
        String d = number.replaceAll("[^0-9]", "");
        if (d.length() == 11 && d.startsWith("1")) d = d.substring(1);
        if (d.length() != 10) return null;
        return d.substring(0, 3);
    }
}
