package com.norman.block432;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

/** On-phone history of every call the screener saw. Keeps the newest 5,000. */
public final class CallStore extends SQLiteOpenHelper {
    private static final int KEEP = 5000;
    private static CallStore instance;

    public static synchronized CallStore get(Context c) {
        if (instance == null) instance = new CallStore(c.getApplicationContext());
        return instance;
    }

    private CallStore(Context c) { super(c, "calls.db", null, 1); }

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
                "presentation TEXT)");
        db.execSQL("CREATE INDEX calls_time ON calls(time)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) { }

    public static final class Entry {
        long time = System.currentTimeMillis();
        String number, area, state, reason, callerName, contactName, verification, presentation;
        boolean blocked;
    }

    public void add(Entry e) {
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
        SQLiteDatabase db = getWritableDatabase();
        db.insert("calls", null, v);
        db.execSQL("DELETE FROM calls WHERE id NOT IN (SELECT id FROM calls ORDER BY id DESC LIMIT " + KEEP + ")");
    }

    public JSONArray list(int limit) {
        JSONArray arr = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT time,number,area,state,blocked,reason,caller_name,contact_name,verification,presentation " +
                        "FROM calls ORDER BY id DESC LIMIT " + limit, null)) {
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

    public int countBlocked() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM calls WHERE blocked=1", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public void clear() { getWritableDatabase().delete("calls", null, null); }
}
