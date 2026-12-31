package dev.sysmoon.harbour.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** Real answers, cut down to what's read of them. */
class OtherSportsTest {
    private fun of(name: String, c: Competition, day: String) = OtherSports.parse(javaClass.getResource("/sports/$name.json")!!.readText(), c, LocalDate.parse(day))
    private fun at(s: String) = Instant.parse(s).toEpochMilli()

    @Test fun aRaceWeekendInItsParts() {
        val all = of("f1", Competition.FORMULA_1, "2026-03-13")
        assertEquals(listOf("Practice 1", "Sprint qualifying", "Sprint", "Qualifying", "Race"), all.map { it.note })
        val race = all.last()
        assertEquals("Heineken Chinese Grand Prix", race.title)
        assertEquals(at("2026-03-15T07:00:00Z"), race.kickoff)
        assertFalse(race.versus)
        assertEquals(5, all.map { it.id }.distinct().size)
    }

    @Test fun golfIsADayAtATimeWithNoTimeOfItsOwn() {
        val third = of("golf", Competition.PGA_TOUR, "2027-01-23").single()
        assertEquals("Day 3" to false, third.note to third.timed)
        assertEquals("The American Express", third.title)
        assertTrue(of("golf", Competition.PGA_TOUR, "2027-01-25").isEmpty())
    }

    @Test fun aDayOfTennisIsOneThing() {
        val coming = of("tennis", Competition.ATP, "2027-01-04")
        assertEquals(setOf("Brisbane International presented by ANZ", "Bank of China Hong Kong Tennis Open"), coming.map { it.title }.toSet())
        assertEquals("The women have its first week to themselves", listOf("ASB Classic"), of("tennis", Competition.WTA, "2027-01-04").map { it.title }.filter { "ASB" in it })
        assertTrue("Nobody has said when yet", coming.none { it.timed })
        // Only qualifying, which isn't the tournament.
        assertTrue(of("tennis", Competition.ATP, "2027-01-01").none { "Brisbane" in it.title })
        val played = of("tennis-played", Competition.ATP, "2026-11-12").single()
        assertEquals(MatchState.FINISHED to true, played.state to played.timed)
    }

    @Test fun aNightOfFights() {
        val f = of("ufc", Competition.UFC, "2027-01-16").single()
        assertEquals("UFC Fight Night: Rodriguez vs. Garcia", f.title)
        assertEquals("Main card 01:00", f.note)
        assertEquals(at("2027-01-16T22:00:00Z"), f.kickoff)
    }

    @Test fun cricketThatAnybodyHasHeardOf() {
        val c = of("cricket", Competition.CRICKET_INTERNATIONALS, "2027-01-04")
        assertEquals(listOf("South Africa v England" to "Day 2"), c.filter { it.note != null }.map { it.title to it.note })
        assertEquals(at("2027-01-04T08:30:00Z"), c.first { it.note != null }.kickoff)
        assertTrue(of("cricket", Competition.CRICKET_LEAGUES, "2027-01-03").map { it.title }.contains("Sydney Sixers v Adelaide Strikers"))
        val done = of("cricket-played", Competition.CRICKET_LEAGUES, "2026-12-30").single()
        assertEquals(listOf("112", "195/7", "Thunder won by 83 runs"), listOf(done.homeScore, done.awayScore, done.outcome))
        assertTrue("Not every country's", of("cricket-played", Competition.CRICKET_INTERNATIONALS, "2026-12-30").none { "Philippines" in it.title })
    }

    @Test fun teamsAreTheirOwnSports() {
        val nba = of("nba", Competition.NBA, "2026-12-30").first()
        assertEquals("Detroit Pistons" to "New Orleans Pelicans", nba.home.name to nba.away.name)
        assertEquals("115" to MatchState.FINISHED, nba.homeScore to nba.state)
        val rugby = of("rugby", Competition.UNITED_RUGBY, "2026-12-26").first()
        assertTrue("Football's number for something else", rugby.home.id.startsWith("rugby:") && rugby.id.startsWith("rugby:"))
    }

    private val darts = """{"eventGroups":[{"secondaryGroups":[{"events":[
        {"id":"EVP1","startDateTime":"2026-12-19T12:45:00.000+00:00","status":"PostEvent","tournament":{"name":"PDC World Championship"},"round":{"fullName":"Round of 128"},"home":{"id":"P1","fullName":"Brendan Dolan","score":"2"},"away":{"id":"P2","fullName":"Ryuta Arihara","score":"3"}},
        {"id":"EVP2","startDateTime":"2026-12-19T19:15:00.000+00:00","status":"PreEvent","tournament":{"name":"PDC World Championship"},"home":{"fullName":"Mickey Mansell","score":"-"},"away":{"fullName":"Cameron Crabtree","score":"-"}},
        {"id":"EVP3","status":"PreEvent","home":{"fullName":"No"},"away":{"fullName":"Time"}}]}]}]}"""
    @Test fun dartsAndSuperLeagueAreTheBbcs() {
        val (played, coming) = OtherSports.parse(darts, Competition.DARTS, LocalDate.parse("2026-12-19")).also { assertEquals("One without a time isn't guessed at", 2, it.size) }
        assertEquals(listOf("2", "3", "PDC World Championship \u00b7 Round of 128"), listOf(played.homeScore, played.awayScore, played.note))
        assertEquals(null to MatchState.UPCOMING, coming.homeScore to coming.state)
        val league = """{"eventGroups":[{"secondaryGroups":[{"events":[
            {"id":"a","startDateTime":"2026-09-04T19:00:00.000+01:00","status":"PostEvent","tournament":{"urn":"urn:bbc:sportsdata:rugby-league:tournament:super-league"},"home":{"fullName":"Harbour Hawks","score":"30"},"away":{"fullName":"Meadow Bulls","score":"12"}},
            {"id":"b","startDateTime":"2026-09-04T19:00:00.000+01:00","status":"PostEvent","tournament":{"urn":"urn:bbc:sportsdata:rugby-league:tournament:womens-super-league"},"home":{"fullName":"Other"},"away":{"fullName":"Another"}}]}]}]}"""
        assertEquals("Harbour Hawks v Meadow Bulls", OtherSports.parse(league, Competition.SUPER_LEAGUE, LocalDate.parse("2026-09-04")).single().title)
        assertTrue(OtherSports.parse("{}", Competition.DARTS, LocalDate.parse("2026-12-19")).isEmpty())
    }

    // ---- Whether a listing is it

    private fun score(f: Fixture, title: String, about: String? = null) = Evidence.listingScore(f, ProgrammeEntity("x", f.kickoff - 600_000, f.kickoff + 7_200_000, title, about, 1), TeamNames.sides(f), onlyGame = true)

    @Test fun whichPartOfTheWeekend() {
        val (first, quali, race) = of("f1", Competition.FORMULA_1, "2026-03-13").let { listOf(it[0], it[3], it[4]) }
        assertEquals(Evidence.BOTH_TEAMS, score(race, "Live: F1 Chinese Grand Prix - Race"))
        assertEquals(0, score(quali, "Live: F1 Chinese Grand Prix - Race"))
        assertEquals(0, score(quali, "F1 Chinese GP: Sprint Qualifying"))
        assertEquals(Evidence.BOTH_TEAMS, score(first, "Formula 1: Chinese GP Practice One"))
        assertEquals(Evidence.ONE_TEAM, score(race, "Formula 1: Shanghai Grand Prix"))
        assertEquals(0, score(race, "MotoGP: Chinese Grand Prix Race"))
        assertEquals(0, score(race, "Formula 2: Chinese Grand Prix Race"))
        assertEquals(0, score(race, "Formula 1 Dutch Grand Prix Race"))
    }

    @Test fun byTheNameOfTheTournament() {
        val golf = of("golf", Competition.PGA_TOUR, "2027-01-23").single()
        assertEquals(Evidence.BOTH_TEAMS, score(golf, "Live PGA Tour Golf", "Day three of The American Express."))
        assertEquals(Evidence.COMPETITION_ONLY, score(golf, "Live PGA Tour Golf"))
        assertEquals(0, score(golf, "Live Tennis"))
        val tennis = of("tennis", Competition.ATP, "2027-01-04").first { "Brisbane" in it.title }
        assertEquals(Evidence.BOTH_TEAMS, score(tennis, "ATP Tennis: Brisbane International"))
        assertEquals(0, score(tennis, "Table Tennis: Brisbane Open"))
        val ufc = of("ufc", Competition.UFC, "2027-01-16").single()
        assertEquals(Evidence.BOTH_TEAMS, score(ufc, "UFC Fight Night: Rodriguez v Garcia"))
        assertEquals(0, score(ufc, "UFC 336: Van v Kape"))
    }

    /** What Tellie's own finder had right and this one hadn't. */
    @Test fun aClubByItsLastNameAndAnEveningOfSeveral() {
        fun team(name: String) = Team(name, name, name, "", null)
        val f = Fixture("1", Competition.entries.first { it.name.contains("EUROPA") }, at("2026-12-10T20:00:00Z"), team("Brighton & Hove Albion"), team("CSU Craiova"), MatchState.UPCOMING, "", null, null, emptyList())
        assertEquals(Evidence.BOTH_TEAMS, score(f, "Live: Brighton v Universitatea Craiova"))
        assertEquals(0, score(f, "News from Craiova"))
        assertEquals(Evidence.SEVERAL, score(f, "UEFA Europa League Goals Tonight: Brighton v CSU Craiova, Roma v Lyon, Ajax v Porto".replace("Goals Tonight", "Live")))
    }

    @Test fun twoTeamsAreOnlyTheirOwnSport() {
        val rugby = of("rugby", Competition.UNITED_RUGBY, "2026-12-26").first()
        assertEquals(Evidence.BOTH_TEAMS, score(rugby, "Live URC: Dragons v Cardiff"))
        assertEquals(0, score(rugby, "Football: Dragons v Cardiff"))
        val nba = of("nba", Competition.NBA, "2026-12-30").first()
        assertEquals(Evidence.BOTH_TEAMS, score(nba, "NBA: Pelicans @ Pistons"))
        assertEquals(0, score(nba, "NFL: Pelicans @ Pistons"))
    }
}
