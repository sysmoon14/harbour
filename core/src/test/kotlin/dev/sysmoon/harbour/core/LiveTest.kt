package dev.sysmoon.harbour.core

import dev.sysmoon.harbour.core.LiveRules.Again
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    private var now = 1_000L
    private val rules = LiveRules { now }

    @Test fun `a full account isn't the stream's fault, and only one that is gone is`() {
        for (c in listOf(429, 458)) assertEquals(Snag.FULL, LiveTv.refused(c))
        for (c in listOf(404, 410, 500, 503)) assertEquals(Snag.GONE, LiveTv.refused(c))
        for (c in listOf(401, 403, 407)) assertEquals(Snag.REFUSED, LiveTv.refused(c))
        assertEquals(407, LiveTv.code("Received HTTP_PROXY_AUTH (407) code while not using proxy"))
        assertNull(LiveTv.code("unexpected end of stream"))
        assertNull(LiveTv.code(null))
    }

    @Test fun `one that won't play has one other stream tried, and is then left for a while`() {
        assertTrue(rules.may("bbc1"))
        assertEquals(Again(0, other = true), rules.after(Snag.GONE, "bbc1"))
        assertTrue(rules.may("bbc1"))
        assertNull(rules.after(Snag.LATE, "bbc1", listOf(Snag.GONE)))
        assertFalse(rules.may("bbc1"))
        assertTrue("only that one", rules.may("itv1"))
        now += 119_000; assertFalse(rules.may("bbc1"))
        now += 1_000; assertTrue(rules.may("bbc1"))
    }

    @Test fun `one that can't be reached has another tried, and if that can't be either it's the connection`() {
        assertEquals(Again(0, other = true), rules.after(Snag.UNREACHED, "bbc1"))
        assertNull(rules.after(Snag.UNREACHED, "bbc1", listOf(Snag.UNREACHED)))
        assertFalse("no other channel would do any better", rules.may("itv1"))
        now += 15_000; assertTrue("but it's soon worth another go", rules.may("bbc1") && rules.may("itv1"))
        assertNull("two streams have been tried", rules.after(Snag.UNREACHED, "bbc1", listOf(Snag.GONE)))
    }

    @Test fun `a full account leaves them all alone, after giving the last one time to be let go`() {
        assertEquals(Again(2_500, other = false), rules.after(Snag.FULL, "bbc1", emptyList()))
        assertNull(rules.after(Snag.FULL, "bbc1", listOf(Snag.FULL)))
        assertFalse(rules.may("itv1"))
        now += 60_000
        assertTrue(rules.may("itv1"))
    }

    @Test fun `live TV still starting puts one off for a while, until something about the channels changes`() {
        assertNull(rules.after(Snag.SILENT, "bbc1"))
        assertFalse(rules.may("bbc1"))
        rules.forget()
        assertTrue(rules.may("bbc1"))
    }

    @Test fun `a drop part way through is joined again, but not for ever`() {
        for (n in 0..1) assertEquals(Again(1_000, other = false), rules.after(Snag.DROPPED, "bbc1", List(n) { Snag.DROPPED }))
        assertNull(rules.after(Snag.DROPPED, "bbc1", List(2) { Snag.DROPPED }))
    }

    @Test fun `over its own picture a channel says what's on first`() {
        val card = Card("live:1", CardKind.CHANNEL, "BBC One", LiveCards.SOURCE, "The Repair Shop \u00b7 20:00\u201321:00 \u00b7 9 minutes left", "OK tunes in", big = "BBC One", now = "The Repair Shop", number = 101)
        val said = LiveCards.onAir(card)
        assertEquals(listOf("The Repair Shop", "101 \u00b7 BBC One", "20:00\u201321:00 \u00b7 9 minutes left", "OK tunes in"), listOf(said.title, said.tag, said.meta, said.hint))
        // With a reminder for later on the end.
        assertEquals("20:00\u201321:00 \u00b7 9 minutes left \u00b7 EastEnders at 21:30", LiveCards.onAir(card.copy(meta = card.meta + " \u00b7 EastEnders at 21:30")).meta)
        // Nothing known, a match, and anything that isn't a channel all stay as they were.
        for (same in listOf(card.copy(now = "", meta = ""), card.copy(title = "Leeds v Hull", source = "Championship", now = "Leeds v Hull"), LiveCards.links[0])) assertEquals(same, LiveCards.onAir(same))
    }

    @Test fun `a channel's card has a picture of what's on it, and moves on to the next with it`() {
        val card = LiveCards.channel(0, "1", "BBC One", null)
        val s = mapOf(card.id to LiveCards.Showing("News", 0, 100, "Drama", 200, "news.jpg", "drama.jpg"))
        fun at(now: Long) = LiveCards.on(listOf(card), s, now) { "$it" }.single().let { it.scene to it.then }
        assertEquals("news.jpg" to "drama.jpg", at(50))
        assertEquals("drama.jpg" to "", at(150))
        assertEquals("nothing's known of what's on", "" to "", at(250))
        assertEquals("a picture of something that's over is no use tomorrow", "", Card.of(LiveCards.on(listOf(card), s, 50) { "" }.single().toJson()).scene)
    }
}
