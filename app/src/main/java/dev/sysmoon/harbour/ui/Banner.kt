package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import dev.sysmoon.harbour.core.Card

/** Which channel this is and what's on, along the foot of the screen for a few seconds. Nothing at all once it has gone. */
class Banner(context: Context) : Layer(context) {
    private val channel = Kit.text(Kit.strong, 28f, Kit.GOLD)
    private val title = Kit.text(Kit.display, 64f, Kit.TEXT, -1.5f)
    private val meta = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val track = Kit.fill(0x40FFFFFF)
    private val done = Kit.fill(Kit.GOLD)
    private val shade = Fall(640f, 1080f, false, listOf(0x0004080F, 0xB804080F, 0xF004080F), listOf(0f, .55f, 1f))
    private val bar = RectF()
    private var card: Card? = null
    private var said = ""
    private val hide = Runnable { away() }

    init { alpha = 0f; visibility = View.INVISIBLE }

    val up get() = card != null
    var about: String = ""
        private set

    /** [note] is about the channel rather than the programme, and is what is said when there is one. [stays] until something else is said. */
    fun show(next: Card, note: String = "", stays: Boolean = false) {
        card = next
        said = note
        about = next.id
        removeCallbacks(hide)
        if (!stays) postDelayed(hide, STAYS_MS)
        invalidate()
        if (visibility == View.VISIBLE && alpha == 1f) return
        animate().cancel()
        visibility = View.VISIBLE
        // One picture of it to fade, rather than all of it drawn again for every frame.
        animate().alpha(1f).setDuration(110).withLayer()
    }

    fun away(ms: Long = 220) {
        removeCallbacks(hide)
        if (card == null) return
        card = null
        animate().cancel()
        animate().alpha(0f).setDuration(ms).withLayer().withEndAction { if (card == null) { visibility = View.INVISIBLE; last = null } }
    }
    /** What to go on drawing while it goes. */
    private var last: Card? = null

    override fun paint(c: Canvas) {
        val it = card?.also { last = it } ?: last ?: return
        shade.draw(c)
        val name = it.big.ifEmpty { it.title }
        val on = it.now.isNotEmpty()
        Kit.words(c, Kit.cut(if (on) name else it.tag, channel, 1500f), 96f, 852f, channel)
        Kit.words(c, Kit.cut(if (on) it.now else name, title, 1728f), 96f, 926f, title)
        val rest = said.ifEmpty { it.meta.removePrefix(it.now).removePrefix(" \u00b7 ").replaceFirstChar(Char::uppercase) }
        if (rest.isNotEmpty()) Kit.words(c, Kit.cut(rest, meta, 1728f), 96f, 978f, meta)
        if (it.progress in 0f..1f) {
            bar.set(96f, 1010f, 1824f, 1016f); c.drawRoundRect(bar, 3f, 3f, track)
            bar.right = 96f + 1728f * it.progress; c.drawRoundRect(bar, 3f, 3f, done)
        }
    }

    private companion object { const val STAYS_MS = 4_000L }
}
