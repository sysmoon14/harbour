package dev.sysmoon.harbour.tv.data

import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.net.SiloTv
import kotlinx.serialization.Serializable

/**
 * Silo's channels as this TV's own, each put beside the one Harbour channels has by that name, if there is one. Where it comes from is in its address,
 * which is no use to a player: Silo has to be asked for a seat in front of it first.
 */
object Lineup {
    /** All of it comes from the one place. */
    const val SOURCE = 1L
    private const val SILO = "silo:"
    private const val FAR = "far:"
    private const val MADE = "?made"
    /** What a channel's listings go by when nobody else has a name for it. */
    private const val KEY = "silo:"

    /** Whether [c] is one of Silo's. */
    fun silo(c: ChannelEntity): String? = c.streamUrl.takeIf { it.startsWith(SILO) }?.removePrefix(SILO)?.substringBefore('?')
    /** What Harbour channels calls [c]. */
    fun far(c: ChannelEntity): String? = if (c.streamUrl.startsWith(FAR)) c.streamUrl.removePrefix(FAR) else c.streamUrl.substringAfter("?far=", "").substringBefore('&').ifEmpty { null }
    /** It's from iPlayer, and there's a better way to that than by Silo. */
    fun bbc(c: ChannelEntity) = c.streamUrl.endsWith("&bbc")
    /** Somebody made it up in Silo, out of the library. Nobody else has it, and there's only the one way to play it. */
    fun made(c: ChannelEntity) = c.streamUrl.endsWith(MADE)
    /** Silo's name for a channel whose listings go by [key], if they're only to be had from there. */
    fun listed(key: String): String? = key.takeIf { it.startsWith(KEY) }?.removePrefix(KEY)
    private fun address(id: String, far: Far.Channel?) = SILO + id + (far?.let { "?far=${it.row}" + if (it.bbc) "&bbc" else "" } ?: "")

    /** One of the providers' streams, which isn't one of this TV's channels. */
    fun stream(f: Far.Channel) = ChannelEntity(id = f.row, sourceId = 0, name = f.name, tvgId = f.key, logo = f.logo, groupTitle = f.group, streamUrl = FAR + f.row, position = 0, number = f.number, catchupDays = f.days, rowCatchupDays = f.days, streamCount = f.streams)

    /** Letters and numbers only, as the two of them don't write everything the same. */
    private fun plain(name: String) = StreamQuality.matchKey(name)
    private fun number(s: String?) = s?.trim()?.let { it.toIntOrNull() ?: it.takeWhile(Char::isDigit).toIntOrNull() }?.takeIf { it > 0 }
    /** How sharp it is goes in a channel's name, as it does in a provider's. It's left out again wherever that's shown. */
    private fun tag(lines: Int?) = when { lines == null -> ""; lines >= 2160 -> " UHD"; lines == 1080 -> " FHD"; lines == 720 -> " HD"; else -> " ${lines}p" }

    /**
     * [silo]'s channels in order. [before] is how they were, and [own] the TV's channels from before it had Silo's, which keep what they're called: favourites,
     * reminders and everything else that's known of a channel goes by that. Without [far] for the moment, what it last said of each still holds.
     */
    fun rows(silo: List<SiloTv.Channel>, far: List<Far.Channel>?, before: List<ChannelEntity>, own: List<ChannelEntity>, address: (String) -> String, now: Long): List<ChannelEntity> {
        val listed = silo.mapTo(HashSet()) { it.id }
        val had = before.filter { silo(it) in listed }.associateBy { silo(it)!! }
        val theirs = if (far != null) pair(silo.filter { !it.made }, far, { it.name }, { number(it.number) }, { it.group }, { it.name }, { it.number }, { it.group })
            else had.mapNotNull { (id, c) -> far(c)?.let { id to Far.Channel(it, c.name, c.number, c.groupTitle, c.epgKey, c.logo, StreamQuality.parse(c.name).height, c.streamCount, c.catchupDays, bbc(c)) } }.toMap()
        val taken = had.values.mapTo(HashSet()) { it.id }
        val new = silo.filter { it.id !in had }
        // By what its listings go by first, as nothing else says as surely that it's the same one.
        val free = own.filter { it.id !in taken && it.primaryId == null }
        val byKey = free.groupBy { it.epgKey }
        val ids = HashMap<String, String>()
        for (s in new) theirs[s.id]?.let { f -> byKey[f.key].orEmpty().filter { it.id !in taken }.let { all -> all.firstOrNull { it.shownNumber == f.number } ?: all.firstOrNull { plain(it.name) == plain(f.name) } ?: all.singleOrNull() } }?.let { ids[s.id] = it.id; taken += it.id }
        pair(new.filter { it.id !in ids }, free.filter { it.id !in taken }, { it.name }, { number(it.number) }, { it.group }, { it.name }, { it.skyNumber ?: it.number }, { it.groupTitle }, loosely = false).forEach { (s, c) -> ids[s] = c.id }

        // With some of a group numbered and others not, the others are a list of their own, after those that are.
        val mixed = silo.filter { number(it.number) != null }.mapNotNullTo(HashSet()) { it.group }
        return silo.mapIndexed { i, s ->
            val f = theirs[s.id]
            val old = had[s.id]
            val n = number(s.number)
            ChannelEntity(
                id = old?.id ?: ids[s.id] ?: Rows.channelId(SOURCE, "silo", s.id), sourceId = SOURCE,
                name = s.name + tag(f?.lines), tvgId = f?.key ?: (KEY + s.id), logo = f?.logo ?: logo(s.logo, old?.logo, address, now),
                groupTitle = s.group?.let { if (n == null && it in mixed) "$it (more)" else it }, streamUrl = if (s.made) SILO + s.id + MADE else address(s.id, f), position = i, number = n,
                catchupDays = f?.days ?: 0, rowCatchupDays = f?.days ?: 0, streamCount = f?.streams ?: 1, skyNumber = n, skySection = if (n != null) s.group else null)
        }
    }

    /** Lists of channels without numbers, which go after the rest. */
    fun extras(rows: List<ChannelEntity>): Set<String> = rows.filter { it.skyNumber == null }.mapNotNullTo(LinkedHashSet()) { it.groupTitle }

    /** Silo's pictures are only good for a day, and each time it's asked it gives another address for the same one. There's no need for that until the last has nearly run out. */
    private fun logo(new: String?, old: String?, address: (String) -> String, now: Long): String? {
        val it = address(new ?: return null)
        fun runsOut(url: String) = Regex("[?&]exp=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000) ?: Long.MAX_VALUE
        return if (old != null && old.substringBefore('?') == it.substringBefore('?') && runsOut(old) > now + 6 * 3_600_000L) old else it
    }

    /** Which of [b] each of [a] is, by its id: with the same name and number, or name and group, or else a name that only one of each has. [loosely]: or just a number that only one of each has. */
    private fun <B> pair(a: List<SiloTv.Channel>, b: List<B>, name: (SiloTv.Channel) -> String, number: (SiloTv.Channel) -> Int?, group: (SiloTv.Channel) -> String?, nameOf: (B) -> String, numberOf: (B) -> Int?, groupOf: (B) -> String?, loosely: Boolean = true): Map<String, B> {
        val out = HashMap<String, B>()
        val left = b.toMutableSet()
        fun go(one: (SiloTv.Channel) -> Any?, other: (B) -> Any?, only: Boolean) {
            val here = a.filter { it.id !in out }.groupBy(one)
            val there = left.groupBy(other)
            for ((k, some) in here) {
                val all = there[k ?: continue] ?: continue
                if (only && (some.size > 1 || all.size > 1)) continue
                some.zip(all).forEach { (s, t) -> out[s.id] = t; left -= t }
            }
        }
        go({ s -> number(s)?.let { plain(name(s)) to it } }, { t -> numberOf(t)?.let { plain(nameOf(t)) to it } }, false)
        go({ s -> plain(name(s)) to group(s) }, { t -> plain(nameOf(t)) to groupOf(t) }, false)
        go({ s -> plain(name(s)).ifEmpty { null } }, { t -> plain(nameOf(t)).ifEmpty { null } }, true)
        // Somebody has called it something else in Silo.
        if (loosely) go({ s -> number(s) }, { t -> numberOf(t) }, true)
        return out
    }
}

/** Whose favourites have been handed to Silo, and what has been starred here since that Silo hasn't been told of: by person, and then by Silo's name for the channel. */
@Serializable
data class Stars(val handed: Set<String> = emptySet(), val waiting: Map<String, Map<String, Boolean>> = emptyMap()) {
    fun of(who: String) = waiting[who].orEmpty()
    fun with(who: String, channel: String, on: Boolean) = copy(waiting = waiting + (who to of(who) + (channel to on)))
    /** Silo knows that [channel] is, or isn't, unless it has been changed again meanwhile. */
    fun told(who: String, channel: String, on: Boolean) = if (of(who)[channel] != on) this else copy(waiting = (waiting + (who to of(who) - channel)).filterValues { it.isNotEmpty() })
}
