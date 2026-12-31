package dev.sysmoon.harbour.tv.data

/**
 * Providers often list one channel several times: "Disney Jr. FHD (1080p)", "… HD (720p)",
 * "… SD (576p)", plus "backup" feeds. These are folded into one guide row that plays the best
 * stream and keeps the rest as fallbacks.
 */
object Duplicates {
    /**
     * Groups duplicates within one source and returns every channel with [ChannelEntity.primaryId],
     * [ChannelEntity.quality] and [ChannelEntity.streamCount] set. Channels match when they share a
     * guide ID and have the same name once quality tags are stripped (so regional variants or +1
     * channels that borrow an EPG id don't merge). Providers often keep whole groups of quality
     * variants ("Sports UHD 4K", "Sports (HEVC)"), so matching spans groups.
     *
     * The best stream becomes the primary. It takes the earliest member's group and list position,
     * and the user's favourite/order from whichever member carried them, so the row doesn't move
     * when a refresh picks a different best stream. Streams in groups the user has hidden are
     * never used for a visible row.
     */
    fun merge(channels: List<ChannelEntity>, enabled: Boolean): List<ChannelEntity> {
        val scored = channels.map { it.copy(quality = StreamQuality.parse(it.name).score, primaryId = null, streamCount = 1) }
        if (!enabled) return scored

        fun guideId(ch: ChannelEntity) = ch.tvgId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val sharing = scored.groupingBy { guideId(it) }.eachCount()
        val groups = scored.groupBy { ch ->
            val tvg = guideId(ch)
            // Most guide IDs are used once: no need to work out those names.
            if (tvg == null || sharing[tvg] == 1) ch.id else "${ch.hidden}\u0000$tvg\u0000${StreamQuality.matchKey(ch.name)}"
        }
        return groups.values.flatMap { members ->
            if (members.size == 1) return@flatMap members
            val ranked = members.sortedWith(compareByDescending<ChannelEntity> { it.quality }.thenBy { it.position })
            val first = members.minBy { it.position }
            val primary = ranked.first().copy(
                groupTitle = first.groupTitle,
                position = first.position,
                number = first.number ?: ranked.first().number,
                favourite = members.any { it.favourite },
                sortOrder = members.minOf { it.sortOrder },
                hidden = members.all { it.hidden },
                streamCount = members.size,
                rowCatchupDays = members.maxOf { it.catchupDays },
            )
            listOf(primary) + ranked.drop(1).map {
                it.copy(primaryId = primary.id, favourite = false, sortOrder = Int.MAX_VALUE)
            }
        }
    }
}
