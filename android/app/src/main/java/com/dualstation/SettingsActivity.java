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
        /** Auto / device screen / every display that is connected right now (by name, ids change on re-plug). */
        private void fillDisplays(androidx.preference.ListPreference p) {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) requireContext().getSystemService(android.content.Context.DISPLAY_SERVICE);
            java.util.List<CharSequence> names = new java.util.ArrayList<>(), values = new java.util.ArrayList<>();
            names.add(getString(R.string.display_auto)); values.add("auto");
            names.add(getString(R.string.display_device)); values.add("device");
            for (android.view.Display d : OutputController.candidates(dm)) {
                names.add(OutputController.describe(d)); values.add("name:" + d.getName());
            }
            String cur = p.getValue();
            if (cur != null && cur.startsWith("name:") && !values.contains(cur)) {
                names.add(cur.substring(5) + " " + getString(R.string.display_disconnected)); values.add(cur);
            }
            p.setEntries(names.toArray(new CharSequence[0]));
            p.setEntryValues(values.toArray(new CharSequence[0]));
        }

        @Override public void onCreatePreferences(Bundle b, String rootKey) {
            setPreferencesFromResource(R.xml.settings, rootKey);
            androidx.preference.ListPreference out = findPreference("output_display");
            if (out != null) fillDisplays(out);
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
