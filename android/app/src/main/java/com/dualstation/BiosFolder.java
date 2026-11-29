// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The user's BIOS folder. Every file in it with a PlayStation BIOS size is copied into the core's system
 * directory; the core then picks, at each boot, the image whose hash matches the game's region (its BIOS
 * path options are left empty = auto-detect, with OpenBIOS as the last resort).
 */
public final class BiosFolder {
    private static final String TAG = "DualStation";
    // core/src/core/bios.h: BIOS_SIZE, BIOS_SIZE_PS2, BIOS_SIZE_PS3
    private static final long[] SIZES = {0x80000, 0x400000, 0x3E66F0};

    private static boolean biosSize(long n) {
        for (long s : SIZES) if (n == s) return true;
        return false;
    }

    public static File systemDir(Context c) {
        File d = new File(c.getFilesDir(), "system");
        d.mkdirs();
        return d;
    }

    /** Copies new/changed BIOS images from the chosen folder. Returns how many BIOS images the folder has. */
    public static int sync(Context c) {
        Prefs p = new Prefs(c);
        File dst = systemDir(c);
        int found = 0;
        try {
            if (p.biosPath() != null) {
                File[] files = new File(p.biosPath()).listFiles();
                if (files != null) for (File f : files) {
                    if (!f.isFile() || !biosSize(f.length())) continue;
                    found++;
                    File out = new File(dst, f.getName());
                    if (out.length() == f.length()) continue;
                    try (InputStream in = new FileInputStream(f)) { copy(in, out); }
                }
            } else if (p.biosTree() != null) {
                DocumentFile root = DocumentFile.fromTreeUri(c, Uri.parse(p.biosTree()));
                if (root != null) for (DocumentFile f : root.listFiles()) {
                    if (!f.isFile() || f.getName() == null || !biosSize(f.length())) continue;
                    found++;
                    File out = new File(dst, f.getName());
                    if (out.length() == f.length()) continue;
                    try (InputStream in = c.getContentResolver().openInputStream(f.getUri())) {
                        if (in != null) copy(in, out);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "BIOS sync failed: " + e);
        }
        return found;
    }

    /** BIOS images currently available to the core. */
    public static int installed(Context c) {
        int n = 0;
        File[] fs = systemDir(c).listFiles();
        if (fs != null) for (File f : fs) if (biosSize(f.length())) n++;
        return n;
    }

    private static void copy(InputStream in, File out) throws Exception {
        File tmp = new File(out.getPath() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
        }
        if (!tmp.renameTo(out)) throw new Exception("rename failed: " + out);
    }

    private BiosFolder() {}
}
