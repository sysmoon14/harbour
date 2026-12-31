package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** A [COLLECTION] opens into its own titles rather than playing. A [WISH] is something Silo hasn't got. A [MATCH] is football. A [GAME] is on a PC: see [GameCards]. */
enum class CardKind { TITLE, CHANNEL, APP, LINK, COLLECTION, INPUT, WISH, MATCH, GAME, MUSIC }

/** What a card has in its corner: it could be asked for, it has been, or a reminder is set. */
enum class Sign { NONE, WANT, ASKED, BELL }

/** One card on the rail, and everything the headline says about it. */
data class Card(
    val id: String,
    val kind: CardKind,
    val title: String,
    val source: String,
    val meta: String = "",
    val hint: String = "",
    /** Address of the artwork, or empty for a plain coloured card. An app's says what it wears: see [Face]. */
    val art: String = "",
    /** Shown large on plain cards. */
    val big: String = "",
    val colour: Int = 0xFF16263C.toInt(),
    /** 0..1, or negative for no bar. */
    val progress: Float = -1f,
    /** What opens: a package, a link, or a Silo content id. */
    val target: String = "",
    val position: Double = 0.0,
    /** Address of the title's own lettering, or the channel's badge. Empty when there is none. */
    val logo: String = "",
    /** What a channel is showing, or how far a request has got, said on the card itself. */
    val now: String = "",
    /** What Silo needs to change something about a title. Null for anything else. */
    val silo: SiloFacts? = null,
    /** How good it looks and sounds, best first: see [Quality]. */
    val quality: List<String> = emptyList(),
    /** Not kept for next time: it is only so while something else says it is. */
    val mark: Sign = Sign.NONE,
    /** A channel's, if it has one worth knowing. */
    val number: Int = 0,
    /** When it goes, if Scryer is about to delete it. Not kept either: see [Leaving.mark]. */
    val leaves: Leaves? = null,
    /** Address of its poster, where it's drawn as one: in a [Library], and at home in a skin that has them. */
    val tall: String = "",
    /** Address of a picture for the whole screen behind it. Only a game or some music says so: a title's are looked for. */
    val behind: String = "",
    /** Address of a picture of what a channel is showing. Not kept: by the time it's wanted again something else is on. */
    val scene: String = "",
    /** The same for what's on after that. */
    val then: String = "",
) {
    /** The same for as long as the picture is the same. Signed addresses change their query every time they are read. */
    val picture: String get() = if (kind == CardKind.APP) "app:$target" + (if (art.isEmpty()) "" else " $art") else if (kind == CardKind.MATCH) "match:$logo|$big" else art.substringBefore('?') + "|" + logo.substringBefore('?')

    /** What pressing OK does. That it's about to go matters more. */
    val does: String get() = leaves?.hint ?: hint

    /** Worth saying above the title: which competition a match is in. Where a card comes from isn't. */
    val tag: String get() = if (kind == CardKind.MATCH || kind == CardKind.MUSIC || kind == CardKind.CHANNEL && source != LiveCards.SOURCE) source else ""

    fun toJson(): JSONObject = JSONObject().put("id", id).put("k", kind.name).put("t", title).put("s", source).put("m", meta).put("h", hint)
        .put("a", art).put("b", big).put("c", colour).put("p", progress.toDouble()).put("g", target).put("o", position).put("l", logo).put("n", now).put("f", silo?.toJson())
        .also { if (quality.isNotEmpty()) it.put("q", JSONArray(quality)); if (number > 0) it.put("#", number); if (behind.isNotEmpty()) it.put("v", behind); if (tall.isNotEmpty()) it.put("w", tall) }

    companion object {
        fun of(o: JSONObject) = Card(o.getString("id"), CardKind.valueOf(o.getString("k")), o.getString("t"), o.getString("s"), o.getString("m"),
            o.getString("h"), o.getString("a"), o.getString("b"), o.getInt("c"), o.getDouble("p").toFloat(), o.getString("g"), o.getDouble("o"), o.optString("l"), o.optString("n"), o.optJSONObject("f")?.let(SiloFacts::of),
            o.optJSONArray("q")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(), number = o.optInt("#"), behind = o.optString("v"), tall = o.optString("w"))
        fun list(json: String): List<Card> = JSONArray(json).let { a -> List(a.length()) { of(a.getJSONObject(it)) } }
        fun json(cards: List<Card>): String = JSONArray().apply { cards.forEach { put(it.toJson()) } }.toString()
    }
}

/** What can be done with a title. [from] is why it is on Carry on: "in_progress" or "next_up". [season] and [episode] say where in a show it comes, and are -1 when that means nothing. */
data class SiloFacts(val id: String, val type: String, val series: String = "", val from: String = "", val stamp: String = "", val listed: Boolean = false, val seen: Boolean = false, val season: Int = -1, val episode: Int = -1,
    /** One of their favourites, and one they've said isn't for them. */
    val loved: Boolean = false, val unwanted: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("i", id).put("t", type).put("s", series).put("f", from).put("u", stamp).put("l", listed).put("w", seen)
        .also { if (season >= 0) it.put("n", season); if (episode >= 0) it.put("e", episode); if (loved) it.put("v", true); if (unwanted) it.put("x", true) }

    companion object {
        fun of(o: JSONObject) = SiloFacts(o.getString("i"), o.getString("t"), o.optString("s"), o.optString("f"), o.optString("u"), o.optBoolean("l"), o.optBoolean("w"), o.optInt("n", -1), o.optInt("e", -1), o.optBoolean("v"), o.optBoolean("x"))
    }
}

/** One row of cards with a name. */
data class Row(val id: String, val title: String, val cards: List<Card>) {
    companion object {
        fun list(json: String): List<Row> = JSONArray(json).let { a ->
            List(a.length()) { a.getJSONObject(it) }.map { Row(it.getString("id"), it.getString("t"), Card.list(it.getJSONArray("c").toString())) }
        }
        fun json(shelves: List<Row>): String = JSONArray().apply {
            shelves.forEach { s -> put(JSONObject().put("id", s.id).put("t", s.title).put("c", JSONArray().apply { s.cards.forEach { put(it.toJson()) } })) }
        }.toString()
    }
}

object SiloCards {
    private val WATCHABLE = setOf("movie", "episode", "series", "season")

    data class Section(val id: String, val type: String, val title: String, val items: JSONArray, val collections: JSONArray = JSONArray(), val total: Int = -1) {
        val carryOn get() = type == "continue_watching"
        /** Silo says there is something in it, but hasn't sent it. */
        val unsent get() = items.length() == 0 && collections.length() == 0 && total != 0
    }

    fun sections(json: JSONObject, key: String = "sections"): List<Section> {
        val a = json.optJSONArray(key) ?: return emptyList()
        return List(a.length()) { section(a.getJSONObject(it)) }
    }

    fun section(o: JSONObject) = Section(o.optString("id"), o.optString("section_type"), o.optString("title"), o.optJSONArray("items") ?: JSONArray(), o.optJSONArray("collections") ?: JSONArray(), o.optInt("total_count", -1))

    /** With [veils], an episode they haven't begun has the show's picture and not its own. */
    fun cards(section: Section, base: String, veils: Boolean = false): List<Card> = titles(section.items, base, veils) + collections(section.collections, base)

    /** Silo's own row, or null when there is nothing in it this app can show. */
    fun shelf(section: Section, base: String, most: Int, veils: Boolean = false): Row? =
        cards(section, base, veils).distinctBy { it.id }.take(most).takeIf { it.isNotEmpty() }?.let { Row("silo:" + section.id, section.title.ifEmpty { "More" }, it) }

    fun titles(items: JSONArray, base: String, veils: Boolean = false): List<Card> = List(items.length()) { items.getJSONObject(it) }
        .filter { it.optString("type") in WATCHABLE }
        .map { card(it, base, veils) }

    fun collections(a: JSONArray, base: String): List<Card> = List(a.length()) { a.getJSONObject(it) }.filter { it.optString("id").isNotEmpty() }.map { o ->
        val count = o.optInt("item_count")
        val name = o.optString("title").ifEmpty { "Collection" }
        val user = o.optString("source") == "user"
        Card("silo:collection:" + o.getString("id"), CardKind.COLLECTION, name, "Silo", if (count == 1) "1 title" else if (count > 1) "$count titles" else "Collection", "[OK] Open",
            art = address(base, o.text("backdrop_url").ifEmpty { o.text("poster_url") }), big = name, colour = 0xFF1B2F4A.toInt(),
            target = "source=${if (user) "user" else "library"}_collection&collection_id=${URLEncoder.encode(o.getString("id"), "UTF-8")}" + o.text("library_id").let { if (it.isEmpty() || user) "" else "&library_id=" + URLEncoder.encode(it, "UTF-8") })
    }

    private fun JSONObject.text(key: String) = optString(key).takeIf { it != "null" }.orEmpty()

    /** The address there is under [key], unless that would show them an episode they haven't begun. */
    internal fun picture(o: JSONObject, key: String, veils: Boolean): String = o.text(key).takeUnless { veils && o.optString("type") == "episode" && !key.startsWith("series_") && Veil.unbegun(o) && Veil.own(o, key.removeSuffix("_url")) }.orEmpty()

    private fun card(o: JSONObject, base: String, veils: Boolean): Card {
        val type = o.optString("type")
        val episode = type == "episode"
        val id = o.getString("content_id")
        val title = if (episode) o.text("series_title").ifEmpty { o.getString("title") } else if (type == "season") listOf(o.text("series_title"), o.getString("title")).filter { it.isNotEmpty() }.joinToString(": ") else o.getString("title")
        val at = o.optDouble("position_seconds", 0.0)
        val length = o.optDouble("duration_seconds", 0.0)
        val started = at > 0 && length > at
        val meta = buildList {
            if (episode) add(Seasons.episode(o.optInt("season_number"), o.optInt("episode_number"))) else o.optInt("year").takeIf { it > 0 }?.let { add(it.toString()) }
            if (started) add("${span(length - at)} left") else if (episode) add(o.getString("title")) else {
                if (type == "movie") o.optInt("runtime").takeIf { it > 0 }?.let { add(span(it * 60.0)) }
                o.text("content_rating").takeIf { it.isNotEmpty() }?.let(::add)
                o.optJSONArray("genres")?.let { g -> (0 until minOf(2, g.length())).map(g::getString) }?.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
            }
        }
        val art = listOf("backdrop_url", "series_backdrop_url", "poster_url").firstNotNullOfOrNull { k -> picture(o, k, veils).takeIf { it.isNotEmpty() } }
        val state = o.optJSONObject("user_state")
        val play = o.text("play_content_id")
        return Card(
            id = "silo:$id",
            kind = CardKind.TITLE,
            title = title,
            source = "Silo",
            meta = meta.joinToString(" \u00b7 "),
            hint = Prompt.line("[OK] Details", "Hold [OK] More"),
            art = address(base, art.orEmpty()),
            progress = if (started) (at / length).toFloat() else -1f,
            // A series that doesn't say what's next has it looked up when it's wanted.
            target = play.ifEmpty { if (type == "series" || type == "season") "" else id },
            position = if (started) at else 0.0,
            logo = address(base, o.text("logo_url")),
            silo = SiloFacts(id, type, o.text("series_id").ifEmpty { if (type == "series") id else "" }, o.text("item_source"), o.text("progress_updated_at"),
                state?.optBoolean("in_watchlist") == true, state?.optBoolean("played") == true,
                if (episode || type == "season") o.optInt("season_number", -1) else -1, if (episode) o.optInt("episode_number", -1) else -1,
                state?.optBoolean("is_favorite") == true, state?.optBoolean("not_interested") == true),
            quality = Quality.of(o.optJSONObject("overlay_summary")),
            // An episode's own is a frame of it. The show has a poster.
            tall = address(base, listOf("series_poster_url", "poster_url").firstNotNullOfOrNull { k -> picture(o, k, veils).takeIf { it.isNotEmpty() } }.orEmpty()),
        )
    }

    /** Silo gives some addresses from its own root: those belong to the server they came from. */
    fun address(base: String, given: String): String = when {
        given.isEmpty() || given == "null" -> ""
        given.startsWith("/") && !given.startsWith("//") -> URI(base).let { "${it.scheme}://${it.rawAuthority}" } + given
        else -> given
    }

    fun span(seconds: Double): String {
        val m = (seconds / 60).roundToInt().coerceAtLeast(1)
        return if (m < 60) "$m min" else "${m / 60} h" + if (m % 60 > 0) " ${m % 60} min" else ""
    }
}

object LiveCards {
    private val COLOURS = intArrayOf(0xFF7A1F2B.toInt(), 0xFF7A5A10.toInt(), 0xFF1F4E8C.toInt(), 0xFF4B2E83.toInt(), 0xFF14506B.toInt(), 0xFF1E5B45.toInt())

    /** What a card of its own says it is from. It goes without saying, so it's never shown: see [Card.tag]. */
    const val SOURCE = "Live TV"

    fun channel(i: Int, id: String, name: String, logo: String?, number: Int = 0) = Card("live:$id", CardKind.CHANNEL, name, SOURCE, hint = "[OK] Watch", big = name, colour = COLOURS[Math.floorMod(i, COLOURS.size)],
        number = number,
        logo = logo.orEmpty().takeIf { it.startsWith("http://") || it.startsWith("https://") }.orEmpty())

    /** What a channel is showing, and what follows it. Times are epoch milliseconds. */
    data class Showing(val title: String, val start: Long, val stop: Long, val next: String, val nextStop: Long, val picture: String = "", val nextPicture: String = "")

    /** What plenty of people are probably watching: big matches under their own names, then the biggest channels. */
    class Popular(val cards: List<Card>, val showing: Map<String, Showing>)

    /** The same cards, saying what's on at [now]. One whose programme has ended moves on to the next by itself. */
    fun on(cards: List<Card>, showing: Map<String, Showing>, now: Long, clock: (Long) -> String): List<Card> = cards.map { card ->
        if (card.kind != CardKind.CHANNEL) return@map card
        val s = showing[card.id]
        val (title, start, stop) = when {
            s == null -> null
            now < s.stop -> Triple(s.title, s.start, s.stop)
            s.next.isNotEmpty() && now < s.nextStop -> Triple(s.next, s.stop, s.nextStop)
            else -> null
        } ?: return@map card.copy(meta = "", progress = -1f, now = "", scene = "", then = "")
        val left = (stop - now + 59_999) / 60_000
        // A match is the headline, so the line below it says where, and the card under the badge says which.
        val match = card.title != card.big
        card.copy(meta = "${if (match) card.big else title} \u00b7 ${clock(start)}\u2013${clock(stop)} \u00b7 ${if (left == 1L) "1 minute" else "$left minutes"} left",
            hint = if (s != null && start == s.start && s.next.isNotEmpty()) "$NEXT${clock(s.stop)}: ${s.next}" else card.hint, progress = ((now - start).toFloat() / (stop - start).coerceAtLeast(1)).coerceIn(0f, 1f), now = if (match) card.title else title,
            scene = if (s != null && start == s.start) s.picture else s?.nextPicture.orEmpty(), then = if (s != null && start == s.start) s.nextPicture else "")
    }

    /**
     * What to say over a channel's own picture: what's on comes first, and which channel it is above. A match says that already,
     * and with nothing known about what's on there's only the channel to name.
     */
    fun onAir(card: Card): Card {
        if (card.kind != CardKind.CHANNEL || card.now.isEmpty() || card.title != card.big) return card
        return card.copy(title = card.now, source = if (card.number > 0) "${card.number} \u00b7 ${card.big}" else card.big, meta = card.meta.removePrefix(card.now).removePrefix(" \u00b7 "))
    }

    /** A programme on a channel, on now or coming up. [bell] when there is a reminder for it. */
    data class Later(val title: String, val start: Long, val stop: Long, val bell: Boolean = false)

    /** What is known already about a channel, to show while the rest is looked up. */
    fun known(s: Showing?, now: Long): List<Later> = if (s == null) emptyList() else listOfNotNull(Later(s.title, s.start, s.stop), if (s.next.isEmpty()) null else Later(s.next, s.stop, s.nextStop)).filter { it.stop > now }

    /** What a search found on TV: channels by name, what's on or to come, and what has been. [past] is null until it's known. */
    class Sought(val channels: List<Card>, val coming: List<Found>, val past: List<Found>? = null)

    /**
     * Something on TV that was searched for, with the card of the channel it's on. What was searched for is what's said: with
     * a badge to say which channel it is, under that, and without one, large, with the channel underneath.
     */
    data class Found(val channel: Card, val title: String, val start: Long, val stop: Long, val bell: Boolean = false) {
        fun card(now: Long, zone: ZoneId): Card {
            val from = Instant.ofEpochMilli(start).atZone(zone)
            val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), from.toLocalDate())
            fun say(pattern: String) = from.format(DateTimeFormatter.ofPattern(pattern, Locale.UK))
            val clock = say("HH:mm")
            val over = stop <= now
            val on = start <= now && !over
            val at = when { on -> ""; days == 0L -> clock; days < 7 -> "${say("EEE")} $clock"; else -> say("d MMM") }
            val plain = channel.logo.isEmpty()
            return channel.copy(id = "tv:$start:${channel.id}", title = title, big = if (plain) title else channel.big, mark = if (bell && start > now) Sign.BELL else Sign.NONE,
                progress = if (on) ((now - start).toFloat() / (stop - start).coerceAtLeast(1)).coerceIn(0f, 1f) else -1f,
                meta = "${channel.title} \u00b7 " + when { on -> "until ${Instant.ofEpochMilli(stop).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))}"; days == 0L -> "today at $clock"; days == 1L -> "tomorrow at $clock"; days == -1L -> "yesterday at $clock"; days < 7 -> "${say("EEEE")} at $clock"; else -> "${say("EEEE d MMMM")} at $clock" },
                now = listOf(at, if (plain) channel.title else title).filter { it.isNotEmpty() }.joinToString(if (plain) " \u00b7 " else " "),
                hint = if (over) "[OK] From the start" else if (on) "[OK] Watch" else if (bell) Prompt.line("Reminder set", "[OK] Remove it") else "[OK] Remind me")
        }
    }

    /** The channel a card is about, by its own name. */
    fun channel(card: Card) = card.id.substringAfter("live:")

    /** A reminder that is set, or has come due. [match] is a football match rather than a programme, and [channel] is then its competition. [every]: it's one of all there are to come. */
    data class Bell(val id: String, val channel: String, val title: String, val start: Long, val stop: Long, val match: String = "", val every: Boolean = false) {
        /** The same one, whichever of two lists it came from. */
        val key get() = if (match.isEmpty()) "$channel@$start" else match
        /** What to open for it. */
        val opens get() = if (match.isEmpty()) CHANNEL + enc(id) else MATCH + enc(match)

        /** The note at the top, two minutes before or whenever the TV was next on. */
        fun notice(now: Long, clock: (Long) -> String): Notice {
            val left = start - now
            val minutes = ((left + 59_999) / 60_000).toInt()
            val whenAt = when { left < -90_000 -> "Started at ${clock(start)}"; left < 30_000 -> "Starting now"; minutes == 1 -> "In 1 minute"; else -> "In $minutes minutes" }
            return Notice(title, whenAt + (if (match.isEmpty()) " on $channel" else ", $channel"), "bell:$id$match@$start", stays = Notice.BELL_MS, rank = Notice.SEEN, opens = opens, bell = true, at = start)
        }
    }

    /** The same channels with a bell on those that have a reminder, and a word about what holding OK does. */
    fun ring(cards: List<Card>, bells: List<Bell>, now: Long, clock: (Long) -> String): List<Card> = cards.map { card ->
        if (card.kind != CardKind.CHANNEL) return@map card
        val next = bells.filter { "live:" + it.id == card.id && it.stop > now }.minByOrNull { it.start }
        card.copy(hint = if (card.hint.startsWith(NEXT)) card.hint else Prompt.line("[OK] Watch", "Hold [OK] Later"), mark = if (next == null) Sign.NONE else Sign.BELL,
            // Said already, if it's the very next thing.
            meta = if (next == null || card.hint.startsWith(NEXT) && card.hint.endsWith(": ${next.title}")) card.meta else listOf(card.meta, "${next.title} at ${clock(next.start)}").filter { it.isNotEmpty() }.joinToString(" \u00b7 "))
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private const val NEXT = "Next at "

    /** Some of the channels in one of the guide's lists, which has [count] in all. */
    class Shelf(val id: String, val name: String, val count: Int, val cards: List<Card>)
    /** The guide's lists as rows of cards, and what's on them. */
    class Shelves(val all: List<Shelf>, val showing: Map<String, Showing>)

    /** A list as a row. If it's a long one, the rest of it is in the guide. */
    fun shelf(s: Shelf, cards: List<Card>) = Row(LIST + s.id, s.name, if (s.count <= cards.size) cards else cards +
        Card(LIST + s.id, CardKind.LINK, "All ${s.name}", SOURCE, "${"%,d".format(Locale.UK, s.count)} channels", "[OK] Open", big = "All ${s.name}", colour = 0xFF1B2F4A.toInt()))
    /** The list a card opens the guide at, if it does. */
    fun list(card: Card) = card.id.takeIf { it.startsWith(LIST) }?.removePrefix(LIST)
    private const val LIST = "live:list:"
    /** One a child can be shown: a list by any other name isn't chosen with them in mind. */
    fun forChildren(name: String) = CHILDREN.containsMatchIn(name)
    private val CHILDREN = Regex("\\b(kids?|child(ren)?('?s)?|cbeebies|cbbc|cartoons?)\\b", RegexOption.IGNORE_CASE)

    const val GUIDE = "live:guide"
    const val LAST = "live:last"
    const val SETUP = "live:setup"
    /** What a note opens: a channel, or a football match. */
    const val CHANNEL = "live://channel/"
    const val MATCH = "live://match/"

    /** Your channels, with the guide just before the first of them, where one press reaches it. The highlight starts on the channel: see [HomeNav]. */
    fun row(channels: List<Card>) = if (channels.isEmpty()) links else listOf(links[1]) + channels + links[0]

    /** Always there. */
    val links = listOf(
        Card(LAST, CardKind.LINK, "Last channel", SOURCE, "Whatever was on last", "[OK] Watch", big = "Last channel", colour = 0xFF1B2F4A.toInt()),
        Card(GUIDE, CardKind.LINK, "TV guide", SOURCE, "Every channel, now and later", "[OK] Open", big = "TV guide", colour = 0xFF1B2F4A.toInt()),
    )

    /** All there is before there's a playlist. */
    val empty = listOf(Card(SETUP, CardKind.LINK, "Set up live TV", SOURCE, "Your channels come from Silo. Sign in to it first.", "[OK] Set up", big = "Set up live TV", colour = 0xFF1B2F4A.toInt()))
}
