package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class GuideTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val zone = ZoneId.of("Europe/London")
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private var now = at(24, 14, 10)

    private fun row(vararg minutes: Int, from: Long = 0L): List<Show> {
        var t = from
        return minutes.mapIndexed { i, m -> Show("p$i", t, t + m * min).also { t += m * min } }
    }
    private fun sizes(vararg minutes: Int) = blocks(row(*minutes)).map { it.shows.size }
    private fun guide(n: Int = 20, archive: Int = 0, shows: List<Show> = row(*IntArray(96) { 30 }, from = at(24, 0))) = GuideNav(zone) { now }.apply {
        until = at(26, 0)
        setLists(listOf(Group("fav", "Your channels"), Group("sky:Kids", "Kids"), Group("all", "All channels")))
        setRows(List(n) { Station("c$it", 101 + it, "Channel $it", archive = archive) }, afresh = true)
        setShows(rows.associate { it.key to shows }, all = true)
    }

    @Test fun `ordinary programmes stay as they are, and very short ones share a block`() {
        assertEquals(listOf(1, 1, 1), sizes(30, 60, 15))
        assertEquals("about half an hour of them at a time", listOf(3, 3), sizes(10, 10, 10, 10, 10, 10))
        assertEquals("not joined to a longer neighbour", listOf(1, 2, 1), sizes(30, 5, 10, 30))
        assertEquals("a gap in the listings", 2, blocks(row(10) + row(10, from = hour)).size)
        assertEquals(emptyList<Int>(), sizes())
        assertEquals("Boats \u00d73 \u00b7 Trains", titles(listOf("Boats", "Boats", "Boats", "Trains")))
        assertEquals("Boats \u00b7 Trains \u00b7 Boats", titles(listOf("Boats", "Trains", "Boats")))
    }

    @Test fun `it opens on now, and moves a programme at a time`() {
        val g = guide()
        assertEquals(at(24, 14), g.from)
        assertEquals(at(24, 14), g.show?.start)
        assertTrue(g.move(Dir.RIGHT))
        assertEquals(at(24, 14, 30), g.show?.start)
        assertEquals("nothing slides until it has to", at(24, 14), g.from)
        repeat(3) { g.move(Dir.RIGHT) }
        assertEquals(at(24, 16), g.show?.start)
        assertEquals("half an hour at a time", at(24, 14, 30), g.from)
        g.move(Dir.DOWN)
        assertEquals("the channel below, at the same time", at(24, 16) to 1, g.show?.start to g.row)
    }

    @Test fun `a film stays highlighted while it slides past`() {
        val g = guide(shows = row(30, 240, 30, from = at(24, 14)))
        g.move(Dir.RIGHT)
        val film = g.show
        repeat(5) { g.move(Dir.RIGHT); assertEquals(film, g.show) }
        assertEquals(at(24, 16, 30), g.from)
        g.move(Dir.RIGHT)
        assertEquals("p2", g.show?.title)
    }

    @Test fun `only as far back as the channel keeps`() {
        val g = guide()
        repeat(4) { assertTrue(g.move(Dir.LEFT)) }
        assertEquals("a couple of hours", at(24, 12), g.from)
        assertFalse(g.choosing)
        assertTrue(g.move(Dir.LEFT))
        assertTrue("then the lists", g.choosing)
        val kept = guide(archive = 7)
        repeat(10) { kept.move(Dir.LEFT) }
        assertEquals(at(24, 9), kept.from)
        assertFalse(kept.choosing)
    }

    @Test fun `no further than the listings`() {
        val g = guide()
        repeat(200) { g.move(Dir.RIGHT) }
        assertEquals(at(25, 22), g.from)
        assertFalse(g.move(Dir.RIGHT))
    }

    @Test fun `up from the first channel is the lists, and down comes back`() {
        val g = guide()
        assertTrue(g.move(Dir.UP)); assertTrue(g.choosing)
        assertFalse(g.move(Dir.UP))
        assertTrue(g.move(Dir.RIGHT)); assertEquals("sky:Kids", g.group?.id)
        assertTrue(g.move(Dir.RIGHT)); assertFalse(g.move(Dir.RIGHT))
        assertTrue(g.move(Dir.DOWN)); assertFalse(g.choosing)
        g.setRows(emptyList(), afresh = true)
        assertTrue("nowhere else to be", g.choosing)
        assertFalse(g.move(Dir.DOWN))
    }

    @Test fun `whole rows, a screenful at a time`() {
        val g = guide(20)
        repeat(6) { g.move(Dir.DOWN) }
        assertEquals(6 to 1, g.row to g.top)
        assertTrue(g.page(1)); assertEquals(12 to 12, g.row to g.top)
        assertTrue(g.page(1)); assertEquals("never past the end", 18 to 14, g.row to g.top)
        assertTrue(g.page(1)); assertEquals(19 to 14, g.row to g.top)
        assertFalse(g.page(1))
        assertTrue(g.page(-1)); assertEquals(13 to 13, g.row to g.top)
        repeat(3) { g.page(-1) }
        assertEquals(0 to 0, g.row to g.top)
        val few = guide(3)
        few.page(1); assertEquals(2 to 0, few.row to few.top)
    }

    @Test fun `a number goes to its channel`() {
        val g = guide(20)
        assertTrue(g.number(111)); assertEquals(10 to 8, g.row to g.top)
        assertTrue(g.number(112)); assertEquals("already showing, so nothing else moves", 11 to 8, g.row to g.top)
        assertFalse(g.number(5))
    }

    @Test fun `up and down while watching go round the list, and the guide goes along`() {
        val g = guide(20)
        g.jump(1)
        assertEquals("c1", g.hop(1)?.id)
        assertTrue("on what's on", g.current)
        assertEquals("c0", g.hop(-1)?.id)
        assertEquals("c19", g.hop(-1)?.id); assertEquals(19 to 14, g.row to g.top)
        assertEquals("c0", g.hop(1)?.id)
        assertTrue(g.find("c9")); assertEquals(9 to 7, g.row to g.top)
        assertFalse(g.find("nobody"))
        assertTrue(g.choose("all")); assertEquals(2, g.list)
        assertFalse(g.choose("gone")); assertEquals(2, g.list)
        g.setRows(emptyList()); assertNull(g.hop(1))
    }

    @Test fun `new channels under the highlight leave it where it was`() {
        val g = guide(20)
        repeat(7) { g.move(Dir.DOWN) }
        g.setRows(g.rows.drop(2))
        assertEquals("c7" to 5, g.dial?.id to g.row)
        g.setRows(g.rows.filter { it.id != "c7" })
        assertEquals("the one that took its place", "c8", g.dial?.id)
        g.setRows(emptyList()); g.setRows(List(2) { Station("x$it", it, "") })
        assertEquals("x0", g.dial?.id)
        val other = guide(20)
        other.setRows(other.rows, on = "c9", afresh = true)
        assertEquals("near the top, with a little above it", 9 to 7, other.row to other.top)
    }

    @Test fun `jumping through the day`() {
        val g = guide(archive = 7)
        assertTrue(g.jump(1)); assertEquals("tonight", at(24, 20), g.from)
        g.jump(1); assertEquals("tomorrow morning", at(25, 6), g.from)
        g.jump(-1); g.jump(-1); assertEquals("past now, stopping at it", at(24, 14), g.from)
        assertEquals("on what's on", now, g.time)
        g.jump(-1); assertEquals("then this midday", at(24, 12), g.from)
        repeat(9) { g.jump(1) }
        assertEquals("no further than the listings", at(25, 22), g.from)
        assertFalse(g.jump(1))
        g.toNow(); assertTrue(g.current)
    }

    @Test fun `left showing now it goes along with the clock`() {
        val g = guide()
        val was = now
        now = at(24, 14, 31)
        g.tick(was)
        assertEquals(at(24, 14, 30), g.from)
        g.move(Dir.RIGHT); g.jump(1)
        now = at(24, 15, 1)
        g.tick(at(24, 14, 59))
        assertEquals("but not away from what they went to", at(24, 20), g.from)
    }

    @Test fun `a highlight on something later stays on it when the half hour comes`() {
        val g = guide()
        g.move(Dir.RIGHT); g.move(Dir.RIGHT)
        val later = g.show
        assertEquals(at(24, 15), later?.start)
        for (m in listOf(29, 30, 31)) { val was = now; now = at(24, 14, m); g.tick(was) }
        assertEquals("the screen goes along", at(24, 14, 30), g.from); assertEquals(later, g.show)
        var was = now; now = at(24, 15); g.tick(was)
        assertEquals("and now it's on", later, g.show)
        was = now; now = at(24, 15, 30); g.tick(was)
        assertEquals("and that's over, so it's on what's on now", at(24, 15, 30), g.show?.start)
    }

    @Test fun `a time nobody has listings for is nobody's problem`() {
        val r = row(30, 30, 60)
        assertEquals("p1", GuideNav.nearest(r, 45 * min, 0, 2 * hour)?.title)
        assertEquals("the next one starts as the last ends", "p1", GuideNav.nearest(r, 30 * min, 0, 2 * hour)?.title)
        assertEquals("past the end, the nearest", "p2", GuideNav.nearest(r, 500 * min, 0, 2 * hour)?.title)
        assertNull(GuideNav.nearest(r, 0, 5 * hour, 7 * hour))
        for (from in listOf(-600L, -120L, 0L, 60L, 600L)) for (time in listOf(-1_000L, 0L, 90L, 5_000L)) GuideNav.nearest(r, time * min, from * min, (from + 120) * min)
        val g = guide(shows = emptyList())
        assertNull(g.show)
        assertTrue(g.move(Dir.RIGHT)); assertEquals(at(24, 14, 30), g.from)
    }

    @Test fun `the evenings there are listings for`() {
        val g = guide()
        assertEquals(listOf("Tonight", "Tomorrow evening"), g.evenings().map { it.first })
        now = at(24, 21)
        assertEquals("already evening", listOf("Tomorrow evening"), g.evenings().map { it.first })
        g.until = at(26, 21)
        assertEquals("Saturday evening", g.evenings().last().first)
    }

    @Test fun `what is said about a programme`() {
        val w = GuideWords(zone)
        fun s(d: Int, h: Int, m: Int = 0, long: Int = 30) = Show("x", at(d, h, m), at(d, h, m) + long * min)
        assertEquals("now", w.whenIs(s(24, 14), now))
        assertEquals("tonight at 20:00", w.whenIs(s(24, 20), now))
        assertEquals("today at 15:00", w.whenIs(s(24, 15), now))
        assertEquals("earlier today at 09:00", w.whenIs(s(24, 9), now))
        assertEquals("tomorrow at 07:30", w.whenIs(s(25, 7, 30), now))
        assertEquals("yesterday at 21:00", w.whenIs(s(23, 21), now))
        assertEquals("on Saturday at 20:00", w.whenIs(s(26, 20), now))
        assertEquals("last Monday at 20:00", w.whenIs(s(21, 20), now))
        assertEquals("on 31 December at 20:00", w.whenIs(s(31, 20), now))
        assertEquals("14:00\u201314:30 \u00b7 20 minutes left", w.times(s(24, 14), now))
        assertEquals("14:30\u201315:00 \u00b7 Starts in 20 minutes", w.times(s(24, 14, 30), now))
        assertEquals("20:00\u201320:30", w.times(s(24, 20), now))
        val plain = Station("a", 1, "A")
        val kept = plain.copy(archive = 3)
        assertEquals(GuideWords.Does.WATCH, w.does(s(24, 14), plain, now))
        assertEquals("no listings", GuideWords.Does.WATCH, w.does(null, plain, now))
        assertEquals(GuideWords.Does.REMIND, w.does(s(24, 20), plain, now))
        assertEquals(GuideWords.Does.ALWAYS, w.does(s(24, 20), plain, now, GuideWords.Bell.ONCE))
        assertEquals(GuideWords.Does.FORGET, w.does(s(24, 20), plain, now, GuideWords.Bell.ALWAYS))
        assertEquals(GuideWords.Does.NOTHING, w.does(s(24, 9), plain, now))
        assertEquals(GuideWords.Does.REPLAY, w.does(s(24, 9), kept, now))
        assertEquals("before what it keeps", GuideWords.Does.NOTHING, w.does(s(20, 9), kept, now))
    }

    @Test fun `with the lists down the side, up and down go along them and right goes to the channels`() {
        val g = guide().apply { side = true; choose(true) }
        assertFalse(g.move(Dir.UP)); assertFalse(g.move(Dir.LEFT))
        assertTrue(g.move(Dir.DOWN)); assertEquals("Kids", g.group!!.name)
        assertTrue(g.move(Dir.RIGHT)); assertFalse(g.choosing); assertEquals("Kids", g.group!!.name)
        assertTrue(g.move(Dir.UP)); assertTrue("up from the first channel is still a way to them", g.choosing)
    }

    @Test fun `however many channels fit, the highlight is always among them`() {
        val g = guide()
        for (n in listOf(4, 7, 6, 1)) {
            g.fits = n
            assertTrue(g.row in g.top until g.top + n)
            repeat(25) { g.move(Dir.DOWN); assertTrue(g.row in g.top until g.top + n) }
            assertEquals("no empty rows at the end", 20 - n, g.top)
            g.page(-1); assertEquals(19 - n, g.row)
            repeat(9) { g.move(Dir.UP); assertTrue(g.row in g.top until g.top + n) }
        }
    }
}
