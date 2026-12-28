package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SeatsTest {
    @Test fun `everyone has a seat of their own`() {
        val s = Seats()
        assertEquals(listOf(0, 1, 2, 3), listOf("a", "b", "c", "d").map(s::take))
    }

    @Test fun `two of the same controller are still two players`() {
        val s = Seats()
        assertEquals(0, s.take("xbox"))
        assertEquals(1, s.take("xbox"))
    }

    @Test fun `a fresh controller takes over from a flat one`() {
        val s = Seats()
        s.take("a"); s.take("b")
        s.leave(0)
        assertEquals(0, s.take("c"))
    }

    @Test fun `two that drop out together come back as who they were`() {
        val s = Seats()
        s.take("a"); s.take("b")
        s.leave(0); s.leave(1)
        assertEquals(1, s.take("b"))
        assertEquals(0, s.take("a"))
    }

    @Test fun `starting again keeps the players`() {
        val s = Seats()
        s.take("a"); s.take("b"); s.take("c")
        s.clear()
        assertEquals(listOf(2, 0, 1), listOf("c", "a", "b").map(s::take))
    }

    @Test fun `there are only so many`() {
        val s = Seats(2)
        s.take("a"); s.take("b")
        assertEquals(-1, s.take("c"))
        s.leave(5)
    }
}
