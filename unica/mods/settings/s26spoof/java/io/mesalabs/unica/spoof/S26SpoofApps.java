/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.spoof;

import android.content.Context;
import android.os.SystemProperties;
import android.provider.Settings;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Per-user app list for "Spoof Apps as S26 Ultra".
 *
 * The list is stored in Settings.Secure as newline-separated package names.
 * A missing key means the built-in defaults; an empty value means no apps.
 * Unknown Secure keys are readable by every app on S+, so each app process
 * resolves its own membership once at Application attach.
 */
public final class S26SpoofApps {
    public static final String KEY = "unica_s26u_spoof_apps";
    public static final String PROP = "persist.sys.unica.galaxy_store_spoof";
    private static final Set<String> DEFAULTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.sec.android.app.samsungapps",
            "com.samsung.android.smartsuggestions",
            "com.samsung.android.intellivoiceservice",
            "com.osp.app.signin",
            "com.samsung.android.aicore",
            "com.samsung.android.scloud")));
    /** -1 until this process resolved the saved list, then 0 or 1. */
    private static volatile int sTarget = -1;

    private S26SpoofApps() {}

    public static Set<String> defaults() { return new TreeSet<>(DEFAULTS); }

    public static boolean isDefault(String name) { return name != null && DEFAULTS.contains(name); }

    public static boolean validPackage(String name) {
        return name != null && name.length() <= 255
                && name.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");
    }

    public static Set<String> parse(String value) {
        if (value == null) return defaults();
        Set<String> result = new TreeSet<>();
        // Tolerate CRLF, lone CR, blank lines, and stray surrounding whitespace:
        // a value written with Windows line endings must still match in every app.
        for (String name : value.split("[\\r\\n]+")) {
            name = name.trim();
            if (validPackage(name)) result.add(name);
        }
        return result;
    }

    public static String encode(Set<String> names) {
        StringBuilder out = new StringBuilder();
        for (String name : new TreeSet<>(names)) {
            if (!validPackage(name)) continue;
            if (out.length() != 0) out.append('\n');
            out.append(name);
        }
        return out.toString();
    }

    /** Called from SamsungPropsHooks.init(Context) after Application.attach. */
    public static void onAppInit(Context context) {
        if (context == null) return;
        try {
            if (!SystemProperties.getBoolean(PROP, false)) return;
            String saved = Settings.Secure.getString(context.getContentResolver(), KEY);
            sTarget = parse(saved).contains(context.getPackageName()) ? 1 : 0;
        } catch (RuntimeException error) {
            // Keep the default-list fallback if the provider is unavailable.
        }
    }

    /**
     * Hot path: SamsungPropsHooks calls this for every SystemProperties.get.
     * Cheap checks run before the property read.
     */
    public static boolean isEnabledFor(String packageName) {
        if (packageName == null) return false;
        int target = sTarget;
        if (target == 0) return false;
        if (target < 0 && !DEFAULTS.contains(packageName)) return false;
        try {
            return SystemProperties.getBoolean(PROP, false);
        } catch (RuntimeException error) {
            return false;
        }
    }
}
