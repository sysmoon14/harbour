package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * Something about TV that takes the whole screen, but for a corner where a channel goes on playing: the guide, or the football.
 *
 * All of it is one drawing. What takes measuring is worked out when something new comes, not as it is drawn, so a press only
 * changes numbers.
 */
abstract class Spread(context: Context) : Layer(context) {
    var open = false
        private set
    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    var covered = false
        private set

    /** The channel in the corner, and how far through its programme it is. Null leaves the corner to the words. */
    var corner: String? = null
        set(v) { if (field != v) { field = v; lay() } }
    var through = -1f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Where that corner is. */
    open val nook get() = Nook.GUIDE
    /** Its picture is up, so there's a hole to be left for it. */
    var picture = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Something to say in place of what OK does. */
    var note = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    protected val top = Kit.text(Kit.strong, 26f, Kit.TEXT)
    protected val head = Kit.text(Kit.display, 72f, Kit.TEXT, -1.5f)
    protected val times = Kit.text(Kit.body, 28f, 0xFFD5DDE6.toInt())
    protected val about = Kit.text(Kit.body, 25f, Kit.MUTED)
    private val does = Kit.text(Kit.strong, 26f, Kit.GOLD)
    private val now = Kit.fill(Kit.LIVE)
    /** How far across the words at the top may go. */
    protected val room get() = if (corner != null) 1180f else 1728f

    /** What's said at the top, about whatever the highlight is on. [live] when it's on now. */
    protected class Said(val top: String = "", val live: Boolean = false, val head: String = "", val times: String = "", val about: List<String> = emptyList(), val does: String = "")
    protected var said = Said()
        private set
    protected fun say(it: Said) { said = Said(Kit.cut(it.top, top, room - 30f), it.live, Kit.cut(it.head, head, room), Kit.cut(it.times, times, room), it.about, it.does) }

    override val spoken get() = aloud(said.top, said.head, said.times)

    init { alpha = 0f; visibility = INVISIBLE; Glass.watch(this) }

    override fun dress() { does.tone = Kit.gold; lay(jump = true) }

    /** [over] is what it takes the place of. If that has covered the screen then so has this, or the menus would show between them. */
    fun show(over: Spread? = null) {
        val quickly = over?.covered == true
        open = true
        covered = quickly
        note = ""
        opening()
        lay(jump = true)
        visibility = VISIBLE
        if (quickly) { animate().cancel(); alpha = 1f }
        else fade(1f) { if (open && !covered) { covered = true; covering(true) } }
        invalidate()
    }

    /** What's here is drawn once and kept as a picture for as long as this takes: all of it again for every frame is more than some TVs keep up with. */
    private fun fade(to: Float, then: () -> Unit) {
        animate().cancel()
        animate().alpha(to).setDuration(140).setInterpolator(SETTLE).withLayer().withEndAction(then)
    }

    fun close() {
        open = false
        if (covered) { covered = false; covering(false) }
        fade(0f) { if (!open) visibility = View.INVISIBLE }
    }

    /** Something has changed: works out what there is to say, and sends the highlight to where it should be. */
    abstract fun lay(jump: Boolean = false)
    protected open fun opening() = Unit
    protected abstract fun body(c: Canvas)

    override fun paint(c: Canvas) {
        val name = corner
        if (name != null && picture) {
            // Left clear for what's playing underneath. Its corners are rounded off by what's painted over them.
            c.save()
            c.clipOutRect(Nook.GUIDE.at)
            Glass.screen(c)
            c.drawColor(Kit.tone(DIM))
            c.restore()
            Glass.screen(c, Nook.GUIDE.corners, DIM)
        } else { Glass.screen(c); c.drawColor(Kit.tone(DIM)) }
        words(c)
        if (name != null) Nook.GUIDE.draw(c, name, through, picture)
        body(c)
    }

    private fun words(c: Canvas) {
        val w = said
        val x = if (w.live) { c.drawCircle(103f, 80f, 7f, now); 124f } else 96f
        c.drawText(w.top, x, 89f, top)
        c.drawText(w.head, 93f, 168f, head)
        c.drawText(w.times, 96f, 220f, times)
        w.about.forEachIndexed { i, s -> c.drawText(s, 96f, 264f + 34f * i, about) }
        Prompts.draw(c, Prompts.cut(note.ifEmpty { w.does }, does, room), 96f, 350f, does)
    }

    /** A line of things to choose between, under the words. It slides along to keep the chosen one on screen with some of the next. */
    protected inner class Pills {
        private val label = Kit.text(Kit.strong, 25f, Kit.TEXT)
        private val plate = Kit.fill(0xDB14253B.toInt())
        /** Where the highlight is. The chosen one is white while it's somewhere else, so this has to look nothing like that. */
        private val lit = Kit.fill(Kit.GOLD)
        private val white = Kit.fill(0xFFF3F6FA.toInt())
        private val ring = Kit.ring(5f)
        private val along = Glide(this@Spread, 0f, 170)
        private var names = emptyList<String>()
        private var widths = FloatArray(0)
        private val box = android.graphics.RectF()

        fun lay(all: List<String>, at: Int, jump: Boolean) {
            if (all != names) { names = all; widths = FloatArray(all.size) { label.measureText(all[it]) + 56f } }
            val to = scrolled(at)
            if (jump) along.snap(to) else along.to(to)
        }

        fun dress() { ring.tone = Kit.gold; lit.tone = Kit.gold; names = emptyList() }

        private fun scrolled(at: Int): Float {
            if (widths.isEmpty()) return 0f
            var x = 0f
            for (i in 0 until at.coerceAtMost(widths.size)) x += widths[i] + GAP
            val all = widths.sum() + GAP * (widths.size - 1)
            return (x - 480f).coerceIn(0f, maxOf(0f, all - 1728f))
        }

        /** [hot] when the highlight is up here. The [chosen] one is marked either way, unless there's nothing to choose. */
        fun draw(c: Canvas, chosen: Int, hot: Boolean, mark: Boolean = true) {
            var x = 96f - along.step()
            for (i in names.indices) {
                val w = widths[i]
                if (x < 1920f && x + w > 0f) {
                    val on = i == chosen && (hot || mark)
                    box.set(x, 398f, x + w, 452f)
                    c.slab(box, 27f, 27f, if (on && (hot || Kit.skin !== Skin.HARBOUR)) lit else if (on) white else plate)
                    if (on && hot) { box.inset(-2.5f, -2.5f); c.slab(box, 29.5f, 29.5f, ring) }
                    label.tone = if (on) Kit.on(Kit.LIT_TEXT) else Kit.TEXT
                    c.drawText(names[i], x + 28f, 434f, label)
                }
                x += w + GAP
            }
        }
    }

    private companion object {
        val SETTLE = android.view.animation.DecelerateInterpolator(1.5f)
        const val DIM = 0x59050A12
        const val GAP = 12f
    }
}
