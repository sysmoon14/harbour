package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Something that goes with a film: a trailer, a scene that was cut. [id] is one of our own files, which plays here. One that's only on YouTube has its name there instead, which is [tube], and plays here too. */
data class Extra(val id: String, val kind: String, val name: String, val length: Double = 0.0, val still: String = "", val tube: String = "") {
    val trailer get() = kind == "trailer" || kind == "teaser"
    /** What sort of thing it is. */
    val what: String get() = if (kind.isEmpty()) "Extra" else kind.replace('_', ' ').lowercase().replaceFirstChar(Char::uppercase)
    val title: String get() = name.ifEmpty { what }
    val line: String get() = listOf(if (name.isEmpty()) "" else what, if (tube.isNotEmpty()) "From YouTube" else if (length > 0) SiloCards.span(length) else "").filter { it.isNotEmpty() }.joinToString(" \u00b7 ")

    /** What plays it, for the film it [of]. */
    fun card(of: About) = Card("silo:$id", CardKind.TITLE, title, "Silo", listOf(of.title, if (name.isEmpty()) "" else what).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), art = of.backdrop, target = id, silo = SiloFacts(id, "extra", of.id))
}

/** One of the files a film comes in: which it is, and what can be heard and read in it. */
data class Copy(val file: String, val name: String, val size: String, val sounds: List<String>, val words: List<String>)

/** One series of a show, and how many of its [count] episodes they've seen. [called] is its name, if it has more than a number: see [Seasons]. */
data class Series(val number: Int, val specials: Boolean = false, val id: String = "", val count: Int = 0, val seen: Int = 0, val called: String = "") {
    val name: String get() = Seasons.name(if (specials) 0 else number, called)
    /** The same, part way through a sentence. */
    val inside: String get() = Seasons.inside(if (specials) 0 else number, called)
    val done get() = count > 0 && seen >= count
    val far: String get() = if (count == 0) "" else if (done) "Watched" else if (seen > 0) "$seen of $count watched" else if (count == 1) "1 episode" else "$count episodes"

    companion object {
        /** In order, with the specials last, as nobody starts with those. */
        fun list(o: JSONObject, show: String = ""): List<Series> = o.optJSONArray("items").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }
            .map { of(it, show) }.distinctBy { it.number }.sortedWith(compareBy({ it.specials }, { it.number }))

        private fun of(o: JSONObject, show: String): Series {
            val u = o.optJSONObject("user_data")
            val seen = u?.optInt("watched_count") ?: 0
            // Those that are here to be watched, where it says.
            val count = (seen + (u?.optInt("unplayed_count") ?: 0)).let { if (it > 0) it else o.optInt("episode_count") }
            return Series(o.optInt("season_number"), o.optBoolean("is_specials") || o.optInt("season_number") == 0, o.said("content_id"), count, if (u?.optBoolean("played") == true) count else seen,
                Seasons.called(o.said("title"), if (o.optBoolean("is_specials")) 0 else o.optInt("season_number"), show))
        }
    }
}

/** One episode of a show, to choose from. */
data class Episode(
    val id: String, val series: Int, val number: Int, val title: String, val overview: String = "", val came: String = "", val length: Double = 0.0,
    val still: String = "", val seen: Boolean = false, val at: Double = 0.0,
    /** One file can hold two episodes. This is the second of them. */
    val last: Int = number,
    /** One that isn't here to be watched: when it's on, in a word or two. */
    val airs: String = "",
    /** Whether [still] is from the episode, and not just something of the show's. */
    val own: Boolean = true,
) {
    val here get() = airs.isEmpty()

    private val unbegun get() = !seen && at <= 0
    /** Its picture and what it's about, as far as they'd like to see before they've begun it. */
    fun picture(t: Tastes): String = if (t.veils && own && unbegun) Veil.over(still) else still
    fun about(t: Tastes): String = if (t.hushes && unbegun && overview.isNotEmpty()) HIDDEN else overview

    /** Plenty are only called by their number, and that needn't be said twice. */
    val name: String get() = "$number".let { if (last > number) "$it\u2013$last" else it }.let { n -> if (title.isEmpty() || title.equals("Episode $number", true)) "Episode $n" else "$n. $title" }
    val line: String get() = if (!here) airs else if (at > 0) "${SiloCards.span(length - at)} left" else if (length > 0) SiloCards.span(length) else ""
    val progress: Float get() = if (at > 0) (at / length).toFloat() else -1f

    /** What plays it. It goes by the show's name and wears its lettering, as it does on Carry on. */
    fun card(show: Card, called: String = "") = Card("silo:$id", CardKind.TITLE, show.title, "Silo", listOf(Seasons.episode(series, number, called), if (at > 0) line else title).filter { it.isNotEmpty() }.joinToString(" \u00b7 "),
        art = show.art, progress = progress, target = id, position = at, logo = show.logo, silo = SiloFacts(id, "episode", show.silo?.id.orEmpty(), seen = seen, season = series, episode = number))

    companion object {
        const val HIDDEN = "What happens is hidden until you start it"

        /** Those there are to be watched. */
        fun list(o: JSONObject, base: String): List<Episode> = o.optJSONArray("items").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }
            .filter { (it.optJSONArray("files")?.length() ?: 0) > 0 }.mapNotNull { of(it, base) }.sortedBy { it.number }

        /**
         * Those still to come, out of what Silo says isn't here, and any that should have come lately, after number [after], which is the
         * last there is. Older ones than that aren't on their way.
         */
        fun coming(o: JSONObject, base: String, today: LocalDate, after: Int): List<Episode> = o.optJSONArray("items").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }.mapNotNull { e ->
            val on = About.date(e.said("air_date")) ?: return@mapNotNull null
            if (on < today && (on < today.minusDays(LATE) || e.optInt("episode_number") <= after)) return@mapNotNull null
            val (airs, came) = airs(on, today)
            of(e, base)?.copy(airs = airs, came = came, seen = false, at = 0.0)
        }.sortedBy { it.number }

        private const val LATE = 14L
        private fun airs(on: LocalDate, today: LocalDate): Pair<String, String> {
            fun say(how: String) = on.format(DateTimeFormatter.ofPattern(how, Locale.UK))
            val days = on.toEpochDay() - today.toEpochDay()
            val full = say(if (on.year == today.year) "EEEE d MMMM" else "EEEE d MMMM yyyy")
            return when {
                days < 0 -> "Not here yet" to "Aired $full"
                days == 0L -> "Today" to "Airs today"
                days == 1L -> "Tomorrow" to "Airs tomorrow"
                days < 7 -> say("EEEE") to "Airs $full"
                else -> say(if (on.year == today.year) "d MMMM" else "d MMMM yyyy") to "Airs $full"
            }
        }

        fun of(o: JSONObject, base: String): Episode? {
            val id = o.said("content_id")
            val number = o.optInt("episode_number", -1)
            if (id.isEmpty() || number < 0) return null
            val (at, length) = About.place(o)
            return Episode(id, o.optInt("season_number"), number, o.said("title"), o.said("overview"), About.day(o.said("air_date")), length, SiloCards.address(base, o.said("still_url")),
                o.optJSONObject("user_data")?.optBoolean("played") == true, at, maxOf(number, o.optInt("episode_number_end", number)), own = Veil.own(o, "still"))
        }
    }
}

/** Everything Silo says about a film or a show, for a page of its own. */
data class About(
    val id: String, val type: String, val title: String, val year: Int = 0,
    /** In seconds, and how far they've got through it. */
    val length: Double = 0.0, val at: Double = 0.0,
    /** Who it's suitable for, and what kind of thing it is. */
    val rating: String = "", val kinds: List<String> = emptyList(),
    /** How many series there are of it, or 0 if that isn't known. */
    val series: Int = 0,
    val overview: String = "", val score: String = "", val quality: List<String> = emptyList(),
    val backdrop: String = "", val logo: String = "",
    val cast: List<Actor> = emptyList(), val crew: List<Actor> = emptyList(), val extras: List<Extra> = emptyList(),
    val copies: List<Copy> = emptyList(),
    /** The copy that plays unless another is chosen. */
    val file: String = "",
    /** What else there is to know, a line for each. */
    val lines: List<String> = emptyList(),
    /** For a show, the episode to play next. Empty when there isn't one. */
    val plays: String = "",
    val listed: Boolean = false, val seen: Boolean = false,
    /** One of their favourites, or null from a Silo that doesn't say. */
    val loved: Boolean? = null,
    /** What they gave it, in half stars: 1 to 10, or 0 for nothing yet. */
    val rated: Int = 0,
    /** For a game, how long it has been played for, and when. */
    val played: String = "",
    /** The age it's suggested for, if they like to be told: see [Tastes.ages]. That's somebody's advice, where [rating] is what it was given. */
    val advice: Int = 0,
) {
    val show get() = type == "series" || type == "season"

    /** With only its real series counted, now that they're [known]. Silo counts the specials as one. */
    fun counted(known: List<Series>) = if (known.isEmpty()) this else copy(series = known.count { !it.specials })

    /** The line under its name. [brief] is for where there's less room. */
    fun facts(brief: Boolean = false): String = listOf(
        if (year > 0) "$year" else "",
        if (show) (if (series > 0) "$series series" else "Series") else if (at > 0) "${SiloCards.span(length - at)} left" else if (length > 0) SiloCards.span(length) else "",
        rating, if (advice > 0) "Suggested for $advice+" else "", played, if (brief) "" else kinds.take(3).joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")

    /** The same thing as a card. [had] is one there was already, which may know why it's on Carry on. */
    fun card(had: Card? = null): Card {
        val same = had?.silo?.takeIf { it.id == id }
        return Card("silo:$id", CardKind.TITLE, title, "Silo", facts(), art = had?.art?.ifEmpty { null } ?: backdrop, progress = if (at > 0) (at / length).toFloat() else -1f, target = if (show) plays else id, position = at, logo = logo.ifEmpty { had?.logo.orEmpty() },
            silo = SiloFacts(id, type, if (show) id else "", same?.from.orEmpty(), same?.stamp.orEmpty(), listed, seen, loved = loved == true, unwanted = same?.unwanted == true), quality = quality, hint = had?.hint.orEmpty())
    }

    companion object {
        /** After this many of the crew nobody is still reading. */
        private const val CREW = 12
        /** As many as there's any sense in from YouTube. */
        private const val TUBE = 6
        /** Those people look for come first, and the rest as Silo has them. */
        private val JOBS = listOf("creator", "director", "writer", "screenplay", "story", "novel", "author", "original music composer", "composer", "music", "director of photography", "cinematography", "editor", "producer", "executive producer")
        private val SAID = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)

        /** Who suggests an age, as they're called. */
        private val ADVISERS = mapOf("commonsense" to "Common Sense Media", "mdblist" to "MDBList")

        /** With [ages], it says what age it's suggested for. */
        fun of(o: JSONObject, base: String, ages: Boolean = false): About {
            val advice = if (ages) o.optInt("advisory_age").coerceAtLeast(0) else 0
            val type = o.said("type")
            val show = type == "series" || type == "season"
            val (at, length) = if (show) 0.0 to 0.0 else place(o)
            val versions = Version.whole(o.optJSONArray("versions") ?: JSONArray())
            val scores = listOf("IMDb" to o.optDouble("rating_imdb", 0.0), "TMDB" to o.optDouble("rating_tmdb", 0.0)).filter { it.second > 0 }.map { (who, n) -> who to "%.1f".format(Locale.UK, n) }
            val critics = o.optInt("rating_rt_critic")
            val state = o.optJSONObject("user_state")
            val besides = o.all("subtitles")
            return About(
                o.getString("content_id"), type, o.said("title"), o.optInt("year"), length, at, o.said("content_rating"), o.words("genres"), o.optInt("season_count"),
                o.said("overview").trim(), scores.firstOrNull()?.second.orEmpty(), Quality.of(o.optJSONObject("overlay_summary")),
                SiloCards.address(base, o.said("backdrop_url")), SiloCards.address(base, o.said("logo_url")),
                Cast.of(o, base), crew(o, base), extras(o, base),
                versions.map { v -> Copy(v.said("file_id"), Version.named(v).ifEmpty { "Ordinary" }, size(v.optLong("file_size")), Film.sounds(v).map { it.plain }.distinct(), tongues(v.all("subtitle_tracks") + besides)) },
                if (versions.isEmpty()) "" else Film.file(o),
                listOf(
                    day(o.said(if (show) "first_air_date" else "release_date")).let { if (it.isEmpty()) "" else if (show) "First shown $it" else "Came out $it" },
                    (if (show) o.words("networks").ifEmpty { o.words("studios") } else o.words("studios")).firstOrNull()?.let { if (show && o.words("networks").isNotEmpty()) "Shown on $it" else "Made by $it" }.orEmpty(),
                    o.words("countries").take(3).joinToString(", ", transform = ::country)) .filter { it.isNotEmpty() }
                    + scores.map { (who, n) -> "Scored $n out of 10 on $who" }
                    + (if (critics > 0) listOf("$critics% on Rotten Tomatoes") else emptyList())
                    + (ADVISERS[o.said("advisory_source")]?.takeIf { advice > 0 }?.let { listOf("$it suggests it for $advice and over") } ?: emptyList()),
                o.said("play_content_id"), state?.optBoolean("in_watchlist") == true, state?.optBoolean("played") == true || o.optJSONObject("user_data")?.optBoolean("played") == true,
                state?.takeIf { it.has("is_favorite") }?.optBoolean("is_favorite"), o.optInt("user_rating").coerceIn(0, 10), advice = advice)
        }

        /** How far they are through it, or 0 at the beginning or the end, and how long it is. */
        internal fun place(o: JSONObject): Pair<Double, Double> {
            val had = o.optJSONObject("user_data")
            val length = had?.optDouble("duration_seconds", 0.0)?.takeIf { it > 0 } ?: (o.optInt("runtime") * 60.0)
            return (had?.optDouble("position_seconds", 0.0)?.takeIf { it > 0 && it < length } ?: 0.0) to length
        }

        internal fun date(said: String): LocalDate? = runCatching { LocalDate.parse(said.take(10)) }.getOrNull()
        internal fun day(said: String): String = date(said)?.format(SAID).orEmpty()

        /** "4½ stars", out of [rated] halves. */
        fun stars(rated: Int): String = listOf(if (rated > 1) "${rated / 2}" else "", if (rated % 2 == 1) "\u00bd" else "").joinToString("") + if (rated in 1..2) " star" else " stars"

        /** Once each, whatever they did, with a word for all of it. */
        private fun crew(o: JSONObject, base: String): List<Actor> = o.all("crew").filter { it.said("person_id").isNotEmpty() && it.said("name").isNotBlank() }
            .groupBy { it.said("person_id") }.values.sortedBy { all -> all.minOf { p -> JOBS.indexOf(p.said("job").lowercase()).let { if (it < 0) JOBS.size else it } } }.take(CREW)
            .map { all -> all.first().let { p -> Actor(p.said("person_id"), p.said("name").trim(), all.map { job(it.said("job")) }.filter { it.isNotEmpty() }.distinct().joinToString(", "), SiloCards.address(base, p.said("photo_url"))) } }
        private fun job(said: String) = if (said.equals("Original Music Composer", true)) "Music" else said.trim()

        /** What's here comes first. A trailer from YouTube is only worth having when there isn't one here. */
        private fun extras(o: JSONObject, base: String): List<Extra> {
            val here = o.all("extras").filter { it.said("content_id").isNotEmpty() }.map { Extra(it.said("content_id"), it.said("kind"), it.said("title").trim(), it.optDouble("duration_seconds", 0.0), SiloCards.address(base, it.said("still_url"))) }.sortedBy { !it.trailer }
            val there = o.all("videos").filter { it.said("site").equals("youtube", true) && it.said("site_key").matches(Regex("[\\w-]+")) }.map { Extra("", it.said("kind"), it.said("name").trim(), tube = it.said("site_key")) }
            return here + (if (here.any { it.trailer }) there.filterNot { it.trailer } else there).distinctBy { it.tube }.take(TUBE)
        }

        /** What there is to read, once for each language. Ours comes first. */
        private fun tongues(all: List<JSONObject>): List<String> = all.filterNot { it.optBoolean("forced") }.map { Tongues.name(it.said("language")) }.filter { it.isNotEmpty() }.distinct().sortedWith(compareBy({ !it.startsWith("English") }, { it }))

        private fun size(bytes: Long) = if (bytes <= 0) "" else if (bytes < 100_000_000) "${maxOf(1, bytes / 1_000_000)} MB" else "%.1f GB".format(Locale.UK, bytes / 1e9)
        private fun country(said: String) = if (said.length == 2) Locale("", said).getDisplayCountry(Locale.UK) else said

        /** As many as there's room for, and how many more there are. */
        fun few(all: List<String>, most: Int): List<String> = if (all.size <= most) all else all.take(most - 1) + "and ${all.size - most + 1} more"
    }
}

private fun JSONObject.said(key: String) = optString(key).takeIf { it != "null" }.orEmpty()
private fun JSONObject.all(key: String): List<JSONObject> = optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.optJSONObject(it) }.filterNotNull() }
private fun JSONObject.words(key: String): List<String> = optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.optString(it).trim() } }.filter { it.isNotEmpty() && it != "null" }
