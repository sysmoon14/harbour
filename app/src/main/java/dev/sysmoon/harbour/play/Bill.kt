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
import dev.sysmoon.harbour.core.Fame
import dev.sysmoon.harbour.core.Role
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.ui.Fitted
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Icons
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.aloud
import dev.sysmoon.harbour.ui.fade
import dev.sysmoon.harbour.ui.slab
import dev.sysmoon.harbour.ui.tone
import kotlin.math.abs

/** Who's in the film, along the bottom as its chapters are, and what one of them is known for, or what else there is here with them in it. */
class Bill(context: Context, private val picture: (String) -> Bitmap?, private val missing: (String) -> Boolean) : Layer(context) {
    /** A row of pictures of one size, with a highlight that moves along it. */
    private inner class Line(val w: Float, val h: Float, val shown: Int, val top: Float, val x: Float = 96f, val y: Float = TOP) {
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

        fun fill(n: Int, apart: Int = 0) {
            count = n
            at = 0
            start = 0
            split = apart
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
            // Far enough along for there to be room for what the second part is called.
            if (this === posters && split in 1..at) start = maxOf(start, split - 3)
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

    // What they're known for has them at the left, and posters beside them.
    private var beside = false
    private var fame: Fame.Shown? = null
    /** All of it in one row: what they're known for, then the rest of what's here. */
    private var roles = emptyList<Role>()
    private val posters = Line(190f, 285f, 6, .5f, SIDE, HIGH)
    /** A series of films, opened up. */
    private var set: Role? = null
    private val inSet = Line(190f, 285f, 6, .5f, SIDE, HIGH)
    /** Whoever that is, for as long as there's anything of theirs to be seen, and where they were in the row. */
    private var pressed: Actor? = null
    private var seat = 0
    private var portrait = Still(.12f)
    val asks get() = fame?.asks == true
    val role: Role? get() = if (who == null || !beside) null else set.let { s -> if (s != null) s.all.getOrNull(inSet.at) else roles.getOrNull(posters.at) }

    val face: Actor? get() = if (who == null) faces?.getOrNull(people.at) else null
    val film: Card? get() = if (who == null) null else if (beside) role?.card else others?.getOrNull(films.at)
    override val spoken get() = face?.let { aloud(it.name, it.part) } ?: role?.let { aloud(it.title, it.part) } ?: film?.let { aloud(it.title, it.meta) } ?: note

    private val shown = Glide(this, 0f, 170)
    /** From the faces to the films. */
    private val turn = Glide(this, 0f, 160)
    /** From everything to one series. */
    private val dive = Glide(this, 0f, 160)
    private val head = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val quiet = Kit.text(Kit.display, 40f, Kit.MUTED, -.5f)
    private val divide = Kit.fill(Kit.TEXT)
    private val name = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val part = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val title = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val time = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val said = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val small = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val initials = Kit.text(Kit.display, 64f, 0x80FFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER }
    private val foot by Fitted { footing() }
    private val under by Fitted { Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = fade(films.h - 160f, films.h, 0xE0) } }
    private val blank = Kit.fill(0xFF1B2F4A.toInt())
    private val gold = Kit.fill(Kit.gold)
    private val tick = Kit.stroke(Kit.ink, 2.6f)
    private val arrow = Kit.stroke(Kit.TEXT, 2f)
    private val called = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val asWho = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val white = Kit.fill(Kit.TEXT)
    private val play = Kit.fill(Kit.ink)
    private val triangle = Path().apply { moveTo(-6.5f, -10f); lineTo(10.5f, 0f); lineTo(-6.5f, 10f); close() }
    /** The edges of the ones behind, where there's more than one. */
    private val behind = listOf(24f to Kit.fill(0xFF33497A.toInt()), 12f to Kit.fill(0xFF5470AB.toInt()))
    private val brim = Kit.stroke(0x47FFFFFF, 2f)
    private val ring = Kit.ring(6f, Kit.gold)
    /** A child's have a chunky white frame, as on their home screen. */
    private val frame = Kit.stroke(Kit.TEXT, 7f)
    private var round = R

    override fun dress() {
        ring.tone = Kit.gold
        gold.tone = Kit.gold
        tick.tone = Kit.ink
        ring.strokeWidth = if (Kit.young) 9f else 6f
        round = if (Kit.young) 34f else R
        invalidate()
    }

    /** Just this one of them, who was pressed on a page that's still there above. */
    fun only(face: Actor, known: Boolean) {
        show(listOf(face), "")
        lone = true
        ask(face, known)
        turn.snap(1f)
    }
    private var lone = false
    private val everyone get() = if (lone) "Cast & crew" else "Cast"
    private val out get() = if (lone) "up" else "down"

    /** The faces, or somewhere for them to go if they aren't known yet. */
    fun show(faces: List<Actor>?, below: String) {
        lone = false
        this.below = below
        all = faces
        moved = false
        seat()
        who = null
        set = null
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

    /** The one they pressed. [known] for what they're known for, with them staying where they can be seen. */
    fun ask(face: Actor, known: Boolean) {
        who = face
        note = ""
        beside = known
        others = null
        fame = null
        roles = emptyList()
        set = null
        dive.snap(0f)
        pressed = face
        seat = people.at
        (if (known) posters else films).fill(0)
        turn.to(1f)
        invalidate()
    }

    /** What [of] is known for, and what's here, if that's still who they want. */
    fun answer(of: Actor, shown: Fame.Shown?, why: String) {
        if (who != of || !beside) return
        fame = shown
        roles = shown?.let { it.known + it.more }.orEmpty()
        posters.fill(roles.size, shown?.known?.size?.takeIf { it < roles.size } ?: 0)
        note = if (roles.isEmpty()) why else ""
        invalidate()
    }

    /** All the films in a series. */
    fun enter(role: Role) { set = role; pile = role; inSet.fill(role.all.size); dive.to(1f); invalidate() }
    private var pile: Role? = null

    /** What there is with [of] in it, if that's still who they want. */
    fun answer(of: Actor, all: List<Card>, why: String) {
        if (who != of) return
        others = all
        films.fill(all.size)
        note = if (all.isEmpty()) why else ""
        invalidate()
    }

    /** The same film with something changed about it. */
    fun swap(card: Card) { others = others?.map { if (it.id == card.id) card else it }; each { if (it.card?.id == card.id) it.copy(card = card) else it } }

    /** It turns out to be here after all. */
    fun found(role: Role, card: Card) = each { if (it.key == role.key) it.copy(card = card) else it }

    private fun each(change: (Role) -> Role) {
        fun all(r: Role) = change(r).let { n -> if (n.all.isEmpty()) n else n.copy(all = n.all.map(change)) }
        roles = roles.map(::all)
        set = set?.let(::all)
        if (set != null) pile = set
        invalidate()
    }

    /** From one of them back to all of them. False if that's where it was. */
    fun back(): Boolean {
        if (set != null) { set = null; dive.to(0f); invalidate(); return true }
        if (who == null || lone) return false
        who = null
        note = ""
        turn.to(0f)
        invalidate()
        return true
    }

    /** It has gone from the screen, and so have they. */
    fun empty() {
        if (open) return
        all = null
        faces = null
        others = null
        roles = emptyList()
        fame = null
        who = null
        set = null
        pile = null
        pressed = null
        portrait = Still(.12f)
        for (l in listOf(people, films, posters, inSet)) l.fill(0)
    }

    fun close() { if (!open) return; open = false; shown.to(0f); onOpen(false); invalidate() }

    fun move(right: Boolean) { moved = true; (if (who == null) people else if (!beside) films else if (set == null) posters else inSet).move(right); invalidate() }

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
            else seen(c, 1f - t, "", "") { row(c, people, faces?.size ?: 0) { i, lift -> face(c, i, lift) }; apart(c, people, SCENE, REST, more, below) }
        }
        val w = who
        if (beside) { if (t > 0f) pressed?.let { beside(c, it, t) } }
        else if (t > 0f && w != null) seen(c, t, "Also with ${w.name}", film?.takeIf { title.measureText(it.title) > room(year(it)) }?.title.orEmpty()) { row(c, films, others?.size ?: BLANKS) { i, lift -> film(c, i, lift) } }
        c.restoreToCount(all)
    }

    private inline fun seen(c: Canvas, a: Float, what: String, more: String, draw: () -> Unit) {
        val all = if (a < 1f) c.saveLayerAlpha(0f, 480f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        if (what.isNotEmpty()) c.drawText(Kit.cut(what, head, 1300f), 96f, TOP - 40f, head)
        if (more.isNotEmpty()) (96f + head.measureText(what) + 24f).let { x -> c.drawText(Kit.cut(more, said, 1560f - x), x, TOP - 41f, said) }
        if (note.isNotEmpty()) c.drawText(note, 96f, TOP + 24f, said) else draw()
        // Back to the chapters, or to everyone.
        val down = if (who != null) everyone else below
        if (down.isNotEmpty()) way(c, out, down, small, arrow)
        c.restoreToCount(all)
    }

    /** Over the [first] of them and over the [rest], each its own name, and a line between them. [more] is about whichever's highlighted, and [down] is where that leads. The names stay in sight for as long as anything they're over does. */
    private fun apart(c: Canvas, l: Line, first: String, last: String, more: String, down: String) {
        val scrolled = l.scroll.value
        val on = l.settle.value
        val y = l.y - 40f
        val end = if (down.isEmpty()) 1824f else 1744f - small.measureText(down)
        val rest = l.split < l.count
        val away = l.at >= l.split
        // With posters it's the one they're in that's lit. Whoever is in the scene stays lit, as that's what they came for.
        val one = if (l === people) head else others(!away)
        val wide = one.measureText(first)
        val second = if (rest) l.x + l.rest(l.split) - scrolled else 4000f
        val x = minOf(l.x, second - wide - 60f)
        if (x + wide > 0f) c.drawText(first, x, y, one)
        var room = minOf(second - 40f, end)
        if (rest) {
            val at = maxOf(l.x, second)
            val w = others(away)
            // Not while somebody's name needs the room, nor where it would only half fit.
            val clash = !away && more.isNotEmpty() && x + wide + 24f + said.measureText(more) > second - 40f
            if (!clash && at + w.measureText(last) < end) { w.alpha = (255 * on).toInt(); c.drawText(last, at, y, w); w.alpha = 255 }
            if (clash || away) room = end
            if (away && more.isNotEmpty()) (at + w.measureText(last) + 24f).let { m -> if (end - m > 200f) c.drawText(Kit.cut(more, said, end - m), m, y - 1f, said) }
            val line = second - (GAP + 24f) / 2f
            if (line > 0f) { divide.alpha = (90 * on).toInt(); c.drawRect(line - 1f, l.y - 70f, line + 1f, l.y + l.h + 70f, divide) }
        }
        if (!away && more.isNotEmpty()) (x + wide + 24f).let { m -> c.drawText(Kit.cut(more, said, room - m), m, y - 1f, said) }
    }
    private fun others(lit: Boolean) = if (lit) head else quiet

    /** The highlighted one last: it's larger, and its picture is the one to fetch first. The others are fetched from the left. */
    private inline fun row(c: Canvas, l: Line, count: Int, draw: (Int, Float) -> Unit) {
        val x0 = l.x - l.scroll.step()
        val s = l.spot.step()
        for (i in count - 1 downTo 0) if (i != l.at) one(c, l, i, x0, lift(l, i, s), draw)
        if (l.at < count) one(c, l, l.at, x0, lift(l, l.at, s), draw)
    }

    private fun lift(l: Line, i: Int, s: Float) = if (l.count == 0) 0f else (1f - abs(i - s)).coerceIn(0f, 1f)

    private inline fun one(c: Canvas, l: Line, i: Int, x0: Float, lift: Float, draw: (Int, Float) -> Unit) {
        val x = x0 + l.place(i)
        if (x > 1920f || x + l.w < 0f) return
        // Beside whoever they're known by, those that go by them fade rather than being cut off.
        val by = if (l.x > 96f) (l.x - x) / (l.w * .6f) else 0f
        if (by >= 1f) return
        if (by > .02f) c.saveLayerAlpha(x - 10f, l.y - 40f, x + l.w + 20f, 1080f, (255 * (1f - by)).toInt()) else c.save()
        c.translate(x, l.y)
        if (lift > 0f) (1f + .03f * lift).let { c.scale(it, it, l.w / 2f, l.h / 2f) }
        draw(i, lift)
        c.restore()
    }

    /** The picture at [url] in its place, coming in gently the first time. */
    private fun still(c: Canvas, l: Line, i: Int, url: String, lift: Float, bright: Float = 1f): Boolean {
        val b = if (i < l.count && url.isNotEmpty()) picture(url) else null
        if (i < l.count) { if (b == null) l.since[i] = 0L else if (l.since[i] == 0L) l.since[i] = SystemClock.uptimeMillis() }
        val seen = if (b == null) 0f else ((SystemClock.uptimeMillis() - l.since[i]) / 140f).coerceIn(0f, 1f)
        if (seen * bright < 1f) c.slab(0f, 0f, l.w, l.h, round, round, blank)
        if (b != null) { l.stills[i].draw(c, b, l.w, l.h, round, seen * bright); if (seen < 1f) postInvalidateOnAnimation() }
        return b != null
    }

    private fun edge(c: Canvas, l: Line, lift: Float) {
        if (Kit.young) c.slab(3f, 3f, l.w - 3f, l.h - 3f, round - 3f, round - 3f, frame)
        if (lift > 0f) { ring.alpha = (255 * lift).toInt(); c.slab(-3f, -3f, l.w + 3f, l.h + 3f, round + 3f, round + 3f, ring) }
    }

    private fun face(c: Canvas, i: Int, lift: Float) {
        val f = faces?.getOrNull(i)
        // On their way to somewhere else, or back from it.
        if (beside && f != null && f == pressed && turn.value > 0f) return
        // Whoever isn't in the scene stands back a little, until they're looked at.
        val bright = if (near.isEmpty() || f == null || f.id in near) 1f else ASIDE + (1f - ASIDE) * maxOf(lift, 1f - people.settle.value)
        if (!still(c, people, i, f?.picture.orEmpty(), lift, bright) && f != null && (f.picture.isEmpty() || missing(f.picture))) letters(c, f, people.h)
        edge(c, people, lift)
        if (f != null) names(c, f, people.h)
    }

    private fun letters(c: Canvas, f: Actor, tall: Float) = c.drawText(f.initials, people.w / 2f, tall / 2f + 22f, initials)
    private fun names(c: Canvas, f: Actor, tall: Float) {
        c.drawText(Kit.cut(f.name, name, people.w + 10f), 2f, tall + 38f, name)
        c.drawText(Kit.cut(f.part, part, people.w + 10f), 2f, tall + 68f, part)
    }

    /** Who that is in full, if there wasn't room for it under their picture. */
    private fun whole(f: Actor) = if (maxOf(name.measureText(f.name), part.measureText(f.part)) <= people.w + 10f) "" else listOf(f.name, f.part).filter { it.isNotEmpty() }.joinToString("  \u00b7  ")

    private fun film(c: Canvas, i: Int, lift: Float) {
        val o = others?.getOrNull(i)
        still(c, films, i, o?.art.orEmpty(), lift)
        if (o != null) {
            c.slab(0f, 0f, films.w, films.h, round, round, under)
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

    /** Them at the left, from where they were in the row, and what they're known for beside them. */
    private fun beside(c: Canvas, f: Actor, t: Float) {
        val from = people.x + people.place(seat) - people.scroll.value
        val tall = people.h + (posters.h - people.h) * t
        c.save()
        c.translate(from + (96f - from) * t, people.y + (HIGH - people.y) * t)
        val b = if (f.picture.isEmpty()) null else picture(f.picture)
        if (b != null) portrait.draw(c, b, people.w, tall, round) else { c.slab(0f, 0f, people.w, tall, round, round, blank); if (f.picture.isEmpty() || missing(f.picture)) letters(c, f, tall) }
        names(c, f, tall)
        c.restore()
        val all = c.saveLayerAlpha(0f, 480f, 1920f, 1080f, (255 * t).toInt())
        fame?.age?.let { if (it.isNotEmpty()) c.drawText(it, 96f, HIGH - 41f, said) }
        divide.alpha = 80
        c.drawRect(EDGE - 1f, HIGH - 70f, EDGE + 1f, HIGH + posters.h + 80f, divide)
        // The rest of it goes by behind them.
        c.clipRect(EDGE + 2f, 480f, 1920f, 1080f)
        val d = dive.step()
        if (d < 1f) shelf(c, 1f - d, posters, roles, "") { more ->
            val k = fame?.known?.size ?: 0
            if (posters.split > 0) apart(c, posters, KNOWN, "More in your library", more, everyone)
            else named(c, if (k == 0 && fame != null) "In your library" else KNOWN, more, everyone)
        }
        val s = pile
        if (d > 0f && s != null) shelf(c, d, inSet, s.all, s.title) { more -> named(c, s.title, more, KNOWN) }
        c.restoreToCount(all)
    }

    /** What a row of posters is, and which of them this is. */
    private fun named(c: Canvas, what: String, more: String, down: String) {
        val end = 1744f - small.measureText(down)
        val s = Kit.cut(what, head, 760f)
        c.drawText(s, SIDE, HIGH - 40f, head)
        if (more.isNotEmpty()) (SIDE + head.measureText(s) + 24f).let { x -> c.drawText(Kit.cut(more, said, end - x), x, HIGH - 41f, said) }
    }

    /** A row of [all], among the films [of] a series if that's what they are, under whatever is [over] it. */
    private inline fun shelf(c: Canvas, a: Float, l: Line, all: List<Role>, of: String, over: (String) -> Unit) {
        val layer = if (a < 1f) c.saveLayerAlpha(EDGE, 480f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        if (note.isNotEmpty()) c.drawText(note, SIDE, HIGH + 24f, said)
        else row(c, l, if (l.count == 0) BLANKS else l.count) { i, lift -> poster(c, l, i, all.getOrNull(i), of, lift) }
        over(all.getOrNull(l.at)?.let { r -> listOf(r.title, r.years).filter { it.isNotEmpty() }.joinToString(", ") }.orEmpty())
        val down = if (of.isEmpty()) everyone else KNOWN
        way(c, out, down, small, arrow, HIGH)
        c.restoreToCount(layer)
    }

    private fun poster(c: Canvas, l: Line, i: Int, r: Role?, of: String, lift: Float) {
        if (r != null && r.all.isNotEmpty()) for ((d, p) in behind) { c.slab(d, -d, l.w - d, 40f, 16f, 16f, p); c.slab(d + 1f, 1f - d, l.w - d - 1f, 40f, 15f, 15f, brim) }
        val there = still(c, l, i, r?.poster.orEmpty(), lift)
        if (r == null) return
        if (!there && (r.poster.isEmpty() || missing(r.poster))) Kit.wrap(r.title, called, l.w - 32f, 5).let { t -> t.forEachIndexed { n, s -> c.drawText(s, 16f, l.h / 2f + 8f + (n - (t.size - 1) / 2f) * 32f, called) } }
        // They've seen it, or it's here to be seen.
        if (r.here) {
            c.drawCircle(l.w - 31f, 31f, 21f, if (r.seen) gold else white)
            if (r.seen) Icons.draw(c, "tick", l.w - 45f, 17f, 28f, tick) else { c.translate(l.w - 31f, 31f); c.drawPath(triangle, play); c.translate(31f - l.w, -31f) }
        }
        edge(c, l, lift)
        c.drawText(Kit.cut(if (of.isEmpty()) r.title else Fame.short(r, of), called, l.w + 10f), 2f, l.h + 38f, called)
        c.drawText(Kit.cut(if (of.isEmpty()) r.line else "${r.year}", asWho, l.w + 10f), 2f, l.h + 67f, asWho)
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
        /** Posters are taller than faces, so they start a little higher. The first is here, and the line before it. */
        private const val HIGH = 692f
        private const val SIDE = 406f
        private const val EDGE = 357f
        private const val KNOWN = "Known for"
        private const val SCENE = "In this scene"
        private const val REST = "Rest of the cast"

        /** What's under a row along the bottom, so it can be read over any film. */
        fun footing() = Paint().apply { shader = LinearGradient(0f, 480f, 0f, 1080f, intArrayOf(Kit.tone(0x0004080F), Kit.tone(0xA604080F.toInt()), Kit.tone(0xE604080F.toInt())), floatArrayOf(0f, .36f, 1f), Shader.TileMode.CLAMP) }

        /** At the right of a row's name: which button leads somewhere from here, and where. */
        fun way(c: Canvas, way: String, where: String, words: Paint, arrow: Paint, top: Float = TOP) {
            val x = 1824f - words.measureText(where)
            Icons.draw(c, way, x - 40f, top - 67f, 28f, arrow)
            c.drawText(where, x, top - 44f, words)
        }
    }
}
