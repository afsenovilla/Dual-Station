// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Stereo calibration pattern, rendered directly in the output format (1920x1080 HSBS).
 *
 * <ul>
 *   <li>"IZQ" only in the left-eye half and "DER" only in the right-eye half: closing one eye must show
 *       the matching word, otherwise the eyes are swapped (emulator option or the TV's "Cambio I/D").</li>
 *   <li>Squares at different depths: "DELANTE" must float in front of the screen, "PANTALLA" on it,
 *       "DETRÁS"/"FONDO" behind it. If "DELANTE" sinks, the eyes are swapped.</li>
 *   <li>A 4:3 frame with a circle: the circle must look round on the TV, the frame must touch the top and
 *       bottom of the screen with equal black bars left and right (pillarbox check).</li>
 * </ul>
 * Disparities are in full-resolution pixels (as seen after the TV stretches each half). They are kept small
 * (-20..+28 px, about -1%..+1.5% of the width): active-shutter LCD TVs leak some of the other eye's image
 * (crosstalk), which shows as a faint ghost next to anything off the screen plane and grows with disparity.
 */
public final class CalibrationView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean swap;
    private boolean sbs = true;
    private float aspect = 4f / 3f;

    public CalibrationView(Context c) { super(c); setBackgroundColor(Color.BLACK); }

    public void configure(boolean sbs, boolean swapEyes, boolean widescreen) {
        this.sbs = sbs;
        this.swap = swapEyes;
        this.aspect = widescreen ? 16f / 9f : 4f / 3f;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float sx = getWidth() / (float) OutputController.OUT_W, sy = getHeight() / (float) OutputController.OUT_H;
        c.save();
        c.scale(sx, sy);
        if (!sbs) {
            drawEye(c, 0, false);
        } else {
            // Each eye is drawn as a full 1920-wide image, squeezed into its 960-wide half.
            for (int half = 0; half < 2; half++) {
                boolean rightEye = (half == 1) ^ swap;
                c.save();
                c.translate(half * OutputController.OUT_W / 2f, 0);
                c.scale(0.5f, 1f);
                c.clipRect(0, 0, OutputController.OUT_W, OutputController.OUT_H);
                drawEye(c, rightEye ? +1 : -1, rightEye);
                c.restore();
            }
        }
        c.restore();
    }

    /** eye: -1 left, +1 right, 0 mono. Disparity d means x_eye = x + eye * d / 2. */
    private void drawEye(Canvas c, int eye, boolean rightEye) {
        final float W = OutputController.OUT_W, H = OutputController.OUT_H;
        float picW = Math.min(W, H * aspect), x0 = (W - picW) / 2f;

        // 4:3 (or 16:9) frame + circle: aspect / pillarbox check.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6);
        p.setColor(Color.rgb(90, 90, 90));
        c.drawRect(x0 + 3, 3, x0 + picW - 3, H - 3, p);
        c.drawCircle(W / 2f, H / 2f, H * 0.42f, p);
        p.setStrokeWidth(2);
        c.drawLine(W / 2f, 0, W / 2f, H, p);
        c.drawLine(x0, H / 2f, x0 + picW, H / 2f, p);

        // Eye labels (no disparity, but different text per eye).
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(120);
        if (eye == 0) {
            p.setColor(Color.WHITE);
            c.drawText("2D", W / 2f, 160, p);
        } else {
            p.setColor(rightEye ? Color.rgb(80, 160, 255) : Color.rgb(255, 90, 90));
            c.drawText(rightEye ? "DER" : "IZQ", rightEye ? x0 + picW * 0.78f : x0 + picW * 0.22f, 160, p);
        }

        // Depth squares: negative disparity = in front of the screen.
        drawSquare(c, eye, W / 2f - picW * 0.30f, H * 0.62f, -20, Color.rgb(255, 200, 0), "DELANTE");
        drawSquare(c, eye, W / 2f - picW * 0.10f, H * 0.62f, 0, Color.WHITE, "PANTALLA");
        drawSquare(c, eye, W / 2f + picW * 0.10f, H * 0.62f, 14, Color.rgb(0, 200, 120), "DETRÁS");
        drawSquare(c, eye, W / 2f + picW * 0.30f, H * 0.62f, 28, Color.rgb(0, 140, 255), "FONDO");

        p.setTextSize(34);
        p.setColor(Color.LTGRAY);
        c.drawText("Dual-Station · patrón de calibración · Select+□ intercambia ojos · Atrás para salir",
                W / 2f, H - 40, p);
    }

    private void drawSquare(Canvas c, int eye, float cx, float cy, float disparity, int color, String label) {
        float x = cx + eye * disparity / 2f, s = 170;
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawRect(new RectF(x - s / 2, cy - s / 2, x + s / 2, cy + s / 2), p);
        p.setColor(Color.BLACK);
        p.setTextSize(30);
        c.drawText(label, x, cy + 10, p);
    }
}
