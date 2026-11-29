// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Decides where the picture goes: an external (HDMI) display through a {@link Presentation} when one is
 * connected, otherwise the activity's own window. The output content is a 1920x1080 view tree created by
 * {@link ContentFactory}; it is re-created whenever the target display changes (HDMI hot-plug).
 */
public final class OutputController implements DisplayManager.DisplayListener {
    public interface ContentFactory {
        /** Creates the output view tree for the given context (Presentation or Activity). */
        View create(Context ctx);
        /** Called just before the previous content is detached. */
        void destroyed();
        /** Called with true when output goes to an external display, false for the built-in one. */
        void onTargetChanged(boolean external, Display display);
    }

    public static final int OUT_W = 1920, OUT_H = 1080;

    private final Activity activity;
    private final ViewGroup localContainer;
    private final View localPlaceholder;
    private final ContentFactory factory;
    private final DisplayManager dm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private GamePresentation presentation;
    private View localContent;
    private float preferredRefresh = 60f;

    public OutputController(Activity a, ViewGroup localContainer, View localPlaceholder, ContentFactory f) {
        this.activity = a;
        this.localContainer = localContainer;
        this.localPlaceholder = localPlaceholder;
        this.factory = f;
        this.dm = (DisplayManager) a.getSystemService(Context.DISPLAY_SERVICE);
    }

    public void start() {
        for (Display d : dm.getDisplays()) bootDisplays.add(d.getDisplayId());
        dm.registerDisplayListener(this, handler);
        update();
    }

    public void stop() {
        dm.unregisterDisplayListener(this);
        detach();
    }

    public boolean isExternal() { return presentation != null; }

    /** 60 Hz normally; 50 Hz for PAL games if the user enabled it. Re-applies the mode on the HDMI display. */
    public void setPreferredRefresh(float hz) {
        preferredRefresh = hz;
        if (presentation != null)
            presentation.applyMode(hz);
        else if (localIsTv())
            applyDisplayMode(activity.getWindow(), activity.getWindowManager().getDefaultDisplay(), hz);
    }

    /** On Android TV the built-in display *is* the HDMI output, so it gets the 1080p mode too. */
    private boolean localIsTv() { return MainActivity.isTv(activity); }

    // ------------------------------------------------------------------ output display selection
    /** Displays present when this controller started (built-in panels); hot-plugged ones are not in here. */
    private final java.util.Set<Integer> bootDisplays = new java.util.HashSet<>();
    private final java.util.Set<Integer> hotAdded = new java.util.HashSet<>();

    /** "id #2 'HDMI Screen' 1920x1080@60.0 flags=0x…" for logs, crash reports and the settings list. */
    public static String describe(Display d) {
        Display.Mode m = d.getMode();
        return String.format(java.util.Locale.ROOT, "#%d '%s' %dx%d@%.1f flags=0x%x%s", d.getDisplayId(), d.getName(),
                m.getPhysicalWidth(), m.getPhysicalHeight(), m.getRefreshRate(), d.getFlags(),
                d.getDisplayId() == Display.DEFAULT_DISPLAY ? " (default)" : "");
    }

    static boolean nameLooksExternal(String n) {
        n = n == null ? "" : n.toLowerCase(java.util.Locale.ROOT);
        return n.contains("hdmi") || n.contains("displayport") || n.contains(" dp") || n.startsWith("dp")
                || n.contains("usb") || n.contains("external") || n.contains("externa") || n.contains("wifi")
                || n.contains("cast") || n.contains("miracast");
    }

    static boolean nameLooksInternal(String n) {
        n = n == null ? "" : n.toLowerCase(java.util.Locale.ROOT);
        return n.contains("built-in") || n.contains("builtin") || n.contains("internal") || n.contains("interna")
                || n.contains("secondary") || n.contains("sub") || n.contains("dsi") || n.contains("lcd")
                || n.contains("panel");
    }

    /** True for TV-like modes: 16:9 (±3%) and at least 1280x720. The Thor's lower panel (1240x1080) is not. */
    static boolean modeLooksTv(Display d) {
        for (Display.Mode m : d.getSupportedModes()) {
            int w = Math.max(m.getPhysicalWidth(), m.getPhysicalHeight());
            int h = Math.min(m.getPhysicalWidth(), m.getPhysicalHeight());
            if (w >= 1280 && h >= 720 && Math.abs((float) w / h - 16f / 9f) < 0.06f) return true;
        }
        return false;
    }

    /** Non-default displays the app may present on. */
    public static java.util.List<Display> candidates(DisplayManager dm) {
        java.util.List<Display> out = new java.util.ArrayList<>();
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && d.isValid()) out.add(d);
        return out;
    }

    /**
     * Picks the output. Setting "output_display": "device" = never external; "name:&lt;name&gt;" = that display
     * when connected (else the device); "auto" = the display that most looks like HDMI. On the AYN Thor the
     * console's own second screen is also a presentation display, so in auto mode a display is only chosen if
     * its name says HDMI/DP/USB/external, or it was hot-plugged while running, or it has a 16:9 TV mode and
     * a name that doesn't say built-in. Ties go to hot-plugged, then larger.
     */
    private Display findExternal() {
        String choice = new Prefs(activity).outputDisplay();
        java.util.List<Display> ds = candidates(dm);
        if ("device".equals(choice)) return null;
        if (choice.startsWith("name:")) {
            String want = choice.substring(5);
            for (Display d : ds) if (want.equals(d.getName())) return d;
            return null;
        }
        Display best = null;
        int bestScore = 0;
        for (Display d : ds) {
            boolean ext = nameLooksExternal(d.getName());
            boolean hot = hotAdded.contains(d.getDisplayId());
            boolean tv = modeLooksTv(d) && !nameLooksInternal(d.getName());
            if (!ext && !hot && !tv) continue;
            int score = (ext ? 100 : 0) + (hot ? 50 : 0) + (tv ? 20 : 0);
            Display.Mode m = d.getMode();
            score += Math.min(9, m.getPhysicalWidth() * m.getPhysicalHeight() / 1000000);
            if (score > bestScore) { bestScore = score; best = d; }
        }
        android.util.Log.i("DualStation", "Output display: " + (best != null ? describe(best) : "device")
                + " (choice=" + choice + ", candidates=" + ds.size() + ")");
        return best;
    }

    private void update() {
        Display ext = findExternal();
        if (ext != null && presentation != null && presentation.getDisplay().getDisplayId() == ext.getDisplayId())
            return;
        if (ext == null && presentation == null && localContent != null)
            return;
        detach();
        if (ext != null) {
            presentation = new GamePresentation(activity, ext);
            try {
                presentation.show();
                presentation.applyMode(preferredRefresh);
                localPlaceholder.setVisibility(View.VISIBLE);
                factory.onTargetChanged(true, ext);
                return;
            } catch (RuntimeException e) {
                // InvalidDisplayException, or anything else the display/window setup throws:
                // fall back to the device screen instead of crashing.
                android.util.Log.e("DualStation", "Presentation on " + describe(ext) + " failed", e);
                try { presentation.dismiss(); } catch (RuntimeException ignored) {}
                presentation = null;
                factory.destroyed();
            }
        }
        localContent = factory.create(activity);
        localContainer.addView(localContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        localPlaceholder.setVisibility(View.GONE);
        if (localIsTv())
            applyDisplayMode(activity.getWindow(), activity.getWindowManager().getDefaultDisplay(), preferredRefresh);
        factory.onTargetChanged(false, activity.getWindowManager().getDefaultDisplay());
    }

    private void detach() {
        if (presentation != null) {
            factory.destroyed();
            presentation.dismiss();
            presentation = null;
        }
        if (localContent != null) {
            factory.destroyed();
            localContainer.removeView(localContent);
            localContent = null;
        }
    }

    @Override public void onDisplayAdded(int id) { if (!bootDisplays.contains(id)) hotAdded.add(id); update(); }
    @Override public void onDisplayRemoved(int id) { hotAdded.remove(id); update(); }

    /** Re-evaluates the output (e.g. after the output display setting changed). */
    public void refresh() { update(); }
    @Override public void onDisplayChanged(int id) {}

    /**
     * Ask for 1920x1080 at the refresh rate closest to {@code hz}. The TV only offers "Lado a lado" on 720p/1080p
     * input, so a 4K output (typical on Nvidia Shield) must be switched down while playing.
     */
    public static void applyDisplayMode(Window w, Display d, float hz) {
        // Never switch HDMI modes needlessly: some firmwares handle a mode switch badly (a Shield rebooted).
        // Already 1080p and within 0.5 Hz (59.94 vs 60, 50 vs 50) -> leave the display alone.
        Display.Mode cur = d.getMode();
        int cw = Math.max(cur.getPhysicalWidth(), cur.getPhysicalHeight());
        int ch = Math.min(cur.getPhysicalWidth(), cur.getPhysicalHeight());
        if (cw == OUT_W && ch == OUT_H && Math.abs(cur.getRefreshRate() - hz) < 0.5f) return;
        if (!new Prefs(w.getContext()).switchHdmiMode()) return;
        Display.Mode best = null;
        float bestScore = Float.MAX_VALUE;
        for (Display.Mode m : d.getSupportedModes()) {
            int mw = Math.max(m.getPhysicalWidth(), m.getPhysicalHeight());
            int mh = Math.min(m.getPhysicalWidth(), m.getPhysicalHeight());
            float score = Math.abs(m.getRefreshRate() - hz) + ((mw == OUT_W && mh == OUT_H) ? 0 : 1000);
            if (score < bestScore) { bestScore = score; best = m; }
        }
        if (best != null) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            w.setAttributes(lp);
        }
    }

    public static void hideSystemBars(Window w) {
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            // getDecorView() creates the decor if needed; Window.getInsetsController() NPEs on API 30 when
            // called before setContentView (seen on Nvidia Shield, Android 11).
            WindowInsetsController c = w.getDecorView().getWindowInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        if (android.os.Build.VERSION.SDK_INT >= 28)
            w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    }

    /** Full-screen, non-focusable presentation on the HDMI display. Input stays with the activity. */
    private final class GamePresentation extends Presentation {
        GamePresentation(Context outer, Display d) { super(outer, d); }

        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            Window w = getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            setContentView(factory.create(getContext()));
            hideSystemBars(w);
        }

        void applyMode(float hz) { applyDisplayMode(getWindow(), getDisplay(), hz); }
    }
}
