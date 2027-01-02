package dev.sysmoon.harbour.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** What it takes to be one of the house's speakers: a private line, the server's clock, and each piece of music in its place. */
class SendspinTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // Made with another program that speaks Noise, from keys that are all ones, all twos and so on.
    private val server = hex("a4e09292b651c278b9772c569f5fa9bb13d906b46ab68c9df9dc2b4409f8a209")
    private val first = hex("5dfedd3b6bd47f6fa28ee15d969d5bb0ea53774d488bdaf9df1c6e0124b3ef22ca5b365b4e1ee331c56609f18a9b213dd117bd")
    private fun key(n: Int) = Keys(ByteArray(32) { n.toByte() })
    private fun noise() = Noise(key(2), server, "hello from both".toByteArray())

    @Test fun `a private line is the one everybody else makes`() {
        val n = noise()
        assertEquals("one", String(n.read(first)))
        val said = n.write(ByteArray(32) { 5 }, "two".toByteArray(), key(4))
        assertArrayEquals(hex("ac01b2209e86354fb853237b5de0f4fab13c7fcbf433a61c019369617fecf10b6228513845e9b9c27d17cc855bb5e3ba7e56bf"), said)
        assertArrayEquals(hex("f94112f61ece2ab93a516139bc3f2599b234ec8450c75c834fe1cee01f9a326f"), n.hash)
        assertEquals("to the tv", String(n.unseal(hex("e494a5d45d016c0cedda2a6ee64729bc4d42bbd83a11a34e8b"))))
        assertEquals("and again", String(n.unseal(hex("e603eae675b9e168bea70a44c1afb3f844ac99b814184a5307"))))
        assertArrayEquals(hex("e4f0a42e542543fa2e725617b98012873696e68637239e5fe09109"), n.seal("from the tv".toByteArray()))
    }

    @Test fun `nothing changed on the way is believed`() {
        assertThrows(IOException::class.java) { noise().read(first.clone().also { it[40] = (it[40] + 1).toByte() }) }
        assertThrows(IOException::class.java) { noise().read(first.copyOf(30)) }
        assertThrows(IOException::class.java) { Noise(key(2), server, "something else".toByteArray()).read(first) }
        assertThrows(IOException::class.java) { Keys.bytes("not a key!") }
    }

    @Test fun `a key survives being written down`() {
        val k = Keys.make()
        assertEquals(k.name, Keys(Keys.bytes(Keys.text(k.secret))).name)
        assertEquals(43, k.name.length)
    }

    @Test fun `the clock is right to well under a thousandth, on a busy network with a clock that drifts`() {
        val pulse = Pulse(); val dice = Random(4)
        // The server's clock is a day away, and gains a twenty thousandth.
        fun there(here: Long) = here + 86_400_000_000L + here / 20_000
        var now = 5_000_000L
        repeat(200) {
            // Mostly a few thousandths there and back, and now and then a long wait one way.
            val out = 800L + dice.nextInt(1500) + if (dice.nextInt(12) == 0) 20_000 else 0; val back = 800L + dice.nextInt(1500)
            pulse.take(Pulse.Answer(now, there(now + out), there(now + out + 50), now + out + 50 + back))
            now += 500_000
        }
        assertEquals(there(now).toDouble(), pulse.there(now).toDouble(), 400.0)
        assertEquals(now.toDouble(), pulse.here(there(now)).toDouble(), 400.0)
    }

    private val rate = 48_000
    /** A steady note, and where in it each piece starts. */
    private fun note(from: Int, frames: Int) = ByteArray(frames * 4) { i -> val v = (8000 * sin(2 * PI * 440 * (from + i / 4) / rate)).toInt(); (if (i % 2 == 0) v else v shr 8).toByte() }
    private fun at(frame: Int) = 1_000_000L + frame * 1_000_000L / rate

    @Test fun `music starts on time, after a silence that's just long enough`() {
        val r = Reel(rate, 2)
        for (n in 0 until 10) r.add(at(n * 1200), ByteArray(9) + note(n * 1200, 1200), 9)
        var heard = 990_000L; var quiet = 0
        while (true) { val b = r.next(heard) { it }!!; if (r.jumps == 1) break; assertTrue(b.all { it == 0.toByte() }); quiet += b.size / 4; heard += b.size / 4 * 1_000_000L / rate }
        assertEquals("ten thousandths of a second", 480.0, quiet.toDouble(), 2.0)
        assertTrue(abs(r.late) < 100)
    }

    @Test fun `what's late is cut short, and what's later still is left out`() {
        val r = Reel(rate, 2)
        for (n in 0 until 4) r.add(at(n * 1200), note(n * 1200, 1200), 0)
        // A piece and a half too late.
        val b = r.next(at(1800)) { it }!!
        assertEquals(600.0, b.size / 4.0, 1.0)
        assertArrayEquals(note(1800, 600).copyOfRange(400 * 4, 500 * 4), b.copyOfRange(400 * 4, 500 * 4))
    }

    @Test fun `a loudspeaker that runs fast or slow is kept in time without a jump`() {
        for (off in listOf(-120, 120)) {
            val r = Reel(rate, 2); var heard = 1_000_000.0; var worst = 0L
            for (n in 0 until 2400) {
                r.add(at(n * 1200), note(n * 1200, 1200), 0)
                val b = r.next(heard.toLong()) { it }!!
                heard += b.size / 4 * 1_000_000.0 / rate * (1 + off / 1_000_000.0)
                if (n > 200) worst = maxOf(worst, abs(r.late))
            }
            assertEquals("$off", 1, r.jumps)
            assertTrue("$off: $worst", worst < 600)
        }
    }

    @Test fun `what was going to be played can be taken back, all of it or from some moment on`() {
        val r = Reel(rate, 2)
        for (n in 0 until 3) r.add(at(n * 1200), note(n * 1200, 1200), 0)
        r.clear(at(1200))
        assertEquals(1200, r.next(at(0)) { it }!!.size / 4)
        assertNull(r.next(at(1200)) { it })
        r.add(at(1200), note(1200, 1200), 0); r.clear()
        assertTrue(r.empty)
    }

    @Test fun `with nobody to play it, only a minute is kept`() {
        val r = Reel(rate, 2); val each = 1200; val all = rate * 90 / each
        for (n in 0 until all) r.add(at(n * each), note(n * each, each), 0)
        // The first of it left is from half a minute in.
        assertNotNull(r.next(at(rate * 30)) { it }); assertEquals(1, r.jumps); assertTrue("${r.late}", abs(r.late) < 30_000)
        var left = 1; var heard = at(rate * 30 + each); while (r.next(heard) { it }?.also { heard += it.size / 4 * 1_000_000L / rate } != null) left++
        assertEquals(60.0, left * each / rate.toDouble(), 0.5)
    }

    @Test fun `bytes go both ways on the same line as words, however long`() = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { s ->
        val long = ByteArray(70_000) { it.toByte() }
        val seen = ArrayList<Pair<Int, ByteArray>>()
        val t = thread {
            s.accept().use { c ->
                val from = DataInputStream(c.getInputStream()); val to = c.getOutputStream()
                val head = generateSequence { val b = StringBuilder(); while (true) { val n = from.read(); if (n == 10) break; b.append(n.toChar()) }; b.toString().trim().takeIf { it.isNotEmpty() } }.toList()
                val key = head.first { it.startsWith("Sec-WebSocket-Key") }.substringAfter(": ")
                to.write("HTTP/1.1 101 X\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))}\r\n\r\n".toByteArray())
                // In two parts, with a ping between them.
                to.write(byteArrayOf(0x02, 2, 1, 2)); to.write(byteArrayOf(0x89.toByte(), 0)); to.write(byteArrayOf(0x80.toByte(), 1, 3)); to.write(byteArrayOf(0x81.toByte(), 2, 'h'.code.toByte(), 'i'.code.toByte()))
                repeat(4) {
                    val kind = from.readUnsignedByte() and 0x0F; val n = from.readUnsignedByte() and 127
                    val size = when (n) { 126 -> from.readUnsignedShort(); 127 -> from.readLong().toInt(); else -> n }
                    val mask = ByteArray(4).also(from::readFully); val b = ByteArray(size).also(from::readFully)
                    for (i in b.indices) b[i] = (b[i].toInt() xor mask[i and 3].toInt()).toByte()
                    seen += kind to b
                }
                to.write(byteArrayOf(0x88.toByte(), 0))
            }
        }
        Wire.open("http://127.0.0.1:${s.localPort}", "/x").use { w ->
            w.next()!!.let { assertEquals(false, it.words); assertArrayEquals(byteArrayOf(1, 2, 3), it.body) }
            assertEquals("hi", w.receive())
            w.send(long); w.send("words"); w.leave()
            assertNull(w.next())
        }
        t.join(5000)
        assertEquals(listOf(10, 2, 1, 8), seen.map { it.first })
        assertArrayEquals(long, seen[1].second)
        assertArrayEquals("goodbye, and all's well", byteArrayOf(3, 0xE8.toByte()), seen[3].second)
    }
}
