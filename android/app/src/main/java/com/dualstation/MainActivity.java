// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Game library: pick a games folder (SAF), import BIOS files, open settings or the calibration pattern. */
public final class MainActivity extends Activity {
    private static final int REQ_TREE = 1, REQ_BIOS = 2;

    private Prefs prefs;
    private final List<DocumentFile> games = new ArrayList<>();
    private final List<DocumentFile> gameFolders = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private TextView info;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);
        info = findViewById(R.id.info);
        ListView list = findViewById(R.id.games);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> launch(pos));

        ((Button) findViewById(R.id.btn_folder)).setOnClickListener(v ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE));
        ((Button) findViewById(R.id.btn_bios)).setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_BIOS);
        });
        ((Button) findViewById(R.id.btn_settings)).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        ((Button) findViewById(R.id.btn_calibration)).setOnClickListener(v ->
                startActivity(new Intent(this, EmulationActivity.class).putExtra(EmulationActivity.EXTRA_CALIBRATION, true)));
        refresh();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_TREE && data.getData() != null) {
            Uri tree = data.getData();
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs.setGamesTree(tree.toString());
            refresh();
        } else if (req == REQ_BIOS) {
            File sys = new File(getFilesDir(), "system");
            int ok = 0;
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++)
                    if (GameLauncher.importFile(this, data.getClipData().getItemAt(i).getUri(), sys)) ok++;
            } else if (data.getData() != null && GameLauncher.importFile(this, data.getData(), sys)) {
                ok++;
            }
            Toast.makeText(this, getString(R.string.bios_imported, ok), Toast.LENGTH_SHORT).show();
            refresh();
        }
    }

    private void refresh() {
        games.clear();
        gameFolders.clear();
        List<String> names = new ArrayList<>();
        String tree = prefs.gamesTree();
        if (tree != null) {
            DocumentFile root = DocumentFile.fromTreeUri(this, Uri.parse(tree));
            if (root != null) scan(root, 0);
        }
        // Prefer one entry per disc: hide .bin tracks when a .cue sits next to them.
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < games.size(); i++) order.add(i);
        Collections.sort(order, (a, c) -> games.get(a).getName().compareToIgnoreCase(games.get(c).getName()));
        List<DocumentFile> g2 = new ArrayList<>(), f2 = new ArrayList<>();
        for (int i : order) { g2.add(games.get(i)); f2.add(gameFolders.get(i)); names.add(games.get(i).getName()); }
        games.clear(); games.addAll(g2);
        gameFolders.clear(); gameFolders.addAll(f2);
        adapter.clear();
        adapter.addAll(names);

        File[] bios = new File(getFilesDir(), "system").listFiles();
        int nb = bios == null ? 0 : bios.length;
        info.setText(getString(R.string.library_info, games.size(), nb));
        findViewById(R.id.empty).setVisibility(games.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void scan(DocumentFile dir, int depth) {
        DocumentFile[] files = dir.listFiles();
        boolean hasCue = false;
        for (DocumentFile f : files)
            if (f.isFile() && f.getName() != null && f.getName().toLowerCase().endsWith(".cue")) hasCue = true;
        for (DocumentFile f : files) {
            if (f.isDirectory() && depth < 3) { scan(f, depth + 1); continue; }
            String n = f.getName();
            if (!f.isFile() || n == null || !GameLauncher.isGame(n)) continue;
            if (hasCue && n.toLowerCase().endsWith(".bin")) continue;
            games.add(f);
            gameFolders.add(dir);
        }
    }

    private void launch(int pos) {
        DocumentFile g = games.get(pos);
        String path = GameLauncher.prepare(this, gameFolders.get(pos), g);
        if (path == null) {
            Toast.makeText(this, R.string.load_failed, Toast.LENGTH_LONG).show();
            return;
        }
        startActivity(new Intent(this, EmulationActivity.class)
                .putExtra(EmulationActivity.EXTRA_GAME, path)
                .putExtra(EmulationActivity.EXTRA_TITLE, g.getName()));
    }
}
