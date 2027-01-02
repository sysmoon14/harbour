package dev.sysmoon.harbour.live

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.Window
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Clip
import dev.sysmoon.harbour.core.Rates

/** Somebody would rather the screen never blinked, and has told the TV so. From Android 12 on there's a proper way to ask, and the setting itself is nobody else's to read: an app that tries is stopped. */
fun steady(context: Context): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= 31) context.getSystemService(DisplayManager::class.java).matchContentFrameRateUserPreference == DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER
    else Settings.Secure.getInt(context.contentResolver, "match_content_frame_rate", 1) == 0
}.getOrDefault(false)

/**
 * How fast the screen goes. Fifty pictures a second jerk on one that shows sixty, which is plainest in football, so it can be had to go at
 * a channel's own rate instead.
 *
 * It's dark for a moment as it changes, and on a box HDMI's sound goes and comes back a second or two after the picture has. What's on
 * waits for both, or it would carry on with nobody able to see or hear it. Main thread.
 */
class Tempo(private val window: Window) {
    private val displays = window.context.getSystemService(DisplayManager::class.java)
    private val sound = window.context.getSystemService(AudioManager::class.java)
    private val screen: Display? get() = displays.getDisplay(Display.DEFAULT_DISPLAY)
    /** Every way it can go at the size it is now. */
    private val modes: List<Display.Mode> get() = screen?.mode?.let { now -> screen?.supportedModes.orEmpty().filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight } }.orEmpty()

    val can get() = modes.size > 1
    /** Some would rather the screen never blinked, and have told the TV so. */
    val never get() = steady(window.context)
    /** It's going at something other than its usual rate. */
    var changed = false
        private set
    /** How it goes when nobody has asked it for anything. */
    private var usual = 0

    fun fits(frames: Float) = screen?.mode?.let { Rates.fits(frames.toDouble(), it.refreshRate) } == true

    /** Has it go at [frames] a second, or a few times that, with [clip] on. False when it can't. */
    fun match(frames: Float, clip: Clip?): Boolean {
        val now = screen?.mode ?: return false
        if (fits(frames)) return true
        val best = modes.map { it.refreshRate }.let { Rates.best(frames.toDouble(), now.refreshRate, it) }
        go(modes.firstOrNull { it.refreshRate == best }?.modeId ?: return false, clip)
        return true
    }

    /** Back to how it goes by itself. */
    fun rest(clip: Clip? = null) { if (changed) go(0, clip) }

    private fun go(id: Int, clip: Clip?) {
        done()
        was = screen?.mode?.modeId ?: return
        if (!changed) usual = was
        changed = id != 0
        if (clip != null && (if (id == 0) usual else id) != was) {
            waiting = clip
            shown = false
            out = false
            // A TV's own speakers don't come and go, so there's nothing to wait for there.
            box = sound.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any(::hdmi)
            clip.blink(true)
            displays.registerDisplayListener(picture, Hub.main)
            if (box) sound.registerAudioDeviceCallback(cable, Hub.main)
            allow(CHANGES)
        }
        window.attributes = window.attributes.apply { preferredDisplayModeId = id }
    }

    private var waiting: Clip? = null
    private var was = 0
    /** The picture is back. */
    private var shown = false
    /** The sound is yet to go and come back, and whether it has gone. */
    private var box = false
    private var out = false
    private val enough = Runnable { done() }
    private fun allow(ms: Long) { Hub.main.removeCallbacks(enough); Hub.main.postDelayed(enough, ms) }

    private fun done() {
        Hub.main.removeCallbacks(enough)
        val clip = waiting ?: return
        waiting = null
        displays.unregisterDisplayListener(picture)
        sound.unregisterAudioDeviceCallback(cable)
        clip.blink(false)
    }

    private val picture = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) {
            if (waiting == null || shown || screen?.mode?.modeId == was) return
            shown = true
            if (box) allow(if (out) RETURNS else GOES) else done()
        }
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
    }

    private val cable = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(gone: Array<AudioDeviceInfo>) { if (box && gone.any(::hdmi)) { out = true; if (shown) allow(RETURNS) } }
        // This is also told of everything there already is, to begin with.
        override fun onAudioDevicesAdded(come: Array<AudioDeviceInfo>) { if (box && out && come.any(::hdmi)) { box = false; if (shown) done() } }
    }

    private fun hdmi(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_HDMI

    private companion object {
        /** For the picture to have changed, for the sound to have gone after that if it's going to, and for it to be back. */
        const val CHANGES = 2_500L
        const val GOES = 2_000L
        const val RETURNS = 4_000L
    }
}
