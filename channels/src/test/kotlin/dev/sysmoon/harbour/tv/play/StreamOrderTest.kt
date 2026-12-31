package dev.sysmoon.harbour.tv.play

import dev.sysmoon.harbour.tv.data.ChannelEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamOrderTest {
    private fun s(id: String, name: String = id) = ChannelEntity(id, 1, name, null, null, null, "http://x/$id", 0, null)
    private val now = 1_000_000_000L

    @Test fun keepsBestFirstWithoutFailures() {
        val own = listOf(s("a"), s("b")); val backups = listOf(s("c"))
        assertEquals(listOf("a", "b", "c"), StreamOrder.order(own, backups, null, emptyMap(), now).map { it.id })
    }

    @Test fun failingStreamsMoveDownWithinTheirOwnPart() {
        val own = listOf(s("a"), s("b")); val backups = listOf(s("c"), s("d"))
        val failures = mapOf("a" to listOf(now - 1_000), "c" to listOf(now - 2_000, now - 90_000))
        assertEquals(listOf("b", "a", "d", "c"), StreamOrder.order(own, backups, null, failures, now).map { it.id })
    }

    @Test fun oldFailuresAreForgotten() {
        val own = listOf(s("a"), s("b"))
        val failures = mapOf("a" to listOf(now - StreamOrder.FAILURE_WINDOW_MS - 1))
        assertEquals(listOf("a", "b"), StreamOrder.order(own, emptyList(), null, failures, now).map { it.id })
    }

    @Test fun pinnedStreamPlaysFirstEvenFromBackups() {
        val own = listOf(s("a"), s("b")); val backups = listOf(s("c"))
        val failures = mapOf("c" to listOf(now - 1_000))
        assertEquals(listOf("c", "a", "b"), StreamOrder.order(own, backups, "c", failures, now).map { it.id })
        assertEquals(listOf("a", "b", "c"), StreamOrder.order(own, backups, "gone", emptyMap(), now).map { it.id })
    }

    @Test fun recordsAtMostOneFailureAMinute() {
        val once = StreamOrder.recordFailure(emptyList(), now)
        assertEquals(listOf(now), once)
        assertEquals(once, StreamOrder.recordFailure(once, now + 30_000))
        assertEquals(2, StreamOrder.recordFailure(once, now + 61_000).size)
        val many = (1..10).fold(emptyList<Long>()) { acc, i -> StreamOrder.recordFailure(acc, now + i * 61_000L) }
        assertEquals(StreamOrder.MAX_FAILURES, many.size)
    }
}
