package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class SearchTest {
    @Test fun `what's said is as if it had been typed`() {
        assertEquals("home alone", Heard.plain(" Home Alone. ")); assertEquals("who's afraid", Heard.plain("Who's afraid?")); assertEquals(Finding.MOST, Heard.plain("la ".repeat(60)).length)
        assertEquals(listOf(Heard.NOTHING, Heard.NOTHING, Heard.REFUSED, Heard.BROKEN), listOf(6, 7, 9, 5).map(Heard::why))
        assertEquals("the network", Heard.why(1), Heard.why(2)); assertEquals("The microphone isn't working", Heard.why(3))
    }

    private fun Finder.go(vararg d: Dir) = d.forEach { move(it) }

    @Test fun `right off the letters goes to the results, and left comes back to the same letter`() {
        val f = Finder(Finding.keys, 6, 3)
        assertTrue(f.typing); f.go(Dir.DOWN, Dir.RIGHT)
        assertEquals("h", f.keys[f.key])
        repeat(4) { f.move(Dir.RIGHT) }
        assertFalse("nothing there to go to yet", f.move(Dir.RIGHT))
        f.results(8)
        assertTrue(f.move(Dir.RIGHT)); assertFalse(f.typing); assertEquals(0, f.at)
        f.go(Dir.RIGHT, Dir.DOWN, Dir.DOWN); assertEquals(7, f.at)
        f.go(Dir.LEFT, Dir.LEFT); assertTrue(f.typing); assertEquals("l", f.keys[f.key])
        f.go(Dir.RIGHT); f.results(0); assertTrue("no results, so back to the letters", f.typing)
    }

    @Test fun `the wide keys sit under the letters above them`() {
        val f = Finder(Finding.keys + Finding.SPEAK, 6, 3, Finding.WIDE)
        repeat(6) { f.move(Dir.DOWN) }
        assertEquals(Finding.SPACE, f.keys[f.key])
        f.go(Dir.RIGHT); assertEquals(Finding.BACK, f.keys[f.key])
        f.go(Dir.UP); assertEquals("6", f.keys[f.key]); f.go(Dir.RIGHT, Dir.DOWN); assertEquals(Finding.BACK, f.keys[f.key])
        f.go(Dir.RIGHT, Dir.DOWN); assertEquals(Finding.SPEAK, f.keys[f.key]); assertFalse(f.move(Dir.DOWN))
        f.results(3); assertTrue(f.move(Dir.RIGHT)); assertFalse(f.typing)
    }

    @Test fun `a row that's still to come has its place, and nothing moves when it's here`() {
        val f = Finder(Finding.keys, 6, 3)
        // Music, films, playlists, and what's on TV, with only the films and the TV here yet.
        f.results(0, 4, 0, 2, across = intArrayOf(5, 3, 5, 3), least = intArrayOf(1, 0, 1, 0))
        assertEquals(listOf(0, 1, 3, 4), (0..3).map(f::line)); assertEquals(5, f.rows)
        repeat(6) { f.move(Dir.RIGHT) }; assertFalse(f.typing); assertEquals("the first film, under where the music will be", 1, f.row)
        assertFalse("there's nothing above to go to", f.move(Dir.UP))
        f.go(Dir.DOWN); assertEquals(3, f.at); assertEquals(2, f.row)
        f.go(Dir.DOWN); assertEquals("past the playlists", 4, f.at); assertEquals(4, f.row); f.go(Dir.UP); assertEquals(3, f.at)
        // It's all here now.
        f.results(5, 4, 5, 2, to = 8, across = intArrayOf(5, 3, 5, 3), least = intArrayOf(1, 0, 1, 0))
        assertEquals(listOf(0, 1, 3, 4), (0..3).map(f::line)); assertEquals(5, f.rows); assertEquals(2, f.row)
        f.go(Dir.DOWN); assertEquals(3, f.row); f.go(Dir.UP, Dir.UP, Dir.UP); assertEquals(0, f.row)
        // With nothing anywhere the highlight has nowhere to go.
        f.letters(); f.results(0, 0, across = intArrayOf(5, 5), least = intArrayOf(1, 1)); assertEquals(0, f.row); assertEquals(2, f.rows); assertTrue(f.typing)
    }

    @Test fun `along a row there's no end but its own, and each is gone back to where it was left`() {
        val f = Finder(Finding.keys, 6, 3, along = true)
        f.results(30, 2, 12); assertEquals(3, f.rows)
        repeat(6) { f.move(Dir.RIGHT) }; repeat(20) { assertTrue(f.move(Dir.RIGHT)) }; assertEquals(20, f.at); assertEquals(0, f.row); assertEquals(20, f.kept(0))
        f.go(Dir.DOWN); assertEquals("the first of the next", 30, f.at); f.go(Dir.RIGHT); assertFalse("which ends", f.move(Dir.RIGHT)); assertEquals(31, f.at)
        f.go(Dir.DOWN, Dir.RIGHT, Dir.RIGHT, Dir.RIGHT); assertEquals(35, f.at); assertFalse(f.move(Dir.DOWN)); assertEquals(3, f.kept(2))
        f.go(Dir.UP); assertEquals(31, f.at); f.go(Dir.UP); assertEquals(20, f.at); f.go(Dir.DOWN, Dir.DOWN); assertEquals(35, f.at)
        // More of the first. They're where they were, in all of them.
        f.results(60, 2, 12, to = 65, kept = intArrayOf(f.kept(0), f.kept(1), f.kept(2))); assertEquals(listOf(20, 1, 3), (0..2).map(f::kept)); f.go(Dir.UP, Dir.UP); assertEquals(20, f.at)
        // And one that's shorter now hasn't got that place any more.
        f.results(5, 2, 12, kept = intArrayOf(20, 1, 3)); assertEquals(listOf(0, 1, 3), (0..2).map(f::kept)); assertEquals(0, f.at)
        // Left from the first of any is back to the letters, and right from them is to where it was left.
        f.go(Dir.DOWN, Dir.LEFT); assertFalse(f.typing); f.go(Dir.LEFT); assertTrue(f.typing)
        f.results(); assertEquals(0, f.rows); assertEquals(0, f.row); assertFalse("no rows at all", f.move(Dir.RIGHT) && !f.typing)
    }

    @Test fun `what somebody has looked for lately`() {
        fun after(vararg said: String) = said.fold(emptyList<String>()) { l, s -> Recent.add(l, s) }
        assertEquals("the latest first, and each only once", listOf("dune", "low tide"), after("dune", "low tide", " dune "))
        assertEquals("one letter is nothing", emptyList<String>(), after("d", " ")); assertEquals("only on the way to it", listOf("dune part two"), after("dune", "dune part two")); assertEquals(listOf("dune", "dune part two"), after("dune part two", "dune"))
        assertEquals(Recent.MOST, after(*Array(30) { "$it$it${it}x" }).size)
        val odd = listOf("say \"what\"", "caf\u00e9"); assertEquals(odd, Recent.read(Recent.json(odd))); assertEquals(emptyList<String>(), Recent.read(null)); assertEquals(emptyList<String>(), Recent.read("rubbish"))
        val c = Recent.cards(listOf("dune")).single(); assertEquals("dune", c.title); assertEquals("dune", c.target); assertEquals("[OK] Search   Hold [OK] Remove", c.does)
    }

    @Test fun `without letters it is a plain grid`() {
        val f = Finder(emptyList(), 1, 5).apply { results(12) }
        assertFalse(f.typing); assertFalse(f.move(Dir.LEFT))
        f.go(Dir.RIGHT, Dir.RIGHT, Dir.RIGHT, Dir.DOWN, Dir.DOWN); assertEquals(11, f.at)
        assertFalse(f.move(Dir.DOWN)); f.go(Dir.UP); assertEquals(6, f.at)
    }

    @Test fun `mashing never leaves the grid`() {
        val r = Random(3); val f = Finder(Finding.keys + Finding.SPEAK, 6, 3, Finding.WIDE)
        repeat(20_000) {
            if (r.nextInt(30) == 0) f.results(r.nextInt(12), r.nextInt(8), r.nextInt(8), to = if (r.nextBoolean()) f.at else 0, least = IntArray(3) { r.nextInt(2) })
            f.move(Dir.entries[r.nextInt(4)])
            assertTrue(f.key in f.keys.indices); assertTrue(f.typing || f.at < f.count)
        }
    }

    @Test fun `typing`() {
        var t = ""
        for (k in listOf(Finding.SPACE, "b", "l", Finding.SPACE, Finding.SPACE, "u", Finding.BACK, "x")) t = Finding.typed(t, k)
        assertEquals("bl x", t); assertEquals("", Finding.typed(t, Finding.CLEAR))
    }

    @Test fun `what's called that, and what Silo found some other way`() {
        for ((title, text) in listOf("Paddington" to "padd", "The Third Bell" to "third b", "Am\u00e9lie" to "amelie", "Spider-Man: Homecoming" to "homecoming")) assertTrue(title, Finding.named(title, text))
        for ((title, text) in listOf("Thanksgiving" to "hanks", "Forrest Gump" to "tom hanks", "The Third Bell" to "bell third")) assertFalse(title, Finding.named(title, text))
    }

    @Test fun `channels and apps match on the start of a word`() {
        val cards = listOf("BBC One", "BBC Two", "ITV1", "Caf\u00e9", "E4", "YouTube").map { Card(it, CardKind.CHANNEL, it, LiveCards.SOURCE) }
        fun find(q: String) = Finding.here(q, cards).map { it.title }
        assertEquals(listOf("BBC One", "BBC Two"), find("bb")); assertEquals(listOf("BBC One"), find("bbco"))
        assertEquals(listOf("BBC Two"), find("tw")); assertEquals(listOf("Caf\u00e9"), find("cafe")); assertEquals(listOf("E4"), find("e4"))
        assertEquals(emptyList<String>(), find("b")); assertEquals(emptyList<String>(), find("tube"))
        // One of your channels that is popular too is on two rows, and still one channel. A match on it is worth finding by name.
        val match = cards[0].copy(title = "Leeds v Everton")
        assertEquals(listOf("BBC One", "BBC Two"), Finding.here("bbc", cards + cards[0] + match).map { it.title })
        assertEquals(listOf("BBC One"), Finding.here("everton", cards + match).map { it.id })
    }
}
