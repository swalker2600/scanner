package io.github.swalker2600.scanner;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Everything that was found, each thing once. No times and no places: see README.md. */
final class Store extends SQLiteOpenHelper {
    private static final long NOW_MS = 20000;
    private static Store sStore;
    /** How long a network counts as around: longer without root, as Android then only looks every 30 seconds. */
    volatile long mWifiNowMs = NOW_MS;
    // The signal at the last look, with its time. Only in memory.
    private final Map<String, long[]> mNow = new HashMap<>();

    static synchronized Store get(Context c) {
        if (sStore == null) sStore = new Store(c.getApplicationContext());
        return sStore;
    }

    private Store(Context c) {
        super(c, "found.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE wifi (address TEXT PRIMARY KEY, name TEXT, mhz INT, flags TEXT, best INT, worst INT, seen INT)");
        db.execSQL("CREATE TABLE bluetooth (address TEXT PRIMARY KEY, name TEXT, kind TEXT, company TEXT, services TEXT, "
                + "best INT, worst INT, seen INT)");
        db.execSQL("CREATE TABLE cell (id TEXT PRIMARY KEY, kind TEXT, network TEXT, area INT, cell INT, code INT, channel INT, "
                + "best INT, worst INT, seen INT)");
        // How many were around at the same time
        db.execSQL("CREATE TABLE together (kind TEXT, how_many INT, times INT, PRIMARY KEY (kind, how_many))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {}

    /** Until version 1.7 "not known" was kept as if it were a number. */
    @Override
    public void onOpen(SQLiteDatabase db) {
        if (db.isReadOnly()) return;
        db.execSQL("UPDATE OR REPLACE cell SET id = kind || ' ' || network || ' code ' || code || ' channel ' || channel, area = NULL, cell = NULL WHERE cell = 0");
        db.execSQL("UPDATE cell SET best = NULL, worst = NULL WHERE best = " + Names.UNKNOWN + " OR worst = " + Names.UNKNOWN);
    }

    /** @param v the columns that describe it, with its key. An empty name doesn't replace a known one. */
    synchronized void found(String table, String key, ContentValues v, int level) {
        SQLiteDatabase db = getWritableDatabase();
        String[] id = {v.getAsString(key)};
        mNow.put(table + " " + id[0], new long[] {level, SystemClock.elapsedRealtime()});
        try (Cursor c = db.query(table, new String[] {"best", "worst", "seen"}, key + "=?", id, null, null, null)) {
            boolean known = c.moveToFirst();
            if (level != Names.UNKNOWN) {
                boolean measured = known && !c.isNull(0);
                v.put("best", measured ? Math.max(level, c.getInt(0)) : level);
                v.put("worst", measured ? Math.min(level, c.getInt(1)) : level);
            }
            v.put("seen", known ? c.getInt(2) + 1 : 1);
            if (known) {
                for (String k : new String[] {"name", "company", "services"}) {
                    String s = v.getAsString(k);
                    if (s == null || s.isEmpty()) v.remove(k);
                }
                db.update(table, v, key + "=?", id);
            } else {
                db.insert(table, null, v);
            }
        }
    }

    synchronized void together(String kind, int howMany) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("INSERT OR IGNORE INTO together VALUES (?, ?, 0)", new Object[] {kind, howMany});
        db.execSQL("UPDATE together SET times = times + 1 WHERE kind = ? AND how_many = ?", new Object[] {kind, howMany});
    }

    synchronized int count(String table) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM " + table, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** What is around now, and below it the others, each with the newest first. Shows all that are around now, even if that's more than max. */
    synchronized List<Row> list(String table, int max, Towers towers) {
        String key = table.equals("cell") ? "id" : "address";
        List<String> now = new ArrayList<>();
        for (String k : mNow.keySet()) {
            if (k.startsWith(table + " ") && heard(k)) now.add(k.substring(table.length() + 1));
        }
        String these = key + " IN (" + String.join(",", Collections.nCopies(now.size(), "?")) + ")";
        String[] ids = now.toArray(new String[0]);
        List<Row> out = new ArrayList<>();
        if (!now.isEmpty()) read(out, table, these, ids, 20000, towers, false);
        if (out.size() < max) read(out, table, now.isEmpty() ? "1" : "NOT " + these, ids, max - out.size(), towers, true);
        return out;
    }

    private boolean heard(String key) {
        long[] now = mNow.get(key);
        return now != null && SystemClock.elapsedRealtime() - now[1] <= (key.startsWith("wifi ") ? mWifiNowMs : NOW_MS);
    }

    private void read(List<Row> out, String table, String which, String[] ids, int max, Towers towers, boolean old) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM " + table + " WHERE " + which + " ORDER BY rowid DESC LIMIT " + max, ids)) {
            while (c.moveToNext()) {
                String title, detail;
                switch (table) {
                    case "wifi":
                        title = text(c, "name").isEmpty() ? "(hidden name)" : text(c, "name");
                        int mhz = c.getInt(c.getColumnIndexOrThrow("mhz"));
                        detail = text(c, "address") + ":" + Makers.of(text(c, "address")) + "\n" + Names.wifi(mhz) + ", "
                                + (text(c, "flags").matches(".*(PSK|SAE|EAP|WEP|OWE).*") ? "locked" : "open");
                        break;
                    case "bluetooth":
                        title = text(c, "name").isEmpty() ? "(no name)" : text(c, "name");
                        detail = text(c, "address") + ":" + (text(c, "kind").equals("le unknown") ? Makers.unknown(text(c, "address")) : text(c, "kind").equals("le random") ? Makers.random(text(c, "address")) : Makers.bluetooth(text(c, "address"))) + "\n" + Names.device(text(c, "kind"))
                                + (text(c, "company").isEmpty() ? "" : "\nProtocol: " + Names.company(text(c, "company")));
                        break;
                    default:
                        title = text(c, "kind") + (text(c, "network").isEmpty() ? "" : ", " + Names.carrier(text(c, "network")));
                        detail = (text(c, "cell").isEmpty() ? "Gave no number" : "Number " + text(c, "cell") + ":" + Names.antenna(text(c, "kind"), Long.parseLong(text(c, "cell"))) + "\nArea "
                                + text(c, "area") + where(towers, c)) + "\nCode " + text(c, "code") + ", channel " + Names.channel(text(c, "kind"), Integer.parseInt(text(c, "channel")));
                }
                String best = text(c, "best");
                out.add(new Row(title, detail, (old ? "not heard now" : "now " + Names.signal(table, (int) mNow.get(table + " " + text(c, table.equals("cell") ? "id" : "address"))[0]))
                        + (best.isEmpty() ? "" : "\nbest " + best + " dBm") + "\n" + text(c, "seen") + "x", null, old));
            }
        }
    }

    private static String where(Towers towers, Cursor c) {
        if (towers == null || text(c, "network").isEmpty()) return "";
        if (!towers.has(text(c, "network"))) return "\nNo public list for country code " + text(c, "network").split("-")[0];
        Towers.Place p = towers.find(text(c, "kind"), text(c, "network"), Long.parseLong(text(c, "area")), Long.parseLong(text(c, "cell")));
        return "\n" + (p == null ? "NOT in the public list" : p.text());
    }

    private static String text(Cursor c, String column) {
        String s = c.getString(c.getColumnIndexOrThrow(column));
        return s == null ? "" : s;
    }

    synchronized void clear() {
        for (String t : new String[] {"wifi", "bluetooth", "cell", "together"}) getWritableDatabase().delete(t, null, null);
        mNow.clear();
        getWritableDatabase().execSQL("VACUUM");
    }
}
