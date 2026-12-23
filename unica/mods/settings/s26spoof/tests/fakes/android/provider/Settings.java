/* SPDX-License-Identifier: GPL-3.0-or-later */
package android.provider;
import android.content.ContentResolver;
public final class Settings {
    public static final class Secure {
        public static String value;
        public static boolean fail;
        public static String getString(ContentResolver resolver, String key) {
            if (!"unica_s26u_spoof_apps".equals(key)) throw new AssertionError(key);
            if (fail) throw new SecurityException("test provider unavailable");
            return value;
        }
    }
}
