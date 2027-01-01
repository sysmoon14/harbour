package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Collected
import dev.sysmoon.harbour.tv.data.GroupSummary
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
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
    private const val COLLECTION = "collection:"
    private const val SOURCE = "source:"
    /** In place of Silo's name for a collection: the channels made there that are in none. */
    internal const val VIRTUAL = "virtual"
    /** More than anyone goes through, and a playlist can have tens of thousands. */
    const val MOST = 2_000

    fun sky(section: String) = SKY + section
    fun group(name: String) = GROUP + name
    fun collection(id: String) = COLLECTION + id
    fun source(id: Long, group: String?) = "$SOURCE$id:${group.orEmpty()}"

    /** Every list there is, in the order they're offered. What somebody has put together themselves goes before what the channels came sorted into. With a Sky layout its sections take the place of the provider's groups, but for the [extras]. */
    fun all(mine: Int, recent: Int, total: Int, sky: List<GroupSummary>, extras: Set<String>, groups: List<String>, counts: Map<String, Int>, collections: List<Listed> = emptyList()): List<Listed> = buildList {
        if (mine > 0) add(Listed(MINE, "Your channels", mine))
        if (recent > 0) add(Listed(RECENT, "Recently watched", recent))
        if (total == 0) return@buildList
        add(Listed(ALL, "All channels", if (sky.isEmpty()) total else sky.sumOf { it.count }))
        val sorted = sky.map { Listed(sky(it.name), it.name, it.count) } + groups.filter { sky.isEmpty() || it in extras }.mapNotNull { g -> counts[g]?.let { Listed(group(g), g, it) } }
        // One that only follows a group is that group again.
        addAll(collections.filter { c -> sorted.none { it.name.equals(c.name, ignoreCase = true) && it.count == c.count } })
        addAll(sorted)
    }

    internal fun section(id: String) = if (id.startsWith(SKY)) id.removePrefix(SKY) else null
    internal fun named(id: String) = if (id.startsWith(GROUP)) id.removePrefix(GROUP) else null
    /** Silo's name for a collection somebody has made there. */
    fun collected(id: String) = if (id.startsWith(COLLECTION)) id.removePrefix(COLLECTION) else null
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
        groups = dao.observeGroups().first(), counts = dao.observeGroupCounts().first().associate { it.name to it.count },
        collections = collected("").map { (c, channels) -> Listed(Lists.collection(c.id), c.name, channels.size) })
}

/** What's in each of [person]'s collections, as it is now. One with nothing left in it isn't there. */
internal suspend fun Tv.collected(person: String): List<Pair<Collected, List<ChannelEntity>>> {
    val all = settings.collected()[person].orEmpty()
    if (all.isEmpty()) return emptyList()
    val here = all.flatMap { it.channels }.distinct().chunked(500).flatMap { db.channels().byIds(it) }.filter { !it.hidden && it.primaryId == null }.associateBy { it.id }
    return all.map { c -> c to c.channels.mapNotNull(here::get) }.filter { it.second.isNotEmpty() }
}

/** The first [most] lists after everybody's own, each with as many as [each] of its channels. */
suspend fun Tv.shelves(most: Int, each: Int): List<Pair<Listed, List<ChannelEntity>>> = lists().filter { Lists.sorted(it) || Lists.collected(it.id) != null }.take(most)
    .map { l -> l to (Lists.named(l.id)?.let { db.channels().observeGroup(it, each).first() } ?: inList(l.id).take(each)) }.filter { it.second.isNotEmpty() }

/** The providers' own categories, just as they send them. A way to a stream that none of the other lists has. */
suspend fun Tv.categories(): List<Listed> = supply.categories()

/** The channels in one of the [lists] or [categories], in order. */
suspend fun Tv.inList(id: String): List<ChannelEntity> {
    val dao = db.channels()
    Lists.section(id)?.let { return dao.observeSkySection(it).first() }
    Lists.named(id)?.let { return dao.observeGroup(it, Lists.MOST).first() }
    Lists.collected(id)?.let { of -> return collected("").firstOrNull { it.first.id == of }?.second.orEmpty() }
    if (Lists.category(id) != null) return supply.inCategory(id)
    return when (id) {
        Lists.MINE -> dao.favourites()
        Lists.RECENT -> settings.recents().let { ids -> dao.byIds(ids).filter { !it.hidden }.sortedBy { ids.indexOf(it.id) } }
        else -> (if (settings.skyLayout()) dao.skyAll() else emptyList()).ifEmpty { dao.observeFirst(Lists.MOST).first() }
    }
}

/** What some channels are showing between two times, by [ChannelEntity.epgKey]. Where guides overlap, the latest to start wins, as it does everywhere else. */
suspend fun Tv.listings(keys: List<String>, from: Long, until: Long): Map<String, List<ProgrammeEntity>> {
    val here = keys.distinct().chunked(500).flatMap { db.programmes().window(it, from, until) }.groupBy { it.channelKey }.mapValues { (_, all) -> tidy(all) }
    // The guide here is only for channels that are here.
    val away = keys.distinct().filter { it !in here }.let { bare -> if (bare.isEmpty()) bare else db.channels().allEpgKeys().toHashSet().let { own -> bare.filter { it !in own } } }
    return if (away.isEmpty()) here else here + supply.listings(away, from, until)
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
    if (!supply.star(c, on)) return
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
suspend fun Tv.feeds(id: String): List<Feed> = supply.feeds(id)

/** Has [id] start from [stream] from now on, or from whichever is best. */
suspend fun Tv.pick(id: String, stream: String?) { channel(id)?.let { supply.pick(it, stream) } }

/** [id] has been on for long enough to count as watched. */
suspend fun Tv.watched(id: String) {
    val c = channel(id) ?: return
    settings.pushRecent(c.primaryId ?: c.id)
    settings.setLastChannelId(c.primaryId ?: c.id)
}
