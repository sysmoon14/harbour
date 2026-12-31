package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Child
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.data.streamOf
import kotlinx.coroutines.flow.Flow

// Live TV for a child: some of the channels, if that's what has been chosen for them, with favourites and a history of their own.
// What they can't have isn't in anything they're given. It doesn't say it's missing, either.

/** Which channels a child may have. [yes] and [no] were chosen one at a time, and go before whatever [lists] say. Null lists are all of them. */
class Fence(val lists: Set<String>?, val yes: Set<String> = emptySet(), val no: Set<String> = emptySet()) {
    /** Whether [row] is theirs. It has to be the channel as it's listed, rather than one of its spare streams. */
    fun lets(row: ChannelEntity): Boolean = when {
        row.hidden || row.id in no -> false
        row.id in yes || lists == null -> true
        else -> row.lists().any { it in lists }
    }

    /**
     * The [offered] lists as they are for this child, each with only as many as are theirs. [yes] and [no] are those channels themselves.
     * One of which they have nothing isn't there.
     */
    fun lists(offered: List<Listed>, yes: List<ChannelEntity>, no: List<ChannelEntity>): List<Listed> = offered.filter(Lists::sorted).mapNotNull { l ->
        fun Collection<ChannelEntity>.within() = count { l.id in it.lists() }
        val n = if (lists == null || l.id in lists) l.count - no.within() else yes.within()
        if (n > 0) l.copy(count = n) else null
    }

    companion object {
        /** Theirs first, in their order, and the rest as the playlist has them, rather than as somebody else has starred them. */
        fun sort(all: List<ChannelEntity>, stars: List<ChannelEntity>): List<ChannelEntity> {
            val at = stars.withIndex().associate { (i, c) -> c.id to i }
            return all.sortedWith(compareBy({ at[it.id] ?: Int.MAX_VALUE }, { it.sourceId }, { it.number ?: Int.MAX_VALUE }, { it.position }))
        }

        /** What has been [ticked] of the lists that were [offered]. Any that weren't stay as they were: they may be back when the Sky layout changes. */
        fun chosen(ticked: Set<String>, offered: Collection<String>, before: Set<String>?): Set<String> = ticked + (before.orEmpty() - offered.toSet())
    }
}

/** The lists a channel is in, other than those with everything in them. */
internal fun ChannelEntity.lists() = listOfNotNull(skySection?.let(Lists::sky), groupTitle?.let(Lists::group))

/** One child, against the channels there are now. */
internal class View(
    val child: Child, val fence: Fence,
    /** Their favourites, and those chosen one at a time, as they're listed. */
    val stars: List<ChannelEntity>, val yes: List<ChannelEntity>, val no: List<ChannelEntity>,
    /** Those that aren't Silo's to give them. */
    val barred: List<ChannelEntity> = emptyList(),
) {
    /** Everything that's theirs, once it has been asked for. */
    @Volatile var all: List<ChannelEntity>? = null
}

/** Live TV as the child whose profile is [id] has it. */
class Theirs internal constructor(private val tv: Tv, val id: String) {
    private val dao get() = tv.db.channels()
    private suspend fun view() = tv.view(id)

    /** Whether somebody has said which lists are theirs. */
    suspend fun chosen() = view().child.lists != null
    suspend fun starred(row: String): Boolean = view().stars.any { it.id == row }
    suspend fun stars(): Set<String> = view().stars.mapTo(HashSet()) { it.id }

    suspend fun favourites(): List<ChannelEntity> = view().stars

    /** [id]'s channel, or none if it isn't theirs. */
    suspend fun channel(id: String): ChannelEntity? = tv.channel(id)?.takeIf { view().fence.lets(tv.row(it)) }

    suspend fun numbered(number: Int): ChannelEntity? = view().fence.let { f -> dao.byShownNumber(number).firstOrNull { f.lets(tv.row(it)) } }

    suspend fun lists(): List<Listed> {
        val v = view()
        val sorted = v.fence.lists(tv.lists(), v.yes, v.no + v.barred)
        val rest = collected().map { (c, some) -> Listed(Lists.collection(c.id), c.name, some.size) }.filter { c -> sorted.none { it.name.equals(c.name, ignoreCase = true) && it.count == c.count } } + sorted
        val recents = recents().size
        val all = everything().size
        return listOfNotNull(
            if (v.stars.isEmpty()) null else Listed(Lists.MINE, "Your channels", v.stars.size),
            if (recents == 0) null else Listed(Lists.RECENT, "Recently watched", recents),
            if (all == 0) null else Listed(Lists.ALL, "All channels", all)) + rest
    }

    /** The collections Silo gives them, with whatever of each is theirs. */
    private suspend fun collected() = view().fence.let { f -> tv.collected(id).map { (c, some) -> c to some.filter(f::lets) }.filter { it.second.isNotEmpty() } }

    suspend fun inList(id: String): List<ChannelEntity> = when {
        id == Lists.MINE -> view().stars
        id == Lists.RECENT -> recents()
        id == Lists.ALL -> everything()
        Lists.section(id) != null -> view().fence.let { f -> tv.inList(id).filter(f::lets) }
        Lists.named(id) != null -> view().let { v -> Fence.sort(tv.inList(id).filter(v.fence::lets), v.stars) }
        Lists.collected(id) != null -> collected().firstOrNull { Lists.collection(it.first.id) == id }?.second.orEmpty()
        // A provider's own lists have everything in them, just as it comes.
        else -> emptyList()
    }

    private suspend fun recents(): List<ChannelEntity> {
        val v = view()
        // Not the view's: that lasts until something about the channels changes, and this is different every few minutes.
        val ids = tv.settings.children()[id]?.recents.orEmpty()
        return dao.byIds(ids).filter { it.primaryId == null && v.fence.lets(it) }.sortedBy { ids.indexOf(it.id) }
    }

    private suspend fun everything(): List<ChannelEntity> {
        val v = view()
        v.all?.let { return it }
        val sky = tv.settings.skyLayout()
        val all = if (v.fence.lists == null) tv.inList(Lists.ALL).filter(v.fence::lets).let { if (sky) it else Fence.sort(it, v.stars) }
            else (tv.lists().filter { Lists.sorted(it) && it.id in v.fence.lists }.flatMap { inList(it.id) } + v.yes.filter(v.fence::lets)).distinctBy { it.id }.let { all -> if (sky) all.sortedBy { it.skyNumber ?: Int.MAX_VALUE } else all }.take(Lists.MOST)
        return all.also { v.all = it }
    }

    /** A row for each of the first [most] lists, with as many as [each] of its channels. When nobody has said which are theirs, only those [meant] for children, and what Silo has been told they may have. */
    suspend fun shelves(most: Int, each: Int, meant: (String) -> Boolean): List<Pair<Listed, List<ChannelEntity>>> {
        val chosen = chosen()
        return lists().filter { Lists.collected(it.id) != null || Lists.sorted(it) && (chosen || meant(it.name)) }.take(most).map { it to inList(it.id).take(each) }.filter { it.second.isNotEmpty() }
    }

    suspend fun find(text: String): List<Found> = view().fence.let { tv.find(text, it::lets) }
    suspend fun shown(text: String): List<Found> = view().fence.let { tv.shown(text, it::lets) }
    suspend fun named(text: String): List<ChannelEntity> = view().fence.let { f -> tv.named(text).filter(f::lets) }

    // Changing it.

    /** One of their favourites, or no longer. The first time, they start from everybody's. */
    suspend fun star(id: String, on: Boolean) {
        val row = tv.row(tv.channel(id) ?: return)
        val had = view()
        val new = if (on) tv.marked(row) else null
        change { c ->
            val before = c.stars ?: had.stars.map { Marked(listOf(it.id), listOf(it.streamKey)) }
            c.copy(stars = before.filterNot { row.id in it.ids } + listOfNotNull(new))
        }
    }

    /** Their favourites, in this order. */
    suspend fun order(ids: List<String>) {
        val marks = view().stars.associate { it.id to tv.marked(it) }
        change { c -> c.copy(stars = ids.mapNotNull(marks::get) + marks.filterKeys { it !in ids }.values) }
    }

    /** They've had it on for long enough to count as watched. */
    suspend fun watched(id: String) {
        val row = tv.row(tv.channel(id) ?: return).id
        tv.settings.editChildren { all -> (all[this.id] ?: Child()).let { c -> all + (this.id to c.copy(recents = (listOf(row) + (c.recents - row)).take(RECENTS))) } }
    }

    /** Only the [ticked] of the lists that were [offered], or with null every channel there is. */
    suspend fun allow(ticked: Set<String>?, offered: Collection<String>) = change { it.copy(lists = if (ticked == null) null else Fence.chosen(ticked, offered, it.lists)) }

    /** Has one channel be theirs or not, whatever list it's in. Null leaves it to its list again. */
    suspend fun allow(id: String, on: Boolean?) {
        val row = tv.row(tv.channel(id) ?: return)
        val mark = tv.marked(row)
        fun List<Marked>.with(there: Boolean) = filterNot { m -> m.ids.any { it in mark.ids } } + if (there) listOf(mark) else emptyList()
        change { it.copy(yes = it.yes.with(on == true), no = it.no.with(on == false)) }
    }

    /** Whether [row] is theirs, and whether that was said of this very one. */
    suspend fun has(row: ChannelEntity): Pair<Boolean, Boolean> = view().let { v -> v.fence.lets(row) to (v.yes + v.no).any { it.id == row.id } }
    /** Those chosen one at a time. */
    suspend fun byHand(): List<ChannelEntity> = view().let { it.yes + it.no }
    suspend fun lets(): Set<String>? = view().child.lists

    private suspend fun change(how: (Child) -> Child) {
        tv.settings.editChildren { it + (id to how(it[id] ?: Child())) }
        tv.afresh()
    }

    private companion object { const val RECENTS = 20 }
}

fun Tv.theirs(id: String) = Theirs(this, id)

/** What each child has, as that changes. */
fun Tv.children(): Flow<Map<String, Child>> = settings.children

/** A channel as it's listed, from any of its streams. */
internal suspend fun Tv.row(c: ChannelEntity): ChannelEntity = c.primaryId?.let { db.channels().get(it) } ?: c

/** [row] in terms it can be found by later, whatever becomes of it. */
internal suspend fun Tv.marked(row: ChannelEntity): Marked = db.channels().streamsOf(row.id).take(STREAMS).ifEmpty { listOf(row) }.let { all -> Marked(all.map { it.id }, all.map { it.streamKey }) }
private const val STREAMS = 12

/** The channels these are now, as they're listed, for those that are still here. */
internal suspend fun Tv.found(marks: List<Marked>): Map<Marked, ChannelEntity> {
    if (marks.isEmpty()) return emptyMap()
    val dao = db.channels()
    val here = marks.flatMap { it.ids }.distinct().chunked(500).flatMap { dao.byIds(it) }.associateBy { it.id }
    val out = LinkedHashMap<Marked, ChannelEntity>()
    for (m in marks) (m.ids.firstNotNullOfOrNull(here::get) ?: m.streams.firstNotNullOfOrNull { streamed(it) })?.let { out[m] = row(it) }
    return out
}

/** The channel a stream belongs to, by its [streamKey]. */
private suspend fun Tv.streamed(key: String): ChannelEntity? {
    val source = key.substringBefore(':').toLongOrNull() ?: return null
    return db.channels().withStream(source, streamOf(key).removePrefix("/live/-/-")).firstOrNull { it.streamKey == key }
}

/** Marks every child's channels again as they are now, so that they can still be found after the next change too. */
internal suspend fun Tv.mend() {
    val now = settings.children().values.flatMap { it.stars.orEmpty() + it.yes + it.no }.distinct().let { all -> found(all).mapValues { (_, row) -> marked(row) } }
    if (now.all { (was, new) -> was == new }) return
    fun List<Marked>.mended() = map { m -> now[m]?.let { supply.marked(m, it) } ?: m }
    settings.editChildren { all -> all.mapValues { (_, c) -> c.copy(stars = c.stars?.mended(), yes = c.yes.mended(), no = c.no.mended()) } }
    afresh()
}

