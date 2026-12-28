package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** That a title is on its way out of the library: on which [day], how many days are [left], and whether somebody has said it's to stay. */
data class Leaves(val day: LocalDate, val left: Int, val kept: Boolean) {
    /** For the corner of its card. */
    val pill: String get() = if (left <= 0) "Today" else if (left == 1) "Tomorrow" else "$left days"

    /** A sentence about it. */
    val line: String get() = when {
        kept -> "Kept, so it won't be deleted."
        // Scryer's next run takes it, some time in the next few hours.
        left < 0 -> "Leaves any time now."
        left == 0 -> "Leaves today."
        left == 1 -> "Leaves tomorrow."
        else -> "Leaves in $left days, on ${Leaving.date(day)}."
    }

    /** The same, and what can be done about it from its card. */
    val hint: String get() = "$line Hold OK to ${if (kept) "change your mind" else "keep it"}."

    /** After its name, among all the others. */
    val fate: String get() = if (kept) "is staying" else "leaves ${Leaving.day(day, left)}"

    /** Beside what would change it. */
    val note: String get() = Leaving.brief(day, left).let { if (kept) "Would leave $it" else "Leaves $it" }
}

/** One title that Scryer's rules have picked to delete. [ids] is what Silo could call it, the likeliest first, and [due] is when, in epoch milliseconds. */
data class Leaver(val id: String, val title: String, val ids: List<String>, val due: Long, val kept: Boolean = false) {
    fun leaves(today: LocalDate, zone: ZoneId): Leaves {
        val day = Instant.ofEpochMilli(due).atZone(zone).toLocalDate()
        return Leaves(day, ChronoUnit.DAYS.between(today, day).toInt(), kept)
    }

    fun toJson(): JSONObject = JSONObject().put("i", id).put("t", title).put("s", JSONArray(ids)).put("d", due).put("k", kept)

    companion object {
        fun of(o: JSONObject) = Leaver(o.getString("i"), o.getString("t"), o.getJSONArray("s").let { a -> List(a.length()) { a.getString(it) } }, o.getLong("d"), o.optBoolean("k"))
    }
}

/**
 * What Scryer is going to delete, and when. Its rules decide that, and give each title some days' grace first. A title with the tag
 * [KEEP] is left alone, and Scryer looks once more just before it deletes anything, so it's never too late to add it.
 */
object Leaving {
    /** The tag that Scryer's rules leave alone. */
    const val KEEP = "keep"
    const val ROW = "leaving"
    /** The card at the front of the row, for going through them all. */
    const val ALL = "leaving:all"
    /** What the note about it opens. */
    const val OPENS = "leaving:"
    /** How many days before they go it says so. */
    const val NOTICE = 3
    /** As many as Scryer lists at once. */
    private const val MOST = 200

    /** Scryer said no, and why. */
    class Refused(val code: String, message: String) : Exception(message)

    // What's said about it.

    private val WEEKDAY = DateTimeFormatter.ofPattern("EEEE d", Locale.UK)
    private val DATE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
    fun date(day: LocalDate): String = day.format(DATE)
    private val SHORT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    internal fun brief(day: LocalDate, left: Int) = if (left <= 0) "today" else if (left == 1) "tomorrow" else day.format(SHORT)
    internal fun day(day: LocalDate, left: Int) = if (left <= 0) "today" else if (left == 1) "tomorrow" else date(day)

    private fun many(n: Int) = if (n == 1) "1 title" else "$n titles"

    /** How many go, and between which days. */
    fun summary(all: List<Leaves>): String {
        val going = all.filter { !it.kept }.sortedBy { it.day }
        if (going.isEmpty()) return "You've kept them all"
        val (first, last) = going.first() to going.last()
        val leave = "${many(going.size)} ${if (going.size == 1) "leaves" else "leave"} "
        if (first.day == last.day) return leave + if (first.left <= 1) day(first.day, first.left) else "on ${date(first.day)}"
        return leave + "between ${if (first.day.month == last.day.month && first.day.year == last.day.year) first.day.format(WEEKDAY) else date(first.day)} and ${date(last.day)}"
    }

    /** Over all of them at once. */
    fun tally(all: List<Leaves>): String = all.count { it.kept }.let { "OK keeps one, and OK again lets it go. $it kept, ${all.size - it} leaving." }

    /** What there is to say at the top of the screen, if some go soon and nobody has been [told] about that day yet. The day comes with it, to be remembered. */
    fun notice(all: List<Leaver>, today: LocalDate, zone: ZoneId, told: String): Pair<Notice, String>? {
        val soon = all.filter { !it.kept }.map { it to it.leaves(today, zone) }.filter { it.second.left in 0..NOTICE }
        // Days that have been told about are over with, and so are any before them.
        val next = soon.filter { it.second.day.toString() > told }.minByOrNull { it.second.day }?.second ?: return null
        val those = soon.filter { it.second.day == next.day }
        val at = if (next.left <= 1) day(next.day, next.left) else "on " + next.day.format(DateTimeFormatter.ofPattern("EEEE", Locale.UK))
        val one = those.singleOrNull()?.first
        return Notice(if (one != null) "${one.title} goes $at" else "${those.size} titles go $at", if (one != null) "Nobody has kept it" else "Nobody has kept them", "leaving",
            stays = Notice.BELL_MS, opens = OPENS, bell = true, icon = "clock", does = "choose", short = at.removePrefix("on ").replaceFirstChar(Char::uppercase)) to next.day.toString()
    }

    // Onto the cards.

    /** The same cards, with when each goes on those that do. An episode goes when its show does. */
    fun mark(cards: List<Card>, by: Map<String, Leaver>, today: LocalDate, zone: ZoneId): List<Card> = cards.map { card ->
        val next = of(card, by)?.leaves(today, zone)
        if (card.leaves == next) card else card.copy(leaves = next)
    }

    fun of(card: Card, by: Map<String, Leaver>): Leaver? = card.silo?.takeIf { card.kind == CardKind.TITLE && by.isNotEmpty() }?.let { f -> by[f.id] ?: by[f.series] }
    fun by(all: List<Leaver>): Map<String, Leaver> = HashMap<String, Leaver>().apply { for (l in all) for (id in l.ids) putIfAbsent(id, l) }

    /**
     * Their own row, soonest first, or null with nothing going. In front of them is a card for going through them [all], which is there to
     * be stepped back to: see [HomeNav]. [cards] are those that Silo has, and [going] is what's on Carry on, which knows best how far anyone has got.
     */
    fun row(all: List<Leaves>, cards: List<Card>, going: List<Card>): Row? {
        if (all.isEmpty()) return null
        return Row(ROW, "Leaving soon", listOf(Card(ALL, CardKind.LINK, "Choose what to keep", "Scryer", summary(all), "OK shows them all, so you can tick the ones to keep.",
            big = "Go through them all", colour = 0xFF1B2F4A.toInt(), now = many(all.size))) + cards.filter { it.leaves != null }.map { card -> place(card, going) })
    }

    /** Where they've got to in it, which moves on while what's known about the title doesn't. */
    private fun place(card: Card, going: List<Card>): Card {
        val f = card.silo ?: return card
        val on = going.firstOrNull { it.silo?.id == f.id || f.series.isNotEmpty() && it.silo?.series == f.series }
        return if (on == null) card.copy(position = 0.0, progress = -1f) else card.copy(target = on.target, position = on.position, progress = on.progress)
    }

    /** Something goes in the next few days and nobody has kept it. That's when there's a note about it, too. */
    fun near(all: List<Leaves>): Boolean = all.any { !it.kept && it.left <= NOTICE }

    /**
     * [rows] with that one last, out of the way of what the tab is for. While something is [near] it's second instead, where it's seen
     * without being in front of anything new.
     */
    fun among(rows: List<Row>, row: Row?, near: Boolean): List<Row> = rows.filter { it.id != ROW }.let { if (row == null) it else if (near) it.take(1) + row + it.drop(1) else it + row }

    // Asking Scryer.

    /** What people paste is often a page they looked at. */
    fun address(typed: String): String {
        val url = typed.trim().substringBefore('?').substringBefore('#').trimEnd('/').removeSuffix("/graphql").trimEnd('/')
        val whole = if (url.startsWith("http://") || url.startsWith("https://")) url else "http://$url"
        // Its pages are all under its own root.
        return PAGES.fold(whole) { at, page -> if ("/$page" in at.substringAfter("://")) at.substringBefore("://") + "://" + at.substringAfter("://").substringBefore("/$page") else at }
    }
    private val PAGES = listOf("settings", "movies", "series", "anime", "activity", "wanted", "calendar", "login")

    /** Everything that is waiting to go. Rules that are only being tried out never delete anything, so they don't count. */
    fun ask(tags: Boolean = false): JSONObject = body("query { lifecycleInstanceGates { enabled actionsPaused } " +
        "lifecycleCandidates(states: [OBSERVING, PENDING_ACTION, DUE], ruleStates: [ENABLED], limit: $MOST) { titleId titleName subjectKind dueAt actions { heads } }" +
        (if (tags) " titleTagDefinitions { label }" else "") + " }")

    /** One title that's waiting, before it's known what else it's called. */
    data class Due(val id: String, val title: String, val at: Long)
    /** [idle] says why nothing is going, when Scryer isn't deleting anything at all. */
    class Waiting(val all: List<Due>, val idle: String)

    fun waiting(o: JSONObject): Waiting {
        val gates = o.optJSONObject("lifecycleInstanceGates")
        if (gates != null && !gates.optBoolean("enabled", true)) return Waiting(emptyList(), "Scryer's clean-up rules are switched off")
        if (gates?.optBoolean("actionsPaused") == true) return Waiting(emptyList(), "Scryer has paused its clean-up, so nothing is leaving")
        // The same one can be waiting under two rules, and goes with the first.
        return Waiting(o.objects("lifecycleCandidates").filter { it.optString("subjectKind") == "title" && deletes(it) && ID.matches(it.optString("titleId")) }
            .mapNotNull { c -> time(c.optString("dueAt"))?.let { Due(c.getString("titleId"), c.optString("titleName"), it) } }.sortedBy { it.at }.distinctBy { it.id }, "")
    }

    /** Rules can do other things to a title, like tagging it. An older one doesn't say what it does, and deleting is what they were for. */
    private fun deletes(o: JSONObject) = o.optJSONObject("actions")?.optJSONArray("heads")?.let { a -> List(a.length()) { a.optString(it) } }.let { it == null || it.any { h -> h == "DELETE_FILES" || h == "DELETE_TITLE" } }
    private fun time(s: String) = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

    /** Whether the tag can be used at all: Scryer only takes ones it has been told of. */
    fun tagged(o: JSONObject) = o.objects("titleTagDefinitions").any { it.optString("label") == KEEP }

    /** What some titles are called elsewhere, and whether they're being kept. A few at a time. */
    fun names(some: List<Due>): JSONObject = body(some.withIndex().joinToString(" ", "query { ", " }") { (i, d) -> "t$i: title(id: \"${d.id}\") { id facet tags externalIds { source value } imdbId }" })
    const val EACH = 25

    fun leavers(some: List<Due>, o: JSONObject): List<Leaver> = some.mapIndexedNotNull { i, d ->
        // Gone since it was listed.
        val t = o.optJSONObject("t$i") ?: return@mapIndexedNotNull null
        Leaver(d.id, d.title, ids(t), d.at, kept(t))
    }
    private fun kept(t: JSONObject) = t.optJSONArray("tags").let { a -> List(a?.length() ?: 0) { a!!.optString(it) } }.any { it.equals(KEEP, true) }

    /** Silo names a title after what it's called elsewhere, and this is the order it goes in. Anime is a series to Silo. */
    private fun ids(t: JSONObject): List<String> {
        val all = t.objects("externalIds").map { it.optString("source").lowercase() to it.optString("value").trim().lowercase() } + ("imdb" to (if (t.isNull("imdbId")) "" else t.optString("imdbId").trim().lowercase()))
        val movie = t.optString("facet") == "MOVIE"
        return (if (movie) listOf("tmdb", "imdb", "tvdb") else listOf("tvdb", "tmdb", "imdb")).flatMap { from ->
            all.filter { it.first == from && (if (from == "imdb") IMDB else NUMBER).matches(it.second) }.map { "${if (movie) "movie" else "series"}-$from-${it.second}" }
        }.distinct()
    }
    private val IMDB = Regex("tt\\d+")
    private val NUMBER = Regex("\\d+")
    private val ID = Regex("[\\w-]+")

    fun keep(id: String, on: Boolean): JSONObject = body("mutation(\$input: UpdateTitleTagsInput!) { updateTitleTags(input: \$input) { id tags } }")
        .put("variables", JSONObject().put("input", JSONObject().put("titleIds", JSONArray().put(id)).put(if (on) "add" else "remove", JSONArray().put(KEEP))))
    /** Whether that's how it is now. */
    fun kept(id: String, o: JSONObject, on: Boolean) = o.objects("updateTitleTags").any { it.optString("id") == id && kept(it) == on }

    /** What was asked for, or a [Refused]. Scryer says it went wrong inside an answer that arrived safely. With several things asked at once, [some] of them will do. */
    fun answer(o: JSONObject, some: Boolean = false): JSONObject {
        if (some) o.optJSONObject("data")?.let { d -> if (d.keys().asSequence().any { !d.isNull(it) }) return d }
        o.optJSONArray("errors")?.optJSONObject(0)?.let { e -> throw Refused(e.optJSONObject("extensions")?.optString("code").orEmpty(), e.optString("message")) }
        return o.optJSONObject("data") ?: throw Refused("", "Scryer sent nothing back")
    }

    private fun body(query: String) = JSONObject().put("query", query)
    private fun JSONObject.objects(key: String): List<JSONObject> = optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.optJSONObject(it) }.filterNotNull() }
}
