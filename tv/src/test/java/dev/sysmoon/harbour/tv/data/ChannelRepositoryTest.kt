package dev.sysmoon.harbour.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelRepositoryTest {
    private val hour = 3_600_000L

    @Test fun aPlaylistUnderHalfItsSizeIsTurnedDownForADay() {
        assertTrue(ChannelRepository.tooShort(count = 300, previous = 5_000, refused = 0, waited = 0))
        assertTrue("half an hour later", ChannelRepository.tooShort(305, 5_000, refused = 300, waited = hour / 2))
        assertTrue("all night", ChannelRepository.tooShort(305, 5_000, refused = 300, waited = 23 * hour))
        assertFalse("the same a day later: it's the new line-up", ChannelRepository.tooShort(305, 5_000, refused = 300, waited = 24 * hour))
        assertTrue("short again, but not the same", ChannelRepository.tooShort(900, 5_000, refused = 300, waited = 24 * hour))
        assertTrue(ChannelRepository.tooShort(1, 5_000, refused = 300, waited = 24 * hour))
    }

    @Test fun ordinaryChangesAreAccepted() {
        assertFalse("half is enough", ChannelRepository.tooShort(2_500, 5_000, 0, 0))
        assertFalse("small lists change a lot", ChannelRepository.tooShort(10, 199, 0, 0))
        assertTrue(ChannelRepository.tooShort(99, 200, 0, 0))
        assertFalse("first import", ChannelRepository.tooShort(3, 0, 0, 0))
        assertFalse("another address, another list", ChannelRepository.tooShort(300, 5_000, SourceEntity.ANY_SIZE, 0))
    }

    @Test fun catchUpIsOnlyWhereItCanBeAskedFor() {
        fun days(url: String, said: Int?) = with(ChannelRepository) { dev.sysmoon.harbour.tv.parse.M3uEntry("BBC One", url, null, null, null, null, null, catchupDays = said).toChannel(1, 0).catchupDays }
        assertEquals(7, days("http://tv.example:8080/live/me/secret/12.ts", 7))
        assertEquals(0, days("http://tv.example:8080/live/me/secret/12.ts", null)); assertEquals(0, days("http://tv.example:8080/live/me/secret/12.ts", -1))
        assertEquals("a way of its own", 0, days("https://cdn.example/bbc1/index.m3u8?token=1", 7))
    }

    @Test fun onlyTheServerOfALinkIsNamed() {
        for (url in listOf("http://tv.example:8080/get.php?username=me&password=secret", "http://me:secret@tv.example:8080/list.m3u", "http://tv.example:8080/me/secret/12", "http://tv.example:8080?token=secret"))
            assertEquals("tv.example:8080", ChannelRepository.redact(url))
    }

    @Test fun guideRetriesBackOff() {
        assertEquals(listOf(30L, 60L, 120L, 240L, 480L, 480L), (0..5).map { ChannelRepository.guideRetryDelay(it) / 60_000 })
    }

    /** Favourites, hidden channels and backups are all kept under these, so they have to be what they have always been. */
    @Test fun channelIdsNeverChange() {
        assertEquals("2ccc1edf07684bca", ChannelRepository.channelId(1, "one.uk", "One"))
        assertEquals("0ec7d33a1c049159", ChannelRepository.channelId(7, null, "Télé ⁴ᴷ"))
        assertEquals("54c86a61b1bd01a4", ChannelRepository.channelId(12, "bbc1.uk", "UK: BBC One"))
    }
}
