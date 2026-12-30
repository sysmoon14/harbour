package dev.sysmoon.harbour.setup

import android.content.Context
import android.util.Log
import dev.sysmoon.harbour.link.Follow
import dev.sysmoon.harbour.link.HttpFailure
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The page you open on your phone, so nothing is typed with a remote. [SetupPage]
 * says when it exists. It needs the code on the set-up screen, which has [key] in
 * it, or the PIN there. Saved tokens are never sent back to the page.
 * When it isn't [open] there's no page: all it does is tell the TVs that follow this one how live TV is set up here.
 */
class SetupServer(private val context: Context, val key: String = UUID.randomUUID().toString(), val open: Boolean = true) {
    val pin = "%04d".format(SecureRandom().nextInt(10_000))
    private var wrong = 0
    private var lockedUntil = 0L
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var stopped = false
    private val actions = SetupActions { socket?.isClosed != false }
    /** Phones open a connection or two they may never use, so there are a few to spare. */
    private val workers = Executors.newFixedThreadPool(6)
    private val lines = ConcurrentHashMap.newKeySet<Socket>()

    fun start() {
        workers.execute {
            val s = listen() ?: return@execute
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                lines += c
                val taken = runCatching { workers.execute { try { serve(c) } catch (e: Exception) { } finally { shut(c) } } }.isSuccess
                // Closed as this one arrived. It is told so now, and not left waiting.
                if (!taken || s.isClosed) shut(c)
            }
        }
    }

    /** The page that was here a moment ago may still be letting go of the port, so one refusal isn't the end of it. */
    private fun listen(): ServerSocket? {
        var trouble: Exception? = null
        for (n in 1..50) {
            if (stopped) return null
            // Stopped in the middle of this, nobody else would close it.
            try { return ServerSocket(PORT).also { socket = it; if (stopped) it.close() } } catch (e: IOException) { trouble = e }
            try { Thread.sleep(100) } catch (e: InterruptedException) { return null }
        }
        Log.w("Harbour", "Setup page: ${trouble?.message}")
        return null
    }

    fun stop() {
        stopped = true
        runCatching { socket?.close() }
        workers.shutdownNow()
        lines.forEach(::shut)
    }

    private fun shut(c: Socket) { lines -= c; runCatching { c.close() } }

    private fun serve(c: Socket) {
        c.soTimeout = 10_000
        val input = BufferedInputStream(c.getInputStream())
        val (method, path) = (line(input) ?: return).split(' ').let { if (it.size < 2) return else it[0] to it[1].substringBefore('?') }
        var length = 0
        var given = ""
        var follower = ""
        while (true) {
            val h = line(input) ?: return
            if (h.isEmpty()) break
            val value = h.substringAfter(':').trim()
            when (h.substringBefore(':').lowercase()) {
                "content-length" -> length = value.toIntOrNull() ?: 0
                "x-key" -> given = value
                "x-follow" -> follower = value
            }
        }
        if (path == "/api/tv/copy") return if (Follow.knows(follower)) reply(c, 200, "application/json", Follow.copy().toByteArray()) else reply(c, 401, "application/json", "{}".toByteArray())
        if (!open) return reply(c, 401, "application/json", error("Set-up is closed on this TV").toString().toByteArray())
        // Only someone who is already in may send a picture, or a backup.
        if (length !in 0..if (given == key && path in LONG) MAX_LONG else MAX_BODY) return reply(c, 413, "text/plain", "Too long".toByteArray())
        val body = ByteArray(length)
        var at = 0
        while (at < length) { val n = input.read(body, at, length - at); if (n < 0) return; at += n }

        if (method == "GET") PAGES[path]?.let { (file, type) -> return reply(c, 200, "$type; charset=utf-8", context.assets.open(file).use { it.readBytes() }) }
        val (status, answer) = try {
            if (path == "/api/unlock") unlock(JSONObject(String(body)))
            else if (given != key) 401 to error("Enter the PIN on the TV")
            else 200 to actions.route(path, if (length > 0) JSONObject(String(body)) else JSONObject())
        } catch (e: Said) {
            400 to error(e.message.orEmpty())
        } catch (e: HttpFailure) {
            400 to error(if (e.code == 401 || e.code == 403) "That was refused. Check the token, key or PIN." else e.message.orEmpty())
        } catch (e: Exception) {
            400 to error("Couldn't connect: ${e.message}")
        }
        reply(c, status, "application/json", answer.toString().toByteArray())
    }

    @Synchronized private fun unlock(o: JSONObject): Pair<Int, JSONObject> {
        val now = System.currentTimeMillis()
        if (now < lockedUntil) return 429 to error("Too many tries. Wait a minute.")
        if (o.optString("pin") == pin) { wrong = 0; return 200 to JSONObject().put("key", key) }
        if (++wrong >= 5) { wrong = 0; lockedUntil = now + 60_000 }
        return 401 to error("That isn't the PIN on the TV")
    }

    private fun error(message: String) = JSONObject().put("error", message)

    private fun reply(c: Socket, status: Int, type: String, body: ByteArray) {
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n"
        c.getOutputStream().run { write(head.toByteArray()); write(body); flush() }
    }

    private fun line(input: InputStream): String? {
        val out = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return out.toString().trimEnd('\r')
            if (out.length > 8_000) return null
            out.append(b.toChar())
        }
    }

    companion object {
        @JvmField var PORT = 8770
        private const val MAX_BODY = 64 * 1024
        private const val MAX_LONG = 8 * 1024 * 1024
        private val LONG = setOf("/api/apps/upload", "/api/tv/restore")
        private val PAGES = mapOf("/" to ("setup.html" to "text/html"), "/games" to ("setup.html" to "text/html"), "/music" to ("setup.html" to "text/html"), "/live" to ("live.html" to "text/html"), "/page.css" to ("page.css" to "text/css"), "/page.js" to ("page.js" to "text/javascript"))
    }
}
