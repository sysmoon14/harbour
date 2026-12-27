package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ReminderRule
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ManagingTest {
    private fun m3u(url: String, name: String = "Mine") = SourceEntity(name = name, type = SourceType.M3U, url = url)

    @Test fun aPlaylistIsPutRightBeforeItIsSaved() {
        assertEquals("http://tv.example/list.m3u", tidy(m3u("  tv.example/list.m3u ")).url)
        assertEquals("https://tv.example/a", tidy(m3u("https://tv.example/a")).url)
        assertEquals("nothing isn't a guide link", null, tidy(m3u("http://a/b").copy(epgUrl = "  ")).epgUrl)
        assertEquals(168, tidy(m3u("http://a/b").copy(refreshHours = 999)).refreshHours)
        assertThrows(IllegalArgumentException::class.java) { tidy(m3u("http://a/b", " ")) }
        assertThrows(IllegalArgumentException::class.java) { tidy(m3u("")) }
        assertThrows(IllegalArgumentException::class.java) { tidy(m3u("ftp://a/b")) }
        assertThrows("a login needs a name", IllegalArgumentException::class.java) { tidy(m3u("http://a").copy(type = SourceType.XTREAM)) }
        tidy(SourceEntity(name = "BBC", type = SourceType.BBC, url = "nowhere", username = "x")).let { assertEquals("bbc_one_north_west", it.url); assertNull(it.username) }
    }

    private fun channel(id: String, name: String) = ChannelEntity(id, 1, name, "$id.uk", null, null, "http://tv/$id", 0, null)
    private val now = 1_000_000L
    private fun told(channel: String, title: String, start: Long, match: String? = null) = Told(channel, title, start, start + 100, match)

    @Test fun remindersComeAcrossByTheNameOfTheirChannel() {
        val channels = mapOf("BBC One" to channel("b", "BBC One"))
        val (all, rules) = brought(listOf(told("BBC One", "The News", now + 500), told("Gone TV", "Lost", now + 500), told("BBC One", "Over", now - 500)), channels, now)
        assertEquals(listOf("The News"), all.map { it.title })
        assertEquals("b", all.single().channelId); assertEquals("b.uk", all.single().epgKey); assertNull(all.single().rule)
        assertEquals(emptyList<ReminderRule>(), rules)
    }

    @Test fun severalOfOneThingAreTakenForEveryEpisode() {
        val channels = mapOf("BBC One" to channel("b", "BBC One"))
        val (all, rules) = brought(listOf(told("BBC One", "EastEnders", now + 500), told("BBC One", "New: EastEnders", now + 5_000), told("BBC One", "The News", now + 900),
            told("Premier League", "Leeds v Hull", now + 700, "9"), told("FA Cup", "Leeds v York", now + 9_000, "10")), channels, now)
        assertEquals(setOf("b.uk|eastenders", ReminderRule.TEAMS), rules.map { it.key }.toSet())
        assertEquals(listOf("EastEnders", "New: EastEnders"), all.filter { it.rule == "b.uk|eastenders" }.map { it.title })
        assertNull(all.single { it.title == "The News" }.rule)
        assertEquals(listOf("9", "10"), all.filter { it.rule == ReminderRule.TEAMS }.map { it.fixtureId })
        assertEquals("one match alone is only that one", null, brought(listOf(told("FA Cup", "Leeds v York", now + 9_000, "10")), channels, now).first.single().rule)
    }
}
