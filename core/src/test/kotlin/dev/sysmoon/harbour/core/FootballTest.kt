package dev.sysmoon.harbour.core

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FootballTest {
    private val utc = ZoneOffset.UTC
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute).toInstant(utc).toEpochMilli()
    private var now = at(26, 14)
    private val words = MatchWords(utc)
    private val league = Cup("PL", "Premier League", "PL")
    private val europe = Cup("CL", "Champions League", "UCL")
    private fun club(name: String) = Club(name.lowercase(), "$name FC", name)
    private fun match(home: String, away: String, kickoff: Long, state: Match.State = Match.State.COMING, cup: Cup = league, score: String = "", detail: String = "") =
        Match("$home-$away", cup, kickoff, club(home), club(away), state, detail, score.substringBefore('-'), score.substringAfter('-'), badge = "FT", outcome = "Full time")

    private val on = match("Leeds", "Everton", at(26, 13), Match.State.ON, score = "2-1", detail = "67'")
    private val later = match("Arsenal", "Chelsea", at(26, 17, 30))
    private val over = match("Fulham", "Burnley", at(26, 11), Match.State.OVER, score = "0-0")
    private val sunday = match("Spurs", "Wolves", at(27, 16))
    private val away = match("Inter", "Arsenal", at(30, 20), cup = europe)
    private val off = match("Hull", "Derby", at(26, 15), Match.State.OFF, detail = "Postponed")

    private fun nav(clubs: Set<String> = emptySet()) = FootballNav(utc) { now }.apply {
        follow(Fans(listOf(league, europe), clubs))
        fill(mapOf("PL" to listOf(sunday, over, on, later, off), "CL" to listOf(away)))
        open()
    }
    private fun FootballNav.said() = lines.map { when (it) { is Line.Head -> it.said; is Line.Game -> it.match.title; is Line.Channel -> it.lead.name; is Line.Clubs -> it.clubs.joinToString { c -> c.short } } }
    private fun lead(id: String, sure: Int, sort: Lead.Sort = Lead.Sort.UK) = Lead(id, id, 0, "", "", sure, sort = sort)

    @Test fun `what's on comes first, then the rest of today, results, and the days ahead`() {
        assertEquals(listOf("On now", "Leeds v Everton", "Today", "Hull v Derby", "Arsenal v Chelsea", "Results", "Fulham v Burnley", "Tomorrow", "Spurs v Wolves", "Wednesday 30 December", "Inter v Arsenal"),
            words.lines(listOf(away, sunday, over, on, later, off), now).map { (it as? Line.Head)?.said ?: (it as Line.Game).match.title })
    }

    @Test fun `what's said about a match`() {
        assertEquals("Premier League \u00b7 67'", words.over(on, now)); assertEquals("Leeds 2\u20131 Everton", words.name(on)); assertEquals("Kicked off at 13:00", words.under(on, now))
        assertEquals("Premier League \u00b7 Today at 17:30", words.over(later, now)); assertEquals("Arsenal v Chelsea", words.name(later)); assertEquals("", words.under(later, now))
        assertEquals("Kicks off in 30 minutes", words.under(later, at(26, 17))); assertEquals("Kicks off in a minute", words.under(later, at(26, 17, 29))); assertEquals("About to start", words.under(later, at(26, 17, 31)))
        assertEquals("Premier League \u00b7 Tomorrow at 16:00", words.over(sunday, now)); assertEquals("Champions League \u00b7 Wednesday at 20:00", words.over(away, now))
        assertEquals("Half-time", words.minute(on.copy(detail = "HT"))); assertEquals("Premier League \u00b7 Postponed", words.over(off, now)); assertEquals("Hull v Derby", words.name(off))
        assertEquals(listOf("Leeds: A 12', B 40'", "Everton: C 55'"), words.scorers(on.copy(goals = listOf(Match.Goal(true, "A 12'"), Match.Goal(false, "C 55'"), Match.Goal(true, "B 40'")))))
        assertEquals(listOf("2\u20131 \u00b7 67'", "Today 17:30", "Tomorrow 16:00", "Wed 20:00", "0\u20130 \u00b7 FT"), listOf(on, later, sunday, away, over).map { words.card(it, now) })
        assertEquals("AW", Club("1", "Aston Wanderers").initials); assertEquals("?", Club("1", "1860").initials)
    }

    @Test fun `what's said about anything that isn't football`() {
        val cricket = Cup("CRICKET", "Cricket", football = false); val racing = Cup("F1", "Formula 1", "F1", football = false); val golf = Cup("GOLF", "Golf", football = false)
        val test = Match("t", cricket, at(26, 10), club("England"), club("India"), Match.State.ON, "Day 2", "312 & 45/2", "287", note = "2nd Test")
        assertEquals("England v India", words.name(test)); assertEquals("Cricket \u00b7 2nd Test \u00b7 Day 2", words.over(test, now)); assertEquals("England 312 & 45/2, India 287", words.under(test, now)); assertEquals("Day 2", words.card(test, now))
        assertEquals("England 312, India yet to bat", words.under(test.copy(homeScore = "312", awayScore = ""), now))
        // One of a kind: there's nobody for it to be against.
        val race = Match("r", racing, at(26, 15), Club("f1", "Bahrain Grand Prix"), Club("", ""), note = "Qualifying")
        assertFalse(race.versus); assertEquals("Bahrain Grand Prix", race.title); assertEquals("Bahrain Grand Prix", words.name(race))
        assertEquals("Formula 1 \u00b7 Qualifying \u00b7 Today at 15:00", words.over(race, now)); assertEquals("Starts in 60 minutes", words.under(race, now)); assertEquals("Started at 15:00", words.under(race.copy(state = Match.State.ON), now))
        assertEquals("nobody has a score", "Finished", words.card(race.copy(state = Match.State.OVER, homeScore = "1"), now))
        // Only the day is known, so nobody's told that it's about to start.
        val open = Match("g", golf, at(26, 0), Club("open", "The Open"), Club("", ""), timed = false)
        assertEquals("Golf \u00b7 Today", words.over(open, now)); assertEquals("", words.under(open, now)); assertEquals("Today", words.card(open, now)); assertFalse(open.soon(now)); assertEquals("", words.under(open.copy(state = Match.State.ON), now))
    }

    @Test fun `it opens on your own teams, or today, and the lists change as you go along them`() {
        assertEquals("My teams", nav(setOf("arsenal")).run { tabs[tab].name }); assertEquals(listOf("Today", "Arsenal v Chelsea", "Wednesday 30 December", "Inter v Arsenal"), nav(setOf("arsenal")).said())
        assertEquals("nothing for them", "Today", nav(setOf("york")).run { tabs[tab].name })
        val n = nav()
        assertEquals(listOf("Today", "Premier League", "Champions League", "Teams"), n.tabs.map { it.name }); assertTrue(n.choosing)
        assertEquals(listOf("On now", "Leeds v Everton", "Today", "Hull v Derby", "Arsenal v Chelsea", "Results", "Fulham v Burnley"), n.said())
        n.move(Dir.RIGHT); n.move(Dir.RIGHT); assertEquals(listOf("Wednesday 30 December", "Inter v Arsenal"), n.said())
        assertEquals(europe, n.cup); assertFalse(n.move(Dir.UP)); n.move(Dir.RIGHT); assertTrue(n.wanting); assertFalse(n.move(Dir.RIGHT)); assertFalse("nothing under it yet", n.move(Dir.DOWN))
    }

    @Test fun `up and down go from match to match, past the headings`() {
        val n = nav()
        n.move(Dir.DOWN); assertEquals(on, n.shown); assertEquals(FootballNav.Does.LOOK, n.does)
        n.move(Dir.DOWN); assertEquals(off, n.shown); n.move(Dir.DOWN); n.move(Dir.DOWN); assertEquals(over, n.shown); assertFalse(n.move(Dir.DOWN)); assertFalse(n.move(Dir.RIGHT))
        repeat(3) { n.move(Dir.UP) }; assertEquals(on, n.shown); n.move(Dir.UP); assertTrue(n.choosing); assertNull(n.shown)
    }

    @Test fun `new scores never move what the highlight is on`() {
        val many = (0..30).map { match("A$it", "B$it", at(26, 15) + it * 60_000L) }
        val n = nav(); n.fill(league, many); repeat(20) { n.move(Dir.DOWN) }
        val m = n.shown!!; val where = n.top(n.at) - n.scroll
        assertTrue(where > 0 && where + 80f <= FootballNav.VIEW)
        // Six have kicked off, so they're listed first, under a heading of their own.
        n.fill(league, many.mapIndexed { i, x -> if (i in 24..29) x.copy(state = Match.State.ON, homeScore = "0", awayScore = "0") else x })
        assertEquals(m.id, n.shown!!.id); assertEquals(where, n.top(n.at) - n.scroll, 0f)
        // It has gone altogether: whatever is there now.
        n.fill(league, many.filter { it.id != m.id }); assertTrue(n.shown != null)
        n.fill(league, emptyList()); assertTrue(n.choosing); assertEquals(0f, n.scroll, 0f)
    }

    @Test fun `the highlight stays on the screen, and brings its heading`() {
        val many = (0..30).map { match("A$it", "B$it", at(26 + it / 10, 15) + it * 60_000L) }
        val n = nav(); n.move(Dir.RIGHT); n.fill(league, many)
        repeat(31) { n.move(Dir.DOWN); val y = n.top(n.at) - n.scroll; assertTrue("$it: $y", y >= 0f && y + 80f <= FootballNav.VIEW) }
        repeat(30) { n.move(Dir.UP); val y = n.top(n.at) - n.scroll; assertTrue("$it: $y", y >= 0f && y + 80f <= FootballNav.VIEW); if (n.lines[n.at - 1] is Line.Head) assertTrue(n.top(n.at - 1) >= n.scroll) }
        assertEquals(0f, n.scroll, 0f)
    }

    @Test fun `a match opens on what's most likely wanted, and its channels come as they're found`() {
        val n = nav(setOf("arsenal")); n.move(Dir.DOWN); n.open(n.shown!!)
        assertEquals(listOf("Looking for channels", "Remind me"), n.tabs.map { it.name }); assertEquals("remind", n.tabs[n.tab].id); assertEquals(FootballNav.Does.REMIND, n.does)
        n.found("another", listOf(lead("x", 90)), true); assertTrue(n.looking)
        n.found(later.id, listOf(lead("two", 60), lead("far", 95, Lead.Sort.OTHER)), false)
        assertEquals("Watch \u00b7 far", n.tabs[0].name); assertEquals(listOf("UK channels", "two", "Other countries", "far"), n.said())
        n.move(Dir.DOWN); assertEquals("two", n.lead?.id)
        n.found(later.id, listOf(lead("two", 60), lead("one", 96), lead("far", 95, Lead.Sort.OTHER)), true)
        n.found(later.id, listOf(lead("two", 60), lead("one", 91), lead("far", 95, Lead.Sort.OTHER)), true)
        assertEquals("two", n.lead?.id); assertEquals("one that's here, as both are certain", "one", n.best?.id); assertFalse(n.looking); assertEquals(FootballNav.Does.WATCH, n.does)
        assertTrue(n.back()); assertEquals(later, n.shown); assertFalse(n.choosing); assertFalse(n.back())
        n.fill(league, listOf(on, later)); n.open(on); assertEquals("watch", n.tabs[n.tab].id); assertEquals(1, n.tabs.size); assertEquals(FootballNav.Does.NOTHING, n.does)
        n.found(on.id, emptyList(), true); assertEquals("No channel found yet", n.tabs[0].name)
        n.back(); n.open(off); assertEquals(0, n.tabs.size); assertEquals(FootballNav.Does.BACK, n.does)
    }

    @Test fun `each press goes on to the next kind of reminder`() {
        val n = nav(setOf("arsenal")); var b = GuideWords.Bell.NONE; n.bell = { b }
        n.open(later); b = GuideWords.Bell.ONCE; n.fresh(); assertEquals("Reminder set", n.tabs[1].name); assertEquals(FootballNav.Does.ALWAYS, n.does)
        b = GuideWords.Bell.ALWAYS; n.fresh(); assertEquals("Reminded of every match", n.tabs[1].name); assertEquals(FootballNav.Does.NEVER, n.does)
        b = GuideWords.Bell.ONCE; n.open(sunday); assertEquals("not one of yours", FootballNav.Does.FORGET, n.does)
    }

    @Test fun `clubs are in rows, yours first, and one opens on its matches`() {
        val n = nav(setOf("wolves")); repeat(3) { n.move(Dir.RIGHT) }; assertEquals("Champions League", n.tabs[n.tab].name); n.move(Dir.RIGHT); assertTrue(n.wanting)
        n.fill(('A'..'J').map { club("$it") } + club("Wolves")); assertFalse(n.wanting)
        assertEquals(listOf("Wolves, A, B, C, D, E, F", "G, H, I, J"), n.said())
        n.move(Dir.DOWN); assertEquals("Wolves", n.pointed?.short); repeat(6) { n.move(Dir.RIGHT) }; assertFalse(n.move(Dir.RIGHT)); n.move(Dir.DOWN); assertEquals("J", n.pointed?.short); n.move(Dir.UP); assertEquals("C", n.pointed?.short)
        repeat(3) { n.move(Dir.LEFT) }; n.open(n.pointed!!); assertEquals(listOf("Tomorrow", "Spurs v Wolves"), n.said()); assertEquals(FootballNav.Does.DROP, n.does)
        // Taking it off takes away a whole list, and the way back is still where it was.
        n.follow(Fans(listOf(league, europe), emptySet())); assertEquals("Add to your teams", n.tabs[0].name)
        n.move(Dir.DOWN); n.open(n.shown!!); assertTrue(n.back()); assertEquals(sunday, n.shown); n.back(); assertEquals("Teams", n.tabs[n.tab].name); assertEquals("Wolves", n.pointed?.short)
    }

    @Test fun `the matches worth a card, yours first, and then the rest of them`() {
        val row = MatchCards.row(listOf(away, sunday, over, on, later, off), setOf("arsenal"), setOf(later.id), now, words)!!
        assertEquals(listOf("Leeds 2\u20131 Everton", "Arsenal v Chelsea", "Inter v Arsenal", "All sport"), row.cards.map { it.title }); assertEquals(listOf("2\u20131 \u00b7 67'", "Today 17:30", "Wed 20:00", ""), row.cards.map { it.now })
        assertEquals(listOf(Sign.NONE, Sign.BELL, Sign.NONE, Sign.NONE), row.cards.map { it.mark }); assertEquals(on.id, MatchCards.match(row.cards[0])); assertNull(MatchCards.match(row.cards[3]))
        assertEquals("Premier League \u00b7 67'", row.cards[0].tag)
        assertEquals("nothing to give a row to", null, MatchCards.row(listOf(over, off), emptySet(), emptySet(), now, words))
        assertEquals(row, Row.list(Row.json(listOf(row.copy(cards = row.cards.map { it.copy(mark = Sign.NONE) })))).single().let { r -> r.copy(cards = r.cards.zip(row.cards) { a, b -> a.copy(mark = b.mark) }) })
    }

    @Test fun `matches at the same time are counted, so a channel that only says the league isn't sure`() {
        val n = nav(); assertEquals(1, n.together(later)); n.fill(league, listOf(later, match("X", "Y", later.kickoff + 60_000), match("P", "Q", later.kickoff + 3_600_000))); assertEquals(2, n.together(later))
    }
}
