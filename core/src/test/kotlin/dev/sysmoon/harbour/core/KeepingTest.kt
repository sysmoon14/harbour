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
    }

    @Test fun `each stream has its turn, twice round, and that's that`() {
        val k = Keeping()
        repeat(6) { assertTrue(k.after(Snag.GONE)!!.other) }
        repeat(2) { assertTrue(k.after(Snag.NONE)!!.afresh) }
        assertNull(k.after(Snag.NONE))
        assertEquals("BBC One isn't playing just now", k.sorry("BBC One", Snag.NONE))
    }

    @Test fun `a full account is given ten seconds or so`() {
        val k = Keeping()
        assertEquals(10_000L, List(4) { k.after(Snag.FULL)!!.ms }.sum())
        assertNull(k.after(Snag.FULL))
    }
}
