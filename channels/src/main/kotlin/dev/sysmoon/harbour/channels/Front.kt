package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.net.Head
import dev.sysmoon.harbour.tv.net.Shut
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * The one port there is. A TV that has been let in says CONNECT, and gets a line through the VPN to wherever it names. Java's own server
 * can't do that, so it's kept [inside] and everything else is handed on to it just as it comes.
 */
class Front(port: Int, private val inside: () -> Int, private val known: (String) -> Boolean, private val line: (host: String, port: Int) -> Socket) {
    private val on = ServerSocket(port, 64)
    val port: Int get() = on.localPort
    private val pool = Executors.newCachedThreadPool { Thread(it, "front").apply { isDaemon = true } }

    fun start() = thread(name = "front door", isDaemon = true) {
        while (!on.isClosed) {
            val s = try { on.accept() } catch (e: IOException) { if (!on.isClosed) Thread.sleep(200); continue }
            pool.execute { try { s.use(::serve) } catch (e: IOException) { } catch (e: InterruptedException) { } catch (e: Exception) { Logs.w("Front", "Couldn't answer", e) } }
        }
    }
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
        fun pass(from: Socket, to: Socket) = try { copy(from.getInputStream(), to.getOutputStream()); to.shutdownOutput() } catch (e: IOException) { for (s in listOf(from, to)) runCatching { s.setSoLinger(true, 0); s.close() } }
        val other = pool.submit { pass(near, far) }
        pass(far, near)
        // There's nothing more to come, so there's little for them to say.
        try { other.get(LINGER_MS, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) { }
    }

    private fun copy(from: InputStream, to: OutputStream) { val b = ByteArray(64 * 1024); while (true) { val n = from.read(b); if (n < 0) return; to.write(b, 0, n) } }

    private companion object {
        const val WORD = "CONNECT "
        const val IDLE_MS = 75_000
        const val LINGER_MS = 5_000L
    }
}
