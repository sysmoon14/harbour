package dev.sysmoon.harbour.tv.net

import okhttp3.Call
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** The way round isn't there, which says nothing about wherever somebody was going. [away]: the door itself couldn't be got through, rather than there being nothing behind it. */
class Shut(message: String, val away: Boolean = false) : IOException(message)

/**
 * Another way out to the internet than the one everything else here takes: a [Door] on this network, which passes on whatever is said
 * through it. A TV's is Harbour channels, and that has one of its own into its VPN.
 *
 * Nothing goes the usual way instead when the door is shut. The names of places aren't even looked up on this side, as that would tell
 * the very people it's meant to go round. What's on this network already is reached as ever.
 */
class Detour(private val door: () -> Door) {
    /** Where it is, and what it wants to hear. */
    class Door(val host: String, val port: Int, val pass: String)

    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true)
        // Not by way of any other proxy the TV has been told about.
        .proxy(Proxy.NO_PROXY).dns(Names).socketFactory(object : SocketFactory() {
            override fun createSocket(): Socket = Line()
            override fun createSocket(host: String, port: Int) = createSocket().apply { connect(InetSocketAddress.createUnresolved(host, port)) }
            override fun createSocket(host: String, port: Int, from: InetAddress?, fromPort: Int) = createSocket(host, port)
            override fun createSocket(host: InetAddress, port: Int) = createSocket().apply { connect(InetSocketAddress(host, port)) }
            override fun createSocket(host: InetAddress, port: Int, from: InetAddress?, fromPort: Int) = createSocket(host, port)
        }).build()

    /** A line to [host], by way of the door whatever it is. */
    fun line(host: String, port: Int, timeout: Int): Socket = Line().apply { connect(InetSocketAddress.createUnresolved(host, port), timeout) }

    private inner class Line : Socket() {
        override fun connect(to: SocketAddress) = connect(to, 0)
        override fun connect(to: SocketAddress, timeout: Int) {
            to as InetSocketAddress
            if (to.address?.let(::near) == true) return super.connect(to, timeout)
            try { round(to.hostString, to.port, if (timeout > 0) timeout else PATIENCE_MS) } catch (e: IOException) { runCatching { close() }; throw e }
        }

        private fun round(host: String, port: Int, timeout: Int) {
            val at = door()
            try { super.connect(InetSocketAddress(at.host, at.port), minOf(timeout, DOOR_MS)) } catch (e: IOException) { throw Shut("${at.host} isn\u2019t answering", away = true) }
            val was = soTimeout
            soTimeout = timeout
            val where = if (':' in host) "[$host]:$port" else "$host:$port"
            val said = try {
                getOutputStream().write("CONNECT $where HTTP/1.1\r\nHost: $where\r\nProxy-Authorization: Bearer ${at.pass}\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                Head.read(getInputStream()) ?: throw Shut("${at.host} hung up", away = true)
            } catch (e: SocketTimeoutException) { throw SocketTimeoutException("$host took too long") }
            soTimeout = was
            when (said.first.split(' ').getOrNull(1)?.toIntOrNull()) {
                200 -> Unit
                502 -> throw if (said["X-Reason"] == "name") UnknownHostException(host) else ConnectException("$host can\u2019t be reached")
                504 -> throw SocketTimeoutException("$host took too long")
                407 -> throw Shut("${at.host} doesn\u2019t know this TV", away = true)
                503 -> throw Shut("The VPN isn\u2019t connected")
                else -> throw Shut("${at.host} said ${said.first}", away = true)
            }
        }
    }

    /** What's near is looked up as ever. The rest has something in the place of an address, of a kind that nothing is ever sent to. */
    private object Names : Dns {
        override fun lookup(hostname: String): List<InetAddress> = if (near(hostname)) Dns.SYSTEM.lookup(hostname) else {
            // Two names that seemed to be the same place might be taken for one, and share a line.
            val n = hostname.hashCode()
            listOf(InetAddress.getByAddress(hostname, byteArrayOf((240 or (n ushr 24 and 7)).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())))
        }
    }

    companion object {
        private const val PATIENCE_MS = 15_000
        /** It's on this network, or nearer. */
        private const val DOOR_MS = 4_000

        /** On this network, or this very machine. */
        fun near(a: InetAddress): Boolean = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.address.let { b ->
            // The two kinds Java leaves out: IPv6's own private addresses, and the ones Tailscale and the like give out.
            if (a is Inet6Address) b[0].toInt() and 0xfe == 0xfc else b[0].toInt() == 100 && b[1].toInt() and 0xc0 == 0x40
        }

        /** The same of a name, going by what it looks like, as looking it up would be to say it. */
        fun near(host: String): Boolean {
            val name = host.lowercase().trimEnd('.').removeSurrounding("[", "]")
            if (':' in name || NUMBERS.matches(name)) return runCatching { near(InetAddress.getByName(name)) }.getOrDefault(false)
            return '.' !in name || HOME.any(name::endsWith)
        }
        /** The BBC's and Sky's own pictures of what's on. Those aren't a TV provider's, and are had straight from them with the rest of what's theirs. */
        fun open(host: String): Boolean = host.lowercase().let { h -> OPEN.any { h == it || h.endsWith(".$it") } }
        private val OPEN = listOf("bbci.co.uk", "bbc.co.uk", "sky.com")
        private val NUMBERS = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        private val HOME = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localdomain")
    }
}

/** Goes [round] while there's a way round to take, and straight there when there isn't. Asked every time, as that can change. */
class Ways(private val straight: OkHttpClient, private val round: () -> OkHttpClient?) : Call.Factory {
    override fun newCall(request: Request): Call = (round() ?: straight).newCall(request)
}

/** The start of what's said over HTTP, up to the empty line: the first line, and what each of the others is called. */
class Head(val first: String, private val rest: Map<String, String>) {
    operator fun get(name: String): String? = rest[name.lowercase()]

    companion object {
        private const val MOST = 16 * 1024

        /** Not a byte more than that is read, as what follows is for somebody else. [begun] is what has been read of it already. Null if it stops part way, or makes no sense. */
        fun read(from: InputStream, begun: ByteArray = ByteArray(0)): Head? {
            val all = StringBuilder(String(begun, Charsets.ISO_8859_1))
            while (!all.endsWith("\r\n\r\n")) { val b = from.read(); if (b < 0 || all.length >= MOST) return null; all.append(b.toChar()) }
            val lines = all.trimEnd().split("\r\n")
            return Head(lines[0], lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() })
        }
    }
}
