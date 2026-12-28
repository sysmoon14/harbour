package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import dev.sysmoon.harbour.core.Card

/**
 * What there is to say about a channel that's on: which it is, what it has on and until when, and what comes next. Times are in
 * milliseconds. [at] is the moment on the screen, which isn't now if it's something shown earlier, or paused.
 */
class Airing(val card: Card, val number: Int = 0, val title: String = "", val start: Long = 0, val stop: Long = 0, val next: String = "", val nextAt: Long = 0,
    val badges: List<String> = emptyList(), val at: Long = 0, val mark: String = "", val hint: String = "") {
    val id get() = card.id
    val name get() = card.big.ifEmpty { card.title }
    val through get() = if (stop > start && at > 0) ((at - start).toFloat() / (stop - start)).coerceIn(0f, 1f) else -1f
}

/** Which channel this is and what's on, along the foot of the screen for a few seconds. Nothing at all once it has gone. */
class Banner(context: Context, private val pictures: Pictures, private val clock: (Long) -> String) : Layer(context) {
    private val channel = Kit.text(Kit.strong, 28f, Kit.GOLD)
    private val title = Kit.text(Kit.display, 60f, Kit.TEXT, -1f)
    private val meta = Kit.text(Kit.body, 26f, 0xFFD5DDE6.toInt())
    private val strong = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val big = Kit.text(Kit.display, 38f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val plate = Kit.fill(0)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val track = Kit.fill(0x42FFFFFF)
    private val done = Kit.fill(Kit.LIVE)
    private val knob = Kit.fill(Kit.TEXT)
    private val shade = Fall(520f, 1080f, false, listOf(0x0004080F, 0xBD04080F, 0xF204080F), listOf(0f, .46f, .8f))
    private val badges = Badges()
    private val box = RectF()

    private var on: Airing? = null
    /** What to go on drawing while it goes. */
    private var last: Airing? = null
    private var said = ""
    private var stays = false
    private val hide = Runnable { away() }
    // Measured once for each thing it says.
    private var name = emptyList<String>()
    private var head = ""
    private var follows = ""
    private var foot = ""

    init { alpha = 0f; visibility = View.INVISIBLE }

    val up get() = on != null
    /** What it has to say about the channel itself. */
    val note get() = said
    var about: String = ""
        private set

    /** [note] is about the channel rather than the programme, and is what is said when there is one. [stays] until something else is said. */
    fun show(next: Airing, note: String = "", stays: Boolean = false) {
        on = next
        last = next
        said = note
        about = next.id
        this.stays = stays
        lay(next)
        removeCallbacks(hide)
        if (!stays) postDelayed(hide, STAYS_MS)
        invalidate()
        if (visibility == View.VISIBLE && alpha == 1f) return
        animate().cancel()
        visibility = View.VISIBLE
        // One picture of it to fade, rather than all of it drawn again for every frame.
        animate().alpha(1f).setDuration(110).withLayer()
    }

    /** The same one with something changed about it, if it's up. It doesn't stay any longer for that. */
    fun change(next: Airing) {
        if (on == null || on?.id != next.id) return
        on = next
        last = next
        lay(next)
        invalidate()
    }

    fun away(ms: Long = 220) {
        removeCallbacks(hide)
        if (on == null) return
        on = null
        animate().cancel()
        animate().alpha(0f).setDuration(ms).withLayer().withEndAction { if (on == null) { visibility = View.INVISIBLE; last = null } }
    }

    private fun lay(it: Airing) {
        name = Kit.wrap(it.name, big, 210f, 2)
        val room = if (it.next.isEmpty()) 1420f else 1000f
        head = Kit.cut(it.title.ifEmpty { it.name }, title, room)
        follows = Kit.cut(it.next, strong, 420f)
        foot = Prompts.cut(said.ifEmpty { it.hint }, meta, 1400f)
    }

    override fun paint(c: Canvas) {
        val it = last ?: return
        shade.draw(c)
        // The channel's own mark, or its name where that would be.
        box.set(96f, 782f, 332f, 916f)
        plate.color = it.card.colour
        c.drawRoundRect(box, 16f, 16f, plate)
        val logo = pictures.card(it.card)
        if (logo != null) {
            val b = logo.bitmap
            val k = maxOf(box.width() / b.width, box.height() / b.height)
            c.save()
            c.clipRect(box)
            box.set(214f - b.width * k / 2f, 849f - b.height * k / 2f, 214f + b.width * k / 2f, 849f + b.height * k / 2f)
            c.drawBitmap(b, null, box, mark)
            c.restore()
        } else name.forEachIndexed { i, s -> c.drawText(s, 214f, 862f + (i - (name.size - 1) / 2f) * 44f, big) }

        val said = listOf(if (it.number > 0) "${it.number}" else "", if (it.title.isEmpty()) "" else it.name, it.mark).filter { s -> s.isNotEmpty() }.joinToString(" \u00b7 ")
        c.drawText(said, 368f, 818f, channel)
        badges.draw(c, it.badges, 368f + if (said.isEmpty()) 0f else channel.measureText(said) + 20f, 818f)
        c.drawText(head, 366f, 894f, title)
        if (follows.isNotEmpty()) {
            meta.textAlign = Paint.Align.RIGHT
            strong.textAlign = Paint.Align.RIGHT
            c.drawText("Next at ${clock(it.nextAt)}", 1824f, 858f, meta)
            c.drawText(follows, 1824f, 894f, strong)
            meta.textAlign = Paint.Align.LEFT
            strong.textAlign = Paint.Align.LEFT
        }
        val far = it.through
        if (far >= 0f) {
            c.drawRoundRect(96f, 946f, 1824f, 954f, 4f, 4f, track)
            c.drawRoundRect(96f, 946f, 96f + 1728f * far, 954f, 4f, 4f, done)
            if (it.mark.isNotEmpty()) c.drawCircle(96f + 1728f * far, 950f, 11f, knob)
            c.drawText(clock(it.start), 96f, 1000f, strong)
            strong.textAlign = Paint.Align.RIGHT
            c.drawText(clock(it.stop), 1824f, 1000f, strong)
            strong.textAlign = Paint.Align.LEFT
        }
        if (foot.isEmpty()) return
        meta.textAlign = Paint.Align.CENTER
        Prompts.draw(c, foot, 960f, 1000f, meta)
        meta.textAlign = Paint.Align.LEFT
    }

    private companion object { const val STAYS_MS = 4_500L }
}
