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
