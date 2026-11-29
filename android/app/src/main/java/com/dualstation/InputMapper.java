// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.util.SparseIntArray;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

/** Maps Android gamepads (AYN Thor built-in pad, Bluetooth pads) to two libretro DualShock ports. */
public final class InputMapper {
    // libretro RETRO_DEVICE_ID_JOYPAD_* bit indices
    public static final int B = 0, Y = 1, SELECT = 2, START = 3, UP = 4, DOWN = 5, LEFT = 6, RIGHT = 7,
            A = 8, X = 9, L = 10, R = 11, L2 = 12, R2 = 13, L3 = 14, R3 = 15;

    private final int[] buttons = new int[2];
    private final int[] hatBits = new int[2];
    private final int[] trigBits = new int[2];
    private final int[][] axes = new int[2][4];
    private final SparseIntArray devicePort = new SparseIntArray();

    /** Positional mapping: bottom face = Cross, right = Circle, left = Square, top = Triangle. */
    public static int keyToBit(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: return B;      // Cross
            case KeyEvent.KEYCODE_BUTTON_B: return A;      // Circle
            case KeyEvent.KEYCODE_BUTTON_X: return Y;      // Square
            case KeyEvent.KEYCODE_BUTTON_Y: return X;      // Triangle
            case KeyEvent.KEYCODE_BUTTON_L1: return L;
            case KeyEvent.KEYCODE_BUTTON_R1: return R;
            case KeyEvent.KEYCODE_BUTTON_L2: return L2;
            case KeyEvent.KEYCODE_BUTTON_R2: return R2;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return L3;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return R3;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return SELECT;
            case KeyEvent.KEYCODE_BUTTON_START: return START;
            case KeyEvent.KEYCODE_DPAD_UP: return UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
            default: return -1;
        }
    }

    public int portFor(InputDevice dev) {
        if (dev == null) return 0;
        int id = dev.getId();
        int idx = devicePort.indexOfKey(id);
        if (idx >= 0) return devicePort.valueAt(idx);
        int port = Math.min(devicePort.size(), 1);
        devicePort.put(id, port);
        return port;
    }

    public void setButton(int port, int bit, boolean down) {
        if (down) buttons[port] |= (1 << bit); else buttons[port] &= ~(1 << bit);
        push(port);
    }

    public boolean isDown(int port, int bit) { return ((buttons[port] | hatBits[port] | trigBits[port]) & (1 << bit)) != 0; }

    public void onMotion(MotionEvent ev) {
        int port = portFor(ev.getDevice());
        axes[port][0] = toS16(ev.getAxisValue(MotionEvent.AXIS_X));
        axes[port][1] = toS16(ev.getAxisValue(MotionEvent.AXIS_Y));
        axes[port][2] = toS16(ev.getAxisValue(MotionEvent.AXIS_Z));
        axes[port][3] = toS16(ev.getAxisValue(MotionEvent.AXIS_RZ));

        float hx = ev.getAxisValue(MotionEvent.AXIS_HAT_X), hy = ev.getAxisValue(MotionEvent.AXIS_HAT_Y);
        int hat = 0;
        if (hx < -0.5f) hat |= 1 << LEFT;
        if (hx > 0.5f) hat |= 1 << RIGHT;
        if (hy < -0.5f) hat |= 1 << UP;
        if (hy > 0.5f) hat |= 1 << DOWN;
        hatBits[port] = hat;

        float lt = Math.max(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE));
        float rt = Math.max(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS));
        int trig = 0;
        if (lt > 0.5f) trig |= 1 << L2;
        if (rt > 0.5f) trig |= 1 << R2;
        trigBits[port] = trig;
        push(port);
    }

    /** Bits that changed to "pressed" from analog sources (hat / triggers) for hotkey detection. */
    public int analogBits(int port) { return hatBits[port] | trigBits[port]; }

    private static int toS16(float v) {
        if (Math.abs(v) < 0.12f) v = 0; // dead zone
        return Math.max(-32767, Math.min(32767, Math.round(v * 32767f)));
    }

    private int suppressed = 0;

    /** Bits currently withheld from the core (hotkey combos). */
    public void setSuppressed(int bits) { suppressed = bits; push(0); push(1); }

    public void clear() {
        for (int p = 0; p < 2; p++) { buttons[p] = hatBits[p] = trigBits[p] = 0; axes[p] = new int[4]; push(p); }
    }

    private void push(int port) {
        int b = (buttons[port] | hatBits[port] | trigBits[port]) & ~(port == 0 ? suppressed : 0);
        NativeLib.setInput(port, b, axes[port][0], axes[port][1], axes[port][2], axes[port][3]);
    }
}
