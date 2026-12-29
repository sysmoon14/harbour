package dev.sysmoon.harbour.core

import org.json.JSONObject

/** What to call one series of a show. Most only have a number, but some have a name. */
object Seasons {
    /** "Series 2", or whatever else it's [called]. */
    fun name(number: Int, called: String = "") = called.ifEmpty { if (number == 0) "Specials" else "Series $number" }
    /** The same, part way through a sentence. */
    fun inside(number: Int, called: String = "") = called.ifEmpty { if (number == 0) "the specials" else "series $number" }
    fun episode(series: Int, number: Int, called: String = "") = "${name(series, called)}, episode $number"

    /** The name in [title], if there's more in it than the number, and than the name of the [show]. "Season 3: The Long Winter" is "The Long Winter". */
    fun called(title: String, number: Int, show: String = ""): String {
        var s = title.trim()
        // Some are given the whole show's name again.
        if (show.isNotEmpty() && s.startsWith(show, true)) s = s.drop(show.length).let { rest -> if (rest.isEmpty() || !rest[0].isLetterOrDigit()) rest.trim(*EDGES) else s }
        val n = COUNTED.find(s)
        if (n != null && n.groupValues[1].toIntOrNull() == number) s = s.drop(n.value.length).trim(*EDGES)
        return if (s.isEmpty() || number == 0 && s.lowercase() in OTHERS) "" else s
    }

    private val COUNTED = Regex("^(?:(?:season|series|staffel|saison|temporada|stagione|seizoen)\\s*)?0*(\\d+)(?=$|\\s*[:\\-\\u2013\\u2014.(])", RegexOption.IGNORE_CASE)
    private val EDGES = charArrayOf(' ', ':', '-', '\u2013', '\u2014', '.', ',', '(', ')')
    private val OTHERS = setOf("specials", "special", "extras", "season 0", "series 0")
}

/**
 * The names of shows' series, by the show. Silo only gives them when it's asked for all of a show's series, and says no more than the
 * number everywhere else, so they're kept once they've been heard. Any thread.
 */
class SeasonNames(kept: JSONObject = JSONObject()) {
    private class Show(val at: Long, val names: Map<Int, String>)
    private val shows = LinkedHashMap<String, Show>()

    init {
        runCatching { for (id in kept.keys()) kept.getJSONObject(id).let { o -> val n = o.getJSONObject("n"); shows[id] = Show(o.getLong("at"), n.keys().asSequence().associate { it.toInt() to n.getString(it) }) } }
    }

    @Synchronized fun of(show: String): Map<Int, String> = shows[show]?.names.orEmpty()
    /** Not heard yet, or so long ago that there may be a new one. */
    @Synchronized fun wants(show: String, now: Long) = show.isNotEmpty() && shows[show].let { it == null || now - it.at !in 0..FRESH }

    /** True if that changes what any of them is called. */
    @Synchronized fun learn(show: String, all: List<Series>, now: Long): Boolean {
        val names = all.filter { it.called.isNotEmpty() }.associate { it.number to it.called }
        val had = shows.remove(show)?.names.orEmpty()
        shows[show] = Show(now, names)
        while (shows.size > MOST) shows.remove(shows.keys.first())
        return names != had
    }

    /** The same card, with its series by name if it's an episode of one that has one. */
    fun put(card: Card): Card {
        val f = card.silo?.takeIf { it.type == "episode" && it.season >= 0 } ?: return card
        val name = of(f.series)[f.season] ?: return card
        val plain = Seasons.name(f.season) + ", episode "
        return if (card.meta.startsWith(plain)) card.copy(meta = "$name, episode " + card.meta.drop(plain.length)) else card
    }

    @Synchronized fun toJson(): JSONObject = JSONObject().also { o -> shows.forEach { (id, s) -> o.put(id, JSONObject().put("at", s.at).put("n", json(s.names))) } }

    companion object {
        private const val FRESH = 7 * 24 * 60 * 60_000L
        private const val MOST = 400
        fun json(names: Map<Int, String>): JSONObject = JSONObject().also { n -> names.forEach { (k, v) -> n.put("$k", v) } }
        fun read(o: JSONObject?): Map<Int, String> = o?.keys()?.asSequence()?.mapNotNull { k -> k.toIntOrNull()?.let { it to o.optString(k) } }?.filter { it.second.isNotEmpty() }?.toMap().orEmpty()
    }
}
