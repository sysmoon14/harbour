package dev.sysmoon.harbour.play

import android.os.Handler
import android.os.SystemClock
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What's playing, for phones nearby, and what they ask for: the player's end of [dev.sysmoon.harbour.link.PhoneDoor], which stays with
 * the home screen. One thread waits for something to do and another says how things are, as that can't wait for the first. [state]
 * and [act] are asked for on the main thread, and [act] says whether it could.
 */
class Phones(private val counter: Counter, private val main: Handler, private val state: () -> JSONObject, private val act: (JSONObject) -> Boolean) {
    private val says = Executors.newSingleThreadExecutor { Thread(it, "phones nearby say").apply { isDaemon = true } }
    private val due = AtomicBoolean()
    @Volatile private var over = false
    /** Somebody has it on their phone, so it's kept up to the second. Otherwise only what changes is said. */
    @Volatile private var watched = false
    private var last = ""
    private var lastAt = 0L
    /** When it was last worked out how things are, whether or not that was anything new. */
    private var looked = 0L

    fun start() = Thread({
        while (!over) {
            val o = runCatching { counter.next(WAIT) }.getOrNull()
            if (over) break
            if (o == null) { Thread.sleep(2_000); continue }
            val was = watched
            watched = o.optBoolean("watched")
            if (watched && !was) main.post { say(true) }
            o.optJSONObject("command")?.let { c -> main.post { if (!over) { val ok = runCatching { act(c) }.getOrDefault(false); tell { counter.did(o.getLong("id"), ok) }; say(true) } } }
        }
    }, "phones nearby").apply { isDaemon = true }.start()

    /** Main thread. Something may have changed, or time has gone by. */
    fun say(anyway: Boolean = false) {
        if (over) return
        val now = SystemClock.elapsedRealtime()
        if (!anyway && now - looked < 1_000 && !watched) return
        looked = now
        val o = state()
        val key = JSONObject(o.toString()).apply { remove("currentTime") }.toString()
        if (!anyway && key == last && (!watched || now - lastAt < 1_000)) return
        last = key
        lastAt = now
        newest = o
        if (due.compareAndSet(false, true)) tell { due.set(false); counter.on(newest) }
    }
    @Volatile private var newest = JSONObject()

    private fun tell(what: () -> Unit) { if (!says.isShutdown) says.execute { runCatching(what) } }

    /** They've gone back, with the remote. */
    fun back() = tell { counter.back() }

    /** Main thread. Nothing's on, and that's the last of it. */
    fun close() { if (over) return; over = true; tell { counter.off() }; says.shutdown() }

    private companion object { const val WAIT = 10_000L }
}
