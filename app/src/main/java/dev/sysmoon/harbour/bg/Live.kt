package dev.sysmoon.harbour.bg

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Keeping
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.LiveRules
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.core.Supply
import dev.sysmoon.harbour.core.Timings
import dev.sysmoon.harbour.tv.home.Payloads
import dev.sysmoon.harbour.tv.play.AfterRecording
import dev.sysmoon.harbour.tv.play.PlaybackState
import dev.sysmoon.harbour.tv.play.Skip
import dev.sysmoon.harbour.tv.play.afterRecording
import dev.sysmoon.harbour.tv.play.carryOnFromArchive
import dev.sysmoon.harbour.tv.play.skipTo
import dev.sysmoon.harbour.tv.FromSilo
import dev.sysmoon.harbour.tv.Tv

/**
 * The channel the highlight has stopped on, playing silently behind its card. Main thread.
 *
 * There is only ever one stream, let go at the press that leaves the card, and always before anything else opens. What
 * to play is looked up a little ahead of time, but the TV account's stream is only taken once someone has really stopped.
 * [changed] runs when the picture comes, and when it goes by itself.
 */
class Live(private val view: Backdrop, private val changed: () -> Unit) {
    /** Someone chose it, so it is on with its sound, and stays until they leave it. */
    var watched = false
        private set(v) { field = v; tell() }
    private var keeping = keeper()
    private val steady = Runnable { keeping.steady() }
    /** Silo goes on trying for a good while, which is a long time to look at nothing. */
    private val waiting = Runnable { if (watched && !showing && !paused && tape == null) said("Still waiting for a picture\u2026", false) }
    /** Something to say about a channel being watched. True when it has been given up on. */
    var said: (String, Boolean) -> Unit = { _, _ -> }

    private var card: Card? = null
        set(v) { field = v; tell() }
    private var stream: Stream? = null
        set(v) { field = v; tell() }
    /** Someone has stopped here for long enough. */
    private var wanted = false
    /** The video layer is ours. */
    private var tuned = false
    /** Streams that wouldn't do, and what has gone wrong, since the highlight got here. */
    private val tried = ArrayList<String>()
    private val before = ArrayList<Snag>()
    /** Those that may have been at fault, which is only known once another has come up instead. */
    private val doubts = ArrayList<Stream>()
    /** Counts what has been asked for, so an answer can tell that it's too late. */
    private var turn = 0
    private val again = Runnable { ask() }

    /** How well it's keeping up, and the [turn] that has already been seen to for that, or had nothing to be done about it. */
    private val supply = Supply { SystemClock.elapsedRealtime() }
    private var seenTo = -1
    /** The same, of how often it has stopped altogether. */
    private val stops = Supply { SystemClock.elapsedRealtime() }
    /** Something they should still be told once there's a picture again. */
    private var word = ""
    fun word(): String = word.also { word = "" }
    init { view.dry = ::ranDry }

    /** When the highlight got here, for timing how long the picture takes. */
    var arrived = 0L
    var showing = false
        private set(v) { field = v; tell() }

    /** There's a channel here, whether or not it has a picture yet. */
    val taken get() = card != null
    /** The channel that is on, or about to be, and which of its streams. */
    val on get() = card
    val playing get() = stream?.id

    /** Something shown earlier, from the provider's recording. What's playing began [base] milliseconds into it. [carried] is live TV, picked up again after a pause. */
    class Tape(val show: Show, val base: Long, val carried: Boolean) { val since = SystemClock.elapsedRealtime() }
    var tape: Tape? = null
        private set(v) { field = v; tell() }
    /** It's what Silo has kept of the channel while they've been watching, rather than what's on now. */
    var kept = false
        private set(v) { field = v; tell() }
    private var keptAt = 0L
    private var keptSince = 0L
    /** It isn't what's on now. */
    val past get() = tape != null || kept
    /** Has what's on kept for going back in, for as long as somebody is watching it. */
    interface Keeper {
        fun keep(stream: String?)
        fun since(stream: String): Long?
    }
    /** The channel that's being kept, and where from. */
    private var keeps: Pair<String, String>? = null
    private var settling: String? = null
    private val settle = Runnable {
        settling = null
        val c = card; val s = stream
        if (remembers && c != null && s != null && watched && !past && FromSilo.channel(s.url) != null) { keeps = c.id to s.url; keeper.keep(s.url) }
    }
    /** What's kept is only while it's this channel, and never beside the provider's own recording, which may be all the provider will send. */
    private fun mind() {
        val c = card?.takeIf { watched && tape == null }
        if (c == null || c.id != settling) { settling = null; Hub.main.removeCallbacks(settle) }
        if (keeps != null && keeps?.first != c?.id) { keeps = null; keeper.keep(null) }
        if (c != null && keeps == null && settling == null && showing) { settling = c.id; Hub.main.postDelayed(settle, SETTLED_MS) }
    }
    /** The earliest moment of what's on that Silo has, or null. */
    val since: Long? get() = keeps?.let { (id, url) -> if (id == card?.id) keeper.since(url) else null }

    /** Stopped where it is until they're back, and when that was if it's live. */
    var paused = false
        private set(v) { field = v; tell() }
    private var heldAt = 0L
    private var heldSince = 0L
    /** It was let go of, or gave up, while nobody was there. */
    private var lost = false
    private var heldPlace = 0L
    /** The moment that a skip that's on its way will land on. */
    var going: Long? = null
        private set
    private var skipping: (() -> Unit)? = null
    private val land = Runnable { val go = skipping; skipping = null; going = null; go?.invoke() }

    /** The recording that has had a picture, so there is one, and how often it has stopped short since it last played for a while. */
    private var seen: Show? = null
    private var stumbles = 0
    /** When it last lost its picture. */
    private var wentAt = 0L

    /** How far into [Tape.show] it has got. */
    val place: Long get() = tape?.let { t -> (if (lost) heldPlace else t.base + (view.clip?.at ?: 0)).coerceIn(0, t.show.stop - t.show.start) } ?: 0
    /** The moment on the screen. */
    val moment: Long get() = tape?.let { it.show.start + place } ?: if (paused) heldAt else if (kept) view.clip?.moment?.takeIf { it > 0 } ?: keptAt else System.currentTimeMillis()

    // Goals, the picks for a match and Home Assistant all go by what's on. Several of these change at a time, so they're told once it has settled.
    private data class Told(val channel: String, val stream: String?, val state: PlaybackState, val tape: Show?)
    private var told: Told? = null
    private val telling = Runnable {
        mind()
        val c = card
        val next = if (c == null || !watched) null else Told(LiveCards.channel(c), stream?.id, if (paused) PlaybackState.PAUSED else if (showing) PlaybackState.PLAYING else PlaybackState.BUFFERING, tape?.show)
        if (next != told) { told = next; Hub.live.onScreen(next?.channel, next?.stream, next?.state ?: PlaybackState.IDLE, next?.tape) }
    }
    private fun tell() { Hub.main.removeCallbacks(telling); Hub.main.post(telling) }

    fun with(other: Card?) = card != null && card?.id == other?.id

    /** Finds out what there is to play. */
    fun ready(next: Card) {
        if (with(next) || !rules.may(next.id)) return
        stop()
        card = next
        ask()
    }

    /** Plays it, or goes on playing it. False when it can't be, at least for now. */
    fun play(next: Card): Boolean {
        ready(next)
        if (!with(next)) return false
        if (!wanted) { wanted = true; stream?.let(::tune) }
        return true
    }

    /** Puts it on, with its sound. One already playing behind its card carries on where it is. */
    fun watch(next: Card) {
        if (!with(next) || past || paused) { if (card != null) stop(); card = next; arrived = SystemClock.uptimeMillis() }
        Hub.main.removeCallbacks(again)
        keeping = keeper()
        watched = true
        wanted = true
        view.loud = true
        val s = stream
        // What has been asked so far was only about a picture, and nobody would have waited for the answer.
        if (s == null) return ask()
        if (!tuned) tune(s)
        // Behind the menus it was never sharper than the menus are. If the channel has better, that's what they came for.
        val mine = turn
        Hub.live.stream(next, tried.toList(), chosen = true, most(next), still = { mine == turn && watched }) { found, _ ->
            // What's up until that one comes is only the last picture of this, so it's as if there were none: it says it's waiting, and why if it doesn't come.
            if (mine == turn && watched && found != null && found.id != s.id) { stream = found; showing = false; tune(found); changed() }
        }
    }

    /** Back behind the menus, without its sound. */
    fun unwatch() {
        if (!watched) return
        watched = false
        view.loud = false
        Hub.main.removeCallbacks(steady)
        // Behind the menus the TV isn't switched into HDR, or given 4K to play. If the channel has another stream that one takes over.
        // And only what's on now belongs there.
        if (!Live.on || view.grand || past || paused) stop()
    }

    // What has been shown already, and stopping where it is.

    /** Plays what [next] showed, [from] so many milliseconds into it. */
    fun replay(next: Card, show: Show, from: Long = 0, carried: Boolean = false, say: String = "") {
        if (card != null) stop()
        card = next
        arrived = 0
        keeping = keeper()
        watched = true
        wanted = true
        view.loud = true
        val base = from / MINUTE_MS * MINUTE_MS
        tape = Tape(show, base, carried)
        if (say.isNotEmpty()) said(say, false)
        val mine = ++turn
        Hub.live.replay(next, show, base, still = { mine == turn }) { found ->
            if (mine != turn) return@replay
            stream = found
            if (found == null) back("No recording. This is live.") else tune(found)
        }
    }

    /** Plays what Silo has kept of what's on, from the moment [at]. False when it hasn't any. */
    fun recall(at: Long, say: String = ""): Boolean {
        val c = card ?: return false
        val url = keeps?.takeIf { it.first == c.id }?.second ?: return false
        val first = since ?: return false
        stop()
        card = c
        arrived = 0
        keeping = keeper()
        watched = true
        wanted = true
        view.loud = true
        kept = true
        keptAt = maxOf(at, first)
        keptSince = SystemClock.elapsedRealtime()
        if (say.isNotEmpty()) said(say, false)
        turn++
        val s = Stream(KEPT, FromSilo.kept(url, keptAt), "Harbour", straight = true)
        stream = s
        tune(s)
        return true
    }

    /** What's kept has stopped short. It's gone back to, a couple of times, and after that it's what's on now. */
    private fun slipped() {
        val at = moment
        showing = false
        view.drop()
        if (paused) { lost = true; return }
        if (SystemClock.elapsedRealtime() - keptSince >= WORKING_MS) stumbles = 0
        if (stumbles++ >= 2 || since == null) { stumbles = 0; return back("The recording stopped. This is live.") }
        val mine = ++turn
        keptAt = at
        Hub.main.postDelayed({ if (mine == turn && !recall(at)) back() }, STUMBLE_MS)
    }

    /** To what's on now. */
    fun back(say: String = "Back to live") { val c = card ?: return; watch(c); if (say.isNotEmpty()) said(say, false) }

    /** A recording has stopped: on from where it broke off, or to what came next, or back to what's on now. */
    private fun ended(c: Card, t: Tape, why: Snag) {
        val at = place
        val now = SystemClock.elapsedRealtime()
        val played = if (showing) now - t.since else 0
        if (showing) wentAt = now
        showing = false
        view.drop()
        if (paused) { heldPlace = at; lost = true; return }
        if (played >= WORKING_MS) stumbles = 0
        // It has been playing, and there's more of it to come, so it's the provider that has tripped up. It's asked again, a couple of times.
        val left = minOf(t.show.stop, System.currentTimeMillis()) - t.show.start - at
        if (t.show == seen && left > END_MS) {
            // With no connection what's on now wouldn't play either, so their place is kept for as long as that would be waited for.
            val waiting = why == Snag.UNREACHED && now - wentAt < Keeping.WORTH_MS || why in WAY && now - wentAt < Keeping.PATIENT_MS
            if (!waiting && stumbles++ >= 2) return back("The recording kept stopping. This is live.")
            val mine = ++turn
            Hub.main.postDelayed({ if (mine == turn) replay(c, t.show, at, t.carried, if (waiting) Keeping.lost(why) else "") }, if (waiting) WAIT_MS else STUMBLE_MS)
            return
        }
        val gone = t.carried && played < WORKING_MS
        when (if (gone) AfterRecording.LIVE else afterRecording(at, t.show.stop - t.show.start, played, stillOn = t.show.stop > System.currentTimeMillis())) {
            AfterRecording.RESUME -> replay(c, t.show, at)
            AfterRecording.NEXT -> follow(c, t.show)
            AfterRecording.LIVE -> back(if (gone) "Couldn\u2019t resume. This is live." else if (played < WORKING_MS) "No recording. This is live." else "Back to live")
        }
    }

    private fun follow(c: Card, show: Show) {
        val mine = ++turn
        Hub.live.follows(c, show.stop) { next ->
            if (mine != turn) return@follows
            if (next != null && next.start < System.currentTimeMillis() - MINUTE_MS) replay(c, next, say = "Next: ${next.title}") else back()
        }
    }

    fun pause() {
        if (!watched || paused || card == null) return
        heldAt = moment
        paused = true
        lost = false
        heldSince = SystemClock.elapsedRealtime()
        view.clip?.hold(true)
    }

    /**
     * On from where it was paused. After a short while that's what the TV has in hand. After longer, the provider has hung up, so it's
     * the recording of [show], if there will be one, and otherwise what's on now.
     */
    fun resume(show: Show?) {
        val c = card
        if (!paused || c == null) return
        paused = false
        val clip = view.clip
        val away = SystemClock.elapsedRealtime() - heldSince
        val t = tape
        if (t != null) return if (lost || clip == null) replay(c, t.show, heldPlace) else clip.hold(false)
        // What Silo has kept goes from its far end, so if they've been long enough where they were has gone.
        val still = since?.let { heldAt >= it + SPARE_MS } == true
        val over = lost || clip == null || if (kept) !still else carryOnFromArchive(away, clip.coming)
        if (over && still && recall(heldAt)) return
        if (over && show != null && heldAt in show.start until show.stop) return replay(c, show, heldAt - show.start, carried = true, say = "Resuming")
        if (over && kept) return back("Paused for longer than is kept. This is live.")
        if (lost || clip == null) return back()
        clip.hold(false)
    }

    /**
     * On by so many milliseconds, or back. Presses add up, and only the place they stop at is asked for. What Silo has kept comes first, and before that
     * it's the provider's recording: [show] is what was on at a moment, if it can be watched again. False when there's nowhere to go.
     */
    fun skip(by: Long, show: (Long) -> Show?): Boolean {
        val c = card ?: return false
        val t = tape
        if (t == null && by > 0 && !kept && !paused) return false
        val first = if (t == null) since else null
        if (first != null) {
            val now = System.currentTimeMillis()
            val to = (going ?: moment) + by
            if (to >= first || show(to) == null) return land(maxOf(to, first).coerceAtMost(now)) { at -> if (at >= now - LIVE_MS) back() else if (kept && !lost && view.clip != null) { keptAt = at; view.clip!!.goTo(at); if (paused) heldAt = at } else if (!recall(at)) back() }
        }
        val what = t?.show ?: show(if (first != null) (going ?: moment) + by else moment) ?: return false
        if (t == null && by > 0) return false
        val here = if (t != null) place else moment - what.start
        val length = what.stop - what.start
        val to = ((going?.minus(what.start) ?: here) + by).coerceAtLeast(0)
        val clip = view.clip
        // What the TV already has of it is there at once. For anywhere else it's asked for afresh: jumping about in the provider's own
        // file can take it so long that the picture never comes back.
        val within = t != null && clip != null && !lost && to - t.base in clip.at..clip.reach - SPARE_MS
        going = what.start + minOf(to, length)
        stumbles = 0
        Hub.main.removeCallbacks(land)
        skipping = {
            when (val s = skipTo(here, to, length, System.currentTimeMillis() - what.start, wholeMinutes = !within)) {
                is Skip.To -> if (within) clip!!.seek(s.position - t!!.base) else replay(c, what, s.position)
                Skip.Next -> follow(c, what)
                Skip.Live -> back()
            }
        }
        if (within) land.run() else Hub.main.postDelayed(land, GATHER_MS)
        return true
    }
    private fun land(at: Long, go: (Long) -> Unit): Boolean {
        going = at
        stumbles = 0
        Hub.main.removeCallbacks(land)
        skipping = { go(at) }
        Hub.main.postDelayed(land, GATHER_MS)
        return true
    }

    /** Quick, whatever it was doing. */
    fun stop() {
        if (card == null) return
        turn++
        Hub.main.removeCallbacks(again)
        Hub.main.removeCallbacks(waiting)
        Hub.main.removeCallbacks(steady)
        Hub.main.removeCallbacks(land)
        going = null
        skipping = null
        tape = null
        kept = false
        paused = false
        lost = false
        card = null
        stream = null
        wanted = false
        tried.clear()
        before.clear()
        doubts.clear()
        supply.afresh()
        stops.afresh()
        word = ""
        letGo()
    }

    private fun letGo() {
        showing = false
        // An aerial may still be playing, if this never got as far as a picture.
        if (tuned) { tuned = false; view.leave() }
    }

    private fun ask() {
        val c = card ?: return
        val mine = ++turn
        Hub.live.stream(c, tried.toList(), watched, most(c), still = { mine == turn }) { found, snag ->
            if (mine != turn) return@stream
            stream = found
            if (found == null) trouble(snag ?: Snag.NONE) else if (wanted) tune(found)
        }
    }

    private fun tune(s: Stream) {
        val mine = turn
        tuned = true
        Hub.main.removeCallbacks(waiting)
        if (Tv.seat(s.url)) Hub.main.postDelayed(waiting, WAITING_MS)
        view.tune(s, began = {
            if (mine != turn) return@tune
            Hub.main.removeCallbacks(waiting)
            showing = true
            tape?.let { if (seen != it.show) { seen = it.show; stumbles = 0 } }
            // There was another that would do, so it wasn't the connection.
            card?.let { c -> for (d in doubts) if (d.id != s.id) Hub.live.failed(c, d) }
            doubts.clear()
            if (watched) { Hub.main.removeCallbacks(steady); Hub.main.postDelayed(steady, STEADY_MS) }
            if (arrived > 0) starts.add((SystemClock.uptimeMillis() - arrived).toFloat())
            arrived = 0
            changed()
        }, ended = { why -> if (mine == turn) trouble(why) })
    }

    private fun trouble(why: Snag) {
        val c = card ?: return
        val s = stream
        Log.w("Harbour", "${c.big}: ${why.said}")
        note = "${c.big}: ${why.said}"
        Hub.main.removeCallbacks(waiting)
        stream = null
        val was = showing
        tape?.let { return ended(c, it, why) }
        if (kept) return slipped()
        // Nobody is there to see it. What to do about it can wait until they're back.
        if (paused) { lost = true; showing = false; return view.drop() }
        if (watched) return persist(why, c, s)
        letGo()
        if (why == Snag.GONE && s != null) Hub.live.failed(c, s)
        val next = rules.after(why, c.id, before)
        if (next == null) { stop(); arrived = 0; return changed() }
        before += why
        if (next.other && s != null) tried += s.id
        turn++
        Hub.main.postDelayed(again, next.ms)
        if (was) changed()
    }

    /**
     * It has run dry in front of somebody, or [still] is. When that keeps happening it's arriving more slowly than it plays, so a stream
     * that asks less of the connection takes over, if the channel has one. It isn't let go of until that's known.
     */
    private fun ranDry(still: Boolean) {
        val c = card ?: return
        val s = stream ?: return
        if (!watched || paused || past || seenTo == turn) return
        val lines = lines()
        if (!supply.ranDry(lines, still)) return
        val mine = turn
        seenTo = mine
        Hub.live.stream(c, tried + s.id, chosen = true, Supply.EASY, still = { mine == turn && watched }) { found, _ ->
            if (found == null || mine != turn || !watched) return@stream
            // It can be looked for again if it's no better when they're back.
            if (paused) { seenTo = -1; return@stream }
            Log.w("Harbour", "${c.big}: $lines lines, and it keeps running dry")
            slow(c)
            Hub.live.happened.tryEmit(Payloads.event("failover", "channel" to c.big.ifEmpty { c.title }, "reason" to "it kept running dry", "from_stream" to tried.size + 1, "to_stream" to tried.size + 2))
            tried += s.id
            supply.afresh()
            stream = null
            showing = false
            view.drop()
            Hub.main.removeCallbacks(steady)
            word = SWITCHED
            said(word, false)
            turn++
            Hub.main.postDelayed(again, LET_GO_MS)
        }
    }
    private fun lines() = view.clip?.signal?.height ?: 0

    /** Somebody is waiting for it. The last picture stays where it is meanwhile. */
    private fun persist(why: Snag, c: Card, s: Stream?) {
        val sharp = lines() > Supply.EASY
        // Stopping again and again is no better than running dry again and again, however well it plays in between.
        val often = why == Snag.DROPPED && stops.ranDry(lines())
        showing = false
        // It may still have the account's stream, which the next go will need.
        view.drop()
        Hub.main.removeCallbacks(steady)
        val next = keeping.after(why, often)
        // Only once it has been given up on. Until then it's still the one to ask for.
        if (s != null && next?.other != false) blame(c, s, why)
        if (next != null && !keeping.weary) Hub.live.happened.tryEmit(if (next.other) Payloads.event("failover", "channel" to c.big.ifEmpty { c.title }, "reason" to why.said, "from_stream" to tried.size + 1, "to_stream" to tried.size + 2)
            else Payloads.event("backstop", "channel" to c.big.ifEmpty { c.title }, "reason" to why.said, "action" to "retune"))
        if (next == null) {
            // Nor behind the menus, for a while.
            rules.after(why, c.id, List(4) { why })
            stop()
            return said(keeping.sorry(c.big.ifEmpty { c.title }, why), true)
        }
        said(next.say, false)
        if (next.other && s != null) { tried += s.id; stops.afresh(); word = keeping.switched(why) }
        // One 4K stream that can't be kept going is no reason to try the next.
        if (next.other && sharp && why == Snag.DROPPED) slow(c)
        if (next.afresh) { tried.clear(); trust(c); word = "" }
        turn++
        Hub.main.postDelayed(again, next.ms)
    }

    /**
     * Has [s] wait behind the channel's others for a couple of days, which is only right if there's something wrong with it. A connection
     * that has gone looks much the same from here, and so does one that's only just coming back.
     */
    private fun blame(c: Card, s: Stream, why: Snag) = when {
        why == Snag.FULL || why == Snag.DROPPED || why in WAY || keeping.lately && (why == Snag.UNREACHED || why == Snag.LATE) -> Unit
        why == Snag.UNREACHED || keeping.lately -> { doubts += s }
        else -> Hub.live.failed(c, s)
    }

    companion object {
        private fun keeper() = Keeping { SystemClock.elapsedRealtime() }
        /** Playing for this long, a channel has settled. */
        private const val STEADY_MS = 30_000L
        /** Longer than a channel usually takes. */
        private const val WAITING_MS = 6_000L
        private const val MINUTE_MS = 60_000L
        /** Played for this long, a recording is there to be played. */
        private const val WORKING_MS = 60_000L
        private const val GATHER_MS = 400L
        /** As near to the end of what's in hand as is worth jumping to. */
        private const val SPARE_MS = 3_000L
        /** With less than this left, a recording that stops has finished. */
        private const val END_MS = 3 * 60_000L
        /** Long enough for the provider to have noticed that the last one has been let go. */
        private const val STUMBLE_MS = 700L
        /** Between asking again for one that can't be reached. */
        private const val WAIT_MS = 2_000L
        /** On for this long, it's what they're watching, rather than somewhere they've stopped on the way. */
        private const val SETTLED_MS = 10_000L
        /** This near to now is now. */
        private const val LIVE_MS = 15_000L
        /** What the stream that Silo has kept is called. */
        const val KEPT = "kept"
        var keeper: Keeper = seats()
        internal fun seats() = object : Keeper {
            override fun keep(stream: String?) { if (stream != null || Hub.live.own.seated) Hub.live.own.seats.keep(stream) }
            override fun since(stream: String) = Hub.live.own.seats.since(stream)
        }
        /** Silo keeps what they're watching, to go back in. For Silo that's a second stream, which counts where people may only have so many. */
        var remembers: Boolean
            get() = Hub.prefs.getBoolean("live.keep", true)
            set(v) { Hub.prefs.edit().putBoolean("live.keep", v).apply() }
        private const val LET_GO_MS = 300L
        /** It's the way there that has gone. */
        private val WAY = setOf(Snag.SHUT, Snag.AWAY)
        private const val SWITCHED = "Switched to a backup stream"
        private val rules = LiveRules { SystemClock.elapsedRealtime() }

        /** Channels whose 4K couldn't be kept up with, and until when it isn't worth another go. */
        private val slow = HashMap<String, Long>()
        private const val SLOW_MS = 3 * 60 * 60_000L
        private fun slow(c: Card) { slow[c.id] = SystemClock.elapsedRealtime() + SLOW_MS }
        private fun most(c: Card): Int? = if ((slow[c.id] ?: 0) > SystemClock.elapsedRealtime()) Supply.EASY else null
        /** Somebody has chosen its stream themselves, so whichever that is gets another go. */
        fun trust(c: Card) { slow.remove(c.id) }

        /** Channels play as you stop on them. */
        var on: Boolean
            get() = Hub.prefs.getBoolean("live.behind", true)
            set(v) {
                Hub.prefs.edit().putBoolean("live.behind", v).apply()
                // From the phone page it's asked for elsewhere, and what's on belongs to the main thread.
                if (Hub.main.looper.isCurrentThread) forget() else Hub.main.post(::forget)
            }
        private fun forget() { rules.forget(); slow.clear(); note = "" }

        // For the settings and the phone page.
        /** From stopping on a channel to its picture, in milliseconds. */
        val starts = Timings()
        /** Button press to finished frame when a channel was playing, in milliseconds, to hold against [Hub.presses]. */
        val presses = Timings()
        @Volatile var note = ""
    }
}
