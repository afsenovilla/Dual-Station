// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;

/** Typed access to the user settings (backed by res/xml/settings.xml). */
public final class Prefs {
    public static final float SEP_MIN = 0f, SEP_MAX = 8f, SEP_STEP = 0.25f;
    public static final float CONV_MIN = 250f, CONV_MAX = 20000f, CONV_STEP = 250f;

    private final SharedPreferences sp;

    public Prefs(Context c) { sp = PreferenceManager.getDefaultSharedPreferences(c); }

    public SharedPreferences raw() { return sp; }

    public int outputMode() { return Integer.parseInt(sp.getString("output_mode", "2")); }
    public boolean stereoEnabled() { return outputMode() == NativeLib.OUTPUT_SBS_3D; }
    public boolean swapEyes() { return sp.getBoolean("swap_eyes", false); }
    /** Max per-eye shift in native PSX pixels (stored x100 as int for the SeekBar preference). */
    public float separation() { return sp.getInt("separation_x100", 300) / 100f; }
    public float intensity() { return sp.getInt("intensity_pct", 100) / 100f; }
    public float convergence() { return sp.getInt("convergence", 1000); }
    /** Sprites/2D get depth from the drawing order (as the 3DS port); off = screen plane. */
    public boolean spriteDepth() { return sp.getBoolean("sprite_depth", true); }
    public boolean widescreen() { return sp.getBoolean("widescreen", false); }
    public String resolutionScale() { return sp.getString("resolution_scale", "3"); }
    public boolean pal50Hz() { return sp.getBoolean("pal_50hz", true); }
    public boolean fastBoot() { return sp.getBoolean("fast_boot", false); }
    /** "auto", "device" or "name:<display name>". */
    public String outputDisplay() { return sp.getString("output_display", "auto"); }
    /** Let the app change the HDMI resolution/refresh rate (only when the current one is not already 1080p at ~the right Hz). */
    public boolean switchHdmiMode() { return sp.getBoolean("switch_hdmi_mode", true); }
    /** BIOS folder: plain path (TV browser) or SAF tree; setting one clears the other. */
    public String biosPath() { return sp.getString("bios_path", null); }
    public String biosTree() { return sp.getString("bios_tree", null); }
    public void setBiosPath(String p) { sp.edit().putString("bios_path", p).putString("bios_tree", null).apply(); }
    public void setBiosTree(String t) { sp.edit().putString("bios_tree", t).putString("bios_path", null).apply(); }
    public boolean checkUpdates() { return sp.getBoolean("check_updates", true); }
    public boolean includeBetas() { return sp.getBoolean("include_betas", true); }
    public String gamesTree() { return sp.getString("games_tree", null); }
    /** Plain-path games folder (Android TV, no SAF picker). Takes precedence over the SAF tree. */
    public String gamesPath() { return sp.getString("games_path", null); }
    public void setGamesPath(String p) { sp.edit().putString("games_path", p).apply(); }

    public void setSeparation(float v) { sp.edit().putInt("separation_x100", Math.round(clamp(v, SEP_MIN, SEP_MAX) * 100)).apply(); }
    public void setConvergence(float v) { sp.edit().putInt("convergence", Math.round(clamp(v, CONV_MIN, CONV_MAX))).apply(); }
    public void setSwapEyes(boolean v) { sp.edit().putBoolean("swap_eyes", v).apply(); }
    public void setOutputMode(int m) { sp.edit().putString("output_mode", Integer.toString(m)).apply(); }
    public void setGamesTree(String uri) { sp.edit().putString("games_tree", uri).putString("games_path", null).apply(); }

    static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Pushes stereo + output settings to the native side (cheap, safe to call any time). */
    public void applyToNative() {
        NativeLib.setOutput(outputMode(), widescreen());
        NativeLib.setStereo(stereoEnabled(), swapEyes(), separation(), intensity(), convergence(), spriteDepth());
    }

    /** Core options that must be set before a game boots. */
    /** Compatibility mode: only what the Android frontend strictly needs, everything else at SwanStation defaults. */
    public boolean compatMode() { return sp.getBoolean("compat_mode", false); }

    public void applyCoreOptions() {
        NativeLib.clearOptions();
        NativeLib.setOption("swanstation_GPU_Renderer", "OpenGL");
        NativeLib.setOption("swanstation_GPU_ResolutionScale", resolutionScale());
        // The core outputs square pixels; the 4:3 / 16:9 shape is applied by the compositor.
        NativeLib.setOption("swanstation_Display_AspectRatio", "PAR 1:1");
        // Empty BIOS paths = the core auto-detects the image matching the game's region in the system dir
        // (falls back to the built-in OpenBIOS when there is none).
        NativeLib.setOption("swanstation_BIOS_PathNTSCJ", "");
        NativeLib.setOption("swanstation_BIOS_PathNTSCU", "");
        NativeLib.setOption("swanstation_BIOS_PathPAL", "");
        NativeLib.setOption("swanstation_BIOS_PatchFastBoot", fastBoot() ? "true" : "false");
        NativeLib.setOption("swanstation_MemoryCards_Card1Type", "PerGameTitle");
        if (compatMode()) return; // no PGXP => no stereo depth, but nothing forced on the emulation
        // Stereo depth comes from PGXP: geometry + perspective correction must be on.
        NativeLib.setOption("swanstation_GPU_PGXPEnable", "true");
        NativeLib.setOption("swanstation_GPU_PGXPTextureCorrection", "true");
        NativeLib.setOption("swanstation_GPU_PGXPCulling", "true");
        // Shared single-eye helpers are incompatible with the dual-VRAM stereo path.
        NativeLib.setOption("swanstation_GPU_DownsampleMode", "Disabled");
        NativeLib.setOption("swanstation_GPU_UseSoftwareRendererForReadbacks", "false");
        NativeLib.setOption("swanstation_GPU_WidescreenHack", widescreen() ? "true" : "false");
    }

    /** One line per setting, for diagnostic reports. */
    public String summary() {
        return "output_mode=" + outputMode() + " compat=" + compatMode() + " sep=" + separation() + " k=" + intensity()
                + " conv=" + convergence() + " swap=" + swapEyes() + " sprites=" + spriteDepth() + " wide=" + widescreen() + " scale=" + resolutionScale()
                + " pal50=" + pal50Hz() + " fastboot=" + fastBoot() + " display=" + outputDisplay()
                + " hdmiswitch=" + switchHdmiMode();
    }
}
