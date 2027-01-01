package io.github.swalker2600.scanner;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One line of "cmd wifi list-scan-results". Only calculations, no Android. */
record WifiLine(String address, int mhz, int level, double age, String name, String flags) {
    // The name is padded to 32 characters and can hold anything, also spaces and brackets
    private static final Pattern LINE = Pattern.compile(
            "^ *((?:[0-9a-f]{2}:){5}[0-9a-f]{2}) +(\\d+) +(-?\\d+)(?:\\([^)]*\\))? +(\\S+)    (.{32,}?)  (\\[.*|)$");

    static WifiLine parse(String line) {
        Matcher m = LINE.matcher(line);
        if (!m.matches()) return null;
        double age;
        try {
            age = Double.parseDouble(m.group(4));
        } catch (NumberFormatException e) {
            age = 1e9; // ">1000.0" or "___?___"
        }
        return new WifiLine(m.group(1), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), age, m.group(5).trim(),
                m.group(6));
    }
}
