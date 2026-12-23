/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.spoof.ui;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.database.ContentObserver;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.widget.*;
import io.mesalabs.unica.m3e.M3;
import io.mesalabs.unica.spoof.S26SpoofApps;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;

/** Searchable per-user list of apps that see an S26 Ultra on One UI 9.5. */
public final class S26SpoofAppsActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<App> apps = new ArrayList<>(), visible = new ArrayList<>();
    private final Set<String> busy = new HashSet<>();
    private Set<String> selected = new TreeSet<>();
    private M3 kit;
    private TextView status, count;
    private EditText search;
    private Rows adapter;
    private boolean registered;
    private int loadGeneration;
    private final ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) { refresh(); }
    };
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { loadApps(); }
    };
    private static final class App {
        final ApplicationInfo info;
        final String label, query;
        App(ApplicationInfo info, String label) {
            this.info = info; this.label = label;
            query = (label + " " + info.packageName).toLowerCase(Locale.ROOT);
        }
    }
    private int dp(int n) { return kit.dp(n); }
    private Set<String> saved() {
        return S26SpoofApps.parse(Settings.Secure.getString(getContentResolver(), S26SpoofApps.KEY));
    }
    private boolean spoofOn() {
        try {
            return "true".equals(Class.forName("android.os.SystemProperties").getMethod("get", String.class)
                    .invoke(null, S26SpoofApps.PROP));
        } catch (ReflectiveOperationException error) { return false; }
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        kit = new M3(this); kit.applyWindow();
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), 0, dp(12), 0); setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(bars.left + dp(12), bars.top, bars.right + dp(12), Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        LinearLayout toolbar = new LinearLayout(this); toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setMinimumHeight(dp(64));
        TextView back = kit.text(getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? "›" : "‹", 36, kit.on, false);
        back.setGravity(Gravity.CENTER); back.setContentDescription("Navigate up"); back.setFocusable(true);
        back.setBackground(kit.pressable(kit.page, 24, false)); back.setOnClickListener(v -> finish());
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = kit.text("S26 Ultra spoof apps", 24, kit.on, true); title.setAccessibilityHeading(true);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView reset = kit.text("Reset", 15, kit.primary, true);
        reset.setGravity(Gravity.CENTER); reset.setContentDescription("Reset to default apps"); reset.setFocusable(true);
        reset.setPaddingRelative(dp(14), 0, dp(14), 0);
        reset.setBackground(kit.pressable(kit.page, 20, false)); reset.setOnClickListener(v -> resetDefaults());
        toolbar.addView(reset, new LinearLayout.LayoutParams(-2, dp(48)));
        root.addView(toolbar);
        status = kit.text("Loading apps…", 14, kit.onVar, false);
        status.setPadding(dp(12), dp(4), dp(12), dp(8)); root.addView(status);
        search = new EditText(this); search.setSingleLine(true); search.setTextSize(17);
        search.setTextColor(kit.on); search.setHintTextColor(kit.onVar);
        search.setHint("Search apps or package names"); search.setContentDescription("Search apps or package names");
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        search.setPaddingRelative(dp(20), dp(12), dp(20), dp(12));
        search.setBackground(kit.pressable(kit.row, 24, false)); root.addView(search, new LinearLayout.LayoutParams(-1, -2));
        count = kit.text("", 13, kit.onVar, false); count.setPadding(dp(12), dp(12), dp(12), dp(8)); root.addView(count);
        ListView list = new ListView(this); list.setDivider(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        list.setDividerHeight(dp(3)); list.setClipToPadding(false); list.setPadding(0, 0, 0, dp(16));
        adapter = new Rows(); list.setAdapter(adapter); root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView empty = kit.text("No matching apps", 17, kit.onVar, false); empty.setGravity(Gravity.CENTER);
        root.addView(empty); list.setEmptyView(empty);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { filter(); }
            public void afterTextChanged(Editable s) {}
        });
        if (state != null) search.setText(state.getString("query", ""));
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(S26SpoofApps.KEY), false, observer);
        IntentFilter filter = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED); filter.addAction(Intent.ACTION_PACKAGE_CHANGED); filter.addDataScheme("package");
        registerReceiver(packageChanges, filter, Context.RECEIVER_NOT_EXPORTED); registered = true;
        refresh(); loadApps();
    }
    @Override protected void onResume() { super.onResume(); if (kit != null) { kit.applyWindow(); refresh(); } }
    @Override protected void onSaveInstanceState(Bundle state) { state.putString("query", search.getText().toString()); super.onSaveInstanceState(state); }
    @Override protected void onDestroy() {
        getContentResolver().unregisterContentObserver(observer);
        if (registered) unregisterReceiver(packageChanges);
        worker.shutdown(); super.onDestroy();
    }
    private void loadApps() {
        int generation = ++loadGeneration;
        final Set<String> pinned = saved();
        worker.execute(() -> {
            List<App> loaded = new ArrayList<>(); String error = null;
            try {
                PackageManager pm = getPackageManager();
                for (ApplicationInfo info : pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)) {
                    if ((info.flags & ApplicationInfo.FLAG_INSTALLED) == 0) continue;
                    // "android" is the framework resource package, not an app process.
                    if ("android".equals(info.packageName)) continue;
                    String label;
                    try { label = pm.getApplicationLabel(info).toString(); } catch (RuntimeException missing) { label = info.packageName; }
                    loaded.add(new App(info, label));
                }
                // Selected apps first, so the defaults are visible on open; no
                // re-sorting while the user ticks rows.
                Collator sorter = Collator.getInstance();
                loaded.sort((a,b) -> {
                    boolean sa = pinned.contains(a.info.packageName), sb = pinned.contains(b.info.packageName);
                    if (sa != sb) return sa ? -1 : 1;
                    int c = sorter.compare(a.label,b.label); return c != 0 ? c : a.info.packageName.compareTo(b.info.packageName);
                });
            } catch (RuntimeException failure) { error = "Cannot load apps: " + failure.getMessage(); }
            final String failure = error;
            runOnUiThread(() -> {
                if (isDestroyed() || generation != loadGeneration) return;
                if (failure != null) { status.setText(failure); return; }
                apps.clear(); apps.addAll(loaded); refresh();
            });
        });
    }
    private void refresh() {
        if (isDestroyed() || adapter == null) return;
        selected = saved();
        status.setText((spoofOn() ? "Checked apps see a Galaxy S26 Ultra (SM-S948B) on One UI 9.5."
                        : "\"Spoof Apps as S26 Ultra\" is off. Your app choices are saved and apply when it is on.")
                + " Changing a running app closes its processes; reopen it to apply. No phone reboot is needed."
                + " Apps sharing a process share its identity.");
        filter();
    }
    private void filter() {
        if (adapter == null) return;
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        visible.clear(); int checked = 0;
        for (App app : apps) {
            if (selected.contains(app.info.packageName)) checked++;
            if (app.query.contains(query)) visible.add(app);
        }
        count.setText(visible.size() + " shown · " + checked + " of " + apps.size() + " selected");
        adapter.notifyDataSetChanged();
    }
    private void save(Set<String> next) {
        synchronized (S26SpoofApps.class) {
            if (!Settings.Secure.putString(getContentResolver(), S26SpoofApps.KEY, S26SpoofApps.encode(next))
                    || !saved().equals(next))
                throw new IllegalStateException("The app choice could not be saved");
        }
    }
    private void choose(App app, boolean on) {
        String name = app.info.packageName;
        if (!busy.add(name)) return;
        try {
            Set<String> next = saved();
            if (on) next.add(name); else next.remove(name);
            save(next);
        } catch (RuntimeException error) {
            busy.remove(name); refresh();
            Toast.makeText(this, "Could not save: " + error.getMessage(), Toast.LENGTH_LONG).show(); return;
        }
        refresh();
        if (!spoofOn()) { busy.remove(name); refresh(); return; }
        if (getPackageName().equals(name))
            Toast.makeText(this, "Saved. Reopen Settings to apply this choice.", Toast.LENGTH_LONG).show();
        worker.execute(() -> {
            String result;
            try { result = SpoofRestarter.restart(this, name); }
            catch (Exception error) { result = "Saved. Could not close the app; the choice applies after it restarts."; }
            final String message = result;
            runOnUiThread(() -> {
                busy.remove(name);
                if (isDestroyed()) return;
                refresh(); Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            });
        });
    }
    private void resetDefaults() {
        final Set<String> before = saved(), after = S26SpoofApps.defaults();
        if (before.equals(after)) { Toast.makeText(this, "Already using the default apps.", Toast.LENGTH_SHORT).show(); return; }
        try {
            synchronized (S26SpoofApps.class) {
                // Deleting the key falls back to the built-in defaults, including future ones.
                if (!Settings.Secure.putString(getContentResolver(), S26SpoofApps.KEY, null) || !saved().equals(after))
                    throw new IllegalStateException("The default apps could not be restored");
            }
        } catch (RuntimeException error) {
            Toast.makeText(this, "Could not reset: " + error.getMessage(), Toast.LENGTH_LONG).show(); return;
        }
        refresh(); loadApps();
        if (!spoofOn()) { Toast.makeText(this, "Default apps restored.", Toast.LENGTH_SHORT).show(); return; }
        final Set<String> changed = new HashSet<>(before); changed.addAll(after);
        Set<String> both = new HashSet<>(before); both.retainAll(after); changed.removeAll(both);
        worker.execute(() -> {
            try { SpoofRestarter.kill(this, changed, false); } catch (Exception ignored) {}
            runOnUiThread(() -> { if (!isDestroyed()) Toast.makeText(this,
                    "Default apps restored. Changed apps were closed; reopen them to apply.", Toast.LENGTH_LONG).show(); });
        });
    }
    private final class Rows extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public App getItem(int position) { return visible.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position, View recycled, ViewGroup parent) {
            App app = getItem(position);
            LinearLayout row = new LinearLayout(S26SpoofAppsActivity.this); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(80)); row.setPaddingRelative(dp(16), dp(12), dp(12), dp(12));
            row.setBackground(kit.pressable(kit.row, 20, false));
            ImageView icon = new ImageView(S26SpoofAppsActivity.this);
            try { icon.setImageDrawable(getPackageManager().getApplicationIcon(app.info)); } catch (RuntimeException missing) { icon.setImageDrawable(getPackageManager().getDefaultActivityIcon()); }
            row.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            LinearLayout words = new LinearLayout(S26SpoofAppsActivity.this); words.setOrientation(LinearLayout.VERTICAL);
            words.setPaddingRelative(dp(14), 0, dp(6), 0); words.addView(kit.text(app.label,17,kit.on,false));
            words.addView(kit.text(app.info.packageName,12,kit.onVar,false));
            String kind = (app.info.flags & ApplicationInfo.FLAG_SYSTEM) != 0 ? "System app" : "User app";
            if (S26SpoofApps.isDefault(app.info.packageName)) kind += " · Default";
            words.addView(kit.text(kind,12,kit.onVar,false));
            row.addView(words, new LinearLayout.LayoutParams(0,-2,1));
            CheckBox check = new CheckBox(S26SpoofAppsActivity.this);
            check.setButtonTintList(android.content.res.ColorStateList.valueOf(kit.primary));
            check.setChecked(selected.contains(app.info.packageName));
            check.setEnabled(!busy.contains(app.info.packageName));
            check.setContentDescription("Spoof S26 Ultra for " + app.label);
            check.setOnCheckedChangeListener((button, checked) -> choose(app,checked));
            row.addView(check,new LinearLayout.LayoutParams(dp(48),dp(48)));
            row.setEnabled(check.isEnabled()); row.setAlpha(check.isEnabled()?1f:.5f);
            row.setOnClickListener(v -> { if(check.isEnabled()) check.performClick(); });
            return row;
        }
    }
}
