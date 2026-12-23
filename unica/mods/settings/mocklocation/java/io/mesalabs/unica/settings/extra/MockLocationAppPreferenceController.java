// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.settings.extra;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.settings.core.BasePreferenceController;
import com.samsung.android.settings.cube.ControlValue;
import com.samsung.android.settings.cube.Controllable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Drop-down under the Mock Location toggle: which app may provide mock locations. */
public class MockLocationAppPreferenceController extends BasePreferenceController
        implements Preference.OnPreferenceChangeListener {

    private ListPreference mPreference;

    public MockLocationAppPreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        return 0;
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        Preference p = screen.findPreference(getPreferenceKey());
        if (!(p instanceof ListPreference)) return;
        mPreference = (ListPreference) p;
        populate();
        mPreference.setOnPreferenceChangeListener(this);
    }

    @Override
    public void updateState(Preference preference) {
        super.updateState(preference);
        // The app list is built once in displayPreference; only refresh the pick.
        if (mPreference != null) mPreference.setValue(MockLocationApps.selected(mContext));
    }

    private void populate() {
        final PackageManager pm = mContext.getPackageManager();
        String picked = MockLocationApps.selected(mContext);

        List<String[]> apps = new ArrayList<String[]>();
        for (PackageInfo pi : MockLocationApps.candidates(mContext)) {
            CharSequence label = pi.applicationInfo.loadLabel(pm);
            apps.add(new String[] {label == null ? pi.packageName : label.toString(), pi.packageName});
        }
        Collections.sort(apps, new Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return a[0].compareToIgnoreCase(b[0]);
            }
        });

        boolean pickedInstalled = picked.isEmpty();
        CharSequence[] entries = new CharSequence[apps.size() + 1];
        CharSequence[] values = new CharSequence[apps.size() + 1];
        entries[0] = string("unica_mock_location_app_none", "None");
        values[0] = "";
        for (int i = 0; i < apps.size(); i++) {
            entries[i + 1] = apps.get(i)[0];
            values[i + 1] = apps.get(i)[1];
            if (apps.get(i)[1].equals(picked)) pickedInstalled = true;
        }
        if (!pickedInstalled) picked = "";

        mPreference.setEntries(entries);
        mPreference.mEntryValues = values;
        mPreference.setValue(picked);
    }

    private String string(String name, String fallback) {
        int id = mContext.getResources().getIdentifier(name, "string", mContext.getPackageName());
        return id != 0 ? mContext.getString(id) : fallback;
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        String pkg = newValue == null ? "" : newValue.toString();
        String previous = MockLocationApps.selected(mContext);
        MockLocationApps.setSelected(mContext, pkg);
        MockLocationApps.applyAsync(mContext, previous.equals(pkg) ? "" : previous);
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
    public ControlValue getValue() {
        return null;
    }

    @Override
    public boolean isControllable() {
        return false;
    }

    @Override
    public Controllable.ControllableType needUserInteraction(Object value) {
        return Controllable.ControllableType.NO_INTERACTION;
    }

    @Override
    public boolean runDefaultAction() {
        return false;
    }

    @Override
    public int getSliceHighlightMenuRes() {
        return 0;
    }
}
