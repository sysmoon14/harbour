package dev.sysmoon.harbour.play

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.datasource.HttpUtil
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches the film. What the player comes with does that too, but has two waits in every skip and more in every start:
 * it reads on for a tenth of a second in case what it's leaving is nearly over, and then has to get through to the
 * server all over again. This hangs up at once. It begins with only the first page of the film, as the player always
 * looks somewhere else after that, and [ready] has a line open before it's needed, with another behind it for whatever
 * comes next.
 */
@UnstableApi
class Tap private constructor() : BaseDataSource(true) {
    object Factory : DataSource.Factory { override fun createDataSource() = Tap() }

    private var line: HttpURLConnection? = null
    private var stream: InputStream? = null
    private var asked: DataSpec? = null
    /** Where the next byte is in the film, how many more were asked for, and how many of those are in this answer. */
    private var at = 0L
    private var left = UNKNOWN
    private var page = UNKNOWN
    private var going = false
    /** What has come and not been taken. A film's index is read a few bytes at a time, and fetching it so took five times as long as it need. */
    private val hand = ByteArray(HAND)
    private var next = 0
    private var held = 0

    override fun getUri(): Uri? = asked?.uri

    override fun open(d: DataSpec): Long {
        transferInitializing(d)
        asked = d
        at = d.position
        left = ask(d, if (d.position == 0L && d.length == UNKNOWN && d.uri.toString() == film) PAGE else d.length)
        if (d.length != UNKNOWN) left = d.length
        going = true
        transferStarted(d)
        return left
    }

    /** Asks for [most] from where it has got to, or all there is. The answer is how much that would be. */
    private fun ask(d: DataSpec, most: Long): Long {
        taken()
        val c: HttpURLConnection
        val code = try {
            c = dial(d.uri.toString())
            line = c
            HttpUtil.buildRangeRequestHeader(at, most)?.let { c.setRequestProperty("Range", it) }
            c.responseCode
        } catch (e: IOException) { throw lost(e, d, HttpDataSourceException.TYPE_OPEN) }
        val range: String? = c.getHeaderField("Content-Range")
        if (code == 416 && at == HttpUtil.getDocumentSize(range)) { page = 0; hangUp(); return 0 }
        if (code !in 200..299) {
            val why = if (code == 416) DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) else null
            val said = c.headerFields.orEmpty()
            hangUp()
            throw InvalidResponseCodeException(code, null, why, said, d, ByteArray(0))
        }
        page = HttpUtil.getContentLength(c.getHeaderField("Content-Length"), range)
        try {
            val s = c.inputStream
            stream = s
            // It has sent all of it, whatever it was asked.
            if (code == 200 && at > 0) {
                var over = at
                while (over > 0) { val n = s.skip(over); if (n > 0) over -= n else if (s.read() >= 0) over-- else throw IOException("It ends before that") }
                if (page != UNKNOWN) page -= at
            }
        } catch (e: IOException) { throw lost(e, d, HttpDataSourceException.TYPE_OPEN) }
        // It'll be left before the end, and then something else wanted at once.
        if (page !in 0..PAGE) ready(d.uri.toString())
        val size = HttpUtil.getDocumentSize(range)
        if (size > 0 && d.uri.toString() == film) whole = size
        return if (code == 206 && size != UNKNOWN) size - at else page
    }

    override fun read(into: ByteArray, from: Int, most: Int): Int {
        if (most == 0) return 0
        if (next == held) {
            if (left == 0L) return C.RESULT_END_OF_INPUT
            // Large pieces go straight through.
            if (most >= HAND) return pull(into, from, if (left == UNKNOWN) most else minOf(most.toLong(), left).toInt()).also { if (it > 0) took(it) }
            next = 0
            held = pull(hand, 0, HAND).coerceAtLeast(0)
            if (held == 0) return C.RESULT_END_OF_INPUT
        }
        val n = minOf(most, held - next).let { if (left == UNKNOWN) it else minOf(it.toLong(), left).toInt() }
        if (n == 0) return C.RESULT_END_OF_INPUT
        hand.copyInto(into, from, next, next + n)
        next += n
        took(n)
        return n
    }

    private fun took(n: Int) { at += n; if (left != UNKNOWN) left -= n }

    /** The next of what is being sent, or the end. */
    private fun pull(into: ByteArray, from: Int, most: Int): Int {
        val d = asked ?: return C.RESULT_END_OF_INPUT
        // The end of the first page, and they do want the next.
        if (page == 0L) { hangUp(); ask(d, left); if (page == 0L) return C.RESULT_END_OF_INPUT }
        val n = try {
            stream!!.read(into, from, if (page == UNKNOWN) most else minOf(most.toLong(), page).toInt())
        } catch (e: IOException) { throw HttpDataSourceException.createForIOException(e, d, HttpDataSourceException.TYPE_READ) }
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (page != UNKNOWN) page -= n
        bytesTransferred(n)
        return n
    }

    override fun close() {
        hangUp()
        if (going) { going = false; transferEnded() }
    }

    private fun lost(e: IOException, d: DataSpec, doing: Int): IOException { page = UNKNOWN; hangUp(); return HttpDataSourceException.createForIOException(e, d, doing) }

    /** With nearly all of it read, the rest is let in, as the line can then be used again. */
    private fun hangUp() {
        if (page !in 0..PAGE) line?.disconnect()
        runCatching { stream?.close() }
        if (page in 0..PAGE && line != null) free()
        stream = null
        line = null
        page = UNKNOWN
        next = 0
        held = 0
    }

    companion object {
        private const val UNKNOWN = C.LENGTH_UNSET.toLong()
        /** What a film is and what's in it nearly always fits in this. */
        private const val PAGE = 64L * 1024
        private const val FRESH = 20_000L
        private const val HAND = 16 * 1024
        /** Where the film is. Anything else is fetched just as it's asked for. */
        @Volatile var film = ""
            set(v) { field = v; whole = 0 }
        /** How large it is, once that's known. */
        @Volatile var whole = 0L
            private set
        /** Lines open that nobody is using, as far as is known, and when there was last a new one. */
        private var spare = 0
        private var opened = 0L
        private var whose = ""

        @Synchronized private fun free() { spare++; opened = SystemClock.elapsedRealtime() }
        @Synchronized private fun taken() { if (spare > 0) spare-- }
        /** Servers don't leave them open for long. */
        @Synchronized private fun short(server: String): Boolean {
            if (server == whose && spare > 0 && SystemClock.elapsedRealtime() - opened < FRESH) return false
            whose = server; spare = 0; free()
            return true
        }

        private fun dial(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "HarbourTV")
            setRequestProperty("Accept-Encoding", "identity")
        }

        /** Gets through to the server that [url] is on, unless there's a line to it waiting already. */
        fun ready(url: String) {
            if (url.isEmpty()) return
            val server = URL(URL(url), "/").toString()
            if (!short(server)) return
            Thread({ runCatching { dial(server).run { requestMethod = "HEAD"; instanceFollowRedirects = false; responseCode; (errorStream ?: inputStream)?.close() } } }, "line").start()
        }
    }
}
