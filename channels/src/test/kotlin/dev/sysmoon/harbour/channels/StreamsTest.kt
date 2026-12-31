package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.XtreamClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamsTest {
    private var now = 1_000_000L
    private var inUse = ArrayDeque(listOf(0))
    private var asking = true
    private val failures = ArrayList<String>()
    private val dead = HashSet<String>()
    private fun stream(id: String, source: Long = 1) = ChannelEntity(id, source, id, null, null, null, "http://tv$source.example/live/u/p/$id.ts", 0, null, primaryId = id.first().toString().takeIf { it != id })
    private val all = mapOf("a" to listOf(stream("a"), stream("a2"), stream("a3")), "b" to listOf(stream("b")), "c" to listOf(stream("c"), stream("c2", source = 2)))
    private val streams = Streams({ all.getValue(it.id) }, { s -> s.streamUrl.takeIf { s.id !in dead } }, { s -> if (s.sourceId == 2L) null else XtreamClient.Usage(if (inUse.size > 1) inUse.removeFirst() else inUse.first(), 2) }, { _, s -> failures += s }, { asking }, clock = { now })
    private fun open(id: String) = runBlocking { streams.open(stream(id)) }.let { if (it is Streams.Answer.Go) it.url.substringAfterLast('/').removeSuffix(".ts") else it.toString() }

    @Test fun theBestStreamFirst() = assertEquals("a", open("a"))

    @Test fun backWithinSecondsIsAStreamThatDidntWork() {
        assertEquals(listOf("a", "a2", "a3"), List(3) { open("a").also { now += 3_000 } })
        assertEquals(listOf("a", "a2"), failures)
        // They've all been tried, so it's round again from the best.
        assertEquals("a", open("a"))
    }

    @Test fun somebodyComingBackIsntAFailure() {
        open("a"); now += 25_000
        assertEquals("a2", open("a"))
        assertTrue("It might only be somebody who came back", failures.isEmpty())
        now += 5 * 60_000
        open("a"); now += 18_000
        assertEquals("a2", open("a"))
        assertEquals("Twice is no accident, as when a stream never answers", listOf("a"), failures)
    }

    @Test fun oneThatPlayedForAWhileIsAskedForAgain() {
        open("a"); now += 10 * 60_000
        assertEquals("a", open("a"))
        assertTrue(failures.isEmpty())
    }

    @Test fun flickingAwayAndBackIsntAFailure() {
        open("a"); now += 4_000
        open("b"); now += 4_000
        assertEquals("a", open("a"))
        assertTrue(failures.isEmpty())
    }

    @Test fun backWithinSecondsOfItComingUpIsSomebodyComingBack() {
        repeat(3) { assertEquals("a", open("a")); now += 1_000; streams.well("a"); now += 2_000 }
        assertTrue(failures.isEmpty())
        // Saying so is only about the once: it breaks off, Silo comes back for it by itself, and then again.
        assertEquals("a", open("a")); now += 2_000
        assertEquals("a2", open("a"))
        assertEquals(listOf("a"), failures)
        // Another channel coming up says nothing of this one.
        now += 1_000; streams.well("b"); now += 1_000
        assertEquals("a3", open("a"))
    }

    @Test fun whatWasTriedIsForgottenInTime() {
        open("a"); now += 2_000
        assertEquals("a2", open("a")); now += 5 * 60_000
        assertEquals("a", open("a"))
    }

    @Test fun nothingIsHandedOutWhenOtherTvsHaveTheLot() {
        inUse = ArrayDeque(listOf(2))
        assertEquals("Full", open("a"))
        inUse = ArrayDeque(listOf(1))
        assertEquals("a", open("a"))
        // Being turned away isn't a stream's fault.
        assertTrue(failures.isEmpty())
    }

    @Test fun aStreamThatWasJustLetGoIsWaitedFor() {
        inUse = ArrayDeque(listOf(2, 2, 1))
        assertEquals("b", open("b"))
    }

    @Test fun anotherProviderMayHaveRoom() {
        inUse = ArrayDeque(listOf(2))
        assertEquals("c2", open("c"))
    }

    @Test fun theProviderIsntAskedWhenThatsTurnedOff() {
        inUse = ArrayDeque(listOf(2)); asking = false
        assertEquals("a", open("a"))
    }

    @Test fun siloIsSentWhereTheAddressLeads() {
        val led = Streams({ listOf(it) }, { it.streamUrl.replace("bbc:", "https://bbc.example/") }, { null }, { _, _ -> }, { true }, { url, agent -> "$url?for=$agent" })
        fun url(s: ChannelEntity) = runBlocking { (led.open(s, "Silo") as Streams.Answer.Go).url }
        assertEquals("http://tv1.example/live/u/p/a.ts?for=Silo", url(stream("a")))
        assertEquals("The BBC's are looked up as they're asked for", "https://bbc.example/bbc_two_hd", url(stream("b").copy(streamUrl = "bbc:bbc_two_hd")))
    }

    @Test fun oneThatCantBeHadIsPassedOver() {
        dead += "a"
        assertEquals("a2", open("a"))
        dead += listOf("a2", "a3")
        assertEquals("Nothing", open("b").let { open("a") })
    }
}
