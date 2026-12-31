package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import dev.sysmoon.harbour.core.GuideNav
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.blocks
import dev.sysmoon.harbour.core.titles
import dev.sysmoon.harbour.link.Listings

/** The TV guide: every channel against the clock. */
class GuidePage(context: Context, private val desk: Listings, private val pictures: Pictures, private val clock: () -> Long = System::currentTimeMillis) : Spread(context) {
    private val nav get() = desk.nav
    private val words get() = nav.words
    /** Another skin has a look of its own for it, and places of its own for everything. */
    private var look: GuideLook? = null
    private val grid get() = look?.grid ?: GRID
    override val nook get() = look?.nook ?: Nook.GUIDE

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
    private val ring = Kit.ring(5f)
    private val now = Kit.fill(Kit.LIVE)
    private val bell = Kit.stroke(Kit.GOLD, 2.4f)
    private val star = Kit.fill(Kit.GOLD)
    private val box = RectF()

    private class Line(val station: Station, val shows: List<Show>, val at: Long, val name: List<String>, val cells: List<Cell>)
    private var lines = HashMap<Int, Line>()

    override fun dress() {
        ring.tone = Kit.gold; lit.tone = Kit.gold; bell.tone = Kit.gold; star.tone = Kit.gold
        pills.dress()
        suit()
        super.dress()
    }

    override fun opening() { base = nav.from; suit() }

    private fun suit() {
        look = GuideLook.of(Kit.skin.plan, this, pictures)
        nav.fits = grid.rows
        nav.side = look?.side == true
        lines.clear()
    }

    /** What there are reminders for has changed. */
    fun fresh() { lines.clear(); lay() }

    private fun minutes(t: Long) = (t - base) / 60_000f

    override fun lay(jump: Boolean) {
        if (!open) return
        // A day or two away, a float no longer tells one minute from the next.
        if (kotlin.math.abs(nav.from - base) > 14 * 86_400_000L) base = nav.from
        pills.lay(nav.lists.map { it.name }, nav.list, jump)
        val next = HashMap<Int, Line>()
        for (i in nav.top - 1..nav.top + nav.fits) {
            val s = nav.rows.getOrNull(i) ?: continue
            val shows = nav.row(s)
            val had = lines[i]
            next[i] = if (had != null && had.station == s && had.shows === shows && had.at == nav.from) had else line(s, shows)
        }
        lines = next
        look?.let(::fetch)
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

    /** The pictures there are to see, and before anybody goes there those a few rows and half an hour further on. The last to be asked for is the first to be fetched. */
    private fun fetch(look: GuideLook) {
        val near = nav.top until nav.top + nav.fits
        for (i in (nav.top - FAR until nav.top + nav.fits + FAR).sortedByDescending { if (it < near.first) near.first - it else maxOf(0, it - near.last) }) {
            val s = nav.rows.getOrNull(i) ?: continue
            val until = nav.from + GuideNav.WINDOW
            look.ahead(nav.row(s).filter { it.picture.isNotEmpty() && it.stop > nav.from && it.start < until + GuideNav.SLOT }.sortedByDescending { it.start }.map { pictured(s, it) })
        }
    }

    private fun line(s: Station, shows: List<Show>): Line {
        val l = minutes(nav.from)
        val cells = blocks(shows).map { b ->
            val from = minutes(b.start)
            val to = minutes(b.stop)
            // As it will be once everything has stopped moving.
            val wide = (minOf(to, l + WINDOW) - maxOf(from, l)) * grid.wide - grid.gap
            val room = wide - 40f
            val said = titles(b.shows.map { it.title })
            val shown = if (look == null) null else b.shows.firstOrNull { it.picture.isNotEmpty() }
            val bell = b.shows.any { belled(s, it) != GuideWords.Bell.NONE }
            val text = look?.fit(said, if (bell) wide - 32f else wide, shown != null) ?: if (room < 24f) emptyList() else listOf(Kit.cut(said, title, room))
            Cell(from, to, b, text, words.clock(b.start), bell, shown?.let { pictured(s, it) })
        }
        return Line(s, shows, nav.from, look?.name(s) ?: listOf(Kit.cut(s.name, name, if (s.star) 200f else 236f)), cells)
    }

    /** A channel's card, for the picture of one of its programmes. */
    private fun pictured(s: Station, p: Show?) = desk.card(s).copy(scene = p?.picture.orEmpty())

    /** What the highlight is on. */
    private fun say() {
        val t = clock()
        val g = nav.group
        val told = if (nav.choosing || nav.dial == null) {
            val n = g?.count ?: 0
            Told(top = "TV guide", head = g?.name.orEmpty(), times = if (g == Listings.SOURCES) "As your provider lists them" else if (n == 1) "1 channel" else if (n > 0) "$n channels" else "",
                does = if (g == null) "" else if (g == Listings.SOURCES) "[OK] Choose" else if (nav.rows.isEmpty()) "" else if (nav.side) "[Up][Down] Change list   [Right] Channels" else "[Left][Right] Change list   [Down] Channels")
        } else {
            val s = nav.dial!!
            val p = nav.show
            val what = words.does(p, s, t, if (p == null) GuideWords.Bell.NONE else belled(s, p))
            val live = p != null && t in p.start until p.stop
            Told(
                top = listOf(s.number.toString(), s.name, if (p == null) "" else words.whenIs(p, t)).filter { it.isNotEmpty() }.joinToString(" \u00b7 "),
                live = live,
                head = p?.title ?: if (nav.shows.containsKey(s.key)) "No listings" else s.name,
                times = p?.let { words.times(it, t) }.orEmpty(),
                about = p?.let { desk.about(s, it) }?.replace(SPACES, " ")?.trim().orEmpty(),
                does = Prompt.line(what.hint, if (nav.lists.size > 1) "[Back] Lists" else ""),
                card = pictured(s, p),
                through = if (live) (t - p!!.start).toFloat() / (p.stop - p.start).coerceAtLeast(1) else -1f)
        }
        look?.let { return it.say(told, corner != null) }
        say(Said(told.top, told.live, told.head, told.times, Kit.wrap(told.about, about, room, 2), told.does))
    }

    override fun paint(c: Canvas) {
        val look = look ?: return super.paint(c)
        val name = corner
        val all = c.save()
        // Left clear for what's playing underneath.
        if (name != null && picture) c.clipOutPath(nook.path)
        look.ground(c)
        c.restoreToCount(all)
        look.words(c, note, name != null)
        if (name != null) nook.draw(c, name, through, picture)
        look.lists(c, nav.lists.map { it.name }, nav.list, nav.choosing)
        grid(c)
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
        val g = grid
        val own = look
        // The times, and a line at now.
        val clip = c.save()
        c.clipRect(g.left - 8f, g.hours - 48f, 1920f, 1080f)
        var slot = Math.floorDiv(base + (l * 60_000f).toLong(), GuideNav.SLOT) * GuideNav.SLOT
        while (true) {
            val x = g.left + (minutes(slot) - l) * g.wide
            if (x > g.right + if (own == null) 72f else -40f) break
            if (x >= g.left - 40f) c.drawText(words.clock(slot), x, g.hours, hours)
            slot += GuideNav.SLOT
        }
        c.restoreToCount(clip)
        minutes(clock()).let { t -> if (own != null && t > l && t < l + WINDOW) Pen.disc(c, g.left + (t - l) * g.wide, g.hours + 9f, 5f, now.color) }
        val rows = c.save()
        // What's sliding in or out goes under the edges, but the highlight's ring needs a little room.
        c.clipRect(0f, g.top - g.over, 1920f, g.foot)
        val hot = line.step()
        val a = start.step()
        val b = stop.step()
        val t = minutes(clock())
        val seen = d.toInt()..(d + g.rows).toInt()
        fun top(i: Float) = g.top + (i - d) * g.step
        for (i in seen) if (own == null) plates(c, i, top(i.toFloat()), l, t) else hung(c, own, i, top(i.toFloat()), l, t)
        // Over the programmes, but not over what they're called.
        if (t > l && t < l + WINDOW) (g.left + (t - l) * g.wide).let { x -> if (own == null) c.slab(x - 2f, g.top - 8f, x + 2f, top(minOf(nav.rows.size.toFloat(), g.rows + d)) - (g.step - g.tall) + 2f, 2f, 2f, now) }
        if (own == null) for (i in seen) row(c, i, top(i.toFloat()), l, t)
        if (!nav.choosing) {
            if (own == null) spot(c, top(hot), l, a, b) else {
                place(a, b, l, top(hot))
                val at = lines[nav.row]
                own.spot(c, box, nav.show?.let { p -> at?.cells?.firstOrNull { p in it.block.shows } }, at != null && nav.shows.containsKey(at.station.key))
            }
        }
        c.restoreToCount(rows)
    }

    /** A row as the skin has it. */
    private fun hung(c: Canvas, look: GuideLook, i: Int, y: Float, l: Float, t: Float) {
        val line = lines[i] ?: return
        val g = look.grid
        if (y > 1080f || y < g.top - g.step) return
        look.station(c, y, line.station, line.name, i == nav.row && !nav.choosing)
        c.save()
        c.clipRect(g.left, y - 2f, g.right, y + g.tall + 2f)
        if (line.cells.isEmpty()) { box.set(g.left, y, g.right - g.gap, y + g.tall); look.cell(c, box, null, now = -1f, past = true, known = nav.shows.containsKey(line.station.key)) }
        for (cell in line.cells) {
            if (cell.to <= l || cell.from >= l + WINDOW) continue
            place(cell.from, cell.to, l, y)
            look.cell(c, box, cell, now = if (t >= cell.from && t < cell.to) g.left + (t - l) * g.wide else -1f, past = cell.to <= t && line.station.archive == 0, known = true)
        }
        c.restore()
    }

    /** What's behind the words of a row. */
    private fun plates(c: Canvas, i: Int, y: Float, l: Float, t: Float) {
        val line = lines[i] ?: return
        if (y > 1080f || y < TOP - STEP) return
        if (line.cells.isEmpty()) { box.set(LEFT, y, RIGHT, y + TALL); c.slab(box, 12f, 12f, gone) }
        c.save()
        c.clipRect(LEFT, y - 2f, RIGHT, y + TALL + 2f)
        for (cell in line.cells) {
            if (cell.to <= l || cell.from >= l + WINDOW) continue
            place(cell.from, cell.to, l, y)
            c.slab(box, 12f, 12f, if (t >= cell.from && t < cell.to) on else if (cell.to <= t && line.station.archive == 0) gone else plate)
        }
        c.restore()
    }

    private fun row(c: Canvas, i: Int, y: Float, l: Float, t: Float) {
        val line = lines[i] ?: return
        if (y > 1080f || y < TOP - STEP) return
        val s = line.station
        val chosen = i == nav.row && !nav.choosing
        number.tone = if (chosen) Kit.gold else Kit.MUTED
        c.drawText(s.number.toString(), 96f, y + 47f, number)
        c.drawText(line.name[0], 160f, y + 47f, name)
        if (s.star) Icons.draw(c, "star", 372f, y + 27f, 24f, star)
        c.save()
        c.clipRect(LEFT, y - 2f, RIGHT, y + TALL + 2f)
        if (line.cells.isEmpty() && nav.shows.containsKey(s.key)) { title.tone = Kit.MUTED; c.drawText("No listings", LEFT + 20f, y + 48f, title) }
        for (cell in line.cells) {
            if (cell.to <= l || cell.from >= l + WINDOW) continue
            place(cell.from, cell.to, l, y)
            title.tone = if (cell.to <= t && s.archive == 0) Kit.MUTED else Kit.TEXT
            if (cell.text.isNotEmpty()) c.drawText(cell.text[0], box.left + 20f, y + 48f, title)
            if (cell.bell) Icons.draw(c, "bell", box.right - 44f, y + 8f, 28f, bell)
        }
        c.restore()
    }

    /** A block's place on the screen, with its left end always on it so that its name is too. */
    private fun place(from: Float, to: Float, l: Float, y: Float) {
        val g = grid
        val x = g.left + (maxOf(from, l) - l) * g.wide
        box.set(x, y, maxOf(g.left + (minOf(to, l + WINDOW) - l) * g.wide - g.gap, x + 8f), y + g.tall)
    }

    private fun spot(c: Canvas, y: Float, l: Float, a: Float, b: Float) {
        place(a, b, l, y)
        val line = lines[nav.row]
        val cell = nav.show?.let { p -> line?.cells?.firstOrNull { p in it.block.shows } }
        c.slab(box, 12f, 12f, lit)
        c.save()
        c.clipRect(box)
        title.tone = Kit.on(Kit.LIT_TEXT)
        c.drawText(if (cell != null) cell.text.firstOrNull().orEmpty() else if (line != null && nav.shows.containsKey(line.station.key)) "No listings" else "", box.left + 20f, y + 48f, title)
        c.restore()
        if (cell?.bell == true) { bell.tone = Kit.on(Kit.LIT_TEXT); Icons.draw(c, "bell", box.right - 44f, y + 8f, 28f, bell); bell.tone = Kit.gold }
        box.inset(-2.5f, -2.5f)
        c.slab(box, 14f, 14f, ring)
    }

    companion object {
        private const val TOP = 526f
        private const val STEP = 86f
        private const val TALL = 78f
        private const val LEFT = 416f
        private const val RIGHT = 1812f
        private const val WINDOW = GuideNav.WINDOW / 60_000f
        /** How many rows further on have their pictures fetched. */
        private const val FAR = 3
        private val GRID = Grid(LEFT, right = 1808f, TOP, STEP, TALL, rows = GuideNav.PAGE, hours = 508f, gap = 6f)
        private val SPACES = Regex("\\s+")
    }
}
