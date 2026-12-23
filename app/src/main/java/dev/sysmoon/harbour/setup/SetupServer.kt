package dev.sysmoon.harbour.setup

import android.content.Context
import android.util.Log
import dev.sysmoon.harbour.link.HttpFailure
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The page you open on your phone, so nothing is typed with a remote. It exists
 * only while the setup screen is showing, and needs the PIN on that screen.
 * Saved tokens are never sent back to the page.
 */
class SetupServer(private val context: Context) {
    val pin = "%04d".format(SecureRandom().nextInt(10_000))
    private val key = UUID.randomUUID().toString()
    private var wrong = 0
    private var lockedUntil = 0L
    @Volatile private var socket: ServerSocket? = null
    private val actions = SetupActions { socket?.isClosed != false }
    private val workers = Executors.newFixedThreadPool(3)

    fun start() {
        workers.execute {
            val s = runCatching { ServerSocket(PORT) }.getOrElse { Log.w("Harbour", "Setup page: ${it.message}"); return@execute }
            socket = s
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                workers.execute { runCatching { c.use(::serve) } }
            }
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        workers.shutdownNow()
    }

    private fun serve(c: Socket) {
        c.soTimeout = 10_000
        val input = BufferedInputStream(c.getInputStream())
        val (method, path) = (line(input) ?: return).split(' ').let { if (it.size < 2) return else it[0] to it[1].substringBefore('?') }
        var length = 0
        var given = ""
        while (true) {
            val h = line(input) ?: return
            if (h.isEmpty()) break
            val value = h.substringAfter(':').trim()
            when (h.substringBefore(':').lowercase()) {
                "content-length" -> length = value.toIntOrNull() ?: 0
                "x-key" -> given = value
            }
        }
        if (length !in 0..MAX_BODY) return reply(c, 413, "text/plain", "Too long".toByteArray())
        val body = ByteArray(length)
        var at = 0
        while (at < length) { val n = input.read(body, at, length - at); if (n < 0) return; at += n }

        if (method == "GET" && path == "/") return reply(c, 200, "text/html; charset=utf-8", context.assets.open("setup.html").use { it.readBytes() })
        val (status, answer) = try {
            if (path == "/api/unlock") unlock(JSONObject(String(body)))
            else if (given != key) 401 to error("Enter the PIN on the TV")
            else 200 to actions.route(path, if (length > 0) JSONObject(String(body)) else JSONObject())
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
    }
}
