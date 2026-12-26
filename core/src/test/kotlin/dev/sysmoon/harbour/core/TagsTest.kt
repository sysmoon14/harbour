package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagsTest {
    /** The taps among [reads], each a time in seconds and a card. */
    private fun taps(vararg reads: Pair<Double, String>) = Reader().let { r -> reads.filter { (t, id) -> r.tapped(id, (t * 1000).toLong()) } }
    /** A card lying on the reader, read every [every] seconds. */
    private fun lying(id: String, from: Double, to: Double, every: Double = 1.1) = generateSequence(from) { it + every }.takeWhile { it <= to }.map { it to id }.toList()

    @Test fun `a card left on the reader is one tap, however long it stays`() {
        assertEquals(listOf(0.0 to "a"), taps(*lying("a", 0.0, 3_600.0).toTypedArray()))
    }

    @Test fun `setting one up, lifting it for a moment is enough`() {
        val r = Reader()
        assertTrue(r.tapped("a", 0)); assertFalse(r.tapped("a", 1_500, Reader.LIFTED)); assertFalse(r.tapped("a", 3_000, Reader.LIFTED))
        assertTrue(r.tapped("a", 6_000, Reader.LIFTED)); assertFalse(r.tapped("a", 10_000))
    }

    @Test fun `how long a card has been off the reader`() {
        val r = Reader()
        assertNull("never seen", r.off("a", 1_000)); assertEquals(3_000L, r.off("a", 4_000)); assertEquals("told out of turn", -2_000L, r.off("a", 2_000))
        assertEquals("counted from the latest", 500L, r.off("a", 4_500)); assertNull("each on its own", r.off("b", 4_600))
    }

    @Test fun `two cards left together are one tap each, not a fight`() {
        val both = (lying("a", 0.0, 90.0, 0.7) + lying("b", 0.3, 90.0, 0.7)).sortedBy { it.first }
        assertEquals(listOf(0.0 to "a", 0.3 to "b"), taps(*both.toTypedArray()))
    }

    @Test fun `a new card wins over one still lying there`() {
        // The one underneath goes on being read once the new one has gone, and has nothing new to say.
        val reads = lying("under", 0.0, 60.0) + (61.0 to "new") + lying("under", 62.5, 200.0)
        assertEquals(listOf(0.0 to "under", 61.0 to "new"), taps(*reads.toTypedArray()))
    }

    @Test fun `taken away and brought back is another tap`() {
        assertEquals(listOf(0.0 to "a", 15.0 to "a"), taps(0.0 to "a", 1.0 to "a", 15.0 to "a", 16.0 to "a"))
        assertEquals("a wobble isn't", listOf(0.0 to "a"), taps(0.0 to "a", 9.0 to "a", 18.0 to "a"))
    }

    @Test fun `reads that arrive all at once are judged by when they were made`() {
        val r = Reader()
        assertTrue(r.tapped("a", 0))
        for (t in 1..40) assertFalse(r.tapped("a", t * 900L))
        // One told twice, or out of turn.
        assertFalse(r.tapped("a", 30_000))
        assertFalse(r.tapped("a", 40 * 900L + 9_000))
    }

    private val now = 1_000_000L

    @Test fun `a tap that turned the TV on is found, and a card lying there all along isn't one`() {
        val r = Reader()
        assertTrue("read a moment ago", r.missed("a", now - 4_000, now))
        assertFalse("last seen this morning", r.missed("b", now - 4_000_000, now))
        assertEquals(now - 6_000, Reader.put(listOf(now - 6_000, now - 5_000, now - 4_000), now))
        assertNull("it was put there before the TV came on", Reader.put((0..60).map { now - it * 1_000L }, now))
        assertEquals("there earlier, taken away, and brought back", now - 3_000, Reader.put(listOf(now - 50_000, now - 40_000, now - 3_000, now - 2_000), now))
        assertNull(Reader.put(emptyList(), now))
        // Either way it has been seen now, so while it goes on lying there it isn't a tap.
        assertFalse(r.tapped("a", now - 3_000))
        assertTrue("until it has been away", r.tapped("b", now + 1_000))
    }

    @Test fun `a line that drops and comes back doesn't play what's lying there again`() {
        val r = Reader()
        assertTrue(r.tapped("a", now))
        assertFalse(r.missed("a", now + 8_000, now + 8_500))
        // Longer than that and only its history can say.
        assertTrue(r.missed("a", now + 60_000, now + 60_500))
        assertNull(Reader.put((0..60).map { now + it * 1_000L }, now + 60_500))
    }

    @Test fun `home assistant's times and history`() {
        assertEquals(1_798_269_265_254L, Reader.time("2026-12-26T07:14:25.254+00:00"))
        for (never in listOf(null, "", "unknown", "unavailable")) assertNull(never, Reader.time(never))
        assertEquals(listOf(1_798_269_265_254L, 1_798_269_266_000L), Reader.history("""[[{"entity_id":"tag.a","state":"2026-12-26T07:14:25.254+00:00","last_changed":"2026-12-26T07:14:25+00:00"},{"state":"unknown"},{"state":"2026-12-26T07:14:26.000+00:00","last_changed":"x"}]]"""))
        assertTrue(Reader.history("[]").isEmpty())
        assertTrue(Reader.history("[[]]").isEmpty())
    }

    @Test fun `what's on a card survives a restart, and nonsense is left out`() {
        val film = Tag("04-AA", "movie-tmdb-1", "movie", card = Card("silo:movie-tmdb-1", CardKind.TITLE, "A Film", "Silo", target = "movie-tmdb-1", silo = SiloFacts("movie-tmdb-1", "movie")))
        val show = Tag("04-BB", "series-tvdb-2", "series", next = true)
        assertEquals(listOf(film, show), Tag.list(Tag.json(listOf(film, show))))
        assertEquals("its name says what it is", "series", Tag.of(JSONObject("""{"id":"c","plays":"series-tvdb-9"}"""))!!.type)
        assertTrue(show.show)
        assertFalse(film.show)
        for (bad in listOf("""{"id":"","plays":"movie-1"}""", """{"id":"c"}""", """{"id":"c","plays":"https://example.com"}""")) assertNull(bad, Tag.of(JSONObject(bad)))
        assertTrue(Tag.list("").isEmpty())
        assertEquals("the later of two for one card has replaced it by then", 1, Tag.list("""[{"id":"c","plays":"movie-1"},{"id":"c","plays":"movie-2"}]""").size)
    }
}
