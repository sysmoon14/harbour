package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentTest {
    /** Word for word as Silo sends it, but for what a test changes. */
    private fun said(vararg other: Pair<String, Any>) = JSONObject("""{"enabled":true,"corner":"top_left","anchor":"picture","style":"color","width_percent":16,"margin_x_percent":4,"margin_y_percent":4,"opacity_percent":75,"every_seconds":0,"show_seconds":20,"avoid_credits":true,"show_on_tune":true}""")
        .apply { other.forEach { (k, v) -> put(k, v) } }
    private fun ident(vararg other: Pair<String, Any>) = Ident.of(said(*other))!!
    private val marks = Ident.marks(JSONObject("""{"file_id":"1","intro":{"start_seconds":145,"end_seconds":168},"recap":{},"marker_segments":[{"kind":"intro","start_seconds":145,"end_seconds":168},{"kind":"credits","start_seconds":1208.773,"end_seconds":1276},{"kind":"advert","start_seconds":1,"end_seconds":2}]}"""))

    @Test fun `what Silo says is what's shown`() {
        val i = ident()
        assertTrue(i.left && i.top && !i.screen && !i.white); assertEquals(.75f, i.opacity, 0f); assertEquals(.16f, i.wide, 0f)
        assertNull("turned off", Ident.of(said("enabled" to false))); assertNull("none", Ident.of(null)); assertNull("nothing to see", Ident.of(said("opacity_percent" to 0)))
        assertEquals("only what's known", listOf(Mark.Kind.INTRO, Mark.Kind.CREDITS), marks.map { it.kind })
        assertEquals(emptyList<Mark>(), Ident.marks(JSONObject("{}")))
    }

    @Test fun `one that's always there keeps off the titles and the credits`() {
        val i = ident()
        assertTrue(i.due(0.0, marks)); assertTrue(i.due(144.9, marks)); assertFalse(i.due(145.0, marks)); assertFalse(i.due(167.0, marks)); assertTrue(i.due(168.0, marks)); assertFalse(i.due(1_250.0, marks))
        assertTrue("unless they're not to be kept off", ident("avoid_credits" to false).due(150.0, marks))
        assertFalse("nobody is greeted in the middle of them", i.up(150.0, marks, 1_000)); assertTrue(i.up(150.0, emptyList(), null))
    }

    @Test fun `one that comes and goes does it by how far into the programme it is`() {
        val i = ident("every_seconds" to 600)
        assertTrue(i.due(5.0, marks)); assertFalse(i.due(20.0, marks)); assertFalse(i.due(599.0, marks)); assertTrue(i.due(600.0, marks)); assertTrue(i.due(619.9, marks)); assertFalse(i.due(620.0, marks))
        // Due at 150 seconds, in the middle of the titles, so it's up when they end.
        val late = ident("every_seconds" to 150)
        assertFalse(late.due(150.0, marks)); assertTrue(late.due(168.0, marks)); assertTrue(late.due(187.0, marks)); assertFalse(late.due(188.5, marks))
    }

    @Test fun `it greets whoever comes to the channel`() {
        val i = ident("every_seconds" to 600)
        assertTrue(i.up(300.0, marks, 0)); assertTrue(i.up(319.0, marks, 19_000)); assertFalse(i.up(321.0, marks, 21_000)); assertFalse(i.up(300.0, marks, null))
        assertFalse(ident("every_seconds" to 600, "show_on_tune" to false).up(300.0, marks, 0))
        assertFalse(i.free(150.0, marks)); assertTrue(i.free(170.0, marks))
    }

    @Test fun `it goes in its corner of the picture`() {
        val whole = floatArrayOf(0f, 0f, 1920f, 1080f)
        assertArrayEquals(floatArrayOf(76.8f, 76.8f, 307.2f, 73.728f), ident().box(whole, 500, 120), .01f)
        assertArrayEquals(floatArrayOf(1920 - 76.8f - 307.2f, 1080 - 76.8f - 73.728f, 307.2f, 73.728f), ident("corner" to "bottom_right").box(whole, 500, 120), .01f)
        assertArrayEquals("inside the bars of an old programme", floatArrayOf(240 + 57.6f, 57.6f, 230.4f, 55.296f), ident().box(floatArrayOf(240f, 0f, 1440f, 1080f), 500, 120), .01f)
        assertArrayEquals("a tall one is no taller than it might have been wide", floatArrayOf(76.8f, 76.8f, 153.6f, 307.2f), ident().box(whole, 250, 500), .01f)
    }

    @Test fun `it never stays in quite the same place`() {
        assertEquals(0 to 0, Ident.nudge(0)); assertEquals(0 to 0, Ident.nudge(179)); assertEquals(1 to 0, Ident.nudge(180)); assertEquals(0 to 0, Ident.nudge(9 * 180))
        assertEquals(9, (0L until 9).map { Ident.nudge(it * 180) }.distinct().size)
    }
}
