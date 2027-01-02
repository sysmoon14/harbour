package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.net.Detour
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream

/** Everything that comes in: the page and what it asks for, and Silo with its list, its guide and its channels. */
class Web(port: Int, private val kept: Kept, private val silo: Silo, private val streams: Streams, private val actions: Actions, private val visits: Visits, private val vpn: Vpn, private val relay: Relay, private val tvs: ForTvs) {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 64)
    private val front = Front(port, { server.address.port }, { pass -> kept.guest(pass)?.also { visits.at["tv:" + it.id] = System.currentTimeMillis() } != null }, vpn::line)
    val port: Int get() = front.port
    private var wrong = 0
    private var lockedUntil = 0L

    fun start() {
        // A channel that's passed on keeps one of these for as long as somebody watches it.
        server.executor = Executors.newFixedThreadPool(64) { Thread(it, "web").apply { isDaemon = true } }
        server.createContext("/") { x ->
            try { runBlocking { serve(x) } }
            // To close it would be to say that it had come to an end. Java's server drops the line instead when it's thrown this.
            catch (e: Cut) { throw e }
            // Whoever it was has gone.
            catch (e: IOException) { }
            catch (e: Exception) { Logs.w("Web", "Couldn't answer", e); runCatching { x.sendResponseHeaders(500, -1) } }
            x.close()
        }
        server.start()
        front.start()
    }

    fun stop() { front.stop(); server.stop(0) }

    private suspend fun serve(x: HttpExchange) {
        val path = x.requestURI.path
        val reading = x.requestMethod == "GET" || x.requestMethod == "HEAD"
        when {
            path == "/health" -> x.say(200, "text/plain", "ok")
            path.startsWith("/silo/") -> if (reading) forSilo(x, path) else x.say(405, "text/plain", "")
            path.startsWith("/tv/") -> forTv(x, path.removePrefix("/tv/"))
            // It's signed, so it's only ever something that was given out here.
            path.startsWith("/through/") && reading -> passOn(x, path.removePrefix("/through/"), base(x))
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
                x.say(200, "audio/x-mpegurl; charset=utf-8", (base(x) + "/silo/$token").let { silo.list(all, it, picture(it)) })
            }
            what == "guide.xml" -> {
                val all = ready(x) ?: return
                if (!head) visits.at["guide"] = System.currentTimeMillis()
                val zip = "gzip" in x.requestHeaders.getFirst("Accept-Encoding").orEmpty()
                x.responseHeaders.apply { set("Content-Type", "application/xml; charset=utf-8"); if (zip) set("Content-Encoding", "gzip") }
                if (head) return x.sendResponseHeaders(200, -1)
                x.sendResponseHeaders(200, 0)
                val out = (if (zip) GZIPOutputStream(x.responseBody, 1 shl 16) else x.responseBody).bufferedWriter()
                // Closed properly, half a guide would pass for all of it.
                try { silo.guide(all, out, picture = picture(base(x) + "/silo/$token")); out.close() } catch (e: Exception) { Logs.w("Silo", "The guide broke off", e); throw Cut() }
            }
            what.startsWith("play/") -> {
                val channel = silo.channel(what.removePrefix("play/")) ?: return x.say(404, "text/plain", "That channel isn't in the list any more")
                // Only a look, which shouldn't count as a stream that didn't work.
                if (head) return x.say(200, "video/mp2t", "")
                visits.at["play"] = System.currentTimeMillis()
                // Without it no stream would work, which isn't to be held against any of them.
                if (vpn.on && !withContext(Dispatchers.IO) { vpn.up() }) return x.say(503, "text/plain", "The VPN isn't connected")
                when (val a = streams.open(channel, x.requestHeaders.getFirst("User-Agent"))) {
                    is Streams.Answer.Go -> { x.responseHeaders.set("Location", if (!vpn.on || a.straight || Detour.near(a.url.toHttpUrlOrNull()?.host.orEmpty())) a.url else relay.address(base(x) + "/silo/$token", a.url)); x.say(302, "text/plain", "") }
                    // How a provider says that all its streams are taken. Silo tells whoever is watching just that, and leaves what's playing alone.
                    Streams.Answer.Full -> x.say(509, "text/plain", "Every stream the provider allows is in use")
                    Streams.Answer.Nothing -> x.say(502, "text/plain", "None of this channel's streams can be had just now")
                }
            }
            what.startsWith("through/") -> passOn(x, what.removePrefix("through/"), base(x) + "/silo/$token")
            else -> x.say(404, "text/plain", "Not here")
        }
    }

    private fun passOn(x: HttpExchange, what: String, base: String) {
        val url = relay.find(what) ?: return x.say(404, "text/plain", "Not here")
        if (x.requestMethod == "HEAD") x.say(200, "application/octet-stream", "") else relay.pass(x, url, base)
    }

    // ---- The TVs that have their channels from Silo

    private suspend fun forTv(x: HttpExchange, what: String) {
        val tv = kept.guest(x.requestHeaders.getFirst("X-Tv").orEmpty()) ?: return x.say(401, "text/plain", "This TV hasn\u2019t been let in")
        visits.at["tv:" + tv.id] = System.currentTimeMillis()
        val zip = "gzip" in x.requestHeaders.getFirst("Accept-Encoding").orEmpty()
        val known = try {
            tvs.serve(x, what, picture(base(x))) { write ->
                x.responseHeaders.apply { set("Content-Type", if (what.endsWith(".xml")) "application/xml; charset=utf-8" else "application/json; charset=utf-8"); set("Cache-Control", "no-store"); if (zip) set("Content-Encoding", "gzip") }
                x.sendResponseHeaders(200, 0)
                // What's said a line at a time has to get there a line at a time.
                val out = (if (zip) GZIPOutputStream(x.responseBody, 1 shl 16, true) else x.responseBody).bufferedWriter()
                try { runBlocking { write(out) }; out.close() } catch (e: Exception) { Logs.w("Web", "For a TV", e); throw Cut() }
            }
        } catch (e: NotReady) { x.responseHeaders.set("Retry-After", "60"); return x.say(503, "text/plain", e.message.orEmpty()) } catch (e: Said) { return x.say(400, "text/plain", e.message.orEmpty()) }
        if (!known) x.say(404, "text/plain", "Not here")
    }

    /** Where Silo should go for a picture. While the VPN is on, that's here for a provider's own, so that nobody goes there without it. */
    private fun picture(base: String): (String) -> String = { url -> url.toHttpUrlOrNull()?.host.orEmpty().let { if (vpn.on && !Detour.near(it) && !Detour.open(it)) relay.address(base, url) else url } }

    /** The channels, or why there's no list just now. A failed download has Silo keep what it has. */
    private suspend fun ready(x: HttpExchange): List<Told>? = try { silo.channels() } catch (e: NotReady) { x.responseHeaders.set("Retry-After", "60"); x.say(503, "text/plain", e.message.orEmpty()); null }

    /** Where Silo found this. */
    private fun base(x: HttpExchange): String {
        val host = x.requestHeaders.getFirst("Host")?.takeIf { HOST.matches(it) } ?: "${x.localAddress.address.hostAddress}:$port"
        return (if (x.requestHeaders.getFirst("X-Forwarded-Proto") == "https") "https://" else "http://") + host
    }

    // ---- The page

    private suspend fun page(x: HttpExchange, path: String) {
        // A TV that goes through here, asking how that's going, or going through here no longer.
        if (path == "/way" || path == "/way/leave") {
            val tv = kept.guest(x.requestHeaders.getFirst("X-Tv").orEmpty()) ?: return x.json(401, error("This TV hasn\u2019t been let in"))
            if (path == "/way/leave") { if (x.requestMethod == "POST") kept.change { m -> m.copy(tvs = m.tvs - tv) }; return x.json(200, json()) }
            return x.json(200, vpn.standing.let { json("on" to vpn.on, "up" to (it.stage == Vpn.Stage.UP), "place" to it.place, "trouble" to it.trouble, "tv" to true) })
        }
        // What to ask of somebody who isn't in yet: to choose a PIN, or for the one there is, and where that might be found.
        if (path == "/hello") return x.json(200, kept.now.let { json("new" to it.pin.isEmpty(), "logged" to !it.chosen) })
        val known = same(x.requestHeaders.getFirst("X-Key").orEmpty(), kept.now.key)
        if (!known && path != "/unlock" && path != "/claim") return x.json(401, error("Enter the PIN"))
        // Only a backup is ever big.
        val most = if (known) MOST else 1024
        val body = x.requestBody.readNBytes(most + 1)
        if (body.size > most) return x.json(413, error("That\u2019s too big"))
        val (status, answer) = try {
            val o = if (body.isEmpty()) JsonObject(emptyMap()) else Json.parseToJsonElement(String(body)) as? JsonObject ?: throw Said("That couldn\u2019t be read")
            if (path == "/unlock") unlock(o) else if (path == "/claim") claim(x, o) else 200 to actions.route(path, o)
        } catch (e: Said) { 400 to error(e.message.orEmpty()) } catch (e: kotlinx.serialization.SerializationException) { 400 to error("That couldn\u2019t be read") }
        x.json(status, answer)
    }

    /** Choosing the first PIN. Another site's page can have a browser send things here, but not as JSON unless it's let, and nothing lets it. */
    private fun claim(x: HttpExchange, o: JsonObject): Pair<Int, JsonObject> = when {
        x.requestHeaders.getFirst("Content-Type").orEmpty().substringBefore(';').trim() != "application/json" -> 400 to error("That couldn\u2019t be read")
        kept.claim(o.text("pin").orEmpty()) -> 200 to json("key" to kept.now.key)
        else -> 401 to error("Somebody has chosen a PIN already. Reload, and enter it")
    }

    @Synchronized private fun unlock(o: JsonObject): Pair<Int, JsonObject> {
        val now = System.currentTimeMillis()
        if (now < lockedUntil) return 429 to error("Too many tries. Wait a minute.")
        if (kept.now.pin.isEmpty()) return 401 to error("Open the page of Harbour channels and choose a PIN first")
        val pin = o.text("pin").orEmpty()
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
