package dev.sysmoon.harbour.link

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.MatchCards
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Sign
import dev.sysmoon.harbour.core.Signal
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.tv.play.PlaybackState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Live TV, as the screens see it: the channels' cards, what's on, reminders, and what to play. */
class LiveLink {
    private var at = 0L

    // Main thread.
    private var cards = emptyList<Card>()
    private var showing = emptyMap<String, LiveCards.Showing>()
    private var popular = LiveCards.Popular(emptyList(), emptyMap())
    private var shelves = LiveCards.Shelves(emptyList(), emptyMap())
    private var shelvesAt = 0L
    /** Counts the asking, so that an answer from before something changed never takes the place of one from after it. */
    private var turn = 0
    private var told = 0
    private var toldAll = 0
    /** The same for reminders, which can change while it's being answered. */
    private var rung = 0
    private val clock = SimpleDateFormat("HH:mm", Locale.UK)
    /** The reminders there are. Null until they've been read. */
    private var bells: List<LiveCards.Bell>? = null

    /** Whose these are: see [child]. */
    private var whose = child
    /** Everybody's rows, or a child's, while it's somebody else who is watching. */
    private class Held(val cards: List<Card>, val showing: Map<String, LiveCards.Showing>, val popular: LiveCards.Popular, val shelves: LiveCards.Shelves, val saved: List<Card>)
    private val held = HashMap<String, Held>()

    /** Somebody else is watching, so none of what was here is for them. What they had last time is, until there's something newer. False if it's the same person. */
    private fun turned(): Boolean {
        val now = child
        if (now == whose) return false
        if (heard) held[whose] = Held(cards, showing, popular, shelves, saved)
        whose = now
        val had = held.remove(now)
        cards = had?.cards.orEmpty()
        showing = had?.showing.orEmpty()
        popular = had?.popular ?: LiveCards.Popular(emptyList(), emptyMap())
        shelves = had?.shelves ?: LiveCards.Shelves(emptyList(), emptyMap())
        saved = had?.saved.orEmpty()
        heard = had != null
        at = 0
        shelvesAt = 0
        // Whatever is still on its way was asked for as somebody else.
        told = ++turn
        toldAll = turn
        guide.forget()
        if (had == null) { Hub.lay(Hub.LIVE, listOf(Row("only", "", LiveCards.links)), save = null); restore() }
        return true
    }

    /** What was here last time, until it has been asked for. */
    fun restore() = whose.let { w -> Hub.restore(Hub.LIVE, file()) { w == whose && Hub.shelves[Hub.LIVE].singleOrNull()?.cards === LiveCards.links } }
    private fun file(who: String = whose) = if (who.isEmpty()) "row${Hub.LIVE}.json" else "live-${Integer.toHexString(who.hashCode())}-${who.filter(Char::isLetterOrDigit).take(24)}.json"

    /** Somebody has said which lists are for the child who's watching. */
    private val chosen get() = child.let { it.isNotEmpty() && own.chosen(it) }
    /** One of the children here can't have every channel. Until somebody has proved who they are, they could be that child. */
    val limited get() = Hub.silo.profiles.any { it.child && own.limited(it.id) }

    /** [home] is when you have just come back, perhaps from changing your favourites. */
    fun refresh(home: Boolean = false) {
        turned()
        val now = SystemClock.elapsedRealtime()
        if (heard) matches.round()
        // Only this programme and the next are known, and a child's are over in ten minutes. So once one ends, it's time to ask again.
        val over = System.currentTimeMillis().let { t -> (showing.values + popular.showing.values).any { t >= it.stop } }
        if (!here || (at > 0 && now - at < if (home) 20_000 else if (over) 55_000 else 10 * 60_000)) return tick()
        at = now
        val mine = ++turn
        // These are many more, and each says what's on after this too, so they needn't be asked for as often.
        val all = shelvesAt == 0L || now - shelvesAt >= 10 * 60_000
        // What follows is known already, so nothing waits for the answer.
        tick()
        // Whoever there is to ask now, whatever has changed by the time there's a worker free to do it.
        val from = telly
        Hub.background("Your channels") {
            val next = try { from.favourites() } catch (e: Exception) {
                Hub.main.post { at = now - 9 * 60_000 }
                throw e
            }
            // The channels are worth having whatever happens to the rest.
            val on = runCatching { from.showing() }.getOrDefault(emptyMap())
            val most = runCatching { from.popular() }.getOrDefault(LiveCards.Popular(emptyList(), emptyMap()))
            val set = runCatching { from.bells() }.getOrNull()
            Hub.main.post { if (from !== telly || mine < told) return@post; told = mine; cards = next; showing = on; popular = most; if (mine > rung) bells = set; heard = true; tick(); guide.warm(); matches.round() }
            // Your own never wait for them.
            if (!all) return@background
            val rest = runCatching { from.shelves() }.onFailure { Log.w("Harbour", "Your groups: ${it.message}") }.getOrNull() ?: return@background
            Hub.main.post { if (from !== telly || mine < toldAll) return@post; toldAll = mine; shelves = rest; shelvesAt = now; tick() }
        }
    }

    /** Every minute while the home screen is showing: moves the bars along, and asks again before the listings run out. */
    fun tick() {
        if (turned()) return refresh()
        if (pretend == null && own.stage == Stage.EMPTY) { heard = false; cards = emptyList(); popular = LiveCards.Popular(emptyList(), emptyMap()); shelves = LiveCards.Shelves(emptyList(), emptyMap()); return lay(LiveCards.empty) }
        if (!heard) return
        val now = System.currentTimeMillis()
        val mine = LiveCards.row(ringed(LiveCards.on(cards, showing, now, ::at), now))
        // Only what is still on, and never for a child: what everyone's watching at ten at night isn't for them.
        val most = if (Hub.silo.young) emptyList() else ringed(LiveCards.on(popular.cards, popular.showing, now, ::at).filter { it.now.isNotEmpty() }, now)
        // With a list ticked for them, it's for them, whatever it's called.
        val groups = shelves.all.filter { !Hub.silo.young || chosen || LiveCards.forChildren(it.name) }.map { LiveCards.shelf(it, ringed(LiveCards.on(it.cards, shelves.showing, now, ::at), now)) }
        val football = if (matchRow && !Hub.silo.young) matches.row(bells.orEmpty().mapTo(HashSet()) { it.match }) else null
        // With no row there's still a way to it.
        val first = if (here && football == null && !Hub.silo.young && (matches.here || !matchRow)) mine + MatchCards.link else mine
        val under = listOfNotNull(football, if (most.isEmpty()) null else Row(POPULAR, "Popular now", most)) + groups
        Hub.lay(Hub.LIVE, listOf(Row("only", if (under.isEmpty()) "" else "Your channels", first)) + under, save = null)
        keep(mine)
    }

    private fun lay(only: List<Card>) { Hub.lay(Hub.LIVE, listOf(Row("only", "", only)), save = null); keep(only) }
    /** What was on last night is no use this morning, so only your own are kept for next time, and nothing about what they're showing. */
    private fun keep(mine: List<Card>) { val bare = mine.map { if (it.kind == CardKind.CHANNEL) it.copy(meta = "", now = "", progress = -1f, hint = "[OK] Watch", mark = Sign.NONE) else it }; if (bare != saved) { saved = bare; Hub.keep(file(), listOf(Row("only", "", bare))) } }
    /** Something has been said about the channels since they last changed hands. */
    private var heard = false

    private fun at(t: Long): String = clock.format(Date(t))
    private fun ringed(cards: List<Card>, now: Long) = bells?.takeIf { !Hub.silo.young }?.let { LiveCards.ring(cards, it, now, ::at) } ?: cards

    // Where it all comes from.

    @Volatile private var made: OwnTv? = null
    val own: OwnTv get() = made ?: synchronized(this) { made ?: OwnTv(Hub.app).also { made = it } }
    /** Has the channels come from Silo, or from the playlists here again. What there was of the other stays just as it is, for if that's wanted back. Any thread. */
    fun from(silo: Boolean) {
        val old = own
        if (old.fromSilo == silo) return
        OwnTv.chosen = silo
        synchronized(this) { made = OwnTv(Hub.app, silo).also { it.start() } }
        // It may be in the middle of something, and there's no need for anybody to wait for that.
        Thread({ old.stop() }, "live over").start()
        Hub.main.post { switched = true; forget(); Hub.lay(Hub.LIVE, listOf(Row("only", "", LiveCards.links)), save = null); changed() }
    }
    /** The channels have come from somewhere else since what's on now was put on. */
    private var switched = false
    /** None of what's known is so any more. Whatever is still on its way was asked for before that. */
    private fun forget() {
        held.clear()
        cards = emptyList(); showing = emptyMap(); popular = LiveCards.Popular(emptyList(), emptyMap()); shelves = LiveCards.Shelves(emptyList(), emptyMap())
        bells = null
        heard = false
        told = ++turn; toldAll = turn; rung = turn
        guide.forget()
    }
    /** Somebody else is watching, or has shown who they are. Main thread. */
    fun turned(silo: SiloLink) { made?.turned(silo) }
    /** Tests have one that only pretends. */
    internal var pretend: Telly? = null
    private val telly: Telly get() = (pretend ?: own).let { all -> if (child.isEmpty()) all else all.of(child) }
    /** The child whose channels these are to be, as theirs are their own. Nobody else's are, so for everyone else it's empty. */
    private val child get() = Hub.silo.profile?.takeIf { it.child }?.id.orEmpty()
    /** There are channels to watch. */
    val here get() = pretend != null || own.ready
    /** What to say when there aren't. */
    val why get() = if (own.fromSilo && own.trouble.isNotEmpty()) own.trouble else if (own.stage == Stage.LOADING) (if (own.fromSilo) "Asking Silo for your channels" else "Downloading your channels, about a minute") else "Live TV is starting"
    /** What's in the TV guide. */
    val guide = Listings({ telly })
    /** The football. */
    val matches = Fixtures({ telly })
    /** Whether the home screen has a row of matches. */
    var matchRow: Boolean
        get() = Hub.prefs.getBoolean(MATCHES, true)
        set(v) { Hub.prefs.edit().putBoolean(MATCHES, v).apply(); Hub.main.post { tick(); matches.round() } }
    /** Hours without a press before asking whether anyone is still watching. */
    val patience get() = if (pretend != null) 1 else own.patience

    /** The channels, the guide or what's set up is different, so everything about them is asked again. */
    fun changed() {
        // What somebody else had last time may have a channel in it that isn't theirs now.
        held.clear()
        for (p in Hub.silo.profiles) if (p.child && p.id != whose) Hub.drop(file(p.id))
        at = 0; shelvesAt = 0; refresh(); if (here) { guide.refresh(); matches.changed(); asked?.invoke(MINE, "") }
        // It's most likely there from the other as well, and has the same name.
        if (here && switched) { switched = false; asked?.invoke(AGAIN, "") }
    }

    // For Home Assistant, beyond what's on.
    /** When what's on goes off by itself, or 0. */
    val bedtime = MutableStateFlow(0L)
    /** What has just gone wrong or come to an end, as it's to be said. */
    val happened = MutableSharedFlow<String>(extraBufferCapacity = 20, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** What's reaching the TV of the channel that's on. From any thread. */
    @Volatile var signal: () -> Signal? = { null }
    /** Does something to what's on, for whoever isn't holding the remote. False when nothing is. Main thread, and null when there's no home screen. */
    var asked: ((what: String, how: String) -> Boolean)? = null

    /** What has been put on, for whoever else wants to know. */
    fun onScreen(channel: String?, stream: String?, state: PlaybackState, tape: Show?) = telly.onScreen(channel, stream, state, tape)

    /** Asks something that isn't in a hurry, or does something, and gives back the answer, or null if that went wrong. */
    fun <T> ask(what: String, ask: (Telly) -> T, then: (T?) -> Unit = {}) = with(Hub.channels) { from ->
        val got = runCatching { ask(from) }.onFailure { Log.w("Harbour", "$what: ${it.message}") }.getOrNull()
        Hub.main.post { then(got) }
    }
    /** Has [work] ask whoever there is to ask now, whatever has changed by the time it's done. */
    private fun with(on: java.util.concurrent.Executor, work: (Telly) -> Unit) { val from = telly; on.execute { work(from) } }

    /** Something about a channel is different, so the cards and the guide have to say so. */
    fun altered(what: String, how: (Telly) -> Unit, then: () -> Unit = {}) = ask(what, how) { at = 0; shelvesAt = 0; refresh(); guide.refresh(); then() }

    // Channels playing in Harbour itself.

    /** What to play for a channel, leaving out what has been [tried] and what has more lines than [most], or why there is nothing. */
    fun stream(card: Card, tried: List<String>, chosen: Boolean, most: Int? = null, still: () -> Boolean, found: (Stream?, Snag?) -> Unit) = with(Hub.tuner) { from ->
        if (!still()) return@with
        val (stream, snag) = if (!here) null to Snag.SILENT else try { from.stream(LiveCards.channel(card), tried, chosen, most) } catch (e: Exception) {
            Log.w("Harbour", "What to play: ${e.message}")
            null to Snag.SILENT
        }
        Hub.main.post { if (still()) found(stream, snag) }
    }

    /** What to play for something shown earlier, or null when there's no recording of it. */
    fun replay(card: Card, show: Show, from: Long, still: () -> Boolean, found: (Stream?) -> Unit) = with(Hub.tuner) { telly ->
        if (!still()) return@with
        val stream = runCatching { telly.replay(LiveCards.channel(card), show, from) }.onFailure { Log.w("Harbour", "A recording: ${it.message}") }.getOrNull()
        Hub.main.post { if (still()) found(stream) }
    }

    fun follows(card: Card, stop: Long, found: (Show?) -> Unit) = with(Hub.tuner) { from -> val next = runCatching { from.follows(LiveCards.channel(card), stop) }.getOrNull(); Hub.main.post { found(next) } }

    /** The provider hasn't got one it was given, so that one goes down the list for a while. */
    fun failed(card: Card, stream: Stream) = telly.let { from -> Hub.background("A channel's stream") { from.failed(LiveCards.channel(card), stream.id) } }

    // Reminders.

    /** Whether there's a reminder for the match called [id]. */
    fun bell(id: String): GuideWords.Bell = bells?.firstOrNull { it.match == id }?.let { if (it.every) GuideWords.Bell.ALWAYS else GuideWords.Bell.ONCE } ?: GuideWords.Bell.NONE
    fun remind(match: Match, on: Boolean, every: Boolean, done: (Boolean) -> Unit) = set("Reminder", { it.remind(match, on, every) }, done)

    /** What is known already about a channel. */
    fun known(card: Card): List<LiveCards.Later> = ("live:" + LiveCards.channel(card)).let { id -> LiveCards.known(popular.showing[id] ?: showing[id], System.currentTimeMillis()) }
        .map { p -> p.copy(bell = belled(card, p.start)) }

    private fun belled(card: Card, start: Long) = bells.orEmpty().any { it.id == LiveCards.channel(card) && it.start == start }

    /** The same programmes with the reminders there are now. */
    fun belled(found: List<LiveCards.Found>) = if (bells == null) found else found.map { it.copy(bell = belled(it.channel, it.start)) }

    /** What is on TV by that name: said once for channels, what's on and what's to come, and again with what has been. Nothing for a child until somebody has said which lists are theirs, and nothing at all before there are channels. */
    fun find(text: String, still: () -> Boolean, found: (LiveCards.Sought) -> Unit) {
        if (!here || Hub.LIVE in Hub.gone || Hub.silo.young && !chosen) return
        with(Hub.tuner) { from ->
            if (!still()) return@with
            fun <T> tell(what: () -> List<T>): List<T> = try { what() } catch (e: Exception) { Log.w("Harbour", "What's on TV: ${e.message}"); emptyList() }
            val first = LiveCards.Sought(tell { from.named(text) }, tell { from.find(text) })
            Hub.main.post { if (still()) found(first) }
            // A week of what has been takes longer to look through.
            if (!still()) return@with
            val past = tell { from.shown(text) }
            Hub.main.post { if (still()) found(LiveCards.Sought(first.channels, first.coming, past)) }
        }
    }

    /** What is on a channel now and next. Null when that can't be said. */
    fun later(card: Card, found: (List<LiveCards.Later>?) -> Unit) = with(Hub.tuner) { from ->
        val list = if (!here) null else runCatching { from.later(LiveCards.channel(card)) }.onFailure { Log.w("Harbour", "What's on later: ${it.message}") }.getOrNull()
        Hub.main.post { found(list) }
    }

    /** Whether there's a reminder for what [id] has at [start]. */
    fun bell(id: String, start: Long): GuideWords.Bell = bells?.firstOrNull { it.start == start && it.id == id }?.let { if (it.every) GuideWords.Bell.ALWAYS else GuideWords.Bell.ONCE } ?: GuideWords.Bell.NONE

    /** Sets a reminder or takes it off, for that showing or for [every] one. */
    fun remind(card: Card, start: Long, on: Boolean, every: Boolean = false, done: (Boolean) -> Unit) =
        set("Reminder", { LiveCards.channel(card).let { id -> if (every) it.every(id, start, on) else it.remind(id, start, on) } }, done)

    /** They've changed, perhaps by themselves: a programme is on at another time, or there's more of one in the guide. */
    fun rang() = set("Reminders", {}, {})

    private fun set(what: String, how: (Telly) -> Unit, done: (Boolean) -> Unit) = with(Hub.channels) { telly ->
        val ok = runCatching { how(telly) }.onFailure { Log.w("Harbour", "$what: ${it.message}") }.isSuccess
        val set = if (ok) runCatching { telly.bells() }.getOrNull() else null
        Hub.main.post { if (set != null) { rung = turn; bells = set; tick() }; done(ok) }
    }

    /** Shows whatever has come due. One that has been handed over is forgotten, so not unless somebody would see it. */
    fun take() {
        if (!here || !Hub.canSay) return
        with(Hub.tuner) { from -> show(runCatching { from.take() }.getOrDefault(emptyList())) }
    }

    private fun show(due: List<LiveCards.Bell>) {
        if (due.isEmpty()) return
        Hub.main.post {
            val now = System.currentTimeMillis()
            // A child can be told it's nearly time, but not taken there.
            due.forEach { b -> Hub.say(b.notice(now, ::at).let { if (Hub.silo.young) it.copy(opens = "") else it }) }
            rung = turn
            bells = bells?.filter { b -> due.none { it.id == b.id && it.start == b.start } }
            tick()
        }
    }

    /** The channel a reminder is about. */
    fun channel(id: String, found: (Card?) -> Unit) = with(Hub.tuner) { from -> val card = runCatching { from.channel(id) }.getOrNull(); Hub.main.post { found(card) } }

    fun wanted(said: List<String>, found: (Card?) -> Unit) = with(Hub.tuner) { from -> val card = runCatching { from.wanted(said) }.getOrNull(); Hub.main.post { found(card) } }

    /** Your own channels, as they are on the home screen. Main thread. */
    val mine get() = Hub.shelves[Hub.LIVE].firstOrNull()?.cards.orEmpty().filter { it.kind == CardKind.CHANNEL }
    private var saved = emptyList<Card>()

    companion object {
        const val POPULAR = "popular"
        /** For [asked]: which channels a child has may be different, so what's on might not be one of them now. */
        const val MINE = "mine"
        /** What's on is to be asked for again, just as it is. */
        const val AGAIN = "again"
        private const val MATCHES = "live.matches"
    }
}
