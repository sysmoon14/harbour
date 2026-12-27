package dev.sysmoon.harbour.link

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState as Playback
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Tells Android which channel is on and what it's showing, so a phone's remote, a voice or Home Assistant can say so, pause it and change it.
 * Made with the first channel anyone puts on, and never on the main thread: each of these is a word with another part of Android.
 */
class OnNow(private val context: Context) {
    data class Shown(val channel: String, val title: String?, val state: PlaybackState)

    @Volatile private var session: MediaSession? = null
    /** What Android was last told. */
    @Volatile var said: Shown? = null
        private set

    suspend fun follow(playing: Flow<NowPlaying>) = playing.map { p -> p.channel?.let { Shown(it.displayName, p.now?.title, p.state) } }.distinctUntilChanged().map { show(it); said = it }.flowOn(Dispatchers.IO).collect { }

    fun close() { session?.release(); session = null }

    private fun make() = MediaSession(context, "Harbour live TV").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = ask("play")
            override fun onPause() = ask("hold")
            override fun onStop() = ask("stop")
            override fun onSkipToNext() = ask("up")
            override fun onSkipToPrevious() = ask("down")
            override fun onFastForward() = ask("on")
            override fun onRewind() = ask("back")
        }, Hub.main)
    }.also { session = it }

    private fun ask(what: String) { Hub.live.asked?.invoke(what, "") }

    private fun show(s: Shown?) {
        if (s == null) {
            session?.run {
                // Home Assistant, for one, reads the last state without asking whether it still counts.
                setPlaybackState(Playback.Builder().setState(Playback.STATE_STOPPED, Playback.PLAYBACK_POSITION_UNKNOWN, 0f).build())
                setMetadata(null)
                isActive = false
            }
            return
        }
        val state = when (s.state) {
            PlaybackState.PLAYING -> Playback.STATE_PLAYING
            PlaybackState.PAUSED -> Playback.STATE_PAUSED
            PlaybackState.BUFFERING -> Playback.STATE_BUFFERING
            PlaybackState.ERROR -> Playback.STATE_ERROR
            PlaybackState.IDLE -> Playback.STATE_NONE
        }
        (session ?: make()).run {
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, s.title ?: s.channel).putString(MediaMetadata.METADATA_KEY_ARTIST, s.channel).build())
            setPlaybackState(Playback.Builder().setState(state, Playback.PLAYBACK_POSITION_UNKNOWN, if (state == Playback.STATE_PLAYING) 1f else 0f).setActions(CAN).build())
            isActive = true
        }
    }

    private companion object {
        const val CAN = Playback.ACTION_PLAY or Playback.ACTION_PAUSE or Playback.ACTION_PLAY_PAUSE or Playback.ACTION_STOP or
            Playback.ACTION_SKIP_TO_NEXT or Playback.ACTION_SKIP_TO_PREVIOUS or Playback.ACTION_FAST_FORWARD or Playback.ACTION_REWIND
    }
}
