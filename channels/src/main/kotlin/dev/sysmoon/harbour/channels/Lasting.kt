package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.streamKey
import kotlinx.serialization.Serializable

/**
 * What Silo knows each channel by. Favourites, history and what a child may watch all hang on it there, and a provider can rename a
 * channel, or drop its best copy, whenever it likes. So a channel keeps the name it was first given for as long as anything about it
 * can be recognised: its row, one of its streams, or its place on a Sky box.
 */
object Lasting {
    @Serializable
    data class Name(val id: String, val row: String, val streams: List<String> = emptyList(), val sky: Int? = null, /** Last in the list, by day. */ val seen: Long = 0)

    /** The names after [rows] have been given theirs, each a channel and all its streams, along with whose is whose by the channel's id. */
    fun name(known: List<Name>, rows: List<Pair<ChannelEntity, List<ChannelEntity>>>, today: Long): Pair<List<Name>, Map<String, String>> {
        val left = known.associateByTo(LinkedHashMap()) { it.id }
        val given = HashMap<String, Name>()
        fun pass(find: (ChannelEntity, List<ChannelEntity>) -> Name?) {
            for ((row, streams) in rows) if (row.id !in given) find(row, streams)?.takeIf { it.id in left }?.let { given[row.id] = it; left -= it.id }
        }
        // What is surest goes first, for every channel, so that a guess never takes a name from the channel it belongs to.
        val byRow = known.associateBy { it.row }
        pass { row, _ -> byRow[row.id] }
        val byStream = HashMap<String, Name>().apply { known.forEach { n -> n.streams.forEach { putIfAbsent(it, n) } } }
        pass { _, streams -> streams.firstNotNullOfOrNull { byStream[it.streamKey]?.takeIf { n -> n.id in left } } }
        val bySky = known.filter { it.sky != null }.sortedBy { it.seen }.associateBy { it.sky }
        pass { row, _ -> row.skyNumber?.let(bySky::get) }

        val taken = known.mapTo(HashSet()) { it.id }
        val now = rows.map { (row, streams) ->
            val id = given[row.id]?.id ?: generateSequence(1) { it + 1 }.map { if (it == 1) row.id else "${row.id}-$it" }.first { it !in taken }.also { taken += it }
            Name(id, row.id, streams.map { it.streamKey }.sorted(), row.skyNumber, today)
        }
        // One that isn't there just now may well come back.
        return (now + left.values.filter { today - it.seen <= KEPT_DAYS }).sortedBy { it.id } to now.associate { it.row to it.id }
    }

    private const val KEPT_DAYS = 120
}
