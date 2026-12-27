package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Icons
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import kotlin.math.abs

/** Who's in the film, along the bottom as its chapters are, and what else there is with one of them in it. */
class Bill(context: Context, private val picture: (String) -> Bitmap?, private val missing: (String) -> Boolean) : Layer(context) {
    /** A row of pictures of one size, with a highlight that moves along it. */
    private inner class Line(val w: Float, val h: Float, val shown: Int, val top: Float) {
        val step = w + 24f
        var count = 0
        var at = 0
        private var start = 0
        val spot = Glide(this@Bill, 0f, 130)
        val scroll = Glide(this@Bill, 0f, 150)
        val stills = ArrayList<Still>()
        val since = ArrayList<Long>()
        /** How many at the front stand apart from the rest. None if it's one row. */
        var split = 0
            private set
        /** Where each was before they last changed places, and how far they are from there to here. */
        private var from: FloatArray? = null
        val settle = Glide(this@Bill, 1f, 220)

        fun fill(n: Int) {
            count = n
            at = 0
            start = 0
            split = 0
            from = null
            settle.snap(1f)
            spot.snap(0f)
            scroll.snap(0f)
            stills.clear(); since.clear()
            repeat(n) { stills += Still(top); since += 0L }
        }

        /** The same ones in another order, by where each of them [was], with the first [apart] of them standing apart. They slide there if anyone's [watching]. */
        fun sort(was: List<Int>, apart: Int, watching: Boolean) {
            val old = FloatArray(count) { place(was[it]) - scroll.value }
            val s = stills.toList()
            val t = since.toList()
            was.forEachIndexed { i, w -> stills[i] = s[w]; since[i] = t[w] }
            at = 0
            start = 0
            split = apart
            spot.snap(0f)
            scroll.snap(0f)
            from = old.takeIf { watching }
            settle.snap(if (watching) 0f else 1f)
            settle.to(1f)
        }

        /** Where one of them stands when nothing's moving. */
        fun rest(i: Int) = i * step + if (split in 1..i) GAP else 0f

        /** And where it is now. */
        fun place(i: Int): Float { val f = from; return if (f == null || settle.value >= 1f) rest(i) else f[i] + (rest(i) - f[i]) * settle.value }

        fun move(right: Boolean) {
            val to = (at + if (right) 1 else -1).coerceIn(0, maxOf(0, count - 1))
            if (to == at) return
            at = to
            start = railStart(start, at, shown)
            spot.to(at.toFloat())
            scroll.to(rest(start))
        }
    }

    var open = false
        private set
    /** As they're billed. Null until Silo has said. */
    private var all: List<Actor>? = null
    /** As they're shown, which is with anyone in the scene first. */
    private var faces: List<Actor>? = null
    /** Who's in the scene, if that's known, by what Silo knows them as. */
    private var near = emptyList<String>()
    /** They've gone along the row, so nothing in it may change places. */
    private var moved = false
    private var others: List<Card>? = null
    /** Whose other films are showing. */
    var who: Actor? = null
        private set
    /** Instead of a row, why there isn't one. */
    private var note = ""
    /** What down goes back to. */
    private var below = ""
    var onOpen: (Boolean) -> Unit = {}

    /** Heads are near the top of a portrait, so that end is kept. */
    private val people = Line(214f, 250f, 7, .12f)
    private val films = Line(500f, 281f, 3, .5f)
    val face: Actor? get() = if (who == null) faces?.getOrNull(people.at) else null
    val film: Card? get() = if (who != null) others?.getOrNull(films.at) else null

    private val shown = Glide(this, 0f, 170)
    /** From the faces to the films. */
    private val turn = Glide(this, 0f, 160)
    private val head = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val quiet = Kit.text(Kit.display, 40f, Kit.MUTED, -.5f)
    private val divide = Kit.fill(Kit.TEXT)
    private val name = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val part = Kit.text(Kit.body, 23f, Kit.MUTED)
    private val title = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val time = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val said = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val small = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val initials = Kit.text(Kit.display, 64f, 0x80FFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER }
    private val foot = footing()
    private val under = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, films.h - 160f, 0f, films.h, 0x0004080F, 0xE004080F.toInt(), Shader.TileMode.CLAMP) }
    private val blank = Kit.fill(0xFF1B2F4A.toInt())
    private val gold = Kit.fill(Kit.gold)
    private val tick = Kit.stroke(Kit.ink, 2.6f)
    private val arrow = Kit.stroke(Kit.TEXT, 2f)
    private val ring = Kit.stroke(Kit.gold, 6f)
    /** A child's have a chunky white frame, as on their home screen. */
    private val frame = Kit.stroke(Kit.TEXT, 7f)
    private var round = R

    override fun dress() {
        ring.color = Kit.gold
        gold.color = Kit.gold
        tick.color = Kit.ink
        ring.strokeWidth = if (Kit.young) 9f else 6f
        round = if (Kit.young) 34f else R
        invalidate()
    }

    /** The faces, or somewhere for them to go if they aren't known yet. */
    fun show(faces: List<Actor>?, below: String) {
        this.below = below
        all = faces
        moved = false
        seat()
        who = null
        note = ""
        turn.snap(0f)
        if (!open) { open = true; onOpen(true) }
        shown.to(1f)
        invalidate()
    }

    /** What Silo said. Nobody at all, and [why]. */
    fun fill(faces: List<Actor>, why: String) {
        if (!open || all != null) return
        all = faces
        seat()
        note = if (faces.isEmpty()) why else ""
        invalidate()
    }

    /** Who's in the scene, by what Silo knows them as. They come first, unless that would move something under somebody's thumb. */
    fun here(ids: List<String>) {
        if (ids == near) return
        near = ids
        if (!open || who == null && !moved) seat()
        invalidate()
    }

    private fun seat() {
        val a = all
        val first = near.mapNotNull { id -> a?.firstOrNull { it.id == id } }
        val next = if (first.isEmpty()) a else first + (a!! - first.toSet())
        val old = faces
        if (next != null && next == old && people.split == first.size) return
        faces = next
        if (next == null || old == null || next.size != old.size || !old.containsAll(next)) people.fill(next?.size ?: 0)
        if (next != null && people.split != first.size || old != null && next != old) people.sort(next!!.map { n -> old?.takeIf { it.size == next.size }?.indexOf(n)?.takeIf { it >= 0 } ?: next.indexOf(n) }, first.size, open && shown.value > 0f)
    }

    fun ask(face: Actor) { who = face; others = null; note = ""; films.fill(0); turn.to(1f); invalidate() }

    /** What there is with [of] in it, if that's still who they want. */
    fun answer(of: Actor, all: List<Card>, why: String) {
        if (who != of) return
        others = all
        films.fill(all.size)
        note = if (all.isEmpty()) why else ""
        invalidate()
    }

    /** The same film with something changed about it. */
    fun swap(card: Card) { others = others?.map { if (it.id == card.id) card else it } }

    /** From one of them back to all of them. False if that's where it was. */
    fun back(): Boolean { if (who == null) return false; who = null; note = ""; turn.to(0f); invalidate(); return true }

    fun close() { if (!open) return; open = false; shown.to(0f); onOpen(false); invalidate() }

    fun move(right: Boolean) { moved = true; (if (who == null) people else films).move(right); invalidate() }

    override fun paint(c: Canvas) {
        val a = shown.step()
        if (a <= 0f) return
        val all = if (a < 1f) c.saveLayerAlpha(0f, 480f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        c.drawRect(0f, 480f, 1920f, 1080f, foot)
        c.translate(0f, (1f - a) * 50f)
        val t = turn.step()
        if (t < 1f) {
            people.settle.step()
            val f = faces?.getOrNull(people.at)
            val more = f?.let(::whole).orEmpty()
            if (people.split == 0) seen(c, 1f - t, if (f?.id in near) SCENE else "Cast", more) { row(c, people, faces?.size ?: BLANKS) { i, lift -> face(c, i, lift) } }
            else seen(c, 1f - t, "", "") { row(c, people, faces?.size ?: 0) { i, lift -> face(c, i, lift) }; apart(c, more) }
        }
        val w = who
        if (t > 0f && w != null) seen(c, t, "Also with ${w.name}", film?.takeIf { title.measureText(it.title) > room(year(it)) }?.title.orEmpty()) { row(c, films, others?.size ?: BLANKS) { i, lift -> film(c, i, lift) } }
        c.restoreToCount(all)
    }

    private inline fun seen(c: Canvas, a: Float, what: String, more: String, draw: () -> Unit) {
        val all = if (a < 1f) c.saveLayerAlpha(0f, 480f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        if (what.isNotEmpty()) c.drawText(Kit.cut(what, head, 1300f), 96f, TOP - 40f, head)
        if (more.isNotEmpty()) (96f + head.measureText(what) + 24f).let { x -> c.drawText(Kit.cut(more, said, 1560f - x), x, TOP - 41f, said) }
        if (note.isNotEmpty()) c.drawText(note, 96f, TOP + 24f, said) else draw()
        // Back to the chapters, or to everyone.
        val down = if (who != null) "Cast" else below
        if (down.isNotEmpty()) way(c, "down", down, small, arrow)
        c.restoreToCount(all)
    }

    /** Over those in the scene and over the rest, each its own name, and a line between them. [more] is about whoever's highlighted. The names stay in sight for as long as anyone they're over does. */
    private fun apart(c: Canvas, more: String) {
        val scrolled = people.scroll.value
        val on = people.settle.value
        val end = if (below.isEmpty()) 1824f else 1744f - small.measureText(below)
        val wide = head.measureText(SCENE)
        val rest = people.split < people.count
        val away = people.at >= people.split
        val second = if (rest) 96f + people.rest(people.split) - scrolled else 4000f
        val x = minOf(96f, second - wide - 60f)
        if (x + wide > 0f) c.drawText(SCENE, x, TOP - 40f, head)
        var room = minOf(second - 40f, end)
        if (rest) {
            val at = maxOf(96f, second)
            val w = others(away)
            // Not while somebody's name needs the room, nor where it would only half fit.
            val clash = !away && more.isNotEmpty() && x + wide + 24f + said.measureText(more) > second - 40f
            if (!clash && at + w.measureText(REST) < end) { w.alpha = (255 * on).toInt(); c.drawText(REST, at, TOP - 40f, w); w.alpha = 255 }
            if (clash || away) room = end
            if (away && more.isNotEmpty()) (at + w.measureText(REST) + 24f).let { m -> if (end - m > 200f) c.drawText(Kit.cut(more, said, end - m), m, TOP - 41f, said) }
            val line = second - (GAP + 24f) / 2f
            if (line > 0f) { divide.alpha = (90 * on).toInt(); c.drawRect(line - 1f, TOP - 70f, line + 1f, TOP + people.h + 70f, divide) }
        }
        if (!away && more.isNotEmpty()) (x + wide + 24f).let { m -> c.drawText(Kit.cut(more, said, room - m), m, TOP - 41f, said) }
    }
    private fun others(lit: Boolean) = if (lit) head else quiet

    /** The highlighted one last: it's larger, and its picture is the one to fetch first. */
    private inline fun row(c: Canvas, l: Line, count: Int, draw: (Int, Float) -> Unit) {
        val x0 = 96f - l.scroll.step()
        val s = l.spot.step()
        for (i in 0 until count) if (i != l.at) one(c, l, i, x0, lift(l, i, s), draw)
        if (l.at < count) one(c, l, l.at, x0, lift(l, l.at, s), draw)
    }

    private fun lift(l: Line, i: Int, s: Float) = if (l.count == 0) 0f else (1f - abs(i - s)).coerceIn(0f, 1f)

    private inline fun one(c: Canvas, l: Line, i: Int, x0: Float, lift: Float, draw: (Int, Float) -> Unit) {
        val x = x0 + l.place(i)
        if (x > 1920f || x + l.w < 0f) return
        c.save()
        c.translate(x, TOP)
        if (lift > 0f) (1f + .03f * lift).let { c.scale(it, it, l.w / 2f, l.h / 2f) }
        draw(i, lift)
        c.restore()
    }

    /** The picture at [url] in its place, coming in gently the first time. */
    private fun still(c: Canvas, l: Line, i: Int, url: String, bright: Float = 1f): Boolean {
        val b = if (i < l.count && url.isNotEmpty()) picture(url) else null
        if (i < l.count) { if (b == null) l.since[i] = 0L else if (l.since[i] == 0L) l.since[i] = SystemClock.uptimeMillis() }
        val seen = if (b == null) 0f else ((SystemClock.uptimeMillis() - l.since[i]) / 140f).coerceIn(0f, 1f)
        if (seen * bright < 1f) c.drawRoundRect(0f, 0f, l.w, l.h, round, round, blank)
        if (b != null) { l.stills[i].draw(c, b, l.w, l.h, round, seen * bright); if (seen < 1f) postInvalidateOnAnimation() }
        return b != null
    }

    private fun edge(c: Canvas, l: Line, lift: Float) {
        if (Kit.young) c.drawRoundRect(3f, 3f, l.w - 3f, l.h - 3f, round - 3f, round - 3f, frame)
        if (lift > 0f) { ring.alpha = (255 * lift).toInt(); c.drawRoundRect(-3f, -3f, l.w + 3f, l.h + 3f, round + 3f, round + 3f, ring) }
    }

    private fun face(c: Canvas, i: Int, lift: Float) {
        val f = faces?.getOrNull(i)
        // Whoever isn't in the scene stands back a little, until they're looked at.
        val bright = if (near.isEmpty() || f == null || f.id in near) 1f else ASIDE + (1f - ASIDE) * maxOf(lift, 1f - people.settle.value)
        if (!still(c, people, i, f?.picture.orEmpty(), bright) && f != null && (f.picture.isEmpty() || missing(f.picture))) c.drawText(f.name.split(' ').filter { it.isNotEmpty() }.let { listOf(it.first(), it.last()).take(it.size) }.joinToString("") { it.take(1) }.uppercase(), people.w / 2f, people.h / 2f + 22f, initials)
        edge(c, people, lift)
        if (f == null) return
        c.drawText(Kit.cut(f.name, name, people.w + 10f), 2f, people.h + 38f, name)
        c.drawText(Kit.cut(f.part, part, people.w + 10f), 2f, people.h + 68f, part)
    }

    /** Who that is in full, if there wasn't room for it under their picture. */
    private fun whole(f: Actor) = if (maxOf(name.measureText(f.name), part.measureText(f.part)) <= people.w + 10f) "" else listOf(f.name, f.part).filter { it.isNotEmpty() }.joinToString("  \u00b7  ")

    private fun film(c: Canvas, i: Int, lift: Float) {
        val o = others?.getOrNull(i)
        still(c, films, i, o?.art.orEmpty())
        if (o != null) {
            c.drawRoundRect(0f, 0f, films.w, films.h, round, round, under)
            val side = if (Kit.young) 30f else 24f
            val low = films.h - if (Kit.young) 34f else 30f
            val year = year(o)
            c.drawText(year, films.w - side - time.measureText(year), low, time)
            c.drawText(Kit.cut(o.title, title, room(year)), side, low, title)
            // They've seen this one.
            if (Cast.known(o)) { c.drawCircle(films.w - 42f, 42f, 21f, gold); Icons.draw(c, "tick", films.w - 56f, 28f, 28f, tick) }
        }
        edge(c, films, lift)
    }

    private fun year(o: Card) = o.meta.take(4).takeIf { y -> y.length == 4 && y.all(Char::isDigit) }.orEmpty()
    /** What a title has beside its [year]. */
    private fun room(year: String) = films.w - (if (Kit.young) 60f else 48f) - 20f - time.measureText(year)

    internal companion object {
        const val R = 20f
        const val TOP = 712f
        /** Places for pictures that aren't here yet. */
        const val BLANKS = 8
        private const val ASIDE = .4f
        /** Between those in the scene and the rest, on top of what's between any two. */
        private const val GAP = 88f
        private const val SCENE = "In this scene"
        private const val REST = "Rest of the cast"

        /** What's under a row along the bottom, so it can be read over any film. */
        fun footing() = Paint().apply { shader = LinearGradient(0f, 480f, 0f, 1080f, intArrayOf(0x0004080F, 0xA604080F.toInt(), 0xE604080F.toInt()), floatArrayOf(0f, .36f, 1f), Shader.TileMode.CLAMP) }

        /** At the right of a row's name: which button leads somewhere from here, and where. */
        fun way(c: Canvas, way: String, where: String, words: Paint, arrow: Paint) {
            val x = 1824f - words.measureText(where)
            Icons.draw(c, way, x - 40f, TOP - 67f, 28f, arrow)
            c.drawText(where, x, TOP - 44f, words)
        }
    }
}
