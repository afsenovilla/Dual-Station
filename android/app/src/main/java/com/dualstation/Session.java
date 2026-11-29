// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Marks a running game. If the process dies without a clean exit (native crash in the core, killed by the
 * system, watchdog...), the marker is still there at the next launch and the library shows a report on its own:
 * the native crash record (if any) plus the tail of the log of the previous process (same app = readable).
 */
public final class Session {
    private static File dir(android.content.Context c) {
        File d = c.getExternalFilesDir(null);
        if (d == null) d = c.getFilesDir();
        d.mkdirs();
        return d;
    }

    static File marker(android.content.Context c) { return new File(dir(c), "session.txt"); }
    public static File nativeCrashFile(android.content.Context c) { return new File(dir(c), "native_crash.txt"); }

    public static void begin(android.content.Context c, String game, String title) {
        nativeCrashFile(c).delete();
        try (FileOutputStream o = new FileOutputStream(marker(c))) {
            o.write(("Game: " + (title != null ? title : new File(game).getName()) + "\nStarted: "
                    + new java.util.Date() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    public static void end(android.content.Context c) { marker(c).delete(); }

    /** Called by the library at start-up; shows the report of an interrupted session, once. */
    public static void reportIfInterrupted(Activity a) {
        File m = marker(a);
        if (!m.exists()) return;
        String extra = read(m);
        File nc = nativeCrashFile(a);
        if (nc.exists()) {
            extra += "\n" + read(nc);
            File last = new File(dir(a), "native_crash-last.txt");
            last.delete();
            nc.renameTo(last);
        } else {
            extra += "\n(no native crash record: the process was killed, hung or ran out of memory)\n";
        }
        m.delete();
        DiagReport.show(a, null, false, a.getString(R.string.session_interrupted), extra);
    }

    private static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); } catch (Exception e) { return ""; }
    }

    private Session() {}
}
