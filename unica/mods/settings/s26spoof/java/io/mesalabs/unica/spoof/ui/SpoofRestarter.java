/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.spoof.ui;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import io.mesalabs.unica.spoof.S26SpoofApps;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Closes app processes so the next launch re-reads the spoof choice.
 * Uses Settings' system UID; no root shell and no force-stop state.
 */
public final class SpoofRestarter {
    private static final String TAG = "UnicaS26Spoof";

    private SpoofRestarter() {}

    /** Master switch changed: close every selected app in the background. */
    public static void restartSelectedAsync(Context context) {
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        new Thread(() -> {
            try {
                Set<String> selected = S26SpoofApps.parse(
                        Settings.Secure.getString(app.getContentResolver(), S26SpoofApps.KEY));
                kill(app, selected, false);
            } catch (Exception error) {
                Log.w(TAG, "Cannot close selected apps", error);
            }
        }, "UnicaS26SpoofRestart").start();
    }

    /** One app changed in the list: close it and wait briefly for the exit. */
    static String restart(Context context, String packageName) throws Exception {
        Set<String> one = new HashSet<>();
        one.add(packageName);
        int closed = kill(context, one, true);
        if (closed < 0) return "Saved. The app has not closed yet; this choice applies after it restarts.";
        if (closed == 0) return "Saved. This choice applies when the app next opens.";
        return "Saved. Running app processes were closed; the next launch uses this choice.";
    }

    /** Returns killed process count, or -1 if they were still alive after the wait. */
    static int kill(Context context, Collection<String> packages, boolean wait) throws Exception {
        if (Process.myUid() % 100000 != 1000)
            throw new SecurityException("Settings does not have the system UID");
        if (packages.isEmpty()) return 0;
        ActivityManager am = context.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> running = am.getRunningAppProcesses();
        if (running == null) throw new IllegalStateException("Running app processes are unavailable");
        List<ActivityManager.RunningAppProcessInfo> targets = new ArrayList<>();
        Set<Integer> oldPids = new HashSet<>();
        for (ActivityManager.RunningAppProcessInfo process : running) {
            if (process.pid <= 1 || process.pkgList == null || process.pid == Process.myPid()) continue;
            if ("system".equals(process.processName) || "system_server".equals(process.processName)
                    || "android".equals(process.processName)) continue;
            for (String pkg : process.pkgList) if (packages.contains(pkg)) {
                if (oldPids.add(process.pid)) targets.add(process);
                break;
            }
        }
        if (targets.isEmpty()) return 0;
        Object service = ActivityManager.class.getMethod("getService").invoke(null);
        Method killProcess = Class.forName("android.app.IActivityManager")
                .getMethod("killApplicationProcess", String.class, int.class);
        for (ActivityManager.RunningAppProcessInfo process : targets)
            killProcess.invoke(service, process.processName, process.uid);
        if (!wait) return targets.size();
        // The Binder call schedules a process exit; it is not proof of an exit.
        long deadline = SystemClock.uptimeMillis() + 3000;
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(100);
            running = am.getRunningAppProcesses();
            if (running == null) break;
            boolean remains = false;
            for (ActivityManager.RunningAppProcessInfo process : running)
                if (oldPids.contains(process.pid)) { remains = true; break; }
            if (!remains) return targets.size();
        }
        return -1;
    }
}
