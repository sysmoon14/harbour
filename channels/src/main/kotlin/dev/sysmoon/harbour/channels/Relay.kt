package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpExchange
import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.net.Detour
import dev.sysmoon.harbour.tv.net.Shut
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Something was cut short, and whoever was getting it has to be able to tell. */
class Cut : IOException("It broke off")

/**
 * What Silo watches, passed on through the VPN. Silo knows nothing of that, so what it's given is an address here with the real one in it.
 * Each is signed, so this only ever fetches what it has itself given out. [key] is what they're signed with, which Silo never hears.
 */
class Relay(private val key: () -> String, private val way: () -> OkHttpClient?) {
    private var made: Pair<OkHttpClient, OkHttpClient>? = null
    /** Somebody is waiting for a picture. And what's on this network is never passed on, whatever a provider's playlist says, or wherever it sends us. */
    @Synchronized private fun brisk(c: OkHttpClient) = made?.takeIf { it.first === c }?.second ?: c.newBuilder().connectTimeout(9, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .addNetworkInterceptor { if (Detour.near(it.request().url.host)) throw IOException("That\u2019s on this network"); it.proceed(it.request()) }.build().also { made = c to it }

    /** Where [url] is to be had from here. What kind of thing it is stays at the end, as that's what some go by. */
    fun address(base: String, url: String): String {
        val kind = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").takeIf { it.length in 1..5 && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' } }
        return "$base/through/${sign(url)}/${B64.encodeToString(url.toByteArray())}/${if (kind != null) "it.$kind" else "it"}"
    }

    /** What an address of ours leads to, or null if it isn't one. */
    fun find(path: String): String? {
        val (sign, url) = path.split('/').takeIf { it.size == 3 } ?: return null
        val real = try { String(Base64.getUrlDecoder().decode(url)) } catch (e: IllegalArgumentException) { return null }
        return real.takeIf { MessageDigest.isEqual(sign(it).toByteArray(), sign.toByteArray()) }
    }

    private fun sign(url: String) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key().toByteArray(), algorithm)); B64.encodeToString(doFinal(url.toByteArray()).copyOf(18)) }

    /** Hands [x] what's at [url], for as long as they're both there. */
    fun pass(x: HttpExchange, url: String, base: String) {
        fun say(status: Int) = x.sendResponseHeaders(status, -1)
        val http = way()?.let(::brisk) ?: return say(503)
        val to = url.toHttpUrlOrNull() ?: return say(404)
        val ask = Request.Builder().url(to).header("Accept-Encoding", "identity")
        for (h in ASKED) x.requestHeaders.getFirst(h)?.let { ask.header(h, it) }
        val r = try { http.newCall(ask.build()).execute() } catch (e: IOException) {
            Logs.w(TAG, "${to.host}: ${e.message}")
            return say(if (e is Shut) 503 else 502)
        }
        r.use {
            if (!r.isSuccessful) return say(r.code)
            for (h in TOLD) r.header(h)?.let { x.responseHeaders.set(h, it) }
            x.responseHeaders.set("Cache-Control", r.header("Cache-Control") ?: "no-store")
            val body = r.body ?: return say(r.code)
            if (r.code == 200 && isPlaylist(r)) {
                val text = playlist(body.string(), r.request.url) { address(base, it) }.toByteArray()
                x.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl")
                x.sendResponseHeaders(200, text.size.toLong())
                return x.responseBody.write(text)
            }
            // Nothing in it is said differently from having no idea how long it is.
            x.sendResponseHeaders(r.code, body.contentLength().let { if (it == 0L) -1 else maxOf(it, 0) })
            if (body.contentLength() == 0L) return
            val from = body.byteStream()
            val b = ByteArray(64 * 1024)
            while (true) {
                val n = try { from.read(b) } catch (e: IOException) { Logs.w(TAG, "${to.host}: it broke off"); throw Cut() }
                if (n < 0) break
                x.responseBody.write(b, 0, n)
                x.responseBody.flush()
            }
            x.responseBody.close()
        }
    }

    private fun isPlaylist(r: Response) = r.body?.source()?.let { it.request(7) && it.peek().readUtf8(7) == "#EXTM3U" } == true

    companion object {
        private const val TAG = "Relay"
        private val B64 = Base64.getUrlEncoder().withoutPadding()
        private val ASKED = listOf("User-Agent", "Range", "Accept")
        private val TOLD = listOf("Content-Type", "Content-Range", "Accept-Ranges", "Last-Modified", "ETag")
        private val URI = Regex("""URI="([^"]*)"""")

        /** An HLS playlist, with everything it leads to had through here as well. [from] is where it was in the end. */
        internal fun playlist(text: String, from: HttpUrl, address: (String) -> String): String {
            fun there(said: String) = from.resolve(said)?.let { address(it.toString()) } ?: said
            return text.lines().joinToString("\n") { line ->
                if (line.startsWith("#")) URI.replace(line) { m -> "URI=\"${there(m.groupValues[1])}\"" } else if (line.isBlank()) line else there(line.trim())
            }
        }
    }
}
