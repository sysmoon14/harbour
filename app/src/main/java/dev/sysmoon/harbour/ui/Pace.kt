package dev.sysmoon.harbour.ui

import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.AnimationUtils

/**
 * Draws no more often than the screen can show. Some TVs call for a frame three times at 15 ms apart and then again after 5, over
 * and over: four for every three that are seen. Drawing them all has each wait behind the last, so everything moves later and the
 * graphics chip has a third more to do. One that comes too soon is left out, and what it would have shown is in the next.
 */
class Pace private constructor() : ViewTreeObserver.OnPreDrawListener {
    private var last = 0L

    override fun onPreDraw(): Boolean {
        val now = AnimationUtils.currentAnimationTimeMillis()
        if (!due(now - last)) return false
        last = now
        return true
    }

    companion object {
        /** No TV this is for shows more than sixty a second. */
        private const val LEAST_MS = 10L

        /** Whether a frame this long after the last one drawn is worth drawing. None at all is the same frame. */
        fun due(since: Long) = since !in 1 until LEAST_MS

        /** For everything in the window [root] is in, unless its screen really is a quicker one. */
        fun keep(root: View, rate: Float) { if (rate <= 61f) root.viewTreeObserver.addOnPreDrawListener(Pace()) }
    }
}
