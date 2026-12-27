package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.View
import dev.sysmoon.harbour.core.Block
import dev.sysmoon.harbour.core.GuideNav
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.blocks
import dev.sysmoon.harbour.core.titles
import dev.sysmoon.harbour.link.Listings

/**
 * The TV guide: every channel against the clock, over the whole screen but for a corner where a channel goes on playing.
 *
 * All of it is one drawing. What takes measuring is worked out when something new comes, not as it is drawn, so a press only
 * changes numbers.
 */
class GuidePage(context: Context, private val desk: Listings, private val clock: () -> Long = System::currentTimeMillis) : Layer(context) {
    private val nav get() = desk.nav
    private val words get() = nav.words

    var open = false
        private set
    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    var covered = false
        private set
    /** Whether there's a reminder for this. */
    var belled: (Station, Show) -> GuideWords.Bell = { _, _ -> GuideWords.Bell.NONE }

    /** The channel in the corner, and how far through its programme it is. Null leaves the corner to the words. */
    var corner: String? = null
        set(v) { if (field != v) { field = v; lay() } }
    var through = -1f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Its picture is up, so there's a hole to be left for it. */
    var picture = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A channel number, as far as it has been typed. */
    var typed = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Something to say in place of what OK does. */
    var note = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    private val shade = Glide(this, 0f, 140)
    /** The left edge in minutes, the first row, and the highlight: its two ends in minutes, its row, and how much of it there is. */
    private val left = Glide(this, 0f, 180)
    private val down = Glide(this, 0f, 170)
    private val start = Glide(this, 0f, 110)
    private val stop = Glide(this, 0f, 110)
    private val line = Glide(this, 0f, 110)
    private val along = Glide(this, 0f, 170)
    /** Minutes are counted from here, or they'd be too big to draw with. */
    private var base = 0L

    private val top = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val head = Kit.text(Kit.display, 72f, Kit.TEXT, -1.5f)
    private val times = Kit.text(Kit.body, 28f, 0xFFD5DDE6.toInt())
    private val about = Kit.text(Kit.body, 25f, Kit.MUTED)
    private val does = Kit.text(Kit.strong, 26f, Kit.GOLD)
    private val pill = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val hours = Kit.text(Kit.strong, 26f, Kit.MUTED)
    private val number = Kit.text(Kit.strong, 24f, Kit.MUTED)
    private val name = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val title = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val big = Kit.text(Kit.display, 120f, Kit.TEXT, -2f).apply { textAlign = Paint.Align.RIGHT }
    private val quiet = Kit.text(Kit.body, 30f, Kit.MUTED).apply { textAlign = Paint.Align.CENTER }

    private val plate = Kit.fill(0xDB14253B.toInt())
    private val on = Kit.fill(0xF0263E5E.toInt())
    private val gone = Kit.fill(0x8014253B.toInt())
    private val lit = Kit.fill(Kit.LIT)
    private val ring = Kit.stroke(Kit.GOLD, 5f)
    private val white = Kit.fill(0xFFF3F6FA.toInt())
    private val dark = Kit.fill(0xE608101D.toInt())
    private val now = Kit.fill(Kit.LIVE)
    private val edge = Kit.stroke(0x47FFFFFF, 1.5f)
    private val bell = Kit.stroke(Kit.GOLD, 2.4f)
    private val star = Kit.fill(Kit.GOLD)
    private val box = RectF()
    private val round = Path()

    /** One block as it's drawn: where it is, in minutes, and as much of what it says as there's room for. */
    private class Cell(val from: Float, val to: Float, val block: Block, val text: String)
    private class Line(val station: Station, val shows: List<Show>, val at: Long, val name: String, val cells: List<Cell>)
    private var lines = HashMap<Int, Line>()
    private var pills = emptyList<String>()
    private var widths = FloatArray(0)
    private var said = Said()
    private class Said(val top: String = "", val live: Boolean = false, val head: String = "", val times: String = "", val about: List<String> = emptyList(), val does: String = "")

    init { visibility = INVISIBLE; Glass.watch(this) }

    override fun dress() {
        does.color = Kit.gold; ring.color = Kit.gold; bell.color = Kit.gold; star.color = Kit.gold
        lines.clear()
        lay(jump = true)
    }

    fun show() {
        open = true
        typed = ""; note = ""
        base = nav.from
        lines.clear()
        lay(jump = true)
        visibility = VISIBLE
        shade.to(1f)
        invalidate()
    }

    fun close() {
        open = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    private fun minutes(t: Long) = (t - base) / 60_000f

    /** Something has changed: works out what there is to say, and sends the highlight to where it should be. */
    fun lay(jump: Boolean = false) {
        if (!open) return
        // A day or two away, a float no longer tells one minute from the next.
        if (kotlin.math.abs(nav.from - base) > 14 * 86_400_000L) base = nav.from
        val names = nav.lists.map { it.name }
        if (names != pills) { pills = names; widths = FloatArray(names.size) { pill.measureText(names[it]) + 56f } }
        val next = HashMap<Int, Line>()
        for (i in nav.top - 1..nav.top + GuideNav.PAGE) {
            val s = nav.rows.getOrNull(i) ?: continue
            val shows = nav.row(s)
            val had = lines[i]
            next[i] = if (had != null && had.station == s && had.shows === shows && had.at == nav.from) had else line(s, shows)
        }
        lines = next
        say()
        val l = minutes(nav.from)
        val r = l + WINDOW
        val block = nav.show?.let { p -> lines[nav.row]?.cells?.firstOrNull { p in it.block.shows } }
        val from = (block?.from ?: l).coerceIn(l, r)
        val to = (block?.to ?: r).coerceIn(l, r)
        // Between rows it goes straight there: it has a different shape at each.
        if (jump) { left.snap(l); down.snap(nav.top.toFloat()); start.snap(from); stop.snap(to); line.snap(nav.row.toFloat()); along.snap(scrolled()) }
        else { left.to(l); down.to(nav.top.toFloat()); start.to(from); stop.to(to); line.to(nav.row.toFloat()); along.to(scrolled()) }
        invalidate()
    }

    private fun line(s: Station, shows: List<Show>): Line {
        val l = minutes(nav.from)
        val cells = blocks(shows).map { b ->
            val from = minutes(b.start)
            val to = minutes(b.stop)
            // As it will be once everything has stopped moving.
            val room = (minOf(to, l + WINDOW) - maxOf(from, l)) * WIDE - GAP - 40f
            Cell(from, to, b, if (room < 24f) "" else Kit.cut(titles(b.shows.map { it.title }), title, room))
        }
        return Line(s, shows, nav.from, Kit.cut(s.name, name, if (s.star) 200f else 236f), cells)
    }

    /** What the highlight is on. */
    private fun say() {
        val t = clock()
        val room = if (corner != null) 1180f else 1728f
        val g = nav.group
        said = if (nav.choosing || nav.dial == null) {
            val n = g?.count ?: 0
            Said(top = "TV guide", head = g?.name.orEmpty(), times = if (g == Listings.SOURCES) "Every category just as it comes from your provider" else if (n == 1) "1 channel" else if (n > 0) "$n channels" else "",
                does = if (g == null) "" else if (g == Listings.SOURCES) "OK to choose one" else if (nav.rows.isEmpty()) "" else "Down to go in. Left and right for other lists.")
        } else {
            val s = nav.dial!!
            val p = nav.show
            val what = words.does(p, s, t, if (p == null) GuideWords.Bell.NONE else belled(s, p))
            Said(
                top = listOf(s.number.toString(), s.name, if (p == null) "" else words.whenIs(p, t)).filter { it.isNotEmpty() }.joinToString(" \u00b7 "),
                live = p != null && t in p.start until p.stop,
                head = p?.title ?: if (nav.shows.containsKey(s.key)) "No listings" else s.name,
                times = p?.let { words.times(it, t) }.orEmpty(),
                about = p?.about?.let { Kit.wrap(it.replace(SPACES, " ").trim(), about, room, 2) }.orEmpty(),
                does = what.hint)
        }.let { Said(Kit.cut(it.top, top, room - 30f), it.live, Kit.cut(it.head, head, room), it.times, it.about, it.does) }
    }

    /** How far the lists have slid, to have the chosen one on screen with some of the next. */
    private fun scrolled(): Float {
        if (widths.isEmpty()) return 0f
        var x = 0f
        for (i in 0 until nav.list.coerceAtMost(widths.size)) x += widths[i] + PILL_GAP
        val all = widths.sum() + PILL_GAP * (widths.size - 1)
        return (x - 480f).coerceIn(0f, maxOf(0f, all - 1728f))
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) visibility = View.INVISIBLE; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val all = if (a < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        val name = corner
        if (name != null && picture) {
            // Left clear for what's playing underneath. Its corners are rounded off by what's painted over them.
            c.save()
            cut(c)
            Glass.screen(c)
            c.drawColor(DIM)
            c.restore()
            corners(c)
        } else { Glass.screen(c); c.drawColor(DIM) }
        words(c)
        if (name != null) corner(c, name)
        pills(c)
        grid(c)
        if (typed.isNotEmpty()) c.drawText(typed, 1824f, 330f, big)
        c.restoreToCount(all)
    }

    private fun cut(c: Canvas) { if (Build.VERSION.SDK_INT >= 26) c.clipOutRect(NOOK) }

    private fun corners(c: Canvas) {
        if (round.isEmpty) {
            round.fillType = Path.FillType.EVEN_ODD
            round.addRect(NOOK, Path.Direction.CW)
            round.addRoundRect(NOOK, 16f, 16f, Path.Direction.CW)
        }
        c.drawPath(round, dark)
    }

    private fun corner(c: Canvas, name: String) {
        if (!picture) c.drawRoundRect(NOOK, 16f, 16f, dark)
        c.save()
        c.clipRect(NOOK.left, NOOK.bottom - 58f, NOOK.right, NOOK.bottom)
        c.drawRoundRect(NOOK, 16f, 16f, dark)
        if (through >= 0f) c.drawRect(NOOK.left, NOOK.bottom - 7f, NOOK.left + NOOK.width() * through, NOOK.bottom, now)
        c.restore()
        c.drawText(name, NOOK.left + 16f, NOOK.bottom - 21f, this.name)
        c.drawRoundRect(NOOK, 16f, 16f, edge)
    }

    private fun words(c: Canvas) {
        val w = said
        val x = if (w.live) { c.drawCircle(103f, 80f, 7f, now); 124f } else 96f
        c.drawText(w.top, x, 89f, top)
        c.drawText(w.head, 93f, 168f, head)
        c.drawText(w.times, 96f, 220f, times)
        w.about.forEachIndexed { i, s -> c.drawText(s, 96f, 264f + 34f * i, about) }
        c.drawText(note.ifEmpty { w.does }, 96f, 350f, does)
    }

    private fun pills(c: Canvas) {
        val off = along.step()
        var x = 96f - off
        for (i in pills.indices) {
            val w = widths[i]
            if (x < 1920f && x + w > 0f) {
                val chosen = i == nav.list
                val hot = chosen && nav.choosing
                box.set(x, 398f, x + w, 452f)
                c.drawRoundRect(box, 27f, 27f, if (hot) lit else if (chosen) white else plate)
                if (hot) { box.inset(-4f, -4f); c.drawRoundRect(box, 31f, 31f, ring) }
                pill.color = if (chosen) Kit.LIT_TEXT else Kit.TEXT
                c.drawText(pills[i], x + 28f, 434f, pill)
            }
            x += w + PILL_GAP
        }
    }

    private fun grid(c: Canvas) {
        val l = left.step()
        val d = down.step()
        if (nav.rows.isEmpty()) {
            val said = if (nav.group == Listings.SOURCES) "" else if (desk.waiting) "Getting your channels" else if (nav.lists.isEmpty()) "There are no channels here yet" else ""
            if (said.isNotEmpty()) c.drawText(said, 960f, 760f, quiet)
            return
        }
        // The times, and a line at now.
        val clip = c.save()
        c.clipRect(LEFT - 8f, 460f, 1920f, 1080f)
        var slot = Math.floorDiv(base + (l * 60_000f).toLong(), GuideNav.SLOT) * GuideNav.SLOT
        while (true) {
            val x = LEFT + (minutes(slot) - l) * WIDE
            if (x > 1880f) break
            if (x >= LEFT - 40f) c.drawText(words.clock(slot), x, 508f, hours)
            slot += GuideNav.SLOT
        }
        c.restoreToCount(clip)
        val rows = c.save()
        // What's sliding in or out goes under the edges, but the highlight's ring needs a little room.
        c.clipRect(0f, TOP - 12f, 1920f, 1080f)
        val hot = line.step()
        val a = start.step()
        val b = stop.step()
        val t = minutes(clock())
        for (i in d.toInt()..(d + GuideNav.PAGE).toInt()) row(c, i, TOP + (i - d) * STEP, l, t)
        if (t > l && t < l + WINDOW) (LEFT + (t - l) * WIDE).let { x -> c.drawRoundRect(x - 2f, TOP - 8f, x + 2f, TOP + GuideNav.PAGE * STEP - 6f, 2f, 2f, now) }
        if (!nav.choosing) spot(c, TOP + (hot - d) * STEP, l, a, b)
        c.restoreToCount(rows)
    }

    private fun row(c: Canvas, i: Int, y: Float, l: Float, t: Float) {
        val line = lines[i] ?: return
        if (y > 1080f || y < TOP - STEP) return
        val s = line.station
        val chosen = i == nav.row && !nav.choosing
        number.color = if (chosen) Kit.gold else Kit.MUTED
        c.drawText(s.number.toString(), 96f, y + 47f, number)
        c.drawText(line.name, 160f, y + 47f, name)
        if (s.star) Icons.draw(c, "star", 372f, y + 27f, 24f, star)
        c.save()
        c.clipRect(LEFT, y - 2f, RIGHT, y + TALL + 2f)
        if (line.cells.isEmpty()) {
            box.set(LEFT, y, RIGHT, y + TALL)
            c.drawRoundRect(box, 12f, 12f, gone)
            title.color = Kit.MUTED
            if (nav.shows.containsKey(s.key)) c.drawText("No listings", LEFT + 20f, y + 48f, title)
        }
        for (cell in line.cells) {
            if (cell.to <= l || cell.from >= l + WINDOW) continue
            place(cell.from, cell.to, l, y)
            val over = cell.to <= t
            c.drawRoundRect(box, 12f, 12f, if (t >= cell.from && t < cell.to) on else if (over && s.archive == 0) gone else plate)
            title.color = if (over && s.archive == 0) Kit.MUTED else Kit.TEXT
            if (cell.text.isNotEmpty()) c.drawText(cell.text, box.left + 20f, y + 48f, title)
            if (rung(s, cell.block)) Icons.draw(c, "bell", box.right - 44f, y + 8f, 28f, bell)
        }
        c.restore()
    }

    private fun rung(s: Station, b: Block) = b.shows.any { belled(s, it) != GuideWords.Bell.NONE }

    /** A block's place on the screen, with its left end always on it so that its name is too. */
    private fun place(from: Float, to: Float, l: Float, y: Float) {
        val x = LEFT + (maxOf(from, l) - l) * WIDE
        box.set(x, y, maxOf(LEFT + (minOf(to, l + WINDOW) - l) * WIDE - GAP, x + 8f), y + TALL)
    }

    private fun spot(c: Canvas, y: Float, l: Float, a: Float, b: Float) {
        place(a, b, l, y)
        val line = lines[nav.row]
        val cell = nav.show?.let { p -> line?.cells?.firstOrNull { p in it.block.shows } }
        c.drawRoundRect(box, 12f, 12f, lit)
        c.save()
        c.clipRect(box)
        title.color = Kit.LIT_TEXT
        c.drawText(cell?.text ?: if (line != null && nav.shows.containsKey(line.station.key)) "No listings" else "", box.left + 20f, y + 48f, title)
        c.restore()
        if (cell != null && rung(line!!.station, cell.block)) { bell.color = Kit.LIT_TEXT; Icons.draw(c, "bell", box.right - 44f, y + 8f, 28f, bell); bell.color = Kit.gold }
        box.inset(-2.5f, -2.5f)
        c.drawRoundRect(box, 14f, 14f, ring)
    }

    companion object {
        private const val TOP = 526f
        private const val STEP = 86f
        private const val TALL = 78f
        private const val LEFT = 416f
        private const val GAP = 6f
        private const val PILL_GAP = 12f
        /** A minute, across. */
        private const val WIDE = 348f / 30f
        private const val WINDOW = GuideNav.WINDOW / 60_000f
        private const val RIGHT = LEFT + WINDOW * WIDE + 4f
        private const val DIM = 0x59050A12
        private val SPACES = Regex("\\s+")
        /** Where a channel goes on playing. */
        val NOOK = RectF(1344f, 60f, 1824f, 330f)
        /** The same at home, clear of the weather and the time. */
        val HOME = RectF(1344f, 150f, 1824f, 420f)
    }
}
