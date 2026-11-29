// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.view.Surface;

/** JNI bridge to the libretro host (frontend.cpp) and the SwanStation core. */
public final class NativeLib {
    static {
        System.loadLibrary("swanstation_libretro");
        System.loadLibrary("dualstation");
    }

    public static final int OUTPUT_2D = 0;
    public static final int OUTPUT_SBS_SAME = 1;
    public static final int OUTPUT_SBS_3D = 2;

    /** Records SIGSEGV & co. (signal, address, backtrace) to this file before the process dies. */
    public static native void installCrashHandler(String path);
    public static native void setDirectories(String systemDir, String saveDir);
    public static native void setOption(String key, String value);
    /** Forget every option set from Java (back to the core defaults). */
    public static native void clearOptions();
    public static native boolean startGame(String path);
    public static native void stopGame();
    public static native void setSurface(Surface surface);
    public static native void setPaused(boolean paused);
    public static native void setInput(int port, int buttons, int lx, int ly, int rx, int ry);
    public static native void setStereo(boolean enabled, boolean swapEyes, float separation, float intensity, float convergence,
                                        boolean spriteDepth);
    public static native void setOutput(int mode, boolean widescreen);
    public static native void saveState(String path);
    public static native void loadState(String path);
    public static native void reset();
    public static native float getFps();
    public static native double getCoreFps();

    private NativeLib() {}
}
