package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A choice of sound in a film. [index] is its place among the file's sound, which is how Silo knows it. */
data class Sound(val index: Int, val codec: String, val channels: Int, val language: String, val title: String = "", val preset: Boolean = false, val atmos: Boolean = false) {
    val label: String get() = listOf(Tongues.name(language).ifEmpty { title.ifEmpty { "Track ${index + 1}" } }, shape).filter { it.isNotEmpty() }.joinToString("  \u00b7  ") + if (aside) "  \u00b7  $title" else ""
    /** In a word, for when there's only room for one. */
    val brief: String get() = if (aside) title else if (atmos) "Atmos" else shape.ifEmpty { Tongues.name(language) }
    /** As it would be said to someone who only wants to know what there is. */
    val plain: String get() = if (aside) title else listOf(Tongues.name(language).ifEmpty { title.ifEmpty { "Track ${index + 1}" } }, if (atmos) "Atmos" else shape.replaceFirstChar(Char::lowercase)).filter { it.isNotEmpty() }.joinToString(", ")
    private val shape get() = when (channels) { 0 -> ""; 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$channels channels" }
    /** Someone talking over the film, rather than the film. */
    val aside get() = title.contains("comment", true) || title.contains("descri", true)
}

/** Subtitles for a film. [url] fetches them. [track] is the file's own number for them, when they can be shown straight from the file being played. */
data class Words(
    val id: String, val index: Int, val codec: String, val language: String, val title: String, val forced: Boolean, val deaf: Boolean,
    val url: String, val track: String, val embedded: Boolean, val hopeless: Boolean,
) {
    /** Nothing here can show them, so the server has to put them in the picture. */
    val burnt get() = track.isEmpty() && url.isEmpty()
    val name: String get() = Tongues.name(language).ifEmpty { title.ifEmpty { "Subtitles ${index + 1}" } }
    val note: String get() {
        // Files often say which is which only in the name they give them: "English (SDH)", "English (Commentary)".
        val tongue = Locale(Tongues.plain(language))
        val said = title.split('(', ')', '[', ']', '|', ',', '/').flatMap { it.split(" - ") }.map { it.trim() }
            .filter { t -> t.isNotEmpty() && t.length <= 32 && listOf(tongue.getDisplayLanguage(Locale.UK), tongue.getDisplayLanguage(tongue), language, name).none { it.equals(t, true) } && t.lowercase() !in DULL }
        val (sounds, rest) = said.partition { it.lowercase() in DEAF }
        val (parts, more) = rest.partition { it.equals("forced", true) }
        return (listOf(if (forced || parts.isNotEmpty()) "Foreign parts only" else "", if (deaf || sounds.isNotEmpty()) "With sounds described" else "") + (if (Tongues.plain(language).isEmpty()) emptyList() else more))
            .filter { it.isNotEmpty() }.distinct().joinToString("  \u00b7  ")
    }
    val label: String get() = listOf(name, note).filter { it.isNotEmpty() }.joinToString("  \u00b7  ")

    companion object {
        private val DEAF = setOf("sdh", "cc", "hi", "hearing impaired", "closed captions", "for the deaf and hard of hearing")
        /** Said of nearly all of them, or of how they're kept. */
        private val DULL = setOf("full", "regular", "normal", "default", "dialogue", "dialog", "subtitle", "subtitles", "full subtitles", "pgs", "sup", "srt", "subrip", "ass", "ssa", "vobsub", "utf-8", "text", "stripped")

        /** The ones there's any way to show, with those in [mine] first: a disc can have thirty, in no order at all. */
        fun offered(all: List<Words>, mine: String) = all.filter { !it.hopeless }.sortedBy { !Tongues.same(it.language, mine) }
    }
}

/** Languages by their own codes, however the file spelled them. */
object Tongues {
    private val long = Locale.getISOLanguages().associateBy { runCatching { Locale(it).isO3Language }.getOrDefault("") } + mapOf("ger" to "de", "fre" to "fr", "dut" to "nl", "chi" to "zh", "cze" to "cs", "gre" to "el", "per" to "fa", "rum" to "ro", "slo" to "sk", "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "geo" to "ka", "ice" to "is", "mac" to "mk", "may" to "ms", "tib" to "bo", "wel" to "cy")

    /** The language alone, in two letters where there are two. Empty when the file doesn't say. */
    fun plain(code: String): String = code.lowercase().substringBefore('-').substringBefore('_').let { long[it] ?: it }.takeIf { it != "und" && it != "null" }.orEmpty()
    fun same(a: String, b: String) = plain(a).isNotEmpty() && plain(a) == plain(b)
    fun name(code: String): String {
        val p = plain(code)
        if (p.isEmpty()) return ""
        val name = Locale(p).getDisplayLanguage(Locale.UK)
        val where = code.substringAfter('-', "").takeIf { it.length == 2 }?.let { Locale("", it).getDisplayCountry(Locale.UK) }
        return (if (name == p) code.uppercase() else name) + if (where.isNullOrEmpty()) "" else " ($where)"
    }
}

/** What someone wants from subtitles, whichever episode comes next. */
data class Wish(val off: Boolean, val language: String = "", val forced: Boolean = false, val deaf: Boolean = false) {
    fun from(all: List<Words>): Words? = if (off) null else all.filter { !it.hopeless && it.forced == forced && Tongues.same(it.language, language) }.let { l -> l.firstOrNull { it.deaf == deaf } ?: l.firstOrNull() }
}

/** All that is known about a film or episode before it plays. */
class Film(
    val id: String, val title: String, val line: String, val file: String,
    val series: String, val season: Int, val episode: Int, val sounds: List<Sound>,
    /** Where the credits begin, or 0 if nobody has said. */
    val credits: Double,
    /** As the file has them. [Parts] says what to make of them. */
    val chapters: List<Part>,
    val marks: List<Mark>,
    /** Whether Silo has little pictures of the whole film. */
    val previews: Boolean,
    /** This one and any others there are, such as a longer cut, or one in 4K. */
    val versions: List<Version>,
    private val mode: String, private val language: String, private val forced: Boolean, private val last: Wish?,
) {
    /**
     * The subtitles to begin with. What was last chosen for this show wins. Otherwise "always" means always, and
     * "auto" means only when the sound is in another language, with the foreign parts alone when it isn't.
     */
    fun begin(all: List<Words>, heard: String): Words? {
        last?.from(all)?.let { return it }
        val full = Wish(false, language)
        val parts = if (forced) Wish(false, heard.ifEmpty { language }, forced = true).from(all) else null
        return when {
            mode == "always" && language.isNotEmpty() -> full.from(all) ?: parts
            mode == "auto" && language.isNotEmpty() && Tongues.plain(heard).isNotEmpty() && !Tongues.same(heard, language) -> full.from(all) ?: parts
            else -> parts
        }
    }

    /** What to offer, for a film this long. */
    fun parts(length: Double): List<Part> = Parts.of(chapters, length, credits, previews)

    /** What there is to skip at [place], with enough of it left to be worth it. Credits only if something comes after them. */
    fun skippable(place: Double, length: Double): Mark? =
        marks.firstOrNull { it.kind != Mark.Kind.PREVIEW && place >= it.start - .5 && place < it.end - 4 && (it.kind != Mark.Kind.CREDITS || it.end < length - 15) }

    companion object {
        /** The same description without the lists nothing here reads, which run to thousands of lines for some films. */
        fun slim(o: JSONObject): JSONObject = JSONObject(o.toString()).apply {
            val file = file(this)
            optJSONArray("versions")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { v ->
                listOf("subtitle_tracks", "video_tracks", "marker_segments").forEach(v::remove)
                if (v.said("file_id") != file) v.remove("chapters")
            } }
            listOf("overview", "subtitles", "episode_labels").forEach(::remove)
        }

        /**
         * Where they are in something they have seen before and are watching again. Silo keeps this but, asked to carry on,
         * only sees that it has been watched and starts it over. Null whenever Silo can be left to know, which it does best:
         * a film in several parts is counted as one, and only Silo knows which part that comes to.
         */
        fun again(o: JSONObject): Double? {
            val had = o.optJSONObject("user_data") ?: return null
            val ways = o.optJSONArray("playback_variants") ?: JSONArray()
            if (!had.optBoolean("played") || (0 until ways.length()).any { ways.getJSONObject(it).optInt("part_count") > 1 }) return null
            return had.optDouble("position_seconds", 0.0).takeIf { it > 0 }
        }

        /** From Silo's own description of it. Null when there is nothing to play. */
        fun of(o: JSONObject, base: String = ""): Film? {
            val versions = o.optJSONArray("versions") ?: JSONArray()
            val file = file(o)
            if (file.isEmpty()) return null
            val version = (0 until versions.length()).map(versions::getJSONObject).firstOrNull { it.said("file_id") == file }
            val episode = o.said("type") == "episode"
            val number = if (episode) "Series ${o.optInt("season_number")}, episode ${o.optInt("episode_number")}" else o.optInt("year").takeIf { it > 0 }?.toString().orEmpty()
            val last = o.optJSONObject("effective_subtitle_track_signature")
            return Film(
                o.getString("content_id"), if (episode) o.said("series_title").ifEmpty { o.said("title") } else o.said("title"),
                listOf(number, if (episode) o.said("title") else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 "), file,
                o.said("series_id"), o.optInt("season_number", -1), o.optInt("episode_number", -1),
                version?.let(::sounds).orEmpty(), (version?.optJSONObject("credits") ?: o.optJSONObject("credits"))?.optDouble("start_seconds", 0.0) ?: 0.0,
                version?.optJSONArray("chapters").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }.map { c -> Part(Parts.name(c.said("title")), c.optDouble("start_seconds", -1.0), c.optDouble("end_seconds", 0.0), c.said("thumbnail_url").let { if (it.isEmpty()) "" else Plan.address(base, it) }) },
                Mark.Kind.values().mapNotNull { k -> val key = k.name.lowercase(); (version?.optJSONObject(key) ?: o.optJSONObject(key))?.let { m -> Mark(k, m.optDouble("start_seconds", 0.0), m.optDouble("end_seconds", 0.0)) }?.takeIf { it.end > it.start } },
                version?.optBoolean("trickplay_available") == true, Version.of(versions),
                o.said("effective_subtitle_mode"), o.said("effective_subtitle_language"), o.optBoolean("effective_show_forced_subtitles"),
                last?.let { Wish(false, it.said("language"), it.optBoolean("forced"), it.optBoolean("hearing_impaired")) })
        }

        /** Has [file] played instead of the one Silo would choose. */
        fun choose(o: JSONObject, file: String) { if (file.isNotEmpty()) o.put("playback_variants", JSONArray().put(JSONObject().put("default_file_id", file))) }

        /** The one Silo would choose. */
        internal fun file(o: JSONObject) = o.optJSONArray("playback_variants")?.optJSONObject(0)?.said("default_file_id").orEmpty().ifEmpty { o.optJSONArray("versions")?.optJSONObject(0)?.said("file_id").orEmpty() }

        internal fun sounds(version: JSONObject) = version.optJSONArray("audio_tracks").let { a ->
            List(a?.length() ?: 0) { i -> a!!.getJSONObject(i).let { Sound(i, it.said("codec"), it.optInt("channels"), it.said("language"), it.said("title").ifEmpty { it.said("embedded_title") }, it.optBoolean("default"),
                // Its name can outlast a conversion to something that has none.
                it.said("profile").contains("atmos", true) || it.said("codec").lowercase() in listOf("eac3", "truehd") && (it.said("title") + it.said("embedded_title")).contains("atmos", true)) } }
        }
    }
}

private fun JSONObject.said(key: String) = optString(key).takeIf { it != "null" }.orEmpty()

/** One of the files a film comes in, and how to tell it from the others. */
data class Version(val file: String, val label: String) {
    companion object {
        fun of(a: JSONArray): List<Version> {
            val all = whole(a)
            val named = all.map(::named)
            return all.mapIndexed { i, v -> Version(v.said("file_id"), if (named[i].isNotEmpty() && named.count { it == named[i] } == 1) named[i] else listOf(named[i], "%.1f GB".format(v.optLong("file_size") / 1e9)).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")) }
        }

        /** A film in two halves is one version, by its first. */
        internal fun whole(a: JSONArray): List<JSONObject> = List(a.length()) { a.getJSONObject(it) }.filter { it.optInt("presentation_part_index") <= 1 }

        /** What sets it apart: which cut it is, how sharp, and whether it's in HDR. */
        internal fun named(v: JSONObject): String {
            val size = v.said("resolution").let { if (it == "2160p") "4K" else it }
            return listOf(v.said("edition_raw").ifEmpty { v.said("edition_key").replace('_', ' ') }.replaceFirstChar { it.uppercase() }, size, if (v.optBoolean("hdr")) "HDR" else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        }
    }
}

/** How a film is to reach this TV, as Silo's server decided. */
class Plan(
    val id: String, val key: String, val session: String,
    val url: String, val hls: Boolean,
    /** Add this to the player's own clock to get the place in the film. */
    val offset: Double,
    /** Where to start, on the player's own clock. */
    val start: Double,
    private val anywhere: Boolean, private val from: Double, private val to: Double,
    val length: Double, val rate: Double, val sound: Int, val words: List<Words>, val burnt: String,
    /** "original_http" and so on, and why. */
    val way: String, val why: String, val picture: String,
    private val looks: List<String>, private val channels: String, private val untouched: Boolean, private val atmos: Boolean,
) {
    /** What is reaching the TV, which isn't always as good as the file is. [heard] is the sound chosen. */
    fun quality(heard: Sound?): List<String> = looks + listOf(if (atmos || untouched && heard?.atmos == true) "Atmos" else channels).filter { it.isNotEmpty() }

    /** Whether the player can go to this place in the film by itself. If not, the server has to start it from there. */
    fun reaches(place: Double) = anywhere || !from.isNaN() && !to.isNaN() && place in from..to

    companion object {
        fun of(p: JSONObject, session: String, base: String): Plan {
            val time = p.getJSONObject("timeline")
            val stream = p.getJSONObject("stream")
            val recipe = p.optJSONObject("effective_recipe") ?: JSONObject()
            val claims = p.optJSONObject("claims") ?: JSONObject()
            val sub = p.optJSONObject("subtitle") ?: JSONObject()
            val list = sub.optJSONArray("inventory") ?: JSONArray()
            val seen = claims.optJSONObject("video") ?: JSONObject()
            val heard = claims.optJSONObject("audio") ?: JSONObject()
            val start = time.optDouble("player_start_seconds", 0.0)
            return Plan(
                p.getString("plan_id"), p.getString("plan_attempt_key"), session,
                address(base, stream.getString("url")), p.getString("delivery").endsWith("_hls"),
                time.optDouble("timeline_offset_seconds", 0.0), start,
                time.optBoolean("can_seek_anywhere"), time.optDouble("seek_window_start_seconds"), time.optDouble("seek_window_end_seconds"),
                p.optJSONObject("source")?.optDouble("duration_seconds", 0.0) ?: 0.0, recipe.optDouble("frame_rate", 0.0),
                p.optJSONObject("selected_tracks")?.optJSONObject("audio")?.optInt("index", -1) ?: -1,
                List(list.length()) { list.getJSONObject(it) }.map { w ->
                    val inside = w.said("source") == "embedded"
                    Words(w.getString("track_id"), w.optInt("combined_index"), w.said("codec"), w.said("language"), w.said("label"), w.optBoolean("forced"), w.optBoolean("hearing_impaired"),
                        w.said("url").let { if (it.isEmpty()) "" else address(base, it) }, if (w.optBoolean("native_selectable")) w.said("container_track_id") else "", inside, w.optBoolean("unplayable"))
                },
                if (sub.said("mode") == "burn_in") sub.said("track_id") else "",
                p.getString("delivery"), p.said("decision_reason"),
                listOf("${recipe.optInt("height")}p ${recipe.said("video_codec")}", when { seen.optBoolean("dolby_vision") -> "Dolby Vision"; seen.optBoolean("hdr10") || seen.optBoolean("hdr10_plus") -> "HDR10"; seen.optBoolean("hlg") -> "HLG"; else -> "" },
                    recipe.said("audio_codec") + " " + recipe.said("audio_layout"), if (heard.optBoolean("atmos_preserved")) "Atmos" else "", if (heard.optBoolean("passthrough")) "untouched" else "").filter { it.isNotBlank() }.joinToString(", "),
                listOf(Quality.size(recipe.optInt("width"), recipe.optInt("height")), when { seen.optBoolean("dolby_vision") -> "Dolby Vision"; seen.optBoolean("hdr10_plus") -> "HDR10+"; seen.optBoolean("hdr10") || seen.optBoolean("hlg") -> "HDR"; else -> "" }).filter { it.isNotEmpty() },
                Quality.channels(recipe.optInt("audio_channels")), heard.optBoolean("passthrough"), heard.optBoolean("atmos_preserved"))
        }

        /** [base] is the root of Silo's API. It gives addresses from there, or from the root of the server with the API's own path on the front, or whole ones when the work is shared out. */
        fun address(base: String, given: String) = when {
            given.startsWith("http://") || given.startsWith("https://") -> given
            given.startsWith("/api/") -> base.substringBeforeLast("/api/") + given
            else -> base + "/" + given.trimStart('/')
        }
    }
}

/** What Silo says to a film being asked for. */
sealed class Decision {
    class Play(val plan: Plan) : Decision()
    /** It can't be done, in the server's own words. */
    class No(val reason: String, val message: String) : Decision()

    companion object {
        fun of(o: JSONObject, base: String): Decision {
            val plan = o.optJSONObject("playback_plan")
            if (o.optString("outcome") == "playable" && plan != null) return Play(Plan.of(plan, o.optString("session_id").ifEmpty { plan.optString("session_id") }, base))
            val t = o.optJSONObject("terminal")
            return No(t?.optString("reason").orEmpty(), t?.optString("message").orEmpty())
        }
    }
}

/** One go at a film, from pressing OK to leaving it: everything sent to Silo about it has to agree. */
class Attempt(val id: String, private val installation: String, private val person: String, private val fresh: () -> String) {
    private val tried = LinkedHashSet<String>()
    private var failures = 0
    private var order = 0L

    /** [at] null carries on from wherever Silo last knew they were. */
    fun start(file: String, at: Double?, sound: Int?): JSONObject = common().put("file_id", file).put("profile_id", person).put("playback_attempt_id", id).put("quality_preference", "auto")
        .put("subtitle_fidelity_preference", "compatible").apply {
            if (at != null) put("start_position", at)
            if (sound != null) put("audio_track_id", "file:$file:audio:$sound").put("audio_track_index", sound)
        }

    /** The same film some other way. A [failure] rules out what was tried, and null once there is no sense in going on. */
    fun again(plan: Plan, what: String, at: Double, sound: Int? = null, words: Words? = null, failure: String? = null, detail: String = ""): JSONObject? {
        tried += plan.key
        if (failure != null && ++failures > MOST) return null
        val picked = JSONObject()
        (sound ?: plan.sound.takeIf { it >= 0 })?.let { picked.put("audio", JSONObject().put("id", "").put("index", it)) }
        words?.let { picked.put("subtitle", JSONObject().put("id", it.id).put("index", it.index)) }
        return common().put("operation", what).put("playback_attempt_id", id).put("replan_request_id", fresh()).put("failed_plan_id", plan.id).put("plan_attempt_id", fresh()).put("plan_attempt_key", plan.key)
            .put("attempted_plan_keys", if (failure == null) JSONArray() else JSONArray(tried.toList().takeLast(16))).put("attempt_count", failures.coerceIn(1, MOST))
            .put("quality_preference", "auto").put("position_seconds", at.coerceAtLeast(0.0)).put("selected_tracks", picked)
            .apply { if (failure != null) put("failure", JSONObject().put("classification", failure).put("message", detail.take(500))) }
    }

    /** Where they've got to. Numbered, so one that arrives late can't undo a later one. */
    fun progress(at: Double, paused: Boolean): JSONObject = JSONObject().put("installation_id", installation).put("sequence", ++order).put("position", at.coerceAtLeast(0.0)).put("is_paused", paused)
    fun stop(at: Double?): JSONObject = (if (at == null) JSONObject().put("installation_id", installation) else progress(at, true)).put("stop_id", fresh())

    /** What the TV can do goes on last, by [Skills.join]. */
    private fun common() = JSONObject().put("protocol_version", Skills.PROTOCOL).put("installation_id", installation)

    private companion object {
        const val MOST = 8
    }
}

/** A show, or one series of it, in any order. [kind] is "series" or "season", as Silo has it. */
data class Mix(val kind: String, val id: String) {
    fun ask(): JSONObject = JSONObject().put("scope", JSONObject().put("kind", kind).put("id", id))
}

/** The episode after this one, out of a season's list or a shuffle. */
object Following {
    /** [name] may not be known, and [number] says which it is without it. */
    data class Episode(val id: String, val name: String, val number: String, val picture: String = "") {
        val line get() = listOf(number, name).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
    }

    /** The first in [season] after number [after] that is there to be watched. */
    fun of(season: JSONObject, after: Int, base: String = ""): Episode? {
        val a = season.optJSONArray("items") ?: return null
        val all = List(a.length()) { a.getJSONObject(it) }
        // One file can hold two episodes. Having seen it, both have been seen.
        val seen = all.firstOrNull { it.optInt("episode_number") == after }?.optInt("episode_number_end", after)?.coerceAtLeast(after) ?: after
        return all.filter { it.optInt("episode_number") > seen && (it.optJSONArray("files")?.length() ?: 0) > 0 }.minByOrNull { it.optInt("episode_number") }
            ?.let { Episode(it.getString("content_id"), it.said("title"), "Series ${it.optInt("season_number")}, episode ${it.optInt("episode_number")}", it.said("still_url").let { p -> if (p.isEmpty()) "" else Plan.address(base, p) }) }
    }

    /** What a shuffle plays after the one called [on]. Null when there's only the one. */
    fun shuffled(o: JSONObject, on: String, base: String = ""): Episode? {
        val e = (if (o.getJSONObject("current").getString("content_id") == on) o.getJSONObject("next") else o.getJSONObject("current")).takeIf { it.getString("content_id") != on } ?: return null
        val still = listOf("poster", "backdrop").firstOrNull { e.optBoolean("${it}_is_episode_still") }
        val picture = listOf("${still}_url", "backdrop_url", "series_backdrop_url").firstNotNullOfOrNull { k -> e.said(k).ifEmpty { null } }.orEmpty()
        return Episode(e.getString("content_id"), e.said("title"), "Series ${e.optInt("season_number")}, episode ${e.optInt("episode_number")}", if (picture.isEmpty()) "" else Plan.address(base, picture))
    }

    /** The season after [season], leaving out specials. */
    fun season(seasons: JSONObject, season: Int): Int? {
        val a = seasons.optJSONArray("items") ?: return null
        return List(a.length()) { a.getJSONObject(it) }.filter { !it.optBoolean("is_specials") }.map { it.optInt("season_number") }.filter { it > season }.minOrNull()
    }
}
