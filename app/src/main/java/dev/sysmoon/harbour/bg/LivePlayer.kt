package dev.sysmoon.harbour.bg

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.OptIn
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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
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
 * One channel. It never makes a sound, keeps only a few seconds in hand, and never changes how the TV is running: not its
 * refresh rate, nor into HDR and back.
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
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 10_000, 500, 1_500).setTargetBufferBytes(10 shl 20).build())
                .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                .build()
            player = p
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).setMaxVideoSize(1920, 1080).build()
            p.addListener(this)
            p.setVideoSurface(holder.surface)
            p.setMediaItem(MediaItem.fromUri(stream.url))
            p.playWhenReady = true
            p.prepare()
            worker.postDelayed(late, LATE_MS.toLong())
        } catch (e: Exception) {
            Log.w("Harbour", "Channel: $e")
            finish(Snag.BROKEN)
        }
    }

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
        for (g in video) for (i in 0 until g.length) if (g.isTrackSelected(i) && ColorInfo.isTransferHdr(g.getTrackFormat(i).colorInfo)) return finish(Snag.HDR)
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        if (size.width == 0 || size.height == 0) return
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
        if (state == Player.STATE_BUFFERING) worker.postDelayed(late, LATE_MS.toLong())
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
        /** No picture for this long means there won't be one. */
        const val LATE_MS = 8_000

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
