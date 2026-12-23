package dev.sysmoon.harbour.bg

import android.service.dreams.DreamService
import android.widget.FrameLayout
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Rest
import java.util.Date

/** The same backgrounds as the TV's own screensaver, whichever app was open. */
class Screensaver : DreamService() {
    private var director: Director? = null
    private var tick: Runnable? = null
    private var tell: (() -> Unit)? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isFullscreen = true
        isInteractive = false
        Kit.load(this)
        val rest = Rest(this)
        val backdrop = Backdrop(this)
        setContentView(FrameLayout(this).apply { addView(backdrop); addView(rest) })
        director = Director(backdrop, Hub.backdrops, Hub.gate, rest::show).also { it.rest(true) }
        tick = object : Runnable {
            override fun run() {
                rest.at(Date())
                Hub.main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000)
            }
        }.also { it.run() }
        // Tonight's weather, not whatever it was when Harbour was last open.
        tell = { rest.at(Date()) }.also(Hub::listen)
        Hub.house.watch()
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        Hub.gate.hold("dream")
        director?.start()
    }

    override fun onDreamingStopped() {
        director?.stop()
        Hub.gate.release("dream")
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        tick?.let(Hub.main::removeCallbacks)
        tell?.let { Hub.forget(it); Hub.house.unwatch() }
        tell = null
        super.onDetachedFromWindow()
    }
}
