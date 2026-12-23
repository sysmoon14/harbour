package dev.sysmoon.harbour.play

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import dev.sysmoon.harbour.HomeActivity
import dev.sysmoon.harbour.core.Attempt
import dev.sysmoon.harbour.core.Captions
import dev.sysmoon.harbour.core.Decision
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Film
import dev.sysmoon.harbour.core.Following
import dev.sysmoon.harbour.core.Plan
import dev.sysmoon.harbour.core.Rates
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.core.Sound
import dev.sysmoon.harbour.core.Words
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.link.Net
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Toast
import dev.sysmoon.harbour.ui.direction
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * A film from Silo, full screen, in a process of its own.
 *
 * OK pauses, left and right skip, down is for sound and subtitles, Back leaves.
 * Whatever this can't manage, Silo's own app is asked to play instead, from the
 * same place.
 */
@UnstableApi
class PlayerActivity : Activity() {
    /** The film that is on. Its plan changes when the server has to send it some other way. */
    private class Now(val film: Film, val attempt: Attempt, val person: String, val proof: String?, val base: String, @Volatile var plan: Plan)
    /** Where they were when something else came over the film. */
    private class Left(val film: String, val at: Double, val paused: Boolean, val since: Long, val asleep: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private lateinit var counter: Counter
    /** What Silo is asked for, one thing after another. */
    private val asks = Executors.newSingleThreadExecutor()
    /** What Silo is told, which mustn't wait behind that. */
    private val tells = Executors.newSingleThreadExecutor()

    private lateinit var stage: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var lines: Lines
    private lateinit var controls: Controls
    private lateinit var panel: Panel
    private lateinit var toast: Toast
    private lateinit var picker: Picker
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null

    private var now: Now? = null
    private var left: Left? = null
    private var chosen: Words? = null
    private var captions: Captions? = null
    private var next: Following.Episode? = null
    private var declined = false
    /** Each new way of showing the film. An answer to an older question is let go. */
    private var turn = 0
    private var paused = false
    private var seen = false
    private var misses = 0
    /** Episodes in a row without anyone touching the remote. */
    private var untouched = 0
    private var pressed = 0L
    private var steps = ""
    /** Whether they've pressed anything since this one began. */
    private var touched = false
    private var note = ""
    private var gone = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        counter = Counter(applicationContext)
        Kit.load(this)
        Kit.dress(intent.getBooleanExtra(CHILD, false))
        video = SurfaceView(this)
        lines = Lines(this)
        controls = Controls(this)
        panel = Panel(this)
        toast = Toast(this)
        stage = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            listOf(video, lines, controls, panel, toast).forEach(::addView)
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
        }
        setContentView(stage)
        stage.requestFocus()
        stage.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        controls.onUp = lines::raise
        // One thing at a time to look at.
        panel.onOpen = { if (it) controls.show(false) else if (paused) wake() }
        session = MediaSession(this, "Harbour").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = pause(false)
                override fun onPause() = pause(true)
                override fun onStop() = leave()
                override fun onSeekTo(ms: Long) = go(ms / 1000.0)
                override fun onSkipToNext() = playNext()
                override fun onFastForward() = skip(true, 0)
                override fun onRewind() = skip(false, 0)
            })
            isActive = true
        }
        asked(intent)
    }

    /** Another film was chosen while this one was still about. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Kit.dress(intent.getBooleanExtra(CHILD, false))
        end()
        untouched = 0
        asked(intent)
    }

    private fun asked(intent: Intent) {
        left = null
        paused = false
        pressed = intent.getLongExtra(PRESSED, 0L)
        steps = "screen ${SystemClock.elapsedRealtime() - pressed} ms"
        opening(intent.getStringExtra(TITLE).orEmpty(), intent.getStringExtra(LINE).orEmpty())
        val id = intent.getStringExtra(ASKED).orEmpty()
        collect { id }
    }

    override fun onStart() {
        super.onStart()
        val l = left ?: return
        left = null
        // The TV has been off, or this has been forgotten about: coming back to a film nobody asked for would be odd.
        if (l.asleep || SystemClock.elapsedRealtime() - l.since > 5 * 60_000) return leave()
        paused = l.paused
        again(l.film, l.at)
    }

    /** Nothing is left running behind another app. A doorbell comes and goes, though, so it knows where they were. */
    override fun onStop() {
        val n = now
        if (!isFinishing && n != null) left = Left(n.film.id, place(), paused, SystemClock.elapsedRealtime(), !getSystemService(PowerManager::class.java).isInteractive)
        end()
        super.onStop()
        if (!isFinishing && left == null) finish()
    }

    /** Back to the home screen: the one behind this, just as it was. If it fell over during the film there isn't one, so a new one. */
    private fun leave() {
        val behind = runCatching { getSystemService(ActivityManager::class.java).appTasks.map { it.taskInfo } }.getOrNull()
        if (behind != null && behind.none { it.numActivities > 0 && it.baseActivity?.className == HomeActivity::class.java.name })
            startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.AS_IT_WAS, true))
        finish()
    }

    override fun onDestroy() {
        gone = true
        turn++
        main.removeCallbacksAndMessages(null)
        session?.release()
        // After whatever is still to be said.
        tells.execute { counter.close() }
        asks.shutdown()
        tells.shutdown()
        super.onDestroy()
    }

    // Getting a film.

    private fun opening(title: String, line: String) {
        touched = false
        controls.title = title
        controls.line = line
        controls.next = ""
        controls.target = null
        controls.waiting = true
        controls.at(0.0, 0.0, 0.0)
        controls.show(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine()
    }

    /** Waits, off the main thread, for the answer to what [id] names, and plays it. */
    private fun collect(id: () -> String) {
        val mine = ++turn
        asks.execute {
            val o = runCatching { counter.answer(id()) }.getOrNull() ?: JSONObject().put("failed", "Harbour was restarting")
            val told = SystemClock.elapsedRealtime() - pressed
            val n = runCatching { read(o) }.getOrNull()
            main.post {
                if (mine != turn || gone) { if (n != null) stop(n, null, ""); return@post }
                if (pressed > 0) steps += ", Silo $told ms"
                if (n != null) begun(n) else giveUp(o.optString("failed").ifEmpty { no })
            }
        }
    }
    private var no = "Silo couldn't play it"

    private fun read(o: JSONObject): Now? {
        if (o.has("failed")) return null
        val film = Film.of(o.getJSONObject("film")) ?: return null
        val base = o.getString("base")
        return when (val d = Decision.of(o.getJSONObject("answer"), base)) {
            is Decision.No -> { no = d.message.ifEmpty { d.reason }; null }
            is Decision.Play -> Now(film, Attempt(o.getString("attempt"), o.getString("home"), o.getString("person")) { UUID.randomUUID().toString() },
                o.getString("person"), o.optString("proof").takeIf { it.isNotEmpty() && it != "null" }, base, d.plan)
        }
    }

    private fun begun(n: Now) {
        now = n
        seen = false
        declined = false
        next = null
        controls.title = n.film.title
        controls.line = n.film.line
        val heard = n.film.sounds.getOrNull(n.plan.sound)?.language.orEmpty()
        chosen = n.film.begin(n.plan.words, heard)
        captions = null
        lines.clear()
        // Only these need asking for: everything else can be shown over the film as it is.
        if (chosen?.burnt == true && n.plan.burnt != chosen?.id) other("track_change", n.plan.start + n.plan.offset) else show(n.plan)
        if (n.film.series.isNotEmpty()) asks.execute {
            val e = runCatching { following(n) }.onFailure { Log.w("Harbour", "What comes next: ${it.message}") }.getOrNull()
            main.post { if (now === n) next = e }
        }
        main.removeCallbacks(report)
        main.postDelayed(report, EVERY)
    }

    private fun following(n: Now): Following.Episode? {
        val f = n.film
        fun season(s: Int) = counter.ask("/catalog/series/${Uri.encode(f.series)}/seasons/$s/episodes", "GET", null, n.person, n.proof)
        return Following.of(season(f.season), f.episode)
            ?: Following.season(counter.ask("/catalog/series/${Uri.encode(f.series)}/seasons", "GET", null, n.person, n.proof), f.season)?.let { Following.of(season(it), 0) }
    }

    /** The same film, or another, from [at]. */
    private fun again(film: String, at: Double?) {
        val n = now
        val person = n?.person ?: intent.getStringExtra(PERSON).orEmpty()
        val proof = n?.proof
        controls.waiting = true
        engine()
        collect { counter.begin(film, person, at, proof).orEmpty() }
    }

    // Showing it.

    private fun engine(): ExoPlayer {
        player?.let { return it }
        picker = Picker(this)
        val p = make(this, picker)
        p.setVideoSurfaceView(video)
        p.addListener(watcher)
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, name: String, at: Long, took: Long) { steps += ", $name" }
            override fun onAudioDecoderInitialized(t: AnalyticsListener.EventTime, name: String, at: Long, took: Long) { steps += ", $name" }
            override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, count: Int, ms: Long) { dropped += count }
        })
        player = p
        return p
    }
    private var dropped = 0

    private fun show(plan: Plan) {
        val p = engine()
        // The sound that comes with it is already the one asked for, unless the film is coming just as it is.
        picker.choose(if (plan.hls) -1 else plan.sound, now?.film?.sounds?.size ?: 0, if (plan.hls) "" else chosen?.track.orEmpty())
        chosen?.let { if (!it.burnt && (it.track.isEmpty() || plan.hls)) fetch(it) }
        val mine = turn
        suit(plan.rate) {
            if (mine != turn || player !== p) return@suit
            p.setMediaItem(MediaItem.Builder().setUri(plan.url).apply { if (plan.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build(), (plan.start * 1000).toLong())
            p.playWhenReady = !paused
            p.prepare()
        }
        main.removeCallbacks(tick)
        main.post(tick)
    }

    /** Sets the TV to the film's own rate if it has one that suits, and then goes on. */
    private fun suit(rate: Double, then: () -> Unit) {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = d?.mode
        val modes = d?.supportedModes.orEmpty().filter { it.physicalWidth == mode?.physicalWidth && it.physicalHeight == mode.physicalHeight }
        // Some would rather the screen never blinked, and have told the TV so.
        val never = Settings.Secure.getInt(contentResolver, "match_content_frame_rate", 1) == 0
        val best = if (mode == null || never) null else Rates.best(rate, mode.refreshRate, modes.map { it.refreshRate })
        val to = modes.firstOrNull { it.refreshRate == best } ?: return then()
        var done = false
        val displays = getSystemService(DisplayManager::class.java)
        val hear = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) { if (d?.mode?.modeId == to.modeId) go() }
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            fun go() { if (done) return; done = true; displays.unregisterDisplayListener(this); then() }
        }
        displays.registerDisplayListener(hear, main)
        window.attributes = window.attributes.apply { preferredDisplayModeId = to.modeId }
        main.postDelayed({ hear.go() }, 2_500)
    }

    private val watcher = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            if (seen) return
            seen = true
            val n = now ?: return
            if (pressed > 0) {
                val took = SystemClock.elapsedRealtime() - pressed
                note = "Played in Harbour, on screen after ${"%.1f".format(took / 1000.0)} s"
                steps += ", picture $took ms"
            }
            Log.i("Harbour", "Film: $note ($steps). ${n.plan.way}, ${n.plan.why}: ${n.plan.picture}")
            pressed = 0
            wake()
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width == 0 || size.height == 0 || stage.width == 0) return
            val shape = size.width * size.pixelWidthHeightRatio / size.height
            val w = minOf(stage.width.toFloat(), stage.height * shape)
            video.layoutParams = FrameLayout.LayoutParams(Math.round(w), Math.round(w / shape), Gravity.CENTER)
        }

        override fun onPlaybackStateChanged(state: Int) {
            controls.waiting = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE && now != null
            if (state == Player.STATE_READY) misses = 0
            if (state == Player.STATE_ENDED) ended()
            say()
        }

        override fun onPlayWhenReadyChanged(on: Boolean, why: Int) {
            // Another app took the sound, or the headphones came out.
            if (paused == on) { paused = !on; if (paused) controls.show(true) else wake() }
            controls.playing = !paused
            say()
        }

        override fun onTracksChanged(t: Tracks) {
            Log.i("Harbour", "Film: tracks " + t.groups.filter { it.isSelected }.joinToString { g -> g.getTrackFormat(0).run { "$id ${codecs ?: sampleMimeType} ${language.orEmpty()}" } })
        }

        override fun onCues(group: CueGroup) { if (captions == null) lines.found(group.cues) }

        override fun onPlayerError(e: PlaybackException) = failed(e)
    }

    /** Where they are in the film, which isn't always where the player is in what it has been sent. */
    private fun place(): Double {
        val n = now ?: return left?.at ?: 0.0
        val p = player?.takeIf { it.mediaItemCount > 0 } ?: return n.plan.start + n.plan.offset
        return p.currentPosition / 1000.0 + n.plan.offset
    }

    private val tick = object : Runnable {
        override fun run() {
            val n = now ?: return
            val at = place()
            captions?.let { lines.say(it.at(at)) }
            controls.at(at, n.plan.length, (player?.bufferedPosition ?: 0) / 1000.0 + n.plan.offset)
            offer(n, at)
            main.postDelayed(this, if (captions != null) 100 else 300)
        }
    }

    private fun offer(n: Now, at: Double) {
        val e = next
        val from = Skip.offer(n.film.credits, n.plan.length)
        if (e == null || declined || n.plan.length <= 0 || at < from || controls.target != null) { controls.next = ""; return }
        controls.next = e.line
        val rest = (n.plan.length - at).toInt()
        controls.nextIn = if (untouched < ENOUGH && rest <= 30) rest else -1
    }

    // Telling Silo.

    private val report = object : Runnable {
        override fun run() {
            val n = now ?: return
            tell(n)
            main.postDelayed(this, EVERY)
        }
    }

    private fun tell(n: Now) {
        val body = n.attempt.progress(place(), paused)
        tells.execute {
            try { counter.ask("/playback/${n.plan.session}/progress", "POST", body, n.person, n.proof) } catch (e: HttpFailure) {
                main.post {
                    if (now !== n || gone) return@post
                    // It has forgotten us, so it's asked afresh. Or it was stopped on purpose, by someone else or for being left too long.
                    if (e.code == 404) again(n.film.id, place()) else if (e.code == 410) { note = "Silo stopped it"; toast.say("Silo stopped this film"); main.postDelayed({ if (now === n) leave() }, 2_500) }
                }
            }
        }
    }

    private fun stop(n: Now, at: Double?, note: String) {
        val body = n.attempt.stop(at)
        tells.execute { runCatching { counter.over(n.plan.session, body, n.person, n.proof, note) } }
    }

    /** Puts everything away and tells Silo where they got to. */
    private fun end() {
        val n = now
        val at = place()
        turn++
        main.removeCallbacks(tick)
        main.removeCallbacks(report)
        player?.release()
        player = null
        if (n != null) stop(n, at, note + if (dropped > 0) ". $dropped frames missed" else "")
        now = null
        note = ""
        dropped = 0
        chosen = null
        captions = null
        lines.clear()
        panel.close()
        say()
    }

    private fun say() {
        val s = session ?: return
        val n = now
        val state = if (n == null) PlaybackState.STATE_NONE else if (paused) PlaybackState.STATE_PAUSED else if (controls.waiting) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PLAYING
        s.setPlaybackState(PlaybackState.Builder().setState(state, (place() * 1000).toLong(), if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_SKIP_TO_NEXT).build())
        if (n != null) s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, n.film.title).putString(MediaMetadata.METADATA_KEY_ARTIST, n.film.line).putLong(MediaMetadata.METADATA_KEY_DURATION, (n.plan.length * 1000).toLong()).build())
    }

    // Some other way.

    /** Asks the server to send the film differently. Played as it was until the answer comes, unless it has failed. */
    private fun other(what: String, at: Double, sound: Int? = null, failure: String? = null, detail: String = "") {
        val n = now ?: return
        val mine = ++turn
        val words = chosen
        controls.waiting = true
        asks.execute {
            // Something newer has been asked for since.
            if (mine != turn) return@execute
            val result = runCatching {
                val body = n.attempt.again(n.plan, what, at, sound, words, failure, detail) ?: return@runCatching null
                Decision.of(counter.ask("/playback/${n.plan.session}/replan", "POST", body, n.person, n.proof, able = true), n.base)
            }
            val d = result.getOrNull()
            if (d is Decision.Play) n.plan = d.plan
            main.post {
                if (mine != turn || now !== n || gone) return@post
                when {
                    d is Decision.Play -> { Log.i("Harbour", "Film: now ${d.plan.way}, ${d.plan.why}: ${d.plan.picture}"); show(d.plan) }
                    d is Decision.No -> if (failure == null && player?.playbackState == Player.STATE_READY) { controls.waiting = false; toast.say("Silo can't do that with this one") } else giveUp(d.message.ifEmpty { d.reason })
                    // The server has moved on from what we thought was so.
                    (result.exceptionOrNull() as? HttpFailure)?.code in listOf(404, 409, 410) -> again(n.film.id, at)
                    failure == null && player?.playbackState == Player.STATE_READY -> { controls.waiting = false; toast.say("Silo didn't answer") }
                    else -> giveUp(failure ?: "Silo didn't answer")
                }
            }
        }
    }

    private fun failed(e: PlaybackException) {
        val n = now ?: return
        val at = place()
        val http = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        Log.w("Harbour", "Film: ${e.errorCodeName} ${http ?: ""}", e)
        when {
            http in 400..499 -> if (misses++ < 2) again(n.film.id, at) else giveUp("Silo answered $http")
            // The network, or the server, has gone away for a moment. The address is still good.
            e.errorCode in 2000..2999 && e.errorCode != PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> {
                if (misses++ >= 12) return giveUp("the connection was lost")
                controls.waiting = true
                if (misses == 2) toast.say("Lost the connection. Trying again.")
                val mine = turn
                main.postDelayed({ if (mine == turn) player?.prepare() }, (500L shl misses.coerceAtMost(5)).coerceAtMost(15_000))
            }
            else -> other("failure_recovery", at, failure = when (e.errorCode) {
                in 3000..3999 -> "source_unreadable"
                in 5000..5999 -> "audio_output_failed"
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "decoder_init_failed"
                else -> "decoder_failed"
            }, detail = e.errorCodeName + e.cause?.message.orEmpty().let { if (it.isEmpty()) "" else ": $it" })
        }
    }

    /** Silo's own app plays it instead, from the same place. */
    private fun giveUp(why: String) {
        val n = now
        val film = n?.film?.id ?: intent.getStringExtra(FILM).orEmpty()
        val person = n?.person ?: intent.getStringExtra(PERSON).orEmpty()
        val title = controls.title
        val at = if (n == null) intent.getDoubleExtra(AT, 0.0) else place()
        Log.w("Harbour", "Film: handed to Silo, because $why")
        note = "Handed to Silo: $why"
        if (n == null) tells.execute { runCatching { counter.over("", null, person, null, note) } }
        end()
        controls.waiting = true
        tells.execute {
            val ok = runCatching { counter.hand(film, title, at, person) }.getOrDefault(false)
            main.post {
                if (gone) return@post
                if (ok) return@post finish()
                controls.waiting = false
                toast.say(why.replaceFirstChar { it.uppercase() })
                main.postDelayed({ leave() }, 3_500)
            }
        }
    }

    // What they do.

    private fun pause(on: Boolean) {
        val n = now ?: return
        paused = on
        player?.playWhenReady = !on
        controls.playing = !on
        wake()
        tell(n)
        say()
    }

    /** The controls come up, and go again once nobody needs them. */
    private fun wake() {
        controls.show(true)
        main.removeCallbacks(settle)
        main.postDelayed(settle, 4_000)
        main.removeCallbacks(restful)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Left paused, the screen may rest like any other.
        if (paused) main.postDelayed(restful, 10 * 60_000)
    }
    private val settle = Runnable { if (!paused && seen && controls.target == null) controls.show(false) }
    private val restful = Runnable { if (paused) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    /** Shows where it would go, and goes once they stop. */
    private fun skip(forward: Boolean, repeats: Int) {
        val n = now ?: return
        controls.target = Skip.to(controls.target ?: place(), forward, repeats, n.plan.length)
        wake()
        main.removeCallbacks(land)
        main.postDelayed(land, 550)
    }
    private val land = Runnable { controls.target?.let(::go) }

    private fun go(to: Double) {
        val n = now ?: return
        main.removeCallbacks(land)
        controls.target = null
        declined = false
        lines.clear()
        controls.at(to, n.plan.length, 0.0)
        if (n.plan.reaches(to)) player?.seekTo(((to - n.plan.offset) * 1000).toLong()) else other("seek_reanchor", to)
        wake()
        main.postDelayed({ if (now === n) tell(n) }, 1_000)
    }

    private fun ended() {
        if (next != null && !declined && untouched < ENOUGH) playNext() else leave()
    }

    private fun playNext() {
        val n = now ?: return
        val e = next ?: return
        untouched++
        steps = "next"
        end()
        opening(n.film.title, e.line)
        collect { counter.begin(e.id, n.person, null, n.proof).orEmpty() }
    }

    // Sound and subtitles.

    private fun menu(at: String = "") {
        val n = now ?: return
        val all = listOfNotNull(
            Choice("words", "Subtitles", chosen?.label ?: "Off"),
            if (n.film.sounds.size > 1) Choice("sound", "Sound", n.film.sounds.getOrNull(n.plan.sound)?.label.orEmpty()) else null,
            next?.let { Choice("next", "Next episode", it.line) },
            Choice("start", "From the beginning"),
            Choice("silo", "Play it in Silo instead"))
        panel.show("menu", n.film.title, all, all.indexOfFirst { it.id == at }.coerceAtLeast(0))
    }

    private fun picked(c: Choice) {
        val n = now ?: return
        when (panel.kind) {
            "menu" -> when (c.id) {
                "words" -> Words.offered(n.plan.words, Locale.getDefault().language).let { all -> panel.show("words", "Subtitles", listOf(Choice("", "Off", on = chosen == null)) + all.map { Choice(it.id, it.name, it.note, on = it.id == chosen?.id) }, all.indexOfFirst { it.id == chosen?.id } + 1) }
                "sound" -> panel.show("sound", "Sound", n.film.sounds.map { Choice("${it.index}", it.label, on = it.index == n.plan.sound) }, n.plan.sound)
                "next" -> playNext()
                "start" -> { panel.close(); go(0.0) }
                "silo" -> giveUp("you asked for it")
            }
            "words" -> { panel.close(); wear(n, n.plan.words.firstOrNull { it.id == c.id }) }
            "sound" -> { panel.close(); n.film.sounds.getOrNull(c.id.toInt())?.let { hear(n, it) } }
        }
    }

    private fun wear(n: Now, w: Words?) {
        if (w?.id == chosen?.id) return
        chosen = w
        captions = null
        lines.clear()
        picker.choose(if (n.plan.hls) -1 else n.plan.sound, n.film.sounds.size, if (n.plan.hls) "" else w?.track.orEmpty())
        // Into the picture or out of it is a different picture.
        if (w?.burnt == true || n.plan.burnt.isNotEmpty()) other("track_change", place()) else if (w != null && (w.track.isEmpty() || n.plan.hls)) fetch(w)
        // The rest of the show follows suit.
        if (n.film.series.isNotEmpty()) tells.execute {
            val body = JSONObject().put("subtitle_track_index", w?.index ?: -1).put("subtitle_mode", if (w == null) "off" else "always").put("subtitle_language", w?.language.orEmpty())
            if (w != null) body.put("track_signature", JSONObject().put("codec", w.codec).put("forced", w.forced).put("hearing_impaired", w.deaf).put("label", w.title).put("language", w.language).put("source", if (w.embedded) "embedded" else "external"))
            runCatching { counter.ask("/subtitle-prefs/${Uri.encode(n.film.series)}", "PUT", body, n.person, n.proof) }.onFailure { Log.w("Harbour", "Remembering subtitles: ${it.message}") }
        }
    }

    private fun fetch(w: Words) = asks.execute {
        val c = runCatching { Captions.of(Net.text(w.url)) }.onFailure { Log.w("Harbour", "Subtitles: ${it.message}") }.getOrNull()
        main.post { if (chosen?.id != w.id) return@post; if (c == null || c.size == 0) toast.say("Those subtitles wouldn't load") else captions = c }
    }

    private fun hear(n: Now, s: Sound) {
        if (s.index == n.plan.sound) return
        other("track_change", place(), sound = s.index)
        if (n.film.series.isNotEmpty()) tells.execute {
            val body = JSONObject().put("audio_track_index", s.index).put("audio_language", s.language)
                .put("track_signature", JSONObject().put("codec", s.codec).put("channels", s.channels).put("language", s.language).put("title", s.title).put("default", s.preset))
            runCatching { counter.ask("/audio-prefs/${Uri.encode(n.film.series)}", "PUT", body, n.person, n.proof) }.onFailure { Log.w("Harbour", "Remembering the sound: ${it.message}") }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val once = down && e.repeatCount == 0
        val dir = direction(e.keyCode)
        val back = e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE
        if (once) { untouched = 0; if (!back) touched = true }
        when {
            back -> if (!down) when {
                panel.kind == "words" || panel.kind == "sound" -> menu(panel.kind)
                panel.open -> panel.close()
                controls.target != null -> { main.removeCallbacks(land); controls.target = null; wake() }
                controls.next.isNotEmpty() -> { declined = true; controls.next = "" }
                // The title comes up by itself at the start, and that's when they see it's the wrong one. One press is enough then.
                controls.up && !paused && touched -> controls.show(false)
                else -> leave()
            }
            panel.open && dir != null -> if (down) { if (dir == Dir.UP || dir == Dir.DOWN) panel.move(dir) else if (once && dir == Dir.LEFT) { if (panel.kind == "menu") panel.close() else menu(panel.kind) } }
            panel.open && e.keyCode in OK -> if (once) panel.picked?.let(::picked)
            dir == Dir.LEFT || dir == Dir.RIGHT -> if (down) skip(dir == Dir.RIGHT, e.repeatCount)
            dir == Dir.UP -> if (once) wake()
            dir == Dir.DOWN -> if (once) menu()
            e.keyCode in OK -> if (once) when {
                controls.target != null -> land.run()
                controls.next.isNotEmpty() && !paused -> playNext()
                else -> pause(!paused)
            }
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || e.keyCode == KeyEvent.KEYCODE_SPACE -> if (once) pause(!paused)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY -> if (once) pause(false)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE -> if (once) pause(true)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_STOP -> if (once) leave()
            e.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || e.keyCode == KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> if (down) skip(true, e.repeatCount)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || e.keyCode == KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> if (down) skip(false, e.repeatCount)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT -> if (once) playNext()
            e.keyCode == KeyEvent.KEYCODE_CAPTIONS || e.keyCode == KeyEvent.KEYCODE_MENU || e.keyCode == KeyEvent.KEYCODE_INFO -> if (once) { if (panel.open) panel.close() else menu() }
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }

    /** Chooses tracks by which they are in the file. Its own choices go by language, which can't tell a film from its commentary. */
    internal class Picker(context: Context) : DefaultTrackSelector(context) {
        @Volatile private var sound = -1
        @Volatile private var sounds = 0
        @Volatile private var words = ""

        fun choose(sound: Int, of: Int, words: String) {
            if (sound == this.sound && of == sounds && words == this.words) return
            this.sound = sound
            sounds = of
            this.words = words
            invalidate()
        }

        override fun selectAllTracks(info: MappedTrackInfo, formats: Array<Array<IntArray>>, mixed: IntArray, params: Parameters): Array<ExoTrackSelection.Definition?> {
            // Said here rather than in the settings: those are gone over again afterwards, from the ones it was set up with.
            val picks = super.selectAllTracks(info, formats, mixed, params)
            for (r in 0 until info.rendererCount) {
                val groups = info.getTrackGroups(r)
                when (info.getRendererType(r)) {
                    // Only if every one Silo knows of is here: with some left out, their order means nothing.
                    C.TRACK_TYPE_AUDIO -> if (groups.length == sounds && sound in 0 until groups.length && info.getTrackSupport(r, sound, 0) == C.FORMAT_HANDLED) picks[r] = ExoTrackSelection.Definition(groups[sound], 0)
                    C.TRACK_TYPE_TEXT -> picks[r] = (0 until groups.length).map(groups::get).firstOrNull { words.isNotEmpty() && it.getFormat(0).id == words }?.let { ExoTrackSelection.Definition(it, 0) }
                }
            }
            return picks
        }
    }

    companion object {
        /** Tests have one that only pretends. */
        internal var make: (Context, DefaultTrackSelector) -> ExoPlayer = { context, picker ->
            ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setTrackSelector(picker)
                // Enough for a few seconds of the largest films, and never most of the memory there is.
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, 1_000, 3_000).setTargetBufferBytes(minOf(96L shl 20, Runtime.getRuntime().maxMemory() / 2).toInt()).build())
                .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultHttpDataSource.Factory().setConnectTimeoutMs(8_000).setReadTimeoutMs(20_000).setUserAgent("HarbourTV")))
                .setAudioAttributes(Talents.FILM, true)
                .setHandleAudioBecomingNoisy(true)
                // Near enough is quicker than exact.
                .setSeekParameters(SeekParameters(3_000_000, 3_000_000))
                .build()
        }

        private const val ASKED = "asked"
        private const val FILM = "film"
        private const val PERSON = "person"
        private const val TITLE = "title"
        private const val LINE = "line"
        private const val CHILD = "child"
        private const val AT = "at"
        private const val PRESSED = "pressed"
        /** How often Silo hears where they've got to. */
        private const val EVERY = 10_000L
        /** After this many episodes with nobody touching the remote, the next one waits to be asked for. */
        private const val ENOUGH = 3

        fun of(context: Context, asked: String, film: String, person: String, title: String, line: String, at: Double, child: Boolean): Intent = Intent(context, PlayerActivity::class.java)
            .putExtra(ASKED, asked).putExtra(FILM, film).putExtra(PERSON, person).putExtra(TITLE, title).putExtra(LINE, line).putExtra(AT, at).putExtra(CHILD, child).putExtra(PRESSED, SystemClock.elapsedRealtime())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
