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

    @Test fun `Ferry's answer is something to play, or why not`() {
        assertEquals(Stream("a1", "http://tv/live/1.ts", "Ferry/0.1") to null, LiveTv.of("""{"id":"a1","url":"http://tv/live/1.ts","agent":"Ferry/0.1","why":null}"""))
        assertEquals(null to Snag.PLAYING, LiveTv.of("""{"id":null,"url":null,"agent":null,"why":"playing"}"""))
        assertEquals(null to Snag.FULL, LiveTv.of("""{"why":"full"}"""))
        assertEquals(null to Snag.NONE, LiveTv.of("""{"why":"none"}"""))
        assertEquals("something a later Ferry might say", null to Snag.NONE, LiveTv.of("""{"why":"maintenance"}"""))
    }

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
        assertNull(rules.after(Snag.LATE, "bbc1", listOf(Snag.PLAYING, Snag.GONE)))
        assertFalse(rules.may("bbc1"))
        assertTrue("only that one", rules.may("itv1"))
        now += 119_000; assertFalse(rules.may("bbc1"))
        now += 1_000; assertTrue(rules.may("bbc1"))
    }

    @Test fun `a full account leaves them all alone, after giving the last one time to be let go`() {
        assertEquals(Again(2_500, other = false), rules.after(Snag.FULL, "bbc1", listOf(Snag.PLAYING, Snag.PLAYING)))
        assertNull(rules.after(Snag.FULL, "bbc1", listOf(Snag.FULL)))
        assertFalse(rules.may("itv1"))
        now += 60_000
        assertTrue(rules.may("itv1"))
    }

    @Test fun `Ferry just being left is given a few seconds`() {
        for (n in 0..2) assertEquals(Again(1_000, other = false), rules.after(Snag.PLAYING, "bbc1", List(n) { Snag.PLAYING }))
        assertNull(rules.after(Snag.PLAYING, "bbc1", List(3) { Snag.PLAYING }))
        assertFalse(rules.may("bbc1"))
    }

    @Test fun `an older Ferry isn't asked again at every channel, until it might have changed`() {
        assertNull(rules.after(Snag.OLD, "bbc1"))
        now += 9 * 60_000
        assertFalse(rules.may("itv1"))
        rules.forget()
        assertTrue(rules.may("itv1"))
    }

    @Test fun `a drop part way through is joined again, but not for ever`() {
        for (n in 0..1) assertEquals(Again(1_000, other = false), rules.after(Snag.DROPPED, "bbc1", List(n) { Snag.DROPPED }))
        assertNull(rules.after(Snag.DROPPED, "bbc1", List(2) { Snag.DROPPED }))
    }

    @Test fun `over its own picture a channel says what's on first`() {
        val card = Card("ferry:1", CardKind.CHANNEL, "BBC One", "Ferry", "The Repair Shop \u00b7 until 21:00", "OK tunes in", big = "BBC One", now = "The Repair Shop")
        val said = FerryCards.onAir(card)
        assertEquals(listOf("The Repair Shop", "BBC One", "Until 21:00", "OK tunes in"), listOf(said.title, said.tag, said.meta, said.hint))
        // With a reminder for later on the end.
        assertEquals("Until 21:00 \u00b7 EastEnders at 21:30", FerryCards.onAir(card.copy(meta = card.meta + " \u00b7 EastEnders at 21:30")).meta)
        // Nothing known, a match, and anything that isn't a channel all stay as they were.
        for (same in listOf(card.copy(now = "", meta = ""), card.copy(title = "Leeds v Hull", source = "Championship", now = "Leeds v Hull"), FerryCards.links[0])) assertEquals(same, FerryCards.onAir(same))
    }
}
