package dev.sysmoon.harbour.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.LiveTv
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ferry on this TV. */
class FerryLink {
    private val token get() = Hub.prefs.getString("ferry.token", "").orEmpty()
    private val auth get() = mapOf("Authorization" to "Bearer $token")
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
        if (token.isEmpty() || (at > 0 && now - at < if (home) 20_000 else if (over) 55_000 else 10 * 60_000)) return tick()
        at = now
        // What follows is known already, so nothing waits for the answer.
        tick()
        Hub.background("Ferry favourites") {
            val next = try { FerryCards.favourites(Net.text("$BASE/api/favourites", auth)) } catch (e: Exception) {
                // Ferry may still be waking up with the TV.
                Hub.main.post { at = now - 8 * 60_000 }
                throw e
            }
            // An older Ferry doesn't know what's on. The channels are still worth having.
            val on = runCatching { FerryCards.showing(Net.text("$BASE/api/favourites/now", auth)) }.getOrDefault(emptyMap())
            val most = runCatching { FerryCards.popular(Net.text("$BASE/api/popular/now", auth)) }.getOrDefault(FerryCards.Popular(emptyList(), emptyMap()))
            val set = runCatching { FerryCards.bells(Net.text("$BASE/api/reminders", auth)) }.getOrNull()
            Hub.main.post { cards = next; showing = on; popular = most; bells = set; tick() }
        }
    }

    /** Every minute while the home screen is showing: moves the bars along, and asks again before the listings run out. */
    fun tick() {
        if (cards.isEmpty() && popular.cards.isEmpty()) return
        val now = System.currentTimeMillis()
        val mine = ringed(FerryCards.on(cards, showing, now, ::at), now) + FerryCards.links
        // Only what is still on, and never for a child: what everyone's watching at ten at night isn't for them.
        val most = if (Hub.silo.young) emptyList() else ringed(FerryCards.on(popular.cards, popular.showing, now, ::at).filter { it.now.isNotEmpty() }, now)
        Hub.lay(Hub.LIVE, if (most.isEmpty()) listOf(Row("only", "", mine)) else listOf(Row("only", "Your channels", mine), Row(POPULAR, "Popular now", most)), save = null)
        // Popular last night is no use this morning, so only your own are kept for next time.
        if (mine != saved) { saved = mine; Hub.keep(Hub.LIVE, listOf(Row("only", "", mine))) }
    }

    private fun at(t: Long): String = clock.format(Date(t))
    private fun ringed(cards: List<Card>, now: Long) = bells?.takeIf { !Hub.silo.young }?.let { FerryCards.ring(cards, it, now, ::at) } ?: cards

    // Channels playing in Harbour itself.

    val paired get() = token.isNotEmpty()

    /** What to play for a channel, leaving out what has been [tried], or why there is nothing. Ferry only ever says so to apps on this TV. */
    fun stream(card: Card, tried: List<String>, still: () -> Boolean, found: (Stream?, Snag?) -> Unit) = Hub.tuner.execute {
        if (!still()) return@execute
        val (stream, snag) = if (!paired) null to Snag.SILENT else try {
            LiveTv.of(Net.text("$BASE/api/channels/${id(card)}/stream?max=1080" + tried.joinToString("") { "&skip=" + android.net.Uri.encode(it) }, auth, readTimeout = LONGEST_MS))
        } catch (e: Exception) {
            null to if ((e as? HttpFailure)?.code == 404) Snag.OLD else Snag.SILENT
        }
        Hub.main.post { if (still()) found(stream, snag) }
    }

    /** Finds out whether the Ferry here is new enough to ask. */
    fun playable(known: () -> Unit) = Hub.tuner.execute {
        val old = try { Net.text("$BASE/api/channels/-/stream", auth, readTimeout = LONGEST_MS); false } catch (e: Exception) { (e as? HttpFailure)?.code == 404 }
        Hub.main.post { dev.sysmoon.harbour.bg.Live.old = old; known() }
    }

    /** The provider hasn't got one Ferry named, so it can stop putting it first. */
    fun failed(card: Card, stream: Stream) = Hub.background("A channel's stream") {
        Net.text("$BASE/api/channels/${id(card)}/stream/failed", auth, JSONObject().put("stream", stream.id))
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
        if (token.isEmpty() || Hub.silo.young) return
        Hub.hands.execute {
            if (!still()) return@execute
            val list = try { FerryCards.found(Net.text("$BASE/api/programmes?q=${android.net.Uri.encode(text)}", auth)) } catch (e: Exception) {
                Log.w("Harbour", "What's on TV: ${e.message}")
                emptyList()
            }
            Hub.main.post { if (still()) found(list) }
        }
    }

    /** What is on a channel now and next. Null when Ferry can't say, and then whether that's because it is an old one. */
    fun later(card: Card, found: (List<FerryCards.Later>?, Boolean) -> Unit) = Hub.quick.execute {
        var old = false
        val list = try { FerryCards.later(Net.text("$BASE/api/channels/${id(card)}/later", auth)) } catch (e: Exception) {
            old = (e as? HttpFailure)?.code == 404
            Log.w("Harbour", "What's on later: ${e.message}")
            null
        }
        Hub.main.post { found(list, old) }
    }

    /** Sets a reminder or takes it off. */
    fun remind(card: Card, start: Long, on: Boolean, done: (Boolean) -> Unit) = Hub.quick.execute {
        val ok = runCatching { Net.text("$BASE/api/reminders", auth, JSONObject().put("channelId", FerryCards.channel(card)).put("start", start).put("on", on)) }.onFailure { Log.w("Harbour", "Reminder: ${it.message}") }.isSuccess
        val set = if (ok) runCatching { FerryCards.bells(Net.text("$BASE/api/reminders", auth)) }.getOrNull() else null
        Hub.main.post { if (set != null) { bells = set; tick() }; done(ok) }
    }

    private fun id(card: Card) = android.net.Uri.encode(FerryCards.channel(card))

    /** Shows whatever has come due. Ferry forgets one once it has been handed over, so not unless somebody would see it. */
    fun take() {
        if (token.isEmpty() || !Hub.canSay) return
        Hub.hands.execute {
            val due = runCatching { FerryCards.bells(Net.text("$BASE/api/reminders/take", auth, JSONObject())) }.getOrDefault(emptyList())
            if (due.isEmpty()) return@execute
            Hub.main.post {
                val now = System.currentTimeMillis()
                // A child can be told it's nearly time, but not taken there.
                due.forEach { b -> Hub.say(b.notice(now, ::at).let { if (Hub.silo.young) it.copy(opens = "") else it }) }
                bells = bells?.filter { b -> due.none { it.id == b.id && it.start == b.start } }
                tick()
            }
        }
    }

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
