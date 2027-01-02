package dev.sysmoon.harbour.tv.data

import dev.sysmoon.harbour.tv.net.answer
import dev.sysmoon.harbour.tv.parse.M3uEntry
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import java.io.InputStream
import java.net.URLEncoder

/**
 * Xtream Codes JSON API (player_api.php). Fetches live channels only, unlike get.php,
 * whose M3U also carries every film and series episode (often 100k+ lines).
 *
 * Providers are inconsistent about types ("category_id": 12 vs "12", nulls, empty
 * strings), so everything is read leniently from JsonElements, one stream at a time.
 */
@OptIn(ExperimentalSerializationApi::class)
class XtreamClient(private val http: Call.Factory) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Account(val base: String, val username: String, val password: String) {
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun encPath(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        fun api(action: String? = null) =
            "$base/player_api.php?username=${enc(username)}&password=${enc(password)}" +
                (action?.let { "&action=$it" } ?: "")
        /** Username and password are path segments here: "a/b#c" must not end or split the path. */
        fun liveUrl(streamId: String, ext: String = "ts") =
            "$base/live/${encPath(username)}/${encPath(password)}/$streamId.$ext"
        val epgUrl get() = "$base/xmltv.php?username=${enc(username)}&password=${enc(password)}"
    }

    companion object {
        private val LIVE_URL = Regex("""^(.*)/live/([^/]+)/([^/]+)/([^/.]+)\.\w+$""")
        /** The same without "/live", as some playlists have it. */
        private val SHORT_URL = Regex("""^(https?://[^/]+)/([^/]+)/([^/]+)/\d+(?:\.\w+)?$""")
        private val TIMESHIFT_START = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")

        /** The account a live stream is played on, or null if it isn't an Xtream live URL. */
        fun account(liveUrl: String): Account? {
            val (base, user, pass) = (LIVE_URL.find(liveUrl) ?: SHORT_URL.find(liveUrl))?.destructured ?: return null
            fun plain(s: String) = java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
            return runCatching { Account(base, plain(user), plain(pass)) }.getOrNull()
        }

        /** What was on there can be asked for again. */
        fun replays(liveUrl: String) = LIVE_URL.matches(liveUrl)

        /**
         * Xtream catch-up ("timeshift") URL for a live stream URL, or null if it isn't an Xtream
         * live URL. [start] is given in the server's time zone, [minutes] is the programme length.
         */
        fun timeshiftUrl(liveUrl: String, start: Long, stop: Long, timezone: String?): String? {
            return timeshiftUrls(liveUrl, start, stop, timezone).firstOrNull()
        }

        /** The same, and then the other way that some servers want it asked for. Both ways, and the look at the clock in [clockZone], are from Tellie. */
        fun timeshiftUrls(liveUrl: String, start: Long, stop: Long, timezone: String?): List<String> {
            val (base, user, pass, id) = LIVE_URL.find(liveUrl)?.destructured ?: return emptyList()
            val zone = runCatching { java.time.ZoneId.of(timezone ?: "") }.getOrNull() ?: java.time.ZoneId.systemDefault()
            val startText = java.time.Instant.ofEpochMilli(start).atZone(zone).format(TIMESHIFT_START)
            val minutes = ((stop - start + 59_999) / 60_000).coerceAtLeast(1)
            return listOf("$base/timeshift/$user/$pass/$minutes/$startText/$id.ts",
                "$base/streaming/timeshift.php?username=$user&password=$pass&stream=$id&start=$startText&duration=$minutes")
        }

        /**
         * The zone a server's recordings go by. Many say one zone and keep their clock in another, so catch-up is an hour out. [local] is what its clock says and
         * [stamp] what that is in seconds since 1970. The zone it [says] is kept if they agree, as that knows when the clocks change.
         */
        internal fun clockZone(says: String?, local: String?, stamp: Long?): String? {
            val named = says?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() }
            val clock = local?.let { runCatching { java.time.LocalDateTime.parse(it.trim(), CLOCK).toEpochSecond(java.time.ZoneOffset.UTC) }.getOrNull() }
            if (clock == null || stamp == null) return says
            // To the quarter of an hour. A clock that's most of a day out is only wrong.
            val offset = Math.round((clock - stamp) / 900.0).toInt() * 900
            if (offset !in -12 * 3600..14 * 3600) return says
            return if (named?.rules?.getOffset(java.time.Instant.ofEpochSecond(stamp))?.totalSeconds == offset) says else java.time.ZoneOffset.ofTotalSeconds(offset).id
        }
        private val CLOCK = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }

    /** [grouped] is false when the panel sent no categories, so no entry has its group. */
    data class Live(val entries: List<M3uEntry>, val timezone: String?, val grouped: Boolean)

    /** Live channels as M3uEntry (shared import path with M3U), plus the server's time zone. */
    fun liveChannels(account: Account): Live {
        val timezone = checkAuth(account)
        val categories = open(account.api("get_live_categories")).use { readCategories(it) }
        val entries = open(account.api("get_live_streams")).use { readStreams(it, account, categories) }
        return Live(entries, timezone, grouped = categories.isNotEmpty())
    }

    /** Category id to name, in the provider's order: the group order users expect. */
    internal fun readCategories(input: InputStream): Map<String, String?> =
        objects(input).mapNotNull { o -> o.str("category_id")?.let { it to o.str("category_name") } }.toMap()

    internal fun readStreams(input: InputStream, account: Account, categories: Map<String, String?>): List<M3uEntry> {
        val rank = categories.keys.withIndex().associate { (i, id) -> id to i }
        return objects(input).mapNotNull { o ->
            val streamId = o.str("stream_id") ?: return@mapNotNull null
            if (o.str("stream_type")?.let { it != "live" && it != "created_live" } == true) return@mapNotNull null
            val category = o.str("category_id")
            (rank[category] ?: Int.MAX_VALUE) to M3uEntry(
                name = o.str("name")?.trim().orEmpty().ifEmpty { "Channel $streamId" },
                url = account.liveUrl(streamId),
                tvgId = o.str("epg_channel_id")?.trim()?.takeIf { it.isNotEmpty() },
                tvgName = null,
                logo = o.str("stream_icon")?.takeIf { it.startsWith("http") },
                group = categories[category],
                number = o.str("num")?.toIntOrNull(),
                catchupDays = o.str("tv_archive_duration")?.toIntOrNull()?.takeIf { o.str("tv_archive") == "1" },
            )
        }.toList()
            .sortedBy { it.first } // stable: keeps the provider's order within each group
            .map { it.second }
    }

    /**
     * The objects of a JSON list, read one at a time: 50,000 streams as one tree took more memory
     * than some TV boxes give an app. Some panels return {} or {"user_info":...} instead of [] when
     * empty or unauthorised; that comes through as one object without the fields we look for.
     */
    private fun objects(input: InputStream): Sequence<JsonObject> =
        json.decodeToSequence<JsonElement>(input).mapNotNull { it as? JsonObject }

    /**
     * player_api.php with no action returns user_info; auth failures come back as status/auth 0.
     * Returns the zone it keeps, which catch-up URLs are expressed in.
     */
    private fun checkAuth(account: Account): String? {
        val info = open(account.api()).use { json.decodeFromStream<JsonElement>(it) }.obj()
            ?: error("Xtream server didn't return account info — check the server URL")
        val user = info["user_info"]?.obj() ?: error("Xtream login failed — check username and password")
        if (user.str("auth") == "0") error("Xtream login failed — check username and password")
        user.str("status")?.let { status ->
            if (!status.equals("Active", ignoreCase = true)) error("Xtream account status: $status")
        }
        return zoneIn(info)
    }

    private fun zoneIn(info: JsonObject): String? {
        val server = info["server_info"]?.obj() ?: return null
        return clockZone(server.str("timezone")?.takeIf { it.isNotBlank() }, server.str("time_now"), server.str("timestamp_now")?.toLongOrNull())
    }

    /** How many streams an account has going, of how many it may have ([allowed] 0: no limit, or it doesn't say). */
    data class Usage(val inUse: Int, val allowed: Int) {
        override fun toString() = if (allowed > 0) "$inUse of $allowed" else "$inUse"
    }

    /** What the provider says about the connections in use, or null if it doesn't. */
    suspend fun usage(account: Account): Usage? = call(account.api()).answer { body(it, account.api()).use(::readUsage) }

    /** The zone that the server behind a playlist's [account] keeps, as the playlist itself can't say. Null if the server doesn't either. */
    suspend fun zone(account: Account): String? = call(account.api()).answer { r -> body(r, account.api()).use { json.decodeFromStream<JsonElement>(it) }.obj()?.let(::zoneIn) }

    internal fun readUsage(input: InputStream): Usage? {
        val user = objects(input).firstOrNull()?.get("user_info")?.obj() ?: return null
        val inUse = user.str("active_cons")?.toIntOrNull() ?: return null
        return Usage(inUse, user.str("max_connections")?.toIntOrNull() ?: 0)
    }

    private fun open(url: String): InputStream {
        return body(call(url).execute(), url)
    }

    private fun call(url: String) = http.newCall(Request.Builder().url(url).header("User-Agent", ChannelRepository.USER_AGENT).build())

    private fun body(response: Response, url: String): InputStream {
        if (!response.isSuccessful) {
            response.close()
            error("HTTP ${response.code} from ${ChannelRepository.redact(url)}")
        }
        return response.body!!.byteStream()
    }

    private fun JsonElement.obj(): JsonObject? = runCatching { jsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
}
