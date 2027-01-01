package io.github.swalker2600.scanner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Start, stop, and what was found: the newest of each kind, or everything of one kind after a tap on its heading. */
public class MainActivity extends Activity {
    private static final String[][] KINDS = {{"wifi", "Wi-Fi networks"}, {"bluetooth", "Bluetooth devices"}, {"cell", "Cell towers"}};
    private static final int NEWEST = 15;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = this::refresh;
    private final Rows mRows = new Rows();
    private String mOnly; // null: the newest of each kind
    private TextView mText;
    private Button mStart;
    private CheckBox mRoot;
    private static boolean sReading;

    private final class Rows extends BaseAdapter {
        List<Row> rows = new ArrayList<>();

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int i) {
            return rows.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            LinearLayout l = (LinearLayout) old;
            if (l == null) {
                Context c = MainActivity.this;
                l = new LinearLayout(c);
                l.setPadding(0, dp(6), 0, dp(6));
                LinearLayout left = new LinearLayout(c);
                left.setOrientation(LinearLayout.VERTICAL);
                left.addView(new TextView(c));
                left.addView(new TextView(c));
                l.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
                TextView right = new TextView(c);
                right.setGravity(Gravity.END);
                right.setPadding(dp(8), 0, 0, 0);
                l.addView(right);
            }
            Row r = rows.get(i);
            boolean head = r.kind() != null;
            // What is around now stands out. The gray works on light and dark.
            l.setBackgroundColor(r.old() && ScanService.sRunning ? 0x24808080 : 0);
            LinearLayout left = (LinearLayout) l.getChildAt(0);
            TextView title = (TextView) left.getChildAt(0);
            title.setText(r.title());
            title.setTextSize(head ? 19 : 16);
            title.setTypeface(null, head ? Typeface.BOLD : Typeface.NORMAL);
            TextView detail = (TextView) left.getChildAt(1);
            detail.setText(r.detail());
            detail.setVisibility(r.detail().isEmpty() ? View.GONE : View.VISIBLE);
            ((TextView) l.getChildAt(1)).setText(r.right());
            return l;
        }
    }

    private int dp(int n) {
        return (int) (n * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setOnApplyWindowInsetsListener((v, i) -> {
            Insets b = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(dp(20) + b.left, dp(12) + b.top, dp(20) + b.right, dp(8) + b.bottom);
            return WindowInsets.CONSUMED;
        });
        mText = new TextView(this);
        mStart = new Button(this);
        mStart.setTextSize(20);
        mStart.setOnClickListener(v -> {
            if (ScanService.sRunning) stopService(new Intent(this, ScanService.class));
            else start();
            refresh();
        });
        mRoot = new CheckBox(this);
        mRoot.setText("Use root: finds more, and works with Location off");
        mRoot.setChecked(ScanService.useRoot(this));
        mRoot.setVisibility(ScanService.hasRoot() ? View.VISIBLE : View.GONE);
        mRoot.setOnClickListener(v -> getSharedPreferences("settings", 0).edit().putBoolean("root", mRoot.isChecked()).apply());
        Button clear = new Button(this);
        clear.setText("Delete everything found");
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("Delete everything found so far?")
                .setPositiveButton("Delete", (d, w) -> {
                    Store.get(this).clear();
                    refresh();
                }).setNegativeButton("Cancel", null).show());
        ListView list = new ListView(this);
        list.setAdapter(mRows);
        list.setOnItemClickListener((p, v, i, id) -> {
            Row r = mRows.rows.get(i);
            if (r.kind() != null) {
                mOnly = mOnly == null ? r.kind() : null;
                refresh();
                list.setSelection(0);
            }
        });
        l.addView(mText);
        l.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        l.addView(mRoot);
        l.addView(mStart);
        Button places = new Button(this);
        places.setText("Tower list");
        places.setOnClickListener(v -> towerList());
        LinearLayout last = new LinearLayout(this);
        last.addView(places, new LinearLayout.LayoutParams(0, -2, 2));
        last.addView(clear, new LinearLayout.LayoutParams(0, -2, 3));
        l.addView(last);
        setContentView(l);
        // Dark icons in the bars on the light theme. Android would leave them white on white.
        int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        getWindow().getInsetsController().setSystemBarsAppearance(night ? 0 : bars, bars);
        // Back leaves the full list first
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, () -> {
            if (mOnly == null) {
                moveTaskToBack(true);
            } else {
                mOnly = null;
                refresh();
            }
        });
    }

    private void start() {
        List<String> need = new ArrayList<>(List.of(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.POST_NOTIFICATIONS));
        if (!ScanService.useRoot(this)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION); // Android wants to be asked for both
        }
        need.removeIf(p -> checkSelfPermission(p) == 0);
        if (need.isEmpty() || need.equals(List.of(Manifest.permission.POST_NOTIFICATIONS))) {
            startForegroundService(new Intent(this, ScanService.class));
        } else if (need.contains(Manifest.permission.ACCESS_FINE_LOCATION)) {
            new AlertDialog.Builder(this).setTitle("Why Scanner asks for your location")
                    .setMessage("Android counts the networks and cell towers around you as location data, so it only shows them to apps "
                            + "with the precise location permission, and while Location is on.\n\nScanner doesn't ask for your position, stores no "
                            + "times or places, and has no internet permission.")
                    .setPositiveButton("Continue", (d, w) -> requestPermissions(need.toArray(new String[0]), 1))
                    .setNegativeButton("Cancel", null).show();
        } else {
            requestPermissions(need.toArray(new String[0]), 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        startForegroundService(new Intent(this, ScanService.class)); // the others work without them
    }

    private void towerList() {
        if (sReading) {
            Toast.makeText(this, "Still reading the last one", Toast.LENGTH_SHORT).show();
            return;
        }
        Towers t = ScanService.towers(this);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Where the towers are")
                .setMessage((t == null ? "No list yet." : String.format(Locale.US, "On this phone: %,d antennas, country code%s %s.", t.count,
                        t.countries().size() == 1 ? "" : "s", t.countries().toString().replaceAll("[\\[\\]]", "")))
                        + "\n\nWith a list, Scanner shows the place of each tower. Get a free account at opencellid.org, download the file of your mobile "
                        + "country code there (such as 262.csv.gz for Germany, 310 and 311 for the USA), and choose it here. "
                        + "More countries can be added later.\n\nThe whole country is on the phone, so nobody learns which towers you look up. "
                        + "The data is from OpenCelliD, CC BY-SA 4.0.")
                .setPositiveButton("Choose file", (d, w) -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload")), 2))
                .setNegativeButton("Cancel", null);
        if (t != null) {
            b.setNeutralButton("Remove list", (d, w) -> {
                ScanService.towerFile(this).delete();
                ScanService.newTowers();
                refresh();
            });
        }
        b.show();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code != 2 || result != RESULT_OK || data == null) return;
        List<Uri> files = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) files.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) {
            files.add(data.getData());
        }
        sReading = true;
        refresh();
        Context c = getApplicationContext();
        new Thread(() -> {
            String said;
            try {
                TowerImport t = new TowerImport();
                int n = 0;
                for (Uri f : files) {
                    try (InputStream in = c.getContentResolver().openInputStream(f)) {
                        n += t.read(in);
                    }
                }
                if (n > 0) t.write(ScanService.towerFile(c), ScanService.towers(c));
                said = n > 0 ? String.format(Locale.US, "Added %,d antennas", n) : "No towers in this file. It should be a .csv.gz or .csv from OpenCelliD.";
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Log.w("Scanner", "tower list", e);
                said = e instanceof OutOfMemoryError ? "This list is too big for this phone" : "This file can't be read: " + e.getMessage();
            }
            String s = said;
            mHandler.post(() -> {
                sReading = false;
                ScanService.newTowers();
                Toast.makeText(c, s, Toast.LENGTH_LONG).show();
                refresh();
            });
        }, "towers").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mHandler.removeCallbacks(mRefresh);
    }

    private void refresh() {
        boolean on = ScanService.sRunning;
        // Android stops the Bluetooth scan while the screen is off
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mText.setText(on ? "Scanning. The screen stays on, because Android stops Bluetooth scans while it's off."
                : "Not scanning. What was found stays on this phone, without times or places.");
        if (sReading) mText.setText("Reading the tower list. This can take a minute.");
        mStart.setText(on ? "Stop" : "Start");
        mRoot.setEnabled(!on);
        Store s = Store.get(this);
        String[] now = {ScanService.sWifi, ScanService.sBluetooth, ScanService.sCell};
        List<Row> rows = new ArrayList<>();
        synchronized (ScanService.sChanges) {
            List<String[]> changes = ScanService.sChanges;
            if (!changes.isEmpty() && (mOnly == null || mOnly.equals("changes"))) {
                rows.add(new Row("Connected tower: " + (changes.size() == 1 ? "no change yet" : "changed " + (changes.size() == 2 ? "once" : changes.size() - 1 + " times")),
                        mOnly != null ? "Newest first. Tap here to go back." : changes.size() > 3 ? "The newest 3. Tap here for all."
                        : "Kept until the app closes", "", "changes", false));
                for (String[] t : changes.subList(0, mOnly != null ? changes.size() : Math.min(3, changes.size()))) rows.add(new Row(t[0], t[1], t[2], null, false));
            }
        }
        Towers towers = ScanService.towers(this);
        for (int i = 0; i < KINDS.length; i++) {
            String kind = KINDS[i][0];
            if (mOnly != null && !mOnly.equals(kind)) continue;
            int count = s.count(kind);
            List<Row> found = s.list(kind, mOnly != null ? 20000 : NEWEST, towers);
            String more = mOnly != null ? "Everything found, what's around now first. Tap here to go back."
                    : count > found.size() ? "What's around now, then the newest. Tap here for all." : "";
            String status = on ? now[i] : "";
            rows.add(new Row(KINDS[i][1] + ": " + count, status + (status.isEmpty() || more.isEmpty() ? "" : "\n") + more, "", kind, false));
            rows.addAll(found);
        }
        mRows.rows = rows;
        mRows.notifyDataSetChanged();
        mHandler.removeCallbacks(mRefresh);
        // The full list can be long, and shouldn't move while it's being read
        if (mOnly == null) mHandler.postDelayed(mRefresh, 1500);
    }
}
