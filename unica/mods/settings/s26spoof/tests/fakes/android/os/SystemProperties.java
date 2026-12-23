/* SPDX-License-Identifier: GPL-3.0-or-later */
package android.os;
public final class SystemProperties {
    public static boolean enabled;
    public static int reads;
    public static boolean getBoolean(String key, boolean def) {
        if (!"persist.sys.unica.galaxy_store_spoof".equals(key)) throw new AssertionError(key);
        reads++;
        return enabled;
    }
}
