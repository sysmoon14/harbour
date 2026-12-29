package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.MatchState
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.Team
import org.junit.Assert.assertEquals
import org.junit.Test

class FootballTest {
    private val kickoff = 1_798_660_800_000L
    private fun team(name: String, short: String = name) = Team(name, name, short, short.take(3).uppercase(), null)
    private fun match(home: String, away: String, c: Competition = Competition.CHAMPIONS_LEAGUE, at: Long = kickoff, state: MatchState = MatchState.UPCOMING) =
        Fixture("$home-$away", c, at, team(home), team(away), state, "", null, null, emptyList())
    private val titles = Football.Titles(listOf(match("Arsenal", "Bayern Munich"), match("Liverpool", "Real Madrid"), match("Chelsea", "Everton", state = MatchState.OFF)))
    private fun title(title: String, description: String?, from: Int = -30, minutes: Int = 180) =
        titles.of(ProgrammeEntity("x", kickoff + from * 60_000L, kickoff + (from + minutes) * 60_000L, title, description, 1))

    @Test fun theTeamsComeOutOfTheDescription() = assertEquals("Live UEFA Champions League: Arsenal v Bayern Munich", title("Live UEFA Champions League", "Arsenal host Bayern Munich at the Emirates."))
    @Test fun aTitleThatHasThemIsLeftAlone() = assertEquals("Live: Arsenal v Bayern", title("Live: Arsenal v Bayern", "Champions League action. Arsenal v Bayern Munich."))
    @Test fun oneThatNamesSeveralMatchesIsNoneOfThem() = assertEquals("Goals Live", title("Goals Live", "Arsenal v Bayern Munich and Liverpool v Real Madrid in the Champions League."))
    @Test fun anAfternoonOfScoresIsntAMatch() = assertEquals("Soccer Saturday", title("Soccer Saturday", "Arsenal v Bayern Munich and the rest of the Champions League.", from = -180, minutes = 330))
    @Test fun aShowAboutItIsntIt() = assertEquals("Champions League Highlights", title("Champions League Highlights", "Arsenal v Bayern Munich."))
    @Test fun tomorrowsIsntEither() = assertEquals("Live UEFA Champions League", title("Live UEFA Champions League", "Arsenal host Bayern Munich.", from = 24 * 60))
    @Test fun oneThatIsOffIsntOn() = assertEquals("Live UEFA Champions League", title("Live UEFA Champions League", "Chelsea v Everton."))
    @Test fun anythingElseIsAsItWas() = assertEquals("News at Ten", title("News at Ten", null))

    private fun name(name: String, group: String?, guide: String? = null, part: Football.Part = Football.Part.CHANNELS) = Football.Extra(ChannelEntity("1", 1, name, guide, null, group, "http://x/1.ts", 0, null), part).name
    @Test fun aNameSaysWhichCountry() {
        assertEquals("FR | beIN Sports 1", name("beIN Sports 1 FHD", "FR | Sports"))
        assertEquals("AR | beIN Sports 1", name("beIN Sports 1 HD", "AR | beIN"))
        assertEquals("VIP isn't a country", "beIN Sports 1", name("beIN Sports 1 HD", "VIP | Sports"))
        assertEquals("ES | DAZN LaLiga", name("DAZN LaLiga HD", "Deportes", "DAZN.LaLiga.es"))
        assertEquals("Once is enough", "NL: ESPN 1", name("NL: ESPN 1 HD", "NL | Sports"))
        assertEquals("Nothing says", "Sport 5", name("Sport 5", "Sports"))
        assertEquals("An event is what it is", "EPL 04: Arsenal v Everton", name("EPL 04: Arsenal v Everton", "US | Events", part = Football.Part.EVENTS))
    }
}
