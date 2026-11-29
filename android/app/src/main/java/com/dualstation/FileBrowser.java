// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Minimal D-pad friendly file/folder browser over plain paths. Used where the system document picker (SAF) is
 * missing, which is the case on many Android TV devices (Nvidia Shield included). Needs "all files" access.
 */
public final class FileBrowser {
    public interface Callback { void picked(File f); }

    /** Storage roots: internal shared storage + every mounted USB drive / SD card. */
    public static List<File> roots(Context c) {
        List<File> r = new ArrayList<>();
        r.add(Environment.getExternalStorageDirectory());
        File[] dirs = c.getExternalFilesDirs(null);
        for (File d : dirs) {
            if (d == null) continue;
            // .../<volume>/Android/data/<pkg>/files -> .../<volume>
            File v = d.getParentFile();
            for (int i = 0; i < 3 && v != null; i++) v = v.getParentFile();
            if (v != null && !r.contains(v) && !v.getAbsolutePath().contains("/emulated/")) r.add(v);
        }
        return r;
    }

    /** pickFolder: true = choose a directory, false = choose a file. */
    public static void show(Activity a, String title, boolean pickFolder, Callback cb) {
        showDir(a, title, null, pickFolder, cb);
    }

    private static void showDir(Activity a, String title, File dir, boolean pickFolder, Callback cb) {
        List<String> labels = new ArrayList<>();
        List<File> targets = new ArrayList<>();
        if (dir == null) {
            for (File r : roots(a)) { labels.add("💾 " + r.getAbsolutePath()); targets.add(r); }
        } else {
            if (pickFolder) { labels.add("✔ " + a.getString(R.string.use_this_folder)); targets.add(dir); }
            labels.add("⬆ .."); targets.add(null);
            File[] list = dir.listFiles();
            if (list != null) {
                Arrays.sort(list, (x, y) -> {
                    if (x.isDirectory() != y.isDirectory()) return x.isDirectory() ? -1 : 1;
                    return x.getName().compareToIgnoreCase(y.getName());
                });
                for (File f : list) {
                    if (f.getName().startsWith(".")) continue;
                    if (f.isDirectory()) { labels.add("📁 " + f.getName()); targets.add(f); }
                    else if (!pickFolder) { labels.add(f.getName()); targets.add(f); }
                }
            }
        }
        final File cur = dir;
        new AlertDialog.Builder(a)
                .setTitle(dir == null ? title : dir.getAbsolutePath())
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    File t = targets.get(which);
                    if (pickFolder && cur != null && which == 0) { cb.picked(cur); return; }
                    if (t == null) {
                        File up = cur.getParentFile();
                        boolean isRoot = roots(a).contains(cur) || up == null;
                        showDir(a, title, isRoot ? null : up, pickFolder, cb);
                    } else if (t.isDirectory()) {
                        showDir(a, title, t, pickFolder, cb);
                    } else {
                        cb.picked(t);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private FileBrowser() {}
}
