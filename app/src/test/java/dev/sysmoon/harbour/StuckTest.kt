package dev.sysmoon.harbour

import dev.sysmoon.harbour.bg.Stuck
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StuckTest {
    private val it = Stuck(6_000)

    @Test fun `a picture that has frozen while the sound goes on`() {
        assertFalse(it.at(0, 10)); assertFalse(it.at(2_000, 60)); assertFalse(it.at(5_000, 60)); assertFalse(it.at(7_900, 60)); assertTrue(it.at(8_000, 60))
        assertFalse("only the once", it.at(8_500, 60))
    }

    @Test fun `one that's only slow, or has gone back, isn't`() {
        for (i in 0..20) assertFalse(it.at(i * 5_000L, i))
        assertFalse(it.at(200_000, 21)); assertFalse("it's somewhere else", it.at(100, 21)); assertFalse(it.at(6_000, 21)); assertTrue(it.at(6_100, 21))
        it.at(7_000, 22); it.reset(); assertFalse("it was held", it.at(60_000, 22))
    }
}
