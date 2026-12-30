package dev.sysmoon.harbour.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A WebSocket, as much of one as Home Assistant and Music Assistant need: text
 * and bytes both ways, pings answered. One thread reads; any thread may send.
 */
class Wire private constructor(private val socket: Socket) : Closeable {
    private val from = DataInputStream(socket.getInputStream().buffered(16 * 1024))
    private val to = socket.getOutputStream()
    private val random = SecureRandom()

    /** What came: words, or bytes that aren't. */
    class Message(val words: Boolean, val body: ByteArray)

    fun send(text: String) = frame(TEXT, text.toByteArray())
    fun send(bytes: ByteArray) = frame(BINARY, bytes)

    /** The next message as words, or null once the other end has said goodbye. */
    fun receive(): String? = next()?.let { String(it.body) }

    /** The next message, or null once the other end has said goodbye. */
    fun next(): Message? {
        var words = true
        val whole = ByteArrayOutputStream()
        while (true) {
            val head = from.readUnsignedByte()
            val size = from.readUnsignedByte()
            if (size and 0x80 != 0) throw IOException("A server never masks")
            val length = when (size) { 126 -> from.readUnsignedShort().toLong(); 127 -> from.readLong(); else -> size.toLong() }
            if (length < 0 || whole.size() + length > MOST) throw IOException("Too long a message")
            val body = ByteArray(length.toInt()).also(from::readFully)
            when (head and 0x0F) {
                0, TEXT, BINARY -> {
                    if (head and 0x0F != 0) words = head and 0x0F == TEXT
                    if (head and 0x80 != 0 && whole.size() == 0) return Message(words, body)
                    whole.write(body); if (head and 0x80 != 0) return Message(words, whole.toByteArray())
                }
                PING -> frame(PONG, body)
                CLOSE -> return null
            }
        }
    }

    private fun frame(kind: Int, body: ByteArray) {
        val mask = ByteArray(4).also(random::nextBytes)
        val out = ByteArrayOutputStream(body.size + 14)
        out.write(0x80 or kind)
        when {
            body.size < 126 -> out.write(0x80 or body.size)
            body.size < 65536 -> { out.write(0x80 or 126); out.write(body.size shr 8); out.write(body.size) }
            else -> { out.write(0x80 or 127); for (s in 56 downTo 0 step 8) out.write((body.size.toLong() shr s).toInt()) }
        }
        out.write(mask)
        for (i in body.indices) out.write(body[i].toInt() xor mask[i and 3].toInt())
        synchronized(to) { out.writeTo(to); to.flush() }
    }

    /** Says goodbye, as some servers note it down when nobody does. [close] still has to follow. */
    fun leave() = frame(CLOSE, byteArrayOf(3, -24))

    /** Also ends a [receive] that is waiting on another thread. */
    override fun close() = socket.close()

    companion object {
        private const val TEXT = 1
        private const val BINARY = 2
        private const val CLOSE = 8
        private const val PING = 9
        private const val PONG = 10
        private const val MOST = 16L * 1024 * 1024

        /** [address] is the ordinary http or https one. Home Assistant pings every minute, so [quietMs] of nothing means the line is dead. */
        fun open(address: String, path: String, quietMs: Int = 90_000): Wire {
            val at = URI(address)
            val secure = at.scheme.equals("https", ignoreCase = true)
            val port = if (at.port > 0) at.port else if (secure) 443 else 80
            var socket = Socket()
            try {
                socket.connect(InetSocketAddress(at.host, port), 5_000)
                socket.soTimeout = 12_000
                socket.tcpNoDelay = true
                if (secure) socket = ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, at.host, port, true) as SSLSocket).apply {
                    sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    startHandshake()
                }
                val key = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })
                val host = if (at.port > 0) "${at.host}:${at.port}" else at.host
                socket.getOutputStream().run {
                    write("GET ${at.rawPath.orEmpty().trimEnd('/')}$path HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n".toByteArray())
                    flush()
                }
                val wire = Wire(socket)
                val answer = wire.lines()
                val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                if (answer.first().split(' ').getOrNull(1) != "101" || answer.none { it.startsWith("sec-websocket-accept:", ignoreCase = true) && it.substringAfter(':').trim() == accept })
                    throw IOException("${at.host} answered ${answer.first()}")
                socket.soTimeout = quietMs
                return wire
            } catch (e: Exception) {
                socket.close()
                throw e
            }
        }
    }

    private fun lines(): List<String> {
        val all = ArrayList<String>()
        while (all.size < 100) {
            val line = StringBuilder()
            while (true) { val b = from.readUnsignedByte(); if (b == 10) break; if (b != 13) line.append(b.toChar()); if (line.length > 8192) throw IOException("Not a web server") }
            if (line.isEmpty()) return all.ifEmpty { throw IOException("Not a web server") }
            all += line.toString()
        }
        throw IOException("Not a web server")
    }
}
