package io.github.swalker2600.scanner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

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

    /** A row is title, details, right side. Headings have a fourth part: the kind to open. */
    private final class Rows extends BaseAdapter {
        List<String[]> rows = new ArrayList<>();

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
            String[] r = rows.get(i);
            boolean head = r.length > 3;
            LinearLayout left = (LinearLayout) l.getChildAt(0);
            TextView title = (TextView) left.getChildAt(0);
            title.setText(r[0]);
            title.setTextSize(head ? 19 : 16);
            title.setTypeface(null, head ? Typeface.BOLD : Typeface.NORMAL);
            TextView detail = (TextView) left.getChildAt(1);
            detail.setText(r[1]);
            detail.setVisibility(r[1].isEmpty() ? View.GONE : View.VISIBLE);
            ((TextView) l.getChildAt(1)).setText(r[2]);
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
            String[] r = mRows.rows.get(i);
            if (r.length > 3) {
                mOnly = mOnly == null ? r[3] : null;
                refresh();
                list.setSelection(0);
            }
        });
        l.addView(mText);
        l.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        l.addView(mRoot);
        l.addView(mStart);
        l.addView(clear);
        setContentView(l);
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
        mStart.setText(on ? "Stop" : "Start");
        mRoot.setEnabled(!on);
        Store s = Store.get(this);
        String[] now = {ScanService.sWifi, ScanService.sBluetooth, ScanService.sCell};
        List<String[]> rows = new ArrayList<>();
        synchronized (ScanService.sChanges) {
            List<String[]> changes = ScanService.sChanges;
            if (!changes.isEmpty() && (mOnly == null || mOnly.equals("changes"))) {
                rows.add(new String[] {"Connected tower: " + (changes.size() == 1 ? "no change yet" : "changed " + (changes.size() == 2 ? "once" : changes.size() - 1 + " times")),
                        mOnly != null ? "Newest first. Tap here to go back." : changes.size() > 3 ? "The newest 3. Tap here for all."
                        : "Kept until the app closes", "", "changes"});
                rows.addAll(changes.subList(0, mOnly != null ? changes.size() : Math.min(3, changes.size())));
            }
        }
        Towers towers = ScanService.towers(this);
        for (int i = 0; i < KINDS.length; i++) {
            String kind = KINDS[i][0];
            if (mOnly != null && !mOnly.equals(kind)) continue;
            int count = s.count(kind);
            String more = mOnly != null ? "Everything found, newest first. Tap here to go back."
                    : count > NEWEST ? "The newest " + NEWEST + ". Tap here for all." : "";
            String status = on ? now[i] : "";
            rows.add(new String[] {KINDS[i][1] + ": " + count, status + (status.isEmpty() || more.isEmpty() ? "" : "\n") + more, "", kind});
            rows.addAll(s.list(kind, mOnly != null ? 20000 : NEWEST, towers));
        }
        mRows.rows = rows;
        mRows.notifyDataSetChanged();
        mHandler.removeCallbacks(mRefresh);
        // The full list can be long, and shouldn't move while it's being read
        if (mOnly == null) mHandler.postDelayed(mRefresh, 1500);
    }
}
