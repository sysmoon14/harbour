package dev.sysmoon.harbour.channels

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Who is holding on to a stream: somebody who has paused, or a TV that has been unplugged. */
class FrontTest {
    private val here = InetAddress.getLoopbackAddress()
    /** One that never stops, until whoever it's for has gone. */
    private val stream = ServerSocket(0, 5, here)
    private val over = CountDownLatch(1)
    private val pours = thread(isDaemon = true) { try { stream.accept().use { s -> while (true) s.getOutputStream().write(ByteArray(64 * 1024)) } } catch (e: IOException) { over.countDown() } }
    private var front: Front? = null
    @After fun last() { front?.stop(); stream.close(); pours.join(2_000) }

    private fun begin(silent: (Socket) -> Boolean) = Front(0, { 1 }, { true }, { host, port -> Socket(host, port) }, stuckMs = 450, silent = silent).also { front = it; it.start() }
    private fun watch(f: Front) = Socket(here, f.port).also { s ->
        s.soTimeout = 5_000
        s.getOutputStream().write("CONNECT 127.0.0.1:${stream.localPort} HTTP/1.1\r\n\r\n".toByteArray())
        assertEquals("HTTP/1.1 200", String(s.getInputStream().readNBytes(12)))
    }

    @Test fun somebodyWhoHasPausedIsLeftAlone() {
        watch(begin(::silent)).use { s ->
            assertFalse("It's still pouring", over.await(3, TimeUnit.SECONDS))
            // Far more than could have been on its way already.
            var left = 64 shl 20
            val b = ByteArray(64 * 1024)
            while (left > 0) left -= s.getInputStream().read(b).also { assertTrue(it > 0) }
        }
        assertTrue("They've gone, and said so", over.await(3, TimeUnit.SECONDS))
    }

    @Test fun oneThatNoLongerAnswersGivesUpItsStream() {
        watch(begin { true }).use { assertTrue(over.await(5, TimeUnit.SECONDS)) }
    }

    @Test fun whatLinuxCounts() {
        val list = """
              sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 0100007F:2243 0100007F:D2F4 01 00000000:00000000 00:00000000 00000000    99        0 1001 1 0000000000000000 20 4 30 10 -1
               1: 0000000000000000FFFF00000500A8C0:2243 0000000000000000FFFF00001401A8C0:C001 01 0003F2A0:00000000 01:00000A21 0000000A    99        0 1002 2 0000000000000000 20 4 30 10 -1
               2: 0000000000000000FFFF00000500A8C0:2243 0000000000000000FFFF00001401A8C0:C002 01 0003F2A0:00000000 04:00000A21 00000000    99        5 1003 2 0000000000000000 20 4 30 10 -1
               3: 0000000000000000FFFF00000500A8C0:2243 0000000000000000FFFF00001401A8C0:C003 01 0003F2A0:00000000 04:00000A21 00000000    99        0 1004 2 0000000000000000 20 4 30 10 -1
        """.trimIndent()
        fun of(far: String, port: Int, near: Int = 8771) = unanswered(list.lineSequence(), near, InetAddress.getByName(far), port)
        assertEquals("nothing to hear", 0, of("127.0.0.1", 0xD2F4))
        assertEquals("what was sent wasn't heard of again", 10, of("192.168.1.20", 0xC001))
        assertEquals("paused, and then unplugged", 5, of("192.168.1.20", 0xC002))
        assertEquals("only paused", 0, of("192.168.1.20", 0xC003))
        assertEquals("somebody else", 0, of("192.168.1.21", 0xC001)); assertEquals(0, of("192.168.1.20", 0xC001, near = 8772))
    }
}
