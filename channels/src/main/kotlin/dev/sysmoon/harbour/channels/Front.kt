package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.net.Head
import dev.sysmoon.harbour.tv.net.Shut
import jdk.net.ExtendedSocketOptions
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * The one port there is. A TV that has been let in says CONNECT, and gets a line through the VPN to wherever it names. Java's own server
 * can't do that, so it's kept [inside] and everything else is handed on to it just as it comes.
 */
class Front(port: Int, private val inside: () -> Int, private val known: (String) -> Boolean, private val line: (host: String, port: Int) -> Socket,
    private val stuckMs: Long = 45_000, private val silent: (Socket) -> Boolean = ::silent) {
    private val on = ServerSocket(port, 64)
    val port: Int get() = on.localPort
    private val pool = Executors.newCachedThreadPool { Thread(it, "front").apply { isDaemon = true } }

    fun start() { watch(); thread(name = "front door", isDaemon = true) {
        while (!on.isClosed) {
            val s = try { on.accept() } catch (e: IOException) { if (!on.isClosed) Thread.sleep(200); continue }
            pool.execute { try { s.use(::serve) } catch (e: IOException) { } catch (e: InterruptedException) { } catch (e: Exception) { Logs.w("Front", "Couldn't answer", e) } }
        }
    } }
    fun stop() { on.close(); pool.shutdownNow() }

    private fun serve(near: Socket) {
        near.tcpNoDelay = true
        // A browser opens a line or two that it may never use.
        near.soTimeout = IDLE_MS
        val from = near.getInputStream()
        val begun = ByteArray(WORD.length)
        var n = 0
        while (n < begun.size) { val b = from.read(); if (b < 0) return; begun[n++] = b.toByte(); if (b != WORD[n - 1].code) break }
        if (String(begun, 0, n) == WORD) return through(near, Head.read(from, begun) ?: return)
        Socket(InetAddress.getLoopbackAddress(), inside()).use { far -> far.tcpNoDelay = true; far.getOutputStream().write(begun, 0, n); join(near, far) }
    }

    private fun through(near: Socket, head: Head) {
        fun say(status: String, why: String? = null) = near.getOutputStream().write("HTTP/1.1 $status\r\n${why?.let { "X-Reason: $it\r\n" }.orEmpty()}\r\n".toByteArray())
        if (!known(head["Proxy-Authorization"].orEmpty().removePrefix("Bearer "))) return say("407 Not let in")
        val to = head.first.split(' ').getOrNull(1).orEmpty()
        val port = to.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65_535 }
        val host = to.substringBeforeLast(':').removeSurrounding("[", "]")
        if (port == null || host.isEmpty()) return say("400 Where to?")
        val far = try { line(host, port) }
            catch (e: Shut) { return say("503 No VPN", "vpn") }
            catch (e: UnknownHostException) { return say("502 No such place", "name") }
            catch (e: SocketTimeoutException) { return say("504 No answer", "late") }
            catch (e: IOException) { return say("502 Turned away", "refused") }
        far.use { say("200 Through"); join(near, far) }
    }

    /** Passes on what each says to the other. One that hangs up may still be listening. One that's broken off is broken off for the other too. */
    private fun join(near: Socket, far: Socket) {
        near.soTimeout = 0
        far.soTimeout = 0
        listen(near)
        val pair = Pair(near, far)
        fun pass(from: Socket, to: Socket, mark: (Long) -> Unit = {}) = try { copy(from.getInputStream(), to.getOutputStream(), mark); to.shutdownOutput() } catch (e: IOException) { pair.cut() }
        val other = pool.submit { pass(near, far) }
        pairs += pair
        try { pass(far, near) { pair.since = it } } finally { pairs -= pair }
        // There's nothing more to come, so there's little for them to say.
        try { other.get(LINGER_MS, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) { }
    }

    /** [mark] is told when each thing began to be said, and then 0 once it has been. */
    private fun copy(from: InputStream, to: OutputStream, mark: (Long) -> Unit) { val b = ByteArray(64 * 1024); while (true) { val n = from.read(b); if (n < 0) return; mark(System.nanoTime()); to.write(b, 0, n); mark(0) } }

    // ---- One that has been unplugged never says so, and the provider's stream would be taken up for a quarter of an hour

    private class Pair(val near: Socket, val far: Socket) {
        /** When whatever [near] is being told began, or 0. */
        @Volatile var since = 0L
        fun cut() { for (s in listOf(near, far)) runCatching { s.setSoLinger(true, 0); s.close() } }
    }
    private val pairs = ConcurrentHashMap.newKeySet<Pair>()

    /** With nothing to tell it, the system asks now and then whether it's still there, and hangs up after a minute without an answer. */
    private fun listen(near: Socket) = try {
        near.keepAlive = true
        near.setOption(ExtendedSocketOptions.TCP_KEEPIDLE, 30); near.setOption(ExtendedSocketOptions.TCP_KEEPINTERVAL, 10); near.setOption(ExtendedSocketOptions.TCP_KEEPCOUNT, 3)
    } catch (e: UnsupportedOperationException) { } catch (e: IOException) { }

    /** With something to tell it, the system doesn't ask, and waits far longer. Somebody who has paused takes nothing either, and that can go on for as long as they like. */
    private fun watch() = thread(name = "front watch", isDaemon = true) {
        while (!on.isClosed) {
            try { Thread.sleep(stuckMs / 9) } catch (e: InterruptedException) { return@thread }
            for (p in pairs) if (p.since.let { it != 0L && (System.nanoTime() - it) / 1_000_000 > stuckMs } && silent(p.near)) { Logs.i("Front", "${p.near.inetAddress?.hostAddress} has gone without a word"); p.cut() }
        }
    }

    private companion object {
        const val WORD = "CONNECT "
        const val IDLE_MS = 75_000
        const val LINGER_MS = 5_000L
    }
}

/**
 * Whether whoever is at the other end of [s] has stopped answering altogether. One that only has no room for more still says so each time it's asked. Java can't
 * tell the two apart, but Linux keeps count of what has gone unanswered. Anywhere else nobody can say, so it's false.
 */
internal fun silent(s: Socket): Boolean = listOf("tcp", "tcp6").any { f ->
    try { File("/proc/net/$f").useLines { unanswered(it, s.localPort, s.inetAddress ?: return false, s.port) >= 3 } } catch (e: IOException) { false }
}

/** How many times in a row [far] hasn't answered on the line between those two ports, going by [lines] of Linux's own list. */
internal fun unanswered(lines: Sequence<String>, port: Int, far: InetAddress, farPort: Int): Int {
    // It's four bytes at a time, each time the way round this machine has them. One of the older addresses can have the start of a newer one before it.
    val words = ByteBuffer.wrap(far.address).order(ByteOrder.nativeOrder()).asIntBuffer()
    val there = buildString { while (words.hasRemaining()) append("%08X".format(words.get())) } + ":%04X".format(farPort)
    val here = ":%04X".format(port)
    val its = lines.map { it.trim().split(SPACES) }.firstOrNull { it.size > 8 && it[1].endsWith(here) && it[2].endsWith(there) } ?: return 0
    // What was sent and not heard of again, and how often it has been asked whether there's room yet.
    return maxOf(its[6].toIntOrNull(16) ?: 0, its[8].toIntOrNull() ?: 0)
}
private val SPACES = Regex("\\s+")
