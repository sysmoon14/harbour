package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import dev.sysmoon.harbour.core.Block
import dev.sysmoon.harbour.core.GuideNav
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.blocks
import dev.sysmoon.harbour.core.titles
import dev.sysmoon.harbour.link.Listings

/** The TV guide: every channel against the clock. */
class GuidePage(context: Context, private val desk: Listings, private val clock: () -> Long = System::currentTimeMillis) : Spread(context) {
    private val nav get() = desk.nav
    private val words get() = nav.words

    /** Whether there's a reminder for this. */
    var belled: (Station, Show) -> GuideWords.Bell = { _, _ -> GuideWords.Bell.NONE }

    /** The left edge in minutes, the first row, and the highlight: its two ends in minutes, its row, and how much of it there is. */
    private val left = Glide(this, 0f, 180)
    private val down = Glide(this, 0f, 170)
    private val start = Glide(this, 0f, 110)
    private val stop = Glide(this, 0f, 110)
    private val line = Glide(this, 0f, 110)
    private val pills = Pills()
    /** Minutes are counted from here, or they'd be too big to draw with. */
    private var base = 0L

    private val hours = Kit.text(Kit.strong, 26f, Kit.MUTED)
    private val number = Kit.text(Kit.strong, 24f, Kit.MUTED)
    private val name = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val title = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val quiet = Kit.text(Kit.body, 30f, Kit.MUTED).apply { textAlign = Paint.Align.CENTER }

    private val plate = Kit.fill(0xDB14253B.toInt())
    private val on = Kit.fill(0xF0263E5E.toInt())
    private val gone = Kit.fill(0x8014253B.toInt())
    private val lit = Kit.fill(Kit.GOLD)
    private val ring = Kit.stroke(Kit.GOLD, 5f)
    private val now = Kit.fill(Kit.LIVE)
    private val bell = Kit.stroke(Kit.GOLD, 2.4f)
    private val star = Kit.fill(Kit.GOLD)
    private val box = RectF()

    /** One block as it's drawn: where it is, in minutes, and as much of what it says as there's room for. */
    private class Cell(val from: Float, val to: Float, val block: Block, val text: String, val bell: Boolean)
    private class Line(val station: Station, val shows: List<Show>, val at: Long, val name: String, val cells: List<Cell>)
    private var lines = HashMap<Int, Line>()

    override fun dress() {
        ring.color = Kit.gold; lit.color = Kit.gold; bell.color = Kit.gold; star.color = Kit.gold
        pills.dress()
        lines.clear()
        super.dress()
    }

    override fun opening() { base = nav.from; lines.clear() }

    /** What there are reminders for has changed. */
    fun fresh() { lines.clear(); lay() }

    private fun minutes(t: Long) = (t - base) / 60_000f

    override fun lay(jump: Boolean) {
        if (!open) return
        // A day or two away, a float no longer tells one minute from the next.
        if (kotlin.math.abs(nav.from - base) > 14 * 86_400_000L) base = nav.from
        pills.lay(nav.lists.map { it.name }, nav.list, jump)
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
        if (jump) { left.snap(l); down.snap(nav.top.toFloat()); start.snap(from); stop.snap(to); line.snap(nav.row.toFloat()) }
        else { left.to(l); down.to(nav.top.toFloat()); start.to(from); stop.to(to); line.to(nav.row.toFloat()) }
        invalidate()
    }

    private fun line(s: Station, shows: List<Show>): Line {
        val l = minutes(nav.from)
        val cells = blocks(shows).map { b ->
            val from = minutes(b.start)
            val to = minutes(b.stop)
            // As it will be once everything has stopped moving.
            val room = (minOf(to, l + WINDOW) - maxOf(from, l)) * WIDE - GAP - 40f
            Cell(from, to, b, if (room < 24f) "" else Kit.cut(titles(b.shows.map { it.title }), title, room), b.shows.any { belled(s, it) != GuideWords.Bell.NONE })
        }
        return Line(s, shows, nav.from, Kit.cut(s.name, name, if (s.star) 200f else 236f), cells)
    }

    /** What the highlight is on. */
    private fun say() {
        val t = clock()
        val g = nav.group
        say(if (nav.choosing || nav.dial == null) {
            val n = g?.count ?: 0
            Said(top = "TV guide", head = g?.name.orEmpty(), times = if (g == Listings.SOURCES) "As your provider lists them" else if (n == 1) "1 channel" else if (n > 0) "$n channels" else "",
                does = if (g == null) "" else if (g == Listings.SOURCES) "[OK] Choose" else if (nav.rows.isEmpty()) "" else "[Left][Right] Change list   [Down] Channels")
        } else {
            val s = nav.dial!!
            val p = nav.show
            val what = words.does(p, s, t, if (p == null) GuideWords.Bell.NONE else belled(s, p))
            Said(
                top = listOf(s.number.toString(), s.name, if (p == null) "" else words.whenIs(p, t)).filter { it.isNotEmpty() }.joinToString(" \u00b7 "),
                live = p != null && t in p.start until p.stop,
                head = p?.title ?: if (nav.shows.containsKey(s.key)) "No listings" else s.name,
                times = p?.let { words.times(it, t) }.orEmpty(),
                about = p?.let { desk.about(s, it) }?.let { Kit.wrap(it.replace(SPACES, " ").trim(), about, room, 2) }.orEmpty(),
                does = Prompt.line(what.hint, if (nav.lists.size > 1) "[Back] Lists" else ""))
        })
    }

    override fun body(c: Canvas) {
        pills.draw(c, nav.list, nav.choosing)
        grid(c)
    }

    private fun grid(c: Canvas) {
        val l = left.step()
        val d = down.step()
        if (nav.rows.isEmpty()) {
            val said = if (nav.group == Listings.SOURCES) "" else if (desk.waiting) "Getting your channels" else if (nav.lists.isEmpty()) "No channels yet" else ""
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
        val seen = d.toInt()..(d + GuideNav.PAGE).toInt()
        for (i in seen) plates(c, i, TOP + (i - d) * STEP, l, t)
        // Over the programmes, but not over what they're called.
        if (t > l && t < l + WINDOW) (LEFT + (t - l) * WIDE).let { x -> c.drawRoundRect(x - 2f, TOP - 8f, x + 2f, TOP + (minOf(nav.rows.size.toFloat() - d, GuideNav.PAGE.toFloat())) * STEP - 6f, 2f, 2f, now) }
        for (i in seen) row(c, i, TOP + (i - d) * STEP, l, t)
        if (!nav.choosing) spot(c, TOP + (hot - d) * STEP, l, a, b)
        c.restoreToCount(rows)
    }

    /** What's behind the words of a row. */
    private fun plates(c: Canvas, i: Int, y: Float, l: Float, t: Float) {
        val line = lines[i] ?: return
        if (y > 1080f || y < TOP - STEP) return
        if (line.cells.isEmpty()) { box.set(LEFT, y, RIGHT, y + TALL); c.drawRoundRect(box, 12f, 12f, gone) }
        c.save()
        c.clipRect(LEFT, y - 2f, RIGHT, y + TALL + 2f)
        for (cell in line.cells) {
            if (cell.to <= l || cell.from >= l + WINDOW) continue
            place(cell.from, cell.to, l, y)
            c.drawRoundRect(box, 12f, 12f, if (t >= cell.from && t < cell.to) on else if (cell.to <= t && line.station.archive == 0) gone else plate)
        }
        c.restore()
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
        if (line.cells.isEmpty() && nav.shows.containsKey(s.key)) { title.color = Kit.MUTED; c.drawText("No listings", LEFT + 20f, y + 48f, title) }
        for (cell in line.cells) {
            if (cell.to <= l || cell.from >= l + WINDOW) continue
            place(cell.from, cell.to, l, y)
            title.color = if (cell.to <= t && s.archive == 0) Kit.MUTED else Kit.TEXT
            if (cell.text.isNotEmpty()) c.drawText(cell.text, box.left + 20f, y + 48f, title)
            if (cell.bell) Icons.draw(c, "bell", box.right - 44f, y + 8f, 28f, bell)
        }
        c.restore()
    }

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
        if (cell?.bell == true) { bell.color = Kit.LIT_TEXT; Icons.draw(c, "bell", box.right - 44f, y + 8f, 28f, bell); bell.color = Kit.gold }
        box.inset(-2.5f, -2.5f)
        c.drawRoundRect(box, 14f, 14f, ring)
    }

    companion object {
        private const val TOP = 526f
        private const val STEP = 86f
        private const val TALL = 78f
        private const val LEFT = 416f
        private const val GAP = 6f
        /** A minute, across. */
        private const val WIDE = 348f / 30f
        private const val WINDOW = GuideNav.WINDOW / 60_000f
        private const val RIGHT = LEFT + WINDOW * WIDE + 4f
        private val SPACES = Regex("\\s+")
    }
}
