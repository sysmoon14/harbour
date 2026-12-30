package dev.sysmoon.harbour.tv.net

import dev.sysmoon.harbour.PretendDoor
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.concurrent.thread

class DetourTest {
    private val door = PretendDoor()
    private var at = { Detour.Door("127.0.0.1", door.port, door.pass) }
    private val detour = Detour { at() }
    /** Somewhere that says "hello" to anybody. */
    private val there = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1")).also { s ->
        thread(isDaemon = true) { while (true) { val c = runCatching { s.accept() }.getOrNull() ?: break; runCatching { c.use { val r = it.getInputStream().bufferedReader(); while (r.readLine().isNotEmpty()) Unit; it.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 5\r\n\r\nhello".toByteArray()) } } } }
    }
    @After fun close() { door.close(); there.close() }

    private fun get(url: String) = detour.http.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.string() }

    @Test fun `a name goes through the door as it is`() {
        assertEquals("hello", get("http://tv.example:${there.localPort}/"))
        assertEquals("it's never looked up here, where it doesn't exist", listOf("tv.example:${there.localPort}"), door.asked)
    }

    @Test fun `so does an address, and what's on this network doesn't`() {
        assertEquals("hello", get("http://203.0.113.7:${there.localPort}/"))
        assertEquals("hello", get("http://127.0.0.1:${there.localPort}/"))
        assertEquals(listOf("203.0.113.7:${there.localPort}"), door.asked)
    }

    @Test fun `it says whose fault it was`() {
        fun wrong(says: String?): Throwable { door.says = says; return assertThrows(java.io.IOException::class.java) { get("http://tv.example:${there.localPort}/") } }
        assertFalse((wrong("503 No VPN\r\nX-Reason: vpn") as Shut).away)
        assertTrue(wrong("502 No such place\r\nX-Reason: name") is UnknownHostException)
        assertTrue(wrong("502 Turned away\r\nX-Reason: refused") is ConnectException)
        assertTrue(wrong("504 No answer\r\nX-Reason: late") is SocketTimeoutException)
        assertTrue("It isn't one of ours", (wrong("200\u00a0Odd") as Shut).away)
        at = { Detour.Door("127.0.0.1", door.port, "a guess") }
        assertTrue((wrong(null) as Shut).away)
        val gone = ServerSocket(0).let { s -> s.localPort.also { s.close() } }
        at = { Detour.Door("127.0.0.1", gone, door.pass) }
        assertTrue((wrong(null) as Shut).away)
        assertEquals("nothing went anywhere", emptyList<String>(), door.asked)
    }

    @Test fun `what's near`() {
        for (x in listOf("192.168.1.5", "10.1.2.3", "172.20.0.1", "127.0.0.1", "169.254.1.1", "100.100.1.1", "[fd12::1]", "[fe80::1]", "[::1]", "localhost", "tower", "Tower.local", "nas.lan", "box.home.arpa.")) assertTrue(x, Detour.near(x))
        for (x in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "[2001:db8::1]", "tv.example", "local.example")) assertFalse(x, Detour.near(x))
    }

    @Test fun `two places are never taken for the same one`() {
        // Java gives these the same number.
        assertEquals("Aa.example".hashCode(), "BB.example".hashCode())
        get("http://Aa.example:${there.localPort}/"); get("http://BB.example:${there.localPort}/")
        assertEquals(listOf("aa.example", "bb.example"), door.asked.map { it.substringBefore(':') })
    }
}
