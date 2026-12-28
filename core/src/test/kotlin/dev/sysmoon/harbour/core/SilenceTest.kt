package dev.sysmoon.harbour.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class SilenceTest {
    private fun file(name: String) = javaClass.getResourceAsStream("/sound/$name")!!.use { it.readBytes() }
    private fun word(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 8) or (b[at + 1].toInt() and 255)

    /** As the player has them: sixteen units at a time. */
    private val film = file("atmos.thd").let { b ->
        val all = ArrayList<ByteArray>()
        var from = 0; var at = 0; var n = 0
        while (at < b.size) { at += (word(b, at) and 0xFFF) * 2; if (++n % 16 == 0) { all += b.copyOfRange(from, at); from = at } }
        all
    }
    private fun units(b: ByteArray): List<ByteArray> { val all = ArrayList<ByteArray>(); var at = 0; while (at < b.size) { val n = (word(b, at) and 0xFFF) * 2; all += b.copyOfRange(at, at + n); at += n }; return all }
    private fun ByteArray.said() = MessageDigest.getInstance("SHA-256").digest(this).take(8).joinToString("") { "%02x".format(it) }

    @Test fun `it can be begun only from a piece that says everything`() {
        assertEquals(10, film.size)
        assertEquals(listOf(0, 8), film.indices.filter { TrueHdSilence.starts(film[it]) })
        assertNull(TrueHdSilence.before(film.drop(1))); assertNull(TrueHdSilence.before(emptyList()))
        assertNotNull(TrueHdSilence.before(film)); assertNotNull(TrueHdSilence.before(film.drop(8)))
    }

    /** How many of these say where things are, and which. A silent one is the same length as the next otherwise. */
    private fun telling(all: List<ByteArray>): List<Int> { val plain = all.filter { !TrueHdSilence.starts(it) }.minOf { it.size }; val whole = all.filter { TrueHdSilence.starts(it) }.minOf { it.size }; return all.indices.filter { all[it].size > if (TrueHdSilence.starts(all[it])) whole else plain } }

    @Test fun `it waits for the film to say where things are`() {
        // This one does after 38 units, which is in the third piece, and after its 153rd.
        assertTrue(TrueHdSilence.enough(film)); assertTrue(TrueHdSilence.enough(film.take(1)))
        assertFalse(TrueHdSilence.enough(film.subList(8, 9))); assertTrue(TrueHdSilence.enough(film.subList(8, 10)))
        assertFalse(TrueHdSilence.enough(emptyList()))
        // It never would, so there's no use waiting.
        val still = film[8].copyOf().also { it[14] = 0 }
        assertTrue(TrueHdSilence.enough(listOf(still)))
        assertTrue("or it's had long enough", TrueHdSilence.enough(List(8) { film[8] }))
    }

    @Test fun `silence counts down to the film by its own clock`() {
        val s = TrueHdSilence.before(film.drop(8))!!
        assertEquals(640, s.samples); assertEquals(48_000, s.rate)
        val all = (225 downTo 1).flatMap { units(s.piece(it)) }
        assertEquals(225 * 16, all.size)
        val at = word(film[8], 2)
        all.forEachIndexed { i, u -> assertEquals(at - (all.size - i) * 40 and 0xFFFF, word(u, 2)) }
        // Each can be begun from, and is about as large as the film is, which it would be odd for the sound to change from.
        for (i in all.indices step 16) assertTrue(TrueHdSilence.starts(all[i]))
        val size = all.sumOf { it.size } / all.size; val films = film[8].size / 16
        assertTrue("$size, $films", size in films * 6 / 10..films * 14 / 10)
        // Every unit's check comes out, over its own first four bytes and where its layers end.
        for (u in all) { val from = if (TrueHdSilence.starts(u)) 36 else 4; var p = 0; for (i in (0..3) + (from until from + if (from > 4) 16 else 8)) p = p xor u[i].toInt(); assertEquals(15, p shr 4 xor p and 15) }
        assertArrayEquals("it says the same of itself", film[8].copyOfRange(4, 36), all[0].copyOfRange(4, 36))
        // And where things are, as often as a film says, and in step with it: this one's next is 25 units after it begins.
        val told = telling(all).map { it - all.size }
        assertTrue("$told", told.zipWithNext { a, b -> b - a }.all { it in 38..39 } && 25 - told.last() in 38..39)
    }

    @Test fun `the film's first piece says nothing came before it, and is otherwise the same`() {
        val s = TrueHdSilence.before(film.drop(8))!!
        val j = s.joined(film[8])
        assertEquals(film[8].size, j.size)
        val differ = j.indices.filter { j[it] != film[8][it] }
        assertTrue("$differ", differ.isNotEmpty() && differ.size <= 24 && differ.all { it < units(film[8])[0].size })
        assertNotNull("and it can still be read", TrueHdSilence.before(listOf(j)))
        assertArrayEquals("twice is no different", j, s.joined(j))
    }

    @Test fun `it can be begun partway through a piece, too`() {
        assertEquals(listOf(0), TrueHdSilence.begins(film[8])); assertEquals(emptyList<Int>(), TrueHdSilence.begins(film[1])); assertEquals(emptyList<Int>(), TrueHdSilence.begins(ByteArray(9)))
        val all = film.flatMap { units(it) }
        fun put(from: Int, to: Int) = all.subList(from, to).fold(ByteArray(0)) { a, b -> a + b }
        // Eight units out of step.
        val odd = listOf(put(120, 136), put(136, 152))
        assertEquals(listOf(8), TrueHdSilence.begins(odd[0])); assertArrayEquals(put(128, 136), TrueHdSilence.rest(odd[0], 8)); assertTrue(odd[0] === TrueHdSilence.rest(odd[0], 0))
        val s = TrueHdSilence.before(listOf(TrueHdSilence.rest(odd[0], 8), odd[1], put(152, 160)))!!; val usual = TrueHdSilence.before(film.drop(8))!!
        for (n in 1..20) assertEquals("as it'd be in step", units(usual.piece(n)).map { word(it, 2) }, units(s.piece(n)).map { word(it, 2) })
        val told = telling((20 downTo 1).flatMap { units(s.piece(it)) }).map { it - 320 }
        assertTrue("$told", told.isNotEmpty() && 25 - told.last() in 38..39)
    }

    /** What these came to when they were last put through two decoders, ffmpeg's and truehdd's strictest, which had nothing to say against them and heard nothing. */
    @Test fun `it's as it was when it was last listened to`() {
        val s = TrueHdSilence.before(film.drop(8))!!
        assertEquals("4bffad29c5836561", ((225 downTo 1).map { s.piece(it) } + s.joined(film[8])).fold(ByteArray(0)) { a, b -> a + b }.said())
        assertEquals("2fcb29080b324c7c", DtsSilence.like(file("film.dts").copyOf(1_024), 48_000)!!.said())
    }

    @Test fun `silence in DTS is as long and as large as the film's`() {
        val first = file("film.dts").copyOf(1_024)
        val s = DtsSilence.like(first, 48_000)!!
        assertEquals(1_024, s.size)
        assertArrayEquals("its length and rate, and who it's for", first.copyOf(9), s.copyOf(9))
        // DTS-HD has the ordinary kind first and more after it.
        assertArrayEquals(s, DtsSilence.like(first + ByteArray(4_000) { 9 }, 48_000))
        assertNull("not at that rate", DtsSilence.like(first, 96_000))
        assertNull(DtsSilence.like(ByteArray(1_024) { 7 }, 48_000)); assertNull(DtsSilence.like(ByteArray(3), 48_000))
        assertNull("longer than usual", DtsSilence.like(first.copyOf().also { it[5] = (it[5].toInt() or 0x01).toByte(); it[4] = (it[4].toInt() or 1).toByte() }, 48_000))
    }

    @Test fun `nonsense is only nonsense`() {
        val r = java.util.Random(3)
        repeat(300) {
            val b = film[8].copyOf(); repeat(1 + r.nextInt(6)) { b[r.nextInt(b.size)] = r.nextInt().toByte() }
            TrueHdSilence.enough(listOf(b)); TrueHdSilence.before(listOf(b))?.let { s -> s.piece(1); s.joined(b) }
        }
        assertFalse(TrueHdSilence.starts(ByteArray(0))); assertNull(TrueHdSilence.before(listOf(ByteArray(5))))
    }
}
