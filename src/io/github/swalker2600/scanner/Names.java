package io.github.swalker2600.scanner;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Words for the numbers that phones, networks and devices use. Only calculations, no Android. */
final class Names {
    private static final Map<String, String> CARRIERS = map(NameLists.CARRIERS);
    private static final String[] DEVICES = {"", "computer", "phone", "network device", "audio or video", "keyboard, mouse or controller",
            "printer, scanner or camera", "wearable", "toy", "health device"};

    private Names() {}

    private static Map<String, String> map(String lines) {
        Map<String, String> m = new HashMap<>();
        for (String l : lines.split("\n")) {
            int i = l.indexOf('=');
            m.put(l.substring(0, i), l.substring(i + 1));
        }
        return m;
    }

    /** @param network such as 310-260 */
    static String carrier(String network) {
        int i = network.indexOf('-');
        if (i < 0) return network;
        int country = Integer.parseInt(network.substring(0, i));
        String c = country >= 310 && country <= 316 ? ":US" : country == 302 ? ":Canada" : country == 334 ? ":Mexico" : "";
        String name = CARRIERS.get(network);
        return country + c + " " + network.substring(i + 1) + (name == null ? "" : ":" + name);
    }

    /** Android's number for "not known" */
    static final int UNKNOWN = Integer.MAX_VALUE;

    static String channel(String kind, int channel) {
        if (channel < 0 || channel == UNKNOWN) return "unknown";
        if (kind.equals("LTE")) {
            for (String l : NameLists.LTE.split("\n")) {
                String[] b = l.split(",");
                int first = Integer.parseInt(b[2]);
                if (channel >= first && channel <= Integer.parseInt(b[3])) {
                    return channel + ":" + mhz(Integer.parseInt(b[1]) + 100L * (channel - first)) + ", band " + b[0];
                }
            }
        } else if (kind.equals("5G") && channel > 0 && channel <= 3279165) {
            return channel + ":" + mhz(channel < 600000 ? 5L * channel : channel < 2016667 ? 3000000 + 15L * (channel - 600000)
                    : 24250080 + 60L * (channel - 2016667));
        }
        return "" + channel;
    }

    private static String mhz(long khz) {
        return (khz % 1000 == 0 ? "" + khz / 1000 : String.format(Locale.US, "%.1f", khz / 1000.0)) + " MHz";
    }

    /** The number of an LTE antenna holds two: the tower, and in the last 8 bits the antenna. */
    static String antenna(String kind, long cell) {
        return kind.equals("LTE") ? "tower " + (cell >> 8) + ", antenna " + (cell & 255) : "antenna " + cell;
    }

    static String wifi(int mhz) {
        String band = mhz < 3000 ? "2.4 GHz" : mhz < 5925 ? "5 GHz" : "6 GHz";
        int channel = mhz == 2484 ? 14 : mhz < 3000 ? (mhz - 2407) / 5 : mhz < 5925 ? (mhz - 5000) / 5 : (mhz - 5950) / 5;
        return mhz + " MHz:" + band + " channel " + channel;
    }

    static String company(String codes) {
        StringBuilder s = new StringBuilder();
        for (String c : codes.split(" ")) {
            if (!c.isEmpty()) s.append(s.length() > 0 ? ", " : "").append(c).append(":").append(Makers.company(c) == null ? "not an assigned number" : Makers.company(c));
        }
        return s.toString();
    }

    /** @param kind "le", or "classic 0404" */
    static String device(String kind) {
        if (kind.startsWith("le")) return "low energy";
        int i = kind.indexOf(' ');
        if (i < 0) return kind;
        int major = Integer.parseInt(kind.substring(i + 1), 16) >> 8 & 31;
        return kind + (major > 0 && major < DEVICES.length ? ":" + DEVICES[major] : "");
    }

    static String signal(String table, int dbm) {
        if (dbm == UNKNOWN) return "no signal given";
        int[] steps = table.equals("cell") ? new int[] {-85, -100, -112} : new int[] {-55, -67, -78};
        return dbm + " dBm\n" + (dbm >= steps[0] ? "strong" : dbm >= steps[1] ? "good" : dbm >= steps[2] ? "weak" : "very weak");
    }
}
