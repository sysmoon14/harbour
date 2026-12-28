package dev.sysmoon.harbour.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.security.Signature
import java.util.Date
import kotlin.concurrent.thread

class PcTest {
    private val me = Passport.make()

    @Test fun `it signs for itself`() {
        me.cert.verify(me.cert.publicKey)
        me.cert.checkValidity()
        me.cert.checkValidity(Date(System.currentTimeMillis() + 15L * 365 * 24 * 3_600_000))
        assertEquals("CN=NVIDIA GameStream Client", me.cert.subjectX500Principal.name)
        val said = "hello".toByteArray()
        assertTrue(Signature.getInstance("SHA256withRSA").run { initVerify(me.cert.publicKey); update(said); verify(me.sign(said)) })
    }

    @Test fun `it is the same after it has been put away`() {
        val again = Passport.load(me.save())!!
        assertEquals(me.cert, again.cert)
        assertEquals(me.key, again.key)
        assertNull(Passport.load("nothing much"))
    }

    @Test fun `a PC is the same after it has been put away`() {
        val pc = GamingPc("id", "Apollo", "10.0.0.5", "aa:bb:cc:dd:ee:ff", "abc", 1, 2)
        assertEquals(pc, GamingPc.load(pc.save()))
        assertTrue(pc.paired)
        assertFalse(pc.copy(cert = "").paired)
        assertNull(GamingPc.load("{}"))
    }

    @Test fun `what a sleeping PC listens for`() {
        val p = Waking.packet("02:11:22:33:44:55")!!
        assertEquals(102, p.size)
        assertTrue(p.take(6).all { it == (-1).toByte() })
        assertArrayEquals(byteArrayOf(0x02, 0x11, 0x22, 0x33, 0x44, 0x55), p.copyOfRange(96, 102))
        assertNull(Waking.packet("00:00:00:00:00:00"))
        assertNull(Waking.packet(""))
    }

    @Test fun `everywhere nearby`() {
        val all = Waking.beside(byteArrayOf(10, 0, 0, 7), 24)
        assertEquals(253, all.size)
        assertEquals("10.0.0.1", all.first())
        assertEquals("10.0.0.254", all.last())
        assertFalse("10.0.0.7" in all)
        // A whole ten-dot network would take all day.
        assertEquals(1021, Waking.beside(byteArrayOf(10, 0, 0, 7), 8).size)
        assertEquals("192.168.1.1", Waking.beside(byteArrayOf(192.toByte(), 168.toByte(), 1, 200.toByte()), 24).first())
    }

    /** Something that answers as a gaming PC does, on a port of its own. */
    private fun pretend(id: String, more: String = "", then: (Int) -> Unit) = ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { s ->
        thread(isDaemon = true) {
            while (true) runCatching { s.accept() }.getOrNull()?.use { c ->
                val from = c.getInputStream().bufferedReader()
                if (from.readLine() == null) return@use
                while (from.readLine().orEmpty().isNotEmpty()) Unit
                val x = "<?xml version=\"1.0\"?><root status_code=\"200\"><hostname>Apollo</hostname><uniqueid>$id</uniqueid><HttpsPort>48118</HttpsPort><PairStatus>0</PairStatus>$more</root>"
                c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${x.length}\r\n\r\n$x".toByteArray())
            } ?: break
        }
        then(s.localPort)
    }

    @Test fun `one that isn't on the usual port is found all the same, and again when it moves`() = pretend("a") { port ->
        val here = listOf("127.0.0.1")
        val shut = ServerSocket(0).use { it.localPort }
        val pc = Waking.look(me, ports = listOf(shut, port), near = here).single()
        assertEquals(GamingPc("a", "Apollo", "127.0.0.1", port = port, secure = 48118), pc)
        assertEquals("on its own port, wherever it was", pc, Waking.look(me, pc.copy(address = "127.0.0.9"), near = here).single())
        assertTrue("another one isn't it", Waking.look(me, pc.copy(id = "b"), near = here).isEmpty())
        assertEquals("typed with its port", listOf(pc), Waking.at(me, "127.0.0.1:$port"))
        assertTrue(Waking.at(me, "127.0.0.1:$shut").isEmpty())
    }

    @Test fun `reads what the PC says`() {
        val x = "<?xml version=\"1.0\"?><root status_code=\"200\"><App><AppTitle>It Takes Two &amp; More</AppTitle><ID>12</ID></App><App><AppTitle/><ID>3</ID></App></root>"
        assertEquals("It Takes Two & More", Sunshine.tag(x, "AppTitle"))
        assertEquals(2, Sunshine.tags(x, "App").size)
        assertEquals("caf\u00E9 'n'", Sunshine.plain("caf&#233; &apos;n&#x27;"))
        assertNull(Sunshine.tag(x, "nothing"))
    }

    @Test fun `HDR is asked for without what this TV has no use for, of a PC that can leave it out`() {
        fun told(more: String): PcInfo { var i: PcInfo? = null; pretend("a", more) { port -> i = Sunshine(me, GamingPc("a", "Apollo", "127.0.0.1", port = port)).info() }; return i!! }
        assertTrue(told("<NativeApiVersion>1</NativeApiVersion><HdrDynamicControl>1</HdrDynamicControl>").run { knows && plain })
        assertFalse("an older one", told("<NativeApiVersion>1</NativeApiVersion>").plain)
        val wish = HowToPlay(3840, 2160, 60, hdr = true, sound = 0x30002, pads = 1)
        assertEquals("1", Sunshine.light(wish).toMap()["hdrMode"]); assertNull(Sunshine.light(wish).toMap()["rlHdrDynamic"])
        assertEquals("0", Sunshine.light(wish.copy(plain = true)).toMap()["rlHdrDynamic"])
        assertTrue(Sunshine.light(wish.copy(hdr = false, plain = true)).isEmpty())
    }

    @Test fun `there and back`() {
        val key = Sunshine.random(16); val b = Sunshine.random(32)
        assertArrayEquals(b, Sunshine.aes(2, key, Sunshine.aes(1, key, b)))
        assertArrayEquals(b, Sunshine.unhex(Sunshine.hex(b)))
        assertEquals(20, Agreed(key, 20, "").iv[3].toInt())
    }
}
