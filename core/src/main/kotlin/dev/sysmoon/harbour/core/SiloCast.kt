package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.UUID

/** Silo's remote control channel: a 4-byte length, then JSON. */
class CastLink(input: InputStream, private val output: OutputStream) {
    private val input = DataInputStream(input)
    private var giveUpAt = Long.MAX_VALUE

    /** Silo pings every few seconds, so a silent socket is not the only way to be kept waiting. */
    fun limit(ms: Long) { giveUpAt = System.nanoTime() + ms * 1_000_000 }

    fun send(type: String, payload: JSONObject? = null, key: String = type.toCamel()) {
        val o = JSONObject().put("type", type).put("v", VERSION)
        if (payload != null) o.put(key, payload)
        val body = o.toString().toByteArray()
        val n = body.size
        val frame = ByteArray(4 + n)
        for (i in 0..3) frame[i] = (n ushr (24 - 8 * i)).toByte()
        body.copyInto(frame, 4)
        synchronized(output) { output.write(frame); output.flush() }
    }

    /** The next message; answers pings on the way. */
    fun read(): JSONObject {
        while (true) {
            if (System.nanoTime() > giveUpAt) throw IOException("Silo took too long")
            val n = input.readInt()
            if (n !in 1..MAX_FRAME) throw IOException("Unexpected message size from Silo")
            val o = JSONObject(String(ByteArray(n).also(input::readFully)))
            if (o.optString("type") == "ping") send("pong") else return o
        }
    }

    companion object {
        const val VERSION = 2
        private const val MAX_FRAME = 1024 * 1024
        private fun String.toCamel() = split('_').mapIndexed { i, p -> if (i == 0) p else p.replaceFirstChar(Char::uppercaseChar) }.joinToString("")
    }
}

/** Who is sending, and to which server. */
data class CastSender(val deviceId: String, val deviceName: String, val serverUrl: String, val serverIdentity: String)
data class CastFilm(val contentId: String, val title: String, val position: Double, val profileId: String, val profileName: String)

class CastRefused(message: String) : Exception(message)

/**
 * Plays a film in Silo on a chosen profile at an exact position.
 *
 * Silo lends itself the profile for that film only. The order is: greet, offer
 * the profile, approve the code Silo shows us with our own sign-in, then launch.
 */
class SiloHandoff(private val link: CastLink, private val me: CastSender, private val approve: (code: String) -> Unit) {
    /** Once true, Silo has the film: a second way of starting it would only interrupt. */
    var launched = false
        private set

    fun play(film: CastFilm, limitMs: Long = 45_000) {
        link.limit(limitMs)
        val hello = expect("hello").getJSONObject("hello")
        if (VERSION_FIELD.let { hello.optJSONArray(it) }?.contains(CastLink.VERSION) != true) throw CastRefused("Silo on this TV needs an update")
        // Older versions of Silo don't say which server they're on, so there's no telling whether it's the right one.
        if (hello.optString("serverIdentity").isEmpty()) throw CastRefused("Silo on this TV needs an update")
        if (hello.optString("serverIdentity") != me.serverIdentity) throw CastRefused("Silo on this TV is signed in to a different server")
        // The TV may know the same server by another address. Silo wants the name that goes with the address we send,
        // and matches the two by the identity checked above.
        val server = serverId(me.serverUrl)
        link.send("hello", JSONObject().put("role", "phone").put("deviceName", me.deviceName).put("deviceId", me.deviceId)
            .put("serverId", server).put("serverIdentity", me.serverIdentity).put("supportedVersions", JSONArray().put(CastLink.VERSION))
            .put("features", JSONArray().put("close_reason").put("handoff_approved")).put("clientKind", "integration"))

        val request = UUID.randomUUID().toString()
        link.send("handoff_offer", JSONObject().put("requestId", request).put("serverId", server).put("serverURL", me.serverUrl)
            .put("serverIdentity", me.serverIdentity).put("profileId", film.profileId).put("profileName", film.profileName).put("title", film.title))
        while (true) {
            val m = expect("handoff_challenge", "handoff_ready")
            if (m.getString("type") == "handoff_ready") {
                if (m.getJSONObject("handoffReady").getString("requestId") == request) break else continue
            }
            val challenge = m.getJSONObject("handoffChallenge")
            if (challenge.getString("requestId") != request) continue
            approve(challenge.getString("userCode"))
            link.send("handoff_approved", JSONObject().put("requestId", request))
        }

        link.send("launch", JSONObject().put("serverId", server).put("playback", JSONObject().put("contentId", film.contentId)
            .put("startFromBeginning", film.position <= 0).apply { if (film.position > 0) put("resumePosition", film.position) }))
        launched = true
        // Stay until the film is really on screen; leaving earlier could hand the profile back.
        while (expect("state").getJSONObject("state").optString("contentId") != film.contentId) Unit
        runCatching { link.send("close") }
    }

    private fun expect(vararg types: String): JSONObject {
        while (true) {
            val m = link.read()
            when (m.optString("type")) {
                in types -> return m
                "error" -> throw CastRefused(m.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { "Silo refused" })
                "handoff_cancel" -> throw CastRefused(m.optJSONObject("handoffCancel")?.optString("message").orEmpty().ifEmpty { "Silo cancelled the hand-off" })
                "close" -> throw CastRefused("Silo closed the connection")
            }
        }
    }

    private fun JSONArray.contains(n: Int) = (0 until length()).any { optInt(it) == n }

    companion object {
        private const val VERSION_FIELD = "supportedVersions"

        /** Silo's name for a server: its address, encoded. */
        fun serverId(url: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(url.trim().trimEnd('/').toByteArray())
    }
}
