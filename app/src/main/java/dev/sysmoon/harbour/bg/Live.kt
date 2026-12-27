package dev.sysmoon.harbour.bg

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Keeping
import dev.sysmoon.harbour.core.LiveRules
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.core.Timings

/**
 * The channel the highlight has stopped on, playing silently behind its card. Main thread.
 *
 * There is only ever one stream, let go at the press that leaves the card, and always before Ferry or anything else opens. Ferry is
 * asked what to play a little ahead of time, but the TV account's stream is only taken once someone has really stopped.
 * [changed] runs when the picture comes, and when it goes by itself.
 */
class Live(private val view: Backdrop, private val changed: () -> Unit) {
    /** Someone chose it, so it is on with its sound, and stays until they leave it. */
    var watched = false
        private set
    private var keeping = Keeping()
    private val steady = Runnable { keeping.steady() }
    /** Something to say about a channel being watched. True when it has been given up on. */
    var said: (String, Boolean) -> Unit = { _, _ -> }

    private var card: Card? = null
    private var stream: Stream? = null
    /** Someone has stopped here for long enough. */
    private var wanted = false
    /** The video layer is ours. */
    private var tuned = false
    /** Streams that wouldn't do, and what has gone wrong, since the highlight got here. */
    private val tried = ArrayList<String>()
    private val before = ArrayList<Snag>()
    /** Counts what has been asked for, so an answer can tell that it's too late. */
    private var turn = 0
    private val again = Runnable { ask() }

    /** When the highlight got here, for timing how long the picture takes. */
    var since = 0L
    var showing = false
        private set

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
        if (!with(next)) { if (card != null) stop(); card = next; since = SystemClock.uptimeMillis() }
        Hub.main.removeCallbacks(again)
        keeping = Keeping()
        watched = true
        wanted = true
        view.loud = true
        val s = stream
        // What has been asked so far was only about a picture, and nobody would have waited for the answer.
        if (s == null) return ask()
        if (!tuned) tune(s)
        // Behind the menus it was never sharper than the menus are. If the channel has better, that's what they came for.
        val mine = turn
        Hub.ferry.stream(next, tried.toList(), chosen = true, still = { mine == turn && watched }) { found, _ ->
            if (mine == turn && watched && found != null && found.id != s.id) { stream = found; tune(found) }
        }
    }

    /** Back behind the menus, without its sound. */
    fun unwatch() {
        if (!watched) return
        watched = false
        view.loud = false
        Hub.main.removeCallbacks(steady)
        // Behind the menus the TV isn't switched into HDR, or given 4K to play. If the channel has another stream that one takes over.
        if (!on || view.grand) stop()
    }

    /** Quick, whatever it was doing. */
    fun stop() {
        if (card == null) return
        turn++
        Hub.main.removeCallbacks(again)
        Hub.main.removeCallbacks(steady)
        card = null
        stream = null
        wanted = false
        tried.clear()
        before.clear()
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
        Hub.ferry.stream(c, tried.toList(), watched, still = { mine == turn }) { found, snag ->
            if (mine != turn) return@stream
            stream = found
            if (found == null) trouble(snag ?: Snag.NONE) else if (wanted) tune(found)
        }
    }

    private fun tune(s: Stream) {
        val mine = turn
        tuned = true
        view.tune(s, began = {
            if (mine != turn) return@tune
            showing = true
            if (watched) { Hub.main.removeCallbacks(steady); Hub.main.postDelayed(steady, STEADY_MS) }
            old = false
            if (since > 0) starts.add((SystemClock.uptimeMillis() - since).toFloat())
            since = 0
            changed()
        }, ended = { why -> if (mine == turn) trouble(why) })
    }

    private fun trouble(why: Snag) {
        val c = card ?: return
        val s = stream
        Log.w("Harbour", "${c.big}: ${why.said}")
        note = "${c.big}: ${why.said}"
        old = why == Snag.OLD
        stream = null
        val was = showing
        if (watched) return persist(why, c, s)
        letGo()
        if (why == Snag.GONE && s != null) Hub.ferry.failed(c, s)
        val next = rules.after(why, c.id, before)
        if (next == null) { stop(); since = 0; return changed() }
        before += why
        if (next.other && s != null) tried += s.id
        turn++
        Hub.main.postDelayed(again, next.ms)
        if (was) changed()
    }

    /** Somebody is waiting for it. The last picture stays where it is meanwhile. */
    private fun persist(why: Snag, c: Card, s: Stream?) {
        showing = false
        // It may still have the account's stream, which the next go will need.
        view.drop()
        Hub.main.removeCallbacks(steady)
        if (s != null && why != Snag.FULL && why != Snag.DROPPED) Hub.ferry.failed(c, s)
        val next = keeping.after(why)
        if (next == null) {
            // Nor behind the menus, for a while.
            rules.after(why, c.id, List(4) { why })
            stop()
            return said(keeping.sorry(c.big.ifEmpty { c.title }, why), true)
        }
        said(next.say, false)
        if (next.other && s != null) tried += s.id
        if (next.afresh) tried.clear()
        turn++
        Hub.main.postDelayed(again, next.ms)
    }

    companion object {
        /** Playing for this long, a channel has settled. */
        private const val STEADY_MS = 30_000L
        private val rules = LiveRules { SystemClock.elapsedRealtime() }

        /** Still a trial, so only for those who have asked for it. */
        var on: Boolean
            get() = Hub.prefs.getBoolean("live.behind", false)
            set(v) { rules.forget(); note = ""; old = false; Hub.prefs.edit().putBoolean("live.behind", v).apply() }

        // For the settings and the phone page.
        /** From stopping on a channel to its picture, in milliseconds. */
        val starts = Timings()
        /** Button press to finished frame when a channel was playing, in milliseconds, to hold against [Hub.presses]. */
        val presses = Timings()
        @Volatile var note = ""
        /** The Ferry here can't say what to play. */
        @Volatile var old = false
    }
}
