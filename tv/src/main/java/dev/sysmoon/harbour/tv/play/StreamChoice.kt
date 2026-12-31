package dev.sysmoon.harbour.tv.play

import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.data.StreamQuality

/** A channel's streams as Home Assistant offers them. */
object StreamChoice {
    /** Option for "let Harbour choose" in Home Assistant's stream select. */
    const val AUTOMATIC = "Automatic"

    /**
     * One label per stream for Home Assistant's select, unique even when the playlist names several
     * streams the same ("BBC One · 1080p", "BBC One · 1080p (2)").
     */
    fun labels(streams: List<Feed>): List<String> {
        val seen = HashMap<String, Int>()
        return streams.map { s ->
            val base = listOfNotNull(StreamQuality.displayName(s.name), s.quality).joinToString(" · ")
            val n = seen.merge(base, 1, Int::plus)!!
            if (n == 1) base else "$base ($n)"
        }
    }
}
