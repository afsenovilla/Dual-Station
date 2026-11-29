// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * On-screen messages that stay correct in half side-by-side: in SBS modes the text is drawn twice, once per
 * half, squeezed horizontally by 0.5 (the TV stretches it back), at zero disparity (screen plane).
 */
public final class SbsOverlay extends FrameLayout {
    private final TextView left, right;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hide;
    private boolean sbs = true;

    public SbsOverlay(Context c) {
        super(c);
        left = make(c);
        right = make(c);
        addView(left);
        addView(right);
        hide = () -> { left.setVisibility(GONE); right.setVisibility(GONE); };
    }

    private static TextView make(Context c) {
        TextView t = new TextView(c);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        t.setShadowLayer(4, 0, 0, Color.BLACK);
        t.setBackgroundColor(0x99000000);
        t.setPadding(24, 12, 24, 12);
        t.setVisibility(GONE);
        return t;
    }

    public void setSbs(boolean sbs) { this.sbs = sbs; requestLayout(); }

    public void show(String msg, long ms) {
        left.setText(msg);
        right.setText(msg);
        left.setVisibility(VISIBLE);
        right.setVisibility(sbs ? VISIBLE : GONE);
        handler.removeCallbacks(hide);
        handler.postDelayed(hide, ms);
        requestLayout();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int w = r - l, h = b - t;
        place(left, sbs ? w / 4 : w / 2, h, sbs);
        place(right, 3 * w / 4, h, sbs);
    }

    private static void place(TextView v, int cx, int h, boolean squeeze) {
        int vw = v.getMeasuredWidth(), vh = v.getMeasuredHeight();
        int top = h - vh - h / 10;
        v.layout(cx - vw / 2, top, cx - vw / 2 + vw, top + vh);
        v.setPivotX(vw / 2f);
        v.setScaleX(squeeze ? 0.5f : 1f);
        v.setGravity(Gravity.CENTER);
    }
}
