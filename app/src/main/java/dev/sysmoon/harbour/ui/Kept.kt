package dev.sysmoon.harbour.ui

import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.RenderNode
import kotlin.math.ceil

/**
 * A part of a page as it was last drawn, which stays with the graphics chip. Moving it or fading it then costs next to nothing, however
 * many words and pictures there are in it. It's drawn again only when what it was drawn [from] is different, so that has to be
 * everything that can be seen in it. As a [picture] it isn't even gone over again, only copied: for something as large as the screen.
 */
@TargetApi(29)
internal class Kept(name: String, private val picture: Boolean = false) {
    private val node = RenderNode(name).apply { if (picture) setUseCompositingLayer(true, null); setHasOverlappingRendering(picture) }
    private var from: Any? = null
    private var scale = 0f

    /**
     * Draws it on a canvas that's in the TV's own pixels, of which there are [k] to one of the page's grid: [Kept.over] makes it so. On the
     * grid its corner is at [x] and [y], and it's [w] by [h]. [make] draws on a canvas of its own, from nought.
     */
    fun draw(c: Canvas, k: Float, x: Float, y: Float, w: Float, h: Float, seen: Float, from: Any, make: (Canvas) -> Unit) {
        // Android lets go of it while something else is in front.
        if (this.from != from || scale != k || !node.hasDisplayList()) {
            node.setPosition(0, 0, ceil(w * k).toInt(), ceil(h * k).toInt())
            val on = node.beginRecording()
            // At the TV's own scale, or its letters would be drawn small and stretched.
            try { on.scale(k, k); make(on) } finally { node.endRecording() }
            this.from = from
            scale = k
        }
        node.alpha = seen
        node.translationX = x * k
        node.translationY = y * k
        c.drawRenderNode(node)
    }

    /** Nobody is looking at it any more. */
    fun drop() { from = null; node.discardDisplayList() }

    companion object {
        /** Runs [draw] with the canvas in the TV's own pixels. */
        inline fun over(c: Canvas, k: Float, draw: () -> Unit) { c.save(); c.scale(1f / k, 1f / k); draw(); c.restore() }
    }
}
