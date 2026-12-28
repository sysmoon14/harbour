package com.limelight.preferences;

import android.content.Context;

/**
 * Changed for Harbour, December 2026. Moonlight's reads all of these from its settings screen. Harbour has its own, so these
 * are only the ones the vendored code asks about, set by the game screen before a stream begins.
 */
public class PreferenceConfiguration {
    public enum FormatOption { AUTO, FORCE_AV1, FORCE_HEVC, FORCE_H264 }
    public enum AnalogStickForScrolling { NONE, RIGHT, LEFT }

    public static final int FRAME_PACING_MIN_LATENCY = 0;
    public static final int FRAME_PACING_BALANCED = 1;
    public static final int FRAME_PACING_CAP_FPS = 2;
    public static final int FRAME_PACING_MAX_SMOOTHNESS = 3;

    public int width = 1920, height = 1080, fps = 60;
    public int bitrate = 20000;
    public FormatOption videoFormat = FormatOption.AUTO;
    public int framePacing = FRAME_PACING_MIN_LATENCY;
    public boolean fullRange = false;
    public boolean enablePerfOverlay = false;

    public int deadzonePercentage = 7;
    /** Every controller is a player of its own. Harbour never turns this off. */
    public boolean multiController = true;
    public boolean usbDriver = true, bindAllUsb = false;
    public boolean flipFaceButtons = false;
    /** Holding Start to turn a controller into a mouse. Harbour has it in the game's menu instead. */
    public boolean mouseEmulation = false;
    public AnalogStickForScrolling analogStickForScrolling = AnalogStickForScrolling.RIGHT;
    public boolean gamepadMotionSensors = true;
    public boolean gamepadTouchpadAsMouse = false;

    // A TV has no buttons on its screen, nothing in it that shakes and no motion sensors of its own.
    public final boolean onscreenController = false, onlyL3R3 = false, vibrateOsc = false;
    public final boolean vibrateFallbackToDevice = false;
    public final int vibrateFallbackToDeviceStrength = 100;
    public final boolean gamepadMotionSensorsFallbackToDevice = false;

    private static PreferenceConfiguration current = new PreferenceConfiguration();

    public static void use(PreferenceConfiguration next) { current = next; }
    public static PreferenceConfiguration readPreferences(Context context) { return current; }
}
