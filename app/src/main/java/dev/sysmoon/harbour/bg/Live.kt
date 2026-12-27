package dev.sysmoon.harbour.bg

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.FerryCards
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

    /** Quick, whatever it was doing. */
    fun stop() {
        if (card == null) return
        turn++
        Hub.main.removeCallbacks(again)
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
        Hub.ferry.stream(c, tried.toList(), still = { mine == turn }) { found, snag ->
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

    companion object {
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
