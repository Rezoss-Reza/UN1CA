/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.spoof;

import android.content.Context;
import android.os.SystemProperties;
import android.provider.Settings;
import java.lang.reflect.Field;
import java.util.Set;
import java.util.TreeSet;

/** Host test: storage format, defaults and the per-process decision. */
public final class S26SpoofAppsTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static void reset() throws Exception {
        Field f = S26SpoofApps.class.getDeclaredField("sTarget"); f.setAccessible(true); f.setInt(null, -1);
        SystemProperties.enabled = false; SystemProperties.reads = 0; Settings.Secure.value = null; Settings.Secure.fail = false;
    }
    public static void main(String[] args) throws Exception {
        // Storage
        check(S26SpoofApps.parse(null).size() == 6, "missing key -> six defaults");
        check(S26SpoofApps.parse(null).contains("com.osp.app.signin"), "Samsung Account is a default");
        check(S26SpoofApps.parse("").isEmpty(), "empty value -> no apps");
        check(S26SpoofApps.parse("a.b\n../x\n\ncom.x").equals(new TreeSet<>(java.util.Arrays.asList("a.b", "com.x"))), "invalid names dropped");
        Set<String> s = new TreeSet<>(); s.add("z.z"); s.add("a.a"); s.add("bad name");
        check("a.a\nz.z".equals(S26SpoofApps.encode(s)), "sorted encode, invalid dropped");
        check(S26SpoofApps.parse(S26SpoofApps.encode(S26SpoofApps.defaults())).equals(S26SpoofApps.defaults()), "round trip");

        // Switch off: never enabled, cheap path for non-defaults
        reset();
        check(!S26SpoofApps.isEnabledFor("com.sec.android.app.samsungapps"), "off -> disabled");
        check(!S26SpoofApps.isEnabledFor(null), "null package");
        SystemProperties.reads = 0;
        check(!S26SpoofApps.isEnabledFor("com.example.game"), "non-default before init");
        check(SystemProperties.reads == 0, "no property read for a non-default before init");

        // Before init: default list
        reset(); SystemProperties.enabled = true;
        check(S26SpoofApps.isEnabledFor("com.samsung.android.scloud"), "default before init");
        check(!S26SpoofApps.isEnabledFor("com.example.game"), "non-default before init");

        // After init: saved list wins over defaults
        reset(); SystemProperties.enabled = true; Settings.Secure.value = "com.example.game";
        S26SpoofApps.onAppInit(new Context("com.example.game"));
        check(S26SpoofApps.isEnabledFor("com.example.game"), "user-selected app");
        reset(); SystemProperties.enabled = true; Settings.Secure.value = "com.example.game";
        S26SpoofApps.onAppInit(new Context("com.sec.android.app.samsungapps"));
        check(!S26SpoofApps.isEnabledFor("com.sec.android.app.samsungapps"), "unchecked default");
        SystemProperties.reads = 0;
        S26SpoofApps.isEnabledFor("com.sec.android.app.samsungapps");
        check(SystemProperties.reads == 0, "resolved non-target skips the property read");

        // Switch turned off later still disables a resolved target
        reset(); SystemProperties.enabled = true;
        S26SpoofApps.onAppInit(new Context("com.osp.app.signin"));
        SystemProperties.enabled = false;
        check(!S26SpoofApps.isEnabledFor("com.osp.app.signin"), "switch off after init");

        // Provider failure keeps the default fallback
        reset(); SystemProperties.enabled = true; Settings.Secure.fail = true;
        S26SpoofApps.onAppInit(new Context("com.samsung.android.aicore"));
        check(S26SpoofApps.isEnabledFor("com.samsung.android.aicore"), "provider failure -> defaults");

        // Switch off at init: list not read
        reset(); Settings.Secure.fail = true;
        S26SpoofApps.onAppInit(new Context("com.example.game"));
        System.out.println("S26SpoofAppsTest: OK");
    }
}
