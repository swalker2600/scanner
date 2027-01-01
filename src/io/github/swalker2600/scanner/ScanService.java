package io.github.swalker2600.scanner;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.LocationManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.telephony.CellInfo;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Looks around until it's stopped, and stores what it finds. */
@SuppressLint("MissingPermission")
public class ScanService extends Service {
    private static final String TAG = "Scanner";
    private static final long EVERY_MS = 8000;
    /** Android lets an app start 4 Wi-Fi scans in 2 minutes, unless that's switched off in the developer options. */
    private static final long WIFI_LIMITED_MS = 31000;
    // Android's shell may scan as often as it likes, and with Location off. Ends when its input closes.
    private static final String WIFI = "while :; do su 2000 -c 'cmd wifi start-scan' >/dev/null; sleep 4; "
            + "cmd wifi list-scan-results; echo END; done & read x; kill $!";

    private static final String NO_ROOT =
            "No root. Allow Scanner in your root app (in Magisk: Superuser, plus button), or switch off \"Use root\". Then start again.";
    private static final String NO_LOCATION = "Needs the permission for the precise location: Android counts these as location data. "
            + "Stop and start to be asked again, or allow it in Android's settings.";
    private static final String LOCATION_OFF = "Switch on Location: without it, Android gives apps none of these.";

    static final List<String[]> sChanges = new ArrayList<>(); // newest first: title, details, time
    private static Towers sTowers;
    // Static like the list: Stop and Start isn't a change of tower
    private static String sConnected;
    private static Towers.Place sPlace;

    static volatile boolean sRunning;
    static volatile String sWifi = "", sBluetooth = "", sCell = "";

    private HandlerThread mThread;
    private Handler mHandler;
    private Store mStore;
    private final List<Process> mRoot = new ArrayList<>();
    private BluetoothLeScanner mLe;
    private final Set<String> mNearby = new HashSet<>(); // Bluetooth addresses since the last look

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (mThread != null) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("scan", "Scanning", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ScanService.class).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "scan").setSmallIcon(android.R.drawable.ic_menu_search)
                .setContentTitle("Scanning").setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build(),
                // Without this type, Android gives no networks and towers while another app is in front
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE | (!useRoot(this) && preciseLocation() ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0));
        mStore = Store.get(this);
        sRunning = true;
        sWifi = sBluetooth = sCell = "Starting";
        mThread = new HandlerThread("scan");
        mThread.start();
        mHandler = new Handler(mThread.getLooper());
        mStore.mWifiNowMs = useRoot(this) ? 20000 : 45000;
        if (useRoot(this)) {
            new Thread(this::wifi, "wifi").start();
            new Thread(this::cells, "cells").start();
        } else {
            registerReceiver(mWifiDone, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), null, mHandler, Context.RECEIVER_EXPORTED);
            mHandler.post(this::wifiWithoutRoot);
            mHandler.post(this::cellsWithoutRoot);
        }
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        registerReceiver(mFound, f, null, mHandler, Context.RECEIVER_EXPORTED);
        mHandler.post(this::look);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        if (mThread != null) {
            unregisterReceiver(mFound);
            try {
                unregisterReceiver(mWifiDone);
            } catch (IllegalArgumentException e) {
                // only used without root
            }
            mHandler.removeCallbacksAndMessages(null);
            stopBluetooth();
            mThread.quitSafely();
        }
        synchronized (mRoot) {
            for (Process p : mRoot) close(p);
        }
        super.onDestroy();
    }

    private static void close(Process p) {
        try {
            p.getOutputStream().close(); // the root shell waits for this
        } catch (IOException e) {
            Log.w(TAG, "close", e);
        }
    }

    /** Whether to use root: what was chosen in the app, or else whether this phone has it. */
    static boolean useRoot(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", 0);
        return p.contains("root") ? p.getBoolean("root", false) : hasRoot();
    }

    static boolean hasRoot() {
        for (String d : System.getenv().getOrDefault("PATH", "/system/bin").split(":")) {
            if (new File(d, "su").exists()) return true;
        }
        return false;
    }

    private boolean preciseLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** What is missing for Wi-Fi and towers without root, or null. */
    private String missing() {
        return !preciseLocation() ? NO_LOCATION : !getSystemService(LocationManager.class).isLocationEnabled() ? LOCATION_OFF : null;
    }

    private void wifiWithoutRoot() {
        WifiManager m = getSystemService(WifiManager.class);
        boolean limited = true;
        try {
            limited = m.isScanThrottleEnabled();
            String missing = missing();
            if (missing != null) sWifi = missing;
            else if (!m.isWifiEnabled() && !m.isScanAlwaysAvailable()) sWifi = "Wi-Fi is off. Turn it on if you want these, too.";
            else if (!m.startScan()) Log.i(TAG, "Android refused this Wi-Fi scan"); // too many, also by other apps
        } catch (RuntimeException e) {
            sWifi = "Doesn't work: " + e.getMessage();
            Log.w(TAG, "wifi", e);
        }
        mHandler.postDelayed(this::wifiWithoutRoot, limited ? WIFI_LIMITED_MS : EVERY_MS);
    }

    private final BroadcastReceiver mWifiDone = new BroadcastReceiver() {
        private final Map<String, Long> mLast = new HashMap<>(); // when each network was heard

        @Override
        public void onReceive(Context c, Intent i) {
            if (!i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) || missing() != null) return;
            int now = 0;
            for (android.net.wifi.ScanResult r : getSystemService(WifiManager.class).getScanResults()) {
                if (r.BSSID == null || SystemClock.elapsedRealtime() - r.timestamp / 1000 > 12000) continue; // from an earlier look
                now++;
                Long before = mLast.put(r.BSSID, r.timestamp);
                if (before != null && before == r.timestamp) continue;
                wifiFound(r.BSSID, r.SSID == null ? "" : r.SSID, r.frequency, r.capabilities, r.level);
            }
            mStore.together("wifi", now);
            sWifi = now + " around now" + (getSystemService(WifiManager.class).isScanThrottleEnabled()
                    ? ". Android allows a look every 30 seconds. To look more often, switch off \"Wi-Fi scan throttling\" in the developer options." : "");
        }
    };

    private void wifiFound(String address, String name, int mhz, String flags, int level) {
        ContentValues v = new ContentValues();
        v.put("address", address);
        v.put("name", name);
        v.put("mhz", mhz);
        v.put("flags", flags);
        mStore.found("wifi", "address", v, level);
    }

    private void cellsWithoutRoot() {
        String missing = missing();
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS)) {
            sCell = "This device has no modem";
            return;
        }
        if (missing != null) {
            sCell = missing;
        } else {
            try {
                getSystemService(TelephonyManager.class).requestCellInfoUpdate(mHandler::post, new TelephonyManager.CellInfoCallback() {
                    @Override
                    public void onCellInfo(List<CellInfo> cells) {
                        if (!sRunning) return;
                        List<String> lines = Cells.lines(cells);
                        for (String l : lines) cellLine(l.split(" "));
                        mStore.together("cell", lines.size());
                        sCell = lines.size() + " around now";
                    }

                    @Override
                    public void onError(int code, Throwable e) {
                        sCell = "The modem didn't answer (error " + code + ")";
                    }
                });
            } catch (RuntimeException e) {
                sCell = "Doesn't work: " + e.getMessage();
                Log.w(TAG, "cells", e);
            }
        }
        mHandler.postDelayed(this::cellsWithoutRoot, EVERY_MS);
    }

    private void wifi() {
        try {
            Process p = root("su", "-c", WIFI);
            int now = 0;
            String other = "";
            Map<String, Double> last = new HashMap<>(); // when each network was heard
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) {
                    WifiLine w = WifiLine.parse(line);
                    if (w != null) {
                        if (w.age() > 12) continue; // from an earlier look
                        now++;
                        // The list can still be the one from the last look: a full scan takes up to 8 seconds
                        double heard = SystemClock.elapsedRealtime() / 1000.0 - w.age();
                        Double before = last.put(w.address(), heard);
                        if (before != null && Math.abs(heard - before) < 0.7) continue;
                        wifiFound(w.address(), w.name(), w.mhz(), w.flags(), w.level());
                    } else if (line.equals("END")) {
                        mStore.together("wifi", now);
                        sWifi = now + " around now";
                        now = 0;
                    } else if (!line.isBlank() && other.isEmpty()) {
                        other = line;
                    }
                }
            }
            p.waitFor();
            if (sRunning) sWifi = NO_ROOT;
            if (sRunning) Log.w(TAG, "su ended: " + other);
        } catch (IOException | InterruptedException e) {
            if (sRunning) sWifi = "This phone has no root. Switch off \"Use root\" and start again.";
            Log.w(TAG, "wifi", e);
        }
    }

    private void look() {
        try {
            bluetooth();
        } catch (RuntimeException e) {
            sBluetooth = "Doesn't work: " + e.getMessage();
            Log.w(TAG, "bluetooth", e);
        }
        mHandler.postDelayed(this::look, EVERY_MS);
    }

    private void bluetooth() {
        BluetoothAdapter a = getSystemService(BluetoothManager.class).getAdapter();
        if (a == null || !a.isEnabled()) {
            mLe = null;
            sBluetooth = "Bluetooth is off. Turn it on if you want these, too.";
            return;
        }
        if (mLe == null) {
            mLe = a.getBluetoothLeScanner();
            if (mLe == null) return;
            mLe.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setLegacy(false)
                    .build(), mLeFound);
            sBluetooth = "Started";
        } else {
            mStore.together("bluetooth", mNearby.size());
            sBluetooth = mNearby.size() + " around now";
        }
        mNearby.clear();
        if (!a.isDiscovering()) a.startDiscovery(); // the older kind of Bluetooth, such as cars and speakers
    }

    @TargetApi(35)
    private static boolean random(BluetoothDevice d) {
        return d.getAddressType() == BluetoothDevice.ADDRESS_TYPE_RANDOM;
    }

    private void stopBluetooth() {
        try {
            BluetoothAdapter a = getSystemService(BluetoothManager.class).getAdapter();
            if (a == null || !a.isEnabled()) return;
            if (mLe != null) mLe.stopScan(mLeFound);
            a.cancelDiscovery();
        } catch (RuntimeException e) {
            Log.w(TAG, "stop", e);
        }
    }

    private final ScanCallback mLeFound = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            mHandler.post(() -> {
                ScanRecord s = r.getScanRecord();
                StringBuilder company = new StringBuilder();
                for (int i = 0; s != null && s.getManufacturerSpecificData() != null
                        && i < s.getManufacturerSpecificData().size(); i++) {
                    company.append(company.length() > 0 ? " " : "")
                            .append(String.format("%04x", s.getManufacturerSpecificData().keyAt(i)));
                }
                device(r.getDevice().getAddress(), s == null ? "" : s.getDeviceName(), Build.VERSION.SDK_INT < 35 ? "le unknown" : random(r.getDevice()) ? "le random" : "le", company.toString(),
                        s == null || s.getServiceUuids() == null ? "" : s.getServiceUuids().toString(), r.getRssi());
            });
        }

        @Override
        public void onScanFailed(int code) {
            sBluetooth = "The scan failed (error " + code + ")";
        }
    };

    private final BroadcastReceiver mFound = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (d == null || d.getType() == BluetoothDevice.DEVICE_TYPE_LE) return;
            String kind = d.getBluetoothClass() == null ? "classic"
                    : String.format("classic %04x", d.getBluetoothClass().getDeviceClass());
            device(d.getAddress(), i.getStringExtra(BluetoothDevice.EXTRA_NAME), kind, "", "",
                    i.getShortExtra(BluetoothDevice.EXTRA_RSSI, (short) -127));
        }
    };

    private void device(String address, String name, String kind, String company, String services, int level) {
        if (!mNearby.add(address)) return; // often several times a second
        ContentValues v = new ContentValues();
        v.put("address", address);
        v.put("name", name == null ? "" : name);
        v.put("kind", kind);
        v.put("company", company);
        v.put("services", services);
        mStore.found("bluetooth", "address", v, level);
    }

    private void cellLine(String[] c) { // kind network area cell code channel dBm connected
        ContentValues v = new ContentValues();
        // A 5G tower used together with an LTE tower comes with the number 0, which means it gave none
        boolean numbered = !c[3].equals("-") && !c[3].equals("0");
        String network = c[1].equals("-") ? "" : c[1];
        v.put("id", c[0] + " " + network + " " + (numbered ? c[2] + " " + c[3] : "code " + c[4] + " channel " + c[5]));
        v.put("kind", c[0]);
        v.put("network", network);
        if (numbered) {
            v.put("area", Long.parseLong(c[2]));
            v.put("cell", Long.parseLong(c[3]));
        }
        v.put("code", Integer.parseInt(c[4]));
        v.put("channel", Integer.parseInt(c[5]));
        mStore.found("cell", "id", v, Integer.parseInt(c[6]));
        if (numbered && c[7].equals("connected")) connected(c[0], network, Long.parseLong(c[2]), Long.parseLong(c[3]));
    }

    /** Keeps the changes of the connected tower in memory only, because the times say when you were where. */
    private void connected(String kind, String network, long area, long cell) {
        String id = kind + " " + network + " " + cell;
        synchronized (sChanges) {
            if (id.equals(sConnected)) return;
            Towers t = towers(this);
            Towers.Place p = t == null ? null : t.find(kind, network, area, cell);
            String how = sConnected == null ? "The first one" : p != null && sPlace != null
                    ? Towers.distance(sPlace.metersTo(p)) + " from the one before" : "Distance not known";
            sChanges.add(0, new String[] {kind + " " + Names.antenna(kind, cell),
                    how + "\n" + (t == null || network.isEmpty() || !t.has(network) ? "No public list for it on the phone" : p == null ? "NOT in the public list" : p.text()),
                    new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())});
            if (sChanges.size() > 500) sChanges.remove(sChanges.size() - 1);
            sConnected = id;
            sPlace = p;
        }
    }

    static File towerFile(Context c) {
        return new File(c.getExternalFilesDir(null), "towers.bin");
    }

    static synchronized Towers towers(Context c) {
        if (sTowers == null) sTowers = Towers.open(towerFile(c));
        return sTowers;
    }

    /** Opens the list again after a change. */
    static synchronized void newTowers() {
        sTowers = null;
    }

    private void cells() {
        try {
            // As Android's shell, too, so it works with Location off
            Process p = root("su", "2000", "-c", "CLASSPATH=" + getApplicationInfo().sourceDir
                    + " exec app_process / io.github.swalker2600.scanner.Cells");
            int now = 0;
            String other = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) {
                    String[] c = line.split(" ");
                    if (c[0].equals("CELL") && c.length == 9) {
                        cellLine(line.substring(5).split(" "));
                        now++;
                    } else if (line.equals("END")) {
                        mStore.together("cell", now);
                        sCell = now + " around now";
                        now = 0;
                    } else if (line.startsWith("ERROR ")) {
                        sCell = line.substring(6);
                    } else if (!line.isBlank() && other.isEmpty()) {
                        other = line;
                    }
                }
            }
            // With root, it can only end early if this Android version does something differently
            if (sRunning) sCell = other.contains("Exception") || other.contains("Error") ? "Doesn't work with root on this Android version: " + other : NO_ROOT;
            if (sRunning) Log.w(TAG, "cells ended: " + other);
        } catch (IOException | RuntimeException e) {
            if (sRunning) sCell = e instanceof IOException ? "This phone has no root" : "Doesn't work: " + e.getMessage();
            Log.w(TAG, "cells", e);
        }
    }

    /** Starts a program that ends when its input closes. */
    private Process root(String... command) throws IOException {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        synchronized (mRoot) {
            mRoot.add(p);
        }
        if (!sRunning) close(p); // stopped in the meantime
        return p;
    }
}
