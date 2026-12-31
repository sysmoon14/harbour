package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.Child
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.SourceType
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a child has, in a backup. */
class ChildrenBackupTest {
    private fun channel(name: String, group: String?, sky: String? = null, hidden: Boolean = false, number: Int? = null, source: Long = 1, favourite: Boolean = false) = ChannelEntity(
        id = ChannelRepository.channelId(source, null, name), sourceId = source, name = name, tvgId = null, logo = null, groupTitle = group, streamUrl = "http://tv/live/a/b/${name.hashCode()}.ts",
        position = 0, number = number, skySection = sky, hidden = hidden, favourite = favourite)
    private val cbeebies = channel("CBeebies", "Kids")
    private val cartoons = channel("Cartoons", "Kids")
    private val news = channel("News", "UK")
    private val films = channel("Films", "Movies", sky = "Movies")
    private val kids = Lists.group("Kids")

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private fun setup(source: Long) = LiveSetup(
        sources = listOf(ExportSource(source, "Provider", SourceType.M3U, "http://tv/list.m3u")),
        channels = emptyList(),
        children = listOf(ExportChild("nell", stars = listOf(ExportRef(source, "CBeebies")), lists = listOf(kids), yes = listOf(ExportRef(source, "News")), no = listOf(ExportRef(source, "Cartoons")))))

    @Test fun theyComeBackFromABackup() {
        val back = json.decodeFromString(LiveSetup.serializer(), json.encodeToString(LiveSetup.serializer(), Backup.withoutLogins(setup(7))))
        val all = Backup.children(back.children!!, mapOf(7L to 1L), mapOf("nell" to Child(recents = listOf("seen")), "sam" to Child(lists = setOf(kids), recents = listOf("too"))))
        val nell = all.getValue("nell")
        assertEquals(listOf(cbeebies.id), nell.stars!!.flatMap { it.ids })
        assertEquals(listOf(news.id), nell.yes.flatMap { it.ids })
        assertEquals(listOf(cartoons.id), nell.no.flatMap { it.ids })
        assertEquals(setOf(kids), nell.lists)
        assertEquals("what they've watched is this TV's own", listOf("seen"), nell.recents)
        assertEquals("one the backup says nothing of is as if nobody had", Child(recents = listOf("too")), all.getValue("sam"))
    }

    @Test fun oneFromBeforeThereWereAnyLeavesThemAlone() {
        assertNull(json.decodeFromString(LiveSetup.serializer(), """{"sources":[],"channels":[]}""").children)
    }

    @Test fun anotherTvNoticesWhenTheyChange() {
        val a = Backup.fingerprint(setup(7))
        assertEquals("whatever each TV calls its playlists", a, Backup.fingerprint(setup(3)))
        assertNotEquals(a, Backup.fingerprint(setup(7).let { s -> s.copy(children = s.children!!.map { it.copy(lists = null) }) }))
    }
}
