package dev.sysmoon.harbour.game

import android.content.Context
import android.graphics.Canvas
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer

/** How the stream is doing, for whoever wants to know. */
class Figures(context: Context) : Layer(context) {
    var lines = emptyList<String>()
        set(v) { if (field != v) { field = v; invalidate() } }
    private val words = Kit.text(Kit.strong, 22f, Kit.TEXT).apply { fontFeatureSettings = "tnum" }

    override val reach get() = 0f..460f

    override fun paint(c: Canvas) {
        if (lines.isEmpty()) return
        Glass.pane(c, 48f, 48f, 48f + 56f + lines.maxOf(words::measureText), 48f + 40f + lines.size * 34f, 26f, lone = true)
        lines.forEachIndexed { i, s -> c.drawText(s, 76f, 92f + i * 34f, words) }
    }
}
