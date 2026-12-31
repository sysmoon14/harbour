package dev.sysmoon.harbour.link

import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.sysmoon.harbour.core.Catching
import dev.sysmoon.harbour.core.Recap
import dev.sysmoon.harbour.core.Recaps
import dev.sysmoon.harbour.core.Stop
import dev.sysmoon.harbour.core.Story
import java.util.concurrent.Executor
import org.json.JSONObject

/**
 * Finds out what has happened so far, for as long as somebody is waiting to read it: how Silo's recaps of [id] stand, then any that nobody
 * has wanted before are asked for, and then it looks again until they're there. A title's page and the player both do this, and each has
 * its own way to [ask] Silo, which is done by [hands]. All the rest is on the main thread, and [told] hears whenever there's more to show.
 * With something on, it's [file] and [attempt] that say what, and [place] how far they are through it.
 */
class CatchUp(
    val id: String, private val hands: Executor, private val ask: (path: String, body: JSONObject?) -> JSONObject,
    private val file: String = "", private val attempt: String = "", private val place: Double = 0.0, private val told: () -> Unit,
) {
    val all = Catching()
    /** What Silo has to say of each episode that "previously" goes by. */
    var covered: List<Stop>? = null
        private set
    /** It hasn't answered, more than once. */
    private var silent = false
    private var misses = 0
    private var over = false

    private val main = Handler(Looper.getMainLooper())
    private val again = Runnable(::look)
    private var looking = false
    /** How many have been asked for. What was looked up before the last of them says nothing about that one. */
    private var turn = 0

    /** What to say under it all, and what to say when there's nothing else to. */
    val note: String get() = if (silent) Story.SILENT else all.note
    val why: String get() = if (silent && all.recaps == null) Story.SILENT else all.why

    fun begin() = look()
    fun end() { over = true; main.removeCallbacksAndMessages(null) }

    private fun look() {
        main.removeCallbacks(again)
        if (over || looking) return
        looking = true
        val mine = turn
        val had = covered != null
        hands.execute {
            val got = runCatching {
                val r = Recaps.of(ask(Story.recaps(id, file, place), null))
                val by = file.ifEmpty { r.file }
                // Those it goes by and doesn't mention come with it, or they'd only push the rest about a moment later. Without them there's still the recap.
                r to if (had || by.isEmpty() || r[Recap.Kind.BEFORE]?.bits.isNullOrEmpty()) null else runCatching { Catching.covered(ask(Story.covered(id, by), null)) }.getOrDefault(emptyList())
            }
            main.post {
                looking = false
                if (over) return@post
                if (turn != mine) return@post look()
                got.onSuccess { (r, more) -> if (more != null) covered = more; saw(r) }.onFailure(::missed)
            }
        }
    }

    private fun saw(r: Recaps) {
        misses = 0
        silent = false
        all.saw(r)
        val due = all.due()
        due.forEach { write(it, TRIES) }
        told()
        if (due.isEmpty() && all.waiting) main.postDelayed(again, Catching.AGAIN)
    }

    private fun missed(e: Throwable) {
        Log.w("Harbour", "How the recaps stand: ${e.message}")
        // That's its answer, and it would only be the same again.
        if (e is HttpFailure && e.code in 400..499 && !busy(e)) { all.over(); return told() }
        silent = ++misses > 1
        told()
        main.postDelayed(again, pause(e))
    }

    /** Has one written. When Silo is too busy, or can't be heard, it's asked again [tries] times. Asking twice is no more to it than asking once. */
    private fun write(r: Recap, tries: Int): Unit = hands.execute {
        val wrong = runCatching { ask(Story.write(id), Story.write(r.kind, file, attempt, place)) }.exceptionOrNull()
        main.post {
            if (over) return@post
            if (wrong != null) Log.w("Harbour", "A recap: ${wrong.message}")
            if (wrong != null && busy(wrong) && tries > 0) { main.postDelayed({ write(r, tries - 1) }, pause(wrong)); return@post }
            if (wrong == null) all.begun(r) else all.refused(r)
            turn++
            look()
        }
    }

    /** It may well say something else in a moment. */
    private fun busy(e: Throwable) = e !is HttpFailure || e.code == 429 || e.code !in 400..499
    private fun pause(e: Throwable) = maxOf(Catching.AGAIN, (e as? HttpFailure)?.again.let { (it ?: 0).coerceAtMost(30) * 1000L })

    private companion object { const val TRIES = 2 }
}
