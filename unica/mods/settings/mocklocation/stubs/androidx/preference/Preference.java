// SPDX-License-Identifier: GPL-3.0-or-later
// Compile-only stub; the real class ships in SecSettings.
package androidx.preference;
public class Preference {
    public interface OnPreferenceChangeListener { boolean onPreferenceChange(Preference preference, Object newValue); }
    public void setOnPreferenceChangeListener(OnPreferenceChangeListener l) {}
    public void setEnabled(boolean enabled) {}
}
