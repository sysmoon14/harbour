package dev.sysmoon.harbour.tv.play

import dev.sysmoon.harbour.tv.Feed
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamChoiceTest {
    private fun s(id: String, name: String, quality: String? = null) = Feed(id, name, quality, best = false, picked = false, archive = false)

    @Test fun labelsAreUniqueAndReadable() {
        val labels = StreamChoice.labels(listOf(s("a", "BBC One FHD (1080p)", "1080p"), s("b", "BBC One FHD (1080p)", "1080p"), s("c", "BBC One North West")))
        assertEquals("BBC One · 1080p", labels[0])
        assertEquals("BBC One · 1080p (2)", labels[1])
        assertEquals("BBC One North West", labels[2])
    }
}
