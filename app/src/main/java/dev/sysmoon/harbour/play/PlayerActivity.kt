package dev.sysmoon.harbour.play

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.hardware.display.DisplayManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.Timeline
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import dev.sysmoon.harbour.ui.Aloud
import dev.sysmoon.harbour.HomeActivity
import dev.sysmoon.harbour.core.Attempt
import dev.sysmoon.harbour.core.Captions
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Command
import dev.sysmoon.harbour.core.Cue
import dev.sysmoon.harbour.core.Decision
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Film
import dev.sysmoon.harbour.core.Following
import dev.sysmoon.harbour.core.Mark
import dev.sysmoon.harbour.core.Mix
import dev.sysmoon.harbour.core.Nearby
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.core.Parts
import dev.sysmoon.harbour.core.Plan
import dev.sysmoon.harbour.core.Playing
import dev.sysmoon.harbour.core.Handset
import dev.sysmoon.harbour.core.Here
import dev.sysmoon.harbour.core.Previews
import dev.sysmoon.harbour.core.Rates
import dev.sysmoon.harbour.core.Role
import dev.sysmoon.harbour.core.Roster
import dev.sysmoon.harbour.core.Series
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.core.Sound
import dev.sysmoon.harbour.core.Tastes
import dev.sysmoon.harbour.core.Veil
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.core.Wish
import dev.sysmoon.harbour.core.Words
import dev.sysmoon.harbour.game.TvMode
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.link.liked
import dev.sysmoon.harbour.link.Net
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.live.steady
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Skin
import dev.sysmoon.harbour.ui.Toast
import dev.sysmoon.harbour.ui.aloud
import dev.sysmoon.harbour.ui.direction
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

/**
 * A film from Silo, full screen, in a process of its own.
 *
 * OK brings up the controls and then pauses, left and right skip, up is for its
 * chapters and again for who's in it, down for sound and subtitles, Back leaves.
 * Whatever this can't manage, it says why, and goes back to where they were.
 */
@UnstableApi
class PlayerActivity : Activity() {
    /** The film that is on. Its plan changes when the server has to send it some other way. */
    private class Now(val film: Film, val attempt: Attempt, val person: String, val proof: String?, val base: String, @Volatile var plan: Plan) {
        val parts = film.parts(plan.length)
        /** Whether they came with the film, or it was only cut into even lengths. */
        val own = parts.any { it.picture.isNotEmpty() || it.name.isNotEmpty() }
        val called = if (own) "Chapters" else "Scenes"
        val tale = Tale(film.id, film.file, attempt.id, if (film.series.isEmpty()) Here(film.title) else Here(film.title, film.season, film.episode, called = film.names), person, proof)
    }
    /** Where they were when something else came over the film. */
    private class Left(val film: String, val file: String, val at: Double, val paused: Boolean, val since: Long, val asleep: Boolean, val person: String, val proof: String?, val title: String, val line: String, val bedtime: Long, val mix: Shuffled?) {
        /** For Android to keep, as it may need the room all of this takes up while something else is on. */
        fun keep() = Bundle().apply {
            putString("film", film); putString("file", file); putDouble("at", at); putBoolean("paused", paused); putLong("since", since); putBoolean("asleep", asleep); putString("person", person); putString("proof", proof)
            putString("title", title); putString("line", line); putLong("bedtime", bedtime); mix?.let { putStringArray("mix", arrayOf(it.id, it.person, it.proof, it.at)); putBoolean("wide", it.wide) }
        }
        companion object {
            fun of(b: Bundle): Left? = b.getString("film")?.let { film -> Left(film, b.getString("file").orEmpty(), b.getDouble("at"), b.getBoolean("paused"), b.getLong("since"), b.getBoolean("asleep"), b.getString("person").orEmpty(), b.getString("proof"),
                b.getString("title").orEmpty(), b.getString("line").orEmpty(), b.getLong("bedtime"), b.getStringArray("mix")?.let { m -> Shuffled(m[0], m[1], m[2], m[3], b.getBoolean("wide")) }) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var counter: Counter
    /** What Silo is asked for, one thing after another. */
    private val asks = Executors.newSingleThreadExecutor()
    /** What Silo is told, which mustn't wait behind that. */
    private val tells = Executors.newSingleThreadExecutor()

    private lateinit var stage: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var lines: Lines
    private lateinit var curtain: Curtain
    private lateinit var controls: Controls
    private lateinit var strip: Strip
    private lateinit var bill: Bill
    private lateinit var panel: Panel
    private lateinit var side: Beside
    private lateinit var telling: Telling
    private lateinit var frames: Frames
    private lateinit var lookout: Lookout
    private lateinit var toast: Toast
    private val reader by lazy { Aloud(stage) { if (panel.open) panel.spoken else if (side.open) side.picked?.aloud().orEmpty() else if (strip.open) strip.spoken else if (bill.open) bill.spoken else controls.spoken } }
    private lateinit var picker: Picker
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null

    private var now: Now? = null
    private var left: Left? = null
    private var chosen: Words? = null
    /** Subtitles picked by hand, or none, and for which film or show. They go on to its next episode, and are forgotten once this is left. */
    private class Hand(val of: String, val id: String, val wish: Wish)
    private var hand: Hand? = null
    /** Whether foreign parts come on by themselves in this show, as far as Silo has been told. */
    private var foreign = true
    private var captions: Captions? = null
    private var next: Following.Episode? = null
    /** What Silo calls the shuffle that's on, and the one of it that's playing, which is only for [asks]. */
    private class Shuffled(val id: String, val person: String, val proof: String?, var at: String, /** It's out of more than one show. */ val wide: Boolean = false)
    private var mix: Shuffled? = null
    /** A picture from [next], fetched as a chapter's is. */
    private var teaser: Part? = null
    private var declined = false
    /** Each new way of showing the film. An answer to an older question is let go. */
    private var turn = 0
    private var paused = false
    /** Seconds to go back after a pause, on this TV, and whether they've gone somewhere else in the film since it began. */
    private var rewind = 0
    private var moved = false
    private var seen = false
    /** And whether it has been shown to them: there's a first picture before there's enough of the film to go on with. */
    private var shown = false
    private var misses = 0
    /** Episodes in a row without anyone touching the remote. */
    private var untouched = 0
    private var pressed = 0L
    private var steps = ""
    /** Whether they've pressed anything since this one began, and when it was there to be seen. */
    private var touched = false
    private var began = 0L
    /** When the screen will be lit, if the TV has only just come on: Android is up seconds before there's anything to see. The film is made ready meanwhile, and waits. */
    private var lit = 0L
    /** And when there will be sound, if [cable] is waiting for it. */
    private var quiet = 0L
    private val dark get() = SystemClock.elapsedRealtime() < maxOf(lit, quiet)
    private val light: Runnable = Runnable { lit = 0; cable.rest(); player?.playWhenReady = !paused; if (leading()) controls.waiting = true; raise() }
    private val cable = Cable()
    /** Silence for the sound system to wake up to, before a film and after a pause. */
    private val overture: Overture = Overture(this) { main.post { if (!overture.owing) opens() } }
    /** Whether this film has any sound to wait for. */
    private var sounds = false
    /** It's never waited for longer than it could take. */
    private val enough = Runnable { overture.forget(); opens() }
    private var timed = false
    /** This is what the TV was turned on for, so there's nothing behind it that anyone was watching. */
    private var alone = false
    // Something to skip: which, since where in the film, and what has been skipped by itself or waved away.
    /** How whoever is watching likes things, and who that was. */
    private var tastes = Tastes()
    private var theirs = ""
    private var inside: Mark? = null
    private var since = 0.0
    private val passed = HashSet<Mark>()
    private val waved = HashSet<Mark>()
    /** When to stop for the night, if they've said, or [LAST] for once this one is over. */
    private var bedtime = 0L
    private var note = ""
    private var gone = false
    /** For Silo's phone app, and what it had this opened for, until it has been told how that went. */
    private var remote: Remote? = null
    /** For the same app on the home network. */
    private var nearby: Phones? = null
    /** How many films there have been. What a phone picks from one's list mustn't be taken for the next one's. */
    private var films = 0L
    /** Why it wouldn't play, until something else is asked for. */
    private var trouble = ""
    private var cue: Cue? = null
    /** It's playing along with another screen, how often it has been put right, and when it last was. */
    private var joined = false
    private var moves = 0
    private var movedAt = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        counter = Counter(applicationContext)
        Skin.told(intent)
        Kit.load(this)
        Kit.dress(intent.getBooleanExtra(CHILD, false))
        video = SurfaceView(this)
        lines = Lines(this)
        curtain = Curtain(this)
        controls = Controls(this)
        frames = Frames(File(cacheDir, "film")) { controls.invalidate(); strip.invalidate(); bill.invalidate() }
        strip = Strip(this, frames::of)
        bill = Bill(this, frames::at, frames::missing)
        lookout = Lookout(File(cacheDir, "faces"), video, frames, bill::here)
        controls.round = frames::round
        controls.each = { frames.every }
        controls.taps = { tastes.back to tastes.on }
        controls.ahead = { teaser?.let(frames::of) }
        panel = Panel(this)
        side = Beside(this)
        telling = Telling(this, controls, side, Showing())
        toast = Toast(this)
        stage = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            listOf(video, lines, curtain, controls, strip, bill, panel, side, toast).forEach(::addView)
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
        }
        dressed()
        setContentView(stage)
        @Suppress("DEPRECATION") dev.sysmoon.harbour.ui.Pace.keep(stage, windowManager.defaultDisplay.refreshRate)
        stage.requestFocus()
        stage.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        fun rise() {
            lines.raise(if (low) 1.2f else if (controls.up) 1f else 0f)
            // Whatever they were in the middle of saying would only be in the way of reading something else.
            lines.visibility = if (side.open) View.INVISIBLE else View.VISIBLE
            curtain.bare = low || controls.up || panel.open || side.open
            controls.quietly = curtain.up && !curtain.bare
        }
        controls.onUp = { rise() }
        controls.news = { reader.look() }
        // One thing at a time to look at.
        val over = { on: Boolean -> if (on) controls.show(false) else if (paused) wake(); rise() }
        panel.onOpen = over
        side.onOpen = over
        val along = { on: Boolean -> if (on) controls.show(false) else if (!low) { main.removeCallbacks(fold); if (paused) wake() }; rise() }
        strip.onOpen = along
        bill.onOpen = along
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
        asked(intent, state?.getBundle(LEFT)?.let(Left::of))
        // What's on the screen stays there until there's a picture to put in its place, if that's soon.
        val by = SystemClock.uptimeMillis() + 400
        stage.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if ((!curtain.settled || curtain.hold) && SystemClock.uptimeMillis() < by) return false
                stage.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    /** All of it was made for whoever was watching first, and some of it is drawn another way for a child. */
    private fun dressed() = (0 until stage.childCount).forEach { (stage.getChildAt(it) as? Layer)?.dress() }

    /** Another film was chosen while this one was still about. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Skin.told(intent)
        Kit.dress(intent.getBooleanExtra(CHILD, false))
        dressed()
        end()
        untouched = 0
        bedtime = 0
        main.removeCallbacks(night)
        asked(intent)
    }

    /** [was] is where they had got to in it, if Android closed all this while something else was over it. [onResume] goes on from there: what was asked for to begin with is long over. */
    private fun asked(intent: Intent, was: Left? = null) {
        left = was
        hand = null
        inOrder()
        if (was != null) { intent.removeExtra(CUE); intent.putExtra(FILM, was.film); intent.putExtra(TITLE, was.title); intent.putExtra(LINE, was.line) }
        cue = intent.getStringExtra(CUE)?.let { runCatching { Cue.of(JSONObject(it)) }.getOrNull() }
        // It's for the once, however often this is come back to.
        intent.removeExtra(CUE)
        joined = cue?.joins == true
        moves = 0
        paused = cue?.paused == true
        phones()
        telling.can = intent.getStringArrayExtra(STORY).orEmpty().toSet()
        rewind = intent.getIntExtra(REWIND, 0)
        overture.lasting(intent.getIntExtra(LEAD, 0))
        lit = intent.getLongExtra(LIT, 0L)
        if (intent.getBooleanExtra(ALONE, false)) alone = true
        pressed = intent.getLongExtra(PRESSED, 0L)
        steps = "screen ${SystemClock.elapsedRealtime() - pressed} ms"
        Tap.ready(intent.getStringExtra(SERVER).orEmpty())
        look(intent)
        opening(intent.getStringExtra(TITLE).orEmpty(), intent.getStringExtra(LINE).orEmpty())
        if (was != null) {
            mix = was.mix
            bedtime = was.bedtime
            if (bedtime > 0) main.postDelayed(night, (bedtime - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            return
        }
        val id = intent.getStringExtra(ASKED).orEmpty()
        collect { id }
    }

    /** Its lettering, and the face of whoever is watching. The home screen has both ready, so they're here about as soon as the controls are. */
    private fun look(of: Intent) {
        val person = of.getStringExtra(PERSON).orEmpty()
        val logo = of.getStringExtra(LOGO).orEmpty()
        val who = Profile(person, of.getStringExtra(NAME).orEmpty(), false, of.getStringExtra(AVATAR).orEmpty(), of.getStringExtra(PICTURE).orEmpty())
        controls.logo = null
        controls.face = null
        controls.who = who.takeIf { it.name.isNotEmpty() }
        controls.hold = logo.isNotEmpty()
        curtain.logo = null
        curtain.face = null
        curtain.who = controls.who
        curtain.hold = controls.hold
        if (logo.isEmpty() && who.picture.isEmpty()) return
        Thread({
            fun read(path: String?) = path?.let { p -> runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(p))) }.getOrNull() }
            val (l, f) = runCatching { counter.look(person, logo) }.getOrNull()?.let { read(it.first) to read(it.second) } ?: (null to null)
            main.post { if (of === intent && !gone) { controls.logo = l; controls.face = f; controls.hold = false; curtain.logo = l; curtain.face = f; curtain.hold = false } }
        }, "film look").start()
        // It may have to be fetched, and by then they'd want to know what's on.
        main.postDelayed({ if (of === intent) { controls.hold = false; curtain.hold = false } }, 1_200)
    }

    /** Coming back to a film. Not before this, as if another was chosen in the meantime it's only just been said, and this one would get in its way. */
    override fun onResume() {
        super.onResume()
        val l = left ?: return
        left = null
        phones()
        // The TV has been off, or this has been forgotten about: coming back to a film nobody asked for would be odd.
        if (l.asleep || SystemClock.elapsedRealtime() - l.since > 5 * 60_000) return leave()
        paused = l.paused
        // The sound stopped for whatever that was, as it does for a pause. Still paused, it goes back when they carry on.
        again(l.film, if (paused || overture.on && overture.able) l.at else (l.at - rewind).coerceAtLeast(0.0), l.file, l)
    }

    /** Nothing is left running behind another app. A doorbell comes and goes, though, so it knows where they were. */
    override fun onStop() {
        val n = now
        if (!isFinishing && n != null) left = Left(n.film.id, n.film.file, place(), paused, SystemClock.elapsedRealtime(), !getSystemService(PowerManager::class.java).isInteractive, n.person, n.proof, controls.title, controls.line, bedtime, mix)
        end()
        remote?.close()
        remote = null
        nearby?.close()
        nearby = null
        tells.execute { runCatching { counter.left() } }
        super.onStop()
        if (!isFinishing && left == null) finish()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        left?.let { out.putBundle(LEFT, it.keep()) }
    }

    /**
     * Back to the home screen: the one behind this, just as it was. If it fell over during the film there isn't one, so a new one. A card
     * plays over whatever is on, and goes back to that, unless it's what turned the TV on: that would only be the input it was last left on.
     */
    private fun leave() {
        inOrder()
        val behind = runCatching { getSystemService(ActivityManager::class.java).appTasks.map { it.taskInfo } }.getOrNull()
        if (alone || behind != null && behind.none { it.numActivities > 0 && it.baseActivity?.className == HomeActivity::class.java.name })
            startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.AS_IT_WAS, true))
        finish()
    }

    override fun onDestroy() {
        gone = true
        turn++
        hearing?.invoke()
        telling.close()
        main.removeCallbacksAndMessages(null)
        lookout.close()
        frames.close()
        session?.release()
        // After whatever is still to be said.
        tells.execute { counter.close() }
        asks.shutdown()
        tells.shutdown()
        super.onDestroy()
    }

    // Getting a film.

    private fun opening(title: String, line: String) {
        controls.quality = emptyList()
        trouble = ""
        touched = false
        controls.title = title
        controls.line = line
        controls.next = null
        controls.leap = ""
        controls.target = null
        controls.parts = emptyList()
        controls.above = ""
        controls.below = ""
        controls.waiting = true
        controls.at(0.0, 0.0, 0.0)
        controls.show(false)
        curtain.title = title
        curtain.show(intent.getStringArrayExtra(BEHIND).orEmpty().map(::File), solid = true)
        controls.quietly = true
        awake(true)
        engine()
    }

    /** Waits, off the main thread, for the answer to what [id] names, and plays it. */
    private fun collect(id: () -> String) {
        val mine = ++turn
        asks.execute {
            val o = runCatching { counter.answer(id()) }.getOrNull() ?: JSONObject().put("failed", "Harbour was restarting")
            val told = SystemClock.elapsedRealtime() - pressed
            val n = runCatching { read(o) }.getOrNull()
            val m = o.optString("shuffle").takeIf { n != null && it.isNotEmpty() }?.let { Shuffled(it, n!!.person, n.proof, o.optString("drawn"), wide = o.has("logo")) }
            main.post {
                if (mine != turn || gone) { if (n != null) stop(n, null, ""); return@post }
                if (pressed > 0) steps += ", Silo $told ms"
                // A show was asked for, and this is the one of it that wouldn't play.
                if (n == null) o.optJSONObject("film")?.optString("content_id")?.takeIf { it.isNotEmpty() }?.let { intent.putExtra(FILM, it) }
                if (m != null) mix = m
                if (o.has("words")) cue = cue?.copy(words = o.optInt("words").takeIf { it >= -1 })
                if (m?.wide == true) becomes(n!!.film.title, n.film.line, o.optString("logo"))
                if (n != null) begun(n) else giveUp(o.optString("failed").ifEmpty { no })
            }
        }
    }
    private var no = "Silo couldn't play it"

    /** It has turned out to be something else than what was pressed, or something else is next. */
    private fun becomes(title: String, line: String, logo: String) {
        intent = Intent(intent).putExtra(TITLE, title).putExtra(LINE, line).putExtra(LOGO, logo).putExtra(BEHIND, emptyArray<String>())
        look(intent)
        curtain.title = title
    }

    private fun read(o: JSONObject): Now? {
        if (o.has("failed")) return null
        val base = o.getString("base")
        val film = Film.of(o.getJSONObject("film"), base) ?: return null
        return when (val d = Decision.of(o.getJSONObject("answer"), base)) {
            is Decision.No -> { no = d.message.ifEmpty { d.reason }; null }
            is Decision.Play -> Now(film, Attempt(o.getString("attempt"), o.getString("home"), o.getString("person")) { UUID.randomUUID().toString() },
                o.getString("person"), o.optString("proof").takeIf { it.isNotEmpty() && it != "null" }, base, d.plan)
        }
    }

    private fun begun(n: Now) {
        now = n
        films++
        seen = false
        shown = false
        declined = false
        next = null
        teaser = null
        controls.title = n.film.title
        controls.line = n.film.line
        controls.parts = if (n.own) n.parts else emptyList()
        controls.above = if (n.parts.isEmpty()) "" else n.called
        controls.below = if (telling.asks) "Ask, subtitles and more" else "Subtitles, sound and more"
        inside = null
        passed.clear()
        waved.clear()
        frames.begin(if (n.film.previews) ({ Previews.of(counter.ask("/watch/${Uri.encode(n.film.id)}/trickplay?file_id=${Uri.encode(n.film.file)}", "GET", null, n.person, n.proof), n.base) }) else null)
        lookout.begin(intent.getStringExtra(FACES).orEmpty())
        main.removeCallbacks(ahead)
        foreign = n.film.forced
        cue?.takeIf { it.attempt == n.attempt.id }?.words?.let { i -> n.plan.words.firstOrNull { it.index == i }.let { w -> if (w != null || i < 0) hand = Hand(whole(n), w?.id.orEmpty(), Wish.like(w)) } }
        chosen = words(n, heard(n))
        captions = null
        lines.clear()
        // Only these need asking for: everything else can be shown over the film as it is. If they're in the picture and nobody wants them, it's asked for without.
        val inside = chosen?.takeIf { it.burnt }?.id.orEmpty()
        if (n.plan.burnt != inside && n.plan.burnt != chosen?.id) other("track_change", n.plan.start + n.plan.offset, anyway = inside.isEmpty()) else show(n.plan, back = pressed > 0)
        if (theirs != n.person) { theirs = n.person; tastes = Tastes() }
        if (n.film.series.isNotEmpty() || mix != null) after(n)
        // They may have changed their mind on their phone since the last one.
        asks.execute {
            val t = runCatching { Tastes.of(liked { counter.ask(it, "GET", null, n.person, n.proof) }) }.onFailure { Log.w("Harbour", "How they like things: ${it.message}") }.getOrNull() ?: return@execute
            main.post { if (now === n) { tastes = t; tease() } }
        }
        main.removeCallbacks(report)
        main.postDelayed(report, EVERY)
        telling.begun()
    }

    private fun heard(n: Now) = n.film.sounds.getOrNull(n.plan.sound)?.language.orEmpty()
    private fun whole(n: Now) = n.film.series.ifEmpty { n.film.id }
    /** What they picked by hand, or else whatever suits what's [heard]. */
    private fun words(n: Now, heard: String): Words? {
        val h = hand?.takeIf { it.of == whole(n) } ?: return n.film.begin(n.plan.words, heard)
        if (h.wish.off) return null
        return n.plan.words.firstOrNull { it.id == h.id && !it.hopeless } ?: h.wish.from(n.plan.words) ?: n.film.begin(n.plan.words, heard)
    }

    private fun after(n: Now) {
        val m = mix
        asks.execute {
            val e = runCatching { following(n, m) }.onFailure { Log.w("Harbour", "What comes next: ${it.message}") }.getOrNull()
            main.post { if (now === n && mix === m) { next = e; tease() } }
        }
    }

    /** The picture of what comes next, out of focus if that's how they'd like it. Either can be known first. */
    private fun tease() { teaser = next?.let { e -> e.picture.takeIf { it.isNotEmpty() }?.let { Part("", 0.0, 0.0, if (e.unseen && tastes.veils) Veil.over(it) else it) } } }

    private fun following(n: Now, m: Shuffled?): Following.Episode? {
        val f = n.film
        if (m != null) return Following.shuffled(counter.ask("/shuffles/${Uri.encode(m.id)}?poster_width=${Frames.WIDE}&backdrop_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", "GET", null, m.person, m.proof), m.at, n.base, if (m.wide) emptyMap() else f.names)
        if (f.series.isEmpty()) return null
        fun season(s: Int) = counter.ask("/catalog/series/${Uri.encode(f.series)}/seasons/$s/episodes?still_width=${Frames.WIDE}", "GET", null, n.person, n.proof)
        Following.of(season(f.season), f.episode, n.base, f.names)?.let { return it }
        val all = counter.ask("/catalog/series/${Uri.encode(f.series)}/seasons", "GET", null, n.person, n.proof)
        return Following.season(all, f.season)?.let { s -> Following.of(season(s), 0, n.base, Series.list(all, f.title).associate { it.number to it.called }) }
    }

    /** The same film, or another, from [at]. */
    private fun again(film: String, at: Double?, file: String = now?.film?.file.orEmpty(), by: Left? = null) {
        val n = now
        val person = n?.person ?: by?.person ?: intent.getStringExtra(PERSON).orEmpty()
        // Somebody with a PIN has entered it already.
        val proof = if (n != null) n.proof else by?.proof
        controls.waiting = true
        engine()
        collect { counter.begin(film, person, at, proof, file).orEmpty() }
    }

    // Showing it.

    private fun engine(): ExoPlayer {
        player?.let { return it }
        picker = Picker(this)
        val p = make(this, picker, overture)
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

    /** Where it's to begin, until it's known where there are whole pictures, and how near one has to be. Otherwise it gets there by way of the last one, which can be ten seconds of film. */
    private var begin: Pair<Double, SeekParameters>? = null

    /** [back] has it begin a little before where they left it, to remind them. */
    private fun show(plan: Plan, back: Boolean = false) {
        val p = engine()
        controls.quality = if (Kit.young) emptyList() else plan.quality(now?.film?.sounds?.getOrNull(plan.sound))
        // The sound that comes with it is already the one asked for, unless the film is coming just as it is.
        picker.choose(if (plan.hls) -1 else plan.sound, now?.film?.sounds?.size ?: 0, if (plan.hls) "" else chosen?.track.orEmpty())
        chosen?.let { if (!it.burnt && it.id != plan.burnt && (it.track.isEmpty() || plan.hls)) fetch(it) }
        Tap.film = if (plan.hls) "" else plan.url
        val from = (plan.start - if (back && !plan.hls && plan.start > 90) 5 else 0).coerceAtLeast(0.0)
        begin = if (plan.hls || from == 0.0) null else from to if (back) SeekParameters(6_000_000, 4_000_000) else SeekParameters(5_000_000, 500_000)
        val mine = turn
        suit(plan.rate) {
            if (mine != turn || player !== p) return@suit
            p.setMediaItem(MediaItem.Builder().setUri(plan.url).apply { if (plan.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build(), (from * 1000).toLong())
            hold()
            sounds = false
            overture.ask()
            picker.hush(SystemClock.elapsedRealtime() < quiet)
            p.playWhenReady = !paused && !dark
            p.prepare()
        }
        main.removeCallbacks(tick)
        main.post(tick)
        main.post(controls::rehearse)
    }

    /** While it's [dark], has [light] come on as soon as it isn't. */
    private fun hold() {
        main.removeCallbacks(light)
        if (dark) main.postDelayed(light, maxOf(lit, quiet) - SystemClock.elapsedRealtime())
    }

    /**
     * On a box, a change of rate starts HDMI over, and its sound goes and comes back a second or two after the picture has. A film
     * that began in between would have nowhere to send its sound. So it's made ready without any meanwhile, and waits, as it does for a screen to light.
     */
    private inner class Cable : AudioDeviceCallback() {
        private val sound get() = getSystemService(AudioManager::class.java)
        private var watching = false
        private var out = false

        /** Before the change. A TV's own speakers don't come and go, so there's nothing to wait for there. */
        fun watch() {
            if (watching || sound.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none(::hdmi)) return
            watching = true
            out = false
            sound.registerAudioDeviceCallback(this, main)
        }

        /** The picture has changed, and the sound is next. */
        fun await() { if (watching) quiet = SystemClock.elapsedRealtime() + if (out) RETURNS else GOES }

        /** It's back, or there's no sense in waiting any longer. */
        fun rest() {
            quiet = 0
            if (::picker.isInitialized) picker.hush(false)
            if (!watching) return
            watching = false
            sound.unregisterAudioDeviceCallback(this)
        }

        override fun onAudioDevicesRemoved(gone: Array<AudioDeviceInfo>) {
            if (!watching || gone.none(::hdmi)) return
            out = true
            if (quiet > 0) { await(); hold() }
        }

        // This is also told of everything there already is, to begin with.
        override fun onAudioDevicesAdded(come: Array<AudioDeviceInfo>) {
            if (!watching || !out || come.none(::hdmi)) return
            val held = quiet > 0
            rest()
            if (!held) return
            hold()
            if (!dark) light.run()
        }

        private fun hdmi(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_HDMI
    }

    /** Stops waiting to hear that the screen has changed. */
    private var hearing: (() -> Unit)? = null

    /** Sets the TV to the film's own rate if it has one that suits, and then goes on. */
    private fun suit(rate: Double, then: () -> Unit) {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = d?.mode
        val modes = d?.supportedModes.orEmpty().filter { it.physicalWidth == mode?.physicalWidth && it.physicalHeight == mode.physicalHeight }
        // Some would rather the screen never blinked, and have told the TV so.
        val never = steady(this)
        val best = if (mode == null || never) null else Rates.best(rate, mode.refreshRate, modes.map { it.refreshRate })
        val to = modes.firstOrNull { it.refreshRate == best } ?: return then()
        var done = false
        val displays = getSystemService(DisplayManager::class.java)
        val hear = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) { if (d?.mode?.modeId == to.modeId) go() }
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            fun go() {
                if (done) return
                done = true
                hearing = null
                displays.unregisterDisplayListener(this)
                if (d?.mode?.modeId == to.modeId) cable.await() else cable.rest()
                then()
            }
        }
        displays.registerDisplayListener(hear, main)
        hearing = { displays.unregisterDisplayListener(hear) }
        cable.watch()
        window.attributes = window.attributes.apply { preferredDisplayModeId = to.modeId }
        main.postDelayed({ hear.go() }, 2_500)
    }

    /**
     * The film is there, a screen to see it on, and enough of it to go on from its first picture. One that only sits there looks
     * paused, so until then there's its name, and the line that says it's coming.
     */
    private fun raise() {
        if (!seen || shown || dark || player?.playbackState != Player.STATE_READY || leading()) return
        shown = true
        cued("started")
        now?.let { n ->
            if (pressed > 0) {
                val took = SystemClock.elapsedRealtime() - pressed
                note = "Played in Harbour, on screen after ${"%.1f".format(took / 1000.0)} s"
                steps += ", going $took ms"
            }
            Log.i("Harbour", "Film: $note ($steps). ${n.plan.way}, ${n.plan.why}: ${n.plan.picture}")
            pressed = 0
        }
        began = SystemClock.uptimeMillis()
        // The film speaks for itself, unless this is coming back to one.
        val opened = curtain.up
        curtain.lift()
        controls.quietly = false
        if (!opened || controls.up || paused) wake()
        quote()
        main.postDelayed(ahead, 15_000)
        if (lookout.on) { main.removeCallbacks(faces); main.postDelayed(faces, 4_000) }
    }

    /** The film is ready, and its first picture stays still while there's silence ahead of the sound. */
    private fun leading(): Boolean {
        if (!overture.owing || !sounds || paused || dark || player?.playbackState != Player.STATE_READY) return false
        if (!timed) { timed = true; main.postDelayed(enough, intent.getIntExtra(LEAD, 0) + LATE) }
        return true
    }

    /** That's over, or as good as. */
    private fun opens() {
        untimed()
        pace()
        raise()
        say()
    }

    private fun untimed() { timed = false; main.removeCallbacks(enough) }

    /** Whether there's a wait to be shown. */
    private fun pace() {
        val state = player?.playbackState ?: return
        controls.waiting = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE && now != null || leading()
    }

    private val settled = Runnable {
        val f = runCatching { player?.currentTracks?.groups?.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0) }.getOrNull()
        // Dolby Vision has a picture of its own, which no game has.
        if (f != null && f.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION && ColorInfo.isTransferHdr(f.colorInfo)) asks.execute { TvMode(applicationContext).run { load(); settle(bright = true) } }
    }

    private val watcher = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            if (seen) return
            seen = true
            // If a game left the TV with a picture for games, this is the first chance to put HDR's back.
            main.postDelayed(settled, 2_500)
            if (pressed > 0) steps += ", picture ${SystemClock.elapsedRealtime() - pressed} ms"
            raise()
        }

        override fun onTimelineChanged(all: Timeline, why: Int) {
            if (player?.isCurrentMediaItemSeekable != true) return
            begin?.let { (at, how) -> begin = null; if (!seen) seek(at, how) }
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width == 0 || size.height == 0 || stage.width == 0) return
            val shape = size.width * size.pixelWidthHeightRatio / size.height
            val w = minOf(stage.width.toFloat(), stage.height * shape)
            video.layoutParams = FrameLayout.LayoutParams(Math.round(w), Math.round(w / shape), Gravity.CENTER)
        }

        override fun onPlaybackStateChanged(state: Int) {
            pace()
            if (state == Player.STATE_READY) { misses = 0; raise() }
            if (state == Player.STATE_ENDED) ended()
            say()
        }

        override fun onPlayWhenReadyChanged(on: Boolean, why: Int) {
            // Another app took the sound, or the headphones came out.
            if (paused == on) { paused = !on; moved = false; if (!paused) telling.shut(); if (paused) controls.show(true) else wake(); watch(); quote() }
            controls.playing = !paused
            say()
        }

        override fun onTracksChanged(t: Tracks) {
            // Counted even while it's left out, as it is until HDMI is back.
            sounds = t.containsType(C.TRACK_TYPE_AUDIO)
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
            remote?.tell(playing())
            nearby?.say()
            strip.at(Parts.at(n.parts, at), at)
            offer(n, at)
            leaps(n, at)
            main.postDelayed(this, if (captions != null) 100 else 300)
        }
    }

    private fun offer(n: Now, at: Double) {
        // A shuffle was asked for here, so it goes on whatever they like the rest of the time.
        val e = next?.takeIf { mix != null || tastes.offers }
        val from = tastes.offer(n.film.credits, n.plan.length, goesOn)
        if (e == null || declined || n.plan.length <= 0 || at < from || controls.target != null || low || side.open) { controls.next = null; return }
        controls.next = e
        controls.nextIn = if (goesOn) ceil(n.plan.length - at).toInt().coerceAtLeast(1) else -1
    }
    private val goesOn get() = (mix != null || tastes.offers && tastes.goesOn) && untouched < ENOUGH && bedtime != LAST

    /** Offers to skip the intro as it begins, for a few seconds, and again if they skip about inside it. Or just does, if that's what they've told Silo they like. */
    private fun leaps(n: Now, at: Double) {
        val m = if (!seen || controls.waiting || controls.target != null || low || panel.open || side.open || controls.next != null) null else n.film.skippable(at, n.plan.length)
        if (m == null || m in waved || !tastes.skips.offers(m.kind)) { inside = null; controls.leap = ""; return }
        if (m !== inside) { inside = m; since = at }
        val what = when (m.kind) { Mark.Kind.RECAP -> "recap"; Mark.Kind.CREDITS -> "credits"; else -> "intro" }
        if (tastes.skips.byItself(m.kind) && passed.add(m)) { go(m.end, CLOSE); toast.say("Skipped the $what"); return }
        controls.leapEnds = since + 10
        controls.leap = if (at < since + 10) "Skip $what" else ""
    }

    /** Once the film has plenty in hand, the pictures round here are fetched, so the first look at them is instant. */
    private val ahead = object : Runnable {
        override fun run() {
            val n = now ?: return
            val p = player ?: return
            if (p.bufferedPosition - p.currentPosition < 10_000 && !paused) { main.postDelayed(this, 5_000); return }
            frames.ready(place(), listOfNotNull(teaser) + n.parts.drop(maxOf(0, Parts.at(n.parts, place()) - 1)).take(6))
        }
    }

    /** Everyone's face takes a few seconds to learn, the first time. So that's begun early, as soon as the film can spare it. */
    private val faces = object : Runnable {
        override fun run() {
            val n = now ?: return
            val p = player ?: return
            if (p.bufferedPosition - p.currentPosition < 10_000 && !paused) main.postDelayed(this, 2_000) else meet(n)
        }
    }

    // Telling Silo.

    private val report = object : Runnable {
        override fun run() {
            val n = now ?: return
            tell(n)
            main.postDelayed(this, EVERY)
        }
    }

    /** Gives where it said they are. */
    private fun tell(n: Now): Double {
        val at = place()
        val body = n.attempt.progress(at, paused)
        tells.execute {
            try { counter.ask("/playback/${n.plan.session}/progress", "POST", body, n.person, n.proof) } catch (e: HttpFailure) {
                main.post {
                    if (now !== n || gone) return@post
                    // It has forgotten us, so it's asked afresh. Or it was stopped on purpose, by someone else or for being left too long.
                    if (e.code == 404) again(n.film.id, place()) else if (e.code == 410) { note = "Silo stopped it"; toast.say("Silo stopped this film"); main.postDelayed({ if (now === n) leave() }, 2_500) }
                }
            }
        }
        return at
    }

    /** What there is to know of the film for [telling] its story. */
    private inner class Showing : Telling.Film {
        override val tale get() = now?.tale
        override val place get() = this@PlayerActivity.place()
        override val paused get() = this@PlayerActivity.paused
        override val reading get() = chosen?.parts == false
        override fun pause(on: Boolean) = this@PlayerActivity.pause(on)
        override fun tell() = now?.let { tell(it) } ?: place
        override fun told() { tells.submit {}.get() }
        override fun ask(of: Tale, path: String, body: JSONObject?, patience: Int) = counter.ask(path, if (body == null) "GET" else "POST", body, of.person, of.proof, patience = patience)
    }
    /** Nothing until there's a picture: that's when they'd have had something to miss. */
    private fun quote(after: Long = 0) { if (shown) telling.quote(after) else controls.said = emptyList() }

    private fun stop(n: Now, at: Double?, note: String) {
        val body = n.attempt.stop(at)
        val say = Runnable { runCatching { counter.over(n.plan.session, body, n.person, n.proof, note) } }
        // The answer can come after everything here has been put away, and that film still has to be stopped.
        if (tells.isShutdown) Thread({ say.run(); counter.close() }, "film over").start() else tells.execute(say)
    }

    // Silo's phone app, which can see what's on and have a say in it.

    private fun phones() {
        val name = intent.getStringExtra(PHONE).orEmpty()
        val person = intent.getStringExtra(PERSON).orEmpty()
        if (nearby == null && person.isNotEmpty()) nearby = Phones(counter, main, ::heard, ::asks).also(Phones::start)
        nearby?.say(true)
        remote?.close()
        remote = if (name.isEmpty() || person.isEmpty()) null else Remote(name, main, { path, body -> counter.ask(path, "POST", body, person, now?.proof) }, ::told, ::beside).also { r -> cue?.let { if (it.id.isNotEmpty()) r.knows(it.id) }; r.start() }
    }

    private fun playing(): Playing? = now?.takeIf { shown && player != null }?.let { n ->
        Playing(n.plan.session, n.film.id, place(), paused, SystemClock.elapsedRealtime(), if (n.plan.sound < 0) "" else "file:${n.film.file}:audio:${n.plan.sound}", chosen?.let { "file:${n.film.file}:subtitle:${it.index}" }.orEmpty())
    }

    /** How what was sent from the phone has gone. It's only said once. */
    private fun cued(how: String) { cue?.let { c -> cue = null; if (c.id.isNotEmpty()) remote?.answer(c.id, how, if (how == "started") playing() else null) } }

    // The same app on the home network, which was told about this film by the TV and not by Silo.

    /** Everything a phone nearby shows about what's on. */
    private fun heard(): JSONObject {
        val n = now
        val o = Nearby.state(n?.film?.id ?: intent.getStringExtra(FILM).orEmpty(), n?.film?.title ?: intent.getStringExtra(TITLE).orEmpty())
        o.put("person", n?.person ?: intent.getStringExtra(PERSON).orEmpty()).put("personName", intent.getStringExtra(NAME).orEmpty()).put("proof", n?.proof.orEmpty())
        (n?.film?.line ?: intent.getStringExtra(LINE).orEmpty()).let { if (it.isNotEmpty()) o.put("subtitle", it) }
        if (n == null) return o.put("isLoading", trouble.isEmpty()).also { if (trouble.isNotEmpty()) it.put("error", trouble) }
        val menu = films * 1_000
        next?.let { o.put("hasNextEpisode", true).put("nextEpisodeTitle", it.name.ifEmpty { it.number }) }
        o.put("sessionId", n.plan.session).put("isPlaying", !paused).put("isLoading", !shown).put("isBuffering", shown && controls.waiting)
            .put("currentTime", place().coerceAtLeast(0.0)).put("duration", n.plan.length)
            .put("audioTracks", JSONArray(n.film.sounds.map { Nearby.track("audio", menu + it.index, it.label, it.language) }))
            .put("subtitleTracks", JSONArray(n.plan.words.filter { !it.hopeless }.map { w -> Nearby.track("subtitle", menu + w.index, if (w.note.isEmpty()) w.name else "${w.name} (${w.note})", w.language) }))
        if (n.plan.sound >= 0) o.put("selectedAudioTrackId", menu + n.plan.sound)
        chosen?.let { o.put("selectedSubtitleTrackId", menu + it.index) }
        // What's offered on the screen just now.
        val m = inside?.takeIf { controls.leap.isNotEmpty() }
        val offered = listOfNotNull(m?.let { JSONObject().put("id", "skip:$menu:${it.start}").put("name", when (it.kind) { Mark.Kind.RECAP -> "skip_recap"; Mark.Kind.CREDITS -> "skip_credits"; else -> "skip_intro" }) },
            controls.next?.let { JSONObject().put("id", "next:$menu").put("name", "play_next") })
        return if (offered.isEmpty()) o else o.put("contextActions", JSONArray(offered))
    }

    /** Something a phone nearby asks for. Whether it could be done. */
    private fun asks(o: JSONObject): Boolean {
        if (o.optString("name") == "stop") { main.post(::leave); return true }
        val n = now ?: return false
        val menu = films * 1_000
        val track = if (o.isNull("trackId")) -1L else o.optLong("trackId", -1)
        untouched = 0
        when (o.optString("name")) {
            "play" -> if (paused) pause(false)
            "pause" -> if (!paused) pause(true)
            "play_pause" -> pause(!paused)
            "seek" -> go(o.optDouble("seconds", -1.0).takeIf { it >= 0 && it.isFinite() }?.coerceAtMost(n.plan.length.takeIf { it > 0 } ?: Double.MAX_VALUE) ?: return false)
            "select_audio_track" -> hear(n, n.film.sounds.firstOrNull { menu + it.index == track } ?: return false)
            "select_subtitle_track" -> if (track < 0) wear(n, null) else wear(n, n.plan.words.firstOrNull { menu + it.index == track && !it.hopeless } ?: return false)
            "play_next" -> { if (next == null) return false; playNext() }
            "context_action" -> {
                val id = o.optString("value")
                val m = inside?.takeIf { controls.leap.isNotEmpty() && id == "skip:$menu:${it.start}" }
                if (m != null) { controls.leap = ""; go(m.end, CLOSE) } else if (id == "next:$menu" && controls.next != null) playNext() else return false
            }
            else -> return false
        }
        return true
    }

    /** Something has been asked for from a phone. If it's for later, that's so all the screens do it at once. */
    private fun told(c: Command) {
        val r = remote ?: return
        val n = now
        val t = r.now()
        if (t != null && c.over(t)) return r.answer(c.id, "failed")
        if (c.action !in setOf("play", "pause", "seek", "stop", "yield")) return r.answer(c.id, if (c.joins) "declined" else "failed", null)
        if (n == null || c.session != n.plan.session) { r.answer(c.id, "failed", null); if (c.action == "stop" && cue != null) leave(); return }
        main.postDelayed({ if (now === n && remote === r) does(c, n, r) else r.answer(c.id, "failed", null) }, if (t == null || c.due == 0L) 0L else (c.due - t).coerceIn(0L, 15_000L))
    }

    private fun does(c: Command, n: Now, r: Remote) {
        untouched = 0
        when (c.action) {
            "play" -> if (paused) pause(false)
            "pause" -> if (!paused) pause(true)
            "seek" -> { val to = c.position ?: return r.answer(c.id, "failed"); go(to); return r.answer(c.id, "applied", playing()?.copy(position = to)) }
            else -> return yields(c, n, r)
        }
        r.answer(c.id, "applied", playing())
    }

    /** It goes on somewhere else, or not at all. Silo has to have been told where it got to before that's said to have happened. */
    private fun yields(c: Command, n: Now, r: Remote) {
        val at = Playing(n.plan.session, n.film.id, place(), true, SystemClock.elapsedRealtime())
        val body = n.attempt.stop(place())
        val said = note
        end(stops = false)
        tells.execute {
            val ok = runCatching { counter.ask("/playback/${Uri.encode(n.plan.session)}", "DELETE", body, n.person, n.proof) }.onFailure { Log.w("Harbour", "Stopping for a phone: ${it.message}") }.isSuccess
            runCatching { counter.over("", null, n.person, n.proof, said) }
            r.respond(r.body(c.id, if (ok) "ended" else "failed", at))
            main.post { if (now == null) leave() }
        }
    }

    /** Playing along with another screen, this started a little before or after it. Once or twice is enough to be near it, and then it's the others that keep to this. */
    private fun beside(all: Roster, got: Long) {
        val r = remote ?: return
        if (!joined || !shown || paused || controls.waiting || moves >= 3 || SystemClock.elapsedRealtime() - movedAt < 6_000) return
        val (lead, still) = r.now()?.let(all::leader) ?: return
        if (still || !Handset.adrift(place(), lead)) return
        moves++
        movedAt = SystemClock.elapsedRealtime()
        go(lead + .5, CLOSE)
    }

    /** Puts everything away and tells Silo where they got to, unless something else [stops] it. */
    private fun end(stops: Boolean = true) {
        val n = now
        val at = place()
        turn++
        telling.end()
        main.removeCallbacks(tick)
        main.removeCallbacks(report)
        main.removeCallbacks(settled)
        main.removeCallbacks(ahead)
        main.removeCallbacks(faces)
        main.removeCallbacks(light)
        untimed()
        main.removeCallbacks(peek)
        main.removeCallbacks(who)
        lookout.end()
        bill.here(emptyList())
        cable.rest()
        // Some decoders are slow to let go. That isn't something going wrong with the film.
        player?.removeListener(watcher)
        player?.release()
        player = null
        cued("failed")
        if (n != null && stops) stop(n, at, note + if (dropped > 0) ". $dropped frames missed" else "")
        now = null
        note = ""
        dropped = 0
        chosen = null
        captions = null
        lines.clear()
        inside = null
        controls.leap = ""
        strip.close()
        bill.close()
        panel.close()
        say()
    }

    private fun say() {
        remote?.tell(playing())
        nearby?.say()
        val s = session ?: return
        val n = now
        val state = if (n == null) PlaybackState.STATE_NONE else if (paused) PlaybackState.STATE_PAUSED else if (controls.waiting) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PLAYING
        s.setPlaybackState(PlaybackState.Builder().setState(state, (place() * 1000).toLong(), if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_SKIP_TO_NEXT).build())
        if (n != null) s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, n.film.title).putString(MediaMetadata.METADATA_KEY_ARTIST, n.film.plain).putLong(MediaMetadata.METADATA_KEY_DURATION, (n.plan.length * 1000).toLong()).build())
    }

    // Some other way.

    /** Asks the server to send the film differently. Played as it was until the answer comes, unless it has failed. If it can't be done, [undo] puts back what was changed for it, and with [anyway] it plays as it is. */
    private fun other(what: String, at: Double, sound: Int? = null, failure: String? = null, detail: String = "", anyway: Boolean = false, undo: () -> Unit = {}) {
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
                    anyway -> show(n.plan)
                    d is Decision.No -> if (failure == null && player?.playbackState == Player.STATE_READY) { undo(); controls.waiting = false; toast.say("Silo can't do that here") } else giveUp(d.message.ifEmpty { d.reason })
                    // The server has moved on from what we thought was so.
                    (result.exceptionOrNull() as? HttpFailure)?.code in listOf(404, 409, 410) -> again(n.film.id, at)
                    failure == null && player?.playbackState == Player.STATE_READY -> { undo(); controls.waiting = false; toast.say("Silo didn't answer") }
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

    /** There's no playing it. Says [why], for long enough to be read, and goes back. */
    private fun giveUp(why: String) {
        val n = now
        val person = n?.person ?: intent.getStringExtra(PERSON).orEmpty()
        val said = "It wouldn't play: $why"
        Log.w("Harbour", "Film: ${n?.film?.id ?: intent.getStringExtra(FILM)} given up on, because $why")
        note = said
        trouble = why.replaceFirstChar { it.uppercase() }
        if (n == null) tells.execute { runCatching { counter.over("", null, person, null, said) } }
        end()
        controls.waiting = false
        curtain.busy = false
        toast.say(why.replaceFirstChar { it.uppercase() })
        // Unless something else has been chosen by then.
        val mine = turn
        main.postDelayed({ if (mine == turn) leave() }, 3_500)
    }

    // What they do.

    /** Not [missed] when it was only paused for a moment: the sound system is still awake, and there's nothing to say again. */
    private fun pause(on: Boolean, missed: Boolean = true) {
        val n = now ?: return
        if (on && !paused) moved = false
        if (!on && paused && missed) over(n)
        paused = on
        if (!on) telling.shut()
        player?.playWhenReady = !on && !dark
        controls.playing = !on
        // Paused part way through that, it begins again when they carry on.
        if (timed) { untimed(); pace() }
        if (leading()) controls.waiting = true
        wake()
        watch()
        quote()
        tell(n)
        say()
    }

    /**
     * For sound systems that miss the first words after a pause: silence for it to wake up to, and then on from where it stopped.
     * Where the sound can't have that, it's back over the last few seconds instead, unless they've been choosing where to be.
     */
    private fun over(n: Now) {
        if (overture.on && overture.able) return overture.ask()
        val to = (place() - rewind).coerceAtLeast(0.0)
        if (rewind <= 0 || moved || controls.target != null || !n.plan.reaches(to)) return
        lines.clear()
        // Near enough is still quicker than exact, but never so near to where they were that it was for nothing. The largest films
        // take as long to fetch as to watch some of it again, so they go back to wherever there's a whole picture.
        seek(to - n.plan.offset, if (Tap.whole > LARGE * n.plan.length) SeekParameters(8_000_000, 1_500_000) else SeekParameters(2_000_000, 0))
    }

    /** The controls come up, and go again once nobody needs them. */
    private fun wake() {
        if (!panel.open && !side.open && !low) controls.show(true)
        main.removeCallbacks(settle)
        main.postDelayed(settle, 4_000)
        main.removeCallbacks(restful)
        awake(true)
        // Left paused, the screen may rest like any other.
        if (paused) main.postDelayed(restful, 10 * 60_000)
    }
    private val settle = Runnable { if (!paused && seen && controls.target == null) controls.show(false) }
    private val restful = Runnable { if (paused) awake(false) }

    /** Android lays the whole window out again whenever it's told this, even if it was so already. On a slow TV that is several frames. */
    private fun awake(on: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if ((window.attributes.flags and flag != 0) != on) window.setFlags(if (on) flag else 0, flag)
    }

    /** Shows where it would go, and goes once they stop. */
    private fun skip(forward: Boolean, repeats: Int) {
        val n = now ?: return
        telling.shut()
        strip.close()
        bill.close()
        controls.target = Skip.to(controls.target ?: place(), forward, repeats, n.plan.length, if (forward) tastes.on else tastes.back)
        wake()
        main.removeCallbacks(land)
        main.postDelayed(land, 550)
    }
    private val land = Runnable { controls.target?.let(::go) }

    private fun seek(to: Double, how: SeekParameters) { player?.run { setSeekParameters(how); seekTo((to * 1000).toLong()) } }

    /** [how] near is near enough. */
    private fun go(to: Double, how: SeekParameters = NEAR) {
        val n = now ?: return
        telling.shut()
        begin = null
        main.removeCallbacks(land)
        controls.target = null
        moved = true
        frames.forget()
        declined = false
        lines.clear()
        controls.at(to, n.plan.length, 0.0)
        if (n.plan.reaches(to)) seek(to - n.plan.offset, how) else other("seek_reanchor", to)
        wake()
        main.postDelayed({ if (now === n) tell(n) }, 1_000)
        // Once it's where it's going to be, which isn't quite where it was sent.
        quote(700)
    }

    private fun ended() {
        if (next != null && !declined && goesOn) playNext() else leave()
    }

    private fun playNext() {
        val n = now ?: return
        val e = next ?: return
        untouched++
        steps = "next"
        end()
        val line = if (e.film) e.number else e.line
        // Out of a whole library, it's something else altogether.
        if (e.title.isNotEmpty() && mix?.wide == true && e.title != n.film.title) becomes(e.title, line, e.logo)
        intent.putExtra(FILM, e.id)
        opening(e.title.ifEmpty { n.film.title }, line)
        val m = mix ?: return collect { counter.begin(e.id, n.person, null, n.proof).orEmpty() }
        collect {
            runCatching { counter.ask("/shuffles/${Uri.encode(m.id)}/advance", "POST", JSONObject().put("from_content_id", m.at), m.person, m.proof) }.onFailure { Log.w("Harbour", "Shuffle: ${it.message}") }
            m.at = e.id
            counter.begin(e.id, n.person, 0.0, n.proof).orEmpty()
        }
    }

    /** On, from the end of this one, or off again. */
    private fun shuffle(n: Now) {
        next = null
        teaser = null
        controls.next = null
        if (mix != null) { inOrder(); after(n); return toast.say("Shuffle off") }
        asks.execute {
            val m = runCatching { counter.ask("/shuffles", "POST", Mix("series", n.film.series).ask(), n.person, n.proof).getString("id") }.onFailure { Log.w("Harbour", "Shuffle: ${it.message}") }.getOrNull()
                ?.let { Shuffled(it, n.person, n.proof, n.film.id) }
            main.post { if (now === n) { mix = m; after(n); toast.say(if (m == null) "Silo didn't answer" else "Shuffle on") } }
        }
    }

    private fun inOrder() {
        val m = mix ?: return
        mix = null
        if (!tells.isShutdown) tells.execute { runCatching { counter.ask("/shuffles/${Uri.encode(m.id)}", "DELETE", null, m.person, m.proof) } }
    }

    // Its chapters.

    private fun parts() {
        val n = now ?: return
        if (n.parts.isEmpty()) return wake()
        panel.close()
        val at = place()
        strip.show(n.parts, n.called, Parts.at(n.parts, at), at)
        bill.close()
        folds()
        meet(n)
    }
    private fun folds() { main.removeCallbacks(fold); main.postDelayed(fold, 20_000) }
    private val fold: Runnable = Runnable { if (panel.open) folds() else { strip.close(); bill.close() } }
    /** Something is along the bottom of the film. */
    private val low get() = strip.open || bill.open

    // Who's in it.

    /** For a show it's the same for every episode, so it's only asked once. */
    private var cast: Pair<String, List<Actor>>? = null
    private var meeting = ""
    /** Whoever is in the scene when it's paused is found out there and then, so it's known by the time anyone asks. Once the controls are up, as copying the screen would make them stutter. */
    private fun watch() {
        main.removeCallbacks(who)
        if (!lookout.on) return
        if (paused) main.postDelayed(who, 400) else if (!bill.open) lookout.forget()
    }
    private val who = Runnable { val n = now; if (n != null && seen && lookout.on) { meet(n); lookout.look(place()) } }

    /** Keeps an eye on the film, but never while something of ours is moving. */
    private val peek: Runnable = object : Runnable {
        override fun run() {
            if (now == null) return
            val busy = SystemClock.uptimeMillis() - touchedAt < 700
            if (seen && !paused && !controls.waiting && !curtain.up && !busy) lookout.glimpse(place())
            main.postDelayed(this, if (busy) 800 else Lookout.EVERY)
        }
    }
    private var touchedAt = 0L

    private fun known(n: Now) = cast?.takeIf { it.first == n.film.series.ifEmpty { n.film.id } }?.second

    /** Finds out who's in it, the first time they look as if they might want to know. */
    private fun meet(n: Now) {
        strip.above = if (known(n).isNullOrEmpty()) "" else CAST
        val of = n.film.series.ifEmpty { n.film.id }
        known(n)?.let { return learn(it) }
        if (meeting == of) return
        meeting = of
        asks.execute {
            val all = runCatching { counter.faces(of, n.person, n.proof) }.getOrNull()
            main.post {
                if (meeting == of) meeting = ""
                if (now?.let { it.film.series.ifEmpty { it.film.id } } != of) return@post
                if (all != null) cast = of to all
                strip.above = if (all.isNullOrEmpty()) "" else CAST
                if (all != null) learn(all)
                bill.fill(all.orEmpty(), if (all == null) "Silo isn't answering" else "Silo doesn't know who's in this")
            }
        }
    }

    /** Those there may be to recognise, the first time they're known of for this film. */
    private fun learn(all: List<Actor>) {
        if (!lookout.on || learnt === now) return
        learnt = now
        if (lookout.meet(all)) { main.removeCallbacks(peek); main.post(peek) }
    }
    private var learnt: Now? = null

    private fun cast() {
        val n = now ?: return
        // If it was paused here that's known already, and this does nothing.
        if (lookout.on) { lookout.fresh(place()); main.removeCallbacks(who); main.postDelayed(who, 250) }
        if (intent.getBooleanExtra(KNOWN, false)) frames.near(Wanted.PICTURES)
        bill.show(known(n), if (n.parts.isEmpty()) "" else n.called)
        panel.close()
        strip.close()
        folds()
        meet(n)
        if (known(n)?.isEmpty() == true) bill.fill(emptyList(), "Silo doesn't know who's in this")
    }

    private fun others(n: Now, of: Actor) {
        val known = intent.getBooleanExtra(KNOWN, false)
        bill.ask(of, known)
        if (known) frames.near(Wanted.PICTURES)
        // Not behind anything else, as it goes further than Silo and may take a moment.
        if (known) Thread({
            val shown = runCatching { counter.known(of, n.film.id, n.film.series, n.person, n.proof) }.getOrNull()
            main.post { if (now === n) bill.answer(of, shown, if (shown == null) "Silo isn't answering" else "Nothing else with them in your library") }
        }, "known for").start()
        else asks.execute {
            val all = runCatching { counter.others(of.id, n.person, n.proof) }.getOrNull()
            main.post { if (now === n) bill.answer(of, Cast.others(all.orEmpty(), n.film.id, n.film.series), if (all == null) "Silo isn't answering" else "Nothing else with them in your library") }
        }
    }

    private fun about(card: Card) {
        val f = card.silo ?: return
        panel.show("other", card.title, listOf(
            Choice("watch", "Watch it now", if (card.position > 0) "Resumes where you were" else "Your place here is kept"),
            Choice("want", if (f.listed) "Remove from your watchlist" else "Add to your watchlist")))
    }

    /** Something that isn't here: what it is, and asking for it. Up at once with what's known already, and what Silo says arrives in place. */
    private fun lacking(n: Now, r: Role) {
        val year = if (r.year > 0) "${r.year} \u00b7 " else ""
        fun say(all: List<Choice>, lead: String = "Not in your library") = panel.show("lack", r.title, all, lead = year + lead, about = r.about)
        val whole = Choice("ask", if (r.series) "Request all of it" else "Request it", WHEN)
        if (!bill.asks) return say(emptyList())
        // Which series of a show there are isn't known yet, and a button that changed under a thumb could ask for the wrong thing.
        say(if (r.series) emptyList() else listOf(whole))
        Thread({
            val w = runCatching { Wanted.detail(counter.ask("/requests/detail/${if (r.series) "series" else "movie"}/${r.tmdb}", "GET", null, n.person, n.proof), LocalDate.now()) }.onFailure { Log.w("Harbour", "Whether it can be asked for: ${it.message}") }.getOrNull()
            main.post {
                if (now !== n || panel.kind != "lack" || bill.role?.key != r.key) return@post
                val left = w?.left.orEmpty().map { it.number }
                when {
                    w == null -> if (r.series) say(listOf(whole))
                    w.library.isNotEmpty() -> Card("silo:${w.library}", CardKind.TITLE, r.title, "Silo", if (r.year > 0) "${r.year}" else "", target = if (r.series) "" else w.library, silo = SiloFacts(w.library, w.type, if (r.series) w.library else "")).let { bill.found(r, it); about(it) }
                    w.coming -> say(emptyList(), "Requested \u00b7 ${w.going(System.currentTimeMillis())}")
                    !w.can -> say(emptyList(), w.refusal)
                    left.size == 1 -> say(listOf(Choice("ask:${left[0]}", "Request series ${left[0]}", WHEN)))
                    left.size > 1 -> say(listOf(Choice("ask:${left[0]}", "Request series ${left[0]}", WHEN), Choice("ask:${left.joinToString(",")}", if (left.size < w.parts.size) "Request the other ${left.size}" else "Request all ${left.size}")))
                    r.series -> say(listOf(whole))
                }
            }
        }, "looking further").start()
    }

    private fun ask(n: Now, r: Role, series: String) {
        toast.say("Asking for ${r.title}")
        tells.execute {
            val why = runCatching { counter.wish(r.wish().ask(series.split(',').mapNotNull(String::toIntOrNull)), n.person, n.proof) }.getOrDefault("Harbour isn't answering")
            main.post { toast.say(why ?: "Requested. You'll be told when it's here") }
        }
    }

    private fun want(n: Now, card: Card) {
        val f = card.silo ?: return
        val on = !f.listed
        bill.swap(card.copy(silo = f.copy(listed = on)))
        tells.execute {
            val ok = runCatching { counter.ask("/watchlist/${Uri.encode(f.id)}", if (on) "PUT" else "DELETE", null, n.person, n.proof) }.isSuccess
            main.post { if (!ok) bill.swap(card); toast.say(if (!ok) "Silo didn't agree to that" else if (on) "Added to your watchlist" else "Removed from your watchlist") }
        }
    }

    /** Something else altogether, in place of this. */
    private fun instead(n: Now, card: Card) {
        end()
        inOrder()
        untouched = 0
        paused = false
        pressed = SystemClock.elapsedRealtime()
        steps = "chosen"
        intent = Intent(intent).putExtra(TITLE, card.title).putExtra(LINE, card.meta).putExtra(LOGO, card.logo).putExtra(BEHIND, emptyArray<String>()).putExtra(FILM, card.target.ifEmpty { card.silo?.id.orEmpty() })
        look(intent)
        opening(card.title, card.meta)
        val f = card.silo
        collect { counter.begin(card.target.ifEmpty { f?.id.orEmpty() }, n.person, null, n.proof, show = card.target.isEmpty()).orEmpty() }
    }

    // Sound and subtitles.

    private fun menu(at: String = "") {
        val n = now ?: return
        strip.close()
        bill.close()
        meet(n)
        val all = listOfNotNull(
            if (n.parts.isEmpty()) null else Choice("parts", n.called),
            if (known(n)?.isEmpty() == true) null else Choice("cast", CAST),
            if (telling.asks) Choice("ask", "Ask about the story") else null,
            if (telling.recaps(place())) Choice("recap", "Catch me up") else null,
            Choice("words", "Subtitles", chosen?.name ?: "Off"),
            if (n.film.sounds.size > 1) Choice("sound", "Sound", n.film.sounds.getOrNull(n.plan.sound)?.brief.orEmpty()) else null,
            if (n.film.versions.size > 1) Choice("version", "Version", n.film.versions.firstOrNull { it.file == n.film.file }?.label.orEmpty()) else null,
            next?.let { Choice("next", if (it.film) "Next film" else "Next episode", it.name.ifEmpty { it.number }) },
            if (n.film.series.isEmpty() && mix == null) null else Choice("shuffle", "Shuffle", if (mix == null) "Off" else "On"),
            Choice("sleep", "Sleep timer", if (bedtime == 0L) "Off" else if (bedtime == LAST) "Last one" else "${(bedtime - SystemClock.elapsedRealtime() + 59_999) / 60_000} min left"),
            Choice("start", "From the beginning"))
        panel.show("menu", "", all, all.indexOfFirst { it.id == at }.coerceAtLeast(0))
    }

    /** The ones there are, to choose from. The remote's own button for it goes [straight] there, and with none of them says so. */
    private fun subtitles(n: Now, straight: Boolean = false) {
        val all = Words.offered(n.plan.words, Locale.getDefault().language)
        telling.shut()
        strip.close()
        bill.close()
        if (straight && all.isEmpty()) { panel.close(); return toast.say("No subtitles") }
        panel.show("words", "Subtitles", listOf(Choice("", "Off", on = chosen == null)) + all.map { Choice(it.id, it.name, it.note, on = it.id == chosen?.id) }, all.indexOfFirst { it.id == chosen?.id } + 1)
    }

    private fun picked(c: Choice) {
        val n = now ?: return
        when (panel.kind) {
            "menu" -> when (c.id) {
                "parts" -> parts()
                "cast" -> cast()
                "ask" -> { telling.ask(); panel.close() }
                "recap" -> { telling.recap(); panel.close() }
                "version" -> panel.show("version", "Version", n.film.versions.map { Choice(it.file, it.label, on = it.file == n.film.file) }, n.film.versions.indexOfFirst { it.file == n.film.file })
                "sleep" -> panel.show("sleep", "Sleep timer", listOf(Choice("0", "Off", on = bedtime == 0L), Choice("$LAST", END, on = bedtime == LAST)) + listOf(15, 30, 45, 60, 90).map { Choice("$it", "In $it minutes", on = false) })
                "words" -> subtitles(n)
                "sound" -> panel.show("sound", "Sound", n.film.sounds.map { Choice("${it.index}", it.label, on = it.index == n.plan.sound) }, n.plan.sound)
                "next" -> playNext()
                "shuffle" -> { panel.close(); shuffle(n) }
                "start" -> { panel.close(); go(0.0) }
            }
            "lack" -> bill.role?.let { panel.close(); ask(n, it, c.id.substringAfter(':', "")) }
            "other" -> bill.film?.let { panel.close(); if (c.id == "watch") instead(n, it) else want(n, it) }
            "words" -> { panel.close(); wear(n, n.plan.words.firstOrNull { it.id == c.id }) }
            "version" -> { panel.close(); if (c.id != n.film.file) version(n, c.id) }
            "sleep" -> { panel.close(); sleep(c.id.toLong()) }
            "sound" -> { panel.close(); n.film.sounds.getOrNull(c.id.toInt())?.let { hear(n, it) } }
        }
    }

    /** Another cut of the same film, from the same place. */
    private fun version(n: Now, file: String) {
        val at = place()
        val line = controls.line
        end()
        opening(n.film.title, line)
        collect { counter.begin(n.film.id, n.person, at, n.proof, file).orEmpty() }
    }

    private fun sleep(minutes: Long) {
        main.removeCallbacks(night)
        bedtime = if (minutes <= 0) minutes else SystemClock.elapsedRealtime() + minutes * 60_000
        if (minutes > 0) main.postDelayed(night, minutes * 60_000)
        toast.say(if (minutes == 0L) "Sleep timer off" else if (minutes == LAST) "Stopping at the end of this" else "Stopping in $minutes minutes")
    }
    /** Paused, so the place is kept, and the TV is left to rest as it would with nothing on. */
    private val night = Runnable {
        // Between one episode and the next. It's as late as it was, so the next one doesn't get far.
        if (now == null) return@Runnable late()
        bedtime = 0
        if (!paused) pause(true)
        main.removeCallbacks(restful)
        awake(false)
    }

    private fun late() { main.postDelayed(night, 1_000) }

    private fun wear(n: Now, w: Words?) {
        val was = chosen
        if (w?.id == was?.id) return
        val had = Triple(hand, was, captions)
        // They wouldn't come, so what there was before is what there is.
        val undo = {
            if (now === n) {
                hand = had.first; chosen = had.second; captions = had.third
                picker.choose(if (n.plan.hls) -1 else n.plan.sound, n.film.sounds.size, if (n.plan.hls) "" else was?.track.orEmpty())
                quote()
            }
        }
        hand = Hand(whole(n), w?.id.orEmpty(), Wish.like(w))
        chosen = w
        captions = null
        lines.clear()
        picker.choose(if (n.plan.hls) -1 else n.plan.sound, n.film.sounds.size, if (n.plan.hls) "" else w?.track.orEmpty())
        // Into the picture or out of it is a different picture.
        if (w?.burnt == true || n.plan.burnt.isNotEmpty()) other("track_change", place(), undo = undo) else if (w != null && (w.track.isEmpty() || n.plan.hls)) fetch(w, undo)
        quote()
        val body = remember(n, was, w) ?: return
        tells.execute { runCatching { counter.ask("/subtitle-prefs/${Uri.encode(n.film.series)}", "PUT", body, n.person, n.proof) }.onFailure { Log.w("Harbour", "Remembering subtitles: ${it.message}") } }
    }

    /**
     * What Silo should know for another day, now that they've changed from [was] to [w]. Subtitles for a show in their own language are
     * for now, and not for every time it's on. All that's kept of those is whether the foreign parts come on by themselves.
     */
    private fun remember(n: Now, was: Words?, w: Words?): JSONObject? {
        if (n.film.series.isEmpty()) return null
        val unwanted = w == null && was?.parts == true && foreign
        val wanted = w?.parts == true && !foreign
        if (unwanted || wanted) foreign = wanted
        val body = JSONObject().put("subtitle_track_index", w?.index ?: -1)
        if (unwanted || wanted) body.put("show_forced_subtitles", wanted)
        if (n.film.theirs(heard(n))) return body.takeIf { unwanted || wanted }
        body.put("subtitle_mode", if (w == null) "off" else "always").put("subtitle_language", w?.language.orEmpty())
        if (w != null) body.put("track_signature", JSONObject().put("codec", w.codec).put("forced", w.forced).put("hearing_impaired", w.deaf).put("label", w.title).put("language", w.language).put("source", if (w.embedded) "embedded" else "external"))
        return body
    }

    private fun fetch(w: Words, undo: () -> Unit = { chosen = null }) = asks.execute {
        val c = runCatching { Captions.of(Net.text(w.url)) }.onFailure { Log.w("Harbour", "Subtitles: ${it.message}") }.getOrNull()
        main.post {
            if (chosen?.id != w.id) return@post
            val n = now
            if (c == null || c.size == 0) { undo(); toast.say("Those subtitles wouldn't load") }
            // They came on by themselves for the foreign parts, and it's all of it.
            else if (n != null && hand?.of != whole(n) && n.film.theirs(heard(n)) && n.film.mistaken(w, n.plan.words, c.size, n.plan.length)) { chosen = null; Log.i("Harbour", "Subtitles marked as foreign parts, with ${c.size} lines") }
            else captions = c
        }
    }

    private fun hear(n: Now, s: Sound) {
        if (s.index == n.plan.sound) return
        // In another language they may want subtitles, or no longer need them.
        val had = chosen to captions
        val next = words(n, s.language)
        if (next?.id != had.first?.id) { chosen = next; captions = null; lines.clear() }
        other("track_change", place(), sound = s.index, undo = { if (now === n) { chosen = had.first; captions = had.second } })
        quote()
        if (n.film.series.isNotEmpty()) tells.execute {
            val body = JSONObject().put("audio_track_index", s.index).put("audio_language", s.language)
                .put("track_signature", JSONObject().put("codec", s.codec).put("channels", s.channels).put("language", s.language).put("title", s.title).put("default", s.preset))
            runCatching { counter.ask("/audio-prefs/${Uri.encode(n.film.series)}", "PUT", body, n.person, n.proof) }.onFailure { Log.w("Harbour", "Remembering the sound: ${it.message}") }
        }
    }

    /** Back from a list to the one before it. */
    private fun out() { if (panel.kind == "menu" || panel.kind == "other" || panel.kind == "lack") panel.close() else menu(panel.kind) }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val once = down && e.repeatCount == 0
        val dir = direction(e.keyCode)
        val back = e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE
        reader.look()
        if (down) touchedAt = SystemClock.uptimeMillis()
        if (once) { holding = false; flipped = false; untouched = 0; if (!back) { touched = true; now?.let { Tap.ready(it.base) } } }
        when {
            side.open && telling.key(e) -> if (once && side.open) wake()
            back -> if (!down) when {
                panel.open -> out()
                strip.open -> strip.close()
                bill.open -> if (!bill.back()) bill.close()
                controls.target != null -> { main.removeCallbacks(land); controls.target = null; frames.forget(); wake() }
                controls.next != null -> { declined = true; controls.next = null }
                // In the first few seconds they've seen it's the wrong one. One press is enough then.
                controls.leap.isNotEmpty() && (touched || SystemClock.uptimeMillis() - began > 5_000) -> { inside?.let(waved::add); controls.leap = "" }
                controls.up && !paused && touched -> controls.show(false)
                else -> { nearby?.back(); leave() }
            }
            panel.open && dir != null -> if (down) { if (dir == Dir.UP || dir == Dir.DOWN) panel.move(dir) else if (once && dir == Dir.LEFT) out() }
            panel.open && e.keyCode in OK -> if (once) panel.picked?.let(::picked)
            strip.open && (dir != null || e.keyCode in OK) -> if (down) {
                folds()
                if (dir == Dir.LEFT || dir == Dir.RIGHT) strip.move(dir == Dir.RIGHT)
                else if (once && dir == Dir.DOWN) strip.close()
                else if (once && dir == Dir.UP) { if (now?.let(::known)?.isEmpty() != true) cast() }
                else if (once && dir == null) strip.picked?.let { strip.close(); go(it.start, CLOSE); if (paused) pause(false) }
            }
            bill.open && (dir != null || e.keyCode in OK) -> if (down) {
                folds()
                if (dir == Dir.LEFT || dir == Dir.RIGHT) bill.move(dir == Dir.RIGHT)
                else if (once && dir == Dir.DOWN) { if (!bill.back()) { if (now?.parts.isNullOrEmpty()) bill.close() else parts() } }
                else if (once && dir == null) now?.let { n ->
                    val f = bill.face
                    val r = bill.role
                    if (f != null) others(n, f) else if (r == null || r.card != null) bill.film?.let(::about) else if (r.all.isNotEmpty()) bill.enter(r) else lacking(n, r)
                }
            }
            dir == Dir.LEFT || dir == Dir.RIGHT -> if (down) skip(dir == Dir.RIGHT, e.repeatCount)
            dir == Dir.UP -> if (once) parts()
            dir == Dir.DOWN -> if (once) menu()
            e.keyCode in OK -> if (!once) { if (down && holding && (e.isLongPress || e.eventTime - e.downTime >= HOLD_MS)) held() } else when {
                controls.target != null -> land.run()
                controls.next != null && !paused -> playNext()
                controls.leap.isNotEmpty() && !paused -> inside?.let { controls.leap = ""; go(it.end, CLOSE) }
                // The first press shows what's on and how far along it is. The next, while that's up, pauses.
                controls.up || paused -> { holding = true; flipped = true; pause(!paused) }
                else -> { holding = true; wake() }
            }
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || e.keyCode == KeyEvent.KEYCODE_SPACE -> if (once) pause(!paused)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY -> if (once) pause(false)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE -> if (once) pause(true)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_STOP -> if (once) { nearby?.back(); leave() }
            e.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || e.keyCode == KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> if (down) skip(true, e.repeatCount)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || e.keyCode == KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> if (down) skip(false, e.repeatCount)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT -> if (once) playNext()
            // Straight to them, as it is for a channel.
            e.keyCode == KeyEvent.KEYCODE_CAPTIONS -> if (once) { if (panel.kind == "words") panel.close() else now?.let { subtitles(it, straight = true) } }
            e.keyCode == KeyEvent.KEYCODE_MENU || e.keyCode == KeyEvent.KEYCODE_INFO -> if (once) { if (panel.open) panel.close() else menu() }
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<out String>, answers: IntArray) {
        super.onRequestPermissionsResult(request, names, answers)
        telling.allowed(answers)
    }

    /** OK is down, and hasn't done anything that holding it would be odd after. */
    private var holding = false
    /** That same press paused it, or set it going again. */
    private var flipped = false

    /** OK held: everything else there is, as it is for a channel. What the press did as it went down is taken back. */
    private fun held() {
        holding = false
        // If it was paused to begin with, it has already gone back over the last few seconds, and once is enough.
        if (flipped) { pause(!paused, missed = false); moved = true }
        menu()
    }

    /** Chooses tracks by which they are in the file. Its own choices go by language, which can't tell a film from its commentary. */
    internal class Picker(context: Context) : DefaultTrackSelector(context) {
        @Volatile private var sound = -1
        @Volatile private var sounds = 0
        @Volatile private var words = ""
        @Volatile internal var hushed = false
            private set

        // Sound that can't be played is left out, and stays out unless this looks again. HDMI can be gone for a moment, and take what the TV can play with it.
        init { setParameters(buildUponParameters().setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true)) }

        /** Leaves the sound out for now. It's still fetched with the rest, so it's there at once when it's wanted. */
        fun hush(on: Boolean) {
            if (on == hushed) return
            hushed = on
            invalidate()
        }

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
                    C.TRACK_TYPE_AUDIO -> if (hushed) picks[r] = null else if (groups.length == sounds && sound in 0 until groups.length && info.getTrackSupport(r, sound, 0) == C.FORMAT_HANDLED) picks[r] = ExoTrackSelection.Definition(groups[sound], 0)
                    C.TRACK_TYPE_TEXT -> picks[r] = (0 until groups.length).map(groups::get).firstOrNull { words.isNotEmpty() && it.getFormat(0).id == words }?.let { ExoTrackSelection.Definition(it, 0) }
                }
            }
            return picks
        }
    }

    /**
     * Subtitles are read as they're shown, and only the ones chosen. Left to itself the player reads all of them as the film
     * arrives, and where they are pictures it packs every one of every language away again: four seconds' work after a skip.
     */
    private class Machinery(context: Context, private val overture: Overture) : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, float: Boolean, params: Boolean): AudioSink? = super.buildAudioSink(context, float, params)?.let(overture::before)

        override fun buildTextRenderers(context: Context, output: TextOutput, looper: Looper, mode: Int, out: ArrayList<Renderer>) {
            super.buildTextRenderers(context, output, looper, mode, out)
            @Suppress("DEPRECATION") out.filterIsInstance<TextRenderer>().forEach { it.experimentalSetLegacyDecodingEnabled(true) }
        }
    }

    companion object {
        /** Tests have one that only pretends. */
        internal var make: (Context, DefaultTrackSelector, Overture) -> ExoPlayer = { context, picker, overture ->
            ExoPlayer.Builder(context, Machinery(context, overture).setEnableDecoderFallback(true))
                .setTrackSelector(picker)
                // Enough for a few seconds of the largest films, and never most of the memory there is.
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, 1_000, 3_000).setTargetBufferBytes(minOf(96L shl 20, Runtime.getRuntime().maxMemory() / 2).toInt()).build())
                .setMediaSourceFactory(DefaultMediaSourceFactory(Tap.Factory, Mkv.Kinds()).apply { @Suppress("DEPRECATION") experimentalParseSubtitlesDuringExtraction(false) })
                .setAudioAttributes(Talents.FILM, true)
                .setHandleAudioBecomingNoisy(true)
                // Near enough is quicker than exact.
                .setSeekParameters(NEAR)
                .build()
        }

        /** As long as it takes everywhere else. */
        private const val HOLD_MS = 500L
        /** Whole pictures are up to ten seconds apart, and going to one is far quicker than going between them. */
        private val NEAR = SeekParameters(5_000_000, 5_000_000)
        /** For somewhere in particular. */
        private val CLOSE = SeekParameters(2_000_000, 1_000_000)
        /** In bytes a second. Nearly all that Wi-Fi can manage, on some TVs. */
        private const val LARGE = 2_500_000
        private const val ASKED = "asked"
        /** Where they were, for Android to keep. */
        private const val LEFT = "left"
        private const val FILM = "film"
        private const val SERVER = "server"
        private const val PERSON = "person"
        private const val TITLE = "title"
        private const val LINE = "line"
        private const val CHILD = "child"
        private const val NAME = "name"
        private const val AVATAR = "avatar"
        private const val PICTURE = "picture"
        private const val LOGO = "logo"
        private const val PRESSED = "pressed"
        private const val REWIND = "rewind"
        private const val LEAD = "lead"
        private const val BEHIND = "behind"
        /** For a card that turned the TV on: when there will be a screen to see it on, by the clock that counts from when the TV started. */
        const val LIT = "lit"
        /** And that nobody was watching anything before it. */
        const val ALONE = "alone"
        /** Where Immich's face matcher is. */
        private const val FACES = "faces"
        /** What a phone calls this TV, if Silo lets them have a say. And what a phone sent, if that's why this has opened. */
        const val PHONE = "phone"
        const val CUE = "cue"
        /** Whether to say what people are known for, and not only what's here. */
        private const val KNOWN = "known"
        /** What Silo can tell them of the story. */
        private const val STORY = "story"
        private const val WHEN = "You'll be told when it's here"
        /** How long HDMI's sound may take to go, once the picture has changed, and then to come back. */
        private const val GOES = 2_000L
        private const val RETURNS = 4_000L
        /** How much longer than it should take the silence before the sound may be. */
        private const val LATE = 2_000L
        /** How often Silo hears where they've got to. */
        private const val EVERY = 10_000L
        /** After this many episodes with nobody touching the remote, the next one waits to be asked for. */
        private const val ENOUGH = 3
        private const val LAST = -1L
        private const val CAST = "Cast"
        private const val END = "At the end of this"

        fun of(context: Context, asked: String, film: String, who: Profile, title: String, line: String, logo: String, rewind: Int, lead: Int, behind: List<File>, server: String, faces: String = "", known: Boolean = false, story: Set<String> = emptySet()): Intent = Intent(context, PlayerActivity::class.java)
            .putExtra(ASKED, asked).putExtra(FILM, film).putExtra(PERSON, who.id).putExtra(TITLE, title).putExtra(LINE, line).putExtra(CHILD, who.child).putExtra(Skin.KEY, Skin.chosen.id)
            .putExtra(NAME, who.name).putExtra(AVATAR, who.avatar).putExtra(PICTURE, who.picture).putExtra(LOGO, logo).putExtra(REWIND, rewind).putExtra(LEAD, lead).putExtra(BEHIND, behind.map { it.path }.toTypedArray()).putExtra(SERVER, server).putExtra(FACES, faces).putExtra(KNOWN, known).putExtra(STORY, story.toTypedArray()).putExtra(PRESSED, SystemClock.elapsedRealtime())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
