package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject

/** One of the TV's video decoders. What it doesn't limit is left empty or 0. */
data class Decoder(
    val codec: String, val name: String = "", val profiles: List<String> = emptyList(), val levels: List<Int> = emptyList(), val depths: List<Int> = emptyList(),
    val width: Int = 0, val height: Int = 0, val rate: Double = 0.0, val kbps: Int = 0,
)

/** The kinds of HDR that can be shown. [dolby] is each Dolby Vision profile with the highest level of it. */
data class Light(val hdr10: Boolean = false, val plus: Boolean = false, val hlg: Boolean = false, val dolby: Map<Int, Int> = emptyMap()) {
    val any get() = hdr10 || hlg || dolby.isNotEmpty()

    fun json(): JSONObject = JSONObject().put("hdr10", hdr10).put("hdr10_plus", plus).put("hlg", hlg)
        .put("dolby_vision_profiles", JSONArray(dolby.keys.sorted()))
        .apply { if (dolby.isNotEmpty()) put("dolby_vision_profile_levels", JSONArray(dolby.toSortedMap().map { (p, l) -> JSONObject().put("profile", p).put("max_level", l) })) }
}

/**
 * What this TV can show and play, in the words of Silo's playback protocol. The server
 * decides from this whether a film can come as it is, so it only ever says what is so.
 */
data class Skills(
    val decoders: List<Decoder>,
    /** Sound it can decode by itself. */
    val hears: Set<String>,
    /** Sound it can hand on untouched to a soundbar or receiver, and the most channels of it. */
    val passes: Map<String, Int> = emptyMap(),
    /** What the screen shows, or null if it wouldn't say. */
    val light: Light? = null,
    val tv: String = "", val maker: String = "", val android: String = "", val sdk: Int = 0, val version: String = "", val build: Int = 0,
) {
    private val videos get() = decoders.map { it.codec }.distinct()

    private fun passing() = JSONObject().put("passthrough_codecs", JSONArray(passes.keys)).put("spatializer_enabled", false).put("max_channels", passes.values.maxOrNull() ?: 0)
        .put("entries", JSONArray(passes.map { (codec, most) ->
            JSONObject().put("codec", codec).put("channel_counts", JSONArray((1..most).toList())).put("layouts", JSONArray(LAYOUTS.filter { it.second <= most }.map { it.first }))
        }))

    fun capabilities(): JSONObject = JSONObject()
        .put("video_evidence", "exact").put("audio_evidence", "exact")
        .put("codecs_video", JSONArray(videos)).put("codecs_video_hardware", JSONArray(videos))
        .put("codecs_audio", JSONArray(hears + passes.keys)).put("containers", JSONArray(FILES))
        .put("max_resolution", decoders.maxOfOrNull { it.height }.let { h -> if (h == null) "1080p" else if (h >= 4320) "4320p" else if (h >= 2160) "2160p" else if (h >= 1080) "1080p" else "720p" })
        .put("hdr", light?.any == true).put("hdr_details", (light ?: Light()).json()).put("audio_passthrough", passing())
        .put("video_decode", JSONArray(decoders.map { d ->
            JSONObject().put("codec", d.codec).put("hardware", true).apply {
                if (d.name.isNotEmpty()) put("decoder_name", d.name)
                if (d.profiles.isNotEmpty()) put("profiles", JSONArray(d.profiles))
                if (d.levels.isNotEmpty()) put("levels", JSONArray(d.levels))
                if (d.depths.isNotEmpty()) put("bit_depths", JSONArray(d.depths))
                if (d.width > 0) put("max_width", d.width).put("max_height", d.height)
                if (d.rate > 0) put("max_frame_rate", d.rate)
                if (d.kbps > 0) put("max_bitrate_kbps", d.kbps)
            }
        }))

    fun context(): JSONObject {
        val shown = (light ?: Light()).json()
        fun way(containers: List<String>, subtitles: JSONObject, claims: List<String>) = JSONObject().put("enabled", true).put("supported_on_device", true)
            .put("containers", JSONArray(containers)).put("video_codecs", JSONArray(videos)).put("audio_decode_codecs", JSONArray(hears)).put("audio_passthrough_codecs", JSONArray(passes.keys))
            .put("subtitles", subtitles).put("features", JSONArray()).put("auth_header_refresh", false).put("validated_claims", JSONArray(claims)).put("transformations", JSONArray())
        fun words() = JSONObject().put("embedded_text", false).put("sidecar_text", true).put("ass_styling", false).put("embedded_bitmap", false).put("sidecar_bitmap", false).put("font_attachments", false)
        fun inside(container: String, vararg codecs: String) = JSONObject().put("container", container).put("codecs", JSONArray(codecs)).put("track_identity", "container_track_id").put("ass_styling", false).put("font_attachments", false)
        return JSONObject().put("protocol_version", PROTOCOL).put("form_factor", "tv").put("app_version", version).put("app_build", build.toString())
            .put("device", JSONObject().put("platform", "android").put("os_version", android).put("manufacturer", maker).put("model", tv).put("platform_details", JSONObject().put("sdk_int", sdk.toString())))
            .put("output", JSONObject().put("hdr_details", shown).put("audio_passthrough", passing())
                .put("display", JSONObject().put("hdr_evidence", if (light == null) "unknown" else "exact").put("hdr_types", shown)))
            .put("deliveries", JSONObject()
                .put("original_http", way(FILES, words().put("embedded_text", true).put("embedded_bitmap", true)
                    .put("native_embedded", JSONArray().put(inside("mkv", "subrip", "ass", "hdmv_pgs_subtitle")).put(inside("mp4", "mov_text"))),
                    // Any sound in the file can be chosen here. Dolby Vision 8 and AV1's 10 are HDR10 or HLG underneath, for a screen without it.
                    listOf("client_selected_audio_track_v1", "client_dv8_base_layer_fallback_v1", "client_dv10_base_layer_fallback_v1")))
                .put("hls", way(listOf("hls", "mp4", "ts"), words(), emptyList())))
    }

    /** Completes a request to play, or to play some other way. */
    fun join(body: JSONObject): JSONObject = body.put("client_features", JSONArray(FEATURES)).put("client_capabilities", capabilities()).put("client_playback_context", context())

    companion object {
        const val PROTOCOL = 3
        private val FEATURES = listOf("playback_plan_v3", "neutral_playback_v3_contract_v1", "embedded_subtitles_v1", "layout_aware_passthrough", "seek_reanchor_v1", "output_display_evidence_v1", "direct_stream_resume_v1", "plan_source_duration_v1", "paused_timeout_v1")
        private val FILES = listOf("mkv", "webm", "mp4", "m4v", "mov", "ts", "m2ts", "avi")
        private val LAYOUTS = listOf("mono" to 1, "stereo" to 2, "5.1" to 6, "5.1(side)" to 6, "7.1" to 8)
    }
}
