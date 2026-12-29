package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.sysmoon.harbour.tv.Logs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream

/** Everything that comes in: the page and what it asks for, and Silo with its list, its guide and its channels. */
class Web(port: Int, private val kept: Kept, private val silo: Silo, private val streams: Streams, private val actions: Actions, private val visits: Visits) {
    private val server = HttpServer.create(InetSocketAddress(port), 64)
    val port: Int get() = server.address.port
    private var wrong = 0
    private var lockedUntil = 0L

    fun start() {
        server.executor = Executors.newFixedThreadPool(24) { Thread(it, "web").apply { isDaemon = true } }
        server.createContext("/") { x ->
            try { runBlocking { serve(x) } }
            // Whoever it was has gone.
            catch (e: IOException) { }
            catch (e: Exception) { Logs.w("Web", "Couldn't answer", e); runCatching { x.sendResponseHeaders(500, -1) } }
            finally { x.close() }
        }
        server.start()
    }

    fun stop() = server.stop(0)

    private suspend fun serve(x: HttpExchange) {
        val path = x.requestURI.path
        val reading = x.requestMethod == "GET" || x.requestMethod == "HEAD"
        when {
            path == "/health" -> x.say(200, "text/plain", "ok")
            path.startsWith("/silo/") -> if (reading) forSilo(x, path) else x.say(405, "text/plain", "")
            path.startsWith("/api") -> page(x, path.removePrefix("/api"))
            reading -> PAGES[path]?.let { (file, type) -> x.say(200, "$type; charset=utf-8", checkNotNull(javaClass.getResourceAsStream("/page/$file")) { "$file isn't in here" }.use { it.readBytes() }) } ?: x.say(404, "text/plain", "Not here")
            else -> x.say(405, "text/plain", "")
        }
    }

    // ---- Silo

    private suspend fun forSilo(x: HttpExchange, path: String) {
        val (token, what) = path.removePrefix("/silo/").let { it.substringBefore('/') to it.substringAfter('/', "") }
        if (!same(token, kept.now.token)) return x.say(404, "text/plain", "Not here")
        val head = x.requestMethod == "HEAD"
        when {
            what == "list.m3u" -> {
                val all = ready(x) ?: return
                if (!head) { visits.at["list"] = System.currentTimeMillis(); Logs.i("Silo", "Told of ${all.size} channels" + all.count { it.extra != null }.let { if (it > 0) ", $it of them for the football" else "" }) }
                x.say(200, "audio/x-mpegurl; charset=utf-8", silo.list(all, base(x) + "/silo/$token"))
            }
            what == "guide.xml" -> {
                val all = ready(x) ?: return
                if (!head) visits.at["guide"] = System.currentTimeMillis()
                val zip = "gzip" in x.requestHeaders.getFirst("Accept-Encoding").orEmpty()
                x.responseHeaders.apply { set("Content-Type", "application/xml; charset=utf-8"); if (zip) set("Content-Encoding", "gzip") }
                if (head) return x.sendResponseHeaders(200, -1)
                x.sendResponseHeaders(200, 0)
                (if (zip) GZIPOutputStream(x.responseBody, 1 shl 16) else x.responseBody).bufferedWriter().use { silo.guide(all, it) }
            }
            what.startsWith("play/") -> {
                val channel = silo.channel(what.removePrefix("play/")) ?: return x.say(404, "text/plain", "That channel isn't in the list any more")
                // Only a look, which shouldn't count as a stream that didn't work.
                if (head) return x.say(200, "video/mp2t", "")
                visits.at["play"] = System.currentTimeMillis()
                when (val a = streams.open(channel, x.requestHeaders.getFirst("User-Agent"))) {
                    is Streams.Answer.Go -> { x.responseHeaders.set("Location", a.url); x.say(302, "text/plain", "") }
                    // How a provider says that all its streams are taken. Silo tells whoever is watching just that, and leaves what's playing alone.
                    Streams.Answer.Full -> x.say(509, "text/plain", "Every stream the provider allows is in use")
                    Streams.Answer.Nothing -> x.say(502, "text/plain", "None of this channel's streams can be had just now")
                }
            }
            else -> x.say(404, "text/plain", "Not here")
        }
    }

    /** The channels, or why there's no list just now. A failed download has Silo keep what it has. */
    private suspend fun ready(x: HttpExchange): List<Told>? = try { silo.channels() } catch (e: NotReady) { x.responseHeaders.set("Retry-After", "60"); x.say(503, "text/plain", e.message.orEmpty()); null }

    /** Where Silo found this. */
    private fun base(x: HttpExchange): String {
        val host = x.requestHeaders.getFirst("Host")?.takeIf { HOST.matches(it) } ?: "${x.localAddress.address.hostAddress}:$port"
        return (if (x.requestHeaders.getFirst("X-Forwarded-Proto") == "https") "https://" else "http://") + host
    }

    // ---- The page

    private suspend fun page(x: HttpExchange, path: String) {
        val known = same(x.requestHeaders.getFirst("X-Key").orEmpty(), kept.now.key)
        if (!known && path != "/unlock") return x.json(401, error("Enter the PIN"))
        // Only a backup is ever big.
        val most = if (known) MOST else 1024
        val body = x.requestBody.readNBytes(most + 1)
        if (body.size > most) return x.json(413, error("That\u2019s too big"))
        val (status, answer) = try {
            val o = if (body.isEmpty()) JsonObject(emptyMap()) else Json.parseToJsonElement(String(body)) as? JsonObject ?: throw Said("That couldn\u2019t be read")
            if (path == "/unlock") unlock(o) else 200 to actions.route(path, o)
        } catch (e: Said) { 400 to error(e.message.orEmpty()) } catch (e: kotlinx.serialization.SerializationException) { 400 to error("That couldn\u2019t be read") }
        x.json(status, answer)
    }

    @Synchronized private fun unlock(o: JsonObject): Pair<Int, JsonObject> {
        val now = System.currentTimeMillis()
        if (now < lockedUntil) return 429 to error("Too many tries. Wait a minute.")
        val pin = (o["pin"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        if (same(pin, kept.now.pin)) { wrong = 0; return 200 to json("key" to kept.now.key) }
        if (++wrong >= 5) { wrong = 0; lockedUntil = now + 60_000 }
        return 401 to error("That isn\u2019t the PIN")
    }

    private fun error(message: String) = json("error" to message)
    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun HttpExchange.json(status: Int, of: kotlinx.serialization.json.JsonElement) = say(status, "application/json", of.toString())
    private fun HttpExchange.say(status: Int, type: String, body: String) = say(status, type, body.toByteArray())
    private fun HttpExchange.say(status: Int, type: String, body: ByteArray) {
        responseHeaders.apply { set("Content-Type", type); set("Cache-Control", "no-store"); set("X-Frame-Options", "DENY"); set("Referrer-Policy", "no-referrer") }
        if (requestMethod == "HEAD" || body.isEmpty()) return sendResponseHeaders(status, -1)
        sendResponseHeaders(status, body.size.toLong())
        responseBody.use { it.write(body) }
    }

    private companion object {
        const val MOST = 16 * 1024 * 1024
        val HOST = Regex("""[A-Za-z0-9.\-_\[\]:]+""")
        val PAGES = mapOf("/" to ("index.html" to "text/html"), "/page.css" to ("page.css" to "text/css"), "/page.js" to ("page.js" to "text/javascript"))
    }
}
