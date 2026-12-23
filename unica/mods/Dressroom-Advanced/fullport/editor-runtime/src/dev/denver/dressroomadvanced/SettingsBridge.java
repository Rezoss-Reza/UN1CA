package dev.denver.dressroomadvanced;

import android.app.WallpaperManager;
import android.content.Context;
import android.os.Bundle;

final class SettingsBridge {
    private SettingsBridge() {}

    static int wallpaperId(Context context) {
        return wallpaperId(context, ScreenIdentity.current());
    }

    static int wallpaperId(Context context, int screen) {
        try {
            WallpaperManager manager = WallpaperManager.getInstance(context);
            int lock = manager.getWallpaperId(ScreenIdentity.wallpaperWhich(screen, true));
            return lock >= 0 ? lock : manager.getWallpaperId(ScreenIdentity.wallpaperWhich(screen, false));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // SystemUI/AOD clock hooks call read() on the main thread for every clock
    // change, doze change and layout pass. Uncached, each read is a synchronous
    // Binder call into the DressRoom process (cold-started on first use), and
    // before unlock it fails after an AMS round trip: hundreds per second during
    // boot, which ANRs SystemUI. Gate on unlock and cache provider results until
    // the provider reports a change (every commit path calls notifyChange(URI)).
    private static final Object NO_OVERRIDE = new Object();
    private static final int CACHE_LIMIT = 64;
    private static final java.util.Map<String, Object> cache =
            new java.util.LinkedHashMap<String, Object>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Object> e) {
                    return size() > CACHE_LIMIT;
                }
            };
    private static volatile boolean unlocked;
    private static volatile boolean observing;
    private static int generation;

    private static boolean userUnlocked(Context context) {
        if (unlocked) return true;
        try {
            android.os.UserManager users = context.getSystemService(android.os.UserManager.class);
            if (users == null || !users.isUserUnlocked()) return false;
        } catch (RuntimeException e) {
            return false;
        }
        unlocked = true;
        return true;
    }

    private static void observe(Context context) {
        if (observing) return;
        synchronized (cache) {
            if (observing) return;
            try {
                context.getContentResolver().registerContentObserver(SettingsProvider.URI, true,
                        new android.database.ContentObserver(null) {
                            @Override public void onChange(boolean selfChange) {
                                invalidate();
                            }
                        });
                observing = true;
            } catch (RuntimeException e) {
                // Without change notifications the cache could go stale: stay uncached.
            }
        }
    }

    static void invalidate() {
        synchronized (cache) {
            generation++;
            cache.clear();
        }
    }

    private static String cacheKey(Bundle query) {
        java.util.TreeSet<String> keys = new java.util.TreeSet<>(query.keySet());
        StringBuilder key = new StringBuilder();
        for (String name : keys) {
            Object value = query.get(name);
            // Only value types are cacheable; anything else bypasses the cache.
            if (value != null && !(value instanceof Number || value instanceof String
                    || value instanceof Boolean)) return null;
            key.append(name).append('=').append(value).append('\u0000');
        }
        return key.toString();
    }

    static Bundle read(Context context, Bundle identity) {
        // Provider lives in credential-encrypted DressRoom storage; before unlock
        // AMS rejects the lookup anyway, so skip the Binder round trips entirely.
        if (!userUnlocked(context)) return null;
        Bundle query = new Bundle(identity);
        LayoutOrientation.stamp(context, query);
        query.putInt("wallpaperId", wallpaperId(context, ScreenIdentity.value(query)));
        query.putInt("legacyWallpaperId", wallpaperId(context, 0));
        if (query.getInt("wallpaperId", -1) < 0) return null;
        observe(context);
        String key = observing ? cacheKey(query) : null;
        int seen;
        synchronized (cache) {
            seen = generation;
            if (key != null) {
                Object hit = cache.get(key);
                if (hit == NO_OVERRIDE) return null;
                if (hit != null) return DepthStorage.unpack(context, (Bundle) hit);
            }
        }
        Bundle packed;
        try {
            packed = context.getContentResolver().call(SettingsProvider.URI, "read", null, query);
        } catch (RuntimeException unavailableBeforeUnlock) {
            return null;
        }
        if (key != null) {
            synchronized (cache) {
                // Drop results that raced a commit notification.
                if (seen == generation) cache.put(key, packed == null ? NO_OVERRIDE : new Bundle(packed));
            }
        }
        return DepthStorage.unpack(context, packed);
    }

    static Bundle commit(Context context, Bundle snapshot) {
        java.util.ArrayList<Bundle> layouts =
                snapshot.getParcelableArrayList("layoutProfiles", Bundle.class);
        if (layouts != null) {
            Bundle result = null;
            for (Bundle layout : layouts) result = commit(context, layout);
            return result;
        }
        Bundle saved = new Bundle(snapshot);
        LayoutOrientation.stamp(context, saved);
        saved = committedIdentity(saved, screen -> wallpaperId(context, screen));
        try {
            return context.getContentResolver()
                    .call(SettingsProvider.URI, "commit", null, DepthStorage.pack(context, saved));
        } finally {
            invalidate();
        }
    }

    static Bundle committedIdentity(Bundle snapshot, java.util.function.IntUnaryOperator wallpaper) {
        Bundle saved = new Bundle(snapshot);
        // Samsung may assign a new wallpaper ID during Apply. Resolve it after native
        // completion, using the frozen screen rather than the current fold posture.
        int id = wallpaper.applyAsInt(ScreenIdentity.value(saved));
        if (id < 0) throw new IllegalStateException("Committed wallpaper identity is unavailable");
        saved.putInt("wallpaperId", id);
        return saved;
    }
}
