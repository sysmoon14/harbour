package dev.sysmoon.harbour.link

import android.os.SystemClock
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Club
import dev.sysmoon.harbour.core.Cup
import dev.sysmoon.harbour.core.FootballNav
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.MatchCards
import dev.sysmoon.harbour.core.Row

/**
 * The football: the matches in what's followed, and where each is on. Main thread, and nothing here waits for anything: what's
 * known is shown, and the rest is asked for around it. It outlives the page, and the row on the home screen is made from the same matches.
 */
class Fixtures(private val telly: () -> Telly) {
    val nav = FootballNav(clock = System::currentTimeMillis).apply { bell = ::bell }
    /** Something has come. */
    var changed: () -> Unit = {}
    /** Competitions that nobody would say anything new about. */
    private val stale = HashSet<String>()
    private val answered = HashSet<String>()
    private val due = HashMap<String, Long>()
    private var asked = 0L
    private var clubsAt = 0L
    private var looking = false
    private var open = false
    /** Something else has the whole screen, so the home screen's row is nobody's business. */
    var unseen = false
        set(v) { if (field != v) { field = v; round() } }
    private var stop: () -> Unit = {}
    /** A match to open as soon as it turns up, for a reminder or a goal. */
    private var wanted: String? = null

    /** There's football to be had. */
    val here get() = nav.cups.isNotEmpty()
    /** Some of what's being looked at hasn't been heard from at all yet. */
    val waiting get() = concerned.let { all -> asked == 0L || all.any { it.id !in answered } }
    /** Those that what's being looked at would have had something new from. */
    val old get() = concerned.filter { it.id in stale }
    private val concerned get() = nav.cup?.let { listOf(it) } ?: nav.cups

    /** For how long ago something was, whatever is done to the TV's clock. */
    private fun now() = SystemClock.elapsedRealtime()
    private fun bell(id: String): GuideWords.Bell = Hub.live.bell(id)

    /** Whoever looks after this TV has changed what's followed, or it's another Telly altogether. */
    fun changed() { asked = 0; due.clear(); clubsAt = 0; round() }

    /** Asks for whatever is worth asking for by now. Every minute, while there's anyone to see it. */
    fun round() {
        if (!Hub.live.here || !open && (unseen || !Hub.live.matchRow || Hub.silo.young)) return
        val from = telly()
        val first = asked == 0L
        if (!first && nav.cups.none { now() >= (due[it.id] ?: 0) }) return
        if (first) due.clear()
        asked = now()
        Hub.background("Football") {
            val fans = from.fans()
            val kept = if (first && fans.cups.isNotEmpty()) runCatching { from.kept(fans.cups) }.getOrDefault(emptyMap()) else emptyMap()
            Hub.main.post {
                if (from !== telly()) return@post
                nav.follow(fans)
                if (kept.isNotEmpty()) nav.fill(kept)
                told()
                val ask = fans.cups.filter { now() >= (due[it.id] ?: 0) }
                // Until they answer they're not asked again.
                for (c in ask) due[c.id] = now() + 60_000
                if (ask.isNotEmpty()) from.scores(ask) { cup, s -> Hub.main.post {
                    if (from !== telly()) return@post
                    answered += cup.id
                    due[cup.id] = now() + s.again - 5_000
                    if (s.stale) stale += cup.id else stale -= cup.id
                    if (s.known) nav.fill(cup, s.matches)
                    told()
                } }
            }
        }
    }

    private fun told() {
        want()
        changed.invoke()
        if (!open) Hub.live.tick()
    }

    private fun want() {
        val id = wanted ?: return
        val m = nav.find(id)
        if (m != null) { wanted = null; if (nav.match?.id != id) look(m) }
        // Everyone has answered, and nobody has it.
        else if (!waiting) { wanted = null; changed.invoke() }
    }
    /** A match was asked for that hasn't turned up. */
    val missing get() = wanted

    /** At the front, or at the match called [id]. */
    fun open(id: String?) {
        nav.open()
        wanted = id
        want()
        show()
    }

    /** Somebody is looking at it, from wherever it had got to. */
    fun show() {
        open = true
        if (!looking) { looking = true; telly().looking(true) }
        // Whatever is there already is no more than a minute old, or is asked for again.
        for (c in nav.cups) due[c.id] = minOf(due[c.id] ?: 0, asked + 50_000)
        round()
    }

    /** Nobody is, for now. What was being looked for still is, as they may be back. */
    fun hide() {
        open = false
        if (looking) { looking = false; telly().looking(false) }
        // The row on the home screen has been left as it was meanwhile.
        Hub.live.tick()
    }

    fun close() {
        if (open || looking) hide()
        wanted = null
        stop()
        stop = {}
    }

    /** Opens [m], and looks for the channels that have it. */
    fun look(m: Match) {
        stop()
        stop = {}
        nav.open(m)
        if (!m.ahead) return
        stop = telly().leads(m, nav.together(m)) { some, over -> Hub.main.post { nav.found(m.id, some, over); changed.invoke() } }
    }

    fun back(): Boolean { stop(); stop = {}; return nav.back() }

    /** After a move along the top: the clubs are only asked for if somebody goes there. */
    fun moved() {
        if (!nav.wanting || clubsAt > 0 && now() - clubsAt < 20_000) return
        clubsAt = now()
        val from = telly()
        Hub.background("Football clubs") {
            val all = from.clubs()
            Hub.main.post { if (from === telly()) { if (all.isEmpty()) clubsAt = -1 else { clubsAt = 0; nav.fill(all) }; changed.invoke() } }
        }
    }
    /** The clubs were asked for, and nobody answered. */
    val clubless get() = clubsAt == -1L

    fun support(club: Club, on: Boolean, done: (Boolean) -> Unit) {
        val from = telly()
        Hub.live.ask("Your teams", { it.support(club.id, on); it.fans() }) { fans -> done(fans != null); if (fans != null && from === telly()) { nav.follow(fans); told() } }
    }

    fun remind(m: Match, on: Boolean, every: Boolean, done: (Boolean) -> Unit) = Hub.live.remind(m, on, every) { ok -> nav.fresh(); done(ok); changed.invoke() }

    /** They're putting on [channel], one of those that may have [m]. Up and down go through the rest. */
    fun chose(m: Match) = telly().chose(m, nav.leads.map { it.id })

    /** The channels that may have the match that's open, as cards, in the order they're listed. */
    fun cards(): List<Card> = nav.leads.mapIndexed { i, l -> LiveCards.channel(i, l.id, l.name, l.logo, l.number) }
    fun card(id: String): Card? = cards().firstOrNull { LiveCards.channel(it) == id }

    fun row(belled: Set<String>): Row? = if (!here) null else MatchCards.row(nav.matches, nav.mine, belled, System.currentTimeMillis(), nav.words)
}
