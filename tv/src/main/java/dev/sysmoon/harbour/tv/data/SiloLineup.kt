package dev.sysmoon.harbour.tv.data

import kotlinx.serialization.Serializable

/**
 * A channel as it was when it came straight from its provider. Whatever has been said about a channel is kept under its [id] there:
 * that it's a favourite, or a child's, or has a reminder. [of] is the channel it was a copy of.
 */
@Serializable
data class KnownChannel(val id: String, val source: Long, val name: String, val url: String, val tvg: String? = null, val logo: String? = null, val group: String? = null,
    val number: Int? = null, val sky: Int? = null, val of: String? = null) {
    constructor(c: ChannelEntity) : this(c.id, c.sourceId, c.name, c.streamUrl, c.tvgId, c.logo, c.groupTitle, c.number, c.skyNumber, c.primaryId)

    /** As it stood in the lists then, for finding which copy of it had been chosen. */
    fun entity() = ChannelEntity(id, source, name, tvg, logo, group, url, 0, number, primaryId = of, quality = StreamQuality.parse(name).score)
}

/**
 * Silo's channels as rows here. One that was here before is still the same channel: whoever keeps the list for Silo starts from the same
 * providers and goes by the same rules, so it has the same name, and nearly always the same number.
 */
object SiloLineup {
    /** Goes before the id of a channel of Silo's, where there would be a stream's address. */
    const val PREFIX = "silo:"

    /** Channels that are only listed for the football they may have. They're for finding a match, and not for the guide. */
    val FOOTBALL = setOf("Football", "Football clubs", "Football events")

    /** Which of the [known] channels each of Silo's is, by Silo's id for it. No two are the same one. */
    fun match(listed: List<SiloChannel>, known: List<KnownChannel>): Map<String, KnownChannel> {
        // The one with a number of Sky's first: it's the one that was in the guide.
        val rows = known.filter { it.of == null }.sortedBy { it.sky == null }
        val found = LinkedHashMap<String, KnownChannel>()
        val taken = HashSet<String>()
        fun pass(by: Map<out Any?, List<KnownChannel>>, key: (SiloChannel) -> Any?) {
            for (s in listed) if (s.id !in found) key(s)?.let { by[it] }?.firstOrNull { it.id !in taken }?.let { found[s.id] = it; taken += it.id }
        }
        val names = HashMap<String, String>()
        fun name(k: KnownChannel) = names.getOrPut(k.id) { plain(StreamQuality.displayName(k.name)) }
        fun number(s: SiloChannel) = s.number?.toIntOrNull()
        pass(rows.groupBy { name(it) to (it.sky ?: it.number) }) { s -> number(s)?.let { plain(s.name) to it } }
        pass(rows.groupBy(::name)) { plain(it.name) }
        // The same place in Sky's guide is the same channel, whichever provider's name for it was used.
        pass(rows.filter { it.sky != null }.groupBy { it.sky }) { s -> number(s).takeIf { placed(s) } }
        return found
    }

    /** The rows for [listed], in order. Whatever wasn't known here before belongs to [main], as does a channel whose provider isn't in [sources] any more. */
    fun rows(listed: List<SiloChannel>, known: Map<String, KnownChannel>, sources: Set<Long>, main: Long, picture: (String) -> String?): List<ChannelEntity> {
        val ids = HashSet<String>()
        return listed.mapIndexedNotNull { i, s ->
            val k = known[s.id]
            val home = k?.source?.takeIf { it in sources } ?: main
            val id = if (k == null) ChannelRepository.channelId(main, PREFIX, s.id) else if (home == k.source) k.id else ChannelRepository.channelId(home, k.tvg, k.name)
            if (!ids.add(id)) return@mapIndexedNotNull null
            val number = s.number?.toIntOrNull()
            ChannelEntity(
                id = id, sourceId = home, name = k?.name ?: s.name, tvgId = k?.tvg, logo = k?.logo ?: s.logo?.let(picture), groupTitle = s.group, streamUrl = k?.url ?: (PREFIX + s.id),
                position = i, number = if (placed(s)) k?.number else number, skyNumber = number.takeIf { placed(s) }, skySection = s.group.takeIf { placed(s) },
            )
        }
    }

    /** It has its place in Sky's guide. */
    private fun placed(s: SiloChannel) = s.group in SECTIONS && s.number?.toIntOrNull() != null
    private val SECTIONS = SkyLineup.SECTIONS.values.toSet()
    private val SPACES = Regex("\\s+")
    /** A playlist can't have a double quote in a name, so it comes with single ones. */
    private fun plain(name: String) = name.trim().lowercase().replace('"', '\'').replace(SPACES, " ")
}
