package dev.sysmoon.harbour.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import dev.sysmoon.harbour.core.Block
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.GuideNav
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.ui.Pen.BLACK
import dev.sysmoon.harbour.ui.Pen.WHITE
import dev.sysmoon.harbour.ui.Pen.bar
import dev.sysmoon.harbour.ui.Pen.disc
import dev.sysmoon.harbour.ui.Pen.edge
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.tell
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write

/** What there is to say about whatever the guide's highlight is on, before it's cut to fit. [card] is its channel, with that programme's picture. */
internal class Told(
    val top: String = "", val live: Boolean = false, val head: String = "", val times: String = "", val about: String = "", val does: String = "",
    val card: Card? = null, val through: Float = -1f,
)

/** One block of a row as it's drawn: where it is, in minutes, and as much of what it says as there's room for. */
internal class Cell(val from: Float, val to: Float, val block: Block, val text: List<String>, val time: String, val bell: Boolean, val card: Card?)

/** Where the rows go. [hours] is the line the times stand on, [over] how much of a row is above its programmes, and [foot] where they go under the edge. */
internal class Grid(val left: Float, val right: Float, val top: Float, val step: Float, val tall: Float, val rows: Int, val hours: Float, val gap: Float, val over: Float = 12f, val foot: Float = 1080f) {
    /** A minute, across. */
    val wide = (right - left) / (GuideNav.WINDOW / 60_000f)
}

/** How the TV guide looks in a skin with a layout of its own. The [GuidePage] knows what's on and where the highlight is. */
internal abstract class GuideLook(protected val view: Layer, protected val pictures: Pictures) {
    abstract val grid: Grid
    /** The lists of channels are down the side, and not along the top. */
    open val side = false
    val nook = Nook.GUIDES.getValue(Kit.skin.plan)

    protected var told = Told()
        private set
    /** Something new to say. What takes measuring is done now, and not as it's drawn. */
    fun say(t: Told, corner: Boolean) {
        if (t.card?.id != told.card?.id || t.card?.scene != told.card?.scene || t.head != told.head) since = SystemClock.uptimeMillis()
        told = t
        measure(t, corner)
    }
    protected abstract fun measure(t: Told, corner: Boolean)

    abstract fun ground(c: Canvas)
    abstract fun words(c: Canvas, note: String, corner: Boolean)
    /** The lists there are to choose from. [hot] when the highlight is among them. */
    abstract fun lists(c: Canvas, names: List<String>, at: Int, hot: Boolean)
    /** What a block is called, in as many lines as there's room for in [width]. */
    abstract fun fit(title: String, width: Float, pictured: Boolean): List<String>
    abstract fun name(s: Station): List<String>
    abstract fun station(c: Canvas, y: Float, s: Station, name: List<String>, chosen: Boolean)
    /** [cell] is null for a channel without any listings, once that's [known], and there's nothing in it before then. [now] is how far along the time is, or less than nought if it's not on. */
    abstract fun cell(c: Canvas, box: RectF, cell: Cell?, now: Float, past: Boolean, known: Boolean)
    abstract fun spot(c: Canvas, box: RectF, cell: Cell?, known: Boolean)
    /** What's about to be wanted. */
    open fun ahead(cells: List<Cell>) = Unit

    protected val box = RectF()
    private var since = 0L
    private var shown: Shot? = null
    private var gone: Shot? = null
    private val come = Glide(view, 1f, 260, fades = true)

    /** The large picture of what the highlight is on. It waits for the highlight to rest, as there's a lot to go by on the way to something. */
    protected fun picture(cut: Cut) {
        val rests = SystemClock.uptimeMillis() - since
        val card = told.card
        val next = if (card == null || rests < REST_MS) null else pictures.shot(card, cut)
        // The one before stays for a moment, as going dark in between would only flicker.
        if (next == null && card != null && shown != null && rests < STAY_MS) return view.postInvalidateDelayed(STAY_MS - rests + 1)
        if (next == null && card != null && rests < REST_MS) view.postInvalidateDelayed(REST_MS - rests + 1)
        if (next === shown) return
        gone = shown; shown = next
        come.snap(0f); come.to(1f)
    }
    protected fun picture(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float) {
        val s = come.step()
        if (s >= 1f) gone = null
        box.set(l, t, r, b)
        gone?.draw(c, box, round, if (shown == null) 1f - s else 1f)
        shown?.draw(c, box, round, s)
    }
    protected fun shine(c: Canvas, much: Float) {
        val s = come.step()
        box.set(-70f, -90f, 1990f, 1150f)
        gone?.shine(c, box, much * (1f - s))
        shown?.shine(c, box, much * s)
    }
    protected fun bare() = shown == null

    /** Some words to choose between, in a line that slides along when there are more than fit. */
    protected inner class Choice(private val p: TextPaint, private val l: Float, private val r: Float, private val pad: Float, private val gap: Float, private val mid: Boolean) {
        private var names = emptyList<String>()
        private var widths = FloatArray(0)
        private val along = Glide(view, 0f, 200)
        private var all = 0f
        val left get() = if (mid) maxOf(l, (l + r - all) / 2f) else l
        val right get() = minOf(r, left + all)

        fun lay(next: List<String>, at: Int) {
            val new = next != names
            if (new) { names = next; widths = FloatArray(next.size) { p.measureText(next[it]) + pad * 2 }; all = widths.sum() + gap * (widths.size - 1).coerceAtLeast(0) }
            var x = 0f
            for (i in 0 until at.coerceAtMost(widths.size)) x += widths[i] + gap
            val to = (x - (r - l) * .3f).coerceIn(0f, maxOf(0f, all - (r - l)))
            if (new) along.snap(to) else along.to(to)
        }

        fun each(draw: (Int, Float, Float) -> Unit) {
            var x = left - along.step()
            for (i in names.indices) { if (x < r && x + widths[i] > l) draw(i, x, x + widths[i]); x += widths[i] + gap }
        }
    }

    protected fun middle(p: Paint, x: Float, s: String) = x - p.measureText(s) / 2f

    companion object {
        fun of(plan: Plan, view: Layer, pictures: Pictures): GuideLook? = when (plan) { Plan.HARBOUR -> null; Plan.FOCUS -> Lit(view, pictures); Plan.GALLERY -> Wall(view, pictures); Plan.TODAY -> Abreast(view, pictures) }

        private const val REST_MS = 120L
        private const val STAY_MS = 420L
    }

}

/** One programme large, in the light of its own picture, beside the channel itself. */
internal class Lit(view: Layer, pictures: Pictures) : GuideLook(view, pictures) {
    override val grid = Grid(left = 384f, right = 1862f, top = 700f, step = 90f, tall = 80f, rows = 4, hours = 684f, gap = 8f)
    private val top = Kit.text(Kit.body, 25f, Kit.TEXT)
    private val head = Kit.text(Kit.display, 48f, Kit.TEXT, -1.2f)
    private val times = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val about = Kit.text(Kit.body, 25f, Kit.TEXT)
    private val tab = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val title = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val time = Kit.text(Kit.body, 21f, Kit.TEXT)
    private val shade = Board.fall(0f, H, 0f to 0, .3f to 0x14000000, .62f to 0x85000000.toInt(), 1f to 0xE0000000.toInt())
    private val choice = Choice(tab, 64f, 1856f, 30f, 0f, mid = true)
    /** It's in the middle until there's something beside it. */
    private val at = Glide(view, 600f, 320)
    private var first = true
    private var line = ""
    private var heads = emptyList<String>()
    private var abouts = emptyList<String>()

    override fun measure(t: Told, corner: Boolean) {
        line = Kit.cut(t.top, top, W - 110f)
        heads = Kit.wrap(t.head, head, W - 80f, 2)
        abouts = Kit.wrap(t.about, about, 1240f, 2)
        val x = if (corner) nook.at.left - 32f - W else MID - W / 2f
        if (first) at.snap(x) else at.to(x, ease = Board.MOVE)
        first = false
    }

    override fun ground(c: Canvas) { c.drawColor(BLACK); picture(Cut.WIDE); shine(c, .5f) }

    override fun words(c: Canvas, note: String, corner: Boolean) {
        val x = at.step()
        val t = told
        fill(c, x, Y, x + W, Y + H, ROUND, 0x1FFFFFFF)
        if (t.card == null) {
            heads.forEachIndexed { i, s -> write(c, s, middle(head, x + W / 2f, s), Y + H / 2f + i * 54f, head, WHITE) }
            write(c, t.times, middle(about, x + W / 2f, t.times), Y + H / 2f + 48f + (heads.size - 1) * 54f, about, SOFT)
        } else {
            if (bare()) icon(c, "tv", x + W / 2f - 55f, Y + 70f, 110f, 0x66FFFFFF, 1.1f)
            picture(c, x, Y, x + W, Y + H, ROUND)
            within(c, x, Y, x + W, Y + H, ROUND) { c.save(); c.translate(0f, Y); c.drawRect(x, 0f, x + W, H, shade); c.restore() }
            var y = Y + H - 40f
            if (t.through >= 0f) { bar(c, x + 40f, y - 4f, x + W - 40f, 6f, t.through, 0x4DFFFFFF, WHITE); y -= 32f }
            write(c, t.times, x + 40f, y, times, 0xE0FFFFFF.toInt())
            y -= 46f
            for (s in heads.asReversed()) { write(c, s, x + 38f, y, head, WHITE); y -= 54f }
            if (t.live) disc(c, x + 48f, y - 5f, 7f, RED)
            write(c, line, x + if (t.live) 66f else 40f, y + 4f, top, SOFT)
        }
        abouts.forEachIndexed { i, s -> write(c, s, middle(about, MID, s), 562f + i * 33f, about, SOFT) }
        val does = Prompts.cut(note.ifEmpty { t.does }, tab, 1792f)
        tell(c, does, MID - Prompts.width(does, tab) / 2f, 638f, tab, WHITE)
    }

    override fun lists(c: Canvas, names: List<String>, at: Int, hot: Boolean) {
        choice.lay(names, at)
        if (names.isEmpty()) return
        val l = choice.left - 7f
        val r = choice.right + 7f
        fill(c, l, 24f, r, 88f, 32f, 0x24FFFFFF)
        within(c, l + 7f, 31f, r - 7f, 81f, 25f) {
            choice.each { i, a, b ->
                val on = i == at
                if (on) fill(c, a, 31f, b, 81f, 25f, if (hot) WHITE else 0x47FFFFFF)
                write(c, names[i], a + 30f, 65f, tab, if (on && hot) BLACK else if (on) WHITE else SOFT)
            }
        }
    }

    override fun fit(title: String, width: Float, pictured: Boolean) = (width - 44f).let { if (it < 24f) emptyList() else listOf(Kit.cut(title, this.title, it)) }
    override fun name(s: Station) = listOf(Kit.cut(s.name, title, if (s.star) 190f else 224f))
    override fun station(c: Canvas, y: Float, s: Station, name: List<String>, chosen: Boolean) {
        write(c, s.number.toString(), 64f, y + 49f, title, if (chosen) WHITE else 0x8CFFFFFF.toInt())
        write(c, name[0], 134f, y + 49f, title, if (chosen) WHITE else SOFT)
        if (s.star) icon(c, "star", 334f, y + 28f, 24f, SOFT)
    }

    override fun cell(c: Canvas, box: RectF, cell: Cell?, now: Float, past: Boolean, known: Boolean) {
        fill(c, box.left, box.top, box.right, box.bottom, CELL, if (now >= 0f) 0x33FFFFFF else if (past) 0x12FFFFFF else 0x21FFFFFF)
        // As much of it as has been.
        if (now > box.left) within(c, box.left, box.top, box.right, box.bottom, CELL) { fill(c, box.left, box.top, now, box.bottom, 0f, 0x21FFFFFF) }
        said(c, box, cell, known, if (past) 0x80FFFFFF.toInt() else WHITE)
    }
    override fun spot(c: Canvas, box: RectF, cell: Cell?, known: Boolean) {
        fill(c, box.left - 3f, box.top - 3f, box.right + 3f, box.bottom + 3f, CELL + 3f, WHITE)
        within(c, box.left, box.top, box.right, box.bottom, CELL) { said(c, box, cell, known, BLACK) }
    }
    private fun said(c: Canvas, box: RectF, cell: Cell?, known: Boolean, ink: Int) {
        if (cell == null) return if (known) write(c, "No listings", box.left + 22f, box.top + 49f, title, part(ink, .7f)) else Unit
        val s = cell.text.firstOrNull() ?: return
        write(c, s, box.left + 22f, box.top + 38f, title, ink)
        if (box.width() > 120f) write(c, cell.time, box.left + 22f, box.top + 65f, time, part(ink, .68f))
        if (cell.bell) icon(c, "bell", box.right - 42f, box.top + 12f, 26f, ink, 2.2f)
    }

    private companion object {
        const val MID = 960f
        const val W = 720f
        const val H = 405f
        const val Y = 112f
        const val ROUND = 44f
        const val CELL = 24f
        const val SOFT = 0xC7FFFFFF.toInt()
        const val RED = 0xFFFF5A52.toInt()
    }
}

/** What's on, hung on a wall: a picture for every programme, in rows against the clock, with the lists of channels down the side. */
internal class Wall(view: Layer, pictures: Pictures) : GuideLook(view, pictures) {
    override val grid = Grid(left = 584f, right = 1888f, top = 372f, step = 174f, tall = 160f, rows = 4, hours = 354f, gap = 12f)
    override val side = true
    private val large = Kit.text(Kit.display, 46f, Kit.TEXT, -.8f)
    private val head = Kit.text(Kit.display, 58f, Kit.TEXT, -1.2f)
    private val top = Kit.text(Kit.body, 25f, Kit.TEXT)
    private val times = Kit.text(Kit.body, 27f, Kit.TEXT)
    private val list = Kit.text(Kit.strong, 27f, Kit.TEXT)
    private val title = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val time = Kit.text(Kit.body, 22f, Kit.TEXT)
    private val shade = Board.fall(0f, 100f, 0f to 0, 1f to 0xCC000000.toInt())
    private val down = Glide(view, 0f, 200)
    private var line = ""
    private var name = ""
    private var whenIs = ""
    private var abouts = emptyList<String>()

    override fun measure(t: Told, corner: Boolean) {
        val room = (if (corner) nook.at.left - 48f else 1880f) - X
        line = Kit.cut(t.top, top, room - 30f)
        name = Kit.cut(t.head, head, room)
        whenIs = Kit.cut(t.times, times, room)
        abouts = Kit.wrap(t.about, top, room, 2)
    }

    override fun ground(c: Canvas) = c.drawColor(Kit.skin.page)

    override fun words(c: Canvas, note: String, corner: Boolean) {
        val t = told
        write(c, "TV guide", 44f, 106f, large, INK)
        val room = (if (corner) nook.at.left - 48f else 1880f) - X
        if (t.card == null) { write(c, name, X, 138f, head, INK); write(c, whenIs, X, 186f, times, DIM) }
        else {
            if (t.live) disc(c, X + 8f, 66f, 7f, RED)
            write(c, line, X + if (t.live) 26f else 0f, 75f, top, DIM)
            write(c, name, X - 2f, 138f, head, INK)
            write(c, whenIs, X, 184f, times, INK)
            abouts.forEachIndexed { i, s -> write(c, s, X, 226f + i * 33f, top, DIM) }
        }
        tell(c, Prompts.cut(note.ifEmpty { t.does }, top, room), X, 308f, top, INK)
    }

    override fun lists(c: Canvas, names: List<String>, at: Int, hot: Boolean) {
        val most = 13
        down.to(((at - most / 2) * HIGH).coerceIn(0f, maxOf(0f, (names.size - most) * HIGH)))
        val y0 = 150f - down.step()
        c.save()
        c.clipRect(0f, 142f, 360f, 1080f)
        names.forEachIndexed { i, s ->
            val y = y0 + i * HIGH
            if (y > 1080f || y < 80f) return@forEachIndexed
            val on = i == at
            if (on) fill(c, 24f, y, 336f, y + HIGH - 6f, 20f, if (hot) INK else Kit.skin.well)
            write(c, Kit.cut(s, list, 272f), 44f, y + 42f, list, if (on && hot) Kit.skin.page else if (on) INK else DIM)
        }
        c.restore()
    }

    // A short one is all picture, and a longer one has room beside it for what it's called.
    override fun fit(title: String, width: Float, pictured: Boolean): List<String> = when {
        width < 70f -> emptyList()
        !pictured -> Kit.wrap(title, this.title, width - 40f, 3)
        width <= SHORT -> listOf(Kit.cut(title, this.title, width - 40f))
        else -> Kit.wrap(title, this.title, width - SHOWN - 48f, 3)
    }
    override fun name(s: Station) = Kit.wrap(s.name, title, 180f, 2)
    override fun station(c: Canvas, y: Float, s: Station, name: List<String>, chosen: Boolean) {
        val at = y + 80f - (name.size * 31f + 30f) / 2f
        write(c, s.number.toString(), X, at + 20f, time, DIM)
        if (s.star) icon(c, "star", X + time.measureText(s.number.toString()) + 12f, at + 2f, 20f, LEAF, 2.2f)
        name.forEachIndexed { i, l -> write(c, l, X, at + 52f + i * 31f, title, if (chosen) INK else SOFT) }
    }

    override fun ahead(cells: List<Cell>) = cells.forEach { it.card?.let { k -> pictures.shot(k, Cut.SMALL) } }

    override fun cell(c: Canvas, box: RectF, cell: Cell?, now: Float, past: Boolean, known: Boolean) {
        val (l, t, r, b) = arrayOf(box.left, box.top, box.right, box.bottom)
        val seen = if (past) .42f else 1f
        fill(c, l, t, r, b, ROUND, part(if (now >= 0f) Kit.skin.well else Kit.skin.tile, if (past) .6f else 1f))
        if (cell == null) return if (known) write(c, "No listings", l + 24f, t + 88f, title, DIM) else Unit
        val shot = cell.card?.let { pictures.shot(it, Cut.SMALL) }
        val short = r - l <= SHORT
        if (cell.card != null && short) {
            within(c, l, t, r, b, ROUND) {
                this.box.set(l, t, r, b)
                shot?.draw(c, this.box, 0f, seen)
                if (shot != null && cell.text.isNotEmpty()) { c.save(); c.translate(0f, b - 100f); shade.alpha = (255 * seen).toInt(); c.drawRect(l, 0f, r, 100f, shade); c.restore() }
            }
            cell.text.firstOrNull()?.let { write(c, it, l + 20f, b - 20f, title, part(WHITE, if (past) .6f else 1f)) }
        } else {
            var x = l + 24f
            if (cell.card != null) {
                within(c, l, t, r, b, ROUND) { this.box.set(l, t, l + SHOWN, b); shot?.draw(c, this.box, 0f, seen) }
                x = l + SHOWN + 24f
            }
            val y = (t + b) / 2f - (cell.text.size * 32f + 30f) / 2f + 24f
            cell.text.forEachIndexed { i, s -> write(c, s, x, y + i * 32f, title, part(INK, if (past) .5f else 1f)) }
            if (cell.text.isNotEmpty()) write(c, cell.time, x, y + cell.text.size * 32f, time, part(DIM, if (past) .6f else 1f))
        }
        if (now > l) within(c, l, t, r, b, ROUND) { fill(c, l, b - 6f, r, b, 0f, 0x4DFFFFFF); fill(c, l, b - 6f, now, b, 0f, RED) }
        if (cell.bell) { disc(c, r - 32f, t + 32f, 20f, 0xB3000000.toInt()); icon(c, "bell", r - 44f, t + 20f, 24f, WHITE, 2.2f) }
    }
    override fun spot(c: Canvas, box: RectF, cell: Cell?, known: Boolean) {
        edge(c, box.left - 3f, box.top - 3f, box.right + 3f, box.bottom + 3f, ROUND + 3f, Kit.skin.page, 4f)
        edge(c, box.left - 7f, box.top - 7f, box.right + 7f, box.bottom + 7f, ROUND + 7f, INK, 5f)
    }

    private companion object {
        const val X = 392f
        const val HIGH = 70f
        const val ROUND = 18f
        /** How wide a picture is, and the most that one can be stretched to. */
        const val SHOWN = 284f
        const val SHORT = 400f
        const val INK = 0xFFEEF2EE.toInt()
        const val SOFT = 0xFFD3DCD6.toInt()
        const val DIM = 0xFFA3B0A8.toInt()
        const val LEAF = 0xFFC5E8CF.toInt()
        const val RED = 0xFFFF6F66.toInt()
    }
}

/** A tile about one programme, and beside it one with all the channels. */
internal class Abreast(view: Layer, pictures: Pictures) : GuideLook(view, pictures) {
    override val grid = Grid(left = 728f, right = 1836f, top = 214f, step = 121f, tall = 74f, rows = 7, hours = 158f, gap = 8f, over = 40f, foot = 1026f)
    private val top = Kit.text(Kit.body, 24f, Kit.TEXT)
    private val head = Kit.text(Kit.display, 46f, Kit.TEXT, -1f)
    private val times = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val about = Kit.text(Kit.body, 25f, Kit.TEXT)
    private val tab = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val title = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val time = Kit.text(Kit.body, 21f, Kit.TEXT)
    private val choice = Choice(tab, 728f, 1828f, 26f, 8f, mid = false)
    private var line = ""
    private var heads = emptyList<String>()
    private var abouts = emptyList<String>()
    private val ink get() = Kit.tone(Kit.TEXT)
    private val dim get() = Kit.tone(Kit.MUTED)

    private fun foot(corner: Boolean) = if (corner) nook.at.top - G else FOOT
    private fun high(corner: Boolean) = if (corner) 236f else 344f

    override fun measure(t: Told, corner: Boolean) {
        line = Kit.cut(t.top, top, R - L - 100f)
        heads = Kit.wrap(t.head, head, R - L - 64f, 2)
        // As much of what it's about as there's room for.
        val room = foot(corner) - (TOP + (if (t.card == null) 0f else high(corner)) + 62f + heads.size * 52f + 74f) - 76f
        abouts = Kit.wrap(t.about, about, R - L - 64f, (room / 33f).toInt().coerceIn(0, 9))
        if ((room / 33f).toInt() < 1) abouts = emptyList()
    }

    override fun ground(c: Canvas) = c.drawColor(Kit.skin.page)

    override fun words(c: Canvas, note: String, corner: Boolean) {
        val t = told
        val foot = foot(corner)
        fill(c, L, TOP, R, foot, ROUND, Kit.skin.tile)
        fill(c, R + G, TOP, 1856f, FOOT, ROUND, Kit.skin.tile)
        picture(Cut.WIDE)
        val x = L + 32f
        var y = TOP + 62f
        if (t.card != null) {
            val b = TOP + high(corner)
            within(c, L, TOP, R, foot, ROUND) {
                fill(c, L, TOP, R, b, 0f, Kit.skin.well)
                if (bare()) icon(c, "tv", (L + R) / 2f - 45f, (TOP + b) / 2f - 45f, 90f, part(dim, .6f), 1.2f)
                picture(c, L, TOP, R, b, 0f)
            }
            y = b + 46f
        }
        if (t.live) disc(c, x + 7f, y - 8f, 7f, Kit.tone(Kit.LIVE))
        write(c, line, x + if (t.live) 24f else 0f, y, top, dim)
        for (s in heads) { y += 52f; write(c, s, x - 1f, y, head, ink) }
        y += 42f
        write(c, t.times, x, y, times, ink)
        if (t.through >= 0f) bar(c, x, y + 18f, R - 32f, 7f, t.through, part(ink, .14f), ink)
        y += 60f
        for (s in abouts) { write(c, s, x, y, about, dim); y += 33f }
        val does = Prompts.cut(note.ifEmpty { t.does }, about, R - L - 64f)
        tell(c, does, x, foot - 32f, about, ink)
    }

    override fun lists(c: Canvas, names: List<String>, at: Int, hot: Boolean) {
        choice.lay(names, at)
        c.save()
        c.clipRect(712f, 48f, 1844f, 128f)
        choice.each { i, a, b ->
            val on = i == at
            fill(c, a, 60f, b, 112f, 26f, if (on) ink else Kit.skin.well)
            if (on && hot) edge(c, a - 5.5f, 54.5f, b + 5.5f, 117.5f, 31.5f, ink, 4f)
            write(c, names[i], a + 26f, 94f, tab, if (on) Kit.skin.page else ink)
        }
        c.restore()
    }

    override fun fit(title: String, width: Float, pictured: Boolean) = (width - 36f).let { if (it < 24f) emptyList() else listOf(Kit.cut(title, this.title, it)) }
    override fun name(s: Station) = listOf(s.name)
    override fun station(c: Canvas, y: Float, s: Station, name: List<String>, chosen: Boolean) {
        val n = s.number.toString()
        write(c, n, 730f, y - 12f, time, dim)
        var x = 730f + time.measureText(n) + 12f
        write(c, name[0], x, y - 12f, title, if (chosen) ink else dim)
        x += title.measureText(name[0]) + 12f
        if (s.star) icon(c, "star", x, y - 30f, 21f, dim, 2.2f)
    }

    override fun cell(c: Canvas, box: RectF, cell: Cell?, now: Float, past: Boolean, known: Boolean) {
        fill(c, box.left, box.top, box.right, box.bottom, CELL, Kit.skin.well)
        if (now >= 0f) within(c, box.left, box.top, box.right, box.bottom, CELL) { fill(c, box.left, box.top, box.right, box.bottom, 0f, part(ink, .05f)); fill(c, box.left, box.top, now, box.bottom, 0f, part(ink, .1f)) }
        said(c, box, cell, known, if (past) part(ink, .5f) else ink)
    }
    override fun spot(c: Canvas, box: RectF, cell: Cell?, known: Boolean) {
        fill(c, box.left - 2f, box.top - 2f, box.right + 2f, box.bottom + 2f, CELL + 2f, ink)
        within(c, box.left, box.top, box.right, box.bottom, CELL) { said(c, box, cell, known, Kit.skin.page) }
    }
    private fun said(c: Canvas, box: RectF, cell: Cell?, known: Boolean, colour: Int) {
        if (cell == null) return if (known) write(c, "No listings", box.left + 18f, box.top + 46f, title, part(colour, .7f)) else Unit
        val s = cell.text.firstOrNull() ?: return
        write(c, s, box.left + 18f, box.top + 34f, title, colour)
        if (box.width() > 110f) write(c, cell.time, box.left + 18f, box.top + 60f, time, part(colour, .72f))
        if (cell.bell) icon(c, "bell", box.right - 38f, box.top + 10f, 24f, colour, 2.2f)
    }

    private companion object {
        const val L = 64f
        const val R = 676f
        const val TOP = 40f
        const val FOOT = 1040f
        const val G = 24f
        const val ROUND = 40f
        const val CELL = 20f
    }
}
