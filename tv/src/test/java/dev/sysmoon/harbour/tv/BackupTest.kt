package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val full = LiveSetup(
        sources = listOf(
            ExportSource(7, "Provider", SourceType.XTREAM, "http://tv.example:8080", "someone", "word", "http://tv.example:8080/xmltv.php"),
            ExportSource(8, "List", SourceType.M3U, "http://tv.example/list.m3u", epgUrl = "http://guide.example/epg.xml.gz"),
            ExportSource(9, "BBC iPlayer", SourceType.BBC, "bbc_one_london"),
        ),
    )
    private val here = full.sources.mapIndexed { i, s ->
        SourceEntity(id = i + 1L, name = s.name, type = s.type, url = s.url, username = s.username, password = s.password, epgUrl = s.epgUrl, refreshHours = s.refreshHours, lastRefreshed = 5)
    }

    @Test fun theFirstTimeEverythingIsNew() {
        val plan = Backup.plan(emptyList(), full, mergeChanged = false)
        assertEquals(listOf(7L, 8L, 9L), plan.add.map { it.first })
        assertEquals("someone" to "word", plan.add[0].second.let { it.username to it.password })
        assertTrue(plan.ids.isEmpty() && plan.remove.isEmpty() && plan.reload.isEmpty())
        assertTrue(plan.add.none { it.second.needsLogin })
    }

    @Test fun theSameAgainDownloadsNothing() {
        val renamed = full.copy(sources = full.sources.map { it.copy(name = it.name + " (new name)", refreshHours = 24) })
        val plan = Backup.plan(here, renamed, mergeChanged = false)
        assertEquals(mapOf(7L to 1L, 8L to 2L, 9L to 3L), plan.ids.mapValues { it.value.id })
        assertTrue(plan.add.isEmpty() && plan.remove.isEmpty() && plan.reload.isEmpty())
        assertEquals("Provider (new name)", plan.ids.getValue(7).name)
        assertEquals("how it stands is kept", 5L, plan.ids.getValue(7).lastRefreshed)
    }

    @Test fun onlyWhatTheProviderIsAskedForDownloadsAgain() {
        val changed = full.copy(sources = full.sources.map { if (it.ref == 7L) it.copy(password = "another") else it })
        assertEquals(setOf(1L), Backup.plan(here, changed, mergeChanged = false).reload)
        assertEquals("merging happens while downloading", setOf(1L, 2L, 3L), Backup.plan(here, full, mergeChanged = true).reload)
        val fewer = Backup.plan(here, full.copy(sources = full.sources.take(1) + ExportSource(10, "Extra", SourceType.M3U, "http://tv.example/extra.m3u")), mergeChanged = false)
        assertEquals(listOf("Extra"), fewer.add.map { it.second.name })
        assertEquals(setOf(2L, 3L), fewer.remove.map { it.id }.toSet())
    }

    @Test fun starsAndPicksFollowTheirChannels() {
        val e = full.copy(channels = listOf(
            ExportChannel(7, "One", "one.uk", "http://tv.example:8080/live/someone/word/5001.ts", favourite = true, sortOrder = 3, nth = 2),
            ExportChannel(7, "Two", "two.uk", "http://tv.example:8080/live/someone/word/5002.ts", favourite = true, hidden = true, own = false),
        ))
        val (one, two) = Backup.prefs(e, mapOf(7L to 1L)).getValue(1)
        assertEquals(ChannelRepository.channelId(1, "one.uk", "One") + "-2", one.id)
        assertEquals(true to 3, one.favourite to one.sortOrder)
        assertNull("hidden with its group isn't hidden by hand", two.hidden)
        val pick = ExportPick(ExportRef(7, "One", "one.uk"), ExportRef(8, "One HD", null, nth = 2))
        assertEquals(mapOf(ChannelRepository.channelId(1, "one.uk", "One") to ChannelRepository.channelId(2, null, "One HD") + "-2"),
            Backup.pins(listOf(pick, pick.copy(channel = ExportRef(99, "Gone"))), mapOf(7L to 1L, 8L to 2L)))
        assertEquals(mapOf(101 to "1:x5001"), Backup.overrides(mapOf("101" to "7:x5001", "102" to "99:x1", "?" to "7:x2"), mapOf(7L to 1L)))
    }

    @Test fun anOldFileIsReadEvenWhenItSaysMore() {
        val old = Backup.read("""{"somethingElse":1,"leftOut":[],"from":"Old box","sources":[{"ref":1,"name":"P","type":"M3U","url":"http://tv.example/list.m3u"}],
            "settings":{"hiddenGroups":["Shopping"],"mqtt":{"enabled":true}},"channels":[{"source":1,"name":"One","streamUrl":"http://tv.example/1","favourite":true}]}""")
        assertEquals(1, old.version)
        assertNull(old.picks)
        assertNull(old.settings.myTeams)
        assertEquals(listOf("Shopping"), old.settings.hiddenGroups)
        assertEquals(1, old.channels.single().nth)
    }
}
