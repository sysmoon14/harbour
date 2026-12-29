package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.streamKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LastingTest {
    private fun channel(id: String, stream: Int, sky: Int? = null) =
        ChannelEntity(id, 1, "Channel $id", null, null, null, "http://tv.example/live/u/p/$stream.ts", 0, null, skyNumber = sky)
    private fun row(id: String, vararg streams: Int, sky: Int? = null) = channel(id, streams.first(), sky).let { c -> c to listOf(c) + streams.drop(1).map { channel("$id+$it", it) } }

    @Test fun aNewChannelIsCalledByItsOwnId() {
        val (names, by) = Lasting.name(emptyList(), listOf(row("a", 1), row("b", 2)), 10)
        assertEquals(mapOf("a" to "a", "b" to "b"), by)
        assertEquals(listOf("a", "b"), names.map { it.id })
    }

    @Test fun aRenamedChannelKeepsItsName() {
        val (first) = Lasting.name(emptyList(), listOf(row("a", 1, 7), row("b", 2)), 10)
        // The provider calls it something else, so its row is another one, but a stream is still there.
        assertEquals("a", Lasting.name(first, listOf(row("z", 7), row("b", 2)), 11).second["z"])
    }

    @Test fun aChannelThatIsNewInEveryWayButItsSkyNumberKeepsItsName() {
        val (first) = Lasting.name(emptyList(), listOf(row("a", 1, sky = 401), row("b", 2, sky = 402)), 10)
        assertEquals(mapOf("x" to "a", "b" to "b"), Lasting.name(first, listOf(row("x", 9, sky = 401), row("b", 2, sky = 402)), 11).second)
    }

    @Test fun aGuessNeverTakesTheNameOfAChannelThatIsStillThere() {
        val (first) = Lasting.name(emptyList(), listOf(row("a", 1, sky = 401)), 10)
        // Another channel has 401 now, and it's listed first.
        val by = Lasting.name(first, listOf(row("n", 5, sky = 401), row("a", 1)), 11).second
        assertEquals(mapOf("n" to "n", "a" to "a"), by)
    }

    @Test fun aNameIsNeverUsedTwice() {
        val (first) = Lasting.name(emptyList(), listOf(row("a", 1)), 10)
        // "a" is called something else now, and the provider has made a new channel by the old name.
        val by = Lasting.name(first, listOf(row("renamed", 1)), 11).let { (names, _) -> Lasting.name(names, listOf(row("renamed", 1), row("a", 30)), 12).second }
        assertEquals("a", by["renamed"])
        assertNotEquals("a", by["a"])
    }

    @Test fun oneThatDropsOutComesBackAsItWas() {
        val (first) = Lasting.name(emptyList(), listOf(row("a", 1), row("b", 2)), 10)
        val (without) = Lasting.name(first, listOf(row("b", 2)), 60)
        assertEquals("a", Lasting.name(without, listOf(row("new", 1), row("b", 2)), 100).second["new"])
        val (later) = Lasting.name(without, listOf(row("b", 2)), 200)
        assertEquals(listOf("b"), later.map { it.id })
    }

    @Test fun theStreamsAreKnownWithoutTheLogin() {
        val (names) = Lasting.name(emptyList(), listOf(row("a", 1)), 10)
        assertEquals(listOf(channel("a", 1).streamKey), names.single().streams)
        assertEquals("1:x1", names.single().streams.single())
    }
}
