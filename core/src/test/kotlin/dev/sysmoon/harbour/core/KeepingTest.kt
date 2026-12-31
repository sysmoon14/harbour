package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepingTest {
    private var now = 5_000L
    private val k = Keeping { now }
    /** What happens to one that has [snag] over and over, each go taking [each], until it's given up on: how long that was, and what was said. */
    private fun until(each: Long, vararg snag: Snag): Pair<Long, List<String>> {
        val from = now
        val said = ArrayList<String>()
        var i = 0
        while (true) {
            val next = k.after(snag[i++ % snag.size]) ?: return now - from to said.distinct()
            said += next.say
            now += next.ms + each
            check(i < 10_000) { "It never gives up" }
        }
    }

    @Test fun `one that drops is started again before another is tried`() {
        assertFalse(k.after(Snag.DROPPED)!!.other)
        assertTrue(k.after(Snag.DROPPED)!!.other)
        k.steady()
        assertFalse("after a good spell it's a new problem", k.after(Snag.DROPPED)!!.other)
        k.steady()
        assertTrue("unless there have been a lot of those", k.after(Snag.DROPPED, often = true)!!.other)
    }

    @Test fun `each stream has its turn, twice round, and that's that`() {
        repeat(6) { assertTrue(k.after(Snag.GONE)!!.other) }
        repeat(2) { assertTrue(k.after(Snag.NONE)!!.afresh) }
        assertNull(k.after(Snag.NONE))
        assertEquals("BBC One isn't playing just now", k.sorry("BBC One", Snag.NONE))
    }

    @Test fun `one that's turned down is asked for again before another is tried`() {
        val goes = List(2) { k.after(Snag.REFUSED)!! }
        assertTrue(goes.none { it.other } && goes.all { it.ms > 0 } && goes.sumOf { it.ms } < 2_000)
        assertTrue(k.after(Snag.REFUSED)!!.other)
        assertTrue("the next one isn't waited for as well", k.after(Snag.REFUSED)!!.let { it.other && it.ms == 0L })
        k.steady()
        assertFalse(k.after(Snag.REFUSED)!!.other)
        assertEquals("Switched to a backup stream because the provider refused that one", k.switched(Snag.REFUSED))
        assertEquals("", k.switched(Snag.FULL))
    }

    @Test fun `without the VPN the same stream is waited for, and then it says why`() {
        for ((snag, saying, sorry) in listOf(Triple(Snag.SHUT, "The VPN isn\u2019t connected. Trying again\u2026", "Live TV has stopped, as the VPN isn\u2019t connected"), Triple(Snag.AWAY, "Can\u2019t get through to Harbour channels. Trying again\u2026", "Live TV can\u2019t get through to Harbour channels"))) {
            val k = Keeping { now }
            val goes = generateSequence { k.after(snag)?.also { now += it.ms } }.toList()
            assertTrue("The internet can be gone for minutes", goes.sumOf { it.ms } in 600_000L..610_000L)
            assertEquals("to begin with it's asked often", 30_000L, goes.take(15).sumOf { it.ms })
            assertTrue("and Home Assistant needn't hear of each", k.weary)
            assertTrue("it isn't the stream's fault", goes.none { it.other || it.afresh })
            assertEquals(saying, goes.map { it.say }.distinct().single())
            assertEquals(sorry, k.sorry("BBC One", snag))
            k.steady()
            assertNotNull("It came back, so this is another time", k.after(snag))
        }
    }

    @Test fun `a full account is given ten seconds or so`() {
        assertEquals(10_000L, List(4) { k.after(Snag.FULL)!!.ms }.sum())
        assertNull(k.after(Snag.FULL))
    }

    @Test fun `one that was on is waited for when the connection goes, starting with the stream it was`() {
        assertFalse(k.lately)
        assertEquals(Keeping.Next(300, "It stopped. Starting it again\u2026"), k.after(Snag.DROPPED))
        assertTrue(k.lately)
        repeat(2) { assertEquals("the same one", Keeping.Next(1_500, Keeping.LOST), k.after(Snag.UNREACHED)) }
        assertEquals("then the others", Keeping.Next(0, Keeping.LOST, other = true), k.after(Snag.UNREACHED))
        assertEquals(Keeping.Next(1_500, Keeping.LOST, afresh = true), k.after(Snag.NONE))
        assertFalse(k.weary)
        val (took, said) = until(0, Snag.UNREACHED, Snag.UNREACHED, Snag.NONE)
        assertTrue("$took ms", took in 55_000..70_000)
        assertEquals("it says the same thing all that time", listOf(Keeping.LOST), said)
        assertTrue(k.weary); assertFalse(k.lately)
        assertEquals("Can\u2019t reach your TV provider just now", k.sorry("BBC One", Snag.NONE))
    }

    @Test fun `it asks less and less often, though never less than every five seconds`() {
        k.after(Snag.DROPPED)
        val waits = ArrayList<Long>()
        while (true) { k.after(Snag.UNREACHED); waits += (k.after(Snag.NONE) ?: break).ms; now += waits.last() }
        assertEquals(waits.sorted(), waits); assertEquals(1_500L, waits.first()); assertEquals(5_000L, waits.last())
    }

    @Test fun `whatever else goes wrong while a provider gets going again, one that was on has its minute`() {
        for (snags in listOf(arrayOf(Snag.FULL), arrayOf(Snag.LATE, Snag.NONE), arrayOf(Snag.GONE, Snag.GONE, Snag.NONE), arrayOf(Snag.REFUSED, Snag.NONE))) {
            k.steady(); k.after(Snag.DROPPED)
            val (took, _) = until(100, *snags)
            assertTrue("${snags.toList()}: $took ms", took in 55_000..70_000)
        }
        assertEquals("BBC One isn't playing just now", k.sorry("BBC One", Snag.NONE))
        assertEquals("Your TV account is in use elsewhere", k.sorry("BBC One", Snag.FULL))
    }

    @Test fun `back and gone again, it has another minute, but not one after another for ever`() {
        k.after(Snag.DROPPED); now += 50_000; assertTrue(k.lately)
        k.after(Snag.DROPPED); now += 50_000; assertTrue("it was back in between", k.lately)
        repeat(20) { assertNotNull(k.after(Snag.DROPPED)); now += 20_000 }
        assertFalse(k.lately)
        k.steady(); k.after(Snag.DROPPED); assertTrue("it has played for a while since", k.lately)
    }

    @Test fun `with nothing answering from the start it's given a quarter of a minute, as a TV that has just woken may need`() {
        assertEquals(Keeping.Next(0, "Trying another stream\u2026", other = true), k.after(Snag.UNREACHED))
        assertFalse(k.lately)
        val (took, said) = until(0, Snag.UNREACHED, Snag.NONE)
        assertTrue("$took ms", took in 13_000..20_000)
        assertEquals(listOf("Trying another stream\u2026", "No answer. Trying again\u2026"), said)
        assertEquals("Can\u2019t reach your TV provider just now", k.sorry("BBC One", Snag.NONE))
        assertEquals("Switched to a backup stream because that one didn\u2019t answer", k.switched(Snag.UNREACHED))
    }

    @Test fun `asked before live TV is ready, it waits for that, a second at a time`() {
        repeat(60) { assertEquals(Keeping.Next(1_000, "One moment\u2026"), k.after(Snag.SILENT)) }
        assertNull(k.after(Snag.SILENT))
    }
}
