package com.limelight.nvstream;

import java.util.concurrent.Semaphore;

import com.limelight.nvstream.av.audio.AudioRenderer;
import com.limelight.nvstream.av.video.VideoDecoderRenderer;
import com.limelight.nvstream.input.MouseButtonPacket;
import com.limelight.nvstream.jni.MoonBridge;

/**
 * Changed for Harbour, December 2026. Moonlight's finds the PC and starts the game here too. Harbour has done that before it
 * gets this far (see Sunshine.kt and GameActivity.kt), so this is the stream alone: starting it, stopping it, and what's sent.
 */
public class NvConnection {
    /** What the PC and this TV agreed on. */
    public static class Plan {
        public String address, appVersion, gfeVersion, rtspSessionUrl;
        public int serverCodecModeSupport;
        public int width, height, fps, bitrate;
        public int refreshRateX100;
        public MoonBridge.AudioConfiguration sound = MoonBridge.AUDIO_CONFIGURATION_STEREO;
        public int videoFormats, colorSpace, colorRange;
        public byte[] key, iv;
        public int packetSize = 1392;
    }

    public static final int STREAM_CFG_AUTO = 2;

    /** The native half can only do one at a time. */
    private static final Semaphore one = new Semaphore(1);

    private final Plan plan;
    private boolean holds;
    private volatile boolean running, over;

    public NvConnection(Plan plan) { this.plan = plan; }

    /** Not on the main thread: it's back once the stream has begun, or won't. The listener is told which. */
    public boolean start(AudioRenderer audio, VideoDecoderRenderer video, NvConnectionListener listener) {
        try { one.acquire(); } catch (InterruptedException e) { return false; }
        synchronized (this) {
            holds = true;
            if (over) { release(); return false; }
        }
        // Starting and stopping mustn't overlap.
        synchronized (MoonBridge.class) {
            MoonBridge.setupBridge(video, audio, listener);
            int ret = MoonBridge.startConnection(plan.address, plan.appVersion, plan.gfeVersion, plan.rtspSessionUrl, plan.serverCodecModeSupport,
                    plan.width, plan.height, plan.fps, plan.bitrate, plan.packetSize, STREAM_CFG_AUTO,
                    plan.sound.toInt(), plan.videoFormats, plan.refreshRateX100, plan.key, plan.iv, video.getCapabilities(), plan.colorSpace, plan.colorRange);
            synchronized (this) { running = ret == 0; }
            if (ret != 0) MoonBridge.cleanupBridge();
        }
        synchronized (this) {
            if (!running) release();
            return running;
        }
    }

    /** Not on the main thread either: it says goodbye to the PC, which takes a moment. */
    public void stop() {
        synchronized (this) {
            if (over) return;
            over = true;
            if (!holds) return;
        }
        MoonBridge.interruptConnection();
        synchronized (MoonBridge.class) {
            synchronized (this) { if (!running) return; }
            MoonBridge.stopConnection();
            MoonBridge.cleanupBridge();
        }
        synchronized (this) { running = false; release(); }
    }

    private synchronized void release() {
        if (!holds) return;
        holds = false;
        one.release();
    }

    /** Nothing is sent before the stream has begun or after it has been told to stop. */
    private boolean live() { return running && !over; }

    public void sendMouseMove(final short deltaX, final short deltaY)
    {
        if (live()) {
            MoonBridge.sendMouseMove(deltaX, deltaY);
        }
    }

    public void sendMousePosition(short x, short y, short referenceWidth, short referenceHeight)
    {
        if (live()) {
            MoonBridge.sendMousePosition(x, y, referenceWidth, referenceHeight);
        }
    }

    public void sendMouseMoveAsMousePosition(short deltaX, short deltaY, short referenceWidth, short referenceHeight)
    {
        if (live()) {
            MoonBridge.sendMouseMoveAsMousePosition(deltaX, deltaY, referenceWidth, referenceHeight);
        }
    }

    public void sendMouseButtonDown(final byte mouseButton)
    {
        if (live()) {
            MoonBridge.sendMouseButton(MouseButtonPacket.PRESS_EVENT, mouseButton);
        }
    }
    
    public void sendMouseButtonUp(final byte mouseButton)
    {
        if (live()) {
            MoonBridge.sendMouseButton(MouseButtonPacket.RELEASE_EVENT, mouseButton);
        }
    }
    
    public void sendControllerInput(final short controllerNumber,
            final short activeGamepadMask, final int buttonFlags,
            final byte leftTrigger, final byte rightTrigger,
            final short leftStickX, final short leftStickY,
            final short rightStickX, final short rightStickY)
    {
        if (live()) {
            MoonBridge.sendMultiControllerInput(controllerNumber, activeGamepadMask, buttonFlags,
                    leftTrigger, rightTrigger, leftStickX, leftStickY, rightStickX, rightStickY);
        }
    }

    public void sendKeyboardInput(final short keyMap, final byte keyDirection, final byte modifier, final byte flags) {
        if (live()) {
            MoonBridge.sendKeyboardInput(keyMap, keyDirection, modifier, flags);
        }
    }
    
    public void sendMouseScroll(final byte scrollClicks) {
        if (live()) {
            MoonBridge.sendMouseHighResScroll((short)(scrollClicks * 120)); // WHEEL_DELTA
        }
    }

    public void sendMouseHScroll(final byte scrollClicks) {
        if (live()) {
            MoonBridge.sendMouseHighResHScroll((short)(scrollClicks * 120)); // WHEEL_DELTA
        }
    }

    public void sendMouseHighResScroll(final short scrollAmount) {
        if (live()) {
            MoonBridge.sendMouseHighResScroll(scrollAmount);
        }
    }

    public void sendMouseHighResHScroll(final short scrollAmount) {
        if (live()) {
            MoonBridge.sendMouseHighResHScroll(scrollAmount);
        }
    }

    public int sendTouchEvent(byte eventType, int pointerId, float x, float y, float pressureOrDistance,
                              float contactAreaMajor, float contactAreaMinor, short rotation) {
        if (live()) {
            return MoonBridge.sendTouchEvent(eventType, pointerId, x, y, pressureOrDistance,
                    contactAreaMajor, contactAreaMinor, rotation);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public int sendPenEvent(byte eventType, byte toolType, byte penButtons, float x, float y,
                            float pressureOrDistance, float contactAreaMajor, float contactAreaMinor,
                            short rotation, byte tilt) {
        if (live()) {
            return MoonBridge.sendPenEvent(eventType, toolType, penButtons, x, y, pressureOrDistance,
                    contactAreaMajor, contactAreaMinor, rotation, tilt);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public int sendControllerArrivalEvent(byte controllerNumber, short activeGamepadMask, byte type,
                                          int supportedButtonFlags, short capabilities) {
        return live() ? MoonBridge.sendControllerArrivalEvent(controllerNumber, activeGamepadMask, type, supportedButtonFlags, capabilities) : MoonBridge.LI_ERR_UNSUPPORTED;
    }

    public int sendControllerTouchEvent(byte controllerNumber, byte eventType, int pointerId,
                                        float x, float y, float pressure) {
        if (live()) {
            return MoonBridge.sendControllerTouchEvent(controllerNumber, eventType, pointerId, x, y, pressure);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public int sendControllerMotionEvent(byte controllerNumber, byte motionType,
                                         float x, float y, float z) {
        if (live()) {
            return MoonBridge.sendControllerMotionEvent(controllerNumber, motionType, x, y, z);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public void sendControllerBatteryEvent(byte controllerNumber, byte batteryState, byte batteryPercentage) {
        if (live()) MoonBridge.sendControllerBatteryEvent(controllerNumber, batteryState, batteryPercentage);
    }

    public void sendUtf8Text(final String text) {
        if (live()) {
            MoonBridge.sendUtf8Text(text);
        }
    }

}
