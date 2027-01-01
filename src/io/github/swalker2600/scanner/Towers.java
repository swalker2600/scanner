package io.github.swalker2600.scanner;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The public list of cell towers, made by TowerImport or towers.py. Only a file on the phone: nobody is asked. */
final class Towers {
    record Place(double latitude, double longitude, int reach, int reports, boolean sameTower) {
        String text() {
            return String.format(Locale.US, "%.4f, %.4f (within %s, %d report%s)%s", latitude, longitude, distance(reach), reports,
                    reports == 1 ? "" : "s", sameTower ? "\nFrom another antenna of this tower" : "");
        }

        double metersTo(Place p) {
            double a = Math.toRadians(latitude), b = Math.toRadians(p.latitude);
            double h = Math.pow(Math.sin((b - a) / 2), 2)
                    + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(Math.toRadians(p.longitude - longitude) / 2), 2);
            return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(h)));
        }
    }

    static final long MAGIC = 0x544f574552533200L; // "TOWERS2"
    private static final int HEAD = 8, SIZE = 20;
    private final MappedByteBuffer mData;
    final int count;

    private Towers(MappedByteBuffer data) {
        mData = data;
        count = (data.capacity() - HEAD) / SIZE;
    }

    /** @return null if there's no such file */
    static Towers open(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            MappedByteBuffer b = r.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, r.length());
            return b.capacity() > HEAD && b.getLong(0) == MAGIC ? new Towers(b) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** @param network such as 310-260 */
    Place find(String kind, String network, long area, long cell) {
        int k = List.of("2G", "3G", "LTE", "5G").indexOf(kind);
        String[] n = network.split("-");
        if (k < 0 || n.length != 2) return null;
        long base = (long) k << 56 | (Long.parseLong(n[0]) * 1000 + Long.parseLong(n[1])) << 36;
        if (kind.equals("2G")) cell = area(area, cell);
        int i = search(base | cell);
        if (i >= 0) return place(i, false);
        if (!kind.equals("LTE")) return null;
        // The last 8 bits of an LTE number are the antenna, the rest is the tower
        long first = base | cell & ~0xffL;
        i = search(first);
        if (i < 0) i = -i - 1;
        return i < count && key(i) <= (first | 0xff) ? place(i, true) : null;
    }

    /** The old 2G numbers are only unique within their area. */
    static long area(long area, long cell) {
        return (area & 0xffff) << 16 | cell & 0xffff;
    }

    /** The country codes in the list */
    List<Integer> countries() {
        List<Integer> all = new ArrayList<>();
        for (int c = 200; c < 800; c++) if (has(c + "-0")) all.add(c);
        return all;
    }

    /** Whether the list has any towers of this country code. The USA has several, each with its own list. */
    boolean has(String network) {
        int country = Integer.parseInt(network.split("-")[0]);
        for (long kind = 0; kind < 4; kind++) {
            int i = search(kind << 56 | country * 1000L << 36);
            if (i < 0) i = -i - 1;
            if (i < count && key(i) < (kind << 56 | (country + 1) * 1000L << 36)) return true;
        }
        return false;
    }

    long key(int i) {
        return mData.getLong(HEAD + i * SIZE);
    }

    Place place(int i, boolean sameTower) {
        int at = HEAD + i * SIZE + 8;
        return new Place(mData.getInt(at) / 1e6, mData.getInt(at + 4) / 1e6, mData.getShort(at + 8) & 0xffff,
                mData.getShort(at + 10) & 0xffff, sameTower);
    }

    private int search(long key) {
        int low = 0, high = count - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            long k = key(mid);
            if (k == key) return mid;
            if (k < key) low = mid + 1; else high = mid - 1;
        }
        return -low - 1;
    }

    static String distance(double meters) {
        if (!List.of("US", "GB", "LR").contains(Locale.getDefault().getCountry())) {
            return meters < 1000 ? Math.round(meters) + " m" : String.format(Locale.US, "%.1f km", meters / 1000);
        }
        return meters < 160 ? Math.round(meters * 3.28084) + " ft" : String.format(Locale.US, "%.1f mi", meters / 1609.344);
    }
}
