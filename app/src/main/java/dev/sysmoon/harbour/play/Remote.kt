package dev.sysmoon.harbour.play

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.core.Command
import dev.sysmoon.harbour.core.Handset
import dev.sysmoon.harbour.core.Playing
import dev.sysmoon.harbour.core.Roster
import dev.sysmoon.harbour.link.HttpFailure
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What's playing, as Silo's phone app sees it, and what it asks for. One thread waits for something to be said, and another says what has
 * changed here meanwhile, as that can't wait for the first. [act] is what does as it's asked, on the main thread, and it answers each thing once.
 */
class Remote(name: String, private val main: Handler, private val ask: (path: String, body: JSONObject) -> JSONObject, private val act: (Command) -> Unit, private val seen: (Roster, Long) -> Unit) {
    private val set = Handset(name)
    private val says = Executors.newSingleThreadExecutor()
    private val due = AtomicBoolean()
    /** What's on. Null while nothing is, or it isn't on the screen yet. */
    @Volatile var playing: Playing? = null
        private set
    @Volatile private var over = false
    /** Everything that has been asked for lately, and what was said. The server asks again if it didn't hear. */
    private val answers = object : LinkedHashMap<String, JSONObject?>() { override fun removeEldestEntry(e: Map.Entry<String, JSONObject?>) = size > 64 }

    /** By the server's clock. */
    fun now(): Long? = set.server(SystemClock.elapsedRealtime())

    fun start() = Thread({ runCatching { listen() }.onFailure { Log.w("Harbour", "Phones: ${it.message}") } }, "phones").apply { isDaemon = true }.start()
    fun close() { over = true; says.shutdown() }

    /** [next] is how things are now. If it's anything but time going by, it's said at once. */
    fun tell(next: Playing?) {
        val had = playing
        playing = next
        val t = SystemClock.elapsedRealtime()
        if (had?.session == next?.session && had?.paused == next?.paused && had?.sound == next?.sound && had?.words == next?.words && (next == null || kotlin.math.abs(had!!.position(t) - next.position(t)) < 1.0)) return
        if (over || says.isShutdown || !due.compareAndSet(false, true)) return
        says.execute { due.set(false); if (!over) runCatching { sync(0) } }
    }

    /** Says how something asked for has gone. */
    fun answer(id: String, result: String, with: Playing? = playing) {
        val body = set.answer(id, result, with, SystemClock.elapsedRealtime())
        synchronized(answers) { answers[id] = body }
        if (!says.isShutdown) says.execute { respond(body) }
    }

    /** On a worker, for something that's to be said before this is gone. */
    fun respond(body: JSONObject) { runCatching { ask("/playback/remote/responses", body) }.onFailure { Log.w("Harbour", "Answering a phone: ${it.message}") } }
    fun body(id: String, result: String, with: Playing?) = set.answer(id, result, with, SystemClock.elapsedRealtime())

    private fun sync(wait: Int): Roster? {
        val sent = SystemClock.elapsedRealtime()
        fun say() = ask("/playback/remote/sync", set.sync(playing, sent, wait))
        val said = try { say() } catch (e: HttpFailure) { if (set.simpler(e.code)) say() else throw e }
        val got = SystemClock.elapsedRealtime()
        val r = set.heard(said, sent, got, wait) ?: return null
        val next = r.commands.firstOrNull()
        val (known, had) = synchronized(answers) { if (next == null) true to null else (next.id in answers) to answers[next.id] }
        if (next != null && !known) { synchronized(answers) { answers[next.id] = null }; main.post { if (!over) act(next) } }
        else if (had != null) respond(had)
        main.post { if (!over) seen(r, got) }
        return r
    }

    /** One that's being seen to already, as it's what this was opened for. */
    fun knows(id: String) = synchronized(answers) { answers[id] = null }

    private fun listen() {
        var wait = 0
        var rest = 1_000L
        while (!over) {
            val began = SystemClock.elapsedRealtime()
            try {
                val r = sync(wait)
                rest = 1_000
                if (r != null && r.commands.isNotEmpty()) { wait = 0; Thread.sleep(750); continue }
                if (r == null || wait > 0 && SystemClock.elapsedRealtime() - began < 500) Thread.sleep(500)
                wait = WAIT
            } catch (e: Exception) {
                // It's between one film and the next, or the server doesn't do this any more.
                if (e is HttpFailure && e.code in 400..499 && e.code != 409 && e.code != 429) return
                wait = 0
                Thread.sleep(rest)
                rest = (rest * 2).coerceAtMost(30_000)
            }
        }
    }

    private companion object { const val WAIT = 10_000 }
}
