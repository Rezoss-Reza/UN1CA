// SPDX-License-Identifier: GPL-3.0-or-later
// Compile-only stub; the real class ships in SecSettings.
package com.android.settings.core;
import android.content.Context;
import com.samsung.android.settings.cube.ControlValue;
public abstract class TogglePreferenceController extends BasePreferenceController {
    public TogglePreferenceController(Context context, String key) { super(context, key); }
    public abstract boolean isChecked();
    public abstract boolean setChecked(boolean checked);
    public ControlValue getValue() { return null; }
    public int getSliceHighlightMenuRes() { return 0; }
}
