package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepingTest {
    @Test fun `one that drops is started again before another is tried`() {
        val k = Keeping()
        assertFalse(k.after(Snag.DROPPED)!!.other)
        assertTrue(k.after(Snag.DROPPED)!!.other)
        k.steady()
        assertFalse("after a good spell it's a new problem", k.after(Snag.DROPPED)!!.other)
        k.steady()
        assertTrue("unless there have been a lot of those", k.after(Snag.DROPPED, often = true)!!.other)
    }

    @Test fun `each stream has its turn, twice round, and that's that`() {
        val k = Keeping()
        repeat(6) { assertTrue(k.after(Snag.GONE)!!.other) }
        repeat(2) { assertTrue(k.after(Snag.NONE)!!.afresh) }
        assertNull(k.after(Snag.NONE))
        assertEquals("BBC One isn't playing just now", k.sorry("BBC One", Snag.NONE))
    }

    @Test fun `one that's turned down is asked for again before another is tried`() {
        val k = Keeping()
        val goes = List(2) { k.after(Snag.REFUSED)!! }
        assertTrue(goes.none { it.other } && goes.all { it.ms > 0 } && goes.sumOf { it.ms } < 2_000)
        assertTrue(k.after(Snag.REFUSED)!!.other)
        assertTrue("the next one isn't waited for as well", k.after(Snag.REFUSED)!!.let { it.other && it.ms == 0L })
        k.steady()
        assertFalse(k.after(Snag.REFUSED)!!.other)
        assertEquals("Switched to a backup stream because the provider refused that one", k.switched(Snag.REFUSED))
        assertEquals("", k.switched(Snag.FULL))
    }

    @Test fun `a full account is given ten seconds or so`() {
        val k = Keeping()
        assertEquals(10_000L, List(4) { k.after(Snag.FULL)!!.ms }.sum())
        assertNull(k.after(Snag.FULL))
    }
}
