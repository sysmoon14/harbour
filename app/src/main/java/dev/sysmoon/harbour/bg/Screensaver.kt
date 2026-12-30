package dev.sysmoon.harbour.bg

import android.service.dreams.DreamService
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Rest
import java.util.Date

/**
 * The same backgrounds as the TV's own screensaver, whichever app was open.
 *
 * Left and Right go through the photos. Anything else ends it, and what was
 * left paused is there again, not knowing a button was pressed.
 */
class Screensaver : DreamService() {
    private var director: Director? = null
    private var tick: Runnable? = null
    private var tell: (() -> Unit)? = null
    private var heard: (() -> Unit)? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isFullscreen = true
        // Otherwise any button at all would end it.
        isInteractive = true
        Kit.load(this)
        val rest = Rest(this)
        val backdrop = Backdrop(this).apply { onFilled = { on, _ -> rest.pictured = on } }
        setContentView(FrameLayout(this).apply { addView(backdrop); addView(rest) })
        director = Director(backdrop, Hub.backdrops, Hub.gate, rest::show).also { it.rest(true) }
        tick = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                rest.at(Date(now))
                Hub.main.postDelayed(this, 60_000 - now % 60_000)
            }
        }.also { it.run() }
        // Tonight's weather, not whatever it was when Harbour was last open.
        tell = { rest.at(Date()) }.also(Hub::listen)
        heard = { rest.tune = Hub.music.here()?.takeIf { it.on } }.also { it(); Hub.music.listen(it) }
        Hub.house.watch()
    }

    private var leaving = 0

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val by = Rest.turn(e.keyCode)
        if (by != null) { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) director?.flip(by); return true }
        // The sound is the TV's business, and Play is for whatever is paused underneath.
        if (Rest.ignores(e.keyCode)) return false
        // Music here is what they'd mean, if there is some, and it needn't end the pictures.
        if (Hub.music.here() != null && e.keyCode in PLAYING) return if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) Hub.music.key(e.keyCode) || super.dispatchKeyEvent(e) else true
        if (e.keyCode in PLAYING) { if (e.action == KeyEvent.ACTION_DOWN) wakeUp(); return false }
        // It goes when the button is let go, or the app underneath would hear the end of a press it never saw begin.
        if (e.action == KeyEvent.ACTION_DOWN) { if (e.repeatCount == 0) leaving = e.keyCode } else if (leaving == e.keyCode) wakeUp()
        return true
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean { wakeUp(); return true }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        up = true
        Hub.gate.hold("dream")
        director?.start()
    }

    companion object {
        /** It's what's on the screen. Main thread. */
        var up = false
            private set
        private val PLAYING = setOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)
    }

    override fun onDreamingStopped() {
        up = false
        director?.stop()
        Hub.gate.release("dream")
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        tick?.let(Hub.main::removeCallbacks)
        tell?.let { Hub.forget(it); Hub.house.unwatch() }
        tell = null
        heard?.let(Hub.music::forget)
        heard = null
        super.onDetachedFromWindow()
    }
}
