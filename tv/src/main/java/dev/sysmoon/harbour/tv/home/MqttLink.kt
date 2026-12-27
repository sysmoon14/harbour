package dev.sysmoon.harbour.tv.home

import dev.sysmoon.harbour.tv.data.MqttConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** It was ended here, so that's no reason for anything. */
internal class Closed : IOException("Closed")

/** The broker said no. */
internal class Refused(val code: Int) : IOException("Refused ($code)")

/**
 * One connection to an MQTT broker: as much of MQTT 3.1.1 as Home Assistant's controls need, which is to say things that are kept,
 * and to hear what's asked for. Everything sent is answered for by the broker before it counts as sent.
 *
 * Give every connection from the same TV the same [client] name. The broker then closes the old one, and says its "offline", before
 * it lets the new one in, and not some time later over the top of the new one's "online".
 */
class MqttLink(private val cfg: MqttConfig, private val client: String) {
    /** Completes the moment the connection is gone, with the reason. */
    val lost = CompletableDeferred<Throwable>()

    /** What the broker passes on. [kept] is something said before this connection, that it has been keeping. */
    class Heard(val topic: String, val text: String, val kept: Boolean)

    @Volatile private var socket: Socket? = null
    private var out: OutputStream? = null
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()
    private val numbers = AtomicInteger()
    @Volatile private var listener: (Heard) -> Unit = {}
    @Volatile private var sentAt = 0L

    val up get() = socket != null && !lost.isCompleted

    /** Connects. If this TV vanishes, the broker says "offline" on [will] for it. */
    suspend fun connect(will: String? = null) = withContext(Dispatchers.IO) {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(cfg.host.trim(), cfg.port), CONNECT_MS)
            s.tcpNoDelay = true
            s.soTimeout = CONNECT_MS
            val safe = if (cfg.tls) (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(s, cfg.host.trim(), cfg.port, true).also { t ->
                (t as SSLSocket).sslParameters = t.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                t.startHandshake()
            } else s
            val input = safe.getInputStream().buffered()
            out = safe.getOutputStream()
            write(CONNECT, packet {
                string("MQTT"); writeByte(4)
                writeByte(2 or (if (will != null) 0x2C else 0) or (if (cfg.username.isNotBlank()) 0xC0 else 0))
                writeShort(KEEP_ALIVE_S)
                string(client)
                if (will != null) { string(will); string(OFFLINE) }
                if (cfg.username.isNotBlank()) { string(cfg.username); string(cfg.password) }
            })
            val (_, body) = read(input) ?: throw EOFException("It hung up")
            if (body.size < 2) throw IOException(STRANGE)
            if (body[1].toInt() != 0) throw Refused(body[1].toInt())
            socket = safe
            Thread({ listen(safe, input) }, "mqtt").apply { isDaemon = true }.start()
        } catch (e: Throwable) { runCatching { s.close() }; throw e }
    }

    /** Sends [text], for the broker to keep unless it's something that only happens once. */
    suspend fun publish(topic: String, text: String, keep: Boolean = true) = answered { n ->
        write(PUBLISH or 2 or (if (keep) 1 else 0), packet { string(topic); writeShort(n); write(text.toByteArray()) })
    }

    /** Hears everything on [topics], a pattern, from now on. What's heard comes on the connection's own thread. */
    suspend fun subscribe(topics: String, heard: (Heard) -> Unit) {
        listener = heard
        answered { n -> write(SUBSCRIBE, packet { writeShort(n); string(topics); writeByte(1) }) }
    }

    /** Ends it, saying "offline" on [topic] first if it's still up. */
    suspend fun close(topic: String? = null) {
        if (up && topic != null) runCatching { withTimeout(3_000) { publish(topic, OFFLINE) } }
        withContext(Dispatchers.IO) { if (up) runCatching { write(DISCONNECT, ByteArray(0)) }; over(Closed()) }
    }

    private suspend fun answered(send: (Int) -> Unit) {
        val n = numbers.updateAndGet { it % 65_535 + 1 }
        val answer = CompletableDeferred<Unit>()
        waiting[n] = answer
        try {
            // Lost before it was waiting, and nobody else will say so.
            if (!up) throw IOException("Not connected")
            withContext(Dispatchers.IO) { try { send(n) } catch (e: IOException) { over(e); throw e } }
            withTimeout(ANSWER_MS) { answer.await() }
        } catch (e: TimeoutCancellationException) { throw IOException("It took too long to answer").also(::over) } finally { waiting.remove(n) }
    }

    private fun over(why: Throwable) {
        lost.complete(why)
        socket?.let { runCatching { it.close() } }
        waiting.values.forEach { it.completeExceptionally(why) }
    }

    private fun listen(s: Socket, input: InputStream) {
        try {
            var asked = 0L
            while (!lost.isCompleted) {
                val next = try { s.soTimeout = PING_MS; input.mark(1); read(input, s) ?: throw EOFException("The broker hung up") } catch (e: Quiet) { null }
                val now = System.nanoTime() / 1_000_000
                if (next != null) {
                    asked = 0
                    val (head, body) = next
                    when (head shr 4) {
                        3 -> hear(head, body)
                        4, 9 -> if (body.size >= 2) {
                            val answer = waiting[number(body, 0)]
                            if (head shr 4 == 9 && body.last().toInt() and 0x80 != 0) answer?.completeExceptionally(IOException("The broker won\u2019t let this TV listen")) else answer?.complete(Unit)
                        }
                    }
                } else if (asked > 0) throw SocketTimeoutException("The broker has gone quiet")
                // The broker hangs up on anyone it hasn't heard from in a while.
                if (asked == 0L && (next == null || now - sentAt > PING_MS)) { asked = now; write(PING, ByteArray(0)) }
            }
        } catch (e: Throwable) { over(e) }
    }

    private fun hear(head: Int, body: ByteArray) {
        val length = number(body, 0)
        var at = 2 + length
        val topic = String(body, 2, length)
        // Asked for with an answer, so it's said again until it gets one.
        if (head shr 1 and 3 > 0) { write(PUBACK, body.copyOfRange(at, at + 2)); at += 2 }
        val heard = Heard(topic, String(body, at, body.size - at).trim(), head and 1 != 0)
        runCatching { listener(heard) }
    }

    private fun number(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF shl 8) or (b[at + 1].toInt() and 0xFF)

    private fun write(head: Int, body: ByteArray) {
        val o = out ?: throw IOException("Not connected")
        synchronized(this) {
            val all = ByteArrayOutputStream(body.size + 5)
            all.write(head)
            var left = body.size
            do { val b = left and 0x7F; left = left shr 7; all.write(if (left > 0) b or 0x80 else b) } while (left > 0)
            all.write(body)
            o.write(all.toByteArray())
            o.flush()
            sentAt = System.nanoTime() / 1_000_000
        }
    }

    /** Nothing has been said for a while, which is no trouble between one thing and the next. */
    private class Quiet : Exception()

    /** The next thing said: its first byte, and what's in it. Null at the end. */
    private fun read(input: InputStream, s: Socket? = null): Pair<Int, ByteArray>? {
        val head = try { input.read() } catch (e: SocketTimeoutException) { if (s == null) throw e else throw Quiet() }
        if (head < 0) return null
        // The first thing a broker says is always the same.
        if (s == null && head != 0x20) throw IOException(STRANGE)
        s?.soTimeout = CONNECT_MS
        var size = 0
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("It hung up")
            size = size or (b and 0x7F shl shift)
            shift += 7
            if (b and 0x80 == 0) break
            if (shift > 21) throw IOException(STRANGE)
        }
        if (size > LARGEST) throw IOException(STRANGE)
        val body = ByteArray(size)
        var at = 0
        while (at < size) { val n = input.read(body, at, size - at); if (n < 0) throw EOFException("It hung up"); at += n }
        return head to body
    }

    private fun packet(what: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).what() }.toByteArray()
    private fun DataOutputStream.string(s: String) { val b = s.toByteArray(); writeShort(b.size); write(b) }

    companion object {
        const val OFFLINE = "offline"
        const val ONLINE = "online"
        private const val STRANGE = "That isn\u2019t an MQTT broker"
        private const val CONNECT = 0x10
        private const val PUBLISH = 0x30
        private const val PUBACK = 0x40
        private const val SUBSCRIBE = 0x82
        private const val PING = 0xC0
        private const val DISCONNECT = 0xE0
        private const val CONNECT_MS = 10_000
        private const val ANSWER_MS = 15_000L
        private const val KEEP_ALIVE_S = 30
        private const val PING_MS = 20_000
        private const val LARGEST = 4 * 1024 * 1024

        /** Why the broker at [cfg] couldn't be reached or let go, in plain words. */
        fun reason(e: Throwable, cfg: MqttConfig): String {
            val causes = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(8).toList()
            val at = "${cfg.host}:${cfg.port}"
            causes.filterIsInstance<Refused>().firstOrNull()?.let { r ->
                return when (r.code) { 4, 5 -> "The broker didn\u2019t accept the username or password"; 3 -> "The broker is starting up or too busy"; else -> "The broker turned Harbour away (${r.code})" }
            }
            return when {
                causes.any { it is java.net.UnknownHostException } -> "Can\u2019t find ${cfg.host} on the network"
                causes.any { it is javax.net.ssl.SSLException } -> "The secure connection to $at failed. Check TLS and the broker\u2019s certificate."
                causes.any { it is java.net.ConnectException || it is java.net.NoRouteToHostException } -> "Nothing answered at $at"
                causes.any { it is TimeoutCancellationException || it is SocketTimeoutException } -> "$at took too long to answer"
                else -> causes.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) } ?: e.javaClass.simpleName
            }
        }
    }
}

/** How long to wait before trying the broker again: soon after a connection that had held, longer each time it doesn't. */
internal class Retry(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var tries = 0
    private var from = 0L

    fun connected() { from = now() }

    fun next(): Long {
        // One that lets go again within a minute counts as not having worked.
        if (from > 0 && now() - from >= STEADY_MS) tries = 0
        from = 0
        return STEPS[tries.coerceAtMost(STEPS.lastIndex)].also { tries++ }
    }

    companion object {
        val STEPS = listOf(1_000L, 2_000L, 5_000L, 15_000L)
        const val STEADY_MS = 60_000L
    }
}
