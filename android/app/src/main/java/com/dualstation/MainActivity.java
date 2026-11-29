// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Game library. Works with touch (AYN Thor) and with a D-pad / gamepad on Android TV (Nvidia Shield).
 *
 * Games folder: the system document picker (SAF) where it exists; on Android TV, where it usually doesn't, a
 * built-in browser over plain paths (internal storage and USB drives), which needs "all files" access.
 */
public final class MainActivity extends Activity {
    private static final int REQ_TREE = 1, REQ_BIOS = 2, REQ_PERM = 3;

    /** One entry in the library: a name and how to boot it. */
    private static final class Game {
        final String name;
        final DocumentFile doc, docFolder; // SAF source
        final File file;                   // plain-path source
        Game(String n, DocumentFile d, DocumentFile f) { name = n; doc = d; docFolder = f; file = null; }
        Game(File f) { name = f.getName(); doc = null; docFolder = null; file = f; }
    }

    private Prefs prefs;
    private final List<Game> games = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private TextView info;
    private boolean tv;
    private Runnable afterPermission;

    public static boolean isTv(Context c) {
        UiModeManager ui = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        return (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                || c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        tv = isTv(this);
        setContentView(R.layout.activity_main);
        info = findViewById(R.id.info);
        ListView list = findViewById(R.id.games);
        adapter = new ArrayAdapter<>(this, R.layout.item_game, new ArrayList<>());
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> launch(pos));

        ((Button) findViewById(R.id.btn_folder)).setOnClickListener(v -> pickFolder());
        ((Button) findViewById(R.id.btn_bios)).setOnClickListener(v -> pickBios());
        ((Button) findViewById(R.id.btn_settings)).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        // Also after leaving a game that hung: the log buffer keeps its last lines.
        ((Button) findViewById(R.id.btn_diag)).setOnClickListener(v -> DiagReport.show(this, null, false));
        ((Button) findViewById(R.id.btn_calibration)).setOnClickListener(v ->
                startActivity(new Intent(this, EmulationActivity.class).putExtra(EmulationActivity.EXTRA_CALIBRATION, true)));
        refresh();
        DualStationApp.showPendingCrash(this);
        Session.reportIfInterrupted(this);
        syncBios(false); // pick up BIOS files added to the folder since last time
        UpdateChecker.checkInBackground(this);
        // D-pad: start on the game list if there is something in it, otherwise on "Games folder".
        (games.isEmpty() ? findViewById(R.id.btn_folder) : list).requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        if (afterPermission != null && hasAllFilesAccess()) {
            Runnable r = afterPermission;
            afterPermission = null;
            r.run();
        } else if (prefs.gamesPath() != null) {
            refresh();
        }
    }

    // ------------------------------------------------------------------ pickers
    private boolean hasSafPicker(String action) {
        return !tv && new Intent(action).resolveActivity(getPackageManager()) != null;
    }

    private void pickFolder() {
        if (hasSafPicker(Intent.ACTION_OPEN_DOCUMENT_TREE)) {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE);
            return;
        }
        withAllFilesAccess(() -> FileBrowser.show(this, getString(R.string.pick_folder), true, dir -> {
            prefs.setGamesPath(dir.getAbsolutePath());
            refresh();
        }));
    }

    private void pickBios() {
        if (hasSafPicker(Intent.ACTION_OPEN_DOCUMENT_TREE)) {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_BIOS);
            return;
        }
        withAllFilesAccess(() -> FileBrowser.show(this, getString(R.string.import_bios), true, dir -> {
            prefs.setBiosPath(dir.getAbsolutePath());
            syncBios(true);
        }));
    }

    /** Copies the BIOS images of the chosen folder (in the background) and reports how many it found. */
    private void syncBios(boolean report) {
        new Thread(() -> {
            int n = BiosFolder.sync(this);
            runOnUiThread(() -> {
                if (report) Toast.makeText(this, getString(R.string.bios_found, n), Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void withAllFilesAccess(Runnable r) {
        if (hasAllFilesAccess()) { r.run(); return; }
        afterPermission = r;
        if (Build.VERSION.SDK_INT >= 30) {
            Toast.makeText(this, R.string.need_all_files, Toast.LENGTH_LONG).show();
            Uri pkg = Uri.parse("package:" + getPackageName());
            Intent[] tries = {
                    new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
                    new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)};
            for (Intent i : tries) {
                try { startActivity(i); return; } catch (Exception ignored) {}
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_PERM && hasAllFilesAccess() && afterPermission != null) {
            Runnable r = afterPermission;
            afterPermission = null;
            r.run();
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_TREE && data.getData() != null) {
            Uri tree = data.getData();
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs.setGamesTree(tree.toString());
            prefs.setGamesPath(null);
            refresh();
        } else if (req == REQ_BIOS && data.getData() != null) {
            Uri tree = data.getData();
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs.setBiosTree(tree.toString());
            syncBios(true);
        }
    }

    // ------------------------------------------------------------------ library
    private void refresh() {
        games.clear();
        String path = prefs.gamesPath();
        String tree = prefs.gamesTree();
        if (path != null) {
            scanFiles(new File(path), 0);
        } else if (tree != null) {
            DocumentFile root = DocumentFile.fromTreeUri(this, Uri.parse(tree));
            if (root != null) scanDocs(root, 0);
        }
        games.sort((a, c) -> a.name.compareToIgnoreCase(c.name));
        List<String> names = new ArrayList<>();
        for (Game g : games) names.add(g.name);
        adapter.clear();
        adapter.addAll(names);

        int nb = BiosFolder.installed(this);
        info.setText(getString(R.string.library_info, games.size(), nb));
        findViewById(R.id.empty).setVisibility(games.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static boolean hasCue(String[] names) {
        for (String n : names) if (n != null && n.toLowerCase().endsWith(".cue")) return true;
        return false;
    }

    private void scanDocs(DocumentFile dir, int depth) {
        DocumentFile[] files = dir.listFiles();
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = files[i].isFile() ? files[i].getName() : null;
        boolean cue = hasCue(names);
        for (DocumentFile f : files) {
            if (f.isDirectory() && depth < 3) { scanDocs(f, depth + 1); continue; }
            String n = f.getName();
            if (!f.isFile() || n == null || !GameLauncher.isGame(n)) continue;
            if (cue && n.toLowerCase().endsWith(".bin")) continue; // one entry per disc: hide .bin tracks
            games.add(new Game(n, f, dir));
        }
    }

    private void scanFiles(File dir, int depth) {
        File[] files = dir.listFiles();
        if (files == null) return;
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = files[i].isFile() ? files[i].getName() : null;
        boolean cue = hasCue(names);
        for (File f : files) {
            if (f.isDirectory() && depth < 3) { scanFiles(f, depth + 1); continue; }
            String n = f.getName();
            if (!f.isFile() || !GameLauncher.isGame(n)) continue;
            if (cue && n.toLowerCase().endsWith(".bin")) continue;
            games.add(new Game(f));
        }
    }

    private void launch(int pos) {
        Game g = games.get(pos);
        String path = g.file != null ? g.file.getAbsolutePath() : GameLauncher.prepare(this, g.docFolder, g.doc);
        if (path == null) {
            Toast.makeText(this, R.string.load_failed, Toast.LENGTH_LONG).show();
            return;
        }
        startActivity(new Intent(this, EmulationActivity.class)
                .putExtra(EmulationActivity.EXTRA_GAME, path)
                .putExtra(EmulationActivity.EXTRA_TITLE, g.name));
    }
}
