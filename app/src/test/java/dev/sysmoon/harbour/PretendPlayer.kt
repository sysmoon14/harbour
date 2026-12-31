package dev.sysmoon.harbour

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import dev.sysmoon.harbour.play.Overture
import dev.sysmoon.harbour.play.PlayerActivity
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.robolectric.RuntimeEnvironment

/** Does as it's told, and lets a test say what happens next. */
@UnstableApi
internal class PretendPlayer(private val picker: PlayerActivity.Picker, val overture: Overture) {
    /** Without its sound, for now. */
    val hushed get() = picker.hushed

    val listeners = ArrayList<Player.Listener>()
    val played = ArrayList<Pair<String, Long>>()
    val sought = ArrayList<Long>()
    /** How far before and after would do, for the last of those. */
    var near = 0L to 0L
    var knows = false
    var position = 0L
    var ahead = 0L
    var state = Player.STATE_IDLE
    var going = false
    var prepared = 0
    var released = false

    val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, m, args ->
        when (m.name) {
            "addListener" -> { listeners += args[0] as Player.Listener; null }
            "setMediaItem" -> { val at = args.getOrNull(1) as? Long ?: 0L; played += (args[0] as MediaItem).localConfiguration!!.uri.toString() to at; position = at; null }
            "setSeekParameters" -> { (args[0] as SeekParameters).let { near = it.toleranceBeforeUs / 1000 to it.toleranceAfterUs / 1000 }; null }
            "isCurrentMediaItemSeekable" -> knows
            "seekTo" -> { sought += args[0] as Long; position = args[0] as Long; null }
            "getMediaItemCount" -> if (played.isEmpty()) 0 else 1
            "getCurrentPosition" -> position
            "getBufferedPosition" -> position + ahead
            "getPlaybackState" -> state
            "setPlayWhenReady" -> { going = args[0] as Boolean; null }
            "prepare" -> { prepared++; become(Player.STATE_BUFFERING); null }
            "release" -> { released = true; null }
            "hashCode" -> 1
            "equals" -> args[0] === this
            else -> when (m.returnType) { Boolean::class.java -> false; Int::class.java -> 0; Long::class.java -> 0L; Float::class.java -> 0f; else -> null }
        }
    } as ExoPlayer

    fun become(next: Int) { state = next; listeners.toList().forEach { it.onPlaybackStateChanged(next) } }
    /** It has read the film's index. */
    fun index() { knows = true; listeners.toList().forEach { it.onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) } }
    /** It knows what's in it, and that there's something to hear. */
    fun sound() = Tracks(listOf(Tracks.Group(TrackGroup(DOLBY), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)))).let { t -> listeners.toList().forEach { it.onTracksChanged(t) } }
    // What the sound system is sent, and by its own clock.
    private var clock = 0L
    private var sent = 0
    private val sink by lazy { overture.before(Bar(RuntimeEnvironment.getApplication(), 500) { clock }) }
    /** The film's sound is of this [kind], and starts. */
    fun play(kind: Format = DOLBY) { each = if (kind === DTS) 10_666 else 32_000; sink.configure(kind, 0, null); more(); sink.play() }
    private var each = 32_000
    private fun more() = repeat(640_000 / each) { sink.handleBuffer(ByteBuffer.wrap(PIECE).order(ByteOrder.LITTLE_ENDIAN), 1_000_000_000L + sent++ * each, 1) }
    fun on(ms: Long) { clock += ms * 1_000; sink.getCurrentPositionUs(false) }
    fun pause() = sink.pause()
    fun resume() { sink.play(); more() }

    companion object {
        private val PIECE by lazy { RuntimeEnvironment.getApplication().assets.open("hush/6.eac3").use { it.readBytes() } }
        val DOLBY: Format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3).setSampleRate(48_000).setChannelCount(6).build()
        /** What's in it isn't DTS at all, so there's no silence to be made from it. */
        val DTS: Format = DOLBY.buildUpon().setSampleMimeType(MimeTypes.AUDIO_DTS).build()
    }

    fun picture() { become(Player.STATE_READY); listeners.toList().forEach { it.onRenderedFirstFrame() } }
    fun fail(code: Int, cause: Throwable = RuntimeException("codec")) {
        state = Player.STATE_IDLE
        val e = ExoPlaybackException.createForRenderer(cause, "video", 0, null, 0, false, code)
        listeners.toList().forEach { it.onPlayerError(e); it.onPlaybackStateChanged(Player.STATE_IDLE) }
    }
}
