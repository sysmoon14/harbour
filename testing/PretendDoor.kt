package dev.sysmoon.harbour

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The way through Harbour channels, without the VPN behind it: whoever says [pass] gets a line to wherever they name, which is always this
 * machine. [says] is what it answers instead, such as "503 No VPN". [asked] is everywhere anybody wanted to go.
 */
class PretendDoor(val pass: String = "sesame", private val on: (path: String, body: String) -> Pair<Int, String>? = { _, _ -> null }) : Closeable {
    private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    val port get() = socket.localPort
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var says: String? = null
    private val lines = CopyOnWriteArrayList<Socket>()

    init {
        thread(isDaemon = true) {
            while (true) { val c = runCatching { socket.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { c.use(::serve) } } }
        }
    }

    private fun serve(c: Socket) {
        val from = c.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val b = from.read(); if (b < 0) return; head.append(b.toChar()) }
        val first = head.lines()[0].split(' ')
        val headers = head.lines().drop(1).filter { ':' in it }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        fun say(what: String) = c.getOutputStream().write("HTTP/1.1 $what\r\n\r\n".toByteArray())
        if (first[0] != "CONNECT") {
            val body = String(from.readNBytes(headers["content-length"]?.toInt() ?: 0))
            val (code, text) = on(first[1] + (headers["x-tv"]?.let { " as $it" } ?: ""), body) ?: (404 to "{}")
            return c.getOutputStream().write("HTTP/1.1 $code X\r\nConnection: close\r\nContent-Length: ${text.toByteArray().size}\r\n\r\n$text".toByteArray())
        }
        if (headers["proxy-authorization"] != "Bearer $pass") return say("407 Not let in")
        says?.let { return say(it) }
        asked += first[1]
        Socket("127.0.0.1", first[1].substringAfterLast(':').toInt()).use { far ->
            lines += c
            say("200 Through")
            thread(isDaemon = true) { runCatching { from.copyTo(far.getOutputStream()) }; runCatching { far.close() } }
            // One that broke off is broken off for whoever is at this end too.
            try { far.getInputStream().copyTo(c.getOutputStream()) } catch (e: java.io.IOException) { runCatching { c.setSoLinger(true, 0) } }
        }
    }

    override fun close() { socket.close(); lines.forEach { runCatching { it.close() } } }
}
