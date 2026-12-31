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
    val badges: List<String> = emptyList(), val at: Long = 0, val mark: String = "", val hint: String = "",
    /** The earliest moment Silo has kept, if it has any, whether the provider has what was before that, and the moment it is now. */ val since: Long = 0, val before: Boolean = false, val now: Long = 0) {
    /** How far along something was, or is. */
    fun along(t: Long) = if (stop > start) ((t - start).toFloat() / (stop - start)).coerceIn(0f, 1f) else 0f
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
    private val rest = Kit.fill(0xFFD5DDE6.toInt())
    private val small = Kit.text(Kit.strong, 20f, 0xFFD5DDE6.toInt())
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
        // It may only just have been told to go, and not have started.
        animate().cancel()
        if (visibility == View.VISIBLE && alpha == 1f) return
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
        plate.color = Kit.tone(it.card.colour)
        c.slab(box, 16f, 16f, plate)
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
            c.slab(96f, 946f, 1824f, 954f, 4f, 4f, track)
            if (it.since > 0) reach(c, it) else c.slab(96f, 946f, 96f + 1728f * far, 954f, 4f, 4f, done)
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

    /**
     * What there is to go back to. Silo's own is solid, and there at once. The provider's is fainter, as it takes a moment to come, and there's none of
     * it where the line is empty. It's red as far as they've got, and there's a mark where one takes over from the other, and another at now.
     */
    private fun reach(c: Canvas, it: Airing) {
        val at = it.through; val now = it.along(it.now); val since = it.along(it.since)
        fun part(from: Float, to: Float, strong: Boolean) {
            fun some(a: Float, b: Float, p: Paint) { if (b > a) { p.alpha = if (strong) 255 else FAINT; c.drawRect(96f + 1728f * a, 946f, 96f + 1728f * b, 954f, p); p.alpha = 255 } }
            some(from, minOf(to, at), done); some(maxOf(from, at), to, rest)
        }
        if (it.before) part(0f, minOf(since, now), false)
        part(since, now, true)
        val there = 96f + 1728f * since
        if (since > 0f) c.drawRect(there - 1.5f, 940f, there + 1.5f, 960f, knob)
        val live = 96f + 1728f * now
        val behind = it.now - it.at > BEHIND_MS && it.now < it.stop
        val says = "Live"
        if (behind) { c.drawRect(live - 1.5f, 940f, live + 1.5f, 960f, knob); c.drawText(says, (live - small.measureText(says) / 2f).coerceIn(96f, 1824f - small.measureText(says)), 934f, small) }
        // Said only where there's room for it, between that and the other end.
        val end = if (behind) live - small.measureText(says) / 2f - 16f else live
        if (end - there > small.measureText("Recorded") + 8f) c.drawText("Recorded", there + if (since > 0f) 10f else 0f, 934f, small)
        if (it.before && there - 96f > small.measureText("Catch-up") + 16f) c.drawText("Catch-up", there - 10f - small.measureText("Catch-up"), 934f, small)
    }

    private companion object { /** Of what the provider has. */ const val FAINT = 100; const val BEHIND_MS = 20_000L; const val STAYS_MS = 4_500L }
}
