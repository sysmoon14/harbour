package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import dev.sysmoon.harbour.core.Card

/** Where a channel goes on playing while something else has the rest of the screen, and what is drawn round it. */
class Nook(val at: RectF) {
    /** The same, with its corners taken off. */
    val path by Fitted { Path().apply { addSlab(at, R) } }
    /** Those corners, for something that can only leave a square hole. */
    val corners by Fitted { Path().apply { fillType = Path.FillType.EVEN_ODD; addRect(at, Path.Direction.CW); addSlab(at, R) } }
    private val edge = Kit.stroke(0x47FFFFFF, 1.5f)
    private val dark = Kit.fill(0xE608101D.toInt())
    private val shut = Kit.fill(0xFF08101D.toInt())
    private val now = Kit.fill(Kit.LIVE)
    private val track = Kit.fill(0x42FFFFFF)
    private val words = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val ring = Kit.ring(5f)

    /** [through] is how much of its programme has gone, or less than nought. */
    fun draw(c: Canvas, name: String, through: Float, picture: Boolean, lit: Float = 0f) {
        if (!picture) c.slab(at, R, R, shut)
        c.save()
        val bar = through >= 0f
        c.clipRect(at.left, at.bottom - if (bar) 66f else 58f, at.right, at.bottom)
        c.slab(at, R, R, dark)
        c.restore()
        // In from the edge, which is round at its ends.
        if (bar) {
            val l = at.left + 16f
            val w = at.width() - 32f
            c.slab(l, at.bottom - 18f, l + w, at.bottom - 12f, 3f, 3f, track)
            c.slab(l, at.bottom - 18f, l + maxOf(6f, w * through), at.bottom - 12f, 3f, 3f, now)
        }
        c.drawText(Kit.cut(name, words, at.width() - 32f), at.left + 16f, at.bottom - if (bar) 31f else 21f, words)
        c.slab(at, R, R, edge)
        if (lit <= 0f) return
        ring.tone = Kit.gold
        ring.alpha = (255 * lit).toInt()
        c.slab(at.left - 4f, at.top - 4f, at.right + 4f, at.bottom + 4f, R + 4f, R + 4f, ring)
    }

    companion object {
        const val R = 16f
        val GUIDE = Nook(RectF(1344f, 60f, 1824f, 330f))
        /** At home, clear of the weather and the time, and of whatever else is there in each layout. */
        private val PLACES = mapOf(Plan.HARBOUR to Nook(RectF(1344f, 150f, 1824f, 420f)), Plan.FOCUS to Nook(RectF(1616f, 124f, 1880f, 272.5f)),
            Plan.GALLERY to Nook(RectF(1496f, 40f, 1880f, 256f)), Plan.TODAY to Nook(RectF(1292f, 152f, 1832f, 455.75f)))
        val HOME get() = PLACES.getValue(Kit.skin.plan)
        /** In the TV guide. The football is laid out the same in all of them, and so has the first. */
        internal val GUIDES = mapOf(Plan.HARBOUR to GUIDE, Plan.FOCUS to Nook(RectF(976f, 112f, 1696f, 517f)), Plan.GALLERY to Nook(RectF(1496f, 40f, 1880f, 256f)), Plan.TODAY to Nook(RectF(64f, 696f, 676f, 1040.25f)))
    }
}

/** The channel that carries on in a corner of the menus. */
class Corner(context: Context) : Layer(context) {
    private var name = ""
    private var through = -1f
    var up = false
        private set
    var lit = false
        set(v) { if (field != v) { field = v; heat.to(if (v) 1f else 0f); invalidate() } }
    private val heat = Glide(this, 0f, 110)
    /** What can be done with it just now, for as long as it can. */
    var tip = ""
        set(v) { if (field != v) { field = v; if (v.isNotEmpty()) last = v; note.to(if (v.isEmpty()) 0f else 1f); invalidate() } }
    private var last = ""
    private val note = Glide(this, 0f, 140)
    private val soft = Kit.text(Kit.strong, 24f, Kit.gold)
    private val plate = Kit.fill(0)

    init { visibility = View.INVISIBLE }

    fun show(name: String, through: Float) {
        if (up && name == this.name && through == this.through) return
        this.name = name
        this.through = through
        invalidate()
        if (up) return
        up = true
        animate().cancel()
        alpha = 0f
        visibility = View.VISIBLE
        // Its picture is still on its way there.
        animate().alpha(1f).setStartDelay(120).setDuration(140)
    }

    fun away() {
        if (!up) return
        up = false
        lit = false
        tip = ""
        animate().cancel()
        animate().alpha(0f).setStartDelay(0).setDuration(100).withEndAction { if (!up) visibility = View.INVISIBLE }
    }

    override fun dress() { soft.tone = Kit.gold; invalidate() }

    override fun paint(c: Canvas) {
        val h = heat.step()
        Nook.HOME.draw(c, name, through, picture = true, lit = h)
        val n = note.step()
        if (h > 0f) say(c, "[OK] Full screen   [Back] Stop", h) else if (n > 0f) say(c, last, n)
    }

    /** On something dark, as there could be anything behind it. */
    private fun say(c: Canvas, what: String, seen: Float) {
        plate.tone = 0xFF08101D.toInt()
        plate.alpha = (0xD9 * seen).toInt()
        val at = Nook.HOME.at
        val wide = Prompts.width(what, soft) + 32f
        val l = minOf(at.left, at.right - wide)
        c.slab(l, at.bottom + 12f, l + wide, at.bottom + 56f, 22f, 22f, plate)
        soft.alpha = (255 * seen).toInt()
        Prompts.draw(c, what, l + 16f, at.bottom + 43f, soft)
    }
}

/** Dims everything but the channel in the corner, if there is one there. */
class Veil(context: Context) : Layer(context) {
    var gap: Nook? = null
        set(v) { if (field !== v) { field = v; invalidate() } }
    override fun paint(c: Canvas) { gap?.let { c.clipOutPath(it.path) }; c.drawColor(Kit.tone(0xFF020409.toInt())) }
}

/** The other channels, along the foot of the one that's on. */
class Others(context: Context, pictures: Pictures) : android.widget.FrameLayout(context) {
    private val shade = object : Layer(context) {
        private val fall = Fall(560f, 1080f, false, listOf(0x0004080F, 0xF004080F), listOf(0f, .62f))
        override fun paint(c: Canvas) = fall.draw(c)
    }
    private val rail = Rail(context, pictures)
    private var cards = emptyList<Card>()
    private var title = ""
    private var at = 0
    var open = false
        private set
    val picked: Card? get() = cards.getOrNull(at)
    private val hide = Runnable { close() }

    init { addView(shade); addView(rail); alpha = 0f; visibility = View.INVISIBLE }

    override fun hasOverlappingRendering() = false

    fun show(all: List<Card>, title: String, on: Int) {
        cards = all
        this.title = title
        at = on.coerceIn(0, maxOf(0, all.lastIndex))
        open = true
        rail.show(cards, title, at, hot = true, jump = true)
        animate().cancel()
        visibility = View.VISIBLE
        animate().alpha(1f).setDuration(120)
        stay()
    }

    /** The same channels, saying what's on now. */
    fun change(all: List<Card>) { if (open && all.size == cards.size) { cards = all; rail.show(all, title, at, hot = true, jump = false) } }

    fun move(by: Int) {
        stay()
        val to = (at + by).coerceIn(0, maxOf(0, cards.lastIndex))
        if (to == at) return
        at = to
        rail.show(cards, title, at, hot = true, jump = false)
    }

    private fun stay() { removeCallbacks(hide); postDelayed(hide, STAYS_MS) }

    fun close() {
        removeCallbacks(hide)
        if (!open) return
        open = false
        animate().cancel()
        animate().alpha(0f).setDuration(160).withEndAction { if (!open) visibility = View.INVISIBLE }
    }

    fun dress() { rail.dress(); shade.invalidate() }

    private companion object { const val STAYS_MS = 8_000L }
}

/** A channel's number, as far as it has been typed, and what the channel is made of for whoever asked. Top right. */
class Typed(context: Context) : Layer(context) {
    var digits = ""
        set(v) { if (field != v) { field = v; if (v.isNotEmpty()) since = SystemClock.uptimeMillis(); invalidate() } }
    private var since = 0L
    /** Name and value, a line at a time. */
    var facts = emptyList<Pair<String, String>>()
        set(v) { if (field != v) { field = v; invalidate() } }
    private val big = Kit.text(Kit.display, 88f, Kit.TEXT, -1f).apply { textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }
    private val quiet = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val strong = Kit.text(Kit.strong, 24f, Kit.TEXT).apply { fontFeatureSettings = "tnum" }

    override fun paint(c: Canvas) {
        if (facts.isNotEmpty()) {
            val h = facts.size * 38f + 40f
            Glass.pane(c, 96f, 48f, 676f, 48f + h, 28f, lone = true)
            facts.forEachIndexed { i, (what, value) -> c.drawText(what, 128f, 102f + i * 38f, quiet); c.drawText(Kit.cut(value, strong, 310f), 340f, 102f + i * 38f, strong) }
        }
        if (digits.isEmpty()) return
        val w = maxOf(200f, big.measureText(digits) + 96f)
        Glass.pane(c, 1824f - w, 48f, 1824f, 188f, 36f, lone = true)
        c.drawText(digits, 1824f - w / 2f, 149f, big)
    }
}
