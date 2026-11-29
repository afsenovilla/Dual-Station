// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.util.Log;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a SAF document into a plain file path the core can open, without needing "all files" access.
 *
 * Every file of the game's folder is opened through the Storage Access Framework and exposed as a symlink
 * <code>cache/launch/&lt;name&gt; -&gt; /proc/self/fd/&lt;fd&gt;</code>. The core opens the symlinks like normal
 * files, so a .cue still finds its .bin tracks by relative name. Descriptors stay open while the game runs.
 */
public final class GameLauncher {
    private static final String TAG = "DualStation";
    private static final int MAX_FILES = 64;
    private static final List<ParcelFileDescriptor> open = new ArrayList<>();

    public static final String[] EXTENSIONS = {".cue", ".chd", ".pbp", ".m3u", ".iso", ".img", ".bin", ".ecm", ".mds", ".exe", ".psexe"};

    public static boolean isGame(String name) {
        String n = name.toLowerCase();
        for (String e : EXTENSIONS) if (n.endsWith(e)) return true;
        return false;
    }

    /** Prepares the launch directory for {@code game} (a file inside {@code folder}) and returns the path to boot. */
    public static synchronized String prepare(Context ctx, DocumentFile folder, DocumentFile game) {
        release();
        File dir = new File(ctx.getCacheDir(), "launch");
        deleteRecursive(dir);
        dir.mkdirs();
        String target = null;
        int n = 0;
        for (DocumentFile f : folder.listFiles()) {
            if (!f.isFile() || f.getName() == null || n >= MAX_FILES) continue;
            try {
                ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(f.getUri(), "r");
                if (pfd == null) continue;
                open.add(pfd);
                File link = new File(dir, f.getName());
                Os.symlink("/proc/self/fd/" + pfd.getFd(), link.getAbsolutePath());
                n++;
                if (f.getUri().equals(game.getUri())) target = link.getAbsolutePath();
            } catch (Exception e) {
                Log.w(TAG, "Cannot open " + f.getName() + ": " + e);
            }
        }
        return target;
    }

    public static synchronized void release() {
        for (ParcelFileDescriptor p : open) {
            try { p.close(); } catch (Exception ignored) {}
        }
        open.clear();
    }

    /** Copies a SAF document (BIOS image) into the core's system directory. */
    public static boolean importFile(Context ctx, Uri uri, File dstDir) {
        String name = "file".equals(uri.getScheme()) ? uri.getLastPathSegment() : null;
        if (name == null) {
            DocumentFile d = DocumentFile.fromSingleUri(ctx, uri);
            name = d != null && d.getName() != null ? d.getName() : "bios.bin";
        }
        dstDir.mkdirs();
        try (java.io.InputStream in = ctx.getContentResolver().openInputStream(uri);
             java.io.OutputStream out = new java.io.FileOutputStream(new File(dstDir, name))) {
            if (in == null) return false;
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "BIOS import failed: " + e);
            return false;
        }
    }

    private static void deleteRecursive(File f) {
        File[] c = f.listFiles();
        if (c != null) for (File x : c) deleteRecursive(x);
        f.delete();
    }

    private GameLauncher() {}
}
