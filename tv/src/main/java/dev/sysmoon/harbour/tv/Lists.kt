package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.GroupSummary
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.epgKey
import kotlinx.coroutines.flow.first

/** A list of channels to choose from, and how many are in it. */
data class Listed(val id: String, val name: String, val count: Int)

/** One of a channel's streams. [best] is what plays unless one has been [picked]. */
data class Feed(val id: String, val name: String, val quality: String?, val best: Boolean, val picked: Boolean, val archive: Boolean)

object Lists {
    const val MINE = "mine"
    const val RECENT = "recent"
    const val ALL = "all"
    private const val SKY = "sky:"
    private const val GROUP = "group:"
    private const val SOURCE = "source:"
    /** More than anyone goes through, and a playlist can have tens of thousands. */
    const val MOST = 2_000

    fun sky(section: String) = SKY + section
    fun group(name: String) = GROUP + name
    fun source(id: Long, group: String?) = "$SOURCE$id:${group.orEmpty()}"

    /** Every list there is, in the order they're offered. With a Sky layout its sections take the place of the provider's groups, but for the [extras]. */
    fun all(mine: Int, recent: Int, total: Int, sky: List<GroupSummary>, extras: Set<String>, groups: List<String>, counts: Map<String, Int>): List<Listed> = buildList {
        if (mine > 0) add(Listed(MINE, "Your channels", mine))
        if (recent > 0) add(Listed(RECENT, "Recently watched", recent))
        if (total == 0) return@buildList
        add(Listed(ALL, "All channels", if (sky.isEmpty()) total else sky.sumOf { it.count }))
        sky.forEach { add(Listed(sky(it.name), it.name, it.count)) }
        for (g in groups) if (sky.isEmpty() || g in extras) counts[g]?.let { add(Listed(group(g), g, it)) }
    }

    internal fun section(id: String) = if (id.startsWith(SKY)) id.removePrefix(SKY) else null
    internal fun named(id: String) = if (id.startsWith(GROUP)) id.removePrefix(GROUP) else null
    /** A section or a group, rather than one of those with a bit of everything. */
    fun sorted(l: Listed) = section(l.id) != null || named(l.id) != null
    /** A category exactly as a provider has it. */
    internal fun category(id: String): Pair<Long, String?>? =
        if (!id.startsWith(SOURCE)) null else id.removePrefix(SOURCE).let { rest -> rest.substringBefore(':').toLongOrNull()?.to(rest.substringAfter(':').ifEmpty { null }) }
}

suspend fun Tv.lists(): List<Listed> {
    val dao = db.channels()
    val recents = settings.recents()
    val sky = if (settings.skyLayout()) dao.observeSkySections().first() else emptyList()
    return Lists.all(
        mine = dao.favourites().size, recent = if (recents.isEmpty()) 0 else dao.byIds(recents).count { !it.hidden }, total = dao.observeVisibleCount().first(),
        sky = sky, extras = if (sky.isEmpty()) emptySet() else settings.skyExtraGroups(),
        groups = dao.observeGroups().first(), counts = dao.observeGroupCounts().first().associate { it.name to it.count })
}

/** The first [most] lists after everybody's own, each with as many as [each] of its channels. */
suspend fun Tv.shelves(most: Int, each: Int): List<Pair<Listed, List<ChannelEntity>>> = lists().filter(Lists::sorted).take(most)
    .map { l -> l to (Lists.named(l.id)?.let { db.channels().observeGroup(it, each).first() } ?: inList(l.id).take(each)) }.filter { it.second.isNotEmpty() }

/** The providers' own categories, just as they send them. A way to a stream that none of the other lists has. */
suspend fun Tv.categories(): List<Listed> = if (given != null) far { groups() }.orEmpty() else repository.providerList.categories().let { all ->
    val several = all.distinctBy { it.sourceId }.size > 1
    all.map { Listed(Lists.source(it.sourceId, it.name), (it.name ?: "No category") + if (several) " (${it.source})" else "", it.count) }
}

/** The channels in one of the [lists] or [categories], in order. */
suspend fun Tv.inList(id: String): List<ChannelEntity> {
    val dao = db.channels()
    Lists.section(id)?.let { return dao.observeSkySection(it).first() }
    Lists.named(id)?.let { return dao.observeGroup(it, Lists.MOST).first() }
    if (given != null && Lists.category(id) != null) return far { group(id) }.orEmpty().map(::know)
    Lists.category(id)?.let { (source, group) -> return repository.providerList.streams(source, group).map { it.channel } }
    return when (id) {
        Lists.MINE -> dao.favourites()
        Lists.RECENT -> settings.recents().let { ids -> dao.byIds(ids).filter { !it.hidden }.sortedBy { ids.indexOf(it.id) } }
        else -> (if (settings.skyLayout()) dao.skyAll() else emptyList()).ifEmpty { dao.observeFirst(Lists.MOST).first() }
    }
}

/** What some channels are showing between two times, by [ChannelEntity.epgKey]. Where guides overlap, the latest to start wins, as it does everywhere else. */
suspend fun Tv.listings(keys: List<String>, from: Long, until: Long): Map<String, List<ProgrammeEntity>> {
    val here = keys.distinct().chunked(500).flatMap { db.programmes().window(it, from, until) }.groupBy { it.channelKey }.mapValues { (_, all) -> tidy(all) }
    if (given == null) return here
    // The guide here is only for channels that are here.
    val away = keys.distinct().filter { it !in here }.let { bare -> if (bare.isEmpty()) bare else db.channels().allEpgKeys().toHashSet().let { own -> bare.filter { it !in own } } }
    return if (away.isEmpty()) here else here + far { listings(away, from, until) }.orEmpty()
}

/** In order, each over by the time the next one starts. */
internal fun tidy(all: List<ProgrammeEntity>): List<ProgrammeEntity> {
    val out = ArrayList<ProgrammeEntity>(all.size)
    for (p in all.sortedBy { it.start }) {
        val last = out.lastOrNull()
        if (last != null && p.start < last.stop) {
            // Two guides, a minute out.
            if (p.title == last.title) continue
            out[out.lastIndex] = last.copy(stop = p.start)
        }
        out += p
    }
    return out
}

/** When the listings run out. */
suspend fun Tv.lastListing(): Long = db.programmes().lastStop() ?: 0

/** The channel with this number, whichever list it's in. */
suspend fun Tv.numbered(number: Int): ChannelEntity? = db.channels().byShownNumber(number).firstOrNull()

// ---- Changing a channel

suspend fun Tv.star(id: String, on: Boolean) {
    val c = channel(id) ?: return
    if (given != null) {
        // Only what Silo has can be one of its favourites. It's told as soon as it can be, and nothing here waits for that.
        val silo = Lineup.silo(c) ?: return
        given.silo.whose?.let { who -> settings.editStars { it.with(who, silo, on) } }
        tell()
    }
    db.channels().setFavourite(c.primaryId ?: c.id, on)
    afresh()
    // A new one goes to the end, rather than wherever it was when it was last one.
    if (on) db.channels().favourites().filter { it.id != (c.primaryId ?: c.id) }.mapNotNull { it.sortOrder.takeIf { o -> o != Int.MAX_VALUE } }.maxOrNull()?.let { db.channels().setSortOrder(c.primaryId ?: c.id, it + 1) }
}

/** Takes a channel out of every list, or puts it back. */
suspend fun Tv.hide(id: String, on: Boolean) { channel(id)?.let { db.channels().setHidden(it.primaryId ?: it.id, on); afresh() } }

/** Those taken out one at a time. */
suspend fun Tv.hidden(): List<ChannelEntity> = db.channels().observeHiddenChannels().first()

/** What [id] can play, in the order it would be tried. */
suspend fun Tv.feeds(id: String): List<Feed> {
    val c = channel(id) ?: return emptyList()
    if (given != null) return Lineup.far(c)?.let { far -> far { streams(if (id.startsWith(Tv.EXACTLY)) id else far) } }.orEmpty()
    val picked = settings.pinnedStreams()[c.primaryId ?: c.id]
    val all = streams(c)
    val pinned = all.any { it.id == picked }
    return all.mapIndexed { i, s -> Feed(s.id, s.name, StreamQuality.parse(s.name).label, best = i == 0 && !pinned && all.size > 1, picked = s.id == picked, archive = s.catchupDays > 0) }
}

/** Has [id] start from [stream] from now on, or from whichever is best. */
suspend fun Tv.pick(id: String, stream: String?) {
    val c = channel(id) ?: return
    if (given != null) {
        given.far.pick(requireNotNull(Lineup.far(c)) { "Harbour channels hasn\u2019t got that one" }, stream)
        picked[c.id] = System.nanoTime() / 1_000_000 + 60_000
        return
    }
    settings.setPinnedStream(c.primaryId ?: c.id, stream)
    // Whatever went wrong with it before, it's been asked for.
    if (stream != null) settings.setStreamFailures(stream, emptyList(), keepAfter = 0)
}

/** [id] has been on for long enough to count as watched. */
suspend fun Tv.watched(id: String) {
    val c = channel(id) ?: return
    settings.pushRecent(c.primaryId ?: c.id)
    settings.setLastChannelId(c.primaryId ?: c.id)
}
