package dev.sysmoon.harbour.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiloLineupTest {
    private fun silo(id: String, name: String, number: Int? = null, group: String? = null) = SiloChannel(id, name, number?.toString(), group)
    private fun known(id: String, name: String, sky: Int? = null, number: Int? = null, of: String? = null, source: Long = 1, group: String? = null) =
        KnownChannel(id, source, name, "http://tv/live/a/b/$id.ts", tvg = "$id.uk", group = group, number = number, sky = sky, of = of)
    private fun who(listed: List<SiloChannel>, vararg known: KnownChannel) = SiloLineup.match(listed, known.toList()).mapValues { it.value.id }

    @Test fun aChannelIsKnownByItsNameWhateverItsQuality() {
        val listed = listOf(silo("s1", "UK: BBC One", 101, "Entertainment"), silo("s2", "'Fish' TV"), silo("s3", "Something new", 900, "Sports"))
        assertEquals(mapOf("s1" to "a", "s2" to "c"), who(listed, known("a", "UK: BBC One FHD (1080p)", sky = 101), known("b", "UK: BBC One HD", of = "a"), known("c", "\"Fish\"  TV HD")))
    }

    @Test fun ofTwoWithTheSameNameItsTheOneWithTheNumber() {
        val two = arrayOf(known("a", "ITV1 HD", sky = 998), known("b", "ITV1 HD", sky = 103))
        assertEquals(mapOf("s" to "b"), who(listOf(silo("s", "ITV1", 103, "Entertainment")), *two))
        assertEquals("both are there, so both are found", mapOf("s" to "b", "t" to "a"), who(listOf(silo("s", "ITV1", 103, "Entertainment"), silo("t", "ITV1")), *two))
    }

    @Test fun theSamePlaceInSkysGuideIsTheSameChannel() {
        val sky = known("a", "UK: Sky Sports Main Event", sky = 401)
        assertEquals(mapOf("s" to "a"), who(listOf(silo("s", "SKY SPORTS MAINEVENT", 401, "Sports")), sky))
        assertEquals("a number of the provider's own says nothing", emptyMap<String, String>(), who(listOf(silo("s", "Another", 401, "UK | Sports")), sky))
    }

    private fun rows(listed: List<SiloChannel>, vararg known: KnownChannel, sources: Set<Long> = setOf(1, 2)) = SiloLineup.rows(listed, SiloLineup.match(listed, known.toList()), sources, main = 1) { "http://silo$it" }

    @Test fun aRowIsTheOneItWasWithSilosPlaceInTheGuide() {
        val r = rows(listOf(silo("s", "BBC One", 101, "Entertainment")), known("a", "BBC One FHD", sky = 115, source = 2, group = "UK | General")).single()
        assertEquals(ChannelEntity("a", 2, "BBC One FHD", "a.uk", null, "Entertainment", "http://tv/live/a/b/a.ts", 0, null, skyNumber = 101, skySection = "Entertainment"), r)
    }

    @Test fun oneThatIsNewIsSilosOwn() {
        val (a, b) = rows(listOf(silo("s", "Another", 12, "UK | Odds and ends").copy(logo = "/logo"), silo("t", "Another")))
        assertEquals("silo:s", a.streamUrl)
        assertEquals("http://silo/logo", a.logo)
        assertEquals(12, a.shownNumber)
        assertNull("only Sky's numbers put it in one of Sky's sections", a.skySection)
        assertEquals(1L, a.sourceId)
        assertEquals("they're two channels", 2, setOf(a.id, b.id).size)
        assertEquals("it's called the same the next time", a.id, rows(listOf(silo("s", "Renamed"))).single().id)
    }

    @Test fun aPlaylistThatHasGoneLeavesItsChannelsToAnother() {
        val r = rows(listOf(silo("s", "BBC One")), known("x", "BBC One HD", source = 9)).single()
        assertEquals(1L to ChannelRepository.channelId(1, "x.uk", "BBC One HD"), r.sourceId to r.id)
    }
}
