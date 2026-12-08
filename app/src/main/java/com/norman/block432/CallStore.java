package com.norman.block432;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * On-phone history of every call the screener saw. Keeps the newest 5,000.
 * Lives in app storage, which Android keeps across app updates.
 * Version 2 adds a normalized-number column (upgrade keeps all existing rows).
 */
public final class CallStore extends SQLiteOpenHelper {
    static final int KEEP = 5000;
    private static CallStore instance;
    private final Context ctx;

    public static synchronized CallStore get(Context c) {
        if (instance == null) instance = new CallStore(c.getApplicationContext());
        return instance;
    }

    private CallStore(Context c) {
        super(c, "calls.db", null, 2);
        ctx = c;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE calls (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "time INTEGER NOT NULL," +
                "number TEXT," +
                "area TEXT," +
                "state TEXT," +
                "blocked INTEGER NOT NULL," +
                "reason TEXT," +
                "caller_name TEXT," +
                "contact_name TEXT," +
                "verification TEXT," +
                "presentation TEXT," +
                "norm TEXT)");
        db.execSQL("CREATE INDEX calls_time ON calls(time)");
        db.execSQL("CREATE INDEX calls_norm ON calls(norm)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) {
            db.execSQL("ALTER TABLE calls ADD COLUMN norm TEXT");
            try (Cursor c = db.rawQuery("SELECT id, number FROM calls", null)) {
                while (c.moveToNext()) {
                    ContentValues v = new ContentValues();
                    v.put("norm", Rules.normalize(c.getString(1)));
                    db.update("calls", v, "id=?", new String[]{String.valueOf(c.getLong(0))});
                }
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS calls_norm ON calls(norm)");
            DebugLog.i(ctx, "STORE", "Upgraded call history database to v2 (all rows kept)");
        }
    }

    public static final class Entry {
        long time = System.currentTimeMillis();
        String number, area, state, reason, callerName, contactName, verification, presentation;
        boolean blocked;
    }

    private static ContentValues values(Entry e) {
        ContentValues v = new ContentValues();
        v.put("time", e.time);
        v.put("number", e.number);
        v.put("area", e.area);
        v.put("state", e.state);
        v.put("blocked", e.blocked ? 1 : 0);
        v.put("reason", e.reason);
        v.put("caller_name", e.callerName);
        v.put("contact_name", e.contactName);
        v.put("verification", e.verification);
        v.put("presentation", e.presentation);
        v.put("norm", Rules.normalize(e.number));
        return v;
    }

    public void add(Entry e) {
        SQLiteDatabase db = getWritableDatabase();
        db.insert("calls", null, values(e));
        trim(db);
    }

    private static void trim(SQLiteDatabase db) {
        db.execSQL("DELETE FROM calls WHERE id NOT IN (SELECT id FROM calls ORDER BY time DESC, id DESC LIMIT " + KEEP + ")");
    }

    /** Time of the most recent call from this number, or 0. */
    public long lastCallTime(String norm) {
        if (norm == null) return 0;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT MAX(time) FROM calls WHERE norm=?", new String[]{norm})) {
            return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public JSONArray list(int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT time,number,area,state,blocked,reason,caller_name,contact_name,verification,presentation " +
                        "FROM calls ORDER BY time DESC, id DESC LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("time", c.getLong(0));
                o.put("number", c.getString(1));
                o.put("area", c.getString(2));
                o.put("state", c.getString(3));
                o.put("blocked", c.getInt(4) == 1);
                o.put("reason", c.getString(5));
                o.put("callerName", c.getString(6));
                o.put("contactName", c.getString(7));
                o.put("verification", c.getString(8));
                o.put("presentation", c.getString(9));
                arr.put(o);
            }
        } catch (Exception ignored) { }
        return arr;
    }

    /** Counts calls since a time. [0]=blocked, [1]=allowed. */
    public int[] countSince(long since) {
        int[] r = new int[2];
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT blocked, COUNT(*) FROM calls WHERE time>=? GROUP BY blocked", new String[]{String.valueOf(since)})) {
            while (c.moveToNext()) r[c.getInt(0) == 1 ? 0 : 1] = c.getInt(1);
        }
        return r;
    }

    /** Top blocked area codes since a time, as "713 (TX) ×4". */
    public String topBlockedAreas(long since, int max) {
        StringBuilder sb = new StringBuilder();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT area, state, COUNT(*) n FROM calls WHERE blocked=1 AND time>=? AND area IS NOT NULL " +
                        "GROUP BY area ORDER BY n DESC LIMIT " + max, new String[]{String.valueOf(since)})) {
            while (c.moveToNext()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(c.getString(0));
                if (c.getString(1) != null) sb.append(" (").append(c.getString(1)).append(')');
                sb.append(" ×").append(c.getInt(2));
            }
        }
        return sb.toString();
    }

    /** Merge entries from a backup; skips ones already present (same time + number). Returns how many were added. */
    public int importEntries(JSONArray arr) {
        int added = 0;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Entry e = new Entry();
                e.time = o.optLong("time");
                e.number = str(o, "number");
                e.area = str(o, "area");
                e.state = str(o, "state");
                e.blocked = o.optBoolean("blocked");
                e.reason = str(o, "reason");
                e.callerName = str(o, "callerName");
                e.contactName = str(o, "contactName");
                e.verification = str(o, "verification");
                e.presentation = str(o, "presentation");
                String norm = Rules.normalize(e.number);
                try (Cursor c = db.rawQuery("SELECT 1 FROM calls WHERE time=? AND IFNULL(norm,'')=? LIMIT 1",
                        new String[]{String.valueOf(e.time), norm == null ? "" : norm})) {
                    if (c.moveToFirst()) continue;
                }
                db.insert("calls", null, values(e));
                added++;
            }
            trim(db);
            db.setTransactionSuccessful();
        } catch (Exception ex) {
            DebugLog.e(ctx, "STORE", "Import failed part-way", ex);
        } finally {
            db.endTransaction();
        }
        return added;
    }

    private static String str(JSONObject o, String k) {
        return o.isNull(k) ? null : o.optString(k, null);
    }

    public void clear() { getWritableDatabase().delete("calls", null, null); }
}
