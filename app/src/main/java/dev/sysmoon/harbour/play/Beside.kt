package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import dev.sysmoon.harbour.core.Ask
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Finder
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Quote
import dev.sysmoon.harbour.core.Stop
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Icons
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.Prompts
import dev.sysmoon.harbour.ui.slab
import dev.sysmoon.harbour.ui.tone
import kotlin.math.abs

/**
 * What goes beside a film while it waits: a question about the story and the answer to it, or what has happened so far. This is only
 * what it looks like and where the highlight is. [Telling] sees to what goes in it, and what each press does.
 */
class Beside(context: Context) : Layer(context) {
    enum class Kind { LISTENING, TYPING, FINDING, ANSWER, RECAP }

    /** Null when it isn't there. */
    var kind: Kind? = null
        private set
    val open get() = kind != null
    var onOpen: (Boolean) -> Unit = {}
    /** What it was, for as long as it can still be seen. */
    private var last = Kind.LISTENING

    private val shown = Glide(this, 0f, 160)
    private val tall = Glide(this, 0f, 200)
    private val fresh = Glide(this, 1f, 160, fades = true)
    private val spot = Glide(this, 0f, 120)
    private val along = Glide(this, 0f, 220)
    private val loud = Glide(this, 0f, 120)

    private val head = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val asked = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val typed = Kit.text(Kit.display, 34f, Kit.TEXT, -.3f)
    private val small = Kit.text(Kit.strong, 24f, Kit.gold)
    private val name = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val words = Kit.text(Kit.body, 27f, SOFT)
    private val story = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val question = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val note = Kit.text(Kit.body, 23f, Kit.MUTED)
    private val quote = Kit.text(Kit.body, 25f, Kit.MUTED)
    private val label = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val letter = Kit.text(Kit.strong, 30f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val hint = Kit.text(Kit.body, 25f, SOFT)
    private val gold = Kit.fill(Kit.gold)
    private val dot = Kit.fill(Kit.gold)
    private val plate = Kit.fill(0x1AFFFFFF)
    private val bone = Kit.fill(0x24FFFFFF)
    private val bar = Kit.fill(0x33FFFFFF)
    private val icon = Kit.stroke(Kit.TEXT, 2.2f)
    private val turning = Kit.stroke(Kit.gold, 7f)
    private val rail = Kit.stroke(0x2EFFFFFF, 7f)
    /** Takes away what's under it, from all of it at the top of this to none at the foot. */
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN); shader = LinearGradient(0f, 0f, 0f, 1f, 0xFF000000.toInt(), 0, Shader.TileMode.CLAMP) }

    override fun dress() { for (p in listOf(gold, dot, small, turning)) p.tone = Kit.gold; if (open) lay(); invalidate() }

    // Asking.

    private var upTo = ""
    private var heard = ""
    private var says = ""

    /** Hearing a question about the story [upTo] where they are. [words] is as much of it as has been heard, and [says] what to put there until some has. */
    fun listen(upTo: String, words: String, says: String) {
        this.upTo = upTo
        heard = words
        this.says = says
        if (words.isEmpty()) loud.snap(0f)
        put(Kind.LISTENING)
    }
    fun loud(level: Float) = loud.to(level)

    /** Finding the answer to it. [doing] is what's being waited for. */
    fun find(question: String, doing: String) {
        heard = question
        says = doing
        put(Kind.FINDING)
    }

    private var keys = Finder(emptyList(), KEYS, 1)
    /** The key that's lit, while they're spelling it out. */
    val key: String? get() = if (kind == Kind.TYPING) keys.keys.getOrNull(keys.key) else null

    /** Spelling it out. [why] is said in place of what it knows, when there was something wrong with what they said or how it was heard. */
    fun type(upTo: String, text: String, speech: Boolean, why: String = "") {
        this.upTo = upTo
        heard = text
        says = why
        if (kind != Kind.TYPING) keys = Finder(Ask.keys(speech), KEYS, 1, Finding.WIDE)
        put(Kind.TYPING)
    }

    // What came of it.

    /** An answer, or why there isn't one, and what they can do next. */
    private class Answer(val question: String, val text: String, val from: List<Quote>, val notes: List<String>, val choices: List<Choice>)
    private var answer = Answer("", "", emptyList(), emptyList(), emptyList())
    private var at = 0
    val picked: Choice? get() = if (kind == Kind.ANSWER) answer.choices.getOrNull(at) else null

    fun answer(question: String, text: String, from: List<Quote>, notes: List<String>, choices: List<Choice>) {
        answer = Answer(question, text, from, notes, choices)
        at = 0
        spot.snap(0f)
        along.snap(0f)
        put(Kind.ANSWER)
    }

    // What has happened so far.

    private var stops = emptyList<Stop>()
    private var under = ""
    private var why = ""

    /** [under] goes under it all, and [why] in place of it when there's nothing to go over. What they're in the middle of reading stays where it is. */
    fun recap(stops: List<Stop>, under: String, why: String) {
        val new = kind != Kind.RECAP
        val was = if (new) null else laid.lastOrNull { it.top <= along.target }?.let { it.stop to along.target - it.top }
        this.stops = stops
        this.under = under
        this.why = why
        put(Kind.RECAP)
        val still = was?.let { (s, by) -> laid.firstOrNull { it.stop.now == s.now && it.stop.series == s.series && it.stop.number == s.number }?.let { it.top + by } }
        (still ?: 0f).coerceIn(0f, further).let { if (new || it != along.target) along.snap(it) }
    }

    // Where things go.

    /** A stop and all that's said of it, [top] down from the first of them. */
    private class Laid(val stop: Stop, val top: Float, val said: List<List<String>>)
    private var laid = emptyList<Laid>()
    /** The question, as it's heard or spelt out or once it has been answered. */
    private var asks = emptyList<String>()
    private var tells = emptyList<String>()
    private var lines = emptyList<List<String>>()
    private var notes = emptyList<String>()
    /** How much there is to read, how much of it can be seen at once, and so how far down it goes. */
    private var whole = 0f
    private var seen = 0f
    private val further get() = (whole - seen).coerceAtLeast(0f)
    /** Whether there's any more of it further down. */
    val more get() = (kind == Kind.ANSWER || kind == Kind.RECAP) && along.target < further - 1f

    /** Goes through whatever it now has to show, and gives how much room that takes. */
    private fun lay(): Float = when (last) {
        // What matters while it's heard is the end of it, and once it's all there, the start.
        Kind.LISTENING, Kind.FINDING -> { asks = Kit.wrap(heard, asked, W - 110f, if (last == Kind.FINDING) 2 else 60).takeLast(2); 640f }
        Kind.TYPING -> { asks = Kit.wrap(heard, typed, WIDE - 48f, 60).takeLast(2); SPELL + rows * TALL + 62f }
        Kind.ANSWER -> answer.let { a ->
            asks = Kit.wrap(a.question, question, WIDE, 2)
            tells = a.text.split('\n').flatMap { Kit.wrap(it.trim(), story, WIDE, 60) }
            lines = a.from.map { Kit.wrap("\u201c${it.line}\u201d", quote, WIDE - 24f, 2) }
            notes = a.notes.flatMap { Kit.wrap(it, note, WIDE, 3) }
            whole = tells.size * 43f + (if (lines.isEmpty()) 0f else 14f) + lines.sumOf { it.size * 34 + 52 }
            val round = over() + foot()
            seen = minOf(whole, MOST - round)
            round + seen
        }
        Kind.RECAP -> {
            var y = 0f
            laid = stops.map { s ->
                val said = s.said.map { Kit.wrap(it, words, WIDE - if (s.dots) 30f else 0f, 40) }
                Laid(s, y, said).also { y += 42f + (if (s.writing) 2 * 38f else said.sumOf { it.size } * 38f + if (s.dots) said.size * 8f else 0f) + 26f }
            }
            notes = Kit.wrap(under, note, WIDE, 2)
            tells = Kit.wrap(why, story, WIDE, 4)
            whole = if (tells.isEmpty()) y else 0f
            seen = minOf(whole, MOST - 102f - below())
            if (tells.isEmpty()) 102f + seen + below() else 150f + tells.size * 43f + 57f
        }
    }
    /** How many rows of keys there are, the last of which are wide. */
    private val rows get() = KEYS + (keys.keys.size - Finding.WIDE + 2) / 3
    /** What's over an answer, and what's under it. */
    private fun over() = 122f + asks.size * 40f - 32f
    private fun foot() = (if (notes.isEmpty()) 14f else 26f + notes.size * 30f) + answer.choices.size * ROW + 14f
    /** And under a recap. */
    private fun below() = 88f + notes.size.coerceAtLeast(1) * 30f

    private fun put(next: Kind) {
        val new = kind == null
        // The question stays just where it was heard while the answer is found.
        val same = new || next == last || next == Kind.FINDING && last == Kind.LISTENING
        kind = next
        last = next
        val h = lay()
        if (new) { tall.snap(h); shown.to(1f) } else tall.to(h)
        if (!same) { fresh.snap(0f); fresh.to(1f) }
        if (new) onOpen(true)
        invalidate()
    }

    fun close() { if (!open) return; kind = null; shown.to(0f); onOpen(false); invalidate() }

    /** Up and down read on while there's more, and only then go from one choice to the next. Whether that did anything. */
    fun move(dir: Dir): Boolean {
        if (kind == Kind.TYPING) return keys.move(dir).also { if (it) invalidate() }
        if (kind != Kind.ANSWER && kind != Kind.RECAP || dir != Dir.UP && dir != Dir.DOWN) return false
        val down = dir == Dir.DOWN
        if (kind == Kind.ANSWER && (down && !more || !down && at > 0)) {
            val to = (at + if (down) 1 else -1).coerceIn(0, answer.choices.lastIndex.coerceAtLeast(0))
            if (to == at) return false
            at = to
            spot.to(at.toFloat())
            return true
        }
        val to = (along.target + if (down) STEP else -STEP).coerceIn(0f, further)
        if (to == along.target) return false
        // What little is left after this may as well come with it.
        along.to(if (down && further - to < 60f) further else if (!down && to < 60f) 0f else to)
        return true
    }

    /** What's typed on a keyboard is sent from it too. */
    fun toSend() { while (keys.move(Dir.DOWN)) Unit; while (key != Ask.SEND && keys.move(Dir.RIGHT)) Unit; invalidate() }

    // Drawing it.

    override fun paint(c: Canvas) {
        val a = shown.step()
        if (a <= 0f) return
        val all = if (a < 1f) c.saveLayerAlpha(L - 40f, 0f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        c.translate(L + (1f - a) * 80f, TOP)
        val h = tall.step()
        Glass.pane(c, 0f, 0f, W, h, 32f, lone = true)
        c.clipRect(0f, 0f, W, h)
        val f = fresh.step()
        val inside = if (f < 1f) c.saveLayerAlpha(0f, 0f, W, h, (255 * f).toInt()) else c.save()
        when (last) { Kind.LISTENING, Kind.FINDING -> hearing(c); Kind.TYPING -> spelling(c); Kind.ANSWER -> answering(c, h); Kind.RECAP -> telling(c, h) }
        c.restoreToCount(inside)
        c.restoreToCount(all)
    }

    private fun mid(c: Canvas, s: String, y: Float, p: TextPaint) = Prompts.draw(c, s, (W - Prompts.width(s, p)) / 2f, y, p)

    /** What it's for, and what it knows or [says] instead. */
    private fun top(c: Canvas, says: String = "") {
        c.drawText(ASK, PAD, 74f, head)
        Kit.wrap(says.ifEmpty { "It knows the story up to $upTo and no further, so it can\u2019t give anything away." }, words, WIDE, 2).forEachIndexed { i, s -> c.drawText(s, PAD, 122f + i * 37f, words) }
    }

    /** Waiting for a question, hearing it, and finding the answer, each in the same places. */
    private fun hearing(c: Canvas) {
        top(c)
        val x = W / 2f
        if (last == Kind.FINDING) {
            c.drawCircle(x, 288f, 52f, rail)
            c.drawArc(x - 52f, 236f, x + 52f, 340f, (SystemClock.uptimeMillis() % 1_400) * 360f / 1_400f, 110f, false, turning)
            // It can be a minute, and nobody is counting frames.
            if (open) postInvalidateDelayed(24)
        } else {
            val l = loud.step()
            gold.alpha = 34; c.drawCircle(x, 288f, 66f + 38f * l, gold)
            gold.alpha = 62; c.drawCircle(x, 288f, 62f + 20f * l, gold)
            gold.alpha = 255; c.drawCircle(x, 288f, 60f, gold)
            icon.tone = Kit.ink
            Icons.draw(c, "mic", x - 27f, 261f, 54f, icon)
        }
        val said = asks.ifEmpty { listOf(says) }
        asked.tone = if (asks.isEmpty()) Kit.MUTED else Kit.TEXT
        said.forEachIndexed { i, s -> mid(c, s, (if (said.size > 1) 442f else 462f) + i * 50f, asked) }
        mid(c, if (last == Kind.FINDING) says else "[OK] Type it instead", 548f, hint)
        mid(c, WHERE, 608f, note)
    }

    /** The letters to spell it out with, under as much of it as there's room for. */
    private fun spelling(c: Canvas) {
        top(c, says)
        c.slab(PAD, 184f, W - PAD, 304f, 20f, 20f, plate)
        typed.tone = if (asks.isEmpty()) Kit.MUTED else Kit.TEXT
        val y0 = if (asks.size > 1) 232f else 255f
        if (asks.isEmpty()) c.drawText("Your question", PAD + 38f, y0, typed)
        asks.forEachIndexed { i, s -> c.drawText(s, PAD + 24f, y0 + i * 46f, typed) }
        val x = PAD + 26f + (asks.lastOrNull()?.let(typed::measureText) ?: 0f)
        (y0 + maxOf(0, asks.size - 1) * 46f).let { c.slab(x, it - 34f, x + 4f, it + 10f, 2f, 2f, gold) }
        val one = (WIDE + 10f) / KEYS
        val n = keys.keys.size
        keys.keys.forEachIndexed { i, k ->
            val wide = i - Finding.WIDE
            val row = if (wide < 0) i / KEYS else KEYS + wide / 3
            // One by itself has the whole of the line.
            val alone = wide >= 0 && wide % 3 == 0 && i == n - 1
            val left = PAD + (if (wide < 0) i % KEYS else wide % 3 * 2) * one
            val w = (if (alone) KEYS else if (wide < 0) 1 else 2) * one - 10f
            val y = SPELL + row * TALL
            val lit = i == keys.key
            c.slab(left, y, left + w, y + TALL - 10f, 18f, 18f, if (lit) gold else plate)
            letter.tone = if (lit) Kit.ink else Kit.TEXT
            icon.tone = if (lit) Kit.ink else Kit.TEXT
            val mx = left + w / 2f
            val my = y + (TALL - 10f) / 2f
            when (k) {
                Finding.SPACE -> Icons.draw(c, "space", mx - 19f, my - 21f, 38f, icon)
                Finding.BACK -> Icons.draw(c, "back", mx - 19f, my - 19f, 38f, icon)
                Finding.SPEAK -> Icons.draw(c, "mic", mx - 19f, my - 19f, 38f, icon)
                Finding.CLEAR -> c.drawText("Clear", mx, my + 11f, letter)
                Ask.SEND -> c.drawText("Ask", mx, my + 11f, letter)
                else -> c.drawText(k.uppercase(), mx, my + 11f, letter)
            }
        }
        mid(c, WHERE, SPELL + rows * TALL + 26f, note)
    }

    /** What can be read of it from [from] to [to], fading where there's more. */
    private inline fun window(c: Canvas, from: Float, to: Float, draw: (Float) -> Unit) {
        val down = along.step()
        val all = if (further > 0f) c.saveLayer(0f, from, W, to, null) else c.save()
        draw(down)
        if (further > 0f) {
            if (down < further - 1f) edge(c, to - 90f, to)
            if (down > 1f) edge(c, from + 50f, from)
        }
        c.restoreToCount(all)
    }
    private fun edge(c: Canvas, all: Float, none: Float) { c.save(); c.translate(0f, all); c.scale(1f, none - all); c.drawRect(0f, 0f, W, 1f, fade); c.restore() }

    private fun answering(c: Canvas, h: Float) {
        c.drawText("You asked", PAD, 62f, small)
        asks.forEachIndexed { i, s -> c.drawText(s, PAD, 106f + i * 40f, question) }
        // From the foot up, so that it's all there at once however tall this is on the way to being.
        val r = maxOf(h, over() + foot()) - 14f - answer.choices.size * ROW
        val from = over()
        window(c, from, minOf(from + seen + 4f, r - if (notes.isEmpty()) 0f else notes.size * 30f + 20f)) { down ->
            var y = from + 32f - down
            for (s in tells) { c.drawText(s, PAD, y, story); y += 43f }
            y += 14f
            answer.from.forEachIndexed { i, q ->
                val rows = lines[i]
                c.slab(PAD, y - 24f, PAD + 5f, y + 8f + rows.size * 34f, 2.5f, 2.5f, bar)
                c.drawText(q.where, PAD + 24f, y, small)
                rows.forEachIndexed { n, s -> c.drawText(s, PAD + 24f, y + 35f + n * 34f, quote) }
                y += rows.size * 34f + 52f
            }
        }
        notes.forEachIndexed { i, s -> c.drawText(s, PAD, r - 26f - (notes.size - 1 - i) * 30f, note) }
        val s = spot.step()
        c.slab(22f, r + s * ROW, W - 22f, r + s * ROW + ROW - 10f, 22f, 22f, gold)
        answer.choices.forEachIndexed { i, it ->
            val y = r + i * ROW
            val ink = if (abs(i - s) < .5f) Kit.ink else Kit.TEXT
            label.tone = ink
            icon.tone = ink
            Icons.draw(c, it.id, PAD, y + 22f, 34f, icon)
            c.drawText(it.label, PAD + 56f, y + 49f, label)
        }
    }

    /** What's on first, as that's what they've missed some of, and under it those before. */
    private fun telling(c: Canvas, h: Float) {
        c.drawText("Catch me up", PAD, 74f, head)
        val foot = h - below()
        if (why.isNotEmpty()) tells.forEachIndexed { i, s -> c.drawText(s, PAD, 150f + i * 43f, story) }
        else window(c, 102f, foot) { down ->
            for (l in laid) {
                var y = 138f + l.top - down
                if (y > foot + 40f) break
                val s = l.stop
                val n = if (s.now) small else name
                c.drawText(s.name, PAD, y, n)
                val by = s.upTo.ifEmpty { s.title }
                if (by.isNotEmpty()) (PAD + n.measureText(s.name) + 14f).let { x -> c.drawText(Kit.cut(by, note, W - PAD - x), x, y, note) }
                y += 42f
                if (s.writing) listOf(.94f, .62f).forEachIndexed { i, much -> (y + i * 38f - 20f).let { c.slab(PAD, it, PAD + WIDE * much, it + 16f, 8f, 8f, bone) } }
                for (one in l.said) {
                    if (s.dots) c.drawCircle(PAD + 7f, y - 9f, 5f, if (s.now) dot else bar)
                    for (line in one) { c.drawText(line, if (s.dots) PAD + 30f else PAD, y, words); y += 38f }
                    if (s.dots) y += 8f
                }
            }
        }
        if (why.isEmpty()) notes.forEachIndexed { i, s -> c.drawText(s, PAD, h - 76f - (notes.size - 1 - i) * 30f, note) }
        Prompts.draw(c, Prompt.line(if (more) "[Down] Read on" else "", "[OK] Carry on watching"), PAD, h - 34f, hint)
    }

    private companion object {
        const val W = 784f
        const val L = 1872f - W
        const val TOP = 48f
        /** As tall as it can be. */
        const val MOST = 984f
        const val PAD = 48f
        const val WIDE = W - 2 * PAD
        const val ROW = 88f
        /** How much further one press reads. */
        const val STEP = 228f
        const val KEYS = 6
        /** Where the keys begin, and how far apart they are. */
        const val SPELL = 326f
        const val TALL = 74f
        val SOFT = 0xFFD5DDE6.toInt()
        const val ASK = "Ask about the story"
        const val WHERE = "Your question and the subtitles so far go to the AI set up in Silo."
    }
}
