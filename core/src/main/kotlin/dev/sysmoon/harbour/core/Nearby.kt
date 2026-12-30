package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.Base64

/**
 * What Silo's phone app and a TV say to each other over the home network. It's how the app finds the TVs it can send something
 * to, and it goes nowhere near Silo's server. Each thing said is its length, and then JSON that says what [kind] of thing it is.
 */
object Nearby {
    const val SERVICE = "_silocast._tcp"
    const val VERSION = 2
    /** Longer than anything there is to say. */
    private const val MOST = 1 shl 20

    /** What this TV can do that not every one can. The app hides what isn't here. */
    val CAN = listOf("multi_controller", "close_reason", "replace_confirmation", "presence", "handoff_approved", "context_actions_v1", "command_receipt_v1", "no_playback_speed")

    fun say(kind: String, what: JSONObject? = null): JSONObject = JSONObject().put("type", kind).put("v", VERSION).also { if (what != null) it.put(field(kind), what) }
    /** What came with it. */
    fun of(said: JSONObject): JSONObject = said.optJSONObject(field(said.optString("type"))) ?: JSONObject()
    /** "handoff_offer" comes with a "handoffOffer". */
    private fun field(kind: String) = kind.split('_').let { w -> w[0] + w.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercase) } }

    fun pack(o: JSONObject): ByteArray = o.toString().toByteArray().let { b -> byteArrayOf((b.size ushr 24).toByte(), (b.size ushr 16).toByte(), (b.size ushr 8).toByte(), b.size.toByte()) + b }

    /** The next thing said, or null once they've hung up. */
    fun read(from: InputStream): JSONObject? {
        val size = ByteArray(4)
        if (!fill(from, size, true)) return null
        val n = size.fold(0) { all, b -> all shl 8 or (b.toInt() and 0xFF) }
        if (n !in 1..MOST) throw IOException("something $n long")
        return ByteArray(n).let { fill(from, it, false); Strangers.json(String(it)) }
    }

    private fun fill(from: InputStream, into: ByteArray, ends: Boolean): Boolean {
        var at = 0
        while (at < into.size) {
            val n = from.read(into, at, into.size - at)
            if (n < 0) { if (ends && at == 0) return false; throw EOFException("cut off") }
            at += n
        }
        return true
    }

    /** What a server goes by here: its address, written another way. */
    fun id(url: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(url.trim().trimEnd('/').toByteArray())

    /** Whether they're the same server: at the same address, or by [mine] and [theirs], which each says of itself wherever it's reached. */
    fun same(id: String, theirs: String, url: String, mine: String): Boolean =
        id.isNotEmpty() && (id == id(url) || address(id).let { it != null && it == plain(url) }) || mine.isNotEmpty() && theirs.trim() == mine

    private fun address(id: String) = runCatching { String(Base64.getUrlDecoder().decode(id)) }.getOrNull()?.let(::plain)
    /** Capitals, and a port that needn't be said, make no difference. */
    private fun plain(url: String): String? = runCatching {
        val u = URI(url.trim().trimEnd('/'))
        val scheme = u.scheme.lowercase()
        val port = u.port.takeIf { it > 0 } ?: if (scheme == "https") 443 else 80
        "$scheme://${u.host.lowercase()}:$port${u.rawPath.orEmpty()}"
    }.getOrNull()

    /** Every account from before Silo had profiles has one called this. It says nothing about whose it is. */
    private const val EVERYONES = "default"
    /** Whether [profile] of the account called [user] is one of the account's here, which is [mine]. An older app doesn't say whose it is. */
    fun ours(profile: String, user: String, mine: String) = if (user.isEmpty() || mine.isEmpty()) profile != EVERYONES else user == mine

    /** Nothing's on. */
    fun idle(): JSONObject = state("", "Ready")

    /** What's on. The app wants to hear about all of these, even what this TV hasn't got. */
    fun state(content: String, title: String): JSONObject = JSONObject().put("title", title).put("isPlaying", false).put("isLoading", false).put("isBuffering", false)
        .put("currentTime", 0.0).put("duration", 0.0).put("audioTracks", JSONArray()).put("subtitleTracks", JSONArray()).put("qualityOptions", JSONArray()).put("activeQualityId", "auto")
        .put("isQualitySwitching", false).put("playbackSpeed", 1.0).put("videoGravity", "fit").put("hdrEnabled", false).put("supportsVideoGravity", false).put("supportsHDRToggle", false)
        .put("volume", 1.0).put("isMuted", false).put("hasNextEpisode", false).also { if (content.isNotEmpty()) it.put("contentId", content) }

    fun track(kind: String, id: Long, title: String, language: String): JSONObject = JSONObject().put("kind", kind).put("trackId", id).put("title", title).also { if (language.isNotEmpty()) it.put("detail", language) }

    /** Which of the film's subtitles the app means. It counts them in the order the library has them, and playing one counts those in files of their own first. */
    fun words(version: JSONObject, at: Int): Int? {
        val all = version.optJSONArray("subtitle_tracks") ?: return null
        val apart = (0 until all.length()).map { all.getJSONObject(it).optBoolean("external") }
        if (at !in apart.indices) return null
        return if (apart[at]) apart.take(at).count { it } else apart.count { it } + apart.take(at).count { !it }
    }
}

