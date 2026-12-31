package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepingTest {
    private val now = 1_798_300_800_000L
    private val hour = 3_600_000L
    private fun channel(id: String) = ChannelEntity(id = id, sourceId = 1, name = id, tvgId = null, logo = null, groupTitle = null, streamUrl = "http://tv/$id", position = 0, number = null)

    @Test fun whatWasOnIsAskedOfOneThatStillHasIt() {
        fun copy(id: String, days: Int) = channel(id).copy(catchupDays = days)
        val all = listOf(copy("best", 0), copy("a day", 1), copy("three", 3), copy("a week", 7))
        fun asked(hoursAgo: Int, of: List<ChannelEntity> = all) = keeping(of, now - hoursAgo * hour, now)?.id
        assertEquals(listOf("a day", "three", "a week"), listOf(asked(2), asked(30), asked(100)))
        assertEquals("nobody says they have it, so the likeliest", "a week", asked(200))
        assertEquals(null, asked(2, all.take(1)))
    }
}
