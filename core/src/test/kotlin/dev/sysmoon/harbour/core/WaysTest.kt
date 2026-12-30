package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** The home screen's other layouts, as far as the arrows are concerned. */
class WaysTest {
    private val door = LiveCards.GUIDE
    private fun row(id: String, count: Int, doors: Boolean = false) = Row(id, id, List(count) { i -> Card(if (doors && i == 0) door else "$id$i", CardKind.TITLE, "$id$i", "") })
    private fun nav(way: Way, room: Boolean = true) = HomeNav(6, 4).also {
        it.way = way
        it.setRows(0, listOf(row("a", 5), row("b", 3), row("c", 1)))
        it.setRows(1, listOf(row("live", 6, doors = true)))
        it.setRows(2, listOf(row("films", 4), row("shows", 4)))
        it.setRoom(room)
    }
    private fun HomeNav.go(vararg d: Dir) = d.forEach { move(it) }
    private fun HomeNav.at(zone: Zone, index: Int, why: String = "") = assertEquals(why, Focus(zone, index), focus)
    private val up = Dir.UP; private val down = Dir.DOWN; private val left = Dir.LEFT; private val right = Dir.RIGHT

    @Test fun `along the top, the buttons and the tabs are one row`() {
        val n = nav(Way.BAR)
        n.at(Zone.RAIL, 0)
        n.go(up); n.at(Zone.TABS, 0)
        n.go(left); n.at(Zone.TOP, 4, "the room is the nearest")
        n.go(right); n.at(Zone.TABS, 0)
        n.go(right, right); n.at(Zone.TABS, 2); assertEquals(2, n.tab)
        n.go(up); n.at(Zone.TOP, 0, "a short way to who's watching"); assertEquals("and it's still the same tab", 2, n.tab)
        n.go(down); n.at(Zone.RAIL, 0); assertEquals(2, n.tab)
        n.go(down); assertEquals(1, n.shelf)
        n.go(down); n.at(Zone.ROOM, 0)
        n.go(up); n.at(Zone.RAIL, 0); assertEquals(1, n.shelf)
    }

    @Test fun `along the top, a channel in the corner is past the tabs`() {
        val n = nav(Way.BAR)
        n.setCorner(true)
        n.go(up); repeat(5) { n.go(right) }; n.at(Zone.TABS, 5)
        n.go(right); n.at(Zone.CORNER, 0)
        n.go(left); n.at(Zone.TABS, 5)
        n.go(up, up); n.at(Zone.CORNER, 0)
        n.setCorner(false); assertTrue(n.focus.zone != Zone.CORNER)
    }

    @Test fun `down the side, everything is one list`() {
        val n = nav(Way.SIDE)
        n.go(right, left, left); n.at(Zone.TABS, 0)
        n.go(up); n.at(Zone.TOP, 1)
        n.go(up); n.at(Zone.TOP, 0); assertFalse(n.move(up)); assertFalse(n.move(left))
        repeat(4) { n.go(down) }; n.at(Zone.TABS, 2); assertEquals(2, n.tab)
        n.go(right); n.at(Zone.RAIL, 0)
        n.go(left); repeat(4) { n.go(down) }; n.at(Zone.TOP, 4, "the room")
        n.go(right); n.at(Zone.ROOM, 0)
        n.leaveRoom(); n.at(Zone.TOP, 4)
        n.go(down); n.at(Zone.TOP, 2); n.go(down); n.at(Zone.TOP, 3); assertFalse(n.move(down))
        n.hideTabs(setOf(1, 3, 4, 5)); n.hideTops(setOf(2)); n.setRoom(false)
        assertEquals(listOf(Focus(Zone.TOP, 0), Focus(Zone.TOP, 1), Focus(Zone.TABS, 0), Focus(Zone.TABS, 2), Focus(Zone.TOP, 3)), n.aside)
    }

    @Test fun `down the side, a list of cards starts past its door`() {
        val n = nav(Way.SIDE)
        n.go(left, down, right); n.at(Zone.RAIL, 1)
        n.go(left); n.at(Zone.RAIL, 0); n.go(left); n.at(Zone.TABS, 1)
        n.setCorner(true); n.go(right, up); n.at(Zone.CORNER, 0); n.go(down); assertEquals(Zone.RAIL, n.focus.zone)
    }

    @Test fun `down the side, a row on its own can be folded into lines`() {
        val n = nav(Way.SIDE)
        n.setRows(5, listOf(row("a", 10)))
        n.fold(5, 4)
        n.go(Dir.LEFT); repeat(5) { n.go(Dir.DOWN) }; n.at(Zone.TABS, 5)
        n.go(Dir.RIGHT); n.at(Zone.RAIL, 0)
        n.go(Dir.RIGHT, Dir.RIGHT, Dir.RIGHT); n.at(Zone.RAIL, 3)
        n.go(Dir.DOWN); n.at(Zone.RAIL, 7)
        n.go(Dir.DOWN); n.at(Zone.RAIL, 9, "a shorter line takes its last")
        n.go(Dir.DOWN); n.at(Zone.RAIL, 9)
        n.go(Dir.LEFT); n.at(Zone.RAIL, 8)
        n.go(Dir.LEFT); n.at(Zone.TABS, 5, "the start of any line is beside the tabs")
        n.go(Dir.RIGHT); n.at(Zone.RAIL, 8)
        n.go(Dir.UP, Dir.UP, Dir.UP); n.at(Zone.RAIL, 0)
        n.fold(5, 0); n.go(Dir.DOWN); n.at(Zone.RAIL, 0, "one line again")
    }

    @Test fun `on the board, the first card has a tile of its own`() {
        val n = nav(Way.BOARD); n.setNow(4)
        assertTrue(n.hero)
        n.go(down); n.at(Zone.RAIL, 1); assertFalse(n.hero)
        assertFalse("the first one isn't here as well", n.move(left))
        n.go(right); n.at(Zone.RAIL, 2)
        n.go(up); assertTrue(n.hero)
        n.go(down); n.at(Zone.RAIL, 2, "back where it was")
        n.go(down); assertEquals(1, n.shelf)
        n.go(down); assertEquals(2, n.shelf)
        n.go(down); n.at(Zone.TABS, 0)
        n.go(up); assertEquals(2, n.shelf)
        n.go(up, up); assertEquals(0, n.shelf); assertFalse(n.hero)
    }

    @Test fun `on the board, what's on now and the room are beside it`() {
        val n = nav(Way.BOARD); n.setNow(4)
        n.go(right); n.at(Zone.NOW, 0)
        n.go(down, down, down); n.at(Zone.NOW, 3)
        n.go(down); n.at(Zone.DEN, 0)
        n.go(left); assertEquals(Zone.RAIL, n.focus.zone); assertFalse(n.hero)
        repeat(4) { n.go(right) }; n.at(Zone.DEN, 0, "past the last card")
        assertTrue(n.toRoom()); n.leaveRoom(); n.at(Zone.DEN, 0)
        n.go(up); n.at(Zone.NOW, 3); n.go(left); assertTrue(n.hero)
        n.setCorner(true); n.go(right); n.at(Zone.CORNER, 0); n.go(down); n.at(Zone.NOW, 0); n.go(up); n.at(Zone.CORNER, 0)
    }

    @Test fun `on the board, only the first tab has those`() {
        val n = nav(Way.BOARD); n.setNow(4)
        n.go(down, down, down, down, right); n.at(Zone.TABS, 1)
        n.go(up); n.at(Zone.RAIL, 2); n.go(left); n.at(Zone.RAIL, 0, "past the one that's large")
        n.go(up); assertTrue(n.hero); n.go(right); n.at(Zone.RAIL, 0, "nothing's beside it, so it goes on along the row")
        n.go(down, right, right); n.at(Zone.TABS, 3); n.go(up); n.at(Zone.TOP, 0, "an empty tab")
    }

    /** Whatever is pressed, the highlight is somewhere there is, and home is always one or two presses of Back away. */
    @Test fun `nobody is ever stuck`() {
        val r = Random(5)
        for (way in Way.entries) for (room in listOf(false, true)) repeat(40) {
            val n = nav(way, room)
            val been = HashSet<Pair<Int, Focus>>()
            repeat(400) {
                when (r.nextInt(40)) {
                    0 -> n.setCorner(r.nextBoolean())
                    1 -> n.setNow(r.nextInt(5))
                    2 -> n.setRows(0, List(r.nextInt(3)) { row("abc"[it].toString(), 1 + r.nextInt(6)) })
                    3 -> n.hideTabs(List(r.nextInt(3)) { 1 + r.nextInt(5) }.toSet())
                    4 -> n.hideTops(List(r.nextInt(2)) { 1 + r.nextInt(3) }.toSet())
                    5 -> if (n.focus.zone == Zone.ROOM) n.leaveRoom()
                    else -> n.move(Dir.entries[r.nextInt(4)])
                }
                been += n.tab to n.focus
                if (n.focus.zone == Zone.RAIL) assertEquals(n.card, n.focus.index)
                if (n.focus.zone == Zone.TABS) assertEquals(n.tab, n.focus.index)
                if (n.focus.zone == Zone.ROOM || n.focus.zone == Zone.DEN) assertTrue(room)
                if (way != Way.BOARD) assertTrue(n.focus.zone < Zone.NOW)
            }
            assertTrue("a list is slow to wander along, but $way went to only ${been.size} places", been.size > 5)
            n.back(); n.back(); assertEquals(0, n.tab); assertFalse(n.back())
        }
    }

    @Test fun `every place can be got to with the arrows`() {
        for (way in Way.entries) {
            val seen = HashSet<Triple<Int, Int, Focus>>()
            val r = Random(9)
            val n = nav(way); n.setNow(4); n.setCorner(true)
            repeat(60_000) { n.move(Dir.entries[r.nextInt(4)]); if (n.focus.zone == Zone.ROOM) n.leaveRoom(); seen += Triple(n.tab, n.shelf, n.focus) }
            val places = seen.map { it.third }.toSet()
            for (i in 0..4) assertTrue("$way button $i", Focus(Zone.TOP, i) in places)
            for (i in 0..5) assertTrue("$way tab $i", Focus(Zone.TABS, i) in places)
            assertTrue("$way corner", Focus(Zone.CORNER, 0) in places)
            for ((shelf, count) in listOf(5, 3, 1).withIndex()) for (i in 0 until count) assertTrue("$way card $i of row $shelf", Triple(0, shelf, Focus(Zone.RAIL, i)) in seen)
            for (i in 0..5) assertTrue("$way channel $i", Triple(1, 0, Focus(Zone.RAIL, i)) in seen)
            if (way == Way.BOARD) { for (i in 0..3) assertTrue(Focus(Zone.NOW, i) in places); assertTrue(Focus(Zone.DEN, 0) in places) }
        }
    }

    @Test fun `changing the skin leaves the highlight on something`() {
        val n = nav(Way.BOARD); n.setNow(4); n.go(right); n.at(Zone.NOW, 0)
        n.way = Way.BAR; n.at(Zone.TABS, 0)
        n.go(down, right); n.way = Way.SIDE; n.at(Zone.RAIL, 1)
        n.way = Way.STACK; n.at(Zone.RAIL, 1)
    }
}
