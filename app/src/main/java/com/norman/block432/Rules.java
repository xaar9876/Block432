package com.norman.block432;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * All blocking settings, plus the one decision function used both for real calls
 * and for the "Test a number" button, so the test always matches real behavior.
 */
public final class Rules {
    static final String PREFS = "block432";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_CODES = "blocked_codes";
    static final String KEY_COUNT = "blocked_count";
    static final String KEY_LAST = "last_blocked";
    static final String KEY_BLOCK_PRIVATE = "block_private";
    static final String KEY_BLOCK_SPOOFED = "block_spoofed";
    static final String KEY_REPEAT = "repeat_bypass";
    static final String KEY_ALLOW = "allow_numbers";
    static final String KEY_DENY = "deny_numbers";
    static final String KEY_NOTIFY_SUMMARY = "notify_summary";
    static final String KEY_NOTIFY_WEEKLY = "notify_weekly";
    static final String KEY_NOTIFY_HOUR = "notify_hour";
    static final String KEY_FRESH = "fresh_install";

    static final long REPEAT_WINDOW_MS = 3 * 60 * 1000L;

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

    /** First run: block every Texas area code, and remember this is a fresh install (offer Restore). */
    static synchronized Set<String> blockedCodes(Context c) {
        SharedPreferences p = prefs(c);
        Set<String> saved = p.getStringSet(KEY_CODES, null);
        if (saved != null) return new HashSet<>(saved);
        Set<String> tx = new HashSet<>();
        for (Map.Entry<String, String> e : codeToState(c).entrySet()) {
            if ("TX".equals(e.getValue())) tx.add(e.getKey());
        }
        tx.add("432");
        p.edit().putStringSet(KEY_CODES, tx).putBoolean(KEY_FRESH, true).commit();
        DebugLog.i(c, "RULES", "First run: blocking all " + tx.size() + " Texas area codes");
        return tx;
    }

    static void setBlockedCodes(Context c, Set<String> codes) {
        prefs(c).edit().putStringSet(KEY_CODES, new HashSet<>(codes)).apply();
    }

    static boolean enabled(Context c) { return prefs(c).getBoolean(KEY_ENABLED, true); }
    static boolean blockPrivate(Context c) { return prefs(c).getBoolean(KEY_BLOCK_PRIVATE, false); }
    static boolean blockSpoofed(Context c) { return prefs(c).getBoolean(KEY_BLOCK_SPOOFED, false); }
    static boolean repeatBypass(Context c) { return prefs(c).getBoolean(KEY_REPEAT, true); }
    static boolean notifySummary(Context c) { return prefs(c).getBoolean(KEY_NOTIFY_SUMMARY, true); }
    static boolean notifyWeekly(Context c) { return prefs(c).getBoolean(KEY_NOTIFY_WEEKLY, true); }
    static int notifyHour(Context c) { return prefs(c).getInt(KEY_NOTIFY_HOUR, 20); }

    static Set<String> allowList(Context c) { return new HashSet<>(prefs(c).getStringSet(KEY_ALLOW, new HashSet<>())); }
    static Set<String> denyList(Context c) { return new HashSet<>(prefs(c).getStringSet(KEY_DENY, new HashSet<>())); }

    /** Adds/removes a number. A number can only be on one list at a time. */
    static synchronized void setListed(Context c, String which, String number, boolean add) {
        String n = normalize(number);
        if (n == null) return;
        Set<String> allow = allowList(c), deny = denyList(c);
        if ("allow".equals(which)) {
            if (add) { allow.add(n); deny.remove(n); } else allow.remove(n);
        } else {
            if (add) { deny.add(n); allow.remove(n); } else deny.remove(n);
        }
        prefs(c).edit().putStringSet(KEY_ALLOW, allow).putStringSet(KEY_DENY, deny).apply();
    }

    /** US/Canada numbers become 10 digits; others keep all their digits. Null if no digits. */
    static String normalize(String number) {
        if (number == null) return null;
        String d = number.replaceAll("[^0-9]", "");
        if (d.length() == 11 && d.startsWith("1")) d = d.substring(1);
        return d.isEmpty() ? null : d;
    }

    /** Returns the 3-digit area code of a US/Canada number, or null. */
    static String areaCode(String number) {
        String d = normalize(number);
        return d != null && d.length() == 10 ? d.substring(0, 3) : null;
    }

    static final class Lookup {
        boolean found;
        String name;
        String error;
    }

    static Lookup lookupContact(Context c, String number) {
        Lookup r = new Lookup();
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            r.error = "no Contacts permission";
            return r;
        }
        Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
        try (Cursor cur = c.getContentResolver().query(uri,
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                r.found = true;
                r.name = cur.getString(0);
            }
        } catch (Exception e) {
            r.error = "contacts lookup failed";
            DebugLog.e(c, "CONTACTS", "Lookup failed for " + number, e);
        }
        return r;
    }

    static final class Decision {
        boolean block;
        String reason;
        String contactName;
        String area;
        String state;
    }

    /**
     * The blocking rules, in order:
     * 1. Blocking switched off -> allow
     * 2. Hidden/private number -> block only if that option is on
     * 3. Saved contact -> allow (always)
     * 4. Always-allow list -> allow
     * 5. Block list -> block (no repeat pass-through)
     * 6. Blocked area code, or failed spoof check with that option on -> block,
     *    unless the same number called within the last 3 minutes and repeat pass-through is on
     */
    static Decision decide(Context c, String number, boolean hidden, boolean spoofFailed) {
        Decision d = new Decision();
        String norm = normalize(number);
        d.area = areaCode(number);
        d.state = d.area != null ? codeToState(c).get(d.area) : null;

        if (!enabled(c)) { d.reason = "Blocking switched off"; return d; }

        if (hidden || norm == null) {
            if (blockPrivate(c)) { d.block = true; d.reason = "Blocked: private/hidden number"; }
            else d.reason = "Hidden or private number (allowed)";
            return d;
        }

        Lookup contact = lookupContact(c, number);
        d.contactName = contact.name;
        if (contact.found) { d.reason = "Saved contact"; return d; }
        if (allowList(c).contains(norm)) { d.reason = "On your Always-allow list"; return d; }
        if (denyList(c).contains(norm)) { d.block = true; d.reason = "On your Block list"; return d; }

        boolean areaBlocked = d.area != null && blockedCodes(c).contains(d.area);
        boolean spoofBlock = spoofFailed && blockSpoofed(c);
        String wouldBlock = spoofBlock ? "failed carrier number check (likely spoofed)"
                : areaBlocked ? "area code " + d.area + (d.state != null ? " (" + d.state + ")" : "") : null;

        if (wouldBlock == null) {
            d.reason = d.area == null ? "Not a US/Canada number (allowed)"
                    : "Area code " + d.area + " not blocked"
                    + (spoofFailed ? " (failed number check; spoof blocking is off)" : "");
            return d;
        }
        if (contact.error != null) {
            d.reason = "Allowed: " + contact.error + " (would have blocked " + wouldBlock + ")";
            DebugLog.w(c, "CONTACTS", "Could not check contacts (" + contact.error + "); allowing " + number);
            return d;
        }
        if (repeatBypass(c)) {
            long last = CallStore.get(c).lastCallTime(norm);
            if (last > 0 && System.currentTimeMillis() - last <= REPEAT_WINDOW_MS) {
                d.reason = "Repeat call within 3 minutes (let through; would have blocked " + wouldBlock + ")";
                return d;
            }
        }
        d.block = true;
        d.reason = "Blocked " + wouldBlock;
        return d;
    }
}
