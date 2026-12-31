package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class HomeNavTest {
    private fun nav() = HomeNav(4, 2).apply { listOf(6, 5, 0, 12).forEachIndexed(::setCards); setRoom(true) }
    private fun HomeNav.go(vararg d: Dir) = d.forEach { move(it) }

    @Test fun `every row down is a move, even from first card to first card`() {
        val nav = HomeNav(2, 3)
        nav.setShelves(0, listOf("a" to 4, "b" to 4, "c" to 4))
        nav.setRoom(true)
        assertTrue(nav.move(Dir.DOWN)); assertEquals(1, nav.shelf); assertEquals(0, nav.card)
        assertTrue(nav.move(Dir.DOWN)); assertEquals(2, nav.shelf)
        assertTrue(nav.move(Dir.DOWN)); assertEquals(Zone.ROOM, nav.focus.zone)
        assertFalse(nav.move(Dir.DOWN))
        assertTrue(nav.move(Dir.UP)); assertTrue(nav.move(Dir.UP)); assertEquals(1, nav.shelf)
    }

    @Test fun `up and down pass through every row and come back to the same card`() {
        val n = nav()
        n.go(Dir.RIGHT, Dir.RIGHT, Dir.DOWN)
        assertEquals(Focus(Zone.ROOM, 0), n.focus)
        n.go(Dir.RIGHT, Dir.UP)
        assertEquals(Focus(Zone.RAIL, 2), n.focus)
        n.go(Dir.UP)
        assertEquals(Focus(Zone.TABS, 0), n.focus)
        n.go(Dir.UP)
        assertEquals(Focus(Zone.TOP, 0), n.focus)
        assertFalse(n.move(Dir.UP))
        n.go(Dir.DOWN, Dir.DOWN)
        assertEquals(Focus(Zone.RAIL, 2), n.focus)
    }

    @Test fun `tabs that aren't this person's are stepped over`() {
        val n = HomeNav(4, 2).apply { listOf(6, 5, 3, 12).forEachIndexed(::setCards) }
        n.hideTabs(setOf(1, 3))
        n.go(Dir.UP, Dir.RIGHT); assertEquals(2, n.tab); assertEquals(Focus(Zone.TABS, 2), n.focus)
        assertFalse("nothing after it", n.move(Dir.RIGHT))
        n.go(Dir.LEFT); assertEquals(0, n.tab); assertFalse(n.move(Dir.LEFT))
        n.hideTabs(emptySet()); n.go(Dir.RIGHT); assertEquals(1, n.tab)
        n.go(Dir.DOWN, Dir.RIGHT, Dir.RIGHT)
        // On live TV when a child takes over.
        n.hideTabs(setOf(1, 3)); assertEquals(0, n.tab); assertEquals(Focus(Zone.RAIL, 0), n.focus)
        n.go(Dir.UP, Dir.RIGHT, Dir.RIGHT); assertEquals(2, n.tab)
        n.hideTabs(setOf(2)); assertEquals(Focus(Zone.TABS, 0), n.focus)
    }

    @Test fun `with nothing to carry on with, home is the first of the films and not the way in to all of them`() {
        val n = HomeNav(2, 3)
        n.setRows(0, listOf(row("new", Library.DOOR, "a", "b", "c"), row("crime", "d", "e")))
        n.go(Dir.RIGHT, Dir.RIGHT, Dir.DOWN)
        assertTrue(n.reset())
        assertEquals(Focus(Zone.RAIL, 1), n.focus)
        n.go(Dir.LEFT); assertEquals("which is still there to the left", Focus(Zone.RAIL, 0), n.focus)
    }

    @Test fun `each tab remembers its card`() {
        val n = nav()
        n.go(Dir.RIGHT, Dir.UP, Dir.RIGHT, Dir.DOWN, Dir.RIGHT, Dir.RIGHT, Dir.RIGHT)
        assertEquals(1, n.tab); assertEquals(3, n.card)
        n.go(Dir.UP, Dir.LEFT)
        assertEquals(0, n.tab); assertEquals(1, n.card)
    }

    @Test fun `an empty rail is skipped`() {
        val n = nav()
        n.go(Dir.UP, Dir.RIGHT, Dir.RIGHT, Dir.DOWN)
        assertEquals(Focus(Zone.ROOM, 0), n.focus)
        n.go(Dir.UP)
        assertEquals(Focus(Zone.TABS, 2), n.focus)
    }

    @Test fun `a shrinking row never leaves the highlight outside it`() {
        val n = nav()
        repeat(5) { n.move(Dir.RIGHT) }
        n.setCards(0, 3)
        assertEquals(Focus(Zone.RAIL, 2), n.focus)
        n.setCards(0, 0)
        assertEquals(Focus(Zone.TABS, 0), n.focus)
        n.setRoom(false)
        assertFalse(n.move(Dir.DOWN))
    }

    @Test fun `the room has a button at the end of the top row, while it has controls`() {
        val n = HomeNav(4, 2).apply { setCards(0, 3); setShelves(1, listOf("a" to 4, "b" to 4, "c" to 4)) }
        assertFalse("nothing to go to", n.toRoom())
        n.go(Dir.UP, Dir.RIGHT, Dir.DOWN, Dir.DOWN, Dir.RIGHT); assertEquals(Triple(1, 1, 1), Triple(n.tab, n.shelf, n.card))
        n.go(Dir.UP, Dir.UP, Dir.UP, Dir.RIGHT); assertEquals(Focus(Zone.TOP, 1), n.focus); assertFalse("no button", n.move(Dir.RIGHT))
        n.setRoom(true); n.go(Dir.RIGHT); assertEquals(Focus(Zone.TOP, 2), n.focus); assertFalse(n.move(Dir.RIGHT))
        n.setCorner(true); n.go(Dir.RIGHT); assertEquals(Focus(Zone.CORNER, 0), n.focus); n.go(Dir.LEFT); assertEquals(Focus(Zone.TOP, 2), n.focus)
        assertTrue(n.toRoom()); assertEquals(Focus(Zone.ROOM, 0), n.focus)
        n.go(Dir.UP); assertEquals("the row they were on", Focus(Zone.RAIL, 0) to 0, n.focus to n.shelf)
        n.go(Dir.UP, Dir.UP, Dir.RIGHT, Dir.RIGHT); n.setRoom(false); assertEquals("gone from under it", Focus(Zone.TOP, 1), n.focus)
    }

    @Test fun `reset goes to the first card once`() {
        val n = nav()
        n.go(Dir.UP, Dir.RIGHT, Dir.DOWN, Dir.RIGHT)
        assertTrue(n.reset())
        assertEquals(Focus(Zone.RAIL, 0), n.focus); assertEquals(0, n.tab)
        assertFalse(n.reset())
    }

    @Test fun `rows that arrive before the first press put the highlight on the first card`() {
        val n = HomeNav(4, 2)
        n.setCards(1, 2)
        assertEquals(Focus(Zone.TABS, 0), n.focus)
        n.setCards(0, 3)
        assertEquals(Focus(Zone.RAIL, 0), n.focus)
        n.go(Dir.UP)
        n.setCards(0, 5)
        assertEquals("never moved once someone is choosing", Focus(Zone.TABS, 0), n.focus)
    }

    @Test fun `up and down go through a tab's shelves, and each keeps its card`() {
        val n = HomeNav(4, 3).apply { setCards(0, 3); setShelves(2, listOf("new" to 6, "none" to 0, "films" to 4, "shows" to 2)); setRoom(true) }
        n.go(Dir.UP, Dir.RIGHT, Dir.RIGHT, Dir.DOWN, Dir.RIGHT, Dir.RIGHT, Dir.DOWN)
        assertEquals(Triple(2, 1, 0), Triple(n.tab, n.shelf, n.card))
        n.go(Dir.RIGHT, Dir.DOWN, Dir.DOWN)
        assertEquals("the controls come after the last shelf", Focus(Zone.ROOM, 0), n.focus)
        n.go(Dir.UP)
        assertEquals(Focus(Zone.RAIL, 0) to 2, n.focus to n.shelf)
        n.go(Dir.UP)
        assertEquals(Focus(Zone.RAIL, 1) to 1, n.focus to n.shelf)
        // Fresh rows in another order: still the same shelf and card.
        n.setShelves(2, listOf("films" to 4, "new" to 6, "shows" to 2))
        assertEquals(Focus(Zone.RAIL, 1) to 0, n.focus to n.shelf)
        n.go(Dir.DOWN)
        assertEquals(2, n.card)
        // A shelf that vanishes from under you leaves you on its neighbour.
        n.setShelves(2, listOf("films" to 4))
        assertEquals(Focus(Zone.RAIL, 1) to 0, n.focus to n.shelf)
        n.setShelves(2, emptyList())
        assertEquals(Focus(Zone.TABS, 2), n.focus)
    }

    private fun row(id: String, vararg cards: String) = Row(id, "", cards.map { c -> Card(c, CardKind.TITLE, c, "Silo", silo = SiloFacts(c, "episode", c.substringBefore('-', ""))) })

    @Test fun `what was hardly begun goes back to where it was, and the highlight with it`() {
        val n = HomeNav(4, 3)
        n.setRows(0, listOf(row("carry", "film", "boats-4", "other"))); n.move(Dir.RIGHT); assertEquals(1, n.card)
        n.held = "boats-4"
        n.setRows(0, listOf(row("carry", "boats-4", "film", "other"))); assertEquals("first, as it plays", 0, n.card)
        n.setRows(0, listOf(row("carry", "film", "boats-4", "other"))); assertEquals(1, n.card); assertEquals(Focus(Zone.RAIL, 1), n.focus)
        // Watched for long enough, it stays first, and what comes next takes its place.
        n.setRows(0, listOf(row("carry", "boats-4", "film", "other"))); n.setRows(0, listOf(row("carry", "boats-5", "film", "other"))); assertEquals(0, n.card)
        n.held = "film"; n.setRows(0, listOf(row("carry", "film", "boats-5"))); n.move(Dir.UP); n.setRows(0, listOf(row("carry", "boats-5", "film"))); assertEquals("they've gone on to something else", 0, n.card)
        // Played from the first place without a press, and then somewhere else.
        n.reset(); n.setRows(0, listOf(row("carry", "farm-2", "film", "other"))); n.held = "farm-2"
        n.setRows(0, listOf(row("carry", "film", "other", "farm-3"))); assertEquals(2, n.card); assertEquals("counted from where it's seen to be", Focus(Zone.RAIL, 2), n.focus)
        n.move(Dir.LEFT); assertEquals(1, n.card)
    }

    @Test fun `the highlight goes where its card goes`() {
        val n = HomeNav(4, 3)
        n.setRows(0, listOf(row("carry", "film", "boats-4", "other", "farm-2")))
        n.go(Dir.RIGHT, Dir.RIGHT, Dir.RIGHT); assertEquals(3, n.card)
        n.setRows(0, listOf(row("carry", "farm-2", "film", "boats-4", "other"))); assertEquals("just watched, so it's first", Focus(Zone.RAIL, 0), n.focus)
        n.setRows(0, listOf(row("carry", "boats-4", "farm-2", "film", "other"))); assertEquals("from the first place it stays there", 0, n.card)
        n.go(Dir.RIGHT, Dir.RIGHT); n.setRows(0, listOf(row("carry", "other", "film", "boats-4"))); assertEquals("film", 1, n.card)
        n.go(Dir.RIGHT); n.setRows(0, listOf(row("carry", "boats-5", "other", "film"))); assertEquals("that show's next one", 0, n.card)
        n.go(Dir.RIGHT); n.setRows(0, listOf(row("carry", "boats-5", "film"))); assertEquals("gone, so whatever has its place", 1, n.card)
        n.setRows(0, listOf(row("carry", "boats-5"))); assertEquals(0, n.card)
        // An app picked up and moved along: the highlight has gone with it already.
        n.setRows(0, listOf(row("apps", "a", "b", "c"))); n.go(Dir.RIGHT); n.setRows(0, listOf(row("apps", "b", "a", "c")), follow = false); assertEquals(1, n.card)
        n.setRows(0, listOf(row("apps", "b", "a", "c"))); assertEquals(1, n.card)
    }

    @Test fun `back goes to the top shelf first, then home`() {
        val n = HomeNav(4, 3).apply { setCards(0, 3); setShelves(2, listOf("a" to 6, "b" to 4, "c" to 2)) }
        n.go(Dir.UP, Dir.RIGHT, Dir.RIGHT, Dir.DOWN, Dir.RIGHT, Dir.DOWN, Dir.DOWN)
        assertTrue(n.back()); assertEquals(Triple(2, 0, 1), Triple(n.tab, n.shelf, n.card))
        assertTrue(n.back()); assertEquals(Triple(0, 0, 0), Triple(n.tab, n.shelf, n.card))
        assertFalse(n.back())
    }

    @Test fun `mashing the remote never breaks it`() {
        val r = Random(7)
        val n = nav()
        repeat(20_000) {
            if (r.nextInt(40) == 0) n.setCards(r.nextInt(4), r.nextInt(8))
            if (r.nextInt(60) == 0) n.setRoom(r.nextBoolean())
            if (r.nextInt(50) == 0) n.setShelves(r.nextInt(4), List(r.nextInt(5)) { "s${r.nextInt(6)}$it" to r.nextInt(6) })
            if (r.nextInt(50) == 0) n.setRows(r.nextInt(4), List(r.nextInt(4)) { s -> row("r$s", *Array(r.nextInt(6)) { "${"abc"[r.nextInt(3)]}-${r.nextInt(9)}" }) }, r.nextBoolean())
            if (r.nextInt(200) == 0) n.back()
            n.move(Dir.entries[r.nextInt(4)])
            assertTrue(n.focus.index >= 0 && n.card >= 0)
            assertTrue(n.tab in 0..3)
        }
    }

    @Test fun `a button that isn't theirs is stepped over`() {
        val nav = HomeNav(2, 4)
        nav.setCards(0, 3)
        nav.move(Dir.UP); nav.move(Dir.UP); nav.move(Dir.RIGHT); nav.move(Dir.RIGHT)
        assertEquals(Focus(Zone.TOP, 2), nav.focus)
        nav.hideTops(setOf(2))
        assertEquals("gone from under the highlight", Focus(Zone.TOP, 1), nav.focus)
        nav.move(Dir.RIGHT); assertEquals(Focus(Zone.TOP, 3), nav.focus)
        nav.move(Dir.RIGHT); assertEquals(Focus(Zone.TOP, 3), nav.focus)
        nav.setCorner(true); nav.move(Dir.RIGHT); assertEquals(Zone.CORNER, nav.focus.zone)
        nav.move(Dir.LEFT); nav.move(Dir.LEFT); assertEquals(Focus(Zone.TOP, 1), nav.focus)
        nav.hideTops(emptySet()); nav.move(Dir.RIGHT); assertEquals("and back again", Focus(Zone.TOP, 2), nav.focus)
    }

    @Test fun `the rail scrolls only as far as it must`() {
        assertEquals(0, railStart(0, 4, 5))
        assertEquals(1, railStart(0, 5, 5))
        assertEquals(1, railStart(1, 3, 5))
        assertEquals(0, railStart(1, 0, 5))
    }

    @Test fun `the guide is before the first channel, which is where the highlight starts`() {
        fun channels(vararg names: String) = names.map { Card("live:$it", CardKind.CHANNEL, it, LiveCards.SOURCE) }
        val nav = HomeNav(2, 1)
        nav.setRows(0, listOf(Row("carry", "", channels("a"))))
        nav.setRows(1, listOf(Row("only", "", channels("one", "two"))))
        nav.move(Dir.UP); nav.move(Dir.RIGHT); nav.move(Dir.DOWN)
        assertEquals(0, nav.card)
        // It has been moved to the front of a row somebody was already on.
        nav.setRows(1, listOf(Row("only", "", LiveCards.row(channels("one", "two")))))
        assertEquals("the same channel", Focus(Zone.RAIL, 1), nav.focus)
        nav.setRows(1, listOf(Row("only", "", LiveCards.row(channels("two", "one")))))
        assertEquals("still first, whichever that is", 1, nav.card)
        nav.move(Dir.LEFT)
        assertEquals(Focus(Zone.RAIL, 0), nav.focus)
        nav.setRows(1, listOf(Row("only", "", LiveCards.row(channels("three", "one")))))
        assertEquals("on the guide, it stays there", 0, nav.card)
        assertTrue(nav.reset())
        nav.move(Dir.UP); nav.move(Dir.RIGHT); nav.move(Dir.DOWN)
        assertEquals("and starts on the channel again", 1, nav.card)
        assertEquals("nothing but the links before there are channels", LiveCards.links, LiveCards.row(emptyList()))
    }
}
