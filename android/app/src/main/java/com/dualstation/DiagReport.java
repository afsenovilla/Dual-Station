// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * On-demand report for problems that don't crash the app (a game hangs, shows garbage, has no sound):
 * device/app info, settings, BIOS files, game, and the tail of this process's log (SwanStation core +
 * frontend), shown as QR + text. An app may read its own log without any permission.
 */
public final class DiagReport {
    public static void show(Activity a, String game, boolean running) {
        show(a, game, running, a.getString(R.string.diag_title), null);
    }

    /** extra: text placed right after the header (e.g. a native crash backtrace), always kept in the QR. */
    public static void show(Activity a, String game, boolean running, String title, String extra) {
        new Thread(() -> {
            StringBuilder head = new StringBuilder();
            head.append("Dual-Station diag ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(new Date())).append('\n');
            head.append(DualStationApp.deviceInfo(a));
            head.append("Settings: ").append(new Prefs(a).summary()).append('\n');
            head.append("Game: ").append(game == null ? "-" : new File(game).getName()).append(running ? String.format(Locale.ROOT,
                    " running, %.1f fps (core %.2f)", NativeLib.getFps(), NativeLib.getCoreFps()) : "").append('\n');
            head.append("BIOS: ");
            File[] bios = BiosFolder.systemDir(a).listFiles();
            if (bios != null) for (File f : bios) head.append(f.getName()).append('(').append(f.length()).append(") ");
            if (extra != null) head.append("\n\n").append(extra.trim());
            head.append("\n\nLog:\n");
            List<String> log = readLog();

            // Fit as many of the latest log lines as possible into the QR.
            String payload = null;
            for (int n = Math.min(log.size(), 300); n >= 0; n = n > 20 ? n - 20 : n - 1) {
                payload = CrashQrPayload.encodeExact(head + String.join("\n", log.subList(log.size() - n, log.size())));
                if (payload != null || n == 0) break;
            }
            if (payload == null) payload = CrashQrPayload.encode(head.toString());
            final String full = head + String.join("\n", log);
            final String p = payload;
            a.runOnUiThread(() -> {
                if (!a.isFinishing()) DualStationApp.showReport(a, title, full, p);
            });
        }).start();
    }

    /** Last lines of this app's log, Dual-Station and SwanStation tags (+ crashes), compact format. */
    static List<String> readLog() {
        List<String> out = new ArrayList<>();
        try {
            Process pr = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "600", "-v", "time",
                    "SwanStation:V", "DualStation:V", "AndroidRuntime:E", "libc:F", "DEBUG:F", "*:S"});
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("---------")) continue;
                    // "11-29 20:41:08.123 I/SwanStation( 1234): msg" -> "20:41:08 I msg"
                    if (line.length() > 19 && line.charAt(2) == '-') {
                        int close = line.indexOf("): ");
                        String lvl = line.substring(19, 20);
                        line = line.substring(6, 14) + " " + lvl + " " + (close > 0 ? line.substring(close + 3) : line.substring(19));
                    }
                    out.add(line);
                }
            }
        } catch (Exception e) {
            out.add("(log unavailable: " + e + ")");
        }
        return out;
    }

    private DiagReport() {}
}
