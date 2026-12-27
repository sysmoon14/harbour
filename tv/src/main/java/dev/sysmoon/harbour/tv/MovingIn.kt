package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelPrefs
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Everything someone has set up in Ferry: playlists with their logins, which groups are hidden, the Sky layout, My teams, and each
 * channel's star, place and picked stream. The guide isn't in it, as each app downloads its own.
 */
@Serializable
data class FerryExport(
    val ferryExport: Int = 1,
    /** False when the logins were left out. */
    val includesPasswords: Boolean = true,
    val from: String = "",
    val sources: List<ExportSource> = emptyList(),
    val settings: ExportSettings = ExportSettings(),
    val channels: List<ExportChannel> = emptyList(),
    /** Streams picked by hand. Null from a Ferry too old to say. */
    val picks: List<ExportPick>? = null,
)

@Serializable
data class ExportSource(
    /** This source's id on the exporting device; channels and Sky picks refer to it. */
    val ref: Long,
    val name: String,
    val type: SourceType,
    val url: String,
    val username: String? = null,
    val password: String? = null,
    val epgUrl: String? = null,
    val refreshHours: Int = 12,
)

@Serializable
data class ExportSettings(
    val hiddenGroups: List<String> = emptyList(),
    val mergeDuplicates: Boolean = true,
    val skyLayout: Boolean = false,
    val skyRegion: Int = 45,
    val skyExtraGroups: List<String> = emptyList(),
    /** Sky number → stream key ("<source ref>:x<stream id>"). */
    val skyOverrides: Map<String, String> = emptyMap(),
    val backupEpgUrls: List<String> = emptyList(),
    val resumeLastChannel: Boolean = true,
    // Null in files from before these were included: leave this box's own alone.
    val myTeams: List<String>? = null,
    val competitions: List<String>? = null,
    val sportsGuides: Boolean? = null,
    val idleStopHours: Int? = null,
    val guideComfortable: Boolean? = null,
    val goalAlerts: Boolean? = null,
)

@Serializable
data class ExportChannel(
    val source: Long,
    val name: String,
    val tvgId: String? = null,
    val streamUrl: String,
    val favourite: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = Int.MAX_VALUE,
    /** Which of the playlist's channels with this name and guide ID it is, counting from 1. */
    val nth: Int = 1,
    /** False: hidden or shown because its group is, not by hand. */
    val own: Boolean = true,
    /** Set, with no name, for a channel its playlist doesn't have just now: its id on the box the file is from. */
    val id: String? = null,
)

/** A channel, in terms another box can find it by: ids are made from the source's own number, which differs. */
@Serializable
data class ExportRef(val source: Long, val name: String, val tvgId: String? = null, val nth: Int = 1, val id: String? = null)

/** [stream] is played first for [channel]. */
@Serializable
data class ExportPick(val channel: ExportRef, val stream: ExportRef)

/** Moving in from Ferry. Nothing here touches the database, so every rule can be tested. */
object MovingIn {
    private val json = Json { ignoreUnknownKeys = true }
    fun read(text: String): FerryExport = json.decodeFromString(FerryExport.serializer(), text)

    /** What moving in does to the playlists here. [ids]: Ferry's number for a source, and the one here. */
    class Plan(
        val ids: Map<Long, SourceEntity>, val add: List<Pair<Long, SourceEntity>>, val remove: List<SourceEntity>,
        /** Already here, but the provider has to be asked again. */
        val reload: Set<Long>,
    )

    /** Pairs the playlists of [e] with the [existing] ones by server and login, so moving in twice changes nothing that is already right. */
    fun plan(existing: List<SourceEntity>, e: FerryExport, mergeChanged: Boolean): Plan {
        val left = existing.toMutableList()
        val found = HashMap<Long, SourceEntity>()
        for (src in e.sources) left.firstOrNull {
            it.type == src.type && src.url.isNotBlank() && it.url.trimEnd('/') == src.url.trimEnd('/') && it.username.orEmpty() == src.username.orEmpty()
        }?.let { found[src.ref] = it; left.remove(it) }
        val ids = found.mapValues { (ref, old) ->
            val src = e.sources.first { it.ref == ref }
            old.copy(name = src.name, refreshHours = src.refreshHours, password = src.password ?: old.password, epgUrl = src.epgUrl)
        }
        return Plan(
            ids = ids,
            add = e.sources.filter { it.ref !in found }.map { src ->
                src.ref to SourceEntity(name = src.name, type = src.type, url = src.url, username = src.username, password = src.password, epgUrl = src.epgUrl, refreshHours = src.refreshHours)
            },
            remove = left,
            reload = ids.filter { (ref, new) -> mergeChanged || loadsDifferently(found.getValue(ref), new) }.values.map { it.id }.toSet(),
        )
    }

    /** The provider would be asked for something else: a new name or refresh time isn't that. */
    fun loadsDifferently(a: SourceEntity, b: SourceEntity) =
        a.type != b.type || a.url != b.url || a.username.orEmpty() != b.username.orEmpty() ||
            a.password.orEmpty() != b.password.orEmpty() || a.epgUrl.orEmpty() != b.epgUrl.orEmpty()

    /** "<id>-2" is the playlist's second channel with that name and guide ID. */
    private fun idOf(source: Long, tvgId: String?, name: String, nth: Int) =
        ChannelRepository.channelId(source, tvgId, name).let { if (nth > 1) "$it-$nth" else it }

    /** The choices for each source here, from Ferry's numbering ([ids]) to the one here. */
    fun prefs(e: FerryExport, ids: Map<Long, Long>): Map<Long, List<ChannelPrefs>> {
        val byRef = e.channels.groupBy { it.source }
        return ids.entries.associate { (ref, id) -> id to choices(id, byRef[ref].orEmpty()) }
    }
    private fun choices(id: Long, channels: List<ExportChannel>) =
        channels.map { ChannelPrefs(it.id ?: idOf(id, it.tvgId, it.name, it.nth), it.favourite, it.hidden.takeIf { _ -> it.own }, it.sortOrder, it.streamUrl) }

    fun pins(picks: List<ExportPick>, ids: Map<Long, Long>): Map<String, String> {
        fun id(r: ExportRef) = r.id ?: ids[r.source]?.let { idOf(it, r.tvgId, r.name, r.nth) }
        return picks.mapNotNull { p -> (id(p.channel) ?: return@mapNotNull null) to (id(p.stream) ?: return@mapNotNull null) }.toMap()
    }

    /** Channels put on a Sky number by hand, "<source>:<stream>", from Ferry's numbering to the one here. */
    fun overrides(picked: Map<String, String>, ids: Map<Long, Long>): Map<Int, String> = picked.mapNotNull { (n, key) ->
        val number = n.toIntOrNull() ?: return@mapNotNull null
        val id = ids[key.substringBefore(':').toLongOrNull()] ?: return@mapNotNull null
        number to "$id:${key.substringAfter(':')}"
    }.toMap()
}
