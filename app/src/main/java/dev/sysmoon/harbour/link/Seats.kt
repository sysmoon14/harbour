package dev.sysmoon.harbour.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.play.Talents
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.net.Asks
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import org.json.JSONObject
import java.io.IOException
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
 * This TV's seat in front of one of Silo's channels. There's only ever the one, as there's only ever one channel on. Taking it and letting go of it happen in order
 * and on a thread of their own, as Silo can be a while about either and nobody should have to wait for it with the remote in their hand.
 */
@OptIn(UnstableApi::class)
class Seats(private val context: Context, private val silo: SiloLink, private val tv: () -> Tv) {
    private val turns = one("seats")
    private val beats = one("seat beats")
    private fun one(name: String): ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(ThreadFactory { Thread(it, name).apply { isDaemon = true } })

    /** Only on [turns]. */
    private var now: SiloTv.Seat? = null
    private var beat: ScheduledFuture<*>? = null
    /** Whoever is watching has stopped it where it is. */
    @Volatile var held = false

    /** What this TV can play. A channel that comes in a way it can is sent just as it is, which is quickest, and no work for Silo. */
    private val able by lazy {
        val hevc = Talents.of(context).decoders.firstOrNull { it.codec == "hevc" }
        SiloTv.Able(hevc != null, hdr = if (hevc != null && 10 in hevc.depths) listOf("hdr10", "hlg") else emptyList())
    }

    /** Takes a seat at [stream], for as long as it's [still] wanted, and says how that went on a thread of its own. It's nothing at all if it wasn't wanted by then. */
    fun sit(stream: String, still: () -> Boolean, then: (Result<SiloTv.Seat?>) -> Unit) {
        try { turns.execute {
            then(runCatching {
                if (!still()) return@runCatching null
                val who = silo.watching ?: throw No(403, "permission_denied")
                // Silo only knows that the last one is over with if it was the same person's.
                now?.let { if (it.who != who) go(it) }
                val began = SystemClock.elapsedRealtime()
                // The same for as long as Harbour is on this TV, so that one it never got to let go of doesn't outlast the next.
                tv().sit(stream, who, "harbour-live-" + silo.deviceId(), able, still)?.also { s ->
                    Log.i("Harbour", "Silo had a channel ready in ${SystemClock.elapsedRealtime() - began} ms, " + if (s.hls) "made for this TV" else "as it comes")
                    held = false
                    now = s
                    beat?.cancel(false)
                    beat = beats.scheduleWithFixedDelay({ if (runCatching { !tv().stay(s, held) }.getOrDefault(false)) throw IllegalStateException("It has gone, so that's that") }, s.beat.toLong(), s.beat.toLong(), TimeUnit.SECONDS)
                }
            })
        } } catch (e: RejectedExecutionException) { then(Result.failure(IOException("The channels come from somewhere else now"))) }
    }

    /** It's over with. Another channel straight after says so by itself, so there's a moment's wait to see. */
    fun leave(seat: SiloTv.Seat) { try { turns.schedule({ if (now === seat) go(seat) }, SOON_MS, TimeUnit.MILLISECONDS) } catch (e: RejectedExecutionException) { /* [close] has seen to it. */ } }

    /** [stream] came up, or they didn't stay to see. That's for Harbour channels to know, and nobody waits for it. */
    fun well(stream: String) { runCatching { beats.execute { runCatching { runBlocking { tv().well(stream) } } } } }

    private fun go(seat: SiloTv.Seat) { beat?.cancel(false); beat = null; now = null; runCatching { tv().leave(seat) }.onFailure { Log.w("Harbour", "Letting go of a channel: ${it.message}") } }

    /** The engine is about to be another one. */
    fun close() { runCatching { turns.execute { now?.let(::go) } }; turns.shutdown(); beats.shutdown() }

    private companion object { const val SOON_MS = 400L }
}
