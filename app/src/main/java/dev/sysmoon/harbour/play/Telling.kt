package dev.sysmoon.harbour.play

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import dev.sysmoon.harbour.core.Ask
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.Heard
import dev.sysmoon.harbour.core.Here
import dev.sysmoon.harbour.core.JustSaid
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Reply
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.core.Stop
import dev.sysmoon.harbour.core.Story
import dev.sysmoon.harbour.link.CatchUp
import dev.sysmoon.harbour.link.Ears
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.direction
import java.util.concurrent.Executors
import org.json.JSONObject

/** What's on, as far as its story goes: which [file] of it, what Silo calls this [attempt] at it, and who it's for. [here] is everything but how far they are. */
class Tale(val id: String, val file: String, val attempt: String, val here: Here, val person: String, val proof: String?)

/**
 * What Silo can tell of the story while a film waits: what was just said, as soon as it's paused, and beside it the answer to a question
 * or what has happened so far. The first is only the subtitles read back. The others are written by an AI, which somebody pays for, so
 * nothing is asked of that until somebody here has. All of it on the main thread but what's handed to [hands].
 */
class Telling(private val screen: Activity, private val controls: Controls, private val beside: Beside, private val film: Film) {
    /** The player, as far as this has anything to do with it. */
    interface Film {
        /** Null until there's something on. */
        val tale: Tale?
        val place: Double
        val paused: Boolean
        /** They have the words of it on the screen already. */
        val reading: Boolean
        fun pause(on: Boolean)
        /** Tells Silo where they are, which is what it goes by, and gives where it said that was. */
        fun tell(): Double
        /** On a worker. Waits for Silo to have heard everything it's being told. */
        fun told()
        /** On a worker. [patience] is for what takes a while, in milliseconds, and is only asked once. */
        fun ask(of: Tale, path: String, body: JSONObject?, patience: Int = 0): JSONObject
    }

    /** Which of them there are for whoever is watching. */
    var can = emptySet<String>()
    val asks get() = Story.ASK in can
    /** Whether there could be anything to catch up on, [at] that many seconds in. There's nothing before the first of a show. */
    fun recaps(at: Double) = Story.RECAPS in can && film.tale?.here.let { h -> h != null && (at >= Story.BEGUN || !h.film && h.series > 0 && (h.series > 1 || h.number > 1)) }

    private val main = Handler(Looper.getMainLooper())
    /** As many at once as there are, as an answer can take a minute and nothing should wait behind that. */
    private val hands = Executors.newCachedThreadPool()
    /** Goes up when what was being waited for no longer is. */
    private var turn = 0
    private var gone = false

    // What was just said.

    private var quoting = 0

    /** They've stopped it, or gone somewhere else while it's stopped. Anything else, and there's nothing to say. [after] is how long to leave it to get there. */
    fun quote(after: Long = 0) {
        val mine = ++quoting
        controls.said = emptyList()
        val t = film.tale ?: return
        if (Story.SAID !in can || !film.paused || film.reading) return
        if (after > 0) main.postDelayed({ if (mine == quoting) lines(t, film.place, mine, READS) }, after) else lines(t, film.place, mine, READS)
    }

    /** Silo reads all of a film's subtitles the first time, which can take it a minute. It's only worth waiting for while they're still sitting there. */
    private fun lines(t: Tale, at: Double, mine: Int, tries: Int): Unit = hands.execute {
        val got = runCatching { JustSaid.of(film.ask(t, JustSaid.path(t.id, t.file, at), null), at) }
        main.post {
            if (mine != quoting || gone) return@post
            val wrong = got.exceptionOrNull()
            if (wrong != null) Log.w("Harbour", "What was just said: ${wrong.message}")
            if (got.getOrNull()?.waits == true || (wrong as? HttpFailure)?.code == 503) { if (tries > 0) main.postDelayed({ if (mine == quoting) lines(t, at, mine, tries - 1) }, AGAIN) }
            else controls.said = got.getOrNull()?.lines.orEmpty()
        }
    }

    // Beside the film.

    val open get() = beside.open
    /** It was playing until this was opened. */
    private var playing = false
    private var upTo = ""

    /** The film stops for it. The panel is there first, or the controls would come up for that and go again. */
    private fun halt(show: () -> Unit) {
        val new = !beside.open
        if (new) { playing = !film.paused; upTo = Skip.clock(film.place) }
        show()
        if (new && playing) film.pause(true)
    }

    /** Puts it away, and whatever it was waiting for. */
    fun shut() {
        turn++
        if (hearing.isInitialized()) ears.hush()
        catching?.end()
        catching = null
        wanted = false
        beside.close()
    }

    /** Puts it away, and has everything as it was before it was opened. */
    fun back() {
        val on = playing
        shut()
        if (on) film.pause(false)
    }

    private fun carryOn() { shut(); film.pause(false) }

    /** What's on is over, or about to be something else. If that's only for Android to ask about the microphone, there's still a question to come. */
    fun end() { val still = wanted; shut(); wanted = still; quoting++; controls.said = emptyList() }

    /** Something is on, and it may be what was on before that. It comes back paused, whatever it was doing when they asked. */
    fun begun() {
        if (!wanted) return
        wanted = false
        val on = playing
        if (deaf) halt { unheard(Heard.DENIED) } else ask()
        playing = on
    }

    fun close() { end(); gone = true; hands.shutdown() }

    // What has happened so far.

    private var catching: CatchUp? = null

    fun recap() {
        val t = film.tale ?: return
        val at = film.place
        // Until Silo has said which there are.
        halt { beside.recap(listOf(if (at >= Story.BEGUN) Stop("", if (t.here.film) "So far" else "So far in this episode", now = true, writing = true, upTo = "up to $upTo") else Stop("", "Earlier episodes", writing = true)), "", "") }
        film.tell()
        val here = t.here.copy(at = at)
        catching = CatchUp(t.id, hands, { path, body -> film.told(); film.ask(t, path, body) }, t.file, t.attempt, at) {
            catching?.let { c -> if (c.all.recaps != null || c.why.isNotEmpty()) beside.recap(c.all.beside(here, c.covered.orEmpty()), c.note, c.why) }
        }.also(CatchUp::begin)
    }

    // A question.

    /** As much of one as there is, and the last that was sent. */
    private var said = ""
    private var question = ""
    /** How they did it last time, which is how they'll want to again. */
    private var typing = false
    /** Android is asking whether Harbour may listen, and there's a question once it has. Some TVs give that the whole screen, and the film goes away meanwhile. */
    private var wanted = false
    private var deaf = false

    private val hearing = lazy { Ears(screen, object : Ears.Screen {
        override fun ready() = beside.listen(upTo, "", "Say your question")
        override fun loud(level: Float) = beside.loud(level)
        override fun words(text: String) { said = text; beside.listen(upTo, text, "") }
        override fun over(why: String?) { if (why == null) find(Ask.tidy(said)) else unheard(why) }
    }, free = true) }
    private val ears by hearing

    /** Out loud, if this TV can listen. */
    fun ask() {
        if (film.tale == null) return
        said = ""
        if (ears.can) speak() else halt { type() }
    }

    private fun speak() {
        turn++
        typing = false
        said = ""
        halt { beside.listen(upTo, "", "One moment") }
        if (screen.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return ears.listen()
        wanted = true
        deaf = false
        screen.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE)
    }

    /** Android has asked. No answer at all is Back, and with the film gone meanwhile that's the end of it. */
    fun allowed(answers: IntArray) {
        if (!wanted) return
        deaf = answers.firstOrNull() != PackageManager.PERMISSION_GRANTED
        if (!beside.open) { wanted = answers.isNotEmpty(); return }
        wanted = false
        if (!deaf) speak() else if (answers.isEmpty()) type() else unheard(Heard.DENIED)
    }

    /** They can still type it. */
    private fun unheard(why: String) = type("${Prompt.bare(why).replace('\'', '\u2019')}. You can type it instead.")

    /** Spelt out, from as much of it as was heard. [why] is what was wrong with that. */
    private fun type(why: String = "") {
        turn++
        ears.hush()
        typing = true
        said = said.take(Ask.MOST)
        beside.type(upTo, said, ears.can, why)
    }

    private fun press(key: String) = when (key) {
        Finding.SPEAK -> speak()
        Ask.SEND -> find(Ask.tidy(said))
        else -> spell(key)
    }
    private fun spell(key: String) { said = Ask.typed(said, key); beside.type(upTo, said, ears.can) }

    private fun find(question: String) {
        val t = film.tale ?: return
        if (!Ask.enough(question)) return type(why = if (said.isEmpty()) "" else "There has to be a little more of it than that.")
        // Silo goes by where it was last told they are, so that's said first and the question is about the same place.
        val at = film.tell()
        this.question = question
        beside.find(question, "Finding the answer. This can take a minute.")
        find(t, question, at, ++turn, Ask.TIMES)
    }

    /** While Silo is still reading the subtitles it hasn't asked anybody anything, so it's asked again. Otherwise a question is only ever asked the once, whatever comes of it. */
    private fun find(t: Tale, question: String, at: Double, mine: Int, tries: Int): Unit = hands.execute {
        val got = runCatching { film.told(); Reply.of(film.ask(t, Ask.path(t.id), Ask.body(question, t.file, t.attempt, at), PATIENCE), t.file, t.here) }
        main.post {
            if (mine != turn || gone) return@post
            val r = got.getOrNull()
            val e = got.exceptionOrNull()
            when {
                r == null -> {
                    Log.w("Harbour", "A question: ${e?.message}")
                    val code = (e as? HttpFailure)?.code ?: -1
                    failed(question, Ask.trouble(code, (e as? HttpFailure)?.again ?: 0), Ask.worth(code))
                }
                r.waits > 0 && tries > 1 -> {
                    beside.find(question, "Silo is reading the subtitles first, which it only does once.")
                    main.postDelayed({ if (mine == turn) find(t, question, at, mine, tries - 1) }, r.waits * 1_000L)
                }
                r.waits > 0 -> failed(question, Ask.STILL, true)
                else -> beside.answer(question, r.text, r.from, listOf(r.note, if (r.found) Story.CARE else "").filter { it.isNotEmpty() }, listOf(ON, Choice("ask", "Ask something else")))
            }
        }
    }

    private fun failed(question: String, why: String, again: Boolean) = beside.answer(question, "$why.", emptyList(), emptyList(), listOfNotNull(if (again) Choice("again", "Try again") else null, ON))

    private fun picked(c: Choice) = when (c.id) {
        "again" -> find(question)
        "ask" -> { said = ""; if (typing) type() else speak() }
        else -> carryOn()
    }

    // The remote.

    /** A press while the panel is open. False for one that means what it always does. */
    fun key(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val once = down && e.repeatCount == 0
        val dir = direction(e.keyCode)
        when {
            e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE -> if (!down) back()
            dir != null -> if (down) beside.move(dir)
            e.keyCode in OK -> if (once) when (beside.kind) {
                Beside.Kind.LISTENING -> type()
                Beside.Kind.TYPING -> beside.key?.let(::press)
                Beside.Kind.ANSWER -> beside.picked?.let(::picked)
                Beside.Kind.RECAP -> carryOn()
                else -> Unit
            }
            e.keyCode == KeyEvent.KEYCODE_MENU || e.keyCode == KeyEvent.KEYCODE_INFO -> if (once) back()
            beside.kind == Beside.Kind.TYPING && e.keyCode == KeyEvent.KEYCODE_DEL -> if (down) spell(Finding.BACK)
            // From a keyboard, and so is what sends it.
            beside.kind == Beside.Kind.TYPING && e.unicodeChar >= ' '.code -> if (down) { spell(if (e.unicodeChar == ' '.code) Finding.SPACE else e.unicodeChar.toChar().toString()); beside.toSend() }
            else -> return false
        }
        return true
    }

    private companion object {
        /** As long as Silo gives an answer, and a little over. */
        const val PATIENCE = 75_000
        /** How often to look for the last lines again, and how many times. */
        const val AGAIN = 3_000L
        const val READS = 20
        const val MICROPHONE = 7
        val ON = Choice("play", "Carry on watching")
    }
}
