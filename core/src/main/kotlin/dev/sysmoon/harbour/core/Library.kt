package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/** The headings along the top of the library. */
enum class Wing(val title: String, val one: String, val many: String) {
    FILMS("Films", "film", "films"), SHOWS("TV shows", "show", "shows"), COLLECTIONS("Collections", "collection", "collections"), LISTS("Your lists", "title", "titles")
}

/** What comes first. [OWN] is however whoever made the collection has it, and [MIXED] is done here, because Silo won't. */
enum class Order(val label: String, val field: String = "", val down: Boolean = false) {
    OWN("In order"), ADDED("Just added", "added_at", true), TITLE("A to Z", "title"), NEWEST("Newest", "release_date", true),
    RATED("Highest rated", "rating_imdb", true), SHORT("Shortest", "runtime"), MIXED("Random order", "title"),
    // For games.
    LAST("Last played", "played", true), MOST("Most played", "minutes", true), LATEST("Newest", "released", true), LIKED("Best reviewed", "score", true)
}

/** The buttons above the titles, and what each says it does. */
enum class Sieve(val label: String, val about: String) {
    GENRE("Genre", "Choose genres"), YEAR("Year", "Choose years"), AGE("Age rating", "Choose age ratings"), UNSEEN("Unwatched", "Hides what you\u2019ve finished"),
    UHD("4K", "Only what\u2019s in 4K"), READY("Ready to play", "Installed on the PC"), COUCH("Play together", "Local multiplayer"), CLEAR("Clear", "Clears them all"), SHUFFLE("Shuffle", "Plays any of these, then another"), SORT("", "Sort by");

    /** It has a list to choose from. */
    val opens get() = this == GENRE || this == YEAR || this == AGE || this == SORT
}

/** What has been chosen. [every] is for genres: all of them at once, rather than any. */
data class Sift(val order: Order, val picks: Map<Sieve, List<String>> = emptyMap(), val every: Boolean = false, val unseen: Boolean = false, val uhd: Boolean = false, val ready: Boolean = false, val couch: Boolean = false) {
    fun picked(by: Sieve): List<String> = if (by == Sieve.SORT) listOf(order.label) else picks[by].orEmpty()

    /** Anything at all is being left out. */
    val on get() = unseen || uhd || ready || couch || picks.values.any { it.isNotEmpty() }
    fun lit(by: Sieve) = when (by) { Sieve.UNSEEN -> unseen; Sieve.UHD -> uhd; Sieve.READY -> ready; Sieve.COUCH -> couch; Sieve.SORT, Sieve.CLEAR -> false; else -> picked(by).isNotEmpty() }
    fun off() = Sift(order)

    /** [what] put on, or taken off again. */
    fun toggle(by: Sieve, what: String): Sift = picked(by).let { had -> copy(picks = picks + (by to if (what in had) had - what else had + what)) }

    /** What its button says: one or two by name, and how many more there are. */
    fun words(by: Sieve): String {
        val had = picked(by)
        return if (had.isEmpty()) by.label else if (had.size < 3) had.joinToString(if (every && by == Sieve.GENRE) " and " else ", ") else "${had[0]} and ${had.size - 1} more"
    }

    /** The same as Silo has it: a group for each of them, all of which have to be so. */
    fun groups(): JSONArray {
        fun rule(field: String, op: String, value: Any) = JSONObject().put("field", field).put("op", op).put("value", value)
        val out = JSONArray()
        fun group(rules: List<JSONObject>, all: Boolean = false) { if (rules.isNotEmpty()) out.put(JSONObject().put("match", if (all) "all" else "any").put("rules", JSONArray(rules))) }
        group(picked(Sieve.GENRE).map { rule("genre", "contains", it) }, every)
        group(picked(Sieve.YEAR).map { d -> d.removeSuffix("s").toInt().let { rule("year", "between", JSONArray(listOf(it, it + 9))) } })
        group(picked(Sieve.AGE).map { rule("content_rating", "is", it) })
        if (unseen) group(listOf(rule("watched", "is", false)))
        if (uhd) group(listOf(rule("resolution", "is", "2160p")))
        if (ready) group(listOf(rule("ready", "is", true)))
        if (couch) group(listOf(rule("couch", "is", true)))
        return out
    }
}

/**
 * Where titles come from: everything there is of one kind, what's in a collection, or all of one of the rows on the home screen.
 * [fields] are how Silo is told which. [sifts] is whether there is enough there to be worth choosing from, [sieves] what there is to choose
 * by, and [first] what has been chosen to begin with. [one] and [many] are what they're called.
 */
class Source(val title: String, val wing: Wing?, val fields: Map<String, String>, val orders: List<Order>, val sifts: Boolean, val id: String = "",
    val sieves: List<Sieve> = SILO, val first: Sift = Sift(orders.first()), val one: String = wing?.one ?: "title", val many: String = wing?.many ?: "titles") {
    val across get() = if (grouped) 5 else 8
    /** Silo only knows where the letters come in a whole library. */
    val lettered get() = fields["source"] == "query" || games
    /** Cards in groups with names of their own, rather than one lot of posters. */
    val grouped get() = wing == Wing.COLLECTIONS || wing == Wing.LISTS
    /** What Silo calls shuffling all of it, or empty if there's no such thing. */
    val mix get() = when (wing) { Wing.FILMS, Wing.SHOWS -> "library"; null -> fields["source"].orEmpty().takeIf { it.endsWith("_collection") }.orEmpty(); else -> "" }
    /** One of [Lists], which change as they're looked through. */
    val list get() = Lists.entries.any { it.source == fields["source"] }
    /** Not Silo's at all, but what's on the gaming PC. */
    val games get() = fields["source"] == GAMES

    /** [most] titles from [from] on. */
    fun ask(sift: Sift, from: Int, most: Int, total: Boolean) = body(sift).put("limit", most).also { o ->
        if (sift.order.field.isNotEmpty()) o.put("sort", sift.order.field).put("order", if (sift.order.down) "desc" else "asc")
        if (from > 0) o.put("seek", from)
        if (!total) o.put("skip_total", true)
    }

    fun letters(sift: Sift) = body(sift).also { if (!games) it.remove("source") }.put("order", "asc")
    private fun body(sift: Sift) = JSONObject(fields).also { if (sift.on) it.put("match", "all").put("groups", sift.groups()) }

    companion object {
        /** With no more than this in it, it can all be seen at once. */
        private const val FEW = 5
        private val SORTED = listOf(Order.ADDED, Order.TITLE, Order.NEWEST, Order.RATED, Order.SHORT, Order.MIXED)
        private val SILO = listOf(Sieve.GENRE, Sieve.YEAR, Sieve.AGE, Sieve.UNSEEN, Sieve.UHD, Sieve.CLEAR, Sieve.SORT)
        const val GAMES = "games"

        /** Which collection of games it's inside. */
        const val INSIDE = "collection"

        /** Every game there is on the PC, or that could be, or those [inside] a collection made in Steam. [ready] is only those that are there now, to begin with. */
        fun games(ready: Boolean, inside: String = "") = listOf(Order.TITLE, Order.LAST, Order.MOST, Order.LATEST, Order.LIKED, Order.MIXED).let { orders ->
            Source(inside.ifEmpty { "Games" }, null, mapOf("source" to GAMES) + if (inside.isEmpty()) emptyMap() else mapOf(INSIDE to inside), orders, true, GAMES, listOf(Sieve.READY, Sieve.COUCH, Sieve.YEAR, Sieve.CLEAR, Sieve.SORT), Sift(orders.first(), ready = ready), "game", "games")
        }

        fun of(wing: Wing) = Source(wing.title, wing, if (wing == Wing.COLLECTIONS || wing == Wing.LISTS) emptyMap() else mapOf("source" to "query", "type" to if (wing == Wing.FILMS) "movie" else "series"),
            // How long a show is, Silo mostly doesn't know.
            if (wing == Wing.SHOWS) SORTED - Order.SHORT else SORTED, wing != Wing.COLLECTIONS && wing != Wing.LISTS)

        /** Its card says which it is: see [SiloCards]. What somebody is in has no order of its own, so it's the newest first: see [Cast.found]. */
        fun inside(card: Card) = Source(card.title, null, card.target.split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") } + ("type" to "video"),
            if (card.target.startsWith("source=" + Cast.PERSON)) listOf(Order.NEWEST) + (SORTED - Order.NEWEST) else listOf(Order.OWN) + SORTED, (card.meta.substringBefore(' ').replace(",", "").toIntOrNull() ?: Int.MAX_VALUE) > FEW, card.id)

        /** All of one of their own lists. Silo doesn't know how to sort by what they gave things, so that's done here: see [Lists.RATED]. */
        fun list(l: Lists) = if (l == Lists.RATED) Source(l.title, null, mapOf("source" to l.source), listOf(Order.OWN, Order.RATED), true, l.source, listOf(Sieve.SORT))
            else Source(l.title, null, mapOf("source" to l.source, "type" to "video"), listOf(Order.OWN) + SORTED - Order.ADDED, true, l.source)

        /** Silo doesn't sort or sift a row: it's whatever Silo made it of. */
        fun row(id: String, title: String) = Source(title, null, mapOf("source" to "section", "scope" to "home", "section_id" to id), listOf(Order.OWN), false, id)
    }
}

/** The lists everyone has of their own. [source] is Silo's name for each. */
enum class Lists(val title: String, val source: String) {
    WATCHLIST("Watchlist", "watchlist"), FAVOURITES("Favourites", "favorites"), RATED("Rated", "ratings"), WATCHED("Watched", "history");

    companion object {
        /** As many as there's one line for, with the way to the rest at the end if there are more. */
        const val FEW = 5
        fun row(l: Lists, cards: List<Card>, total: Int) = Row("silo:list:${l.source}", l.title, if (total <= FEW) cards.take(FEW) else cards.take(FEW - 1) + Library.more(l.source, "%,d titles".format(Locale.UK, total)))
        fun of(source: String) = entries.firstOrNull { it.source == source }
    }
}

/** What they've given things, newest first, by Silo's id for each. */
object Ratings {
    fun read(o: JSONObject): List<Pair<String, Int>> = o.optJSONArray("items").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }.map { it.getString("item_id") to it.optInt("rating") }
    /** Where the next lot starts, or empty after the last. */
    fun next(o: JSONObject): String = o.optJSONObject("page")?.takeIf { it.optBoolean("has_more") }?.optString("next_cursor")?.takeIf { it != "null" }.orEmpty()
    fun say(card: Card, rated: Int) = card.copy(meta = listOf(About.stars(rated), card.meta).filter { it.isNotEmpty() }.joinToString(" \u00b7 "))
}

/** A letter there are titles under, and where the first of them is. */
data class Letter(val name: String, val at: Int)

/** What there is to choose from. [oldest] is the year of the earliest title, or 0. */
class Choices(val genres: List<String>, val ages: List<String>, val oldest: Int) {
    fun decades(now: Int): List<String> = if (oldest <= 0) emptyList() else (now / 10 downTo oldest / 10).map { "${it * 10}s" }

    companion object {
        /** From the youngest up, whoever does the rating. */
        private val AGES = listOf("U", "G", "TV-Y", "TV-Y7", "TV-G", "PG", "TV-PG", "12", "12A", "PG-13", "TV-14", "15", "R", "TV-MA", "18", "NC-17", "R18")
        private val UNSURE = setOf("NR", "UR", "UNRATED", "NOT RATED")

        fun aged(all: List<String>): List<String> = all.filter { it.isNotBlank() }.distinct()
            .sortedWith(compareBy({ a -> AGES.indexOf(a).let { if (it >= 0) it else if (a.uppercase() in UNSURE) 200 else 100 } }, { it }))
    }
}

/** Some titles, each in its place, and how many there are altogether, or -1 if that wasn't asked. */
class Titles(val cards: List<Card?>, val total: Int)

/** Where the library gets things from. Null means it didn't answer. Everything comes back on the thread that asked. */
interface Stock {
    fun titles(ask: JSONObject, got: (Titles?) -> Unit)
    fun letters(ask: JSONObject, got: (List<Letter>?) -> Unit)
    fun choices(query: Map<String, String>, got: (Choices?) -> Unit)
    fun collections(got: (List<Row>?) -> Unit)
    /** Some of each of their own lists. */
    fun lists(got: (List<Row>?) -> Unit) = got(null)
    /** What Silo can shuffle, in its own words: see [Source.mix]. */
    val mixes: Set<String> get() = emptySet()
}

/** What's in Silo from [silo], and the games from [games]: see [Source.games]. */
class Both(private val silo: Stock, private val games: Stock) : Stock {
    private fun of(source: String?) = if (source == Source.GAMES) games else silo
    override fun titles(ask: JSONObject, got: (Titles?) -> Unit) = of(ask.optString("source")).titles(ask, got)
    override fun letters(ask: JSONObject, got: (List<Letter>?) -> Unit) = of(ask.optString("source")).letters(ask, got)
    override fun choices(query: Map<String, String>, got: (Choices?) -> Unit) = of(query["source"]).choices(query, got)
    override fun collections(got: (List<Row>?) -> Unit) = silo.collections(got)
    override fun lists(got: (List<Row>?) -> Unit) = silo.lists(got)
    override val mixes get() = silo.mixes
}

/** Cards in rows of [across]. Each of the [groups] starts a row of its own. */
class Racks(val across: Int, val groups: List<Int>) {
    private val firsts = groups.runningFold(0, Int::plus)
    private val tops = groups.runningFold(0) { r, n -> r + (n + across - 1) / across }
    val count get() = firsts.last()
    val rows get() = tops.last()

    fun group(i: Int) = firsts.indexOfLast { it <= i }.coerceAtMost(groups.size - 1)
    fun row(i: Int) = group(i).let { tops[it] + (i - firsts[it]) / across }
    fun column(i: Int) = (i - firsts[group(i)]) % across
    /** The first row of a group. */
    fun top(group: Int) = tops[group]
    /** The card there, or the last on that row. */
    fun at(row: Int, column: Int): Int = tops.indexOfLast { it <= row }.coerceAtMost(groups.size - 1).let { g -> minOf(firsts[g] + (row - tops[g]) * across + column, firsts[g + 1] - 1) }
}

/**
 * Which title goes where when they come a page at a time, as they're looked at. With a [seed] they are shuffled: all of them
 * if they come at once, and otherwise a few from here and there on every page, so that no page takes many trips to fetch.
 */
class Deal(val total: Int, seed: Long? = null) {
    val page = if (seed != null && total <= MOST) MOST else PAGE
    /** For each place, which of Silo's goes there. */
    private val from: IntArray? = seed?.let { s ->
        val by = Random(s)
        if (total <= MOST) (0 until total).shuffled(by).toIntArray()
        else (0 until total).chunked(FEW).shuffled(by).flatten().chunked(PAGE).flatMap { it.shuffled(by) }.toIntArray()
    }
    private val to: IntArray? = from?.let { f -> IntArray(total).also { t -> f.forEachIndexed { place, at -> t[at] = place } } }

    /** Where the one that Silo has at [at] goes. */
    fun place(at: Int) = to?.get(at) ?: at
    /** What to ask Silo for, so as to fill page [n]. */
    fun runs(n: Int): List<IntRange> {
        val places = n * page until minOf(total, (n + 1) * page)
        if (from == null || places.isEmpty()) return if (places.isEmpty()) emptyList() else listOf(places)
        val out = arrayListOf<IntRange>()
        for (at in places.map { from[it] }.sorted()) if (out.isNotEmpty() && out.last().last == at - 1) out[out.lastIndex] = out.last().first..at else out += at..at
        return out
    }

    companion object {
        /** Six rows of posters. */
        const val PAGE = 48
        /** As many as Silo gives at once. */
        const val MOST = 100
        private const val FEW = 8
    }
}

/**
 * One page of the library: what's on it, what has been chosen, where the highlight is and where each press takes it.
 *
 * Plain arithmetic, like [HomeNav]. What was there stays until what was asked for has come, so choosing never empties the
 * screen. [changed] runs when there is something new to draw.
 */
class Aisle(val source: Source, private val stock: Stock, private val year: () -> Int = { java.time.LocalDate.now().year }, private val seed: () -> Long = System::nanoTime, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val changed: () -> Unit) {
    enum class Part { HEAD, CHIP, OPTION, JOIN, CARD, LETTER, WIPE }
    data class Spot(val part: Part, val at: Int = 0)

    var spot = Spot(Part.CARD)
        private set
    var sift = source.first
        private set
    /** Whose list is open. */
    var panel: Sieve? = null
        private set
    var racks = Racks(source.across, listOf(0))
        private set
    /** The groups' names, when there are any. */
    var names = emptyList<String>()
        private set
    /** How many there are, or -1 until that's known, and how many there are with nothing left out. */
    var total = -1
        private set
    var whole = -1
        private set
    var failed = false
        private set
    /** Goes up each time there are different titles, rather than more of the same. */
    var lot = 0
        private set
    private var cards = arrayOfNulls<Card>(0)
    private var deal = Deal(0)
    private var letters = emptyList<Letter>()
    private var choices: Choices? = null
    private var unknown = false
    private var asked = HashSet<Int>()
    /** The ones that didn't come: when they can be asked for again, and how long that was after the last time. Asked for at once they'd only fail at once, over and over. */
    private val missed = HashMap<Int, Pair<Long, Long>>()
    /** How long until some that didn't come are worth asking for again, or null when there are none. */
    val wait: Long? get() = missed.values.minOfOrNull { it.first }?.let { maxOf(0, it - clock()) }
    private var round = 0

    /** How far across the screen something is, for going up and down between things of different sizes. */
    var middle: (Spot) -> Float = { it.at.toFloat() }

    fun card(i: Int): Card? = cards.getOrNull(i)
    val picked: Card? get() = if (spot.part == Part.CARD) card(spot.at) else null
    val chips: List<Sieve> get() = (if (!source.sifts) emptyList() else source.sieves.filter { it != Sieve.CLEAR || sift.on })
        .let { l -> if (!mixes) l else if (l.isEmpty()) listOf(Sieve.SHUFFLE) else l.dropLast(1) + Sieve.SHUFFLE + l.last() }
    /** Silo shuffles all of it or none, so not while anything's left out. */
    private val mixes get() = source.mix.isNotEmpty() && source.mix in stock.mixes && !sift.on && total > 1
    /** What the open list has in it. Null until it's known. */
    val options: List<String>? get() = panel?.let { p ->
        when (p) {
            Sieve.SORT -> source.orders.map { it.label }
            Sieve.GENRE -> choices?.genres
            Sieve.AGE -> choices?.ages
            else -> choices?.decades(year())
        }
    }
    /** Silo didn't say what there is to choose from. */
    val lost get() = unknown && options == null
    val joins get() = panel == Sieve.GENRE && !options.isNullOrEmpty()
    /** Only there when there's enough to go through. */
    val strip: List<Letter> get() = if (sift.order == Order.TITLE && panel == null && racks.rows > 2) letters else emptyList()
    /** Which letter the title there comes under. */
    fun letter(i: Int) = strip.indexOfLast { it.at <= i }.coerceAtLeast(0)
    val empty get() = failed || total == 0
    /** There is something to be done about it's being empty. */
    val wipes get() = empty && (failed || sift.on)
    private var kept = -1
    /** Which of their own lists the highlight is in, or null. */
    val among: Lists? get() = if (spot.part != Part.CARD) null else if (source.wing == Wing.LISTS) names.getOrNull(racks.group(spot.at))?.let { n -> Lists.entries.firstOrNull { it.title == n } } else if (source.list) Lists.of(source.id) else null

    /** Asks again for what's here, as it may have changed, and stays where it is. */
    fun again() { if (total >= 0 && !failed) { kept = if (spot.part == Part.CARD) spot.at else -1; load() } }

    /** How many, in words, out of how many. */
    val count: String get() {
        fun n(i: Int) = "%,d".format(Locale.UK, i)
        fun many(i: Int) = "${n(i)} ${if (i == 1) source.one else source.many}"
        // Some of each is no number to go by.
        if (failed || total < 0 || source.wing == Wing.LISTS) return ""
        if (missed.isNotEmpty()) return "${many(total)} \u00b7 Silo isn\u2019t answering"
        if (sift.on && whole > 0) return "${n(total)} of ${many(whole)}"
        val seen = if (source.wing == null && cards.none { it == null }) cards.count { it?.silo?.seen == true } else 0
        return many(total) + if (seen > 0) " \u00b7 ${n(seen)} seen" else ""
    }

    fun start() {
        load()
        if (source.sifts) choose()
    }

    private fun choose() {
        unknown = false
        stock.choices(source.fields) { c ->
            choices = c
            unknown = c == null
            // They may be waiting at the button for it.
            if (c != null && spot == panel?.let { Spot(Part.CHIP, it.ordinal) }) enter()
            changed()
        }
    }

    /** Asks for the titles again, as they are now chosen. */
    private fun load() {
        val mine = ++round
        if (source.grouped) return (if (source.wing == Wing.LISTS) stock::lists else stock::collections)(got@{ rows: List<Row>? ->
            if (mine != round) return@got
            val all = rows.orEmpty().flatMap { it.cards }
            names = rows.orEmpty().map { it.title }
            lay(if (rows == null) -1 else all.size, Racks(source.across, rows.orEmpty().map { it.cards.size }.ifEmpty { listOf(0) }))
            all.forEachIndexed { i, c -> cards[i] = c }
            changed()
        })
        val mixed = sift.order == Order.MIXED
        // Nothing can be shuffled until it's known how many there are.
        stock.titles(source.ask(sift, 0, if (mixed) 1 else Deal.PAGE, total = true)) { t ->
            if (mine != round) return@titles
            lay(t?.total ?: -1, Racks(source.across, listOf(t?.total ?: 0)))
            if (!mixed) { asked += 0; put(0, t?.cards.orEmpty()) }
            changed()
        }
        letters = emptyList()
        if (sift.order == Order.TITLE && source.lettered) stock.letters(source.letters(sift)) { l -> if (mine == round) { letters = l.orEmpty(); settle(); changed() } }
    }

    /** Different titles altogether. [n] is -1 if they couldn't be had. */
    private fun lay(n: Int, on: Racks) {
        failed = n < 0
        total = maxOf(0, n)
        if (!failed && !sift.on) whole = total
        racks = on
        cards = arrayOfNulls(total)
        deal = Deal(total, if (sift.order == Order.MIXED) seed() else null)
        asked = HashSet()
        missed.clear()
        lot++
        if (spot.part == Part.CARD || spot.part == Part.WIPE) spot = Spot(Part.CARD, maxOf(0, kept))
        kept = -1
        settle()
    }

    private fun put(from: Int, some: List<Card?>) = some.forEachIndexed { i, c -> if (from + i < total) cards[deal.place(from + i)] = c }

    /** These places are on the screen, or soon will be. */
    fun look(places: IntRange) {
        if (total <= 0 || source.grouped) return
        for (n in places.first.coerceIn(0, total - 1) / deal.page..places.last.coerceIn(0, total - 1) / deal.page) {
            val last = missed[n]
            if (last != null && last.first > clock() || !asked.add(n)) continue
            val mine = round
            for (run in deal.runs(n)) stock.titles(source.ask(sift, run.first, run.last - run.first + 1, total = false)) { t ->
                if (mine != round) return@titles
                if (t == null) { asked -= n; (last?.second?.times(2) ?: AGAIN_MS).coerceAtMost(MOST_MS).let { missed[n] = clock() + it to it } } else { missed -= n; put(run.first, t.cards) }
                changed()
            }
        }
    }

    /** The same title with something changed about it, wherever it is. */
    fun swap(card: Card) { cards.forEachIndexed { i, c -> if (c?.id == card.id) cards[i] = card.copy(tall = c.tall) } }
    fun mark(how: (List<Card>) -> List<Card>) {
        val at = cards.indices.filter { cards[it] != null }
        how(at.map { cards[it]!! }).forEachIndexed { n, c -> cards[at[n]] = c }
    }

    // The highlight.

    /** On the headings, when it came along them to get here. */
    fun top() { spot = Spot(Part.HEAD, source.wing?.ordinal ?: 0) }

    /** True when the highlight moved. */
    fun move(dir: Dir): Boolean {
        val was = spot
        spot = when (dir) { Dir.LEFT -> along(-1); Dir.RIGHT -> along(1); Dir.UP -> climb(-1); Dir.DOWN -> climb(1) }
        return spot != was
    }

    private fun along(by: Int): Spot {
        val to = spot.copy(at = spot.at + by)
        return when (spot.part) {
            Part.CHIP -> chips.getOrNull(chips.indexOf(Sieve.entries[spot.at]) + by)?.let { Spot(Part.CHIP, it.ordinal) }
            Part.OPTION -> to.takeIf { it.at in options.orEmpty().indices && it.at / OPTIONS == spot.at / OPTIONS }
            Part.JOIN -> to.takeIf { it.at in 0..1 }
            Part.CARD -> if (to.at in 0 until racks.count && racks.row(to.at) == racks.row(spot.at)) to else if (by > 0 && strip.isNotEmpty()) Spot(Part.LETTER, letter(spot.at)) else null
            Part.LETTER -> if (by < 0) Spot(Part.CARD, strip[spot.at].at) else null
            Part.HEAD, Part.WIPE -> null
        } ?: spot
    }

    private fun climb(by: Int): Spot = when (spot.part) {
        Part.HEAD -> if (by > 0) near(chips.map { Spot(Part.CHIP, it.ordinal) }) ?: below() else spot
        Part.CHIP -> if (by < 0) head() else if (panel != null) line(0) ?: below() else below()
        Part.OPTION -> (spot.at / OPTIONS + by).let { r -> if (r < 0) button() else line(r) ?: join() ?: below() }
        Part.JOIN -> if (by < 0) line(lines - 1) ?: spot else below()
        Part.CARD -> if (racks.count == 0) if (by < 0) above() else spot else (racks.row(spot.at) + by).let { r -> if (r < 0) above() else if (r < racks.rows) Spot(Part.CARD, racks.at(r, racks.column(spot.at))) else spot }
        Part.LETTER -> if (spot.at + by in strip.indices) Spot(Part.LETTER, spot.at + by) else if (by < 0) Spot(Part.CHIP, Sieve.SORT.ordinal) else spot
        Part.WIPE -> if (by < 0) above() else spot
    }

    private val lines get() = (options.orEmpty().size + OPTIONS - 1) / OPTIONS
    private fun line(r: Int): Spot? = options.orEmpty().let { o -> if (r !in 0 until lines) null else if (spot.part == Part.OPTION) Spot(Part.OPTION, minOf(r * OPTIONS + spot.at % OPTIONS, o.size - 1)) else near((r * OPTIONS until minOf(o.size, (r + 1) * OPTIONS)).map { Spot(Part.OPTION, it) }) }
    private fun join(): Spot? = if (joins) near(listOf(Spot(Part.JOIN, 0), Spot(Part.JOIN, 1))) else null
    private fun button() = Spot(Part.CHIP, (panel ?: chips.firstOrNull() ?: source.sieves.first()).ordinal)
    private fun head() = if (source.wing == null) spot else Spot(Part.HEAD, source.wing.ordinal)
    private fun above(): Spot = (if (panel != null) join() ?: line(lines - 1) ?: button() else near(chips.map { Spot(Part.CHIP, it.ordinal) })) ?: head()
    private fun below(): Spot = if (empty) if (wipes) Spot(Part.WIPE) else spot else if (racks.count == 0) Spot(Part.CARD) else near((0..racks.at(0, source.across - 1)).map { Spot(Part.CARD, it) }) ?: spot

    /** Whichever of them is most nearly in line. */
    private fun near(all: List<Spot>): Spot? = middle(spot).let { x -> all.minByOrNull { abs(middle(it) - x) } }

    /** What it was on may have gone. */
    private fun settle() {
        spot = when (spot.part) {
            Part.CARD -> if (empty) if (wipes) Spot(Part.WIPE) else if (source.wing != null) head() else spot else spot.copy(at = spot.at.coerceIn(0, maxOf(0, racks.count - 1)))
            Part.LETTER -> if (spot.at in strip.indices) spot else Spot(Part.CARD)
            Part.CHIP -> if (Sieve.entries[spot.at] in chips) spot else button()
            else -> spot
        }
    }

    /** One step out: from an open list to its button, and from further down to the top. False when the page itself is what to leave. */
    fun back(): Boolean {
        if (panel != null) { spot = button(); panel = null; return true }
        if (spot.part != Part.LETTER && !(spot.part == Part.CARD && racks.count > 0 && racks.row(spot.at) > 0)) return false
        spot = if (chips.isEmpty()) Spot(Part.CARD) else button()
        return true
    }

    /** OK. What it gives back is for the screen to open. */
    fun act(): Card? {
        when (spot.part) {
            Part.HEAD -> spot = climb(1)
            Part.CARD -> return picked
            Part.LETTER -> spot = Spot(Part.CARD, strip[spot.at].at)
            Part.WIPE -> if (failed) { load(); if (unknown) choose() } else clear()
            Part.JOIN -> (spot.at == 1).let { if (it != sift.every) { sift = sift.copy(every = it); if (sift.picked(Sieve.GENRE).size > 1) load() } }
            Part.OPTION -> pick(options.orEmpty()[spot.at])
            Part.CHIP -> when (val by = Sieve.entries[spot.at]) {
                Sieve.UNSEEN -> sift(sift.copy(unseen = !sift.unseen))
                Sieve.UHD -> sift(sift.copy(uhd = !sift.uhd))
                Sieve.READY -> sift(sift.copy(ready = !sift.ready))
                Sieve.COUCH -> sift(sift.copy(couch = !sift.couch))
                Sieve.CLEAR -> clear()
                Sieve.SHUFFLE -> return Library.mix(source)
                else -> if (panel == by) panel = null else { panel = by; if (unknown) choose(); enter() }
            }
        }
        return null
    }

    private fun sift(to: Sift) { sift = to; load() }
    private fun clear() { panel = null; spot = button(); sift(sift.off()) }

    /** Into the open list, on what's chosen in it already. */
    private fun enter() {
        val all = options.orEmpty()
        val on = panel?.let(sift::picked).orEmpty()
        if (all.isNotEmpty()) spot = Spot(Part.OPTION, all.indexOfFirst { it in on }.coerceAtLeast(0))
    }

    private fun pick(what: String) {
        val by = panel ?: return
        if (by != Sieve.SORT) return sift(sift.toggle(by, what))
        // Only one thing can come first, so that's that.
        spot = button()
        panel = null
        val order = source.orders.first { it.label == what }
        if (order != sift.order || order == Order.MIXED) sift(sift.copy(order = order))
    }

    companion object {
        /** How many choices there are to a line. */
        const val OPTIONS = 5
        /** How soon what didn't come is asked for again, and the longest that gets to be. */
        const val AGAIN_MS = 5_000L
        const val MOST_MS = 60_000L
    }
}

/** All of Silo to look through: a page for each heading, and whichever collection has been opened from one. */
class Library(private val stock: Stock, private val changed: () -> Unit) {
    private val wings = HashMap<Wing, Aisle>()
    private var wing: Wing? = null
    private var inside: Aisle? = null
    /** Whichever is showing. Null while it's shut. */
    val aisle: Aisle? get() = inside ?: wings[wing]

    fun open(at: Wing) { close(); go(at) }
    fun open(source: Source) { close(); enter(source) }
    /** Nothing that was chosen is kept: the next time starts with everything. */
    fun close() { wings.clear(); wing = null; inside = null }

    private fun go(to: Wing) { wing = to; if (to !in wings) make(Source.of(to)).let { wings[to] = it; it.start() } }
    private fun enter(source: Source) { make(source).let { inside = it; it.start() } }
    // What comes for a page that isn't showing any more is there for when it is.
    private fun make(source: Source): Aisle { lateinit var a: Aisle; a = Aisle(source, stock) { if (a === aisle) changed() }; return a }

    fun move(dir: Dir): Boolean {
        val a = aisle ?: return false
        if (a.spot.part != Aisle.Part.HEAD || dir == Dir.UP || dir == Dir.DOWN) return a.move(dir)
        val to = Wing.entries.getOrNull(a.spot.at + if (dir == Dir.LEFT) -1 else 1) ?: return false
        go(to)
        aisle?.top()
        return true
    }

    /** What to open, if it's for the screen to open it. A collection opens here. */
    fun act(): Card? {
        val card = aisle?.act() ?: return null
        Lists.of(card.target)?.takeIf { card.id.startsWith(MORE) }?.let { enter(Source.list(it)); return null }
        if (card.kind != CardKind.COLLECTION) return card
        inside(card)
        return null
    }
    fun inside(collection: Card) = enter(Source.inside(collection))

    /** False when it's the library itself to leave. */
    fun back(): Boolean {
        if (aisle?.back() == true) return true
        if (inside == null || wing == null) return false
        inside = null
        return true
    }

    /** Something was put on one of their lists, or taken off, so any that's here is asked for again. */
    fun listed() { wings[Wing.LISTS]?.again(); inside?.takeIf { it.source.list }?.again() }

    fun swap(card: Card) { (wings.values + listOfNotNull(inside)).forEach { it.swap(card) } }
    fun mark(how: (List<Card>) -> List<Card>) { (wings.values + listOfNotNull(inside)).forEach { it.mark(how) } }

    companion object {
        /** The card at the front of the first row, for going through everything. */
        const val DOOR = "library:all"
        /** The one at the end of a row that has more than it shows. What it opens is its target. */
        const val MORE = "library:more:"
        const val SHELVES = MORE + "collections"
        /** Shuffling all of what's showing: its target is Silo's word for it and its id, or which heading it's under. */
        const val MIX = "library:mix"
        fun mix(source: Source) = Card(MIX, CardKind.LINK, source.title, "Silo", target = "${source.mix}:${source.fields["collection_id"] ?: source.wing?.name.orEmpty()}")

        /** [about] is what there is altogether, if that's known. */
        fun door(about: String) = Card(DOOR, CardKind.LINK, "Browse everything", "Silo", about.ifEmpty { "Films, TV shows and collections" }, "[OK] Open", big = "Browse everything", colour = 0xFF1B2F4A.toInt())
        fun more(id: String, about: String) = Card(MORE + id, CardKind.LINK, "See all", "Silo", about, "[OK] Open", big = "See all", colour = 0xFF1B2F4A.toInt(), target = id)

        fun about(films: Int, shows: Int, collections: Int): String {
            fun many(n: Int, w: Wing) = if (n <= 0) null else "${"%,d".format(Locale.UK, n)} ${if (n == 1) w.one else w.many}"
            val all = listOfNotNull(many(films, Wing.FILMS), many(shows, Wing.SHOWS), many(collections, Wing.COLLECTIONS))
            return if (all.size < 2) all.joinToString("") else all.dropLast(1).joinToString(", ") + " and " + all.last()
        }

        /**
         * The library's rows with the ways in: a card in front of the first, there to be stepped back to like [Leaving.ALL], and all the
         * collections from the end of a row of them. That row is Silo's own if it has one, and otherwise [shelves], second.
         */
        fun onto(rows: List<Row>, about: String, shelves: List<Card>): List<Row> {
            if (rows.isEmpty()) return rows
            fun full(r: Row) = r.copy(cards = r.cards + more("collections", if (shelves.size > r.cards.size) about(0, 0, shelves.size) else ""))
            val own = rows.any(::shelf)
            val with = if (own) rows.map { if (shelf(it)) full(it) else it } else if (shelves.isEmpty()) rows else rows.take(1) + full(Row(ROW, "Collections", shelves.take(ROWFUL))) + rows.drop(1)
            return listOf(with[0].copy(cards = listOf(door(about)) + with[0].cards)) + with.drop(1)
        }
        private fun shelf(r: Row) = r.cards.isNotEmpty() && r.cards.all { it.kind == CardKind.COLLECTION }
        private const val ROW = "silo:collections"
        private const val ROWFUL = 24
    }
}

/** What Silo says about a whole library, read. */
object SiloLibrary {
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun JSONArray.words() = List(length()) { optString(it) }.filter { it.isNotBlank() }

    /** One for every title there was, so that the rest are still in their places if one can't be shown. */
    fun titles(o: JSONObject, base: String, veils: Boolean = false): Titles = Titles((o.optJSONArray("items") ?: JSONArray()).objects().map { SiloCards.titles(JSONArray().put(it), base, veils).firstOrNull()?.copy(tall = SiloCards.address(base, SiloCards.picture(it, "poster_url", veils))) }, o.optInt("total", -1))
    fun letters(o: JSONObject): List<Letter> = (o.optJSONArray("letters") ?: JSONArray()).objects().map { Letter(it.getString("letter"), it.getInt("position")) }.sortedBy { it.at }

    fun choices(o: JSONObject, oldest: JSONObject): Choices = Choices((o.optJSONArray("genres") ?: JSONArray()).words().distinct().sortedBy { it.lowercase() },
        Choices.aged((o.optJSONArray("content_ratings") ?: JSONArray()).words()), oldest.optJSONArray("items")?.optJSONObject(0)?.optInt("year") ?: 0)

    /** The one that came out first. Those that nobody knows the year of would come before it. */
    fun oldest(query: Map<String, String>): JSONObject = JSONObject(query).put("match", "all").put("groups", JSONArray().put(JSONObject().put("match", "all").put("rules", JSONArray().put(JSONObject().put("field", "year").put("op", "gte").put("value", 1870)))))
        .put("sort", "year").put("order", "asc").put("limit", 1).put("skip_total", true)

    /** The libraries that have films or shows in, by id. */
    fun libraries(o: JSONObject): List<Pair<String, String>> = (o.optJSONArray("items") ?: JSONArray()).objects().filter { it.optString("type") in setOf("movies", "series", "mixed") }.map { it.getString("id") to it.optString("name") }

    /** Those with only what's under one heading in, as shuffling one plays anything there is in it. A mixed one will do if there's nothing better. */
    fun libraries(o: JSONObject, wing: Wing): List<Pair<String, String>> = (o.optJSONArray("items") ?: JSONArray()).objects().let { all ->
        fun of(type: String) = all.filter { it.optString("type") == type }.map { it.getString("id") to it.optString("name") }
        of(if (wing == Wing.FILMS) "movies" else "series").ifEmpty { of("mixed") }
    }

    /** The ones asked for by [ids], each in its place, with a gap for any that's gone. */
    fun batch(o: JSONObject, ids: List<String>, base: String, veils: Boolean = false): List<Card?> = titles(o, base, veils).cards.filterNotNull().associateBy { it.silo?.id }.let { all -> ids.map { all[it] } }

    /**
     * Every collection there is, once each, in the groups Silo has them in. Someone's own come first. Those in no group are
     * under the name of their library, or under none at all if there is only the one lot.
     */
    fun collections(own: JSONObject, libraries: List<Pair<String, JSONObject>>, base: String): List<Row> {
        val yours = arrayListOf<Card>()
        val grouped = LinkedHashMap<String, ArrayList<Card>>()
        fun cards(a: JSONArray?, user: Boolean, whole: Map<String, JSONObject>, library: String) = SiloCards.collections(JSONArray((a ?: JSONArray()).objects().map { o ->
            // The short form hasn't a wide picture, so that comes from the long one.
            val long = whole[o.optString("id")]
            JSONObject(o.toString()).put("source", if (user) "user" else "library").put("title", o.optString("title").ifEmpty { o.optString("name") }).put("library_id", library).also { if (long != null) it.put("backdrop_url", long.optString("backdrop_url")) }
        }), base)
        yours += cards(own.optJSONArray("items"), true, emptyMap(), "")
        for ((name, o) in libraries) {
            val id = o.optString("library_id")
            val whole = (o.optJSONArray("collections") ?: JSONArray()).objects().associateBy { it.optString("id") }
            val groups = (o.optJSONArray("groups") ?: JSONArray()).objects()
            for (g in groups) if (g.optString("kind") == "user_collections") yours += cards(g.optJSONArray("collections"), true, whole, "") else grouped.getOrPut(g.optString("name")) { arrayListOf() } += cards(g.optJSONArray("collections"), false, whole, id)
            // Without groups at all, there's only the long form.
            val rest = o.optJSONObject("ungrouped")?.optJSONArray("collections") ?: if (groups.isEmpty()) o.optJSONArray("collections") else null
            grouped.getOrPut(name) { arrayListOf() } += cards(rest, false, whole, id)
        }
        val had = HashSet<String>()
        val rows = (listOf("Yours" to yours) + grouped.toList()).map { (name, all) -> Row("silo:group:$name", name, all.filter { had.add(it.id) }) }.filter { it.cards.isNotEmpty() }
        return if (rows.size == 1) listOf(rows[0].copy(title = "")) else rows
    }
}
