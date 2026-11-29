// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.Log;
import android.view.Display;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records uncaught Java exceptions (full stack trace, causes included, plus device / display info) in
 * getExternalFilesDir(null)/crash.txt; the next launch shows it with a button to share it.
 * Native crashes (SIGSEGV in the core) are not caught here: use adb logcat for those.
 */
public final class DualStationApp extends Application {
    private static final String TAG = "DualStation";
    public static final String CRASH_FILE = "crash.txt";

    @Override public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                writeCrash(this, thread, ex);
            } catch (Throwable t) {
                Log.e(TAG, "Could not write crash report", t);
            }
            if (previous != null) previous.uncaughtException(thread, ex);
            else System.exit(10);
        });
    }

    private static void writeCrash(Context c, Thread thread, Throwable ex) throws Exception {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("Dual-Station crash " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(new Date()));
        pw.println(deviceInfo(c));
        pw.println("Thread: " + thread.getName());
        pw.println();
        ex.printStackTrace(pw); // includes "Caused by:" chains and suppressed exceptions
        pw.flush();
        File dir = c.getExternalFilesDir(null);
        if (dir == null) dir = c.getFilesDir();
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, CRASH_FILE))) {
            out.write(sw.toString().getBytes(StandardCharsets.UTF_8));
        }
        Log.e(TAG, sw.toString());
    }

    /** App version, device, Android version and every display (id, name, size, flags): useful for any bug report. */
    public static String deviceInfo(Context c) {
        StringBuilder b = new StringBuilder();
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            b.append("App: ").append(pi.versionName).append(" (").append(Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode).append(")\n");
        } catch (Exception ignored) {}
        b.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append("), Android ").append(Build.VERSION.RELEASE)
                .append(" / API ").append(Build.VERSION.SDK_INT).append('\n');
        DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
        if (dm != null) {
            for (Display d : dm.getDisplays()) b.append("Display: ").append(OutputController.describe(d)).append('\n');
            for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
                b.append("  presentation-category: #").append(d.getDisplayId()).append('\n');
        }
        return b.toString();
    }

    /** Shows the report from the previous run, if any. Call from the launcher activity. */
    public static void showPendingCrash(Activity a) {
        File dir = a.getExternalFilesDir(null);
        if (dir == null) dir = a.getFilesDir();
        File f = new File(dir, CRASH_FILE);
        if (!f.exists()) return;
        String text;
        try {
            text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return;
        }
        // Keep the last report around as crash-last.txt, so the dialog only shows once.
        File last = new File(dir, "crash-last.txt");
        last.delete();
        f.renameTo(last);

        TextView tv = new TextView(a);
        tv.setText(text);
        // Selectable text grabs the D-pad (cursor movement) on Android TV; there the ScrollView takes focus instead,
        // so up/down scrolls the report and moving past its end reaches the buttons.
        boolean dpad = MainActivity.isTv(a);
        tv.setTextIsSelectable(!dpad);
        tv.setTextSize(12);
        tv.setPadding(32, 24, 32, 24);
        ScrollView sv = new ScrollView(a);
        sv.addView(tv);
        sv.setFocusable(true);
        sv.setFocusableInTouchMode(false);
        final String report = text;
        final AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle(R.string.crash_title)
                .setView(sv)
                .setPositiveButton(R.string.crash_share, (d, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Dual-Station crash")
                            .putExtra(Intent.EXTRA_TEXT, report);
                    try {
                        a.startActivity(Intent.createChooser(send, a.getString(R.string.crash_share)));
                    } catch (Exception ignored) {}
                })
                .setNegativeButton(R.string.crash_close, null)
                .create();
        dlg.setOnShowListener(d -> {
            // Start on "Share" so a remote/pad can act immediately; up goes back to the report to scroll it.
            android.widget.Button share = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            if (share != null) share.requestFocus();
        });
        dlg.show();
    }
}
