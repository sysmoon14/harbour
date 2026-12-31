package dev.sysmoon.harbour.tv.play

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.XtreamClient
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** What is left of [streams], best first, without those already tried and those named as sharper than [max] lines. */
internal fun suitable(streams: List<ChannelEntity>, skip: Set<String>, max: Int?): List<ChannelEntity> =
    streams.filter { it.id !in skip && (max == null || (StreamQuality.parse(it.name).height ?: 0) <= max) }

/**
 * Whether a TV account has a stream to spare. A picture behind the menus must never cost another TV what it's watching, and
 * some providers make room for a new stream by dropping an old one. Asking takes a moment, so a yes holds for a minute.
 */
internal class Spare(private val clock: () -> Long = System::currentTimeMillis, private val usage: suspend (String) -> XtreamClient.Usage?) {
    private val asked = ConcurrentHashMap<Long, Long>()

    suspend fun on(source: Long, url: String): Boolean {
        val now = clock()
        asked[source]?.let { if (now - it in 0 until HOLDS_MS) return true }
        // Not saying isn't the same as being full. The provider will turn the stream down itself if it is.
        val u = withTimeoutOrNull(PATIENCE_MS) { usage(url) }
        if (u != null && u.allowed > 0 && u.inUse >= u.allowed) return false
        asked[source] = now
        return true
    }

    private companion object {
        const val HOLDS_MS = 60_000L
        const val PATIENCE_MS = 1_500L
    }
}

/**
 * How a channel's streams are ordered for playback and fallback: the stream the viewer pinned
 * first, then streams that have been failing moved down, keeping the channel's own streams ahead
 * of backups borrowed from other rows (other ITV 1 regions on 103).
 */
object StreamOrder {
    /** Failures older than this no longer count against a stream. */
    const val FAILURE_WINDOW_MS = 48 * 3_600_000L
    /** Failures kept per stream; more than this changes nothing. */
    const val MAX_FAILURES = 5

    fun order(
        own: List<ChannelEntity>,
        backups: List<ChannelEntity>,
        pinnedId: String?,
        failures: Map<String, List<Long>>,
        now: Long,
    ): List<ChannelEntity> {
        fun recent(s: ChannelEntity) = failures[s.id].orEmpty().count { now - it < FAILURE_WINDOW_MS }
        // A stable sort: streams with no recent failures keep the best-first order.
        val ranked = own.sortedBy(::recent) + backups.sortedBy(::recent)
        val pinned = ranked.firstOrNull { it.id == pinnedId } ?: return ranked
        return listOf(pinned) + (ranked - pinned)
    }

    /** A failure of [streamId] at [now], keeping only recent ones, at most one a minute. */
    fun recordFailure(failures: List<Long>, now: Long): List<Long> {
        val recent = failures.filter { now - it < FAILURE_WINDOW_MS }
        if (recent.any { now - it < 60_000 }) return recent
        return (recent + now).takeLast(MAX_FAILURES)
    }
}
