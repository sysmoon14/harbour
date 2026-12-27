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

/** A [COLLECTION] opens into its own titles rather than playing. A [WISH] is something Silo hasn't got. */
enum class CardKind { TITLE, CHANNEL, APP, LINK, COLLECTION, INPUT, WISH }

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
) {
    /** The same for as long as the picture is the same. Signed addresses change their query every time they are read. */
    val picture: String get() = if (kind == CardKind.APP) "app:$target" + (if (art.isEmpty()) "" else " $art") else art.substringBefore('?') + "|" + logo.substringBefore('?')

    /** Worth saying above the title: which competition a match is in. Where a card comes from isn't. */
    val tag: String get() = if (kind == CardKind.CHANNEL && source != "Ferry") source else ""

    fun toJson(): JSONObject = JSONObject().put("id", id).put("k", kind.name).put("t", title).put("s", source).put("m", meta).put("h", hint)
        .put("a", art).put("b", big).put("c", colour).put("p", progress.toDouble()).put("g", target).put("o", position).put("l", logo).put("n", now).put("f", silo?.toJson())
        .also { if (quality.isNotEmpty()) it.put("q", JSONArray(quality)) }

    companion object {
        fun of(o: JSONObject) = Card(o.getString("id"), CardKind.valueOf(o.getString("k")), o.getString("t"), o.getString("s"), o.getString("m"),
            o.getString("h"), o.getString("a"), o.getString("b"), o.getInt("c"), o.getDouble("p").toFloat(), o.getString("g"), o.getDouble("o"), o.optString("l"), o.optString("n"), o.optJSONObject("f")?.let(SiloFacts::of),
            o.optJSONArray("q")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty())
        fun list(json: String): List<Card> = JSONArray(json).let { a -> List(a.length()) { of(a.getJSONObject(it)) } }
        fun json(cards: List<Card>): String = JSONArray().apply { cards.forEach { put(it.toJson()) } }.toString()
    }
}

/** What the menu for a title can do with it. [from] is why it is on Carry on: "in_progress" or "next_up". */
data class SiloFacts(val id: String, val type: String, val series: String = "", val from: String = "", val stamp: String = "", val listed: Boolean = false, val seen: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("i", id).put("t", type).put("s", series).put("f", from).put("u", stamp).put("l", listed).put("w", seen)

    companion object {
        fun of(o: JSONObject) = SiloFacts(o.getString("i"), o.getString("t"), o.optString("s"), o.optString("f"), o.optString("u"), o.optBoolean("l"), o.optBoolean("w"))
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

    fun cards(section: Section, base: String): List<Card> = titles(section.items, base) + collections(section.collections, base)

    /** Silo's own row, or null when there is nothing in it this app can show. */
    fun shelf(section: Section, base: String, most: Int): Row? =
        cards(section, base).distinctBy { it.id }.take(most).takeIf { it.isNotEmpty() }?.let { Row("silo:" + section.id, section.title.ifEmpty { "More" }, it) }

    fun titles(items: JSONArray, base: String): List<Card> = List(items.length()) { items.getJSONObject(it) }
        .filter { it.optString("type") in WATCHABLE }
        .map { card(it, base) }

    private fun collections(a: JSONArray, base: String): List<Card> = List(a.length()) { a.getJSONObject(it) }.filter { it.optString("id").isNotEmpty() }.map { o ->
        val count = o.optInt("item_count")
        val name = o.optString("title").ifEmpty { "Collection" }
        val user = o.optString("source") == "user"
        Card("silo:collection:" + o.getString("id"), CardKind.COLLECTION, name, "Silo", if (count == 1) "1 title" else if (count > 1) "$count titles" else "Collection", "OK opens it",
            art = address(base, o.text("backdrop_url").ifEmpty { o.text("poster_url") }), big = name, colour = 0xFF1B2F4A.toInt(),
            target = "source=${if (user) "user" else "library"}_collection&collection_id=${URLEncoder.encode(o.getString("id"), "UTF-8")}" + o.text("library_id").let { if (it.isEmpty() || user) "" else "&library_id=" + URLEncoder.encode(it, "UTF-8") })
    }

    private fun JSONObject.text(key: String) = optString(key).takeIf { it != "null" }.orEmpty()

    private fun card(o: JSONObject, base: String): Card {
        val type = o.optString("type")
        val episode = type == "episode"
        val id = o.getString("content_id")
        val title = if (episode) o.text("series_title").ifEmpty { o.getString("title") } else if (type == "season") listOf(o.text("series_title"), o.getString("title")).filter { it.isNotEmpty() }.joinToString(": ") else o.getString("title")
        val at = o.optDouble("position_seconds", 0.0)
        val length = o.optDouble("duration_seconds", 0.0)
        val started = at > 0 && length > at
        val meta = buildList {
            if (episode) add("Series ${o.optInt("season_number")}, episode ${o.optInt("episode_number")}") else o.optInt("year").takeIf { it > 0 }?.let { add(it.toString()) }
            if (started) add("${span(length - at)} left") else if (episode) add(o.getString("title")) else {
                if (type == "movie") o.optInt("runtime").takeIf { it > 0 }?.let { add(span(it * 60.0)) }
                o.text("content_rating").takeIf { it.isNotEmpty() }?.let(::add)
                o.optJSONArray("genres")?.let { g -> (0 until minOf(2, g.length())).map(g::getString) }?.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
            }
        }
        val art = listOf("backdrop_url", "series_backdrop_url", "poster_url").firstNotNullOfOrNull { k -> o.text(k).takeIf { it.isNotEmpty() } }
        val state = o.optJSONObject("user_state")
        val play = o.text("play_content_id")
        val does = when { started -> "OK carries on where you stopped."; type == "series" || type == "season" -> if (play.isEmpty()) "OK opens it in Silo." else "OK plays the next episode."; else -> "OK plays it." }
        return Card(
            id = "silo:$id",
            kind = CardKind.TITLE,
            title = title,
            source = "Silo",
            meta = meta.joinToString(" \u00b7 "),
            hint = "$does Hold OK for more.",
            art = address(base, art.orEmpty()),
            progress = if (started) (at / length).toFloat() else -1f,
            // Without something to play, a series opens on its own page.
            target = play.ifEmpty { if (type == "series" || type == "season") "" else id },
            position = if (started) at else 0.0,
            logo = address(base, o.text("logo_url")),
            silo = SiloFacts(id, type, o.text("series_id").ifEmpty { if (type == "series") id else "" }, o.text("item_source"), o.text("progress_updated_at"),
                state?.optBoolean("in_watchlist") == true, state?.optBoolean("played") == true),
            quality = Quality.of(o.optJSONObject("overlay_summary")),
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

object FerryCards {
    private val COLOURS = intArrayOf(0xFF7A1F2B.toInt(), 0xFF7A5A10.toInt(), 0xFF1F4E8C.toInt(), 0xFF4B2E83.toInt(), 0xFF14506B.toInt(), 0xFF1E5B45.toInt())

    fun favourites(json: String): List<Card> = JSONArray(json).let { a ->
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val name = o.getString("name")
            val tvg = o.optString("tvgId").takeIf { it.isNotEmpty() && it != "null" }
            channel(i, o.getString("id"), name, tvg, o.optString("logo"))
        }
    }

    fun channel(i: Int, id: String, name: String, tvg: String?, logo: String?) = Card("ferry:$id", CardKind.CHANNEL, name, "Ferry", hint = "OK tunes in", big = name, colour = COLOURS[Math.floorMod(i, COLOURS.size)],
        logo = logo.orEmpty().takeIf { it.startsWith("http://") || it.startsWith("https://") }.orEmpty(),
        // This very channel: others can have the same guide id, which is only for if the playlist has renamed it.
        target = "ferry://channel/" + enc(id) + if (tvg != null) "?tvg=" + enc(tvg) else "")

    /** What a channel is showing, and what follows it. Times are epoch milliseconds. */
    data class Showing(val title: String, val start: Long, val stop: Long, val next: String, val nextStop: Long)

    /** Ferry's own list of what its favourites are showing, by card. */
    fun showing(json: String): Map<String, Showing> = JSONArray(json).let { a ->
        (0 until a.length()).map(a::getJSONObject).associate { o ->
            fun s(key: String) = o.optString(key).takeIf { it != "null" }.orEmpty()
            "ferry:" + o.getString("id") to Showing(s("title"), o.getLong("start"), o.getLong("stop"), s("next"), o.optLong("nextStop"))
        }
    }

    /** What plenty of people are probably watching: big matches under their own names, then the biggest channels. */
    class Popular(val cards: List<Card>, val showing: Map<String, Showing>)

    fun popular(json: String): Popular = JSONArray(json).let { a ->
        val all = List(a.length()) { a.getJSONObject(it) }
        val cards = favourites(JSONArray(all.map { it.getJSONObject("channel") }).toString()).mapIndexed { i, card ->
            val match = all[i].optString("match").takeIf { it != "null" }.orEmpty()
            if (match.isEmpty()) card else card.copy(title = match, source = all[i].optString("competition").takeIf { it != "null" && it.isNotEmpty() } ?: "Football")
        }
        Popular(cards, showing(JSONArray(all.map { it.getJSONObject("now") }).toString()))
    }

    /** The same cards, saying what's on at [now]. One whose programme has ended moves on to the next by itself. */
    fun on(cards: List<Card>, showing: Map<String, Showing>, now: Long, clock: (Long) -> String): List<Card> = cards.map { card ->
        if (card.kind != CardKind.CHANNEL) return@map card
        val s = showing[card.id]
        val (title, start, stop) = when {
            s == null -> null
            now < s.stop -> Triple(s.title, s.start, s.stop)
            s.next.isNotEmpty() && now < s.nextStop -> Triple(s.next, s.stop, s.nextStop)
            else -> null
        } ?: return@map card.copy(meta = "", progress = -1f, now = "")
        // A match is the headline, so the line below it says where, and the card under the badge says which.
        val match = card.title != card.big
        card.copy(meta = "${if (match) card.big else title} \u00b7 until ${clock(stop)}", progress = ((now - start).toFloat() / (stop - start).coerceAtLeast(1)).coerceIn(0f, 1f), now = if (match) card.title else title)
    }

    /**
     * What to say over a channel's own picture: what's on comes first, and which channel it is above. A match says that already,
     * and with nothing known about what's on there's only the channel to name.
     */
    fun onAir(card: Card): Card {
        if (card.kind != CardKind.CHANNEL || card.now.isEmpty() || card.title != card.big) return card
        val rest = card.meta.removePrefix(card.now).removePrefix(" \u00b7 ")
        return card.copy(title = card.now, source = card.big, meta = rest.replaceFirstChar { it.uppercase() })
    }

    /** A programme on a channel, on now or coming up. [bell] when there is a reminder for it. */
    data class Later(val title: String, val start: Long, val stop: Long, val bell: Boolean = false)

    fun later(json: String): List<Later> = objects(json) { Later(it.optString("title"), it.getLong("start"), it.getLong("stop"), it.optBoolean("reminder")) }

    /** What is known already about a channel, to show while Ferry is asked for the rest. */
    fun known(s: Showing?, now: Long): List<Later> = if (s == null) emptyList() else listOfNotNull(Later(s.title, s.start, s.stop), if (s.next.isEmpty()) null else Later(s.next, s.stop, s.nextStop)).filter { it.stop > now }

    /** Something on TV that was searched for, with the card of the channel it's on. */
    data class Found(val channel: Card, val title: String, val start: Long, val stop: Long, val bell: Boolean = false) {
        fun card(now: Long, zone: ZoneId): Card {
            val from = Instant.ofEpochMilli(start).atZone(zone)
            val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), from.toLocalDate())
            fun say(pattern: String) = from.format(DateTimeFormatter.ofPattern(pattern, Locale.UK))
            val clock = say("HH:mm")
            val on = start <= now
            return channel.copy(id = "tv:$start:${channel.id}", title = title, mark = if (bell && !on) Sign.BELL else Sign.NONE,
                progress = if (on) ((now - start).toFloat() / (stop - start).coerceAtLeast(1)).coerceIn(0f, 1f) else -1f,
                meta = "${channel.title} \u00b7 " + when { on -> "until ${Instant.ofEpochMilli(stop).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))}"; days == 0L -> "today at $clock"; days == 1L -> "tomorrow at $clock"; days < 7 -> "${say("EEEE")} at $clock"; else -> "${say("EEEE d MMMM")} at $clock" },
                now = when { on -> title; days == 0L -> "$clock $title"; days < 7 -> "${say("EEE")} $clock $title"; else -> "${say("d MMM")} $title" },
                hint = if (on) "OK tunes in" else if (bell) "Reminder set. OK takes it off." else "OK reminds you")
        }
    }

    fun found(json: String): List<Found> {
        val all = objects(json) { it }
        return favourites(JSONArray(all.map { it.getJSONObject("channel") }).toString()).zip(all) { c, o -> Found(c.copy(colour = COLOURS[Math.floorMod(c.id.hashCode(), COLOURS.size)]), o.optString("title"), o.getLong("start"), o.getLong("stop"), o.optBoolean("reminder")) }
    }

    /** Ferry's own name for the channel a card is about. */
    fun channel(card: Card) = card.id.substringAfter("ferry:")

    /** A reminder that is set, or has come due. [match] is a football match rather than a programme, and [channel] is then its competition. [every]: it's one of all there are to come. */
    data class Bell(val id: String, val channel: String, val title: String, val start: Long, val stop: Long, val match: String = "", val every: Boolean = false) {
        /** The same one, whichever of two lists it came from. */
        val key get() = if (match.isEmpty()) "$channel@$start" else match
        /** What to open for it. */
        val opens get() = if (match.isEmpty()) "ferry://channel/" + enc(id) else "ferry://football/" + enc(match)

        /** The corner note, two minutes before or whenever the TV was next on. */
        fun notice(now: Long, clock: (Long) -> String): Notice {
            val left = start - now
            val minutes = ((left + 59_999) / 60_000).toInt()
            val whenAt = when { left < -90_000 -> "Started at ${clock(start)}"; left < 30_000 -> "Starting now"; minutes == 1 -> "In 1 minute"; else -> "In $minutes minutes" }
            return Notice(title, whenAt + (if (match.isEmpty()) " on $channel" else ", $channel"), "bell:$id$match@$start", stays = Notice.BELL_MS, rank = Notice.SEEN, opens = opens, bell = true)
        }
    }

    fun bells(json: String): List<Bell> = objects(json) { o ->
        Bell(o.optString("channelId"), o.optString("channel"), o.optString("title"), o.getLong("start"), o.getLong("stop"), o.optString("fixtureId").takeIf { it != "null" }.orEmpty())
    }

    /** The same channels with a bell on those that have a reminder, and a word about what holding OK does. */
    fun ring(cards: List<Card>, bells: List<Bell>, now: Long, clock: (Long) -> String): List<Card> = cards.map { card ->
        if (card.kind != CardKind.CHANNEL) return@map card
        val next = bells.filter { "ferry:" + it.id == card.id && it.stop > now }.minByOrNull { it.start }
        card.copy(hint = "OK tunes in. Hold OK for what's on later.", mark = if (next == null) Sign.NONE else Sign.BELL,
            meta = if (next == null) card.meta else listOf(card.meta, "${next.title} at ${clock(next.start)}").filter { it.isNotEmpty() }.joinToString(" \u00b7 "))
    }

    private fun <T> objects(json: String, of: (JSONObject) -> T): List<T> = JSONArray(json).let { a -> List(a.length()) { of(a.getJSONObject(it)) } }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    const val GUIDE = "ferry:guide"

    /** Your channels, with the guide just before the first of them, where one press reaches it. The highlight starts on the channel: see [HomeNav]. */
    fun row(channels: List<Card>) = if (channels.isEmpty()) links else listOf(links[1]) + channels + links[0]

    /** Always there, so Live TV works before Ferry is paired. */
    val links = listOf(
        Card("ferry:last", CardKind.LINK, "Last channel", "Ferry", "Back to what was on", "OK tunes in", big = "Last channel", colour = 0xFF1B2F4A.toInt(), target = "ferry://last"),
        Card(GUIDE, CardKind.LINK, "TV guide", "Ferry", "Every channel, now and later", "OK opens it", big = "TV guide", colour = 0xFF1B2F4A.toInt(), target = "ferry://guide"),
    )
}
