package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.archiveDays
import dev.sysmoon.harbour.tv.data.epgKey

/** What a channel is showing now, and what follows. Times are epoch milliseconds. */
data class OnNow(
    val id: String,
    val title: String,
    val start: Long,
    val stop: Long,
    val next: String? = null,
    val nextStop: Long? = null,
    val picture: String? = null,
    val nextPicture: String? = null,
)

/** One thing plenty of people are probably watching. [match] names it when that's why ("Leeds v Everton"), with its [competition]. */
data class Popular(val channel: ChannelEntity, val now: OnNow, val match: String? = null, val competition: String? = null)

/** What one channel's [listings] say is on at [now]. Where guides overlap, the latest to start wins. */
internal fun onAir(listings: List<ProgrammeEntity>, now: Long): ProgrammeEntity? = listings.filter { it.start <= now && it.stop > now }.maxByOrNull { it.start }

/** The programme on air at [now] for each of [channels] that has one. */
internal fun nowOn(channels: List<ChannelEntity>, listings: List<ProgrammeEntity>, now: Long): List<OnNow> {
    val byKey = listings.groupBy { it.channelKey }
    return channels.mapNotNull { c ->
        val shown = byKey[c.epgKey].orEmpty()
        val on = onAir(shown, now) ?: return@mapNotNull null
        // Only what follows straight on: a gap in the guide isn't "next".
        val next = shown.filter { it.start in on.stop - 60_000..on.stop + 300_000 && it.stop > on.stop }.minByOrNull { it.start }
        OnNow(c.id, on.title, on.start, on.stop, next?.title, next?.stop, on.picture, next?.picture)
    }
}

/** A programme coming up on a channel. [reminder]: there is one set for it. */
data class Upcoming(val title: String, val start: Long, val stop: Long, val reminder: Boolean = false)

/** What is on at [now] and what follows, in order. Where guides overlap, only one of them is listed. */
internal fun later(listings: List<ProgrammeEntity>, reminded: Set<Long>, now: Long, most: Int): List<Upcoming> {
    val first = onAir(listings, now)
    val out = ArrayList<ProgrammeEntity>()
    if (first != null) out += first
    for (p in listings.sortedBy { it.start }) {
        if (out.size >= most) break
        if (p.start > now && p.start >= (out.lastOrNull()?.stop ?: 0) - 60_000) out += p
    }
    return out.map { Upcoming(it.title, it.start, it.stop, it.start in reminded) }
}

/** One programme found by its name, on the channel it would be watched on. */
data class Found(val channel: ChannelEntity, val title: String, val start: Long, val stop: Long, val reminder: Boolean = false)

/** Letters, digits and single spaces, so how a title is punctuated doesn't matter. */
private fun plainTitle(s: String): String =
    java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .filterNot { it == '\'' || it == '\u2019' || Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        .replace("&", " and ").replace(NOT_WORD, " ").trim()
private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

/** What to ask the database for: the words in order with anything between them, and "hells" finding "Hell's". */
internal fun titlePattern(q: String): String = java.text.Normalizer.normalize(q.lowercase(), java.text.Normalizer.Form.NFC)
    // The database only knows capitals from small letters in plain English, so any other letter may be anything.
    .filterNot { it == '\'' || it == '\u2019' }.map { if (it in 'a'..'z' || it in '0'..'9') it else if (it.isLetterOrDigit()) '_' else ' ' }.joinToString("")
    .split(' ').filter { it.isNotEmpty() && it != "and" }
    .joinToString("%") { w -> if (w.length > 3 && w.last() in "st") w.dropLast(1) + "%" + w.last() else w }

/**
 * Those of [listings] with a word starting [q]: what's on now, then the soonest, and at any one time
 * the programme called exactly that before the rest and the first channels in the guide before
 * others. The same programme at the same time on several channels is one result, on the first of
 * [channels] to have it ("EastEnders" and "EastEnders: 25/12/2026" at the same minute are the same),
 * and one that's on every day doesn't push out the rest (less so when it's the very one asked for).
 */
internal fun found(q: String, listings: List<ProgrammeEntity>, channels: List<ChannelEntity>, reminded: Set<Pair<String, Long>>, now: Long, most: Int): List<Found> {
    val asked = plainTitle(q)
    val rank = HashMap<String, Int>()
    val best = HashMap<String, ChannelEntity>()
    channels.sortedWith(compareBy({ it.skyNumber == null }, { it.skyNumber ?: 0 }, { it.position })).forEachIndexed { i, c -> if (best.putIfAbsent(c.epgKey, c) == null) rank[c.epgKey] = i }
    val onNow = HashSet<String>()
    val starting = HashMap<Long, MutableList<Pair<String, String>>>()
    fun again(p: ProgrammeEntity, title: String): Boolean {
        if (p.start <= now && !onNow.add(title)) return true
        val others = starting.getOrPut(p.start) { ArrayList() }
        val main = plainTitle(p.title.substringBefore(':').substringBefore(" - "))
        return others.any { (whole, start) -> whole == title || whole == main || start == title } || !others.add(title to main)
    }
    val showings = HashMap<String, Int>()
    return listings.asSequence().filter { it.stop > now && it.channelKey in best }
        .map { it to plainTitle(it.title) }.filter { (_, title) -> " $asked" in " $title" }
        // Some guides give a film's year and some don't.
        .map { (p, title) -> p to title.replace(YEAR_AT_END, "") }
        .sortedBy { (p, _) -> rank[p.channelKey] }.filterNot { (p, title) -> again(p, title) }
        .sortedWith(compareBy({ (p, _) -> if (p.start <= now) 0L else p.start }, { (_, title) -> title != asked }))
        .filter { (_, title) -> showings.merge(title, 1, Int::plus)!! <= if (title == asked) 6 else 3 }
        .take(most).map { (p, _) -> Found(best.getValue(p.channelKey), p.title, p.start, p.stop, (p.channelKey to p.start) in reminded) }.toList()
}

/**
 * Those of [listings] that are over and can be watched again, the latest showing first. One that's repeated is there once for each
 * channel at most, and no more than three times.
 */
internal fun shown(q: String, listings: List<ProgrammeEntity>, channels: List<ChannelEntity>, now: Long, most: Int): List<Found> {
    val asked = plainTitle(q)
    val best = HashMap<String, ChannelEntity>()
    val rank = HashMap<String, Int>()
    channels.sortedWith(compareBy({ it.skyNumber == null }, { it.skyNumber ?: 0 }, { it.position })).forEachIndexed { i, c -> if (best.putIfAbsent(c.epgKey, c) == null) rank[c.epgKey] = i }
    val showings = HashMap<String, Int>()
    val told = HashSet<Pair<Any, String>>()
    return listings.asSequence().filter { p -> p.stop <= now && best[p.channelKey]?.let { it.archiveDays > 0 && p.start > now - it.archiveDays * 86_400_000L } == true }
        .map { it to plainTitle(it.title).replace(YEAR_AT_END, "") }.filter { (_, title) -> " $asked" in " $title" }
        .sortedWith(compareBy({ (p, _) -> -p.start }, { (p, _) -> rank[p.channelKey] }))
        // The same thing at the same time on another channel, or a repeat on this one.
        .filter { (p, title) -> told.add(p.start to title) && (title == asked || told.add(p.channelKey to title)) && showings.merge(title, 1, Int::plus)!! <= if (title == asked) 6 else 3 }
        .take(most).map { (p, _) -> Found(best.getValue(p.channelKey), p.title, p.start, p.stop) }.toList()
}
private val YEAR_AT_END = Regex("(?<=.) (?:19|20)\\d\\d$")
