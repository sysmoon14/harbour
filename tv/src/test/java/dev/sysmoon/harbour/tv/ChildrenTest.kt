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

/** Which channels a child has. What the engine does with that is in OwnTvTest, against real channels. */
class ChildrenTest {
    private fun channel(name: String, group: String?, sky: String? = null, hidden: Boolean = false, number: Int? = null, source: Long = 1, favourite: Boolean = false) = ChannelEntity(
        id = ChannelRepository.channelId(source, null, name), sourceId = source, name = name, tvgId = null, logo = null, groupTitle = group, streamUrl = "http://tv/live/a/b/${name.hashCode()}.ts",
        position = 0, number = number, skySection = sky, hidden = hidden, favourite = favourite)
    private val cbeebies = channel("CBeebies", "Kids")
    private val cartoons = channel("Cartoons", "Kids")
    private val news = channel("News", "UK")
    private val films = channel("Films", "Movies", sky = "Movies")
    private val kids = Lists.group("Kids")

    @Test fun everyChannelUntilSomebodySaysOtherwise() {
        val all = Fence(null)
        for (c in listOf(cbeebies, news, films)) assertTrue(all.lets(c))
        assertFalse("nobody has a hidden one", all.lets(channel("Shop", "UK", hidden = true)))
        assertFalse(Child().limited)
        assertTrue(Child(lists = emptySet()).limited)
        assertTrue(Child(no = listOf(Marked(listOf("x")))).limited)
        assertFalse("one more of what they all have is no limit", Child(yes = listOf(Marked(listOf("x")))).limited)
    }

    @Test fun onlyTheListsThatWereTicked() {
        val f = Fence(setOf(kids))
        assertTrue(f.lets(cbeebies))
        assertFalse(f.lets(news))
        assertFalse("in no list at all", f.lets(channel("Odd", null)))
        assertFalse("nothing ticked is nothing", Fence(emptySet()).lets(cbeebies))
        assertTrue("by its Sky section too", Fence(setOf(Lists.sky("Movies"))).lets(films))
    }

    @Test fun oneChannelGoesBeforeItsList() {
        val f = Fence(setOf(kids), yes = setOf(news.id), no = setOf(cartoons.id))
        assertTrue(f.lets(news))
        assertFalse(f.lets(cartoons))
        assertFalse("without any list, one can still be blocked", Fence(null, no = setOf(news.id)).lets(news))
        assertFalse("allowed, but hidden from everybody", Fence(null, yes = setOf(news.id)).lets(news.copy(hidden = true)))
    }

    @Test fun theListsSayHowManyAreTheirs() {
        val offered = listOf(Listed(Lists.MINE, "Your channels", 3), Listed(kids, "Kids", 10), Listed(Lists.group("UK"), "UK", 40), Listed(Lists.group("Movies"), "Movies", 5))
        val f = Fence(setOf(kids), yes = setOf(news.id), no = setOf(cartoons.id))
        assertEquals(listOf("Kids" to 9, "UK" to 1), f.lists(offered, listOf(news), listOf(cartoons)).map { it.name to it.count })
        assertEquals("a list with nothing left isn't there", emptyList<Listed>(), Fence(setOf(kids), no = setOf(cartoons.id)).lists(listOf(Listed(kids, "Kids", 1)), emptyList(), listOf(cartoons)))
    }

    @Test fun theirsFirstAndNotAnybodyElses() {
        val all = listOf(channel("A", "Kids", number = 3, favourite = true), channel("B", "Kids", number = 1), channel("C", "Kids", number = 2))
        assertEquals(listOf("C", "B", "A"), Fence.sort(all, listOf(all[2])).map { it.name })
    }

    @Test fun aListThatIsAwayKeepsItsTick() {
        val before = setOf(kids, Lists.sky("Kids"))
        assertEquals("the Sky sections weren't offered, so nobody unticked them", setOf(Lists.sky("Kids"), Lists.group("UK")), Fence.chosen(setOf(Lists.group("UK")), listOf(kids, Lists.group("UK")), before))
        assertEquals(setOf(kids), Fence.chosen(setOf(kids), listOf(kids), null))
    }

    // ---- In a backup, and from one TV to another

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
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
        assertNull(json.decodeFromString(LiveSetup.serializer(), """{"ferryExport":1,"sources":[],"channels":[]}""").children)
    }

    @Test fun anotherTvNoticesWhenTheyChange() {
        val a = Backup.fingerprint(setup(7))
        assertEquals("whatever each TV calls its playlists", a, Backup.fingerprint(setup(3)))
        assertNotEquals(a, Backup.fingerprint(setup(7).let { s -> s.copy(children = s.children!!.map { it.copy(lists = null) }) }))
    }
}
