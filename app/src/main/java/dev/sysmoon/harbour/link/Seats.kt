package dev.sysmoon.harbour.link

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Attempt
import dev.sysmoon.harbour.core.Decision
import dev.sysmoon.harbour.core.Ident
import dev.sysmoon.harbour.core.Mark
import dev.sysmoon.harbour.play.Talents
import dev.sysmoon.harbour.tv.FromSilo
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.net.Asks
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import dev.sysmoon.harbour.tv.silo
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking

/** Silo's live TV, as whoever is signed in here. */
internal class SiloAsks(private val silo: SiloLink) : Asks {
    override fun ask(path: String, who: String, body: String?, method: String?): String {
        if (!silo.ready) throw IOException("This TV isn\u2019t signed in to Silo")
        // Asking for a channel twice would be two of them, so if there's no answer to that one it's left there.
        return try { silo.said(path, who, body?.let(::JSONObject), method, patience = if (path.endsWith("/session")) START_MS else 0, why = true) } catch (e: HttpFailure) { throw No.of(e.code, e.said, e.again) }
    }
    override val whose get() = silo.grown
    override val children get() = silo.children
    override fun address(path: String) = if ("://" in path) path else silo.base + path

    private companion object { const val START_MS = 8_000 }
}

/**
 * Something to play, and what has to be let go of afterwards: a [seat] in front of a channel, or a [reel], where the channel is made from the library.
 * What a reel plays is a film like any other, so it begins [from] so many milliseconds into it, and there are [left] more until the channel moves on to something else.
 */
class Place internal constructor(val url: String, val hls: Boolean, internal val who: String, internal val seat: SiloTv.Seat? = null, internal val reel: Reel? = null, /** What to add to the player's clock, in seconds, for how far into the film it is. */ val offset: Double = 0.0, val from: Long = 0, val left: Long = 0,
    /** It's what Silo has kept, so it can be gone back in, and it isn't given up with whatever is playing it. */ val kept: Boolean = false) {
    /** [at] is how many seconds into it things were when it [began]. */
    internal class Reel(val channel: String, val file: String, val session: String, val attempt: Attempt, var at: Double, var began: Long)
    val made get() = reel != null
}

/** A channel's logo to go over its picture, and [marks], the parts of what's on that it may have to keep off. */
class Wears(val ident: Ident, val logo: Bitmap, val marks: List<Mark>)

/**
 * This TV's seat in front of one of Silo's channels. There's only ever the one, as there's only ever one channel on. Taking it and letting go of it happen in order
 * and on a thread of their own, as Silo can be a while about either and nobody should have to wait for it with the remote in their hand.
 */
@OptIn(UnstableApi::class)
class Seats(private val context: Context, private val silo: SiloLink, private val tv: () -> Tv) {
    private val turns = one("seats")
    private val beats = one("seat beats")
    private val logos = one("channel logos")
    private fun one(name: String): ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(ThreadFactory { Thread(it, name).apply { isDaemon = true } })

    /** Only on [turns]. */
    private var now: Place? = null
    private var beat: ScheduledFuture<*>? = null
    /** Whoever is watching has stopped it where it is. */
    @Volatile var held = false

    /** What this TV can play. A channel that comes in a way it can is sent just as it is, which is quickest, and no work for Silo. */
    private val able by lazy {
        val hevc = Talents.of(context).decoders.firstOrNull { it.codec == "hevc" }
        SiloTv.Able(hevc != null, hdr = if (hevc != null && 10 in hevc.depths) listOf("hdr10", "hlg") else emptyList())
    }

    // What Silo keeps of a channel while somebody watches, to go back in. It only does that for one it sends in pieces, which takes longer to start and
    // has less sound. So the channel comes just as it is, and there's a second seat in front of it, for what's kept. The provider still only sends the one.

    private val keeper = one("seat for what's kept")
    private class Kept(val channel: String, val seat: SiloTv.Seat) { var beat: ScheduledFuture<*>? = null }
    @Volatile private var kept: Kept? = null
    @Volatile private var wanted: String? = null
    /** Whoever Silo keeps nothing for, which goes for a child. */
    private val none = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Has the channel at [stream] kept from here on, or none. Nobody is told if it can't be: it's only that there's no going back. */
    fun keep(stream: String?) {
        val channel = stream?.let(FromSilo::channel)
        if (channel == wanted) return
        wanted = channel
        runCatching { keeper.execute {
            if (kept?.channel != wanted) forget()
            val who = silo.watching ?: return@execute
            if (channel == null || channel != wanted || kept != null || who in none) return@execute
            val seat = runCatching { tv().silo.silo.sit(who, channel, "harbour-kept-" + silo.deviceId(), able, direct = false) { wanted == channel } }.onFailure { Log.i("Harbour", "Silo isn\u2019t keeping this channel: ${it.message}") }.getOrNull() ?: return@execute
            if (seat.keeps <= 0) none += who
            if (seat.keeps <= 0 || wanted != channel) return@execute tv().silo.leave(seat)
            val k = Kept(channel, seat)
            kept = k
            // Straight away as well, as it can't say how far back it goes until there's some of it.
            k.beat = beats.scheduleWithFixedDelay({ if (runCatching { !tv().silo.stay(seat, held) }.getOrDefault(false)) { if (kept === k) kept = null; throw IllegalStateException("It has gone, so that's that") } }, 2, minOf(seat.beat, 10).toLong(), TimeUnit.SECONDS)
        } }
    }
    /** The earliest moment there is of the channel at [stream], or null when none of it is kept. */
    fun since(stream: String): Long? = kept?.takeIf { it.channel == FromSilo.channel(stream) }?.seat?.since?.takeIf { it > 0 }
    private fun forget() = synchronized(this) { kept.also { kept = null } }?.let { it.beat?.cancel(false); runCatching { tv().silo.leave(it.seat) } }

    /** Takes a seat at [stream], for as long as it's [still] wanted, and says how that went on a thread of its own. It's nothing at all if it wasn't wanted by then. */
    fun sit(stream: String, still: () -> Boolean, then: (Result<Place?>) -> Unit) {
        try { turns.execute {
            then(runCatching {
                if (!still()) return@runCatching null
                val who = silo.watching ?: throw No(403, "permission_denied")
                // Silo only knows that the last one is over with if it was the same person's.
                // And one that's made from the library is somewhere else altogether.
                val made = FromSilo.made(stream)
                FromSilo.moment(stream)?.let { at ->
                    val k = kept?.takeIf { it.channel == FromSilo.channel(stream) && it.seat.who == who } ?: throw No(410, "tv_session_ended")
                    held = false
                    return@runCatching Place(k.seat.url, true, who, seat = k.seat, from = (at - k.seat.since).coerceAtLeast(EDGE_MS), kept = true)
                }
                // A provider with only the one stream to give can't give another until everybody has left the last.
                if (kept != null && kept?.channel != FromSilo.channel(stream)) forget()
                now?.let { if (it.who != who || it.made || made != null) go(it) }
                val began = SystemClock.elapsedRealtime()
                if (made != null) return@runCatching roll(made, who, still)?.also { p ->
                    Log.i("Harbour", "Silo had what's on ready in ${SystemClock.elapsedRealtime() - began} ms")
                    held = false
                    now = p
                    beat?.cancel(false)
                    beat = beats.scheduleWithFixedDelay({ runCatching { tell(p) } }, TELL, TELL, TimeUnit.SECONDS)
                }
                // The same for as long as Harbour is on this TV, so that one it never got to let go of doesn't outlast the next.
                tv().silo.sit(stream, who, "harbour-live-" + silo.deviceId(), able, still)?.let { Place(it.url, it.hls, who, seat = it) }?.also { p ->
                    val s = p.seat!!
                    Log.i("Harbour", "Silo had a channel ready in ${SystemClock.elapsedRealtime() - began} ms, " + if (s.hls) "made for this TV" else "as it comes")
                    held = false
                    now = p
                    beat?.cancel(false)
                    beat = beats.scheduleWithFixedDelay({ if (runCatching { !tv().silo.stay(s, held) }.getOrDefault(false)) throw IllegalStateException("It has gone, so that's that") }, s.beat.toLong(), s.beat.toLong(), TimeUnit.SECONDS)
                }
            })
        } } catch (e: RejectedExecutionException) { then(Result.failure(IOException("The channels come from somewhere else now"))) }
    }

    /**
     * What a channel made from the library has on, from where it has got to. Silo is told that it's a channel being watched, so that it isn't kept as somewhere to carry on from.
     */
    private fun roll(channel: String, who: String, still: () -> Boolean): Place? {
        val asks = SiloAsks(silo)
        var slot = tv().silo.silo.tune(who, channel)
        // It's all but over, and what's next is worth waiting for instead.
        if (slot.left in 1..NEARLY_MS) {
            // Nobody else gets a turn meanwhile, so it's for no longer than it's wanted.
            val until = SystemClock.elapsedRealtime() + slot.left + 100
            while (still() && SystemClock.elapsedRealtime() < until) Thread.sleep(50)
            if (!still()) return null
            slot = tv().silo.silo.tune(who, channel)
        }
        if (!still()) return null
        val told = SystemClock.elapsedRealtime()
        fun start(home: String): Pair<Attempt, JSONObject> {
            val a = Attempt(UUID.randomUUID().toString(), home, who) { UUID.randomUUID().toString() }
            val body = a.start(slot.file, slot.at + (SystemClock.elapsedRealtime() - told) / 1000.0, null).put("origin", "tv").put("progress_persistence", "client")
            return a to JSONObject(asks.ask("/playback/start", who, Talents.of(context).join(body).toString(), "POST"))
        }
        // As for a film: the server may have been set up afresh since it was last asked who it was.
        val (attempt, answer) = try { start(Hub.prefs.getString("silo.home", null) ?: silo.player.home(who, null)) } catch (e: No) { if (e.code != 409) throw e; start(silo.player.home(who, null)) }
        val plan = when (val d = Decision.of(answer, silo.base + "/api/v2")) { is Decision.Play -> d.plan; is Decision.No -> throw No(409, d.reason, d.message) }
        val now = SystemClock.elapsedRealtime()
        return Place(plan.url, plan.hls, who, reel = Place.Reel(channel, slot.file, plan.session, attempt, slot.at, told), offset = plan.offset, from = (plan.start * 1000).toLong(), left = (slot.left - (now - told)).coerceAtLeast(0))
    }

    /**
     * The logo Silo has for over the picture at [p], told on a thread of its own, as nothing waits for this. It's asked for with
     * each programme, so a change made in Silo is here by the next. Null when there's none, or it isn't to be had.
     */
    fun wears(p: Place, then: (Wears?) -> Unit) { val r = p.reel ?: return; runCatching { logos.execute { then(runCatching {
        val asks = SiloAsks(silo)
        val o = JSONObject(asks.ask("/tv/channels/${r.channel}", p.who))
        val ident = Ident.of(o.optJSONObject("on_screen_logo"))
        val logo = o.optString("on_screen_logo_url")
        if (ident == null || logo.isEmpty()) return@runCatching null
        // Not knowing where the credits are is no reason to go without.
        val marks = if (ident.clear) runCatching { Ident.marks(JSONObject(asks.ask("/markers/files/${r.file}", p.who))) }.getOrDefault(emptyList()) else emptyList()
        Wears(ident, Hub.art.ident(asks.address(logo)), marks)
    }.onFailure { Log.i("Harbour", "No logo for over the channel: ${it.message}") }.getOrNull()) } } }

    /** Where it has got to, or near enough. It's only so that Silo knows somebody is still there. */
    private fun tell(p: Place) {
        val r = p.reel!!
        val t = SystemClock.elapsedRealtime()
        val body = synchronized(r) { if (!held) r.at += (t - r.began) / 1000.0; r.began = t; r.attempt.progress(r.at, held) }
        SiloAsks(silo).ask("/playback/${r.session}/progress", p.who, body.toString(), "POST")
    }

    /** It's over with. Another channel straight after says so by itself, so there's a moment's wait to see. */
    fun leave(seat: Place) { try { turns.schedule({ if (now === seat) go(seat) }, SOON_MS, TimeUnit.MILLISECONDS) } catch (e: RejectedExecutionException) { /* [close] has seen to it. */ } }

    /** [stream] came up, or they didn't stay to see. That's for Harbour channels to know, and nobody waits for it. */
    fun well(stream: String) { runCatching { beats.execute { runCatching { runBlocking { tv().silo.well(stream) } } } } }

    private fun go(p: Place) { beat?.cancel(false); beat = null; now = null; runCatching { p.seat?.let { tv().silo.leave(it) } ?: p.reel!!.let { r -> SiloAsks(silo).ask("/playback/${r.session}", p.who, synchronized(r) { r.attempt.stop(r.at) }.toString(), "DELETE") } }.onFailure { Log.w("Harbour", "Letting go of a channel: ${it.message}") } }

    /** The engine is about to be another one. */
    fun close() { wanted = null; runCatching { turns.execute { now?.let(::go); forget() } }; turns.shutdown(); keeper.shutdown(); logos.shutdown(); beats.shutdown() }

    private companion object {
        const val SOON_MS = 400L
        /** Seconds between saying that it's still being watched. */
        const val TELL = 10L
        const val NEARLY_MS = 3_000L
        /** What's kept goes from its far end as more of it comes. */
        const val EDGE_MS = 5_000L
    }
}
