// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.settings.extra;

import android.app.AppOpsManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Grants the AppOps mock location permission to the app picked under the UN1CA
 * Mock Location toggle, the same permission Developer options sets when it
 * selects a mock location app. Developer options can stay off.
 *
 * Toggle on, app picked: the picked app is allowed; any other allowed app is
 * reset to errored (one mock app at a time, as in Developer options).
 * Toggle on, no app picked: nothing changes.
 * Toggle off: the picked app is reset to errored.
 */
public final class MockLocationApps {
    static final String KEY_ENABLED = "unica_mock_location";
    static final String KEY_APP = "unica_mock_location_app";

    private static final String TAG = "UnicaMockLocation";
    private static final String OP = "android:mock_location";
    private static final String PERMISSION = "android.permission.ACCESS_MOCK_LOCATION";

    private MockLocationApps() {}

    static boolean isEnabled(Context context) {
        return Settings.System.getInt(context.getContentResolver(), KEY_ENABLED, 0) != 0;
    }

    static String selected(Context context) {
        String pkg = Settings.System.getString(context.getContentResolver(), KEY_APP);
        return pkg == null ? "" : pkg;
    }

    static void setSelected(Context context, String pkg) {
        ContentResolver cr = context.getContentResolver();
        Settings.System.putString(cr, KEY_APP, pkg == null ? "" : pkg);
    }

    /** Installed packages that request ACCESS_MOCK_LOCATION, like the Developer options picker. */
    static List<PackageInfo> candidates(Context context) {
        List<PackageInfo> out = new ArrayList<PackageInfo>();
        PackageManager pm = context.getPackageManager();
        List<PackageInfo> all;
        try {
            all = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS);
        } catch (RuntimeException e) {
            Log.w(TAG, "package list failed", e);
            return out;
        }
        for (PackageInfo pi : all) {
            if (pi.requestedPermissions == null || pi.applicationInfo == null) continue;
            for (String perm : pi.requestedPermissions) {
                if (PERMISSION.equals(perm)) {
                    out.add(pi);
                    break;
                }
            }
        }
        return out;
    }

    /** Applies the grant off the main thread; safe to call from setChecked and the dashboard. */
    static void applyAsync(Context context) {
        applyAsync(context, "");
    }

    /**
     * Same as applyAsync(context), and while the toggle is on first resets
     * previousPick (the app picked before a picker change), so switching to
     * "None" does not leave the old app allowed.
     */
    static void applyAsync(Context context, final String previousPick) {
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (previousPick != null && !previousPick.isEmpty() && isEnabled(app)) {
                    reset(app, previousPick);
                }
                apply(app);
            }
        }, TAG).start();
    }

    static synchronized void reset(Context context, String pkg) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        if (ops == null) return;
        try {
            int uid = context.getPackageManager().getApplicationInfo(pkg, 0).uid;
            if (ops.unsafeCheckOpNoThrow(OP, uid, pkg) != AppOpsManager.MODE_ERRORED) {
                setMode(ops, uid, pkg, AppOpsManager.MODE_ERRORED);
            }
        } catch (PackageManager.NameNotFoundException e) {
            // Uninstalled: nothing to reset.
        } catch (RuntimeException e) {
            Log.w(TAG, "reset failed for " + pkg, e);
        }
    }

    static synchronized void apply(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        if (ops == null) return;
        boolean enabled = isEnabled(context);
        String picked = selected(context);
        if (picked.isEmpty()) return;

        for (PackageInfo pi : candidates(context)) {
            String pkg = pi.packageName;
            int uid = pi.applicationInfo.uid;
            int current;
            try {
                current = ops.unsafeCheckOpNoThrow(OP, uid, pkg);
            } catch (RuntimeException e) {
                Log.w(TAG, "check failed for " + pkg, e);
                continue;
            }
            boolean isPicked = pkg.equals(picked);
            if (enabled && isPicked) {
                if (current != AppOpsManager.MODE_ALLOWED) {
                    setMode(ops, uid, pkg, AppOpsManager.MODE_ALLOWED);
                }
            } else if (isPicked || (enabled && current == AppOpsManager.MODE_ALLOWED)) {
                if (current != AppOpsManager.MODE_ERRORED) {
                    setMode(ops, uid, pkg, AppOpsManager.MODE_ERRORED);
                }
            }
        }
    }

    // AppOpsManager.setMode(String, int, String, int) is a system API; SecSettings
    // is platform-signed and runs as system, which holds MANAGE_APP_OPS_MODES.
    private static void setMode(AppOpsManager ops, int uid, String pkg, int mode) {
        try {
            Method m = AppOpsManager.class.getMethod("setMode",
                    String.class, int.class, String.class, int.class);
            m.invoke(ops, OP, uid, pkg, mode);
            Log.i(TAG, "mock location " + (mode == AppOpsManager.MODE_ALLOWED ? "allowed" : "reset")
                    + " for " + pkg);
        } catch (Exception e) {
            Log.w(TAG, "setMode failed for " + pkg, e);
        }
    }
}
