// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

/**
 * Runs a game (or the calibration pattern) and sends the 1920x1080 picture to the HDMI display if present.
 * The built-in screen then shows a status panel (and the pause menu); otherwise the picture is shown locally.
 *
 * Hotkeys (hold Select on the gamepad):  L1/R1 separation -/+   L2/R2 convergence -/+   Square (X) swap eyes
 *                         Triangle (Y) cycle 2D / SBS same frame / SBS 3D   D-pad up/down save/load state
 *                         Start pause menu.  Back, or a TV remote's OK / menu / play-pause, also opens it; a remote never reaches the game.
 */
public final class EmulationActivity extends Activity implements OutputController.ContentFactory {
    public static final String EXTRA_GAME = "game";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_CALIBRATION = "calibration";

    private Prefs prefs;
    private OutputController output;
    private final InputMapper input = new InputMapper();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean calibration;
    private boolean running;
    private String title = "";
    private String gamePath;

    private SbsOverlay overlay;
    private CalibrationView calibView;
    private TextView status;

    // hotkeys
    private boolean selectHeld, comboUsed;
    private int comboSuppressed;
    private int prevAnalog;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        calibration = getIntent().getBooleanExtra(EXTRA_CALIBRATION, false);
        gamePath = getIntent().getStringExtra(EXTRA_GAME);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null) title = calibration ? getString(R.string.calibration) : "";

        setContentView(R.layout.activity_emulation);
        OutputController.hideSystemBars(getWindow());
        status = findViewById(R.id.status);
        FrameLayout container = findViewById(R.id.local_container);
        output = new OutputController(this, container, findViewById(R.id.external_panel), this);

        if (!calibration) {
            File sys = new File(getFilesDir(), "system");
            File save = new File(getExternalFilesDir(null), "saves");
            sys.mkdirs();
            save.mkdirs();
            NativeLib.installCrashHandler(Session.nativeCrashFile(this).getAbsolutePath());
            Session.begin(this, gamePath, title);
            NativeLib.setDirectories(sys.getAbsolutePath(), save.getAbsolutePath());
            prefs.applyCoreOptions();
            prefs.applyToNative();
            if (!NativeLib.startGame(gamePath)) {
                Session.end(this);
                Toast.makeText(this, R.string.load_failed, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            running = true;
        }
        output.start();
        if (running) {
            boolean pal = NativeLib.getCoreFps() < 55.0;
            output.setPreferredRefresh(pal && prefs.pal50Hz() ? 50f : 60f);
        }
        handler.post(statusTick);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (output != null) output.stop();
        if (running) {
            NativeLib.setSurface(null);
            NativeLib.stopGame();
            running = false;
        }
        if (!calibration) GameLauncher.release();
        if (!calibration) Session.end(this); // clean exit: no "interrupted session" report next time
        super.onDestroy();
    }

    @Override protected void onPause() {
        super.onPause();
        if (running) NativeLib.setPaused(true);
    }

    @Override protected void onResume() {
        super.onResume();
        OutputController.hideSystemBars(getWindow());
        refreshOutputConfig(); // settings may have changed in SettingsActivity
        if (output != null) output.refresh(); // output display setting may have changed
        if (running) NativeLib.setPaused(false);
    }

    // ------------------------------------------------------------------ output content
    @Override public View create(Context ctx) {
        FrameLayout root = new FrameLayout(ctx);
        root.setBackgroundColor(0xff000000);
        if (calibration) {
            calibView = new CalibrationView(ctx);
            root.addView(calibView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            SurfaceView sv = new SurfaceView(ctx);
            // Always render the final 1920x1080 frame; the display hardware scales if the panel differs.
            sv.getHolder().setFixedSize(OutputController.OUT_W, OutputController.OUT_H);
            sv.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder h) {}
                @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { NativeLib.setSurface(h.getSurface()); }
                @Override public void surfaceDestroyed(SurfaceHolder h) { NativeLib.setSurface(null); }
            });
            root.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        overlay = new SbsOverlay(ctx);
        root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refreshOutputConfig();
        return root;
    }

    @Override public void destroyed() {
        if (!calibration) NativeLib.setSurface(null);
        overlay = null;
        calibView = null;
    }

    @Override public void onTargetChanged(boolean external, Display display) {
        String name = display != null ? display.getName() : "?";
        osd(external ? getString(R.string.output_external, name) : getString(R.string.output_internal));
        // Short reminder where the hotkeys are (also on the TV, which has no other place showing them).
        handler.postDelayed(() -> osd(getString(R.string.hotkeys_hint)), 2800);
    }

    private void refreshOutputConfig() {
        int mode = prefs.outputMode();
        boolean sbs = mode != NativeLib.OUTPUT_2D;
        if (overlay != null) overlay.setSbs(sbs);
        if (calibView != null) calibView.configure(sbs, prefs.swapEyes(), prefs.widescreen());
        if (running) prefs.applyToNative();
    }

    private void osd(String msg) {
        if (overlay != null) overlay.show(msg, 2500);
        if (status != null) status.setText(msg);
    }

    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            TextView info = findViewById(R.id.external_info);
            if (info != null) {
                String[] modes = getResources().getStringArray(R.array.output_mode_names);
                info.setText(String.format(Locale.ROOT, "%s\n\n%s\n%s: %.2f px · %s: %d%% · %s: %.0f\n%s%s",
                        title, modes[prefs.outputMode()],
                        getString(R.string.separation), prefs.separation(),
                        getString(R.string.intensity), Math.round(prefs.intensity() * 100),
                        getString(R.string.convergence), prefs.convergence(),
                        prefs.swapEyes() ? getString(R.string.eyes_swapped) + "\n" : "",
                        running ? String.format(Locale.ROOT, "%.1f FPS", NativeLib.getFps()) : ""));
            }
            handler.postDelayed(this, 500);
        }
    };

    // ------------------------------------------------------------------ input
    private static boolean isGamepad(InputDevice d) {
        if (d == null) return false;
        int s = d.getSources();
        // A TV remote (Shield remote) is only SOURCE_DPAD/KEYBOARD: it never plays, it only drives the menus.
        return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private static boolean isMenuKey(int code) {
        return code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_MODE || code == KeyEvent.KEYCODE_MENU
                || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_DPAD_CENTER;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent ev) {
        int code = ev.getKeyCode();
        // Back / Home-of-pad / remote menu, play-pause or OK: pause menu (shown on the console screen, or on the TV).
        if (isMenuKey(code)) {
            if (ev.getAction() == KeyEvent.ACTION_UP && ev.getRepeatCount() == 0) openMenu();
            return true;
        }
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE)
            return super.dispatchKeyEvent(ev);

        int bit = InputMapper.keyToBit(code);
        if (bit < 0 || !isGamepad(ev.getDevice())) return super.dispatchKeyEvent(ev);
        if (ev.getRepeatCount() > 0) return true;
        boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;
        int port = input.portFor(ev.getDevice());

        if (port == 0) {
            if (bit == InputMapper.SELECT) {
                if (down) { selectHeld = true; comboUsed = false; }
                else {
                    selectHeld = false;
                    if (!comboUsed) tapSelect();
                }
                updateSuppression();
                input.setButton(port, bit, down);
                return true;
            }
            if (selectHeld && down) {
                if (hotkey(bit)) {
                    comboUsed = true;
                    comboSuppressed |= 1 << bit;
                    updateSuppression();
                }
            } else if (!down && (comboSuppressed & (1 << bit)) != 0) {
                comboSuppressed &= ~(1 << bit);
                updateSuppression();
            }
        }
        input.setButton(port, bit, down);
        return true;
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (isGamepad(ev.getDevice()) && ev.getAction() == MotionEvent.ACTION_MOVE) {
            input.onMotion(ev);
            int port = input.portFor(ev.getDevice());
            if (port == 0) {
                int now = input.analogBits(0);
                int pressed = now & ~prevAnalog;
                int released = prevAnalog & ~now;
                prevAnalog = now;
                for (int bit = 0; bit < 16; bit++) {
                    if ((pressed & (1 << bit)) != 0 && selectHeld && hotkey(bit)) { comboUsed = true; comboSuppressed |= 1 << bit; }
                    if ((released & (1 << bit)) != 0) comboSuppressed &= ~(1 << bit);
                }
                updateSuppression();
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    private void updateSuppression() {
        input.setSuppressed((selectHeld ? (1 << InputMapper.SELECT) : 0) | comboSuppressed);
    }

    /** Select pressed and released alone: deliver a short Select press to the game. */
    private void tapSelect() {
        if (!running) return;
        input.setSuppressed(comboSuppressed);
        input.setButton(0, InputMapper.SELECT, true);
        handler.postDelayed(() -> input.setButton(0, InputMapper.SELECT, false), 100);
    }

    private boolean hotkey(int bit) {
        switch (bit) {
            case InputMapper.L: adjustSeparation(-Prefs.SEP_STEP); return true;
            case InputMapper.R: adjustSeparation(+Prefs.SEP_STEP); return true;
            case InputMapper.L2: adjustConvergence(-Prefs.CONV_STEP); return true;
            case InputMapper.R2: adjustConvergence(+Prefs.CONV_STEP); return true;
            case InputMapper.Y: // Square
                prefs.setSwapEyes(!prefs.swapEyes());
                refreshOutputConfig();
                osd(getString(prefs.swapEyes() ? R.string.eyes_swapped : R.string.eyes_normal));
                return true;
            case InputMapper.X: { // Triangle
                int m = (prefs.outputMode() + 1) % 3;
                prefs.setOutputMode(m);
                refreshOutputConfig();
                osd(getResources().getStringArray(R.array.output_mode_names)[m]);
                return true;
            }
            case InputMapper.UP: if (running) { saveState(); return true; } return false;
            case InputMapper.DOWN: if (running) { loadState(); return true; } return false;
            case InputMapper.START: openMenu(); return true;
            default: return false;
        }
    }

    private void adjustSeparation(float d) {
        prefs.setSeparation(prefs.separation() + d);
        refreshOutputConfig();
        osd(String.format(Locale.ROOT, "%s: %.2f px", getString(R.string.separation), prefs.separation()));
    }

    private void adjustConvergence(float d) {
        prefs.setConvergence(prefs.convergence() + d);
        refreshOutputConfig();
        osd(String.format(Locale.ROOT, "%s: %.0f", getString(R.string.convergence), prefs.convergence()));
    }

    // ------------------------------------------------------------------ states / menu
    private File stateFile() {
        File dir = new File(getExternalFilesDir(null), "states");
        dir.mkdirs();
        String base = new File(gamePath).getName().replaceAll("[^A-Za-z0-9._ -]", "_");
        return new File(dir, base + ".state");
    }

    private void saveState() {
        NativeLib.saveState(stateFile().getAbsolutePath());
        osd(getString(R.string.state_saved));
    }

    private void loadState() {
        if (!stateFile().exists()) { osd(getString(R.string.state_missing)); return; }
        NativeLib.loadState(stateFile().getAbsolutePath());
        osd(getString(R.string.state_loaded));
    }

    private void openMenu() {
        input.clear();
        selectHeld = false;
        comboSuppressed = 0;
        updateSuppression();
        if (running) NativeLib.setPaused(true);
        String[] items = running ? getResources().getStringArray(R.array.pause_menu)
                : new String[]{getString(R.string.menu_swap), getString(R.string.menu_settings), getString(R.string.menu_hotkeys), getString(R.string.menu_diag), getString(R.string.menu_exit)};
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(items, (d, which) -> {
                    if (!running) which = new int[]{4, 5, 8, 9, 7}[which];
                    switch (which) {
                        case 0: break; // continue
                        case 1: saveState(); break;
                        case 2: loadState(); break;
                        case 3: NativeLib.reset(); break;
                        case 4: prefs.setSwapEyes(!prefs.swapEyes()); refreshOutputConfig(); break;
                        case 5: startActivity(new Intent(this, SettingsActivity.class)); break;
                        case 6: startActivity(new Intent(this, EmulationActivity.class).putExtra(EXTRA_CALIBRATION, true)); break;
                        case 7: finish(); break;
                        case 9: handler.post(() -> DiagReport.show(this, gamePath, running)); break;
                        case 8:
                            // Posted so the menu's own dismiss (which unpauses) runs first.
                            handler.post(() -> {
                                if (running) NativeLib.setPaused(true);
                                new AlertDialog.Builder(this).setTitle(R.string.hotkeys_title)
                                        .setMessage(R.string.hotkeys_full).setPositiveButton(android.R.string.ok, null)
                                        .setOnDismissListener(x -> { if (running) NativeLib.setPaused(false); })
                                        .show();
                            });
                            break;
                    }
                })
                .setOnDismissListener(d -> {
                    refreshOutputConfig();
                    if (running) NativeLib.setPaused(false);
                    OutputController.hideSystemBars(getWindow());
                })
                .show();
    }
}
