package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject

/** Live TV in Silo's words: what this TV can be sent, how a session stands, and what it means when there isn't one. */
object SiloTv {
    /** Goes before Silo's id for a channel, where a [Stream] would have an address. */
    private const val PREFIX = "silo:"
    fun channel(url: String): String? = if (url.startsWith(PREFIX)) url.removePrefix(PREFIX) else null

    /** What Silo's live TV can do, from what it says of itself. An older one says nothing of what it hasn't heard of. */
    class Able(capabilities: JSONObject) {
        val live = capabilities.optBoolean("allowed") && capabilities.optString("state") == "available" && capabilities.optJSONArray("supported_modes").let { a -> (0 until (a?.length() ?: 0)).any { a!!.optString(it) == "live" } }
        /** The provider's stream just as it comes, which is the quickest to start and costs Silo nothing. */
        val direct = live && capabilities.optBoolean("live_direct")
        val hevc = live && capabilities.optBoolean("live_hevc")
    }

    /** What to send with a start: only what's so, as Silo goes by it. [mp2] is broadcast sound. Without [direct] it's in pieces, made to suit any TV. */
    fun skills(s: Skills, able: Able, mp2: Boolean, direct: Boolean): JSONObject {
        val by = s.decoders.associateBy { it.codec }
        val hevc = by["hevc"]?.takeIf { 10 in it.depths }
        val hears = s.hears + s.passes.keys
        val hdr = JSONArray(listOfNotNull(if (s.light?.hdr10 == true) "hdr10" else null, if (s.light?.hlg == true) "hlg" else null))
        val o = JSONObject()
        if (able.hevc && hevc != null) o.put("video_codecs", JSONArray(listOf("hevc"))).put("dynamic_ranges", hdr)
        (hevc ?: by["h264"])?.takeIf { it.width > 0 }?.let { o.put("max_width", it.width).put("max_height", it.height) }
        if (direct && able.direct) o.put("direct", JSONObject().put("video_codecs", JSONArray(listOfNotNull("h264".takeIf(by::containsKey), hevc?.codec, "mpeg2video".takeIf(by::containsKey))))
            .put("audio_codecs", JSONArray(listOf("aac" to ("aac" in hears), "aac_latm" to ("aac" in hears), "ac3" to ("ac3" in hears), "eac3" to ("eac3" in hears), "mp2" to mp2).filter { it.second }.map { it.first }))
            // A TV that takes broadcasts knows how to show their pictures, half the lines at a time.
            .put("dynamic_ranges", hdr).put("interlaced", true))
        return o
    }

    /** Why a channel wouldn't start, from the [type] of refusal and what's more exactly the matter with it. */
    fun refused(code: Int, type: String, more: String): Snag = when {
        type == "tv_stream_limit_reached" -> if (more.startsWith("conversion_")) Snag.STOPPED else Snag.FULL
        more == "repeating_clip" -> Snag.STOPPED
        type == "dependency_unavailable" || code >= 500 -> Snag.LATE
        code == 404 -> Snag.GONE
        else -> Snag.STOPPED
    }

    /** Why one that was on isn't any more. Silo says which of them a TV shouldn't start again by itself. */
    fun ended(reason: String): Snag = when (reason) {
        "stopped_by_admin", "outranked", "repeating_clip", "unsupported_source", "access_changed", "profile_changed", "signed_out" -> Snag.STOPPED
        else -> Snag.DROPPED
    }

    /** What a [session] that has ended ended with. */
    fun snag(session: JSONObject): Snag = session.optJSONObject("refusal")?.let { refused(0, it.optString("type"), it.optString("code")) } ?: ended(session.optString("end_reason"))

    /** The same of an answer that refused: its type, and the first of its errors' codes. */
    fun problem(said: String): Pair<String, String> = runCatching {
        JSONObject(said).let { o -> o.optString("type").substringAfterLast('/') to (o.optJSONArray("errors")?.optJSONObject(0)?.optString("code").orEmpty()) }
    }.getOrDefault("" to "")
}
