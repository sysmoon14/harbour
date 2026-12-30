package dev.sysmoon.harbour.core

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** A programme in the guide. Times are epoch milliseconds. */
data class Show(val title: String, val start: Long, val stop: Long, val about: String = "", val picture: String = "")

/** A channel, as a row of the guide. [key] is what its listings are filed under, and [archive] how many days of them can be watched again. */
data class Station(val id: String, val number: Int, val name: String, val logo: String = "", val key: String = id, val star: Boolean = false, val archive: Int = 0, val tvg: String? = null)

/** A list of channels to choose from: your own, one group, or all of them. */
data class Group(val id: String, val name: String, val count: Int = 0)

/** One block of a row: a programme, or several short ones that would each be too narrow to read, and so share one. */
class Block(val shows: List<Show>) {
    val start: Long get() = shows.first().start
    val stop: Long get() = shows.last().stop
}

/** Splits a row into blocks: neighbours shorter than [readable] are joined until they last [enough]. */
fun blocks(shows: List<Show>, readable: Long = 13 * 60_000L, enough: Long = 30 * 60_000L): List<Block> {
    val out = ArrayList<Block>(shows.size)
    val run = ArrayList<Show>()
    fun close() { if (run.isNotEmpty()) { out += Block(run.toList()); run.clear() } }
    for (p in shows) {
        if (p.stop - p.start >= readable) { close(); out += Block(listOf(p)); continue }
        // A gap in the listings, or enough to read: start another.
        if (run.isNotEmpty() && (p.start - run.last().stop > 60_000L || run.last().stop - run.first().start >= enough)) close()
        run += p
    }
    close()
    return out
}

/** "Bluey ×3 · Bing": the titles in a block, with repeats counted instead of repeated. */
fun titles(all: List<String>): String {
    val out = ArrayList<Pair<String, Int>>()
    for (t in all) if (out.lastOrNull()?.first == t) out[out.lastIndex] = t to out.last().second + 1 else out += t to 1
    return out.joinToString(" \u00b7 ") { (t, n) -> if (n > 1) "$t \u00d7$n" else t }
}

/**
 * Where the guide is, and what its highlight is on: a list of channels along the top, and under it a row for each channel with what
 * it's showing. It only knows the rules. Everything it moves through is handed to it, and may change under it.
 */
class GuideNav(private val zone: ZoneId = ZoneId.systemDefault(), private val clock: () -> Long) {
    val words = GuideWords(zone)
    var lists = emptyList<Group>()
        private set
    /** Which of [lists] is showing. */
    var list = 0
        private set
    /** The highlight is among the lists, rather than the channels. */
    var choosing = false
        private set
    var rows = emptyList<Station>()
        private set
    var shows = emptyMap<String, List<Show>>()
        private set
    var row = 0
        private set
    /** The first row showing. Always a whole one, so nothing sits cut in half under the times. */
    var top = 0
        private set
    /** The time the highlight stays at while it moves up and down. */
    var time = clock()
        private set
    /** The left edge. */
    var from = slot(time)
        private set
    /** When the listings run out. */
    var until = time + DAY
    /** How many channels fit on the screen. */
    var fits = PAGE
        set(v) { field = v.coerceAtLeast(1); go(row) }
    /** The lists are down the side of the channels, and not along the top. */
    var side = false

    val dial: Station? get() = rows.getOrNull(row)
    val group: Group? get() = lists.getOrNull(list)
    val show: Show? get() = dial?.let(::at)
    fun row(d: Station): List<Show> = shows[d.key].orEmpty()
    fun at(d: Station): Show? = nearest(row(d), time, from, from + WINDOW)
    /** Showing what's on now, rather than some other time. */
    val current get() = from == slot(clock())

    /** The lists there are. Stays on the one it was on. */
    fun setLists(next: List<Group>, on: String? = group?.id) {
        lists = next
        list = next.indexOfFirst { it.id == on }.coerceAtLeast(0)
    }

    /** The channels of the list that's showing. The highlight stays on [on] if it's there, and otherwise where it was. */
    fun setRows(next: List<Station>, on: String? = dial?.id, afresh: Boolean = false) {
        rows = next
        if (afresh) top = 0
        val i = next.indexOfFirst { it.id == on }
        if (afresh && i > 0) { row = i; top = (i - 2).coerceIn(0, most()) }
        go(if (i >= 0) i else if (afresh) 0 else row)
        if (next.isEmpty()) choosing = true
    }

    /** What some of the channels are showing. [all] when nothing from before still counts. */
    fun setShows(next: Map<String, List<Show>>, all: Boolean = false) { shows = if (all) next else shows + next }

    /** Forgets what channels that aren't here are showing. */
    fun tidy() { val here = rows.mapTo(HashSet()) { it.key }; shows = shows.filterKeys { it in here } }

    fun choose(on: Boolean) { choosing = on || rows.isEmpty() }

    /** To the list called [id], if there is one. */
    fun choose(id: String): Boolean { val i = lists.indexOfFirst { it.id == id }; if (i >= 0) list = i; return i >= 0 }

    /** To the next channel or the one before, going round at either end, and to what's on now. */
    fun hop(by: Int): Station? {
        if (rows.isEmpty()) return null
        go(Math.floorMod(row + by, rows.size))
        choosing = false
        toNow()
        return dial
    }

    /** To the channel called [id], if it's in the list that's showing. */
    fun find(id: String): Boolean {
        val i = rows.indexOfFirst { it.id == id }
        if (i < 0) return false
        if (i !in top until top + fits) top = (i - 2).coerceIn(0, most())
        choosing = false
        go(i)
        return true
    }

    /** Along the lists. */
    fun pick(by: Int): Boolean {
        val to = (list + by).coerceIn(0, maxOf(0, lists.lastIndex))
        if (to == list) return false
        list = to
        return true
    }

    private fun most() = maxOf(0, rows.size - fits)
    private fun go(to: Int) {
        row = to.coerceIn(0, maxOf(0, rows.lastIndex))
        top = top.coerceIn(maxOf(0, row - fits + 1), row).coerceAtMost(most())
    }

    /** True if something changed. Up from the first channel goes to the lists, and so does left from as far back as there is. */
    fun move(dir: Dir): Boolean {
        if (choosing) return when (dir) {
            if (side) Dir.UP else Dir.LEFT -> pick(-1)
            if (side) Dir.DOWN else Dir.RIGHT -> pick(1)
            if (side) Dir.RIGHT else Dir.DOWN -> if (rows.isEmpty()) false else { choosing = false; true }
            else -> false
        }
        when (dir) {
            Dir.UP -> if (row == 0) choosing = true else go(row - 1)
            Dir.DOWN -> if (row >= rows.lastIndex) return false else go(row + 1)
            Dir.LEFT -> return along(-1)
            Dir.RIGHT -> return along(1)
        }
        return true
    }

    private fun along(by: Int): Boolean {
        val d = dial ?: return false
        val all = row(d)
        val p = nearest(all, time, from, from + WINDOW)
        val next = if (p == null) null else all.getOrNull(all.indexOf(p) + by)
        fun showing(at: Long) = next != null && next.stop > at && next.start < at + WINDOW
        // It stays within the part that can be seen, so up and down go to what's on beside it.
        if (showing(from)) { time = maxOf(next!!.start, from); return true }
        val to = from + by * SLOT
        // Only the end being moved towards counts: another row may have gone past the other one.
        if (if (by > 0) to > last() else to < first(d)) { if (by < 0) choosing = true; return by < 0 }
        from = to
        time = maxOf((if (showing(to)) next else p)?.start ?: to, to)
        return true
    }

    /** How far back this channel goes: as far as what's kept of it, or a couple of hours. */
    private fun first(d: Station) = slot(clock()) - if (d.archive > 0) d.archive.coerceAtMost(7) * DAY else BACK
    private fun last() = slot(clock()).let { now -> slot((until - WINDOW).coerceIn(now, now + 7 * DAY)) }

    /** A screenful at a time. */
    fun page(by: Int): Boolean {
        val was = row
        choosing = false
        go(row + by * fits)
        if (by > 0) top = row.coerceAtMost(most()) else top = minOf(row, most())
        return row != was
    }

    /** To the next morning, midday or evening, or the one before. What's on now is always one of the stops. */
    fun jump(by: Int): Boolean {
        val d = dial ?: return false
        val now = slot(clock())
        val day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val stops = (-1L..2L).flatMap { n -> STOPS.map { it.atDate(day.plusDays(n)).atZone(zone).toInstant().toEpochMilli() } } + now
        val to = (if (by > 0) stops.filter { it > from }.min() else stops.filter { it < from }.max()).coerceIn(minOf(first(d), last()), last())
        if (to == from) return false
        choosing = false
        from = to
        time = if (to == now) clock() else to
        return true
    }

    fun goTo(at: Long) { from = slot(at); time = at; choosing = false }
    fun toNow() { time = clock(); from = slot(time) }

    /** To the channel with this number in the list that's showing. */
    fun number(n: Int): Boolean = rows.firstOrNull { it.number == n }?.let { find(it.id) } == true

    /** The minute has changed. Left showing what's on now, it goes along with the clock, but a highlight on something later stays on it. */
    fun tick(was: Long) {
        val now = clock()
        if (from != slot(was) || from == slot(now)) return
        from = slot(now)
        time = maxOf(time, now)
    }

    /** "Tonight", "Tomorrow evening", "Saturday evening": as far as the listings go. */
    fun evenings(): List<Pair<String, Long>> {
        val now = clock()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (0L..6L).mapNotNull { d ->
            val day = today.plusDays(d)
            val at = STOPS.last().atDate(day).atZone(zone).toInstant().toEpochMilli()
            if (at <= now || at >= until) return@mapNotNull null
            (when (d) { 0L -> "Tonight"; 1L -> "Tomorrow evening"; else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK) + " evening" }) to at
        }
    }

    companion object {
        const val PAGE = 6
        const val SLOT = 30 * 60_000L
        const val WINDOW = 4 * SLOT
        private const val DAY = 86_400_000L
        private const val BACK = 2 * 3_600_000L
        private val STOPS = listOf(LocalTime.of(6, 0), LocalTime.of(12, 0), LocalTime.of(20, 0))

        fun slot(t: Long) = t - Math.floorMod(t, SLOT)

        /** The programme at [time], or the nearest to it of those showing between [from] and [until]. */
        fun nearest(row: List<Show>, time: Long, from: Long, until: Long): Show? {
            var best: Show? = null
            var away = Long.MAX_VALUE
            for (p in row) {
                if (p.stop <= from || p.start >= until) continue
                val d = if (time < p.start) p.start - time else if (time >= p.stop) time - p.stop + 1 else 0L
                if (d < away) { away = d; best = p }
                if (d == 0L) break
            }
            return best
        }
    }
}

/** What to say about a programme, and what OK does with it. */
class GuideWords(private val zone: ZoneId = ZoneId.systemDefault()) {
    private fun at(t: Long) = Instant.ofEpochMilli(t).atZone(zone)
    fun clock(t: Long): String = at(t).format(CLOCK)

    /** "now", "tonight at 20:00", "tomorrow at 07:30", "on Saturday at 20:00", "yesterday at 21:00". */
    fun whenIs(s: Show, now: Long): String {
        if (now in s.start until s.stop) return "now"
        val days = ChronoUnit.DAYS.between(at(now).toLocalDate(), at(s.start).toLocalDate())
        val time = clock(s.start)
        return when {
            days == 0L -> (if (s.start > now && at(s.start).hour >= 18) "tonight at " else if (s.start > now) "today at " else "earlier today at ") + time
            days == 1L -> "tomorrow at $time"
            days == -1L -> "yesterday at $time"
            days in 2..6 -> "on ${at(s.start).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} at $time"
            days in -6..-2 -> "last ${at(s.start).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} at $time"
            else -> "on ${at(s.start).format(DAY)} at $time"
        }
    }

    /** "20:00–20:30 · Starts in 24 minutes". */
    fun times(s: Show, now: Long): String {
        val left = (s.stop - now + 59_999) / 60_000
        val wait = (s.start - now + 59_999) / 60_000
        val more = when { now in s.start until s.stop -> if (left == 1L) "1 minute left" else "$left minutes left"; s.start > now && wait <= 90 -> if (wait <= 1L) "Starts in a minute" else "Starts in $wait minutes"; else -> "" }
        return "${clock(s.start)}\u2013${clock(s.stop)}" + if (more.isEmpty()) "" else " \u00b7 $more"
    }

    /** What OK does about it, or nothing if there's nothing to be done. For something still to come, each press goes on to the next kind of reminder. */
    fun does(s: Show?, dial: Station, now: Long, bell: Bell = Bell.NONE): Does = when {
        s == null || now in s.start until s.stop -> Does.WATCH
        s.start > now -> when (bell) { Bell.NONE -> Does.REMIND; Bell.ONCE -> Does.ALWAYS; Bell.ALWAYS -> Does.FORGET }
        dial.archive > 0 && s.start > now - dial.archive * 86_400_000L -> Does.REPLAY
        else -> Does.NOTHING
    }

    enum class Bell { NONE, ONCE, ALWAYS }

    enum class Does(val hint: String) {
        WATCH("[OK] Watch   Hold [OK] More"),
        REPLAY("[OK] From the start"),
        REMIND("[OK] Remind me when it starts"),
        ALWAYS("Reminder set   [OK] Every episode"),
        FORGET("Reminders on   [OK] Stop"),
        NOTHING("This channel has no catch-up"),
    }

    private companion object {
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.UK)
    }
}
