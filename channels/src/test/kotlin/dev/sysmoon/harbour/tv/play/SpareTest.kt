package dev.sysmoon.harbour.tv.play

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.XtreamClient.Usage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpareTest {
    private fun stream(id: String, name: String) = ChannelEntity(id = id, sourceId = 1, name = name, tvgId = null, logo = null, groupTitle = null, streamUrl = "http://tv/$id.ts", position = 0, number = null)

    // ---- Which stream

    @Test
    fun theBestStreamThatHasNotBeenTriedAndIsNotTooSharp() {
        val all = listOf(stream("a", "Sky Sports UHD 4K"), stream("b", "Sky Sports FHD"), stream("c", "Sky Sports 720p"), stream("d", "Sky Sports"))
        fun ids(skip: Set<String>, max: Int?) = suitable(all, skip, max).map { it.id }
        assertEquals(listOf("a", "b", "c", "d"), ids(emptySet(), null))
        assertEquals(listOf("b", "c", "d"), ids(emptySet(), 1080))
        assertEquals("one that doesn't say is let through", listOf("c", "d"), ids(setOf("b"), 1080))
        assertEquals(emptyList<String>(), suitable(all.take(1), emptySet(), 1080))
    }

    // ---- Never the last stream somebody else is watching

    @Test
    fun aFullAccountIsLeftAlone() = runBlocking {
        var usage: Usage? = Usage(2, 2)
        var asks = 0
        var now = 1_000L
        val spare = Spare({ now }) { asks++; usage }
        assertFalse(spare.on(1, "u"))
        // Being full isn't remembered: whoever it was may have stopped.
        usage = Usage(1, 2)
        assertTrue(spare.on(1, "u"))
        assertEquals(2, asks)
        // Room is, for a minute, so going along a row doesn't ask the provider at every channel.
        now += 59_000
        assertTrue(spare.on(1, "u"))
        assertEquals(2, asks)
        now += 2_000
        usage = Usage(2, 2)
        assertFalse(spare.on(1, "u"))
        // Another account is another question.
        usage = Usage(0, 1)
        assertTrue(spare.on(2, "v"))
    }

    @Test
    fun aProviderThatDoesNotSayOrIsSlowIsTakenToHaveRoom() = runBlocking {
        assertTrue(Spare { null }.on(1, "u"))
        assertTrue("no limit", Spare { Usage(3, 0) }.on(1, "u"))
        val began = System.nanoTime()
        assertTrue(Spare { delay(20_000); Usage(2, 2) }.on(1, "u"))
        assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000)
    }
}
