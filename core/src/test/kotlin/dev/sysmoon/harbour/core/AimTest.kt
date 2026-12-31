package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class AimTest {
    private val part = .375f
    /** A plain wall, with somebody standing in front of it from [l] to [r]. */
    private fun wall(vararg people: IntRange, colour: Int = 0xFF223344.toInt()) = Random(3).let { any ->
        IntArray(Aim.W * Aim.H) { i -> if (i / Aim.W > 6 && people.any { i % Aim.W in it }) (90 + any.nextInt(120)).let { 0xFF000000.toInt() or (it shl 16) or (it * 7 / 10 shl 8) or it / 2 } else colour }
    }

    @Test fun `whoever is in it is in the slice`() {
        for (at in listOf(2..11, 20..30, 48..60)) {
            val middle = Aim.of(wall(at), part) * Aim.W
            assertTrue("$at is out of ${middle - 12}..${middle + 12}", middle - 12 <= at.first && middle + 12 >= at.last)
        }
    }

    @Test fun `with nothing to go by it's the middle`() = assertEquals(.5f, Aim.of(IntArray(Aim.W * Aim.H) { 0xFF336699.toInt() }, part), .02f)

    @Test fun `it takes one of two people whole and not half of each`() {
        val middle = Aim.of(wall(8..20, 38..52), part) * Aim.W
        val l = middle - 12; val r = middle + 12
        assertTrue("$l..$r", l <= 8 && r >= 20 && r <= 39 || l <= 38 && r >= 52 && l >= 20)
    }

    @Test fun `the slice is always inside the picture`() {
        val any = Random(8)
        repeat(50) { val m = Aim.of(IntArray(Aim.W * Aim.H) { any.nextInt() }, part); assertTrue("$m", m >= part / 2 && m <= 1 - part / 2) }
        assertEquals(.5f, Aim.of(wall(0..5), 1f), .001f)
    }
}
