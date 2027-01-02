package dev.sysmoon.harbour.bg

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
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
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Beat
import dev.sysmoon.harbour.core.LiveTv
import dev.sysmoon.harbour.core.Signal
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.core.Track
import dev.sysmoon.harbour.link.Place
import dev.sysmoon.harbour.link.Seats
import dev.sysmoon.harbour.link.Wears
import dev.sysmoon.harbour.link.Way
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.Shut
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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

    // What somebody watching can do with it. All of it returns at once.

    /** Stopped where it is, until they're back. */
    @Volatile var held = false
        private set
    fun hold(on: Boolean) { if (held != on) { held = on; worker.post { if (!over) holding() } } }
    /** The screen is dark for a moment, so it waits for that, whatever they've had it [hold]. */
    @Volatile private var blinking = false
    fun blink(on: Boolean) { if (blinking != on) { blinking = on; worker.post { if (!over) holding() } } }
    /** It's to go on for as long as there's something to show. */
    protected val going get() = !held && !blinking
    protected open fun holding() = Unit
    /** How far into it this has got, and how much of it is in hand to jump to, in milliseconds. */
    open val at: Long get() = 0
    open val reach: Long get() = 0
    /** More of it is still coming. */
    open val coming: Boolean get() = true
    open fun seek(to: Long) = Unit
    /** The moment on the screen, by the clock, where it's what Silo has kept of a channel. 0 is that it can't be known. */
    open val moment: Long get() = 0
    /** To another moment of that. */
    open fun goTo(moment: Long) = Unit
    open val sounds: List<Track> get() = emptyList()
    open val words: List<Track> get() = emptyList()
    open fun hear(track: String) = Unit
    /** Null is no subtitles. */
    open fun read(track: String?) = Unit
    /** What they've picked to hear and read, for the next one to [keep] if this has to be started again. Null if they haven't. */
    open val picks: TrackSelectionParameters? get() = null
    /** Before it's opened. */
    open fun keep(picks: TrackSelectionParameters) = Unit
    open val signal: Signal get() = Signal()
    /** Subtitles, on the main thread. */
    var said: (List<Cue>) -> Unit = {}
    /** Its [signal] or its tracks have changed. Main thread. */
    var learnt: () -> Unit = {}
    /** Somebody is watching and it has run out of anything to show. Said again, as true, if it still has nothing a good while later. Main thread. */
    var dry: (Boolean) -> Unit = {}
    /** The channel's own logo is to be over its picture, or null when it isn't. Main thread. */
    var wears: (Wears?) -> Unit = {}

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
    private val late = Runnable { if (going) finish(if (showing) Snag.DROPPED else if (meter.reached) Snag.LATE else Snag.UNREACHED) }
    private val dried = Runnable { parched(false) }
    private val drier = Runnable { parched(true) }
    private fun parched(still: Boolean) { if (loud && going) main.post { if (!over && showing) dry(still) } }
    private fun flowing() { worker.removeCallbacks(late); worker.removeCallbacks(dried); worker.removeCallbacks(drier) }

    @Volatile override var at = 0L
        private set
    @Volatile override var reach = 0L
        private set
    @Volatile override var coming = true
        private set
    @Volatile override var sounds = emptyList<Track>()
        private set
    @Volatile override var words = emptyList<Track>()
        private set
    @Volatile override var signal = Signal()
        private set
    /** Once a second while somebody's watching, and by itself, so nobody ever has to wait to be told. */
    private val look: Runnable = Runnable { look(); if (!over && loud) worker.postDelayed(again, LOOK_MS) }
    private val again = Runnable { look.run() }

    private fun look() {
        val p = player ?: return
        at = p.currentPosition.coerceAtLeast(0)
        reach = if (p.isCurrentMediaItemSeekable && !p.isCurrentMediaItemLive && p.duration > 0) p.bufferedPosition else 0
        coming = p.isLoading
        moment = moment(p)
        val v = p.videoFormat
        val a = p.audioFormat
        signal = Signal(p.videoSize.width, p.videoSize.height, v?.frameRate?.takeIf { it > 0 } ?: beat.rate, meter.rate(), ColorInfo.isTransferHdr(v?.colorInfo),
            v?.sampleMimeType?.let(::codec).orEmpty(), a?.sampleMimeType?.let(::codec).orEmpty(), a?.channelCount?.takeIf { it > 0 } ?: 0, p.videoDecoderCounters?.droppedBufferCount ?: 0, p.totalBufferedDuration)
        mark(p)
        if (loud && frozen(p)) { Log.w("Harbour", "Channel: the picture has frozen"); finish(Snag.DROPPED) }
    }

    /** What Silo has to go over the picture. Until it has said, whatever was there for the last programme stays as it is. */
    private var worn: Wears? = null
    private var asked = false
    /** The last that was said of it. */
    private var marked: Wears? = null
    /** When somebody could first have seen it, for it to greet them. Another programme isn't somebody coming. */
    private var greeted = 0L
    private fun mark(p: ExoPlayer) {
        if (!asked) return
        val w = worn
        val place = p.currentPosition / 1000.0 + (seat?.offset ?: 0.0)
        val now = SystemClock.elapsedRealtime()
        if (w != null && loud && showing && greeted == 0L && w.ident.free(place, w.marks)) greeted = now
        val next = w?.takeIf { loud && showing && it.ident.up(place, it.marks, if (greeted > 0) now - greeted else null) }
        if (next !== marked) { marked = next; main.post { if (!over) wears(next) } }
    }

    /** The end of what's kept is as good as now, so that's what the rest of it goes by: nothing in it says when it was. */
    @Volatile override var moment = 0L
        private set
    private fun moment(p: ExoPlayer) = if (seat?.kept == true && p.duration > 0) System.currentTimeMillis() - (p.duration - p.currentPosition).coerceAtLeast(0) else 0
    override fun goTo(moment: Long) { worker.post { player?.takeIf { !over }?.let { p -> val now = moment(p); if (now > 0) { p.seekTo((p.currentPosition + moment - now).coerceIn(BEGIN_MS, maxOf(BEGIN_MS, p.duration - END_MS))); this.moment = moment } } } }
    private val stuck = Stuck(FROZEN_MS)
    /** The sound has carried on without it, which isn't an error to anybody but whoever is watching. */
    private fun frozen(p: ExoPlayer): Boolean {
        if (!going || !showing || p.playbackState != Player.STATE_READY || p.videoFormat == null) { stuck.reset(); return false }
        val shown = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount + it.droppedBufferCount + it.skippedOutputBufferCount } ?: return false
        return stuck.at(p.currentPosition, shown)
    }
    private val meter = Meter()
    private val beat = Beat()

    override fun holding() {
        flowing()
        player?.playWhenReady = going
        if (seat != null) seats?.held = !going
        // They'll be behind from here on, so it plays to its end rather than being cut off.
        if (!going) worker.removeCallbacks(onward)
        // Nobody was counting meanwhile, so it has as long again to come up with something.
        if (going && player != null && !showing) worker.postDelayed(late, if (loud) LONGER_MS else LATE_MS.toLong())
        else if (player?.playbackState == Player.STATE_BUFFERING) onPlaybackStateChanged(Player.STATE_BUFFERING)
        look()
    }

    override fun seek(to: Long) { worker.post { if (!over) { player?.seekTo(to); at = to } } }
    override fun hear(track: String) = choose(C.TRACK_TYPE_AUDIO, track)
    override fun read(track: String?) = choose(C.TRACK_TYPE_TEXT, track)

    private fun choose(type: Int, track: String?) {
        worker.post {
            val p = player ?: return@post
            val b = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            val (g, t) = track?.split('/')?.mapNotNull(String::toIntOrNull)?.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: (-1 to -1)
            val group = p.currentTracks.groups.getOrNull(g)
            if (type == C.TRACK_TYPE_TEXT) reading = group != null
            b.setTrackTypeDisabled(type, group == null)
            if (group != null) b.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, t))
            p.trackSelectionParameters = b.build().also { picks = it }
            if (group == null) main.post { if (!over) said(emptyList()) }
        }
    }
    private var reading = false
    @Volatile override var picks: TrackSelectionParameters? = null
        private set
    override fun keep(picks: TrackSelectionParameters) { this.picks = picks; reading = picks.overrides.keys.any { it.type == C.TRACK_TYPE_TEXT } }

    override fun onCues(all: CueGroup) { if (loud) all.cues.let { main.post { if (!over) said(it) } } }

    /** Where Silo is sending this from, if it is, and that it's being asked for. */
    @Volatile private var seat: Place? = null
    private var sitting = false
    /** Whoever gave it, as they're who to say it's over with to, even if the channels have come from somewhere else since. */
    private var seats: Seats? = null
    /** It has come up, or gone wrong. */
    private var judged = false

    override fun begin() {
        if (player != null || sitting) return
        if (!Tv.seat(stream.url)) return begin(stream.url)
        sitting = true
        val seats = Hub.live.own.seats.also { seats = it }
        // With nowhere else to have it from, it's worth waiting for as long as Silo goes on trying.
        fun patience() = SystemClock.elapsedRealtime() + if (!loud) LATE_MS.toLong() else if (Way.link == null) LONGEST_MS else LONGER_MS
        var until = patience()
        // Somebody may choose it while it's only being tried for its card, and then it has as long as if they'd chosen it to begin with.
        var was = loud
        seats.sit(stream.url, { if (loud && !was) { was = true; until = patience() }; !over && SystemClock.elapsedRealtime() < until }) { got ->
            worker.post {
                sitting = false
                val s = got.getOrNull()
                if (over) { s?.let(seats::leave); return@post }
                seat = s
                got.exceptionOrNull()?.let { Log.w("Harbour", "Channel: ${it.message}") }
                if (s != null) begin(s.url, s.hls, s.from) else finish(got.exceptionOrNull()?.let(::snag) ?: Snag.LATE)
            }
        }
    }

    // One that's made from the library is one film after another, so it has to be asked what's next.

    /** When what's on makes way for what's next, going by the TV's own clock. */
    private var overAt = 0L
    private var begunAt = 0L
    private val onward = Runnable { onward() }
    private fun onward() {
        if (over) return
        worker.removeCallbacks(onward)
        flowing()
        player?.release()
        player = null
        seat?.let { seats?.leave(it) }
        seat = null
        begin()
    }
    /** It has played all there was of it. The channel may leave a moment before what's next. */
    private fun played() {
        val now = SystemClock.elapsedRealtime()
        if (now - begunAt < SHORT_MS) return finish(Snag.DROPPED)
        worker.postDelayed(onward, (overAt - now).coerceIn(0, GAP_MS))
    }

    // Silo holds so much of a channel, and hangs up on a player that hasn't read what it has to let go of. A 4K channel nobody else has on comes all at once
    // to begin with, faster than that can be read, so it happens a third of a second in. What had arrived would play for ten seconds and then stop in front
    // of them. So it's asked again there and then. There isn't usually a picture yet, and then the first go is let go of before it has one: they only ever see the next.

    /** How often that has been. */
    private var hungUp = 0
    /** There has been a picture since it last began. Only on [worker]. */
    private var seen = false
    private fun hungUp(p: ExoPlayer, after: Long) {
        // Later than that there's plenty in hand, which may as well be played first. So may this, if it's no better for being asked again.
        if (over || player !== p || !going || after > EARLY_MS || hungUp >= AGAIN_MS.size) return
        val s = seat ?: return
        Log.i("Harbour", "Channel: Silo hung up after $after ms, asking again" + if (seen) ", with a picture up" else "")
        fun letGo() { flowing(); p.release(); player = null }
        val early = !seen
        // It still has its seat, so nothing else is to take one meanwhile.
        if (early) { letGo(); sitting = true }
        worker.postDelayed({
            if (early) sitting = false
            if (over || seat !== s || player !== (if (early) null else p) || !early && !going) return@postDelayed
            if (!early) letGo()
            begin(s.url, s.hls, s.from)
            // They may have paused it in between.
            carryOn()
        }, AGAIN_MS[hungUp++])
    }

    private var inPieces = false
    /** Silo has changed how it's sent since there was last something to show, so being told so again means that it's over. */
    private var turned = false

    private fun begin(url: String, hls: Boolean = false, from: Long = 0) {
        inPieces = hls
        turned = false
        seen = false
        try {
            // By way of the VPN, if that's how live TV is to go here.
            val round = if (stream.straight) null else Way.round
            val http: DataSource.Factory = if (round != null) OkHttpDataSource.Factory(round.newBuilder().connectTimeout(LATE_MS.toLong(), TimeUnit.MILLISECONDS).readTimeout(LATE_MS.toLong(), TimeUnit.MILLISECONDS).build()).setTransferListener(meter).setUserAgent(stream.agent)
                else DefaultHttpDataSource.Factory().setTransferListener(meter).setUserAgent(stream.agent).setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(LATE_MS)
                    // Silo waits a while for a picture to begin with, and answers when there isn't one.
                    .setReadTimeoutMs(if (seat != null) LONGER_MS.toInt() else LATE_MS)
            // Only of a channel just as it comes, as anything else has an end.
            var whole: (Long) -> Unit = {}
            val read: DataSource.Factory = if (seat == null || hls || seat?.made == true) http else DataSource.Factory { ToItsEnd(http.createDataSource()) { whole(it) } }
            // Channels often have no complete picture for seconds at a time, so it starts from the next best.
            val kinds = DefaultExtractorsFactory().setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
            val p = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setLooper(worker.looper)
                .setMediaSourceFactory(DefaultMediaSourceFactory(ResolvingDataSource.Factory(read, ::connecting), kinds).setLoadErrorHandlingPolicy(errors))
                .setLoadControl(Reach { loud })
                .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                .build()
            player = p
            whole = { after -> worker.post { hungUp(p, after) } }
            picks?.let { p.trackSelectionParameters = it }
            louder()
            p.addListener(this)
            p.setVideoSurface(holder.surface)
            p.setVideoFrameMetadataListener { at, _, _, _ -> beat.next(at) }
            val item = MediaItem.Builder().setUri(url).apply { if (hls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build()
            val made = seat?.takeIf { it.made }
            if (seat?.kept == true) p.setMediaItem(item, from) else if (made == null) p.setMediaItem(item) else {
                p.setMediaItem(item, from)
                begunAt = SystemClock.elapsedRealtime()
                overAt = begunAt + made.left
                asked = false
                seats?.wears(made) { w -> worker.post { if (!over && seat === made) { worn = w; asked = true; if (loud) look() } } }
                if (made.left > 0) worker.postDelayed(onward, made.left)
            }
            p.playWhenReady = true
            p.prepare()
            worker.removeCallbacks(late)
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
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !on).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on || !reading)
            .apply { if (on) clearVideoSizeConstraints() else setMaxVideoSize(1920, 1080) }.build()
        // Losing the sound to something else pauses it. Nothing behind the menus is ever paused.
        if (!on) p.playWhenReady = true
        worker.removeCallbacks(again)
        // It was only being tried until now. Chosen, it has as long as anything that's chosen.
        if (on && going && (!showing || ran > 0)) { worker.removeCallbacks(late); worker.postDelayed(late, if (showing) STUCK_MS else LONGER_MS) }
        if (on) look.run()
    }

    override fun carryOn() { player?.playWhenReady = going }

    override fun end() {
        flowing()
        worker.removeCallbacks(again)
        worker.removeCallbacks(onward)
        player?.release()
        player = null
        seat?.let { if (!judged && !it.made && !it.kept) seats?.well(stream.url); seats?.leave(it) }
        seat = null
    }

    /** It's a stream with no end and no way back into it, as live TV is. A recording that breaks off can be asked for from there. */
    @Volatile private var endless = false
    override fun onTimelineChanged(all: Timeline, reason: Int) { endless = !all.isEmpty && all.getWindow(0, Timeline.Window()).let { it.isLive && !it.isDynamic } }

    // Left to itself, a player that loses its connection shows what it has in hand and then connects again, starting the sound afresh but
    // carrying on with the same picture decoder. That's the likeliest reason for a channel on a Shield that jerked, out of step with its
    // sound, until it was left. So when somebody is watching it stops there instead, and the channel is started again from nothing.

    /** On one of the player's own threads, as is [connecting]. */
    private val errors = object : DefaultLoadErrorHandlingPolicy(1) {
        /** Silo has said that it won't be long. If it turns out to be, [late] sees to it. */
        @Volatile private var soon = false
        override fun getMinimumLoadableRetryCount(kind: Int) = if (soon) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(kind)

        /** Being turned down is an answer, so it isn't asked again. Anything else gets one more go. */
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val why = generateSequence<Throwable>(info.exception) { it.cause }.toList()
            if (why.any { it is Cut || it is Shut }) return C.TIME_UNSET
            // Whoever is watching has it asked for again from the start, so there's no use in waiting just as long for the same thing here.
            if (!meter.reached && why.any { it is SocketTimeoutException }) return C.TIME_UNSET
            if (endless && showing) { cut = true; Log.w("Harbour", "Channel: lost its connection, ${why.last()}" + if (loud) ", with ${signal.ahead} ms in hand" else "") }
            soon = seat != null && !showing && why.any { it is HttpDataSource.InvalidResponseCodeException && it.responseCode == 503 }
            if (soon) return SOON_MS
            return if (why.any { it is HttpDataSource.InvalidResponseCodeException || it is java.net.ProtocolException }) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
    }

    /** It has lost its connection, and is only playing what's in hand. */
    @Volatile private var cut = false
    private class Cut : IOException("It lost its connection")

    /** Before it connects, the first time or again. */
    private fun connecting(to: DataSpec): DataSpec {
        if (cut && loud && showing) throw Cut()
        cut = false
        return to
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (tracks.groups.isEmpty()) return
        sounds = tracks(tracks, C.TRACK_TYPE_AUDIO)
        words = tracks(tracks, C.TRACK_TYPE_TEXT)
        look()
        main.post { if (!over) learnt() }
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        // Radio, or something this TV has no decoder for.
        if (video.isEmpty()) return finish(Snag.NONE)
        if (video.none { it.isSelected }) return finish(Snag.BROKEN)
        for (g in video) for (i in 0 until g.length) if (g.isTrackSelected(i) && ColorInfo.isTransferHdr(g.getTrackFormat(i).colorInfo)) { if (loud) grand = true else return finish(Snag.HDR) }
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        if (size.width == 0 || size.height == 0) return
        if (size.height > 1080) grand = true
        // Some decoders say that every picture is made of square dots, and then an old programme in standard definition is squashed. The channel itself knows better.
        val dots = size.pixelWidthHeightRatio.let { d -> if (d != 1f) d else player?.videoFormat?.pixelWidthHeightRatio?.takeIf { it > 0 } ?: 1f }
        val ratio = size.width * dots / size.height
        look()
        main.post { if (!over) { onShape(ratio); learnt() } }
    }

    override fun onRenderedFirstFrame() {
        seen = true
        worker.removeCallbacks(late)
        if (seat?.made == false && seat?.kept == false && !judged) { judged = true; seats?.well(stream.url) }
        main.post { if (!over && !showing) { showing = true; onFirstFrame() } }
    }

    /** When it ran out of anything to show. */
    private var ran = 0L

    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_ENDED && seat?.made == true) return played()
        if (!showing) { if (state == Player.STATE_ENDED) finish(Snag.LATE); return }
        flowing()
        if (state == Player.STATE_BUFFERING && going) {
            ran = SystemClock.elapsedRealtime()
            worker.postDelayed(late, if (loud) STUCK_MS else LATE_MS.toLong())
            worker.postDelayed(dried, DRY_MS)
            worker.postDelayed(drier, DRIER_MS)
        }
        if (state == Player.STATE_READY) turned = false
        if (state == Player.STATE_READY && ran > 0) { if (loud) Log.i("Harbour", "Channel: ran dry for ${SystemClock.elapsedRealtime() - ran} ms"); ran = 0 }
        if (state == Player.STATE_ENDED) finish(Snag.DROPPED)
    }

    override fun onPlayerError(e: PlaybackException) {
        Log.w("Harbour", "Channel: ${e.errorCodeName}")
        // It fell too far behind what's being sent. There's nothing wrong with it, so it goes to where that has got to.
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) player?.let { if (seat?.kept == true) it.seekTo(BEGIN_MS) else it.seekToDefaultPosition(); return it.prepare() }
        // Silo has found that the channel needs sending another way, and has already begun to. The same address has it.
        if (inPieces && !turned && generateSequence<Throwable>(e) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException && it.responseCode == 410 }) {
            turned = true
            player?.let { Log.i("Harbour", "Channel: Silo is sending it another way"); it.seekToDefaultPosition(); return it.prepare() }
        }
        look()
        finish(if (showing) Snag.DROPPED else snag(e, meter.reached))
    }

    private fun finish(why: Snag) {
        flowing()
        judged = true
        main.post { if (!over) { showing = false; onEnd(why) } }
    }

    companion object {
        private val SOUND = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

        private const val LOOK_MS = 1_000L
        /** As near either end of what's kept as it's safe to go. */
        private const val BEGIN_MS = 5_000L
        private const val END_MS = 6_000L
        /** This much sound without a new picture. */
        private const val FROZEN_MS = 6_000L
        /** Something from the library that's over as soon as this isn't worth asking for again. */
        private const val SHORT_MS = 3_000L
        /** The longest to leave the last picture up for, before asking what's on now. */
        private const val GAP_MS = 60_000L

        /** The different tracks of one kind there are to choose from. The same one at several qualities is one. */
        private fun tracks(all: Tracks, type: Int): List<Track> {
            val out = ArrayList<Track>()
            all.groups.forEachIndexed { g, group ->
                if (group.type == type) for (t in 0 until group.length) {
                    if (!group.isTrackSupported(t)) continue
                    val f = group.getTrackFormat(t)
                    val language = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.UK).ifBlank { it } }
                    val name = listOfNotNull(f.label ?: language,
                        if (type == C.TRACK_TYPE_AUDIO) when (f.channelCount) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null } else null,
                        if (f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0) "describes the picture" else null,
                        if (f.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0) "for hard of hearing" else null)
                        .joinToString(" \u00b7 ").ifEmpty { "Track ${out.size + 1}" }
                    val track = Track("$g/$t", name, group.isTrackSelected(t))
                    val same = out.indexOfFirst { it.name == name }
                    if (same < 0) out += track else if (track.on) out[same] = track
                }
            }
            return out
        }

        private fun codec(mime: String) = when (val kind = mime.substringAfterLast('/')) {
            "avc" -> "H.264"; "hevc" -> "H.265"; "mpeg2" -> "MPEG-2"; "av01" -> "AV1"; "mp4a-latm" -> "AAC"; "ac3" -> "Dolby Digital"; "eac3", "eac3-joc" -> "Dolby Digital Plus"; "mpeg", "mpeg-L2" -> "MPEG"
            else -> kind.uppercase()
        }

        /** No picture for this long means there won't be one. */
        const val LATE_MS = 8_000
        /** Somebody has asked for it, so it's given longer than one they were only passing. */
        private const val LONGER_MS = 12_000L
        /** The same, for Silo to get hold of it. */
        private const val LONGEST_MS = 30_000L
        /** How long to leave it when Silo has asked for a moment. */
        private const val SOON_MS = 1_000L
        /** One that has run dry needs five seconds in hand before it goes on, and live TV only arrives as fast as it happens. */
        private const val STUCK_MS = 15_000L
        /** Shorter than this is only the player catching its breath, as when its sound comes on. */
        private const val DRY_MS = 1_000L
        private const val DRIER_MS = 8_000L

        /** Hung up on this soon after it began to arrive, a channel has only what Silo had in hand. */
        private const val EARLY_MS = 5_000L
        /** How long to leave it before asking again, each time. */
        private val AGAIN_MS = longArrayOf(250, 1_000)

        /** Why Silo has no seat to give. */
        fun snag(e: Throwable): Snag = when {
            e !is No -> if (e is IOException) Snag.UNREACHED else Snag.BROKEN
            // How many there may be at once is the provider's to say. Silo's own limits aren't, and there may be another way.
            e.kind == "tv_stream_limit_reached" -> if (e.why.startsWith("conversion")) Snag.BROKEN else if (e.why == "server" || e.why == "account") Snag.GONE else Snag.FULL
            e.kind == "tv_unsupported_source" -> Snag.BROKEN
            e.kind == "permission_denied" || e.kind == "not_found" || e.kind == "tv_stream_stopped" -> Snag.NONE
            else -> Snag.GONE
        }

        /** What went wrong before there was a picture. [reached] is whether anything had arrived by then. */
        fun snag(e: PlaybackException, reached: Boolean = true): Snag {
            val causes = generateSequence<Throwable>(e) { it.cause }
            causes.firstNotNullOfOrNull { it as? Shut }?.let { return if (it.away) Snag.AWAY else Snag.SHUT }
            val code = causes.firstNotNullOfOrNull { (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: if (it is java.net.ProtocolException) LiveTv.code(it.message) else null }
            return if (code != null) LiveTv.refused(code)
                else if (!reached && (e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)) Snag.UNREACHED
                else if (e.errorCode in 2_000..2_999) Snag.LATE else Snag.BROKEN
        }
    }
}

/** Notices that nothing new has been [shown] for [most] milliseconds of what has been played. The idea is Tellie's. */
internal class Stuck(private val most: Long) {
    private var last = -1
    private var since = 0L
    fun reset() { last = -1 }
    fun at(place: Long, shown: Int): Boolean {
        if (shown != last || place < since) { last = shown; since = place; return false }
        if (place - since < most) return false
        reset()
        return true
    }
}

/** Says when everything there was to read has been, and how many milliseconds that was after the first of it. Nothing, if it's let go of before then. */
@OptIn(UnstableApi::class)
private class ToItsEnd(private val of: DataSource, private val ended: (Long) -> Unit) : DataSource by of {
    private var began = 0L
    private var said = false
    override fun open(spec: DataSpec): Long { began = 0; said = false; return of.open(spec) }
    override fun read(to: ByteArray, at: Int, most: Int): Int {
        val n = of.read(to, at, most)
        if (n > 0 && began == 0L) began = SystemClock.elapsedRealtime()
        if (n == C.RESULT_END_OF_INPUT && began > 0 && !said) { said = true; ended(SystemClock.elapsedRealtime() - began) }
        return n
    }
    // Java's own default isn't passed on with the rest.
    override fun getResponseHeaders(): Map<String, List<String>> = of.responseHeaders
}

/** How fast a channel is arriving: what came in the last ten seconds or so. */
@OptIn(UnstableApi::class)
private class Meter : TransferListener {
    private val bytes = AtomicLong()
    private var since = SystemClock.elapsedRealtime()
    private var last = 0
    /** Something has answered. */
    @Volatile var reached = false
        private set

    override fun onTransferInitializing(source: DataSource, spec: DataSpec, network: Boolean) = Unit
    override fun onTransferStart(source: DataSource, spec: DataSpec, network: Boolean) { reached = true }
    override fun onTransferEnd(source: DataSource, spec: DataSpec, network: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, spec: DataSpec, network: Boolean, count: Int) { bytes.addAndGet(count.toLong()) }

    /** In kilobits a second. */
    fun rate(): Int {
        val now = SystemClock.elapsedRealtime()
        val ms = now - since
        if (ms < 10_000 && last > 0 || ms < 1_000) return last
        last = (bytes.getAndSet(0) * 8 / ms).toInt()
        since = now
        return last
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
