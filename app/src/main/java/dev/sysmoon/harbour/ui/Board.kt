package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.view.View
import android.view.animation.PathInterpolator
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.Focus
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Sign
import dev.sysmoon.harbour.core.Tune
import dev.sysmoon.harbour.core.Weather
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.Pen.bar
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.write

/** Everything the home screen has to say just now, however it's laid out. */
class Desk(
    val tabs: List<String>, val gone: Set<Int>, val tab: Int, val focus: Focus,
    val rows: List<Row>, val shelf: Int, val at: Int,
    /** What the highlight is on or was last or, with nothing there, what's said in its place. */
    val card: Card,
    val who: Profile?, val weather: Weather?, val news: Boolean, val kept: Boolean,
    /** What the room is called, or null if it has nothing to show. */
    val room: String?, val chips: List<Chip>, val note: String,
    val tune: MusicLink.Showing?, val waiting: Tune?,
    /** A channel is carrying on in a corner. */
    val corner: Boolean,
    /** An app is being moved along its row, or up and down as well where there are [lines] of them. */
    val moving: Boolean, val lines: Boolean,
    /** Which card the highlight would come to on each of the [rows]. */
    val places: List<Int>,
) {
    val row: Row? get() = rows.getOrNull(shelf)
    val cards: List<Card> get() = row?.cards.orEmpty()
    /** The card there would be with the highlight so many rows further down, or up. */
    fun beyond(by: Int): Card? = rows.getOrNull(shelf + by)?.cards?.getOrNull(places.getOrElse(shelf + by) { 0 })
    /** The buttons are only said when something needs doing. The rest of the time the screen is kept clear. */
    val told get() = moving || card.id == "none"
    fun on(zone: Zone, index: Int) = focus.zone == zone && focus.index == index
}

/** Pictures that were missed when they were first drawn fade in as they land, and those that weren't are there already. Each has a key. */
internal class Arrivals(private val view: View, private val ms: Int = 240) {
    private val since = HashMap<String, Long>()
    /** How much of it there is to be seen. Call it each time it's drawn, whether or not it's [there]. */
    fun seen(key: String, there: Boolean): Float {
        if (since.size > 300) since.clear()
        val now = SystemClock.uptimeMillis()
        if (!there) { since[key] = -1L; return 0f }
        if (since.getOrPut(key) { 0L } == -1L) since[key] = now
        val seen = ((now - since.getValue(key)) / ms.toFloat()).coerceIn(0f, 1f)
        if (seen < 1f) view.postInvalidateOnAnimation()
        return seen
    }
    fun clear() = since.clear()
}

/** What the skins with layouts of their own draw with. The colours are used as they are: these know which skin they're for. Main thread. */
internal object Pen {
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Kit.stroke(Kit.TEXT, 1.9f)
    private val clip = Path()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()

    fun fill(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, colour: Int) { solid.color = colour; c.drawRoundRect(l, t, r, b, round, round, solid) }
    fun disc(c: Canvas, x: Float, y: Float, r: Float, colour: Int) { solid.color = colour; c.drawCircle(x, y, r, solid) }
    fun edge(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, colour: Int, wide: Float) { rim.color = colour; rim.strokeWidth = wide; c.drawRoundRect(l, t, r, b, round, round, rim) }
    fun icon(c: Canvas, name: String, x: Float, y: Float, size: Float, colour: Int, wide: Float = 1.9f) { ink.color = colour; ink.strokeWidth = wide; Icons.draw(c, name, x, y, size, ink) }
    fun write(c: Canvas, s: String, x: Float, y: Float, p: Paint, colour: Int) { p.color = colour; c.drawText(s, x, y, p) }
    /** The same with a button or two among the words. */
    fun tell(c: Canvas, s: String, x: Float, y: Float, p: TextPaint, colour: Int) { p.color = colour; Prompts.draw(c, s, x, y, p) }
    /** A bar, with [much] of it done. */
    fun bar(c: Canvas, l: Float, y: Float, r: Float, high: Float, much: Float, track: Int, done: Int) {
        fill(c, l, y, r, y + high, high / 2f, track)
        if (much > 0f) fill(c, l, y, l + maxOf(high, (r - l) * much.coerceAtMost(1f)), y + high, high / 2f, done)
    }
    /** As much of a colour as is [seen]. */
    fun part(colour: Int, seen: Float) = colour and 0xFFFFFF or ((((colour ushr 24) * seen.coerceIn(0f, 1f)).toInt()) shl 24)
    fun blend(a: Int, b: Int, t: Float): Int {
        fun of(s: Int) = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * t).toInt() shl s
        return of(24) or of(16) or of(8) or of(0)
    }
    private val good = Kit.text(Kit.strong, 23f, Kit.TEXT)
    /** How good something looks and sounds, each in a small outline. They go on pictures too, so the skin's own colours are no use. Where they end, with the room after them. */
    fun badges(c: Canvas, all: List<String>, x: Float, y: Float, colour: Int): Float {
        var l = x
        for (s in all) {
            val r = l + good.measureText(s) + 24f
            edge(c, l + 1f, y - 27f, r - 1f, y + 7f, 9f, part(colour, .5f), 2f)
            write(c, s, l + 12f, y - 2f, good, colour)
            l = r + 10f
        }
        return if (all.isEmpty()) x else l + 10f
    }
    fun badges(all: List<String>) = all.fold(0f) { w, s -> w + good.measureText(s) + 34f }
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun shape(l: Float, t: Float, r: Float, b: Float, round: Float): Path { clip.rewind(); clip.addRoundRect(l, t, r, b, round, round, Path.Direction.CW); return clip }
    /** Cuts what's drawn by [done] to a box with round corners. */
    inline fun within(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, done: () -> Unit) {
        val at = c.save()
        c.clipPath(shape(l, t, r, b, round))
        done()
        c.restoreToCount(at)
    }
}

/**
 * The home screen of a skin that lays it out for itself, all in one layer. It's told what there is and where the highlight is, and only draws that:
 * what the arrows do is up to HomeNav, as it is for the first skin.
 */
abstract class Board(context: Context, protected val pictures: Pictures) : Layer(context) {
    protected var desk: Desk? = null
        private set
    var time = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var day = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Where the highlighted card's picture is, once it has got there. A channel plays in the same place. */
    abstract val stage: RectF
    abstract val stageRound: Float

    /** The highlighted channel's own picture is behind this one, so there's a hole for it to be seen through. */
    var live = false
        set(v) { if (field == v) return; field = v; if (v) air.to(1f, 420) else air.snap(0f) }
    protected val air = Glide(this, 0f, 420, fades = true)

    /** The room's controls have the screen, and all that's left of this is what's behind them. */
    fun clear(on: Boolean) = bare.to(if (on) 1f else 0f, if (on) 200 else 300)
    protected val bare = Glide(this, 0f, 200, fades = true)

    /** Left alone for a while, it's as if the lights had gone down. */
    fun dusk(on: Boolean) = dusk.to(if (on) 1f else 0f, if (on) 900 else 190, gentle = on)
    private val dusk = Glide(this, 0f, 190, fades = true)

    /** [jump]: things are where they are now, rather than on their way there. */
    fun show(d: Desk, jump: Boolean = false) {
        val was = desk
        desk = d
        if (was?.card?.id != d.card.id) since = SystemClock.uptimeMillis()
        turn(d, was, jump || was == null)
        ahead(d)
        invalidate()
    }
    protected abstract fun turn(d: Desk, was: Desk?, jump: Boolean)
    /** The pictures that somebody may be about to want, round the highlight and where an arrow would take it. The last to be asked for is the first to be fetched. */
    open fun ahead(d: Desk) = Unit
    protected abstract fun board(c: Canvas, d: Desk)

    override fun paint(c: Canvas) {
        val d = desk ?: return c.drawColor(Kit.skin.page)
        val all = c.save()
        // A channel in the corner is behind this too.
        if (d.corner) Nook.HOME.at.let { val r = Nook.R * Kit.skin.round; c.clipOutPath(Pen.shape(it.left, it.top, it.right, it.bottom, r)) }
        board(c, d)
        val dim = dusk.step()
        if (dim > 0f) c.drawColor((0xA6 * dim).toInt() shl 24)
        c.restoreToCount(all)
    }

    override fun dress() { arrivals.clear(); desk = null; wraps.clear(); invalidate() }

    /**
     * Where the cards go on a tab that's folded: its rows one under another, in lines of [across], each [high] and [gap] from the next, with [head]
     * above every row but the first for what it's called.
     */
    protected class Lines(private val rows: List<Row>, private val across: Int, private val high: Float, private val gap: Float, private val head: Float) {
        private val tops = FloatArray(rows.size).also { var y = 0f; rows.forEachIndexed { i, r -> if (i > 0) y += head; it[i] = y; y += (r.cards.size + across - 1) / across * (high + gap) } }
        fun y(row: Int, at: Int) = tops[row] + at / across * (high + gap)
        /** How far down to have gone for that one to be seen, with [room] for it, if it's as far as [now] already. */
        fun down(now: Float, row: Int, at: Int, room: Float): Float {
            if (row !in rows.indices) return 0f
            val y = y(row, at)
            // The first line brings what its row is called.
            val from = if (row > 0 && at < across) y - head else y
            return if (from < now) from else if (y + high > now + room) y + high - room else now
        }
    }

    // What they all draw with.

    protected val box = RectF()
    protected val art = Paint(Paint.FILTER_BITMAP_FLAG)
    protected fun badges(c: Canvas, all: List<String>, x: Float, y: Float, colour: Int) = Pen.badges(c, all, x, y, colour)
    protected fun badges(all: List<String>) = Pen.badges(all)
    private val faces = Faces(20f)

    protected fun face(c: Canvas, d: Desk, x: Float, y: Float, r: Float, colour: Int) {
        val who = d.who
        if (who == null) icon(c, "me", x - r * .54f, y - r * .54f, r * 1.08f, colour) else faces.draw(c, who, pictures.face(who), x, y, r)
    }

    private val arrivals = Arrivals(this)
    protected fun landed(key: String, there: Boolean) = arrivals.seen(key, there)

    /** When the highlight came to where it is. */
    protected var since = 0L
        private set

    /** A title in its own lettering, or null and it's to be written out, or [HOLD] when that's nearly here and writing it first would only flash. */
    protected fun lettering(card: Card): Any? {
        val logo = pictures.lettering(card)
        if (logo != null) return logo
        val wait = 350 - (SystemClock.uptimeMillis() - since)
        if ((card.kind == CardKind.TITLE || card.kind == CardKind.GAME) && pictures.coming(card) && wait > 0) { postInvalidateDelayed(wait); return HOLD }
        return null
    }

    private val wraps = HashMap<String, List<String>>()
    protected fun wrap(s: String, p: TextPaint, width: Float, most: Int): List<String> {
        if (wraps.size > 200) wraps.clear()
        return wraps.getOrPut("$most ${p.textSize} $width $s") { Kit.wrap(s, p, width, most) }
    }

    /** What's under a title's name, in two parts: what it is, and how long is left of it. */
    protected fun said(card: Card): Pair<String, String> {
        val all = card.meta.split(DOT).filter { it.isNotEmpty() }
        val left = all.lastOrNull()?.takeIf { it.endsWith("left") }.orEmpty()
        return (if (left.isEmpty()) all else all.dropLast(1)).joinToString(DOT) to left
    }

    /** What else there is to know about it, without the buttons: when it goes, or what's next. */
    protected fun note(d: Desk) = if (d.moving) (if (d.lines) "[Left][Right][Up][Down] Move   [OK] Done" else "[Left][Right] Move   [OK] Done") else d.card.does.let { if (d.told) it else Prompt.bare(it) }

    /** As a channel says it: what's on comes first. */
    protected fun aired(card: Card) = LiveCards.onAir(card)

    /** What a card has in its corner: what can be done about it, that it's been seen, or when it goes. Null for most. */
    protected fun sign(card: Card): String? = when {
        card.mark == Sign.WANT -> "plus"
        card.mark == Sign.ASKED || card.leaves?.kept == true || card.silo?.seen == true -> "tick"
        card.mark == Sign.BELL -> "bell"
        else -> null
    }

    /** What a way in to something else has on it. */
    protected fun picture(card: Card) = when {
        card.id == LiveCards.GUIDE -> "live"
        card.kind == CardKind.INPUT -> "plug"
        card.kind == CardKind.GAME || card.id == dev.sysmoon.harbour.core.GameCards.ALL -> "pad"
        card.kind == CardKind.MUSIC -> "note"
        card.kind == CardKind.APP -> "apps"
        card.kind == CardKind.CHANNEL -> "tv"
        card.id == dev.sysmoon.harbour.core.Leaving.ALL -> "clock"
        card.id == "none" -> "info"
        else -> "film"
    }

    /** What the music is called, and how far through it is. */
    protected fun tune(d: Desk): Triple<String, String, Float>? = d.waiting?.let { Triple(MusicLink.NOBODY, it.title, -1f) } ?: d.tune?.let { Triple(it.song.title, it.line, if (it.song.seconds > 0) it.through() else -1f) }
    protected val cover = Cover(this)

    private val song = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val tip = Kit.text(Kit.body, 24f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    /** What's playing, in a pill. Its colours, and what they are with the highlight on it. What can be done about it is under it, or [before] it if there's no room there. */
    protected fun song(c: Canvas, d: Desk, m: Triple<String, String, Float>, l: Float, r: Float, mid: Float, round: Float, plate: Int, words: Int, lit: Int, over: Int, before: Boolean = false) {
        val on = d.focus.zone == Zone.CORNER
        val ink = if (on) over else words
        fill(c, l, mid - 32f, r, mid + 32f, round, if (on) lit else plate)
        if (d.waiting != null) icon(c, "away", l + 16f, mid - 18f, 36f, ink) else cover.draw(c, d.tune?.song?.art.orEmpty(), l + 8f, mid - 24f, 48f, (round - 8f) / Kit.skin.round)
        write(c, Kit.cut(m.first, song, r - l - 100f), l + 70f, mid + if (m.third >= 0f) 5f else 9f, song, ink)
        if (m.third >= 0f) {
            bar(c, l + 70f, mid + 17f, r - 28f, 4f, m.third, Pen.part(ink, .22f), ink)
            if (d.tune?.on == true && isShown) postInvalidateDelayed(1_000)
        }
        if (!on) return
        val s = tip(d)
        val half = Prompts.width(s, tip) / 2f
        Pen.tell(c, s, if (before) l - 28f - half else minOf((l + r) / 2f, 1856f - half), if (before) mid + 9f else mid + 63f, tip, words)
    }
    /** What can be done about it. */
    protected fun tip(d: Desk) = if (d.waiting != null) "[Back] Forget it" else if (d.tune?.on == false) "[OK] Open   [Back] Stop" else "[OK] Now playing   [Back] Stop"

    internal companion object {
        val HOLD = Any()
        const val DOT = " \u00b7 "
        /** Off at once, and settling as it arrives. */
        val MOVE = PathInterpolator(.2f, .8f, .2f, 1f)
        /** The tabs, in Hub's order. */
        val SIGNS = listOf("film", "tv", "note", "pad", "apps")
        fun fall(top: Float, foot: Float, vararg stops: Pair<Float, Int>) = Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, top, 0f, foot, IntArray(stops.size) { stops[it].second }, FloatArray(stops.size) { stops[it].first }, Shader.TileMode.CLAMP)
        }
    }
}
