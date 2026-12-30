package dev.sysmoon.harbour.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.core.SiloTv
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.play.Talents
import dev.sysmoon.harbour.tv.data.SiloDoor
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/**
 * Live TV from Silo: its channels and guide, for the engine, and the stream of whichever is on. Screens on the same channel share one
 * stream of the provider's, which is Silo's business. The addresses it gives work for whoever has them, so they never go in a log.
 */
@OptIn(UnstableApi::class)
class SiloLive(private val silo: SiloLink, private val context: Context) : SiloDoor {
    /**
     * Who to ask as. The channels here are the whole house's, and which of them are a child's is seen to here, so it's never as a child:
     * whoever the account belongs to, or somebody else with no PIN, or who has entered it.
     */
    private fun grown(): Profile? = silo.profiles.filter { !it.child && (!it.pin || silo.proof(it.id) != null) }.let { all -> all.firstOrNull { it.main && !it.pin } ?: all.firstOrNull { !it.pin } ?: all.firstOrNull() }
    override val ready get() = silo.ready && grown() != null
    override fun ask(path: String): String = silo.said(path, (grown() ?: throw IOException("Everybody grown up in Silo has a PIN")).id, null)
    override fun address(path: String) = SiloCards.address(silo.base, path)

    /** One thing at a time, so the last channel has always been given up before the next is asked for. */
    private val work = ScheduledThreadPoolExecutor(1, ThreadFactory { r -> Thread(r, "silo-live").apply { isDaemon = true } }).apply { setKeepAliveTime(1, TimeUnit.MINUTES); allowCoreThreadTimeOut(true) }

    /** What this Silo can do, and which one it is. */
    private class Known(val who: String, val base: String, val able: SiloTv.Able, val home: String, val at: Long)
    private var known: Known? = null
    private fun known(who: Profile, afresh: Boolean = false): Known = known?.takeIf { !afresh && it.who == who.id && it.base == silo.base && SystemClock.elapsedRealtime() - it.at < KNOWN_MS }
        ?: Known(who.id, silo.base, SiloTv.Able(silo.call("/tv/capabilities", who.id, null)), silo.call("/playback/capabilities", who.id, null).getString("installation_id"), SystemClock.elapsedRealtime()).also { known = it }

    /** Channels whose own stream was no good here, and until when they're to come in pieces instead. */
    private val pieces = ConcurrentHashMap<String, Long>()
    /** When each has broken off lately. */
    private val broke = ConcurrentHashMap<String, List<Long>>()

    /** Asks for [channel]. [on] has where to play it from and whether that's in pieces, and [off] why it can't be, or why it's over. Neither is said once it's closed. */
    fun open(channel: String, on: (url: String, pieces: Boolean) -> Unit, off: (Snag) -> Unit) = Line(channel, on, off).also { work.execute(it::start) }

    /** A channel that's on, or on its way. */
    inner class Line internal constructor(private val channel: String, private val on: (String, Boolean) -> Unit, private val off: (Snag) -> Unit) {
        /** It's what the provider sends, untouched. */
        @Volatile private var direct = false
        @Volatile private var over = false
        @Volatile private var held = false
        private var who: Profile? = null
        private var able: SiloTv.Able? = null
        private var id = ""
        private var up = false

        /** They've paused it, or gone on. */
        fun hold(on: Boolean) { held = on; if (up) work.execute { if (!over && id.isNotEmpty()) beat(again = false) } }

        /** Given up, at once. */
        fun close() { over = true; work.execute(::end) }

        /** It isn't any good as it comes, so the next go at this channel is to be in pieces. False if it was already. */
        fun wrong(why: Snag, showing: Boolean): Boolean {
            if (!direct) return false
            val now = SystemClock.elapsedRealtime()
            if (showing) {
                if (why != Snag.DROPPED) return false
                val times = broke[channel].orEmpty().filter { now - it < 60_000 } + now
                broke[channel] = times
                if (times.size < 3) return false
            } else if (why != Snag.BROKEN && why != Snag.NONE && why != Snag.LATE) return false
            Log.w("Harbour", "Channel: no good as it comes (${why.said}), so it's to come in pieces")
            pieces[channel] = now + PIECES_MS
            return true
        }

        internal fun start(): Unit = tell {
            if (over) return@tell
            val w = grown() ?: silo.profile ?: return@tell off(Snag.SILENT)
            who = w
            var k = known(w)
            if (!k.able.live) return@tell off(Snag.STOPPED)
            var whole = (pieces[channel] ?: 0) < SystemClock.elapsedRealtime()
            fun once() = silo.call("/tv/channels/${android.net.Uri.encode(channel)}/session", w.id, JSONObject().put("installation_id", k.home).put("player_instance_id", "harbour-" + silo.deviceId()).put("attempt_id", UUID.randomUUID().toString())
                .put("max_timeshift_window_seconds", 300).put("client_capabilities", SiloTv.skills(Talents.of(context), k.able, Talents.mp2, whole)))
            val o = try { once() } catch (e: HttpFailure) {
                val (type, _) = SiloTv.problem(e.said)
                // Silo has been moved or updated since it was asked about.
                if (type == "installation_changed") k = known(w, afresh = true) else if (type == "validation_failed" && whole) { known = null; whole = false } else throw e
                once()
            }
            able = k.able
            id = o.getString("id")
            look(o)
        }

        /** What's said of something that has gone wrong. */
        private fun tell(what: () -> Unit): Unit = try { what() } catch (e: HttpFailure) {
            val (type, more) = SiloTv.problem(e.said)
            Log.w("Harbour", "Channel: Silo answered ${e.code} $type $more")
            id = ""
            if (!over) off(SiloTv.refused(e.code, type, more)) else Unit
        } catch (e: Exception) {
            Log.w("Harbour", "Channel: Silo isn't answering: $e")
            if (!over) off(Snag.LATE) else Unit
        }

        private fun look(o: JSONObject) {
            if (over) return end()
            when (o.optString("state")) {
                "ended" -> { id = ""; Log.w("Harbour", "Channel: Silo ended it: ${o.optString("end_reason")} ${o.optJSONObject("refusal") ?: ""}"); off(SiloTv.snag(o).let { if (!up && (it == Snag.LATE || it == Snag.DROPPED)) Snag.SPENT else it }) }
                "starting" -> later(LOOK_MS) { tell { look(silo.call("/tv/sessions/$id", who?.id, null)) } }
                else -> {
                    direct = o.optString("delivery") == "direct"
                    up = true
                    beats(o.optInt("heartbeat_interval_seconds", 15))
                    on(address(o.getString(if (direct) "stream_url" else "master_url")), !direct)
                }
            }
        }
        /** If it's still wanted by then, and still the same one. */
        private fun later(ms: Long, what: () -> Unit) { val mine = id; work.schedule({ if (!over && mine.isNotEmpty() && id == mine) what() }, ms, TimeUnit.MILLISECONDS) }

        private fun beats(every: Int): Unit = later(every.coerceIn(1, 40) * 1_000L) { beat(); beats(every) }
        /** Silo keeps a channel for whoever says they're still there. */
        private fun beat(again: Boolean = true) {
            try { silo.call("/tv/sessions/$id/heartbeat", who?.id, JSONObject().put("is_paused", held)).let { if (it.optString("state") == "ended") look(it) } }
            catch (e: HttpFailure) { if (e.code == 410) tell { look(silo.call("/tv/sessions/$id", who?.id, null)) } }
            // What's playing goes on. It can miss a couple of these.
            catch (e: Exception) { if (again) Log.w("Harbour", "Channel: Silo missed a beat: ${e.message}") }
        }

        private fun end() {
            if (id.isEmpty()) return
            val mine = id
            id = ""
            // The provider may only allow so many at once, so it's to be let go of there as well, and not kept in case they're back.
            val now = if (direct || able?.direct == true) "?release=true" else ""
            runCatching { silo.said("/tv/sessions/$mine$now", who?.id, null, "DELETE") }.onFailure { Log.w("Harbour", "Channel: giving it up: ${it.message}") }
        }
    }

    private companion object {
        const val KNOWN_MS = 60 * 60_000L
        const val PIECES_MS = 3 * 60 * 60_000L
        const val LOOK_MS = 500L
    }
}
