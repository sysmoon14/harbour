package dev.sysmoon.harbour.setup

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Sealed
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Copies settings straight from one TV to another, encrypted with a key used
 * once. This room's controls stay as they are, and so does live TV, which one
 * TV can follow another for: see [dev.sysmoon.harbour.link.Follow].
 */
object Courier {
    @JvmField var PORT = 8771
    private val COPIED = listOf("ha.url", "ha.token", "ha.cameras", "ha.callers", "immich.url", "immich.key", "immich.picks", "faces.url", "tmdb.key", "scryer.url", "scryer.key", "music.url", "music.voices", "bg.mode", "bg.idle", "bg.art", "skin", "ha.plain")

    @Volatile var status = "Nothing copied yet"
        private set

    /** Waits up to three minutes for the other TV. */
    fun receive(key: String) {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(PORT))
        status = "Waiting for the other TV"
        Thread({
            val until = SystemClock.elapsedRealtime() + 3 * 60_000
            server.use {
                while (true) {
                    val left = until - SystemClock.elapsedRealtime()
                    if (left <= 0) { status = "Nothing arrived"; return@Thread }
                    server.soTimeout = left.toInt()
                    try {
                        status = server.accept().use { take(it, key) }
                        return@Thread
                    } catch (e: SocketTimeoutException) {
                        continue
                    } catch (e: Exception) {
                        // Someone without the key, or a dropped line: keep waiting for the right one.
                        Log.w("Harbour", "Copying settings", e)
                        status = "Still waiting. Last try: ${e.message}"
                    }
                }
            }
        }, "courier").start()
    }

    private fun take(socket: Socket, key: String): String {
        socket.soTimeout = 45_000
        val line = Sealed(socket.getInputStream(), socket.getOutputStream(), key, caller = false)
        val given = JSONObject(line.receive())
        val settings = given.getJSONObject("settings")
        Hub.prefs.edit().apply { for (k in COPIED) if (settings.has(k)) putString(k, settings.getString(k)) }.remove("bg.drawn.OWN").remove("bg.note.OWN").commit()
        val said = ArrayList<String>()
        if (settings.has("ha.token")) said += "Home Assistant"
        if (settings.has("immich.key")) said += "Immich"
        if (settings.has("scryer.key")) said += "Scryer"
        if (settings.has("music.voices")) said += "Music"
        val silo = given.optString("silo")
        if (silo.isEmpty() || Hub.silo.ready) line.send("{}") else {
            val code = Hub.silo.begin(silo)
            line.send(JSONObject().put("code", code.shown).toString())
            val answer = JSONObject(line.receive())
            // It's approved by now, so there's only Silo to wait for, and the other TV doesn't for long.
            val why = if (answer.optBoolean("approved")) Hub.silo.finish(code.copy(until = SystemClock.elapsedRealtime() + 30_000)) else answer.optString("why", "the sign-in wasn't approved")
            if (why == null) {
                said += "Silo"
                given.optString("profile").takeIf { it.isNotEmpty() }?.let { id -> Hub.main.post { Hub.silo.choose(id) } }
            } else said += "not Silo ($why)"
        }
        line.send(JSONObject().put("done", said.joinToString(", ")).toString())
        if (settings.has("immich.key")) Hub.backdrops.changeOwn() else Hub.backdrops.askAgain()
        Hub.main.post { Hub.house.restart(); if (settings.has("music.voices")) Hub.music.restart(); Hub.leaving.refresh(now = true); Hub.changed() }
        return "Copied: ${said.joinToString(", ")}"
    }

    /** Returns when the other TV has everything. */
    fun send(host: String, key: String): String {
        val to = InetAddress.getByName(host)
        require(to.isSiteLocalAddress || to.isLoopbackAddress) { "Settings only go to a TV on your own network" }
        val settings = JSONObject().apply { for (k in COPIED) Hub.prefs.getString(k, null)?.takeIf { it.isNotEmpty() }?.let { put(k, it) } }
        val silo = if (Hub.silo.ready) Hub.prefs.getString("silo.url", "").orEmpty() else ""
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(to, PORT), 5_000)
            socket.soTimeout = 45_000
            val line = Sealed(socket.getInputStream(), socket.getOutputStream(), key, caller = true)
            line.send(JSONObject().put("settings", settings).put("silo", silo).put("profile", Hub.silo.profile?.id.orEmpty()).toString())
            val code = JSONObject(line.receive()).optString("code")
            if (code.isNotEmpty()) {
                val answer = JSONObject()
                try { Hub.silo.approve(code); answer.put("approved", true) } catch (e: Exception) { answer.put("approved", false).put("why", e.message) }
                line.send(answer.toString())
            }
            "Copied: " + JSONObject(line.receive()).getString("done")
        }
    }
}
