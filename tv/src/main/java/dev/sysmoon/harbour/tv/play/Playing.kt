package dev.sysmoon.harbour.tv.play

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ProgrammeEntity

enum class PlaybackState { IDLE, BUFFERING, PLAYING, PAUSED, ERROR }

/** Which list channel up/down moves through: the one the user started from in the guide. */
sealed interface ZapScope {
    data object Favourites : ZapScope
    data object All : ZapScope
    data class Group(val name: String) : ZapScope
    /** Sky layout: one Sky section in Sky number order, or every Sky channel when [section] is null. */
    data class Sky(val section: String?) : ZapScope
    /** Recently watched, newest first. */
    data object Recent : ZapScope
    /** A fixed list, e.g. the streams that might show a football match. */
    data class Ids(val label: String, val ids: List<String>) : ZapScope
}

data class NowPlaying(
    val channel: ChannelEntity? = null,
    val now: ProgrammeEntity? = null,
    val next: ProgrammeEntity? = null,
    val state: PlaybackState = PlaybackState.IDLE,
    val error: String? = null,
    /** True when playing a past programme from the provider's archive; [now] is that programme. */
    val catchup: Boolean = false,
    /** The stream actually playing: [channel] itself, or one of its folded duplicates. */
    val stream: ChannelEntity? = null,
    /** How many streams [channel] has (1 unless duplicates were merged into it). */
    val streamCount: Int = 1,
    /** Short message for the banner, e.g. after falling back to a backup stream. */
    val notice: String? = null,
    /** The stream on screen is HDR (PQ/HLG); false again after falling back to an SDR backup. */
    val hdr: Boolean = false,
) {
    val progress: Float?
        get() = now?.let {
            val span = (it.stop - it.start).coerceAtLeast(1)
            ((System.currentTimeMillis() - it.start).toFloat() / span).coerceIn(0f, 1f)
        }
}
