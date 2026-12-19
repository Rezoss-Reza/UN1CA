package io.mesalabs.rezoss.nudge;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

/**
 * AIOS is a persistent priv-app, so this Application lives for the whole session.
 * It loads the Gemma engine ahead of the first Now Nudge request: on unlock
 * (default on) and, with "keep loaded", right after boot. A cold GPU load takes
 * ~17 s, longer than a Now Nudge request may wait.
 */
public final class GemmaKeepWarm extends Application {
    static final String PREFS = "gemma_power";
    static final String KEY_WARM_ON_UNLOCK = "warm_on_unlock";
    static final String KEY_KEEP_LOADED = "keep_loaded";
    private static final String TAG = "RezossGemma";
    private static final long MIN_INTERVAL_MS = 30000;
    private static volatile long lastWarm;

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean warmOnUnlock(Context context) {
        return prefs(context).getBoolean(KEY_WARM_ON_UNLOCK, true);
    }

    static boolean keepLoaded(Context context) {
        return prefs(context).getBoolean(KEY_KEEP_LOADED, false);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
            registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (warmOnUnlock(context) || keepLoaded(context)) warm(context, "unlock");
                }
            }, filter, Context.RECEIVER_NOT_EXPORTED);
            if (keepLoaded(this)) warm(this, "start");
        } catch (Throwable t) {
            Log.w(TAG, "keep-warm setup failed: " + t.getClass().getSimpleName());
        }
    }

    /** Loads the engine in the background if it is not loaded; never blocks the caller. */
    static void warm(Context context, String reason) {
        final Context app = context.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        if (now - lastWarm < MIN_INTERVAL_MS) return;
        lastWarm = now;
        Thread thread = new Thread(() -> {
            try {
                if (Settings.Global.getInt(app.getContentResolver(), "rezoss_aios_v73_backend", 1) != 1) return;
                GemmaRuntime runtime = GemmaRuntime.get(app);
                if (runtime.isLoaded() || !runtime.filesPresent()) return;
                String blocked = ThermalGuard.blocked(app);
                if (blocked != null) {
                    Log.i(TAG, "warm skipped reason=" + reason + " blocked=" + blocked);
                    return;
                }
                long started = SystemClock.elapsedRealtime();
                runtime.prepare(started + 45000);
                Log.i(TAG, "warm reason=" + reason + " elapsedMs=" + (SystemClock.elapsedRealtime() - started));
            } catch (Throwable t) {
                Log.w(TAG, "warm failed reason=" + reason + ": " + t.getClass().getSimpleName());
            }
        }, "gemma-warm");
        thread.setDaemon(true);
        thread.start();
    }
}
