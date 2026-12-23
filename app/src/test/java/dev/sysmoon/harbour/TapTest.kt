package dev.sysmoon.harbour

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import dev.sysmoon.harbour.play.Tap
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Getting at the film, from a server that keeps its lines open as real ones do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class TapTest {
    private val film = ByteArray(3_000_000) { (it * 7 + it / 251).toByte() }
    private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    private val url = "http://127.0.0.1:${socket.localPort}/film"
    /** Which line, and what was asked for on it. */
    private val heard = CopyOnWriteArrayList<Pair<Int, String>>()
    @Volatile private var ranges = true
    @Volatile private var code = 0
    /** Sends this much and then nothing more for a while. */
    @Volatile private var stall = Int.MAX_VALUE

    @Before fun start() {
        Tap.film = url
        thread(isDaemon = true) {
            var lines = 0
            while (true) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                val line = ++lines
                thread(isDaemon = true) {
                    runCatching {
                        val input = c.getInputStream().buffered(); val out = c.getOutputStream().buffered()
                        fun read(): String? { val b = StringBuilder(); while (true) { val n = input.read(); if (n < 0) return null; if (n == 10) return b.toString().trimEnd('\r'); b.append(n.toChar()) } }
                        while (true) {
                            val first = read() ?: break
                            val headers = generateSequence { read()?.takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                            val range = headers["range"]?.takeIf { ranges }?.removePrefix("bytes=")
                            heard += line to (if (first.startsWith("HEAD")) "HEAD" else headers["range"].orEmpty())
                            val from = range?.substringBefore('-')?.toInt() ?: 0
                            val to = range?.substringAfter('-')?.toIntOrNull()?.coerceAtMost(film.size - 1) ?: (film.size - 1)
                            when {
                                first.startsWith("HEAD") -> out.write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\n".toByteArray())
                                code > 0 -> out.write("HTTP/1.1 $code No\r\nContent-Length: 0\r\n\r\n".toByteArray())
                                from >= film.size -> out.write("HTTP/1.1 416 No\r\nContent-Range: bytes */${film.size}\r\nContent-Length: 0\r\n\r\n".toByteArray())
                                else -> {
                                    out.write("HTTP/1.1 ${if (range == null) "200 OK" else "206 Partial"}\r\n${if (range == null) "" else "Content-Range: bytes $from-$to/${film.size}\r\n"}Content-Length: ${to - from + 1}\r\n\r\n".toByteArray())
                                    out.write(film, from, minOf(to - from + 1, stall))
                                    if (stall < to - from + 1) { out.flush(); Thread.sleep(3_000) }
                                }
                            }
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    @After fun stop() { socket.close(); Tap.film = "" }

    private fun DataSource.take(n: Int): ByteArray { val b = ByteArray(n); var at = 0; while (at < n) { val r = read(b, at, n - at); if (r < 0) return b.copyOf(at); at += r }; return b }
    private fun asked() = heard.map { it.second }.filter { it != "HEAD" }
    private fun spec(at: Long, length: Long = C.LENGTH_UNSET.toLong()) = DataSpec.Builder().setUri(Uri.parse(url)).setPosition(at).setLength(length).build()
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { if (ok()) return; Thread.sleep(10) }; throw AssertionError("$what: $heard") }

    @Test fun `a start is one line, and never a whole film for the sake of its first page`() {
        val tap = Tap.Factory.createDataSource()
        assertEquals("all of it, though only a page was asked for", film.size.toLong(), tap.open(spec(0)))
        assertArrayEquals(film.copyOf(8_000), tap.take(8_000))
        assertEquals(film.size.toLong(), Tap.whole)
        tap.close()
        // The list of where everything is, at the end, and then the film itself.
        assertEquals(90_000L, tap.open(spec(film.size - 90_000L)))
        assertArrayEquals(film.copyOfRange(film.size - 90_000, film.size), tap.take(200_000))
        assertEquals(C.RESULT_END_OF_INPUT, tap.read(ByteArray(10), 0, 10))
        tap.close()
        tap.open(spec(8_000)); assertArrayEquals(film.copyOfRange(8_000, 508_000), tap.take(500_000)); tap.close()
        assertEquals(listOf("bytes=0-65535", "bytes=${film.size - 90_000}-", "bytes=8000-"), asked())
        assertEquals("the first page's line did for the next", listOf(1, 1), heard.filter { it.second != "HEAD" }.take(2).map { it.first })
        until("and there's another behind it") { heard.any { it.second == "HEAD" } }
    }

    @Test fun `a long beginning carries on into the next page by itself`() {
        val tap = Tap.Factory.createDataSource()
        tap.open(spec(0)); assertArrayEquals(film, tap.take(film.size + 5)); tap.close()
        assertEquals(listOf("bytes=0-65535", "bytes=65536-${film.size - 1}"), asked())
        heard.clear(); Tap.film = "something else"
        tap.open(spec(0)); assertArrayEquals(film.copyOf(70_000), tap.take(70_000)); tap.close()
        assertEquals("only films are begun like that", listOf(""), asked())
    }

    @Test fun `taken a few bytes at a time it's still all there, and only fetched in handfuls`() {
        var times = 0
        val tap = Tap.Factory.createDataSource().apply { addTransferListener(object : TransferListener {
            override fun onTransferInitializing(s: DataSource, d: DataSpec, n: Boolean) = Unit
            override fun onTransferStart(s: DataSource, d: DataSpec, n: Boolean) = Unit
            override fun onBytesTransferred(s: DataSource, d: DataSpec, n: Boolean, bytes: Int) { times++ }
            override fun onTransferEnd(s: DataSource, d: DataSpec, n: Boolean) = Unit
        }) }
        fun nibble(from: Int, most: Int): ByteArray { val all = java.io.ByteArrayOutputStream(); val b = ByteArray(40_000); var k = 0
            while (all.size() < most) { val r = tap.read(b, 0, if (++k % 900 == 0) b.size else 1 + k % 7); if (r < 0) break; all.write(b, 0, r) }; return all.toByteArray() }
        assertEquals(film.size.toLong(), tap.open(spec(0))); val got = nibble(0, 200_000); assertArrayEquals("over the first page and into the next", film.copyOf(got.size), got); tap.close()
        assertTrue("$times", times < 400)
        tap.open(spec(film.size - 30_000L)); assertArrayEquals(film.copyOfRange(film.size - 30_000, film.size), nibble(0, 90_000)); assertEquals(C.RESULT_END_OF_INPUT, tap.read(ByteArray(3), 0, 3)); tap.close()
        assertEquals(700L, tap.open(spec(900, 700))); assertArrayEquals(film.copyOfRange(900, 1_600), nibble(0, 5_000)); tap.close()
        tap.open(spec(50_000)); tap.read(ByteArray(3), 0, 3); tap.close(); tap.open(spec(90_000)); assertArrayEquals("nothing left over from the last", film.copyOfRange(90_000, 90_005), nibble(0, 1).copyOf(1) + film.copyOfRange(90_001, 90_005)); tap.close()
    }

    @Test fun `leaving is at once, and there's a line waiting`() {
        stall = 200_000
        val tap = Tap.Factory.createDataSource()
        tap.open(spec(8_000)); tap.take(100_000)
        until("a line is open") { heard.any { it.second == "HEAD" } }; Thread.sleep(150)
        val began = System.nanoTime()
        tap.close()
        assertTrue("it didn't wait for more", System.nanoTime() - began < 80_000_000)
        stall = Int.MAX_VALUE
        tap.open(spec(1_000_000)); assertArrayEquals(film.copyOfRange(1_000_000, 1_000_500), tap.take(500)); tap.close()
        // Hanging up shuts the waiting line too on this Java, though not on Android's, so which line it was says nothing here.
        assertEquals("asked for once", listOf("bytes=8000-", "bytes=1000000-"), asked())
        until("another, now that one's gone") { heard.count { it.second == "HEAD" } == 2 }
        Tap.ready(url); Tap.ready(url); Thread.sleep(150)
        assertEquals("one is enough", 2, heard.count { it.second == "HEAD" })
    }

    @Test fun `what can go wrong`() {
        val tap = Tap.Factory.createDataSource()
        assertEquals("nothing left isn't a fault", 0L, tap.open(spec(film.size.toLong()))); assertEquals(C.RESULT_END_OF_INPUT, tap.read(ByteArray(10), 0, 10)); tap.close()
        assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, (assertThrows(InvalidResponseCodeException::class.java) { tap.open(spec(film.size + 9L)) }.cause as androidx.media3.datasource.DataSourceException).reason); tap.close()
        ranges = false
        assertEquals("a server that only ever sends all of it", film.size - 1_000L, tap.open(spec(1_000))); assertArrayEquals(film.copyOfRange(1_000, 1_100), tap.take(100)); tap.close()
        ranges = true
        assertEquals(100L, tap.open(spec(500, 100))); assertArrayEquals(film.copyOfRange(500, 600), tap.take(900)); tap.close()
        code = 403
        assertEquals(403, assertThrows(InvalidResponseCodeException::class.java) { tap.open(spec(0)) }.responseCode); tap.close()
        socket.close(); Thread.sleep(50)
        Tap.film = ""
        val gone = DataSpec.Builder().setUri("http://127.0.0.1:9/film").build()
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, assertThrows(HttpDataSourceException::class.java) { tap.open(gone) }.reason); tap.close()
    }
}
