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

    /** Black-on-white QR, quiet zone included, nearest-neighbour scaled (sharp edges for cameras). */
    static android.graphics.Bitmap qrBitmap(String payload) {
        try {
            java.util.Map<com.google.zxing.EncodeHintType, Object> h = new java.util.HashMap<>();
            h.put(com.google.zxing.EncodeHintType.ERROR_CORRECTION, com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L);
            h.put(com.google.zxing.EncodeHintType.MARGIN, 4);
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter()
                    .encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, h);
            int n = m.getWidth(), scale = Math.max(1, 1024 / n), size = n * scale;
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++)
                for (int x = 0; x < size; x++)
                    px[y * size + x] = m.get(x / scale, y / scale) ? 0xff000000 : 0xffffffff;
            return android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            Log.w(TAG, "QR failed: " + e);
            return null;
        }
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
        Session.end(a); // the Java crash report covers that session; don't show a second one

        showReport(a, a.getString(R.string.crash_title), text, CrashQrPayload.encode(text));
    }

    /** Report dialog: QR (photo-friendly) + scrollable text + Share. Works with touch and D-pad. */
    public static void showReport(Activity a, String title, String text, String payload) {
        TextView tv = new TextView(a);
        tv.setText(text);
        // Selectable text grabs the D-pad (cursor movement) on Android TV; there the ScrollView takes focus instead,
        // so up/down scrolls the report and moving past its end reaches the buttons.
        boolean dpad = MainActivity.isTv(a);
        tv.setTextIsSelectable(!dpad);
        tv.setTextSize(12);
        tv.setPadding(32, 24, 32, 24);
        // QR with the (compressed, trimmed) report: a photo of the TV is enough to send it.
        android.widget.LinearLayout box = new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.graphics.Bitmap qr = qrBitmap(payload);
        if (qr != null) {
            android.widget.ImageView iv = new android.widget.ImageView(a);
            iv.setImageBitmap(qr);
            iv.setAdjustViewBounds(true);
            iv.setBackgroundColor(0xffffffff);
            int side = (int) (Math.min(a.getResources().getDisplayMetrics().widthPixels,
                    a.getResources().getDisplayMetrics().heightPixels) * 0.55f);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(side, side);
            lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            lp.topMargin = 16;
            box.addView(iv, lp);
            TextView hint = new TextView(a);
            hint.setText(R.string.crash_qr_hint);
            hint.setGravity(android.view.Gravity.CENTER);
            hint.setPadding(32, 8, 32, 8);
            box.addView(hint);
        }
        box.addView(tv);
        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        sv.setFocusable(true);
        sv.setFocusableInTouchMode(false);
        final String report = text;
        final AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle(title)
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
