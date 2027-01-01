package io.github.swalker2600.scanner;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Who made a device, by the start of its address. The list is in the app: nobody is asked. */
final class Makers {
    private static Map<String, String> sMakers, sCompanies;

    private Makers() {}

    private static synchronized Map<String, String> makers() {
        return sMakers != null ? sMakers : (sMakers = read("/makers.txt", 80000));
    }

    /** The Bluetooth company with this number, or null. It says whose message format a device uses, not who made it. */
    static synchronized String company(String number) {
        if (sCompanies == null) sCompanies = read("/companies.txt", 5000);
        return sCompanies.get(number);
    }

    private static Map<String, String> read(String file, int size) {
        Map<String, String> m = new HashMap<>(size);
        try (InputStream in = Makers.class.getResourceAsStream(file);
                BufferedReader r = in == null ? null : new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; r != null && (l = r.readLine()) != null; ) {
                int i = l.indexOf('=');
                m.put(l.substring(0, i), l.substring(i + 1));
            }
        } catch (IOException e) {
            // then there are no names
        }
        return m;
    }

    private static String find(String hex) {
        for (int n : new int[] {9, 7, 6}) { // small companies share a prefix, so the longest one counts
            String s = makers().get(hex.substring(0, n));
            if (s != null) return s;
        }
        return null;
    }

    /** A random Bluetooth address says in its first 2 bits how it changes. That's only what the device claims. */
    static String random(String address) {
        return "random (" + new String[] {"changes", "paired", "unused type", "fixed"}[Integer.parseInt(address.substring(0, 2), 16) >> 6] + ")";
    }

    /** A Bluetooth address that the device calls a manufacturer's. Not all tell the truth. */
    static String bluetooth(String address) {
        String s = find(address.replace(":", "").toLowerCase());
        return s == null ? "no known manufacturer" : s;
    }

    /** Before version 15, Android doesn't say whether a Bluetooth address is random. */
    static String unknown(String address) {
        String s = find(address.replace(":", "").toLowerCase());
        return s == null ? "probably " + random(address) : "maybe " + s;
    }

    /** A Wi-Fi address */
    static String of(String address) {
        String hex = address.replace(":", "").toLowerCase();
        int first = Integer.parseInt(hex.substring(0, 2), 16);
        if ((first & 2) == 0) {
            String s = find(hex);
            return s == null ? "unknown manufacturer" : s;
        }
        // Not from a manufacturer. Routers often change only this bit of their own address for another network.
        String s = find(String.format("%02x", first & ~2) + hex.substring(2));
        return "made-up address" + (s == null ? ", no manufacturer" : ", maybe " + s);
    }
}
