package io.github.swalker2600.scanner;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Turns downloaded lists (OpenCelliD's or Mozilla's export, .csv or .csv.gz) into the file that Towers reads, like towers.py. No Android. */
final class TowerImport {
    private static final List<String> KINDS = List.of("GSM", "UMTS", "LTE", "NR");

    private long[] mKeys = new long[1 << 18], mPlaces = new long[1 << 18];
    private int[] mMore = new int[1 << 18]; // reach in meters, and the number of reports
    private int mCount;
    private final Set<Integer> mCountries = new HashSet<>();

    private void add(long key, int lat, int lon, int reach, int reports) {
        if (mCount == mKeys.length) {
            int n = mCount + mCount / 2;
            mKeys = Arrays.copyOf(mKeys, n);
            mPlaces = Arrays.copyOf(mPlaces, n);
            mMore = Arrays.copyOf(mMore, n);
        }
        mKeys[mCount] = key;
        mPlaces[mCount] = (long) lat << 32 | lon & 0xffffffffL;
        mMore[mCount++] = reach << 16 | reports;
    }

    /** @return how many antennas were in it */
    int read(InputStream file) throws IOException {
        int before = mCount;
        BufferedInputStream b = new BufferedInputStream(file, 1 << 16);
        b.mark(2);
        boolean packed = b.read() == 0x1f && b.read() == 0x8b; // browsers sometimes unpack it
        b.reset();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(packed ? new GZIPInputStream(b, 1 << 16) : b, StandardCharsets.UTF_8), 1 << 16)) {
            for (String l; (l = r.readLine()) != null; ) line(l.split(",", 11));
        }
        return mCount - before;
    }

    private void line(String[] c) { // radio,mcc,net,area,cell,unit,lon,lat,range,samples,...
        if (c.length < 10) return;
        int kind = KINDS.indexOf(c[0].equals("WCDMA") ? "UMTS" : c[0]);
        if (kind < 0) return;
        try {
            int mcc = Integer.parseInt(c[1]), mnc = Integer.parseInt(c[2]);
            long cell = Long.parseLong(c[4]);
            double lon = Double.parseDouble(c[6]), lat = Double.parseDouble(c[7]);
            if (mcc < 200 || mcc > 799 || mnc < 0 || mnc > 999 || cell <= 0 || cell >= 1L << 36 || !(Math.abs(lat) <= 90) || !(Math.abs(lon) <= 180)) return;
            if (kind == 0) cell = Towers.area(Long.parseLong(c[3]), cell);
            add((long) kind << 56 | (mcc * 1000L + mnc) << 36 | cell, (int) Math.rint(lat * 1e6), (int) Math.rint(lon * 1e6), number(c[8]), number(c[9]));
            mCountries.add(mcc);
        } catch (NumberFormatException e) {
            // the heading, or a broken line
        }
    }

    private static int number(String s) {
        return s.isEmpty() ? 0 : (int) Math.max(0, Math.min(65535, Double.parseDouble(s)));
    }

    /** Writes everything that was read, and keeps the other countries of the old list. Of antennas that are in it twice, the one with more reports counts. */
    void write(File out, Towers old) throws IOException {
        for (int i = 0; old != null && i < old.count; i++) {
            if (!mCountries.contains((int) ((old.key(i) >> 36 & 0xfffff) / 1000))) {
                Towers.Place p = old.place(i, false);
                add(old.key(i), (int) Math.rint(p.latitude() * 1e6), (int) Math.rint(p.longitude() * 1e6), p.reach(), p.reports());
            }
        }
        long[] keys = Arrays.copyOf(mKeys, mCount);
        Arrays.sort(keys);
        int n = 0;
        for (int i = 0; i < keys.length; i++) if (i == 0 || keys[i] != keys[i - 1]) keys[n++] = keys[i];
        int[] best = new int[n];
        Arrays.fill(best, -1);
        for (int i = 0; i < mCount; i++) {
            int at = Arrays.binarySearch(keys, 0, n, mKeys[i]);
            if (best[at] < 0 || (mMore[i] & 0xffff) > (mMore[best[at]] & 0xffff)) best[at] = i;
        }
        File part = new File(out.getPath() + ".part");
        try (DataOutputStream d = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(part), 1 << 16))) {
            d.writeLong(Towers.MAGIC);
            for (int i = 0; i < n; i++) {
                d.writeLong(keys[i]);
                d.writeLong(mPlaces[best[i]]);
                d.writeInt(mMore[best[i]]);
            }
        }
        if (!part.renameTo(out)) {
            part.delete();
            throw new IOException("The list couldn't be saved");
        }
    }
}
