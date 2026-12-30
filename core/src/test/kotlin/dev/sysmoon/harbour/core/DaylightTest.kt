package dev.sysmoon.harbour.core

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DaylightTest {
    private fun at(month: Int, day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, ZoneId.of("Europe/London"))

    @Test fun shortestAndLongestDays() {
        assertEquals("London has 7 h 50 min in December", 7.8, 2 * Daylight.half(355), .2)
        assertEquals("and 16 h 38 min in June", 16.6, 2 * Daylight.half(172), .2)
    }

    @Test fun darkWhenItIs() {
        assertFalse(Daylight.over(at(12, 30, 15)))
        assertTrue(Daylight.over(at(12, 30, 16, 30)))
        assertTrue(Daylight.over(at(12, 30, 7)))
        assertFalse(Daylight.over(at(12, 30, 9)))
        assertFalse("light until gone nine in June, with the clocks on", Daylight.over(at(6, 21, 21)))
        assertTrue(Daylight.over(at(6, 21, 22)))
        assertFalse(Daylight.over(at(6, 21, 5)))
        assertTrue(Daylight.over(at(6, 21, 0)))
    }
}
