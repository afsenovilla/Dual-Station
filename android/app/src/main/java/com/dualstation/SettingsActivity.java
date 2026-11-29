// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceFragmentCompat;

public final class SettingsActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b == null)
            getSupportFragmentManager().beginTransaction().replace(android.R.id.content, new Fragment()).commit();
    }

    public static final class Fragment extends PreferenceFragmentCompat {
        @Override public void onCreatePreferences(Bundle b, String rootKey) {
            setPreferencesFromResource(R.xml.settings, rootKey);
            androidx.preference.Preference now = findPreference("check_now");
            if (now != null) {
                try {
                    now.setSummary(getString(R.string.installed_version,
                            requireContext().getPackageManager().getPackageInfo(requireContext().getPackageName(), 0).versionName));
                } catch (Exception ignored) {}
                now.setOnPreferenceClickListener(p -> { UpdateChecker.check(requireActivity(), true); return true; });
            }
        }
    }
}
