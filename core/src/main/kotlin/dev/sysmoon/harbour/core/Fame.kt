package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.Period
import kotlin.math.abs

/**
 * Something they've been in, and who they were in it. [card] is how it's opened, if it's in the library. With [all]
 * it's a series of films, standing as one.
 */
data class Role(
    val title: String,
    val year: Int,
    val part: String,
    val poster: String,
    val tmdb: Int = 0,
    val series: Boolean = false,
    val about: String = "",
    val backdrop: String = "",
    val card: Card? = null,
    val all: List<Role> = emptyList(),
) {
    /** The same thing, whoever is telling us of it. */
    val key: String get() = Fame.key(series, tmdb)
    /** In the library, or some of it is. */
    val here: Boolean get() = card != null || all.any { it.card != null }
    /** They've seen it, or some of it. */
    val seen: Boolean get() = card?.let(Cast::known) == true || all.any { it.seen }

    /** Under the title: who they were, or for a series how many there are, and how many of those are here if that isn't all or none. */
    val line: String get() {
        if (all.isEmpty()) return part.ifEmpty { if (year > 0) "$year" else "" }
        val n = all.count { it.card != null }
        return "${all.size} films" + if (n in 1 until all.size) ", $n here" else ""
    }
    /** When: a year, or from the first of them to the last. */
    val years: String get() {
        val y = (if (all.isEmpty()) listOf(year) else all.map { it.year }).filter { it > 0 }
        return if (y.isEmpty()) "" else if (y.min() == y.max()) "${y.min()}" else "${y.min()} to ${y.max()}"
    }

    /** What there is to ask Silo for. */
    fun wish() = Wanted(series, tmdb, title, year, about, if (poster.startsWith(Wanted.PICTURES)) "/" + poster.substringAfterLast('/') else "", backdrop)

    fun toJson(): JSONObject = JSONObject().put("t", title).put("y", year).put("c", part).put("p", poster).put("i", tmdb).put("s", series).put("o", about).put("b", backdrop).put("k", card?.toJson())
        .also { if (all.isNotEmpty()) it.put("a", Fame.json(all)) }

    companion object {
        fun of(o: JSONObject): Role = Role(o.getString("t"), o.getInt("y"), o.getString("c"), o.getString("p"), o.getInt("i"), o.getBoolean("s"), o.getString("o"), o.getString("b"), o.optJSONObject("k")?.let(Card::of), Fame.list(o.optJSONArray("a")))
    }
}

/** What someone is known for, best known first. [parts] is who they were in everything there is, by [Role.key]. */
class Fame(val known: List<Role>, private val parts: Map<String, String>, private val born: String, private val died: String) {

    /** How old they are, or when they lived. Empty if nobody has said. */
    fun age(today: LocalDate): String = age(born, died, today)

    /** For next time: none of it changes from one day to the next, but for their age. */
    fun toJson(): JSONObject = JSONObject().put("known", json(known)).put("parts", JSONObject(parts)).put("born", born).put("died", died)

    /**
     * What to show, now it's known what's in the [library]. That says which of them can be watched, and whatever is left of it comes
     * after. Not what's on now, which is [film] or an episode of [show].
     */
    fun with(library: List<Role>, film: String, show: String, asks: Boolean, today: LocalDate): Shown {
        val on = library.filter { r -> r.card?.silo?.id.let { it != null && (it == film || it == show) } }
        val id = Regex("^movie-tmdb-(\\d+)$").find(film)?.let { key(false, it.groupValues[1].toInt()) }
        val here = library.associateBy { it.key }
        // Silo doesn't always know TMDB's number for something it found elsewhere.
        val unsure = library.filter { it.tmdb == 0 }
        val used = HashSet<String>()
        fun mark(r: Role) = (here[r.key] ?: unsure.firstOrNull { alike(it, r) })?.let { used += it.card!!.id; r.copy(card = it.card, poster = it.poster.ifEmpty { r.poster }) } ?: r
        fun playing(r: Role) = r.key == id || on.any { if (it.tmdb > 0) it.key == r.key else alike(it, r) }
        val first = known.mapNotNull { r ->
            if (r.all.isEmpty()) return@mapNotNull if (playing(r)) null else r
            val left = r.all.filterNot(::playing)
            // With only one of them left, it's just a film.
            if (left.size > 1) r.copy(all = left) else left.firstOrNull()
        }.take(MOST).map { r -> if (r.all.isEmpty()) mark(r) else r.copy(all = r.all.map(::mark)) }
        val rest = library.filter { it.card!!.id !in used }.associateBy { it.card!!.id }
        val more = Cast.others(rest.values.mapNotNull { it.card }, film, show).mapNotNull { c -> rest[c.id]?.let { r -> r.copy(part = parts[r.key].orEmpty()) } }
        return Shown(age(today), first, more, asks)
    }

    private fun alike(a: Role, b: Role) = a.series == b.series && abs(a.year - b.year) <= 1 && words(a.title) == words(b.title)

    /** What the player is sent: how old they are, what they're [known] for, what [more] there is in the library, and whether what isn't there can be asked for. */
    data class Shown(val age: String, val known: List<Role>, val more: List<Role>, val asks: Boolean) {
        fun toJson(): JSONObject = JSONObject().put("age", age).put("known", json(known)).put("more", json(more)).put("asks", asks)

        companion object { fun of(o: JSONObject) = Shown(o.getString("age"), list(o.getJSONArray("known")), list(o.getJSONArray("more")), o.getBoolean("asks")) }
    }

    /** One line of what TMDB says they've been in, and how much of an impression it will have made. */
    private class Credit(val role: Role, val score: Double, val votes: Int, val self: Boolean)

    companion object {
        /** After this many it's only the library's turn. */
        const val MOST = 20
        /** TMDB's name for a poster this wide, which is as wide as one is drawn. */
        const val POSTER = "w342"

        val NOTHING = Fame(emptyList(), emptyMap(), "", "")

        @JvmField var API = "https://api.themoviedb.org/3"

        /** TMDB gives out two sorts of key. The longer goes in a header, and the other can only go in the address. */
        fun address(path: String, key: String) = API + path + if (bearer(key)) "" else (if ('?' in path) "&" else "?") + "api_key=" + key
        fun headers(key: String): Map<String, String> = if (bearer(key)) mapOf("Authorization" to "Bearer $key") else emptyMap()
        private fun bearer(key: String) = key.length > 40
        /** What someone pasted, or null if it's neither sort. */
        fun key(typed: String): String? = typed.trim().removePrefix("Bearer ").trim().takeIf { Regex("[0-9a-fA-F]{32}|[\\w-]+\\.[\\w-]+\\.[\\w-]+").matches(it) }

        fun ask(person: Int) = "/person/$person?append_to_response=combined_credits"
        fun find(imdb: String) = "/find/$imdb?external_source=imdb_id"
        fun found(o: JSONObject): Int = o.optJSONArray("person_results")?.optJSONObject(0)?.optInt("id") ?: 0

        internal fun key(series: Boolean, tmdb: Int) = (if (series) "t" else "m") + tmdb

        fun saved(o: JSONObject) = Fame(list(o.getJSONArray("known")), o.getJSONObject("parts").let { p -> p.keys().asSequence().associateWith(p::getString) }, o.getString("born"), o.getString("died"))

        /** Silo's own list of what there is with them in it. */
        fun library(items: JSONArray, base: String): List<Role> = List(items.length()) { items.getJSONObject(it) }.mapNotNull { o ->
            val card = SiloCards.titles(JSONArray().put(o), base).firstOrNull() ?: return@mapNotNull null
            Role(card.title, o.optInt("year"), "", SiloCards.address(base, o.text("poster_url")), o.text("tmdb_id").toIntOrNull() ?: Regex("^(?:movie|series)-tmdb-(\\d+)$").find(o.text("content_id"))?.groupValues?.get(1)?.toInt() ?: 0, o.text("type") == "series", card = card)
        }

        /** Everything TMDB says of someone, in the order most people would think of it. */
        fun of(o: JSONObject, today: LocalDate): Fame {
            val cast = o.optJSONObject("combined_credits")?.optJSONArray("cast")
            val lines = List(cast?.length() ?: 0) { cast!!.getJSONObject(it) }
                .filter { it.optInt("id") > 0 && !it.optBoolean("adult") && !it.optBoolean("video") && "archive" !in it.text("character").lowercase() }
            val all = lines.groupBy { key(it.text("media_type") == "tv", it.getInt("id")) }.values.mapNotNull { credit(it, today) }
            val acted = all.filter { !it.self }
            // For someone who's only ever themselves, that's what they're known for.
            val best = (if (acted.size >= 3) acted else all).sortedByDescending { it.score }
            // A few more than are shown, as what's on now is left out.
            return Fame(together(best).take(MOST + 4), all.filter { it.role.part.isNotEmpty() }.associate { it.role.key to it.role.part }, o.text("birthday"), o.text("deathday"))
        }

        /** The same title can be there more than once, for each of the parts they had in it. */
        private fun credit(same: List<JSONObject>, today: LocalDate): Credit? {
            val o = same.first()
            val tv = o.text("media_type") == "tv"
            val out = runCatching { LocalDate.parse(o.text(if (tv) "first_air_date" else "release_date")) }.getOrNull() ?: return null
            val title = o.text(if (tv) "name" else "title")
            if (out > today || title.isEmpty()) return null
            val parts = same.map { it.text("character") }.filter { it.isNotEmpty() }.distinct()
            val votes = o.optInt("vote_count")
            val kinds = o.optJSONArray("genre_ids").let { a -> List(a?.length() ?: 0) { a!!.optInt(it) } }
            val self = kinds.any { it in TALK } || parts.any { SELF.containsMatchIn(it) } || parts.isEmpty() && DOCUMENTARY in kinds
            // How many have an opinion of it, and how much of them there was in it. Shows get fewer votes, but anyone who was in one for years is known for it.
            val much = if (tv) minOf(same.sumOf { it.optInt("episode_count") }.coerceAtLeast(1), 60) / 20.0 else 1 / (1 + same.minOf { it.optInt("order", 10) } / 3.0)
            val score = votes * much * if (parts.any { "uncredited" in it.lowercase() }) .1 else 1.0
            return Credit(Role(title, out.year, parts.map { tidy(it) }.filter { it.isNotEmpty() }.distinct().joinToString(", "), Wanted.picture(o.text("poster_path"), POSTER), o.getInt("id"), tv, o.text("overview"), o.text("backdrop_path")), score, votes, self)
        }

        /** Who they were, without how they were it. */
        private fun tidy(part: String) = part.replace(Regex("\\s*\\((voice|uncredited|singing voice|motion capture)[^)]*\\)", RegexOption.IGNORE_CASE), "").trim()

        // A series of films. TMDB doesn't say which belong together, but someone who was the same person in them, or whose titles start the same way, was in a series.

        private fun together(all: List<Credit>): List<Role> {
            val group = IntArray(all.size) { it }
            fun top(i: Int): Int { var n = i; while (group[n] != n) n = group[n]; return n }
            for (i in all.indices) for (j in 0 until i) if (!all[i].role.series && !all[j].role.series && top(i) != top(j) && linked(all[i].role, all[j].role)) group[maxOf(top(i), top(j))] = minOf(top(i), top(j))
            return all.indices.groupBy(::top).toSortedMap().values.mapNotNull { of ->
                val best = all[of[0]]
                // Shorts and specials that go with a film nobody has missed aren't part of the count.
                val main = of.map { all[it] }.filter { it.votes * 20 >= best.votes }
                if (main.size < 2) return@mapNotNull best.role
                val films = main.map { it.role }.sortedWith(compareBy({ it.year }, { it.title }))
                Role(called(films), films.first().year, "", best.role.poster, all = films)
            }
        }

        private fun linked(a: Role, b: Role): Boolean {
            val s = stem(a.title)
            if (s.length >= 4 && s == stem(b.title)) return true
            val one = names(a.part)
            val two = names(b.part)
            val start = words(a.title).zip(words(b.title)).takeWhile { it.first == it.second }.sumOf { it.first.length }
            return one.any { x -> two.any { y -> same(x, y) || x == y && start >= 4 && x.none { it in ANYONE } } }
        }

        /** Two ways to write one name. A name has more than one word, or there would be a lot of Jacks who were the same Jack. */
        private fun same(a: List<String>, b: List<String>): Boolean {
            val (short, long) = if (a.size <= b.size) a to b else b to a
            return short.size > 1 && short.none { it in ANYONE } && long.windowed(short.size).any { it == short }
        }

        /** "Tony Stark / Iron Man" is two names, and they're one of them everywhere. */
        private fun names(part: String): List<List<String>> = part.split('/', ',').map(::words).filter { it.isNotEmpty() }

        private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() && it != "the" && it != "and" && it != "'" }

        /** What a title is called before it says which of them it is. */
        private fun stem(title: String): String {
            val cut = title.split(Regex(":| [-\u2013\u2014] | and the ", RegexOption.IGNORE_CASE))[0]
            return words(cut).dropLastWhile { w -> w.all(Char::isDigit) || w in NUMERALS || w == "part" || w == "vol" || w == "volume" || w == "chapter" }.ifEmpty { words(title) }.joinToString(" ")
        }

        /** What a series of them is called: how they all start, or whoever they were in it. */
        private fun called(films: List<Role>): String {
            // "The" only counts if they all have it.
            val every = films.all { it.title.startsWith("The ", true) }
            val split = films.map { it.title.let { t -> if (every || !t.startsWith("The ", true)) t else t.drop(4) }.split(' ') }
            var start = split[0].indices.takeWhile { i -> split.all { it.getOrNull(i)?.trimEnd(':', ',')?.equals(split[0][i].trimEnd(':', ','), true) == true } }.map { split[0][it] }
            start = start.dropLastWhile { it.trimEnd(':', ',').lowercase() in setOf("the", "and", "a", "of", "in", "-", "\u2013", "\u2014", "part", "vol.", "&") }
            val how = start.joinToString(" ").trimEnd(':', ',', ' ')
            if (words(how).sumOf { it.length } >= 4) return how
            // Or whoever they were in most of them. Of two names, the second is the one on the posters.
            val all = films.flatMap { f -> f.part.split('/', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().withIndex() }
            return all.groupBy { it.value }.filter { it.value.size > 1 && it.value.size * 2 >= films.size }.maxWithOrNull(compareBy({ e -> e.value.maxOf { it.index } }, { it.value.size }))?.key ?: films.first().title
        }

        /** What one of them is called among the others, where the start of it goes without saying. */
        fun short(film: Role, of: String): String {
            if (!film.title.startsWith(of, true)) return film.title
            val rest = film.title.drop(of.length).trimStart(' ', ':', '-', '\u2013', '\u2014', ',').replace(Regex("^(and )?the (?=.*\\p{L}{4})", RegexOption.IGNORE_CASE)) { if (it.value.startsWith("and", true)) "" else it.value }
            return if (rest.count(Char::isLetter) < 4) film.title else rest.replaceFirstChar(Char::uppercase)
        }

        fun age(born: String, died: String, today: LocalDate): String {
            val from = runCatching { LocalDate.parse(born.take(10)) }.getOrNull() ?: return ""
            if (died.isEmpty()) return Period.between(from, today).years.takeIf { it in 0..115 }?.let { "Age $it" }.orEmpty()
            return runCatching { "${from.year} to ${LocalDate.parse(died.take(10)).year}" }.getOrDefault("")
        }

        internal fun json(all: List<Role>) = JSONArray().apply { all.forEach { put(it.toJson()) } }
        internal fun list(a: JSONArray?): List<Role> = List(a?.length() ?: 0) { Role.of(a!!.getJSONObject(it)) }

        private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key).trim()

        /** TMDB's numbers for the news, talk and what they call reality. */
        private val TALK = setOf(10763, 10764, 10767)
        private const val DOCUMENTARY = 99
        private val SELF = Regex("^(self|himself|herself|themselves|themself|host|presenter)\\b", RegexOption.IGNORE_CASE)
        private val NUMERALS = setOf("ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")
        /** Who could be anyone, so having been two of them says nothing. */
        private val ANYONE = ("man woman boy girl guy lady kid child baby person officer cop policeman policewoman police detective driver doctor nurse guard soldier agent reporter announcer narrator voice voices additional various " +
            "guest customer waiter waitress bartender judge mother father mom dad mum wife husband son daughter brother sister uncle aunt teacher student clerk neighbor neighbour king queen prince princess young old " +
            "cameo self himself herself host dancer singer priest captain sergeant extra").split(' ').toSet()
    }
}
