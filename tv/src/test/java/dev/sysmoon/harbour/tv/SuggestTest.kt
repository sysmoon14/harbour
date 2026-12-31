package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.net.SiloTv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What's worth offering just now, and what's said about why. */
class SuggestTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private fun channel(id: String, name: String, far: String? = "row-$id", star: Boolean = false, hidden: Boolean = false) =
        ChannelEntity(id = "c-$id", sourceId = Lineup.SOURCE, name = name, streamUrl = "silo:$id" + (far?.let { "?far=$it" } ?: ""), logo = null, groupTitle = null, tvgId = null, number = null, position = 0, favourite = star, hidden = hidden)
    private fun airs(id: String, title: String, kind: String? = null, since: Int = 10, left: Int = 50, live: Boolean = false, new: Boolean = false, premiere: Boolean = false, stars: Double? = null) =
        SiloTv.Airs(id, now - since * minute, now + left * minute, title, kind, live, new, premiere, stars)
    private fun pick(rows: List<ChannelEntity>, on: List<SiloTv.Airs>, said: Far.Ideas = Far.Ideas()) = Suggest.pick(rows, on, said, now).map { it.channel.name to it.why }

    private val bbc = channel("1", "BBC One"); private val itv = channel("2", "ITV1"); private val film = channel("3", "Film4"); private val sky = channel("4", "Sky Sports Main Event"); private val quiz = channel("5", "Dave")
    private val all = listOf(bbc, itv, film, sky, quiz)

    @Test fun `what's being played comes first, then what they come back for, then what's good, then what most people have on`() {
        val on = listOf(airs("1", "The News"), airs("2", "Coronation Street", new = true), airs("3", "Jaws", "movie", since = 5, stars = 8.1), airs("4", "Live Football", "sports", live = true), airs("5", "The Quiz"))
        val said = Far.Ideas(sport = listOf(Far.Playing("row-4", "Leeds v Everton", "Premier League")), titles = listOf("the quiz"), big = listOf("row-1", "row-2"))
        assertEquals(listOf("Sky Sports Main Event" to "Premier League", "Dave" to "You often watch this", "ITV1" to "New", "Film4" to "Rated 8.1", "BBC One" to "Widely watched").toSet(), pick(all, on, said).toSet())
        assertEquals(listOf("Sky Sports Main Event", "Dave"), pick(all, on, said).take(2).map { it.first }); assertEquals("BBC One", pick(all, on, said).last().first)
        assertEquals("nobody is told it's certain when it isn't", "May be showing Premier League", pick(all, on, said.copy(sport = said.sport.map { it.copy(sure = false) })).first().second)
    }

    @Test fun `without Harbour channels it goes by what Silo says`() {
        val on = listOf(airs("1", "The News", "news", new = true), airs("2", "A New Drama", premiere = true), airs("3", "Jaws", "movie", since = 5, stars = 8.1), airs("4", "Live Tennis", "sports", live = true))
        assertEquals(setOf("ITV1" to "Premiere", "Film4" to "Rated 8.1", "Sky Sports Main Event" to "Live sport"), pick(all, on).toSet())
        assertEquals("nothing known at all", emptyList<Any>(), pick(all, emptyList()))
    }

    @Test fun `nothing that's hidden, failing, an hour late, nearly over or the same thing twice`() {
        val rows = listOf(channel("1", "BBC One", hidden = true), channel("2", "ITV1"), channel("3", "Film4 +1"), channel("4", "Sky"), channel("5", "Dave"), channel("6", "Dave HD"))
        val on = listOf("1", "2", "3", "4").map { airs(it, "New $it", new = true) }.toMutableList()
        on[3] = airs("4", "New 4", new = true, left = 5)
        val twice = listOf(airs("5", "The Same", new = true), airs("6", "The same!", new = true))
        assertEquals(1, pick(rows, on + twice, Far.Ideas(failing = listOf("row-2"))).size)
        assertTrue("a film that's half over", pick(all, listOf(airs("3", "Jaws", "movie", since = 60, stars = 8.1))).isEmpty())
        assertTrue(pick(all, listOf(airs("1", "Closedown", new = true))).isEmpty())
    }
}
