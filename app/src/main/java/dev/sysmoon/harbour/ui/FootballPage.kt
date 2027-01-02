package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import dev.sysmoon.harbour.core.Club
import dev.sysmoon.harbour.core.FootballNav
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Lead
import dev.sysmoon.harbour.core.Line
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.link.Fixtures

/** Football, and any other sport there is: matches by competition, and for each one the channels that have it. */
class FootballPage(context: Context, private val desk: Fixtures, private val pictures: Pictures, private val clock: () -> Long = System::currentTimeMillis) : Spread(context) {
    private val nav get() = desk.nav
    private val words get() = nav.words

    /** How far the lines have gone up, and the highlight: where it is among them, how far across, and how tall. */
    private val up = Glide(this, 0f, 170)
    private val spot = Glide(this, 0f, 110)
    private val across = Glide(this, 0f, 110)
    private val tall = Glide(this, 0f, 110)
    private val pills = Pills()

    private val part = Kit.text(Kit.strong, 26f, Kit.MUTED)
    private val time = Kit.text(Kit.strong, 25f, Kit.MUTED).apply { fontFeatureSettings = "tnum" }
    private val left = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val right = Kit.text(Kit.strong, 28f, Kit.TEXT).apply { textAlign = Paint.Align.RIGHT }
    private val score = Kit.text(Kit.display, 34f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val small = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val end = Kit.text(Kit.strong, 24f, Kit.MUTED).apply { textAlign = Paint.Align.RIGHT }
    private val under = Kit.text(Kit.strong, 24f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val quiet = Kit.text(Kit.body, 30f, Kit.MUTED).apply { textAlign = Paint.Align.CENTER }
    private val initials = Kit.text(Kit.strong, 20f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }

    private val plate = Kit.fill(0xDB14253B.toInt())
    private val on = Kit.fill(0xF0263E5E.toInt())
    private val gone = Kit.fill(0x8014253B.toInt())
    private val lit = Kit.fill(Kit.GOLD)
    private val ring = Kit.ring(5f)
    private val now = Kit.fill(Kit.LIVE)
    private val bell = Kit.stroke(Kit.GOLD, 2.4f)
    private val star = Kit.fill(Kit.GOLD)
    private val disc = Kit.fill(0x33FFFFFF)
    private val art = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val place = RectF()

    /** A line as it's drawn: as much of what it says as there's room for. */
    private sealed class Drawn(val line: Line) {
        class Head(line: Line.Head) : Drawn(line)
        class Game(line: Line.Game, val time: String, val home: String, val away: String, val score: String, val cup: String, val bell: Boolean) : Drawn(line) { val match = line.match }
        class Channel(line: Line.Channel, val name: String, val why: String, val more: String) : Drawn(line) { val lead = line.lead }
        class Clubs(line: Line.Clubs, val names: List<String>) : Drawn(line) { val clubs = line.clubs }
    }
    private var lines = emptyList<Drawn>()
    /** What there is to say when there are no lines. */
    private var empty = emptyList<String>()

    override fun dress() {
        ring.tone = Kit.gold; lit.tone = Kit.gold; bell.tone = Kit.gold; star.tone = Kit.gold
        pills.dress()
        super.dress()
    }

    override fun lay(jump: Boolean) {
        if (!open) return
        pills.lay(nav.tabs.map { it.name }, nav.tab, jump)
        lines = nav.lines.map(::drawn)
        empty = if (lines.isEmpty()) Kit.wrap(nothing(), quiet, 1200f, 3) else emptyList()
        say()
        val i = nav.at
        val line = nav.lines.getOrNull(i)
        val y = if (i < 0) 0f else nav.top(i)
        val x = if (line is Line.Clubs) nav.across * CELL else 0f
        val h = line?.tall ?: 0f
        // Up at the top there's no highlight here, so it doesn't come from anywhere.
        if (jump || i < 0 || tall.target == 0f) { spot.snap(y); across.snap(x); tall.snap(h) } else { spot.to(y); across.to(x); tall.to(h) }
        if (jump) up.snap(nav.scroll) else up.to(nav.scroll)
        invalidate()
    }

    private fun drawn(line: Line): Drawn = when (line) {
        is Line.Head -> Drawn.Head(line)
        is Line.Game -> line.match.let { m ->
            Drawn.Game(line, when (m.state) { Match.State.ON -> Kit.cut(words.minute(m), time, 200f); Match.State.COMING -> if (m.timed) words.clock(m.kickoff) else "All day"; Match.State.OVER -> if (m.versus) m.badge else "Over"; Match.State.OFF -> Kit.cut(m.detail, time, 200f) },
                if (m.versus) Kit.cut(m.home.short, right, SIDE) else Kit.cut(listOf(m.home.short, m.note).filter { it.isNotEmpty() }.distinct().joinToString(" \u00b7 "), left, WHOLE), Kit.cut(m.away.short, left, SIDE), if (!m.versus) "" else if (m.brief && m.state != Match.State.OFF) "${m.homeScore}\u2013${m.awayScore}" else "v",
                if (nav.cup == null) m.cup.short else "", nav.bell(m.id) != GuideWords.Bell.NONE && m.state == Match.State.COMING)
        }
        is Line.Channel -> line.lead.let { l -> Drawn.Channel(line, Kit.cut(l.name, left, 560f), Kit.cut(l.why, small, 620f), listOf(l.quality, l.country).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")) }
        is Line.Clubs -> Drawn.Clubs(line, line.clubs.map { Kit.cut(it.short, under, CELL - 36f) })
    }

    private fun nothing(): String {
        val m = nav.match
        val here = nav.tabs.getOrNull(nav.tab)?.id
        return when {
            m != null && m.state == Match.State.OFF -> ""
            m != null && nav.looking -> "Checking your channels"
            m != null && m.state == Match.State.OVER -> if (m.versus) "This match is over" else "This is over"
            m != null && m.state == Match.State.ON -> "Not on your channels"
            m != null -> "Not on your channels yet. Check on the day."
            !desk.here -> if (desk.waiting) "Getting the matches" else "No competitions yet. Choose some on your phone, under Live TV."
            here == FootballNav.CLUBS && nav.club == null -> if (desk.clubless) "Couldn\u2019t get the teams. Try again." else "Getting the teams"
            desk.waiting -> "Getting the matches"
            nav.club != null -> "No matches coming up"
            here == FootballNav.MINE -> "No matches coming up"
            here == FootballNav.TODAY -> "No matches today"
            else -> "No matches coming up"
        }
    }

    /** What the highlight is on. */
    private fun say() {
        val t = clock()
        // The button it's on says the rest.
        val does = nav.does.takeIf { !nav.choosing || Prompt.GAP in it.hint }?.hint.orEmpty()
        val m = nav.shown
        val lead = nav.lead
        val club = nav.pointed ?: nav.club.takeIf { m == null }
        say(when {
            m != null -> Said(words.over(m, t), m.state == Match.State.ON, words.name(m), lead?.let { listOf(it.name, it.strength).joinToString(" \u00b7 ") } ?: words.under(m, t),
                if (lead != null) Kit.wrap(lead.why, about, room, 1) else words.scorers(m).map { Kit.cut(it, about, room) }, does)
            club != null -> Said("Sport", head = club.name, times = (nav.matches.filter { it.has(setOf(club.id)) && (it.state == Match.State.ON || it.state == Match.State.COMING && it.kickoff > t) }.minByOrNull { it.kickoff })
                ?.let { n -> (if (n.state == Match.State.ON) "On now: " else "Next: ") + n.title + if (n.state == Match.State.ON) "" else ", " + words.whenIs(n, t).replaceFirstChar(Char::lowercase) }.orEmpty(), does = does)
            else -> {
                val games = nav.lines.filterIsInstance<Line.Game>()
                val live = games.count { it.match.state == Match.State.ON }
                val here = nav.tabs.getOrNull(nav.tab)
                val old = desk.old
                Said("Sport", head = here?.name.orEmpty(), times = when {
                        here?.id == FootballNav.CLUBS -> "Choose your teams"
                        else -> listOfNotNull(if (games.isEmpty()) null else if (games.size == 1) "1 match" else "${games.size} matches", if (live > 0) "$live on now" else null).joinToString(" \u00b7 ")
                    },
                    about = if (old.isEmpty()) emptyList() else listOf(Kit.cut("Couldn\u2019t update ${if (old.size > 2) "${old.size} competitions" else old.joinToString(" or ") { it.name }}", about, room)),
                    does = if (nav.lines.isEmpty()) "" else "[Left][Right] Change list   [Down] Matches")
            }
        })
    }

    override fun body(c: Canvas) {
        pills.draw(c, nav.tab, nav.choosing, mark = nav.match == null && nav.club == null)
        empty.forEachIndexed { i, s -> c.drawText(s, 960f, 740f + i * 44f, quiet) }
        val off = up.step()
        val clip = c.save()
        // What's sliding in or out goes under the edge, but the highlight's ring needs a little room.
        c.clipRect(0f, TOP - 8f, 1920f, 1080f)
        c.translate(0f, TOP - off)
        // As it fades away there may be fewer of them than were drawn.
        for (i in 0 until minOf(lines.size, nav.lines.size)) {
            val y = nav.top(i)
            if (y > off + 1080f - TOP) break
            if (y + lines[i].line.tall > off - 8f) line(c, lines[i], y, hot = false)
        }
        if (!nav.choosing) spot(c)
        c.restoreToCount(clip)
    }

    private fun line(c: Canvas, d: Drawn, y: Float, hot: Boolean) {
        val ink = if (hot) Kit.on(Kit.LIT_TEXT) else Kit.TEXT
        val soft = if (hot) Kit.on(Kit.LIT_SUB) else Kit.MUTED
        when (d) {
            is Drawn.Head -> { val h = d.line as Line.Head; if (h.live) c.drawCircle(103f, y + 31f, 7f, now); c.drawText(h.said, if (h.live) 124f else 96f, y + 40f, part) }
            is Drawn.Game -> game(c, d, y, hot, ink, soft)
            is Drawn.Channel -> {
                if (!hot) { box.set(LEFT, y, RIGHT, y + GAME); c.slab(box, 12f, 12f, plate) }
                left.tone = ink; small.tone = soft; end.tone = if (hot) Kit.on(Kit.LIT_TEXT) else if (d.lead.sure >= Lead.CERTAIN) Kit.gold else Kit.MUTED
                c.drawText(d.name, 120f, y + 46f, left)
                c.drawText(d.why, 710f, y + 45f, small)
                c.drawText(d.lead.strength, 1800f, y + 45f, end)
                end.tone = soft
                c.drawText(d.more, 1620f, y + 45f, end)
            }
            is Drawn.Clubs -> d.clubs.forEachIndexed { i, club -> if (!hot) { box.set(LEFT + i * CELL, y, LEFT + (i + 1) * CELL - 12f, y + CLUB); c.slab(box, 14f, 14f, plate); club(c, club, d.names[i], LEFT + i * CELL, y, hot = false) } }
        }
    }

    private fun game(c: Canvas, d: Drawn.Game, y: Float, hot: Boolean, ink: Int, soft: Int) {
        val m = d.match
        val live = m.state == Match.State.ON
        if (!hot) { box.set(LEFT, y, RIGHT, y + GAME); c.slab(box, 12f, 12f, if (live) on else if (m.state == Match.State.COMING) plate else gone) }
        time.tone = if (live) (if (hot) RED else Kit.LIVE) else soft
        c.drawText(d.time, 120f, y + 45f, time)
        val faint = !hot && m.state == Match.State.OFF
        right.tone = if (faint) Kit.MUTED else ink; left.color = right.color
        score.tone = if (d.score == "v") soft else ink
        end.tone = soft
        c.drawText(d.cup, 1800f, y + 45f, end)
        if (d.bell) { bell.tone = if (hot) Kit.on(Kit.LIT_TEXT) else Kit.gold; Icons.draw(c, "bell", 1660f, y + 21f, 30f, bell) }
        // A race, or a tournament. There's nobody for it to be against.
        if (!m.versus) return c.drawText(d.home, ALONE, y + 46f, left)
        c.drawText(d.home, 960f - 148f, y + 46f, right)
        crest(c, m.home, 960f - 104f, y + GAME / 2f, 46f, hot)
        c.drawText(d.score, 960f, y + 48f, score)
        crest(c, m.away, 960f + 104f, y + GAME / 2f, 46f, hot)
        c.drawText(d.away, 960f + 148f, y + 46f, left)
    }

    private fun club(c: Canvas, club: Club, name: String, x: Float, y: Float, hot: Boolean) {
        val mid = x + (CELL - 12f) / 2f
        crest(c, club, mid, y + 70f, 92f, hot)
        under.tone = if (hot) Kit.on(Kit.LIT_TEXT) else Kit.TEXT
        c.drawText(name, mid, y + 158f, under)
        if (club.id in nav.mine) { star.tone = if (hot) Kit.on(Kit.LIT_TEXT) else Kit.gold; Icons.draw(c, "star", x + CELL - 52f, y + 12f, 28f, star) }
    }

    /** A club's badge, or its initials until that comes. */
    private fun crest(c: Canvas, club: Club, x: Float, y: Float, size: Float, hot: Boolean) {
        val b = if (club.badge.isEmpty()) null else pictures.crest(club.badge)
        if (b != null) {
            val s = size / maxOf(b.width, b.height)
            // Plenty of badges are white, or nearly, and the highlight is too pale to see them on.
            if (hot) { disc.tone = Kit.on(Kit.LIT_TEXT); c.drawCircle(x, y, size * .62f, disc) }
            place.set(x - b.width * s / 2, y - b.height * s / 2, x + b.width * s / 2, y + b.height * s / 2)
            return c.drawBitmap(b, null, place, art)
        }
        disc.tone = if (hot) 0x261B1606 else 0x26FFFFFF
        c.drawCircle(x, y, size / 2f, disc)
        initials.tone = if (hot) Kit.on(Kit.LIT_TEXT) else Kit.TEXT
        initials.textSize = size * .4f
        c.drawText(club.initials, x, y + size * .14f, initials)
    }

    /** The highlight, with what it's on in it as it goes. */
    private fun spot(c: Canvas) {
        val y = spot.step()
        val x = across.step()
        val h = tall.step() - if (tall.target > 100f) 12f else 8f
        val d = lines.getOrNull(nav.at) ?: return
        if (d is Drawn.Clubs) box.set(LEFT + x, y, LEFT + x + CELL - 12f, y + h) else box.set(LEFT, y, RIGHT, y + h)
        c.slab(box, 13f, 13f, lit)
        if (d is Drawn.Clubs) d.clubs.getOrNull(nav.across)?.let { club(c, it, d.names[nav.across], LEFT + x, y, hot = true) } else line(c, d, y, hot = true)
        if (d is Drawn.Clubs) box.set(LEFT + x, y, LEFT + x + CELL - 12f, y + h) else box.set(LEFT, y, RIGHT, y + h)
        box.inset(-2.5f, -2.5f)
        c.slab(box, 15f, 15f, ring)
    }

    private companion object {
        const val TOP = 484f
        /** Where something with only the one name begins, and how much room it has. */
        const val ALONE = 340f
        const val WHOLE = 1100f
        const val LEFT = 96f
        const val RIGHT = 1824f
        const val GAME = 72f
        const val CLUB = 184f
        const val CELL = 1740f / FootballNav.ROW
        /** The most room for a team's name. */
        const val SIDE = 440f
        /** The red that can be read on the highlight. */
        const val RED = 0xFF8E1018.toInt()
    }
}
