package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.data.Rows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.pow

/**
 * What everybody has been watching, from Silo's own record of it: nothing more is kept, here or on a TV. It takes an administrator's key that can only look. As that
 * can see what the whole house watches, it stays in here, and a TV is only told what goes with whoever is asking.
 */
class Viewing(private val kept: Kept, http: OkHttpClient = OkHttpClient()) {
    /** Where Silo is, and the key to it. */
    @Serializable
    data class Key(val url: String, val key: String)
    /** One sitting in front of a channel. */
    @Serializable
    data class Sitting(@SerialName("profile_id") val who: String = "", @SerialName("channel_id") val channel: String = "", @SerialName("started_at") val start: String = "", @SerialName("watched_seconds") val seconds: Double = 0.0, val programs: List<Seen> = emptyList())
    @Serializable
    data class Seen(val title: String = "", val from: String? = null, val seconds: Double = 0.0)
    @Serializable
    private data class Page(@SerialName("has_more") val more: Boolean = false, @SerialName("next_cursor") val next: String? = null)
    @Serializable
    private data class History(val items: List<Sitting> = emptyList(), val page: Page = Page())

    private val http = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).followRedirects(false).build()
    private val lock = Mutex()
    private class Known(val at: Long, val of: Key, val all: List<Sitting>)
    @Volatile private var known: Known? = null
    @Volatile private var tried = 0L
    /** Why it couldn't be read, the last time. */
    @Volatile var trouble: String? = null
        private set
    val at: Long? get() = known?.at

    /** Uses [key] at [url] from now on, once it has been seen to work. An empty one is to do without. */
    suspend fun use(url: String, key: String) {
        if (url.isBlank() && key.isBlank()) { kept.change { it.copy(viewing = null) }; known = null; trouble = null; return }
        val u = url.trim().trimEnd('/').let { if (it.isEmpty() || "://" in it) it else "http://$it" }
        if (u.toHttpUrlOrNull() == null) throw Said("Enter Silo\u2019s address, the one you open it at")
        // One that's kept isn't sent anywhere but where it was meant for.
        val k = Key(u, key.trim().ifEmpty { kept.now.viewing?.takeIf { it.url == u }?.key ?: throw Said("Enter the key as well") })
        try { read(k, most = 1) } catch (e: IOException) { throw Said(e.message ?: "Silo isn\u2019t answering there") }
        kept.change { it.copy(viewing = k) }
        known = null; tried = 0; trouble = null
    }

    /** The last few weeks of it, or nothing if that's not to be had. An hour old is new enough. */
    suspend fun recent(): List<Sitting> {
        val key = kept.now.viewing ?: return emptyList()
        fun fresh() = known?.takeIf { it.of == key && System.currentTimeMillis() - it.at in 0 until FRESH_MS }?.all
        fresh()?.let { return it }
        return lock.withLock {
            fresh()?.let { return it }
            val now = System.currentTimeMillis()
            if (now - tried !in 0 until AGAIN_MS) {
                tried = now
                try { known = Known(now, key, read(key, MOST)); trouble = null } catch (e: IOException) { trouble = e.message; Logs.w("Viewing", "${e.message}") }
            }
            known?.takeIf { it.of == key }?.all.orEmpty()
        }
    }

    private suspend fun read(key: Key, most: Int): List<Sitting> = withContext(Dispatchers.IO) {
        val base: HttpUrl = key.url.toHttpUrlOrNull() ?: throw IOException("Silo\u2019s address can\u2019t be right")
        val all = ArrayList<Sitting>()
        var next: String? = null
        do {
            val r = Request.Builder().url("${base.toString().trimEnd('/')}/api/v2/admin/tv/live/history?range=30d&limit=${minOf(most, 200)}" + (next?.let { "&cursor=" + URLEncoder.encode(it, "UTF-8") } ?: ""))
                .header("Authorization", "Bearer ${key.key}").header("User-Agent", Rows.USER_AGENT).build()
            val page = try { http.newCall(r).execute().use { a ->
                val body = a.body!!.string()
                when (a.code) {
                    200 -> try { json.decodeFromString(History.serializer(), body) } catch (e: IllegalArgumentException) { throw IOException("Whatever is there isn\u2019t Silo") }
                    401 -> throw IOException("Silo doesn\u2019t know that key")
                    403 -> throw IOException("That key can\u2019t read what has been watched. It has to be an administrator\u2019s, with admin:monitor:read")
                    404, 501 -> throw IOException("This Silo doesn\u2019t keep a record of live TV")
                    else -> throw IOException("Silo answered ${a.code}")
                }
            } } catch (e: IOException) { throw if (e.message.orEmpty().let { "ilo" in it || "key" in it }) e else IOException("Silo isn\u2019t answering there", e) }
            all += page.items
            next = page.page.next.takeIf { page.page.more }
        } while (next != null && all.size < most)
        all
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
        private const val FRESH_MS = 3_600_000L
        private const val AGAIN_MS = 5 * 60_000L
        private const val MOST = 2_000
        private const val ENOUGH = 300.0
        private const val NEAR_MIN = 90
        private fun time(s: String?): Instant? = s?.let { runCatching { Instant.parse(it) }.getOrNull() }

        /** The channels [who] tends to have on at about [now], the likeliest first, and the titles they've come back to. Twice on one day is only the once. */
        internal fun habits(all: List<Sitting>, who: String, now: ZonedDateTime): Pair<List<String>, List<String>> {
            val theirs = all.filter { it.who == who && it.seconds >= ENOUGH }.mapNotNull { s -> time(s.start)?.atZone(now.zone)?.let { s to it } }
            fun weekend(at: ZonedDateTime) = at.dayOfWeek.value >= 6
            class Tally { val days = HashSet<LocalDate>(); var points = 0.0 }
            val channels = HashMap<String, Tally>()
            for ((s, start) in theirs) {
                // It counts for as long as it was on, not only when it was put on.
                val since = Math.floorMod(now.toLocalTime().toSecondOfDay() / 60 - start.toLocalTime().toSecondOfDay() / 60, 24 * 60)
                val on = (s.seconds / 60).toInt()
                if (since > on + NEAR_MIN && 24 * 60 - since > NEAR_MIN) continue
                channels.getOrPut(s.channel, ::Tally).run { days += start.toLocalDate(); points += (if (weekend(start) == weekend(now)) 1.0 else 0.4) * 0.5.pow(abs(Duration.between(start, now).toDays()) / 14.0) }
            }
            val titles = HashMap<String, Tally>()
            for ((s, start) in theirs) for (p in s.programs) if (p.seconds >= ENOUGH && p.title.isNotBlank())
                titles.getOrPut(p.title.trim(), ::Tally).run { days += (time(p.from)?.atZone(now.zone) ?: start).toLocalDate(); points += 1 }
            fun best(of: Map<String, Tally>, most: Int) = of.entries.filter { it.value.days.size >= 2 }.sortedByDescending { it.value.points }.take(most).map { it.key }
            return best(channels, 6) to best(titles, 30)
        }
        val LONDON: ZoneId = ZoneId.of("Europe/London")
    }
}
