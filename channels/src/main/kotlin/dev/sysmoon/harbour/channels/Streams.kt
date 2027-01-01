package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.XtreamClient
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.repository
import dev.sysmoon.harbour.tv.streams
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Which of a channel's streams Silo is sent to. Whether a stream works is only known by what Silo does next: it comes back for the same
 * channel within seconds of one that doesn't.
 */
class Streams(
    private val streams: suspend (ChannelEntity) -> List<ChannelEntity>,
    /** Where a stream is to be had, or null if it can't be just now. */
    private val address: suspend (ChannelEntity) -> String?,
    private val usage: suspend (ChannelEntity) -> XtreamClient.Usage?,
    private val failed: suspend (channel: String, stream: String) -> Unit,
    private val ask: () -> Boolean,
    /** Where Silo should be sent for an address, given what it calls itself. */
    private val onward: suspend (url: String, agent: String?) -> String = { url, _ -> url },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** [round]: Silo doesn't go to the provider itself, so there's no need to find out where that would lead it. */
    constructor(tv: Tv, round: () -> Boolean = { false }, ask: () -> Boolean) : this(
        streams = tv::streams, address = { tv.choose(Tv.EXACTLY + it.id).stream?.url },
        usage = { tv.repository.accountUsage(it.streamUrl) }, failed = tv::failed, ask = ask, onward = Onward().let { o -> { url, agent -> if (round()) url else o.from(url, agent) } },
    )

    sealed interface Answer {
        /** [straight]: iPlayer turns away anybody who comes by a VPN. */
        class Go(val url: String, val straight: Boolean = false) : Answer
        /** Other TVs have every stream the provider allows. */
        data object Full : Answer
        data object Nothing : Answer
    }

    private class Given(val channel: String, val stream: String, val at: Long)
    private var last: Given? = null
    private val tried = HashMap<String, Set<String>>()
    private val doubted = HashSet<String>()

    suspend fun open(channel: ChannelEntity, agent: String? = null): Answer {
        val row = channel.primaryId ?: channel.id
        took(row)?.let { (stream, sure) ->
            Logs.i(TAG, "${channel.displayName}: Silo is back already, so on to another stream")
            if (sure) failed(row, stream)
        }
        val all = streams(channel)
        // With none left to try, it's back to the best.
        val left = synchronized(this) { all.filter { it.id !in tried[row].orEmpty() }.ifEmpty { tried -= row; all } }
        val full = HashMap<Long, XtreamClient.Usage>()
        for (s in left) {
            val bbc = BbcIplayer.isBbc(s.streamUrl)
            if (!bbc) {
                if (s.sourceId in full) continue
                val u = taken(s)
                if (u != null) { full[s.sourceId] = u; continue }
            }
            val url = (address(s) ?: continue).let { if (bbc) it else onward(it, agent) }
            synchronized(this) { last = Given(row, s.id, clock()) }
            Logs.i(TAG, "${channel.displayName}: sent to ${s.name}" + if (all.size > 1) ", one of ${all.size}" else "")
            return Answer.Go(url, straight = bbc)
        }
        Logs.i(TAG, "${channel.displayName}: ${if (full.isEmpty()) "none of its streams can be had" else "the provider says every stream is in use: ${full.values.joinToString { "${it.inUse} of ${it.allowed}" }}"}")
        return if (full.isEmpty()) Answer.Nothing else Answer.Full
    }

    /**
     * The stream [row] was sent to a moment ago, if it looks not to have worked: nobody went to another channel and back in between.
     * With it, whether that's sure enough to be remembered. It is within seconds, or the second time.
     */
    @Synchronized private fun took(row: String): Pair<String, Boolean>? {
        val g = last
        if (g == null || g.channel != row || clock() - g.at > SOON_MS) { tried -= row; return null }
        tried[row] = tried[row].orEmpty() + g.stream
        return g.stream to (clock() - g.at < HELD_MS || !doubted.add(g.stream))
    }

    /** Somebody has said which stream [row] is to start from, so when Silo comes back for it that isn't because the last one didn't work. */
    @Synchronized fun afresh(row: String) { if (last?.channel == row) last = null; tried -= row }

    /**
     * A TV has [row] by way of Silo and it came up, or they didn't stay to see. They let go of it the moment they leave, so when Silo is soon back for it
     * that's only somebody coming back, unless nobody has said this again by then.
     */
    @Synchronized fun well(row: String) { last?.takeIf { it.channel == row }?.let { doubted -= it.stream; last = null }; tried -= row }

    /** What the provider says of its streams, if they're all taken. Changing channel, Silo has only just let go of the last one, and a provider takes a moment to notice. */
    private suspend fun taken(s: ChannelEntity): XtreamClient.Usage? {
        if (!ask()) return null
        var last: XtreamClient.Usage? = null
        repeat(LOOKS) { n ->
            if (n > 0) delay(BETWEEN_MS)
            // Not saying isn't the same as being full.
            val u = withTimeoutOrNull(PATIENCE_MS) { usage(s) } ?: return null
            if (u.allowed <= 0 || u.inUse < u.allowed) return null
            last = u
        }
        return last
    }

    private companion object {
        const val TAG = "Streams"
        /** Silo gives a refused channel half a minute's rest, so somebody trying it again comes just after that. */
        const val SOON_MS = 60_000L
        /** Silo holds a channel for 12 seconds after the last person has left it, so sooner than this can't be somebody coming back. */
        const val HELD_MS = 10_000L
        const val LOOKS = 4
        const val BETWEEN_MS = 1_000L
        const val PATIENCE_MS = 1_500L
    }
}
