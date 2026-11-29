// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks GitHub Releases for a newer build and offers to download and install it in-app (PackageInstaller,
 * so it also works on Android TV where there may be no browser).
 *
 * Every release published by CI carries "versionCode: N" in its notes (N = CI run number = the APK's
 * versionCode); a release is newer when its N is greater than the installed one.
 */
public final class UpdateChecker {
    private static final String TAG = "DualStation";
    private static final String API = "https://api.github.com/repos/afsenovilla/Dual-Station/releases?per_page=10";
    private static final String ACTION_INSTALL = "com.dualstation.INSTALL_STATUS";
    // Every launch, but not more than once every 10 minutes (GitHub's anonymous API limit is 60 requests/hour).
    private static final long MIN_INTERVAL_MS = 10 * 60 * 1000L;
    private static final Pattern CODE = Pattern.compile("versionCode:\\s*(\\d+)");

    private static final class Release {
        String name, apkUrl, notes;
        long code;
        boolean pre;
    }

    /** Automatic check (at most every few hours, if enabled in settings). */
    public static void checkInBackground(Activity a) {
        Prefs p = new Prefs(a);
        if (!p.checkUpdates()) return;
        long last = p.raw().getLong("update_last_check", 0);
        if (System.currentTimeMillis() - last < MIN_INTERVAL_MS) return;
        check(a, false);
    }

    /** interactive: also report "up to date" and errors. */
    public static void check(Activity a, boolean interactive) {
        final boolean betas = new Prefs(a).includeBetas();
        final long installed = installedCode(a);
        new Thread(() -> {
            Release best = null;
            String error = null;
            try {
                JSONArray arr = new JSONArray(new String(get(API), "UTF-8"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.getJSONObject(i);
                    if (r.optBoolean("draft")) continue;
                    boolean pre = r.optBoolean("prerelease");
                    if (pre && !betas) continue;
                    Matcher m = CODE.matcher(r.optString("body", ""));
                    if (!m.find()) continue;
                    long code = Long.parseLong(m.group(1));
                    String apk = null;
                    JSONArray assets = r.optJSONArray("assets");
                    for (int j = 0; assets != null && j < assets.length(); j++) {
                        JSONObject as = assets.getJSONObject(j);
                        if (as.optString("name").endsWith(".apk")) { apk = as.optString("browser_download_url"); break; }
                    }
                    if (apk == null) continue;
                    if (best == null || code > best.code) {
                        best = new Release();
                        best.name = r.optString("name", r.optString("tag_name"));
                        best.code = code;
                        best.pre = pre;
                        best.apkUrl = apk;
                        best.notes = r.optString("body", "");
                    }
                }
            } catch (Exception e) {
                error = e.toString();
                Log.w(TAG, "Update check failed: " + e);
            }
            if (error == null) // only a successful check counts for the interval
                new Prefs(a).raw().edit().putLong("update_last_check", System.currentTimeMillis()).apply();
            final Release found = best;
            final String err = error;
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (found != null && found.code > installed) offer(a, found);
                else if (interactive)
                    Toast.makeText(a, err != null ? a.getString(R.string.update_error) : a.getString(R.string.update_none),
                            Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private static long installedCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return Long.MAX_VALUE;
        }
    }

    private static void offer(Activity a, Release r) {
        String notes = r.notes.replaceAll("versionCode:\\s*\\d+", "").trim();
        if (notes.length() > 600) notes = notes.substring(0, 600) + "…";
        new AlertDialog.Builder(a)
                .setTitle(a.getString(R.string.update_available, r.name))
                .setMessage(notes)
                .setPositiveButton(R.string.update_install, (d, w) -> downloadAndInstall(a, r))
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    private static void downloadAndInstall(Activity a, Release r) {
        Toast.makeText(a, R.string.update_downloading, Toast.LENGTH_LONG).show();
        new Thread(() -> {
            try {
                PackageInstaller pi = a.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(a.getPackageName());
                int id = pi.createSession(params);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    HttpURLConnection c = open(r.apkUrl);
                    try (InputStream in = c.getInputStream(); OutputStream out = s.openWrite("app.apk", 0, -1)) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        s.fsync(out);
                    } finally {
                        c.disconnect();
                    }
                    registerStatusReceiver(a.getApplicationContext());
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent pend = PendingIntent.getBroadcast(a, id,
                            new Intent(ACTION_INSTALL).setPackage(a.getPackageName()), flags);
                    s.commit(pend.getIntentSender());
                }
            } catch (Exception e) {
                Log.w(TAG, "Update install failed: " + e);
                new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(a, a.getString(R.string.update_error), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static boolean receiverRegistered;

    private static synchronized void registerStatusReceiver(Context app) {
        if (receiverRegistered) return;
        receiverRegistered = true;
        BroadcastReceiver rx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    // The system asks the user to confirm (and, the first time, to allow installs from this app).
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } else if (status != PackageInstaller.STATUS_SUCCESS) {
                    String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    Log.w(TAG, "Update install status " + status + ": " + msg);
                    Toast.makeText(c, c.getString(R.string.update_error) + (msg != null ? "\n" + msg : ""),
                            Toast.LENGTH_LONG).show();
                }
            }
        };
        IntentFilter f = new IntentFilter(ACTION_INSTALL);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(rx, f);
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "Dual-Station-Android");
        return c;
    }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private UpdateChecker() {}
}
