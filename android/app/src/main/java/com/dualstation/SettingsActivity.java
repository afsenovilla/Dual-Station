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
        }
    }
}
