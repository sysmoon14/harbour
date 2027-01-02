package dev.sysmoon.harbour.link

import dev.sysmoon.harbour.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.URL

/** [said] is what came with it, when that was asked for. [again] is how many seconds they'd like to be left alone for, if they said. */
class HttpFailure(val code: Int, message: String, val said: String = "", val again: Int = 0) : IOException(message)

/** The few HTTP calls the app makes, on the platform's own client. Never call from the main thread. */
object Net {
    private const val AGENT = "HarbourTV/" + BuildConfig.VERSION_NAME

    fun open(url: String, headers: Map<String, String> = emptyMap(), readTimeout: Int = 12_000, follow: Boolean = true): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            this.readTimeout = readTimeout
            instanceFollowRedirects = follow
            setRequestProperty("User-Agent", AGENT)
            headers.forEach(::setRequestProperty)
        }

    /** [once] is for what mustn't be heard twice. Otherwise, with a line that turns out to have been hung up, it's sent again without a word to anybody. */
    fun text(url: String, headers: Map<String, String> = emptyMap(), body: JSONObject? = null, follow: Boolean = true, method: String? = null, readTimeout: Int = 12_000, why: Boolean = false, once: Boolean = false): String {
        val c = open(url, headers, readTimeout, follow)
        try {
            if (method != null) c.requestMethod = method
            if (body != null) {
                if (method == null) c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val all = body.toString().toByteArray()
                if (once) c.setFixedLengthStreamingMode(all.size)
                c.outputStream.use { it.write(all) }
            }
            if (c.responseCode !in 200..299) throw HttpFailure(c.responseCode, "${c.url.host} answered ${c.responseCode}", if (why) c.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty() else "", c.getHeaderFieldInt("Retry-After", 0))
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: HttpRetryException) {
            // It would have liked to send it again with a password. Being turned away is an answer like any other.
            throw HttpFailure(e.responseCode(), "${c.url.host} answered ${e.responseCode()}")
        } finally {
            c.disconnect()
        }
    }

    /** With [patience], in milliseconds, it's something that takes them a while and is only asked once. */
    fun json(url: String, headers: Map<String, String> = emptyMap(), body: JSONObject? = null, method: String? = null, patience: Int = 0, once: Boolean = patience > 0): JSONObject =
        text(url, headers, body, method = method, readTimeout = if (patience > 0) patience else 12_000, once = once).let { if (it.isBlank()) JSONObject() else JSONObject(it) }

    /** Sends [body] just as it is, and gives the answer. */
    fun send(url: String, type: String, body: ByteArray): String {
        val c = open(url, readTimeout = 20_000, follow = false)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", type)
            c.outputStream.use { it.write(body) }
            if (c.responseCode !in 200..299) throw HttpFailure(c.responseCode, "${c.url.host} answered ${c.responseCode}")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally { c.disconnect() }
    }

    /** Finds the way to whoever has [url] and leaves it open, whatever they say. Whatever is wanted from there next doesn't have to. */
    fun knock(url: String) {
        val c = open(url, follow = false)
        c.requestMethod = "HEAD"
        c.responseCode
        (c.errorStream ?: runCatching { c.inputStream }.getOrNull())?.close()
    }

    /** Throws unless [url] would answer, without reading what it says. */
    fun check(url: String, headers: Map<String, String>) {
        val c = open(url, headers, follow = false)
        try { if (c.responseCode !in 200..299) throw HttpFailure(c.responseCode, "${c.url.host} answered ${c.responseCode}") } finally { c.disconnect() }
    }

    /**
     * Fetches [url] into [to], carrying on from a partial file. [mayRun] is asked
     * before every chunk and may block; false gives up and keeps the partial file.
     */
    fun download(url: String, to: File, maxBytes: Long, headers: Map<String, String> = emptyMap(), follow: Boolean = true, hops: Int = 3, mayRun: () -> Boolean): Boolean {
        val part = File(to.path + ".part")
        if (!mayRun()) return false
        val have = part.length()
        val c = open(url, if (have > 0) headers + ("Range" to "bytes=$have-") else headers, readTimeout = 20_000, follow = follow)
        try {
            val code = c.responseCode
            if (code == 416) { part.delete(); return false }
            // Pictures often move from http to https, which the platform won't follow by itself. Never with a key attached.
            if (follow && hops > 0 && code in 301..308 && headers.isEmpty()) c.getHeaderField("Location")?.let {
                return download(URL(URL(url), it).toString(), to, maxBytes, hops = hops - 1, mayRun = mayRun)
            }
            if (code !in 200..299) throw HttpFailure(code, "${c.url.host} answered $code")
            val resumed = code == 206
            var size = if (resumed) have else 0L
            // Some servers don't say how long a picture is; then the end of the reply is the end of the file.
            val total = if (c.contentLengthLong < 0) -1L else size + c.contentLengthLong
            if (total > maxBytes) { part.delete(); return false }
            RandomAccessFile(part, "rw").use { out ->
                if (resumed) out.seek(have) else out.setLength(0)
                val chunk = ByteArray(64 * 1024)
                c.inputStream.use { input ->
                    while (true) {
                        if (!mayRun()) return false
                        val n = input.read(chunk)
                        if (n < 0) break
                        size += n
                        if (size > maxBytes) { out.setLength(0); return false }
                        out.write(chunk, 0, n)
                    }
                }
            }
            return (total < 0 || size == total) && part.renameTo(to)
        } finally {
            c.disconnect()
        }
    }
}
