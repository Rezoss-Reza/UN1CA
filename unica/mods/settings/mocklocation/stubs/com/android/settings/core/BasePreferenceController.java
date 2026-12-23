// SPDX-License-Identifier: GPL-3.0-or-later
// Compile-only stub; the real class ships in SecSettings.
package com.android.settings.core;
import android.content.Context;
import android.content.Intent;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.AbstractPreferenceController;
import com.samsung.android.settings.cube.ControlValue;
import com.samsung.android.settings.cube.Controllable;
public abstract class BasePreferenceController extends AbstractPreferenceController {
    public BasePreferenceController(Context context, String key) { super(context); }
    public abstract int getAvailabilityStatus();
    public abstract Intent getLaunchIntent();
    public abstract String getStatusText();
    public abstract ControlValue getValue();
    public abstract boolean isControllable();
    public abstract Controllable.ControllableType needUserInteraction(Object value);
    public abstract boolean runDefaultAction();
    public abstract int getSliceHighlightMenuRes();
    public void displayPreference(PreferenceScreen screen) {}
    public void updateState(Preference preference) {}
    public String getPreferenceKey() { return null; }
}
