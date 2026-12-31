package dev.sysmoon.harbour.tv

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
}
