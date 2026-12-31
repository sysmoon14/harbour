package dev.sysmoon.harbour.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** A team, by the scores service's own number for it, which is the same in every competition. */
data class Club(val id: String, val name: String, val short: String = name, val badge: String = "") {
    /** For when there's no badge to be had. */
    val initials: String get() = name.split(' ', '-').filter { it.firstOrNull()?.isLetter() == true }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
}

/** A competition. */
data class Cup(val id: String, val name: String, val short: String = name, val football: Boolean = true)

/** A match, or a race, or a day of a tournament: those are all [home], with nobody in [away]. [note] is which part of it this is, and if it isn't [timed] only the day is known. [detail] is what the scores service says about where it has got to, and [outcome] how it ended. */
data class Match(
    val id: String, val cup: Cup, val kickoff: Long, val home: Club, val away: Club, val state: State = State.COMING, val detail: String = "",
    val homeScore: String = "", val awayScore: String = "", val outcome: String = "", val badge: String = "", val goals: List<Goal> = emptyList(), val note: String = "", val timed: Boolean = true,
) {
    enum class State { COMING, ON, OVER, OFF }
    /** "Saka 12'": for the home side, or not. */
    data class Goal(val home: Boolean, val said: String)

    val versus get() = away.name.isNotEmpty()
    val title get() = if (versus) "${home.short} v ${away.short}" else home.short
    val scored get() = versus && (homeScore + awayScore).isNotEmpty()
    /** The score goes between their names. A cricket score is too long for that. */
    val brief get() = homeScore.isNotEmpty() && awayScore.isNotEmpty() && versus && homeScore.length + awayScore.length <= 7
    /** On now, or still to come. */
    val ahead get() = state == State.ON || state == State.COMING
    fun has(clubs: Set<String>) = home.id in clubs || away.id in clubs
    /** It's worth looking for: on now, or about to be. */
    fun soon(now: Long) = state == State.ON || state == State.COMING && timed && kickoff - now <= SOON_MS

    companion object {
        /** Nearer than this, a match is one to watch rather than one to be reminded of. */
        const val SOON_MS = 15 * 60_000L
    }
}

/** What somebody follows: competitions, and clubs by their numbers. [every]: they're reminded of every match those clubs have. */
data class Fans(val cups: List<Cup> = emptyList(), val clubs: Set<String> = emptySet(), val every: Boolean = false)

/**
 * A competition's matches. [known] is false when there is nothing to show for it, and [stale] when it's from some time ago because
 * nobody answered. [again] is how many milliseconds until they're worth asking for again.
 */
class Scores(val matches: List<Match>, val known: Boolean = true, val stale: Boolean = false, val again: Long = 5 * 60_000L)

/** What to say about a goal, or one that has been taken away again. [match] has the score as it now stands. */
fun goal(match: Match, team: String, scorer: String, minute: String, off: Boolean): Notice {
    val score = "${match.home.short} ${match.homeScore}\u2013${match.awayScore} ${match.away.short}"
    val who = listOf(scorer, minute).filter { it.isNotEmpty() }.joinToString(", ")
    return Notice(if (off) "No goal after all" else if (team == match.home.id) "Goal for ${match.home.short}!" else "Goal for ${match.away.short}!",
        listOf(score, who).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), goalTag(match.id), stays = 15_000, rank = Notice.SEEN, opens = LiveCards.MATCH + match.id, icon = "ball", short = "${match.homeScore}\u2013${match.awayScore}")
}
fun goalTag(match: String) = "goal:$match"

/** A channel that may have a match, and what says so. The nearer to 100, the surer. */
data class Lead(val id: String, val name: String, val number: Int, val logo: String, val why: String, val sure: Int, val quality: String = "", val country: String = "", val sort: Sort = Sort.OTHER) {
    enum class Sort(val said: String) { UK("UK channels"), OTHER("Other countries"), EVENT("Clubs and events") }
    val strength get() = if (sure >= CERTAIN) "Best match" else if (sure >= 60) "Likely" else "Possible"
    companion object { const val CERTAIN = 85 }
}

/** One line of what's listed. */
sealed class Line(val key: String) {
    class Head(val said: String, val live: Boolean = false) : Line("head:$said")
    class Game(val match: Match) : Line("match:${match.id}")
    class Channel(val lead: Lead) : Line("lead:${lead.id}")
    class Clubs(val clubs: List<Club>) : Line("clubs:${clubs.first().id}")

    val tall: Float get() = when (this) { is Head -> 58f; is Game -> 80f; is Channel -> 80f; is Clubs -> 196f }
}

/** What to say about matches. */
class MatchWords(private val zone: ZoneId = ZoneId.systemDefault()) {
    private fun at(t: Long) = Instant.ofEpochMilli(t).atZone(zone)
    fun day(t: Long): LocalDate = at(t).toLocalDate()
    fun clock(t: Long): String = at(t).format(CLOCK)

    /** "Today at 15:00", "Tomorrow at 20:00", "Saturday at 17:30", "Saturday 9 January at 15:00". */
    fun whenIs(t: Long, now: Long): String = dayOf(t, now) + " at " + clock(t)
    /** The same for [m], or only the day if that's all there is to know. */
    fun whenIs(m: Match, now: Long): String = if (m.timed) whenIs(m.kickoff, now) else dayOf(m.kickoff, now)
    private fun dayOf(t: Long, now: Long): String = when (ChronoUnit.DAYS.between(day(now), day(t))) {
        0L -> "Today"
        1L -> "Tomorrow"
        -1L -> "Yesterday"
        in 2L..6L -> at(t).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)
        else -> at(t).format(DAY)
    }

    /** Where a match on now has got to: "67 minutes", "Half-time". */
    fun minute(m: Match): String = when (m.detail) { "HT" -> "Half-time"; "ET" -> "Extra time"; "" -> "On now"; else -> m.detail }

    /** The line above its name. */
    fun over(m: Match, now: Long): String = listOf(m.cup.name, m.note).filter { it.isNotEmpty() && it != m.home.name }.joinToString(" \u00b7 ") + " \u00b7 " + when (m.state) {
        Match.State.ON -> minute(m)
        Match.State.COMING -> whenIs(m, now)
        Match.State.OVER -> dayOf(m.kickoff, now)
        Match.State.OFF -> m.detail
    }

    /** Its name, with the score in the middle once there is one. */
    fun name(m: Match): String = if (m.brief && m.state != Match.State.OFF) "${m.home.short} ${m.homeScore}\u2013${m.awayScore} ${m.away.short}" else m.title

    /** The line under it. */
    fun under(m: Match, now: Long): String = when (m.state) {
        Match.State.ON -> if (m.scored && !m.brief) long(m) else if (m.timed) (if (m.cup.football) "Kicked off at " else "Started at ") + clock(m.kickoff) else ""
        Match.State.COMING -> if (!m.timed) "" else (m.kickoff - now + 59_999).div(60_000).let { if (it <= 0) "About to start" else if (it == 1L) "${starts(m)} in a minute" else if (it <= 90) "${starts(m)} in $it minutes" else "" }
        Match.State.OVER -> m.outcome
        Match.State.OFF -> "Waiting for a new date"
    }

    private fun starts(m: Match) = if (m.cup.football) "Kicks off" else "Starts"
    private fun long(m: Match) = listOf(m.home to m.homeScore, m.away to m.awayScore).joinToString(", ") { (side, score) -> "${side.short} ${score.ifEmpty { "yet to bat" }}" }

    /** Who scored, a line for each side that has. */
    fun scorers(m: Match): List<String> = listOf(true to m.home, false to m.away).mapNotNull { (home, club) ->
        m.goals.filter { it.home == home }.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "${club.short}: ") { it.said } }

    /** Short, for a card. */
    fun card(m: Match, now: Long): String = when (m.state) {
        Match.State.ON -> if (m.brief) "${m.homeScore}\u2013${m.awayScore} \u00b7 ${minute(m)}" else minute(m)
        Match.State.COMING -> ChronoUnit.DAYS.between(day(now), day(m.kickoff)).let { d -> (if (d <= 0L) "Today" else if (d == 1L) "Tomorrow" else at(m.kickoff).format(SHORT)) + if (m.timed) " " + clock(m.kickoff) else "" }
        Match.State.OVER -> if (m.brief) "${m.homeScore}\u2013${m.awayScore} \u00b7 ${m.badge}" else "Finished"
        Match.State.OFF -> m.detail
    }

    /** What's on first, then what's still to come today, then the last day's results, then the days ahead. */
    fun lines(all: List<Match>, now: Long): List<Line> {
        val today = day(now)
        val sorted = all.sortedBy { it.kickoff }
        val (over, ahead) = sorted.filter { it.state != Match.State.ON }.partition { it.state == Match.State.OVER || it.state == Match.State.OFF && it.kickoff < now }
        val days = ahead.groupBy { day(it.kickoff) }
        return buildList {
            fun part(said: String, some: List<Match>, live: Boolean = false) { if (some.isNotEmpty()) { add(Line.Head(said, live)); some.forEach { add(Line.Game(it)) } } }
            part("On now", sorted.filter { it.state == Match.State.ON }, live = true)
            part("Today", days.filterKeys { it <= today }.values.flatten())
            part("Results", over.filter { now - it.kickoff < 20 * 3_600_000L })
            days.filterKeys { it > today }.forEach { (d, some) -> part(if (ChronoUnit.DAYS.between(today, d) == 1L) "Tomorrow" else d.format(DAY), some) }
        }
    }

    private companion object {
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
        val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.UK)
    }
}

/** Matches as cards on the home screen. */
object MatchCards {
    const val ID = "football:"
    const val ALL = "football"
    /** Badges are two addresses in one: a card has a single picture. */
    const val AND = " "

    /** The home side's and the away side's. */
    fun badges(card: Card): List<String> = card.logo.split(AND)
    fun match(card: Card) = card.id.takeIf { it.startsWith(ID) }?.removePrefix(ID)

    /** The way to all of it. */
    val link = Card(ALL, CardKind.LINK, "Sport", LiveCards.SOURCE, "What\u2019s on and where to watch", "[OK] Open", big = "Sport", colour = 0xFF14402F.toInt())

    /** The ones worth a card, and then the way to the rest: what's on, yours first, then today's, then the next for your own clubs. Null on a day with none. */
    fun row(all: List<Match>, clubs: Set<String>, belled: Set<String>, now: Long, words: MatchWords): Row? {
        val today = words.day(now)
        fun rank(m: Match): Int? = when {
            m.state == Match.State.ON -> if (m.has(clubs)) 0 else 1
            m.state != Match.State.COMING || m.kickoff < now - (if (m.timed) 2 else 24) * 3_600_000L -> null
            words.day(m.kickoff) <= today -> if (m.has(clubs)) 2 else 3
            m.has(clubs) && m.kickoff - now < 8 * 86_400_000L -> 4
            else -> null
        }
        val some = all.mapNotNull { m -> rank(m)?.let { it to m } }.sortedWith(compareBy({ it.first }, { it.second.kickoff })).take(MOST).map { (_, m) -> card(m, m.id in belled, now, words) }
        return if (some.isEmpty()) null else Row("football", "Sport", some + link.copy(title = "All sport", big = "All sport"))
    }

    private fun card(m: Match, bell: Boolean, now: Long, words: MatchWords) = Card(ID + m.id, CardKind.MATCH, words.name(m), words.over(m, now), words.under(m, now),
        "[OK] Where to watch", big = m.title, colour = 0xFF14402F.toInt(), logo = m.home.badge + AND + m.away.badge, now = words.card(m, now), mark = if (bell && m.state == Match.State.COMING) Sign.BELL else Sign.NONE)

    private const val MOST = 10
}

/**
 * Where the football page is, and what its highlight is on. Along the top are lists of matches to choose from, or what can be done
 * about the match or the club that's open, and under them the matches, clubs or channels. It only knows the rules: everything in it is
 * handed to it, and may change under it without moving what the highlight is on.
 */
class FootballNav(zone: ZoneId = ZoneId.systemDefault(), private val clock: () -> Long) {
    val words = MatchWords(zone)

    /** One of the things along the top. */
    data class Tab(val id: String, val name: String)

    /** A page, and where the highlight was on it, for coming back to. */
    private class Page(val club: Club? = null, val match: String? = null) {
        /** The highlight is on the lines, rather than along the top. */
        var under = false
        var tab = ""
        /** What it's on: a line, and how far along that. */
        var on = ""
        var across = 0
        var scroll = 0f
    }
    private val pages = ArrayList<Page>().apply { add(Page()) }
    private val page get() = pages.last()

    var cups = emptyList<Cup>()
        private set
    var mine = emptySet<String>()
        private set
    private var known = emptyMap<String, List<Match>>()
    private var all = emptyList<Match>()
    /** Every club there is, yours first as they were when they came: adding one doesn't move the rest about. */
    private var clubs = emptyList<Club>()
    /** The match that's open, as it stands now. */
    var match: Match? = null
        private set
    val club: Club? get() = page.club
    var leads = emptyList<Lead>()
        private set
    /** Channels are still being looked for. */
    var looking = false
        private set
    /** What there's a reminder for: a match by its number. */
    var bell: (String) -> GuideWords.Bell = { GuideWords.Bell.NONE }

    var tabs = emptyList<Tab>()
        private set
    var lines = emptyList<Line>()
        private set
    private var tops = FloatArray(0)

    /** Along the top, rather than among the lines. */
    val choosing get() = !page.under
    val tab get() = tabs.indexOfFirst { it.id == page.tab }.coerceAtLeast(0)
    val across get() = page.across
    val scroll get() = page.scroll
    /** Which line the highlight is on, or -1. */
    val at: Int get() = if (page.under) lines.indexOfFirst { it.key == page.on } else -1
    fun top(line: Int) = tops[line]
    private val tall get() = tops.lastOrNull()?.plus(lines.last().tall) ?: 0f

    /** The match the highlight is on, or that's open. */
    val shown: Match? get() = match ?: (lines.getOrNull(at) as? Line.Game)?.match
    val lead: Lead? get() = (lines.getOrNull(at) as? Line.Channel)?.lead
    /** The club the highlight is on. */
    val pointed: Club? get() = (lines.getOrNull(at) as? Line.Clubs)?.clubs?.getOrNull(page.across)
    /** Clubs are wanted, and there are none yet. */
    val wanting get() = match == null && club == null && tabs.getOrNull(tab)?.id == CLUBS && clubs.isEmpty()
    /** The list that's showing, for saying whether it's up to date. Null is all of them. */
    val cup: Cup? get() = if (club != null) null else cups.firstOrNull { it.id == tabs.getOrNull(tab)?.id }

    /** From the front, on your own teams if there are any. */
    fun open() {
        pages.clear()
        pages += Page()
        match = null
        leads = emptyList()
        looking = false
        lay()
        // Yours have nothing on for a while, but others do.
        if (all.isNotEmpty() && lines.isEmpty()) { page.tab = TODAY; lay() }
    }

    fun follow(fans: Fans) {
        cups = fans.cups
        mine = fans.clubs
        all = known.filterKeys { k -> cups.any { it.id == k } }.values.flatten().distinctBy { it.id }
        lay()
    }

    fun fill(cup: Cup, matches: List<Match>) = fill(mapOf(cup.id to matches))
    fun fill(some: Map<String, List<Match>>) {
        known = known + some
        all = known.filterKeys { k -> cups.any { it.id == k } }.values.flatten().distinctBy { it.id }
        match = match?.let { m -> all.firstOrNull { it.id == m.id } ?: m }
        lay()
    }

    fun find(id: String): Match? = all.firstOrNull { it.id == id }
    val matches get() = all
    /** How many of its matches start when this one does. One that only says "Premier League" can't be told apart from the others. */
    fun together(m: Match) = all.count { it.cup.id == m.cup.id && it.state != Match.State.OFF && kotlin.math.abs(it.kickoff - m.kickoff) <= 30 * 60_000L }

    fun fill(every: List<Club>) { clubs = every.sortedBy { it.name }.partition { it.id in mine }.let { (a, b) -> a + b }; lay() }

    /** Channels that may have [id], best first. More come as they're found. */
    fun found(id: String, some: List<Lead>, over: Boolean) {
        if (match?.id != id) return
        leads = some.sortedWith(compareBy({ it.sort }, { -it.sure }))
        looking = !over
        lay()
    }
    /** The one that's surest. Among those that are as good as certain, one of the country's own. */
    val best get() = leads.filter { it.sure >= Lead.CERTAIN }.minByOrNull { it.sort } ?: leads.maxByOrNull { it.sure }

    fun open(m: Match) {
        pages.removeAll { it.match != null }
        pages += Page(match = m.id)
        match = m
        leads = emptyList()
        looking = m.ahead
        lay()
        // What they most likely want of it: to watch, or to be told.
        page.tab = if (m.soon(clock())) WATCH else REMIND
    }

    fun open(c: Club) { pages += Page(club = c); lay() }

    /** Out of what's open. False when there's nothing to go back to. */
    fun back(): Boolean {
        if (pages.size < 2) return false
        pages.removeAt(pages.lastIndex)
        match = null
        leads = emptyList()
        looking = false
        lay()
        return true
    }

    /** Works out what there is to see, and keeps the highlight on what it was on, where it was. */
    private fun lay() {
        val p = page
        val now = clock()
        val was = lines
        val had = at
        val offset = if (had >= 0) tops[had] - p.scroll else 0f
        val m = match
        val c = p.club
        tabs = when {
            m != null && !m.ahead && leads.isEmpty() -> emptyList()
            m != null -> listOfNotNull(Tab(WATCH, best?.let { "Watch \u00b7 ${it.name}" } ?: if (looking) "Looking for channels" else "No channel found yet"), if (m.state == Match.State.COMING) Tab(REMIND, reminder(m)) else null)
            c != null -> listOf(Tab(SUPPORT, if (c.id in mine) "Remove from your teams" else "Add to your teams"))
            else -> listOfNotNull(if (mine.isEmpty()) null else Tab(MINE, "My teams"), Tab(TODAY, "Today")) + cups.map { Tab(it.id, it.name) } + Tab(CLUBS, "Teams")
        }
        val id = tabs.getOrNull(tab)?.id
        lines = when {
            m != null -> leads.groupBy { it.sort }.flatMap { (sort, some) -> listOf(Line.Head(sort.said)) + some.map { Line.Channel(it) } }
            c != null -> words.lines(all.filter { it.has(setOf(c.id)) }, now)
            id == CLUBS -> clubs.chunked(ROW).map { Line.Clubs(it) }
            id == MINE -> words.lines(all.filter { it.has(mine) }, now)
            id == TODAY -> words.lines(all.filter { it.state == Match.State.ON || words.day(it.kickoff) == words.day(now) }, now)
            else -> words.lines(all.filter { it.cup.id == id }, now)
        }
        tops = FloatArray(lines.size)
        var y = 0f
        lines.forEachIndexed { i, l -> tops[i] = y; y += l.tall }
        if (!p.under) { p.scroll = 0f; return }
        val i = at
        if (i >= 0) { p.scroll = if (was.getOrNull(had)?.key == p.on) tops[i] - offset else p.scroll; return settle() }
        // What it was on has gone. The nearest thing to that will do.
        val near = lines.indices.filter { lines[it] !is Line.Head }.minByOrNull { kotlin.math.abs(it - had) }
        if (near == null) { p.under = false; p.scroll = 0f } else { p.on = lines[near].key; settle() }
    }

    fun reminder(m: Match) = when (bell(m.id)) { GuideWords.Bell.NONE -> "Remind me"; GuideWords.Bell.ONCE -> "Reminder set"; GuideWords.Bell.ALWAYS -> "Reminded of every match" }

    /** What there are reminders for has changed. */
    fun fresh() = lay()

    /** Scrolls no further than it takes to have the highlight on screen, with its heading if that's just above. */
    private fun settle() {
        val i = at
        if (i < 0) { page.scroll = 0f; return }
        val head = if (i > 0 && lines[i - 1] is Line.Head) tops[i - 1] else tops[i]
        val most = maxOf(0f, tall - VIEW)
        page.scroll = page.scroll.coerceAtMost(head).coerceAtLeast(tops[i] + lines[i].tall - VIEW).coerceIn(0f, most)
    }

    /** True if something changed. */
    fun move(dir: Dir): Boolean {
        val p = page
        if (!p.under) return when (dir) {
            Dir.LEFT -> along(-1)
            Dir.RIGHT -> along(1)
            Dir.UP -> false
            Dir.DOWN -> { val first = lines.firstOrNull { it !is Line.Head } ?: return false; p.under = true; p.on = first.key; p.across = 0; settle(); true }
        }
        val i = at
        val row = lines.getOrNull(i) as? Line.Clubs
        when (dir) {
            Dir.LEFT, Dir.RIGHT -> {
                val to = p.across + if (dir == Dir.RIGHT) 1 else -1
                if (row == null || to !in row.clubs.indices) return false
                p.across = to
                return true
            }
            Dir.UP, Dir.DOWN -> {
                val by = if (dir == Dir.DOWN) 1 else -1
                var to = i + by
                while (lines.getOrNull(to) is Line.Head) to += by
                if (to < 0) { p.under = false; p.scroll = 0f; return true }
                val next = lines.getOrNull(to) ?: return false
                p.on = next.key
                if (next is Line.Clubs) p.across = p.across.coerceAtMost(next.clubs.lastIndex)
                settle()
                return true
            }
        }
    }

    private fun along(by: Int): Boolean {
        val to = tab + by
        if (to !in tabs.indices) return false
        page.tab = tabs[to].id
        lay()
        return true
    }

    /** To [lead], once it has been watched and they're back. */
    fun point(lead: String) {
        val line = lines.firstOrNull { (it as? Line.Channel)?.lead?.id == lead } ?: return
        page.under = true
        page.on = line.key
        settle()
    }

    /** What OK does, and what to say about that. */
    val does: Does get() {
        val m = match
        val here = tabs.getOrNull(tab)?.id
        if (!page.under) return when (here) {
            WATCH -> if (best != null) Does.WATCH else Does.NOTHING
            REMIND -> when (bell(m!!.id)) { GuideWords.Bell.NONE -> Does.REMIND; GuideWords.Bell.ONCE -> if (m.has(mine)) Does.ALWAYS else Does.FORGET; GuideWords.Bell.ALWAYS -> Does.NEVER }
            SUPPORT -> if (club!!.id in mine) Does.DROP else Does.SUPPORT
            else -> if (m != null) Does.BACK else Does.NOTHING
        }
        return when (lines.getOrNull(at)) { is Line.Game -> Does.LOOK; is Line.Channel -> Does.WATCH; is Line.Clubs -> Does.CLUB; else -> Does.NOTHING }
    }

    enum class Does(val hint: String) {
        LOOK("[OK] Where to watch"),
        WATCH("[OK] Watch"),
        REMIND("[OK] Remind me"),
        ALWAYS("Reminder set   [OK] All their matches"),
        FORGET("Reminder set   [OK] Remove"),
        NEVER("Reminders on   [OK] Stop"),
        SUPPORT("[OK] Follow"),
        DROP("Your team   [OK] Remove"),
        CLUB("[OK] See its matches"),
        BACK("[OK] Back to the matches"),
        NOTHING(""),
    }

    companion object {
        const val MINE = "mine"
        const val TODAY = "today"
        const val CLUBS = "clubs"
        const val WATCH = "watch"
        const val REMIND = "remind"
        const val SUPPORT = "support"
        /** Clubs side by side. */
        const val ROW = 7
        /** The height there is for the lines. */
        const val VIEW = 560f
    }
}
