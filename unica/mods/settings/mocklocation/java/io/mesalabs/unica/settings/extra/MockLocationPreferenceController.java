// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.settings.extra;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import com.android.settings.core.TogglePreferenceController;
import com.samsung.android.settings.cube.Controllable;

/**
 * UN1CA Mock Location toggle. services.jar patches 0007/0008 read
 * Settings.System "unica_mock_location"; this also grants the picked mock app
 * its AppOps permission (see MockLocationApps). The dashboard quick toggle
 * drives this controller by reflection, so both paths grant the same way.
 */
public class MockLocationPreferenceController extends TogglePreferenceController {

    public MockLocationPreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        return 0;
    }

    @Override
    public boolean isChecked() {
        return MockLocationApps.isEnabled(mContext);
    }

    @Override
    public boolean setChecked(boolean checked) {
        boolean ok = Settings.System.putInt(mContext.getContentResolver(),
                MockLocationApps.KEY_ENABLED, checked ? 1 : 0);
        MockLocationApps.applyAsync(mContext);
        return ok;
    }

    @Override
    public boolean isControllable() {
        return true;
    }

    @Override
    public Intent getLaunchIntent() {
        return null;
    }

    @Override
    public String getStatusText() {
        return null;
    }

    @Override
    public Controllable.ControllableType needUserInteraction(Object value) {
        return Controllable.ControllableType.NO_INTERACTION;
    }

    @Override
    public boolean runDefaultAction() {
        return false;
    }
}
