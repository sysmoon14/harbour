package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/** Something that isn't in Silo, and how asking for it is going. */
data class Wanted(
    val series: Boolean,
    /** Its number at TMDB, which is how Silo names what it hasn't got. */
    val tmdb: Int,
    val title: String,
    val year: Int = 0,
    val overview: String = "",
    val poster: String = "",
    val backdrop: String = "",
    /** Silo's one word for where it has got to. Empty when nobody has asked. */
    val state: String = "",
    /** Whether whoever is watching may ask for it now, and Silo's reason if not. */
    val can: Boolean = false,
    val reason: String = "",
    /** The request itself, and whether it is theirs. */
    val request: String = "",
    val mine: Boolean = false,
    /** What to open once it is here. */
    val library: String = "",
    /** Its length, kind and rating, once Silo has been asked for more. */
    val facts: String = "",
    val parts: List<Part> = emptyList(),
    /** The series that were asked for. */
    val asked: List<Int> = emptyList(),
    val load: Load? = null,
) {
    /** One series of a show. */
    data class Part(val number: Int, val episodes: Int, val got: Got, val asked: Boolean, val aired: Boolean)
    enum class Got { NONE, SOME, ALL }

    /** How the download server says it is going. */
    data class Load(val phase: String, val percent: Int?, val at: Long)

    val type get() = if (series) "series" else "movie"
    /** The same title, whichever answer it came in. */
    val id get() = "wish:$type:$tmdb"
    /** Somebody has asked, and it isn't over. */
    val coming get() = state in COMING
    /** Silo only takes one back until it has been handed on. */
    val withdrawable get() = mine && request.isNotEmpty() && (state == "pending" || state == "approved")
    /** The series that could still be asked for. */
    val left get() = parts.filter { it.got != Got.ALL && !it.asked && it.aired }

    /** Where it has got to, in a few words. A percentage goes stale if the server stops hearing. */
    fun going(now: Long): String = when (state) {
        "pending" -> "Waiting for a yes"
        "approved" -> "Waiting its turn"
        "processing" -> load?.takeIf { now - it.at < STALE_MS }.let {
            when (it?.phase) {
                null -> "On its way"
                "queued" -> "Waiting its turn"
                "paused" -> "Paused"
                "stalled" -> "Stuck for now"
                "importing" -> "Nearly here"
                "import_blocked" -> "Needs a hand in Silo"
                else -> if (it.percent == null) "Downloading" else "Downloading, ${it.percent}%"
            }
        }
        "partially_available" -> "Some of it is here"
        "available" -> "Ready to watch"
        "declined" -> "Turned down"
        "cancelled" -> "Taken back"
        "failed" -> "It didn't work"
        else -> ""
    }

    /** Why it can't be asked for, when that isn't because somebody has. */
    val refusal: String get() = when {
        can || coming -> ""
        reason == "quota_exceeded" -> "You've asked for as many as you can for now"
        reason == "requests_disabled" -> "Asking is switched off in Silo"
        reason == "already_available" -> "It's in Silo already"
        reason == "blocked" -> "This one can't be asked for"
        else -> "This one can't be asked for now"
    }

    /** How it looks among what a search found, or among what is on its [way]. */
    fun card(now: Long, way: Boolean = false): Card {
        val going = (if (way && series && asked.isNotEmpty() && asked.size < 4) "Series ${asked.sorted().joinToString(", ")} \u00b7 " else "") + going(now)
        return Card(id, CardKind.WISH, title, "Silo", meta = listOfNotNull(year.takeIf { it > 0 }?.toString(), going.ifEmpty { if (series) "Series" else "Film" }).joinToString(" \u00b7 "),
            hint = "OK tells you more", art = picture(backdrop.ifEmpty { poster }, SMALL), big = title, colour = 0xFF1B2F4A.toInt(), target = "$type/$tmdb",
            progress = load?.takeIf { state == "processing" && now - it.at < STALE_MS }?.percent?.let { it / 100f } ?: -1f,
            now = if (way) going else "", mark = if (way) Sign.NONE else if (coming) Sign.ASKED else Sign.WANT)
    }

    /** The body that asks for it: some of a show's series, or all there is of either. */
    fun ask(these: List<Int> = emptyList()): JSONObject = JSONObject().put("media_type", type).put("tmdb_id", tmdb).put("title", title).apply {
        if (year > 0) put("year", year)
        if (overview.isNotEmpty()) put("overview", overview)
        if (poster.isNotEmpty()) put("poster_path", poster)
        if (backdrop.isNotEmpty()) put("backdrop_path", backdrop)
        if (series && these.isNotEmpty()) put("seasons", JSONArray(these))
    }

    fun toJson(): JSONObject = JSONObject().put("media_type", type).put("tmdb_id", tmdb).put("title", title).put("year", year).put("poster_path", poster).put("backdrop_path", backdrop)
        .put("overview", overview).put("state", state).put("id", request).put("library_content_id", library).put("seasons", JSONArray(asked))

    companion object {
        /** A download's figures are only worth showing for so long. */
        const val STALE_MS = 10 * 60_000L
        const val SMALL = "w780"
        const val LARGE = "w1280"
        private val COMING = setOf("pending", "approved", "processing", "partially_available")

        @JvmField var PICTURES = "https://image.tmdb.org/t/p"

        /** TMDB's own pictures, which is all Silo knows for something it hasn't got. */
        fun picture(path: String, size: String) = if (path.startsWith("/") && !path.startsWith("//")) "$PICTURES/$size$path" else ""

        /** What a search found that isn't here. */
        fun found(o: JSONObject): List<Wanted> = objects(o, "results").filter { it.optString("availability") == "missing" }.mapNotNull(::of)

        /** Silo's answer about one title, with everything it knows. [today] decides which series have begun. */
        fun detail(o: JSONObject, today: LocalDate): Wanted? = of(o)?.copy(
            facts = listOfNotNull(
                o.optInt("runtime").takeIf { it > 0 }?.let { SiloCards.span(it * 60.0) },
                o.text("content_rating").takeIf { it.isNotEmpty() },
                o.optJSONArray("genres")?.let { g -> (0 until minOf(2, g.length())).map(g::getString) }?.takeIf { it.isNotEmpty() }?.joinToString(", "),
            ).joinToString(" \u00b7 "),
            parts = objects(o, "seasons").map { s ->
                Part(s.optInt("season_number"), s.optInt("episode_count"), when (s.optString("availability")) { "available" -> Got.ALL; "partial" -> Got.SOME; else -> Got.NONE }, s.optBoolean("requested"),
                    // One without a date might have been on, and Silo knows best.
                    aired = s.text("air_date").let { d -> d.isEmpty() || runCatching { LocalDate.parse(d) <= today }.getOrDefault(true) })
            }.filter { it.number > 0 })

        /** What whoever is watching has asked for, newest first. */
        fun mine(o: JSONObject): List<Wanted> = objects(o, "items").mapNotNull { r ->
            of(r)?.copy(state = r.text("state"), request = r.text("id"), mine = true, load = load(r.optJSONObject("download")), asked = r.optJSONArray("seasons").numbers())
        }

        fun list(json: String): List<Wanted> = mine(JSONObject().put("items", JSONArray(json)))
        fun json(all: List<Wanted>): String = JSONArray().apply { all.forEach { put(it.toJson()) } }.toString()

        private fun of(o: JSONObject): Wanted? {
            val id = o.optInt("tmdb_id")
            val type = o.optString("media_type")
            if (id <= 0 || (type != "movie" && type != "series") || o.text("title").isEmpty()) return null
            val r = o.optJSONObject("request") ?: JSONObject()
            return Wanted(type == "series", id, o.text("title"), o.optInt("year"), o.text("overview"), o.text("poster_path"), o.text("backdrop_path"),
                r.text("state"), r.optBoolean("requestable"), r.text("reason"), r.text("request_id"), r.optBoolean("requested_by_viewer"), o.text("library_content_id"), load = load(r.optJSONObject("download")))
        }

        private fun load(o: JSONObject?): Load? = o?.let { Load(it.optString("phase"), if (it.isNull("percent")) null else it.optInt("percent"), runCatching { Instant.parse(it.optString("updated_at")).toEpochMilli() }.getOrDefault(0L)) }
        private fun objects(o: JSONObject, key: String): List<JSONObject> = o.optJSONArray(key)?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() }.orEmpty()
        private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)
        private fun JSONArray?.numbers(): List<Int> = this?.let { a -> List(a.length()) { a.optInt(it) } }.orEmpty()
    }
}
