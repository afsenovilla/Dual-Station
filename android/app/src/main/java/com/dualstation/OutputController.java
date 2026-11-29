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

    private Display findExternal() {
        Display[] ds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        for (Display d : ds)
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && d.isValid())
                return d;
        return null;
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
            } catch (WindowManager.InvalidDisplayException e) {
                presentation = null;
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

    @Override public void onDisplayAdded(int id) { update(); }
    @Override public void onDisplayRemoved(int id) { update(); }
    @Override public void onDisplayChanged(int id) {}

    /**
     * Ask for 1920x1080 at the refresh rate closest to {@code hz}. The TV only offers "Lado a lado" on 720p/1080p
     * input, so a 4K output (typical on Nvidia Shield) must be switched down while playing.
     */
    public static void applyDisplayMode(Window w, Display d, float hz) {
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
            WindowInsetsController c = w.getInsetsController();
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
            hideSystemBars(w);
            setContentView(factory.create(getContext()));
        }

        void applyMode(float hz) { applyDisplayMode(getWindow(), getDisplay(), hz); }
    }
}
