package dev.sysmoon.harbour.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupplyTest {
    private var now = 0L
    private val s = Supply { now }
    private fun after(seconds: Int) { now += seconds * 1_000L }

    @Test fun `4K has two goes in three minutes`() {
        assertFalse(s.ranDry(2160))
        after(170); assertTrue(s.ranDry(2160))
    }

    @Test fun `now and then is nothing`() = repeat(10) { assertFalse(s.ranDry(2160)); after(200) }

    @Test fun `4K that hasn't come back in a good while won't`() {
        assertFalse(s.ranDry(2160))
        after(7); assertTrue(s.ranDry(2160, still = true))
    }

    @Test fun `anything less gets longer, as there's less to gain`() {
        assertFalse(s.ranDry(1080))
        after(7); assertFalse(s.ranDry(1080, still = true))
        after(20); assertFalse(s.ranDry(1080))
        after(20); assertTrue(s.ranDry(1080))
    }

    @Test fun `another stream starts with nothing against it`() {
        s.ranDry(2160); s.afresh()
        assertFalse(s.ranDry(2160))
    }
}
