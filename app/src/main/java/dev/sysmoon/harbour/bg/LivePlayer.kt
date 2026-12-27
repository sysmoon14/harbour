package dev.sysmoon.harbour.bg

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import dev.sysmoon.harbour.core.LiveTv
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Something silent on the video layer behind the menus. All of it happens on one thread of its own, as letting go of a video
 * decoder can take a while: so the last one has always gone before the next one starts, and a press never waits for either.
 */
abstract class Clip(protected val holder: SurfaceHolder) : SurfaceHolder.Callback {
    /** Its picture is up. */
    @Volatile var showing = false
        protected set
    @Volatile protected var over = false
        private set
    /** Somebody is watching it, rather than going past, so it has its sound and all there is of the picture. */
    @Volatile var loud = false
        private set

    fun loud(on: Boolean) { if (loud != on) { loud = on; worker.post { if (!over) louder() } } }
    /** On the clip's own thread, after [loud] has changed. */
    protected open fun louder() = Unit
    /** More than belongs behind the menus: 4K, or HDR. */
    @Volatile var grand = false
        protected set
    /** Somebody is there. If something else took the sound away, this has it back. */
    fun nudge() { if (loud) worker.post { if (!over) carryOn() } }
    protected open fun carryOn() = Unit

    fun open(): Clip = apply {
        holder.addCallback(this)
        if (holder.surface?.isValid == true) worker.post { if (!over) begin() }
    }

    /** On the clip's own thread. [begin] can be called again when it has begun. */
    protected abstract fun begin()
    protected abstract fun end()

    override fun surfaceCreated(holder: SurfaceHolder) { worker.post { if (!over) begin() } }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    /** The surface is about to vanish: wait briefly so the decoder never draws into nothing. */
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val done = CountDownLatch(1)
        release { done.countDown() }
        done.await(150, TimeUnit.MILLISECONDS)
    }

    fun release(then: () -> Unit = {}) {
        over = true
        showing = false
        holder.removeCallback(this)
        worker.post { runCatching { end() }; then() }
    }

    protected companion object {
        val main = Handler(Looper.getMainLooper())
        val worker = Handler(HandlerThread("aerial").apply { start() }.looper)
    }
}

/**
 * One channel. Behind the menus it never makes a sound, keeps only a few seconds in hand, and never changes how the TV is running:
 * not its refresh rate, nor into HDR and back. Once it's [loud] it does all of that, without starting again.
 */
@OptIn(UnstableApi::class)
class LivePlayer(
    private val context: Context,
    holder: SurfaceHolder,
    private val stream: Stream,
    /** How wide the picture is for its height. */
    private val onShape: (Float) -> Unit,
    private val onFirstFrame: () -> Unit,
    private val onEnd: (Snag) -> Unit,
) : Clip(holder), Player.Listener {
    private var player: ExoPlayer? = null
    private val late = Runnable { finish(if (showing) Snag.DROPPED else Snag.LATE) }

    override fun begin() {
        if (player != null) return
        try {
            val http = DefaultHttpDataSource.Factory().setUserAgent(stream.agent).setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(LATE_MS).setReadTimeoutMs(LATE_MS)
            // Channels often have no complete picture for seconds at a time, so it starts from the next best, as Ferry does.
            val kinds = DefaultExtractorsFactory().setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
            val p = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setLooper(worker.looper)
                .setMediaSourceFactory(DefaultMediaSourceFactory(http, kinds).setLoadErrorHandlingPolicy(Refusals))
                .setLoadControl(Reach { loud })
                .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                .build()
            player = p
            louder()
            p.addListener(this)
            p.setVideoSurface(holder.surface)
            p.setMediaItem(MediaItem.fromUri(stream.url))
            p.playWhenReady = true
            p.prepare()
            worker.postDelayed(late, if (loud) LONGER_MS else LATE_MS.toLong())
        } catch (e: Exception) {
            Log.w("Harbour", "Channel: $e")
            finish(Snag.BROKEN)
        }
    }

    override fun louder() {
        val p = player ?: return
        val on = loud
        // Before there's a sound to hear, so whatever else is playing makes way for it.
        p.setAudioAttributes(SOUND, on)
        p.videoChangeFrameRateStrategy = if (on) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !on).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .apply { if (on) clearVideoSizeConstraints() else setMaxVideoSize(1920, 1080) }.build()
        // Losing the sound to something else pauses it. Nothing behind the menus is ever paused.
        if (!on) p.playWhenReady = true
    }

    override fun carryOn() { player?.playWhenReady = true }

    override fun end() {
        worker.removeCallbacks(late)
        player?.release()
        player = null
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (tracks.groups.isEmpty()) return
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        // Radio, or something this TV has no decoder for.
        if (video.isEmpty()) return finish(Snag.NONE)
        if (video.none { it.isSelected }) return finish(Snag.BROKEN)
        for (g in video) for (i in 0 until g.length) if (g.isTrackSelected(i) && ColorInfo.isTransferHdr(g.getTrackFormat(i).colorInfo)) { if (loud) grand = true else return finish(Snag.HDR) }
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        if (size.width == 0 || size.height == 0) return
        if (size.height > 1080) grand = true
        val ratio = size.width * size.pixelWidthHeightRatio / size.height
        main.post { if (!over) onShape(ratio) }
    }

    override fun onRenderedFirstFrame() {
        worker.removeCallbacks(late)
        main.post { if (!over && !showing) { showing = true; onFirstFrame() } }
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (!showing) { if (state == Player.STATE_ENDED) finish(Snag.LATE); return }
        worker.removeCallbacks(late)
        if (state == Player.STATE_BUFFERING) worker.postDelayed(late, if (loud) LONGER_MS else LATE_MS.toLong())
        if (state == Player.STATE_ENDED) finish(Snag.DROPPED)
    }

    override fun onPlayerError(e: PlaybackException) {
        Log.w("Harbour", "Channel: ${e.errorCodeName}")
        finish(if (showing) Snag.DROPPED else snag(e))
    }

    private fun finish(why: Snag) {
        worker.removeCallbacks(late)
        main.post { if (!over) { showing = false; onEnd(why) } }
    }

    companion object {
        private val SOUND = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

        /** No picture for this long means there won't be one. */
        const val LATE_MS = 8_000
        /** Somebody has asked for it, so it's given longer than one they were only passing. */
        private const val LONGER_MS = 12_000L

        fun snag(e: PlaybackException): Snag {
            val causes = generateSequence<Throwable>(e) { it.cause }
            val code = causes.firstNotNullOfOrNull { (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: if (it is java.net.ProtocolException) LiveTv.code(it.message) else null }
            return if (code != null) LiveTv.refused(code) else if (e.errorCode in 2_000..2_999) Snag.LATE else Snag.BROKEN
        }

        /** Being turned down is an answer, so it isn't asked again. Anything else gets one more go. */
        private val Refusals = object : DefaultLoadErrorHandlingPolicy(1) {
            override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                if (generateSequence<Throwable>(info.exception) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException || it is java.net.ProtocolException }) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
    }
}

/** How much of a channel to keep in hand: a few seconds behind the menus, and enough to ride out a bad patch once somebody is watching. */
@OptIn(UnstableApi::class)
private class Reach(private val loud: () -> Boolean) :
    DefaultLoadControl(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), 15_000, 50_000, 500, 5_000, 48 shl 20, false, 0, false) {
    override fun shouldContinueLoading(p: LoadControl.Parameters): Boolean =
        if (!loud() && (p.bufferedDurationUs >= 10_000_000 || p.bufferedDurationUs >= 1_500_000 && getAllocator().totalBytesAllocated >= 10 shl 20)) false else super.shouldContinueLoading(p)

    override fun shouldStartPlayback(p: LoadControl.Parameters): Boolean = !loud() && p.bufferedDurationUs >= 1_500_000 || super.shouldStartPlayback(p)
}
