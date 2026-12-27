package dev.sysmoon.harbour.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.GuideWords
import dev.sysmoon.harbour.core.LiveTv
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ferry on this TV. */
class FerryLink {
    private val token get() = Hub.prefs.getString("ferry.token", "").orEmpty()
    val auth get() = mapOf("Authorization" to "Bearer $token")
    private var at = 0L

    // Main thread.
    private var cards = emptyList<Card>()
    private var showing = emptyMap<String, FerryCards.Showing>()
    private var popular = FerryCards.Popular(emptyList(), emptyMap())
    private val clock = SimpleDateFormat("HH:mm", Locale.UK)
    /** The reminders there are. Null until Ferry has said, and for good if it is too old to. */
    private var bells: List<FerryCards.Bell>? = null

    /** [home] is when you have just come back, perhaps from changing your favourites. */
    fun refresh(home: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        // Only this programme and the next are known, and a child's are over in ten minutes. So once one ends, it's time to ask again.
        val over = System.currentTimeMillis().let { t -> (showing.values + popular.showing.values).any { t >= it.stop } }
        if (none || (at > 0 && now - at < if (home) 20_000 else if (over) 55_000 else 10 * 60_000)) return tick()
        at = now
        // What follows is known already, so nothing waits for the answer.
        tick()
        Hub.background("Ferry favourites") {
            val from = telly
            val next = try { from.favourites() } catch (e: Exception) {
                // Ferry may still be waking up with the TV.
                Hub.main.post { at = now - 8 * 60_000 }
                throw e
            }
            // An older Ferry doesn't know what's on. The channels are still worth having.
            val on = runCatching { from.showing() }.getOrDefault(emptyMap())
            val most = runCatching { from.popular() }.getOrDefault(FerryCards.Popular(emptyList(), emptyMap()))
            val set = runCatching { from.bells() }.getOrNull()
            Hub.main.post { if (from !== telly) return@post; cards = next; showing = on; popular = most; bells = set; tick(); if (here) guide.warm() }
        }
    }

    /** Every minute while the home screen is showing: moves the bars along, and asks again before the listings run out. */
    fun tick() {
        if (cards.isEmpty() && popular.cards.isEmpty()) return
        val now = System.currentTimeMillis()
        val mine = FerryCards.row(ringed(FerryCards.on(cards, showing, now, ::at), now))
        // Only what is still on, and never for a child: what everyone's watching at ten at night isn't for them.
        val most = if (Hub.silo.young) emptyList() else ringed(FerryCards.on(popular.cards, popular.showing, now, ::at).filter { it.now.isNotEmpty() }, now)
        Hub.lay(Hub.LIVE, if (most.isEmpty()) listOf(Row("only", "", mine)) else listOf(Row("only", "Your channels", mine), Row(POPULAR, "Popular now", most)), save = null)
        // Popular last night is no use this morning, so only your own are kept for next time.
        if (mine != saved) { saved = mine; Hub.keep(Hub.LIVE, listOf(Row("only", "", mine))) }
    }

    private fun at(t: Long): String = clock.format(Date(t))
    private fun ringed(cards: List<Card>, now: Long) = bells?.takeIf { !Hub.silo.young }?.let { FerryCards.ring(cards, it, now, ::at) } ?: cards

    // Where it all comes from.

    /** Ferry, asked over its own connection. */
    private val away = object : Telly {
        override fun favourites() = FerryCards.favourites(Net.text("$BASE/api/favourites", auth))
        override fun showing() = FerryCards.showing(Net.text("$BASE/api/favourites/now", auth))
        override fun popular() = FerryCards.popular(Net.text("$BASE/api/popular/now", auth))
        override fun bells() = FerryCards.bells(Net.text("$BASE/api/reminders", auth))
        override fun stream(id: String, tried: List<String>, chosen: Boolean) =
            LiveTv.of(Net.text("$BASE/api/channels/${enc(id)}/stream?max=1080" + tried.joinToString("") { "&skip=" + enc(it) }, auth, readTimeout = LONGEST_MS))
        override fun failed(id: String, stream: String) { Net.text("$BASE/api/channels/${enc(id)}/stream/failed", auth, JSONObject().put("stream", stream)) }
        override fun find(text: String) = FerryCards.found(Net.text("$BASE/api/programmes?q=${enc(text)}", auth))
        override fun later(id: String) = FerryCards.later(Net.text("$BASE/api/channels/${enc(id)}/later", auth))
        override fun remind(id: String, start: Long, on: Boolean) { Net.text("$BASE/api/reminders", auth, JSONObject().put("channelId", id).put("start", start).put("on", on)) }
        override fun channel(id: String): Card? = null
        override fun take() = FerryCards.bells(Net.text("$BASE/api/reminders/take", auth, JSONObject()))
        private fun enc(s: String) = android.net.Uri.encode(s)
    }
    /** Live TV of Harbour's own. */
    val own by lazy { OwnTv(Hub.app) }
    /** Tests have one that only pretends. */
    internal var pretend: Telly? = null
    private val telly: Telly get() = pretend ?: if (own.ready) own else away
    /** Channels play here, rather than in Ferry. */
    val here get() = pretend != null || own.ready
    /** What's in the TV guide. */
    val guide = Listings({ telly })
    /** Hours without a press before asking whether anyone is still watching. */
    val patience get() = if (pretend != null) 1 else own.patience
    /** There is nowhere to get channels from. */
    private val none get() = token.isEmpty() && !here

    /** Channels come from somewhere else now, so everything about them is asked again. */
    fun changed() { at = 0; bells = null; refresh(); guide.refresh() }

    /** Asks something that isn't in a hurry, or does something, and gives back the answer, or null if that went wrong. */
    fun <T> ask(what: String, ask: (Telly) -> T, then: (T?) -> Unit = {}) = Hub.quick.execute {
        val got = runCatching { ask(telly) }.onFailure { Log.w("Harbour", "$what: ${it.message}") }.getOrNull()
        Hub.main.post { then(got) }
    }

    /** Something about a channel is different, so the cards and the guide have to say so. */
    fun altered(what: String, how: (Telly) -> Unit, then: () -> Unit = {}) = ask(what, how) { at = 0; refresh(); guide.refresh(); then() }

    // Channels playing in Harbour itself.

    val paired get() = token.isNotEmpty()

    /** What to play for a channel, leaving out what has been [tried], or why there is nothing. Ferry only ever says so to apps on this TV. */
    fun stream(card: Card, tried: List<String>, chosen: Boolean, still: () -> Boolean, found: (Stream?, Snag?) -> Unit) = Hub.tuner.execute {
        if (!still()) return@execute
        val (stream, snag) = if (none) null to Snag.SILENT else try { telly.stream(FerryCards.channel(card), tried, chosen) } catch (e: Exception) {
            null to if ((e as? HttpFailure)?.code == 404) Snag.OLD else Snag.SILENT
        }
        Hub.main.post { if (still()) found(stream, snag) }
    }

    /** What to play for something shown earlier, or null when there's no recording of it. */
    fun replay(card: Card, show: Show, from: Long, still: () -> Boolean, found: (Stream?) -> Unit) = Hub.tuner.execute {
        if (!still()) return@execute
        val stream = runCatching { telly.replay(FerryCards.channel(card), show, from) }.onFailure { Log.w("Harbour", "A recording: ${it.message}") }.getOrNull()
        Hub.main.post { if (still()) found(stream) }
    }

    fun follows(card: Card, stop: Long, found: (Show?) -> Unit) = Hub.tuner.execute { val next = runCatching { telly.follows(FerryCards.channel(card), stop) }.getOrNull(); Hub.main.post { found(next) } }

    /** Finds out whether the Ferry here is new enough to ask. */
    fun playable(known: () -> Unit) = Hub.tuner.execute {
        val old = !here && try { Net.text("$BASE/api/channels/-/stream", auth, readTimeout = LONGEST_MS); false } catch (e: Exception) { (e as? HttpFailure)?.code == 404 }
        Hub.main.post { dev.sysmoon.harbour.bg.Live.old = old; known() }
    }

    /** The provider hasn't got one Ferry named, so it can stop putting it first. */
    fun failed(card: Card, stream: Stream) = Hub.background("A channel's stream") {
        telly.failed(FerryCards.channel(card), stream.id)
    }

    // Reminders. Ferry keeps them, so they are the same whether they were set here or in its guide.

    /** What is known already about a channel. */
    fun known(card: Card): List<FerryCards.Later> = ("ferry:" + FerryCards.channel(card)).let { id -> FerryCards.known(popular.showing[id] ?: showing[id], System.currentTimeMillis()) }
        .map { p -> p.copy(bell = belled(card, p.start)) }

    private fun belled(card: Card, start: Long) = bells.orEmpty().any { it.id == FerryCards.channel(card) && it.start == start }

    /** The same programmes with the reminders there are now. */
    fun belled(found: List<FerryCards.Found>) = if (bells == null) found else found.map { it.copy(bell = belled(it.channel, it.start)) }

    /** What is on TV by that name, now and to come. Not for a child, and nothing at all if Ferry isn't here, or is too old to say. */
    fun find(text: String, still: () -> Boolean, found: (List<FerryCards.Found>) -> Unit) {
        if (none || Hub.silo.young) return
        Hub.tuner.execute {
            if (!still()) return@execute
            val list = try { telly.find(text) } catch (e: Exception) {
                Log.w("Harbour", "What's on TV: ${e.message}")
                emptyList()
            }
            Hub.main.post { if (still()) found(list) }
        }
    }

    /** What is on a channel now and next. Null when Ferry can't say, and then whether that's because it is an old one. */
    fun later(card: Card, found: (List<FerryCards.Later>?, Boolean) -> Unit) = Hub.tuner.execute {
        var old = false
        val list = try { telly.later(FerryCards.channel(card)) } catch (e: Exception) {
            old = (e as? HttpFailure)?.code == 404
            Log.w("Harbour", "What's on later: ${e.message}")
            null
        }
        Hub.main.post { found(list, old) }
    }

    /** Whether there's a reminder for what [id] has at [start]. */
    fun bell(id: String, start: Long): GuideWords.Bell = bells?.firstOrNull { it.start == start && it.id == id }?.let { if (it.every) GuideWords.Bell.ALWAYS else GuideWords.Bell.ONCE } ?: GuideWords.Bell.NONE

    /** Sets a reminder or takes it off, for that showing or for [every] one. */
    fun remind(card: Card, start: Long, on: Boolean, every: Boolean = false, done: (Boolean) -> Unit) = Hub.quick.execute {
        val ok = runCatching { FerryCards.channel(card).let { id -> if (every) telly.every(id, start, on) else telly.remind(id, start, on) } }.onFailure { Log.w("Harbour", "Reminder: ${it.message}") }.isSuccess
        val set = if (ok) runCatching { telly.bells() }.getOrNull() else null
        Hub.main.post { if (set != null) { bells = set; tick() }; done(ok) }
    }

    /** Shows whatever has come due. Ferry forgets one once it has been handed over, so not unless somebody would see it. */
    fun take() {
        if (none || !Hub.canSay) return
        Hub.tuner.execute {
            val from = telly
            // While it's here, Ferry has some of its own, football above all.
            val all = runCatching { from.take() }.getOrDefault(emptyList()) + if (from === away || !paired) emptyList() else runCatching { away.take() }.getOrDefault(emptyList())
            if (all.isEmpty()) return@execute
            Hub.main.post {
                // The two don't come due at quite the same moment.
                val due = if (from === away) all else all.filter { rung.add(it.key) }
                if (due.isEmpty()) return@post
                val now = System.currentTimeMillis()
                // A child can be told it's nearly time, but not taken there.
                due.forEach { b -> Hub.say(b.notice(now, ::at).let { if (Hub.silo.young) it.copy(opens = "") else it }) }
                bells = bells?.filter { b -> due.none { it.id == b.id && it.start == b.start } }
                tick()
            }
        }
    }

    private val rung = HashSet<String>()

    /** The channel a reminder is about. */
    fun channel(id: String, found: (Card?) -> Unit) = Hub.tuner.execute { val card = runCatching { telly.channel(id) }.getOrNull(); Hub.main.post { found(card) } }

    /** Ferry says one has come due while something else is on. It doesn't say which, so nothing is lost by anyone hearing it, or pretending to be it. */
    class Due : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Hub.ferry.take()
    }

    fun pair(pin: String) {
        val token = Net.json("$BASE/api/pair", body = JSONObject().put("pin", pin).put("label", "Harbour")).getString("token")
        Hub.prefs.edit().putString("ferry.token", token).apply()
        at = 0
    }

    private var saved = emptyList<Card>()

    companion object {
        const val POPULAR = "popular"
        /** Longer than this to say what to play, and it isn't going to. */
        private const val LONGEST_MS = 6_000
        @JvmField var BASE = "http://127.0.0.1:8765"
    }
}
