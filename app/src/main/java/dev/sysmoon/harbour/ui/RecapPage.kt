package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Stop
import dev.sysmoon.harbour.core.Veil
import dev.sysmoon.harbour.ui.Pen.BLACK
import dev.sysmoon.harbour.ui.Pen.WHITE
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.tell
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write
import kotlin.math.abs

/**
 * What has happened so far: a stop for each episode before this one, and then this one up to where they left it. The first skin has them
 * down the right over the title's own picture, and the others one at a time and hung on the wall. OK carries on with the film whatever
 * there is on here, and while any of it is still being written.
 */
class RecapPage(context: Context, private val pictures: Pictures, private val picture: (String) -> Bitmap?, private val missing: (String) -> Boolean) : Layer(context) {
    /**
     * Everything there is to say. [play] is what OK does, and [arts] where there's a picture of each stop: nothing for one without, and
     * null while that isn't known. [why] is said instead of any stops.
     */
    data class Told(val card: Card, val place: String, val into: String, val play: String, val stops: List<Stop>, val arts: List<String?>, val note: String, val why: String = "")

    var open = false
        private set
    var told: Told? = null
        private set
    /** What's behind the title's own page. It does for a stop that has no picture. */
    var behind: Bitmap? = null
        set(v) { if (field !== v) { field = v; invalidate() } }
    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false

    private val shade = Glide(this, 0f, 150, fades = true)
    private val whole = RectF(0f, 0f, 1920f, 1080f)
    /** Goes up whenever there's something else to say, or another way to say it. */
    private var worn = 0

    private val head = Kit.text(Kit.display, 64f, Kit.TEXT, -1.5f)
    private val big = Kit.text(Kit.display, 56f, Kit.TEXT, -1.2f)
    private val large = Kit.text(Kit.display, 68f, Kit.TEXT, -2f)
    private val called = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val name = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val gold = Kit.text(Kit.strong, 28f, Kit.GOLD)
    private val small = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val words = Kit.text(Kit.body, 28f, SOFT)
    private val dull = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val lesser = Kit.text(Kit.body, 26f, SOFT)
    private val meta = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val quiet = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val brief = Kit.text(Kit.body, 26f, SOFT)
    private val button = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val story = Kit.text(Kit.body, 34f, Kit.TEXT)
    private val lower = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val tale = Kit.text(Kit.body, 32f, Kit.TEXT)
    private val plate = Kit.fill(Kit.GOLD)
    private val dot = Kit.fill(Kit.GOLD)
    private val ring = Kit.stroke(Kit.GOLD, 5f)
    private val bone = Kit.fill(0x24FFFFFF)
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dim by Fitted { Paint().apply { shader = LinearGradient(0f, 0f, 0f, 1080f, intArrayOf(Kit.tone(0xEB04080F.toInt()), Kit.tone(0xDB04080F.toInt()), Kit.tone(0xE604080F.toInt())), floatArrayOf(0f, .3f, 1f), Shader.TileMode.CLAMP) } }
    private val foot = Board.fall(0f, H, 0f to 0, .5f to 0, .74f to 0x66000000, 1f to 0xE0000000.toInt())
    private val triangle = Path().apply { moveTo(-7.5f, -11.5f); lineTo(12f, 0f); lineTo(-7.5f, 11.5f); close() }
    private val box = RectF()

    init { visibility = INVISIBLE }

    override fun dress() {
        for (p in listOf(plate, dot, ring)) p.tone = Kit.gold
        gold.tone = Kit.gold
        lay()
    }

    fun open(t: Told, behind: Bitmap?) {
        open = true
        this.behind = behind
        landed.clear()
        told = null
        tell(t)
        at = 0; scroll.snap(0f)
        slide = 0; along.snap(0f); turn.snap(1f)
        visibility = VISIBLE
        shade.to(1f)
    }

    /** More is known of it. What they're looking at stays where it is. */
    fun tell(t: Told) { if (t != told) { told = t; lay() } }

    fun close() {
        if (!open) return
        open = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }
    /** At once, as nobody is looking. */
    fun shut() { if (open) { close(); shade.snap(0f) } }

    // What goes where.

    /** A picture on the page, and which stop it's of. [now] has the highlight's edge round it. */
    private class Photo(val stop: Int, val l: Float, val t: Float, val r: Float, val b: Float, val round: Float, val now: Boolean = false)
    /** A piece of it that's never left half off the top, [h] high from [y]. Its words are kept as they were drawn, and only move: see [Kept]. */
    private class Slab(val stop: Int, val y: Float, val h: Float, val photos: List<Photo> = emptyList(), val words: (Canvas) -> Unit) { val kept = if (Build.VERSION.SDK_INT >= 29) Kept("stop") else null }
    private var slabs = emptyList<Slab>()
    /** Each place it comes to rest at, from the top to the foot, and which of them it's at. */
    private var rests = listOf(0f)
    private var at = 0
    private val scroll = Glide(this, 0f, 260)
    private val lone get() = told?.stops?.size == 1
    /** What there is to say, by the paragraph. */
    private class Line(val text: String, val y: Float, val first: Boolean)

    private fun lay() {
        worn++
        val was = slabs.firstOrNull { it.y - scroll.target >= -1f }?.stop
        val stood = slides.getOrNull(slide)?.stop
        slabs = emptyList(); slides = emptyList(); rests = listOf(0f)
        val t = told
        if (t != null) when (Kit.skin.plan) { Plan.HARBOUR -> down(t); Plan.FOCUS -> apart(t); Plan.GALLERY -> hung(t) }
        slide = slides.indexOfFirst { it.stop == stood }.coerceAtLeast(0)
        along.snap(slides.getOrNull(slide)?.stop?.toFloat() ?: 0f)
        val to = slabs.firstOrNull { it.stop == was && was != 0 }?.y
        at = if (to == null || scroll.target == 0f) 0 else rests.indexOfLast { it <= to - slabs[0].y + 1f }.coerceAtLeast(0)
        scroll.snap(rests[at])
        invalidate()
    }

    /** Where it stops on the way down: each time what was only partly there, or wasn't at all, comes to the top. */
    private fun rest(foot: Float) {
        val top = slabs.firstOrNull()?.y ?: return
        val most = slabs.last().let { it.y + it.h } - foot
        if (most <= 0f) return
        val all = arrayListOf(0f)
        while (all.last() < most) {
            val now = all.last()
            val next = slabs.firstOrNull { it.y + it.h - now > foot + 1f }?.let { it.y - top } ?: most
            all += (if (next <= now) now + 640f else next).coerceAtMost(most)
        }
        rests = all
    }

    /** [s]'s words in lines [step] apart, the first of them on [y]. Each is by its paragraph, which has a little more room after it when there's a dot before it. */
    private fun flow(s: Stop, y: Float, wide: Float, p: TextPaint, step: Float): List<List<Line>> {
        var at = y
        return s.said.map { one -> Kit.wrap(one, p, wide - if (s.dots) 30f else 0f, 12).mapIndexed { i, it -> Line(it, at, i == 0).also { at += step } }.also { if (s.dots) at += step * .22f } }
    }

    private fun lines(c: Canvas, s: Stop, all: List<Line>, x: Float, p: TextPaint, colour: Int, mark: Int) {
        for (l in all) {
            if (s.dots && l.first) Pen.disc(c, x + 6f, l.y - p.textSize * .34f, 5f * p.textSize / 28f, mark)
            write(c, l.text, if (s.dots) x + 30f else x, l.y, p, colour)
        }
    }

    /** Somewhere for the words to go, while they're being written. */
    private fun bones(c: Canvas, x: Float, y: Float, wide: Float, step: Float, colour: Int) = listOf(.94f, .62f).forEachIndexed { i, much ->
        bone.color = part(colour, .16f)
        (y + i * step - step * .52f).let { c.drawRoundRect(x, it, x + wide * much, it + 16f, 8f, 8f, bone) }
    }

    // The first skin's: down the right, over the picture.

    private fun down(t: Told) {
        val x = 760f
        val gap = if (t.stops.any { it.now }) 40f else 56f
        val made = ArrayList<Slab>()
        var y = 0f
        t.stops.forEachIndexed { i, s ->
            // One by itself has no picture, as it's all one title and that's behind it already.
            val l = if (lone) x else x + 292f
            val p = if (lone) tale else words
            val step = if (lone) 48f else 40f
            val wide = if (lone) 930f else 1824f - l
            val all = flow(s, if (lone) 90f else 72f, wide, p, step)
            val tone = if (lone) Kit.TEXT else SOFT
            // As much goes with the picture as stands beside it.
            var with = 0
            while (with < all.size && (with == 0 || all.take(with).sumOf { it.size } < 3)) with++
            val end = all.take(with).lastOrNull()?.last()?.y ?: (if (lone) 138f else 112f)
            val h = maxOf(if (lone) 0f else 144f, end + 18f)
            made += Slab(i, y, h, if (lone) emptyList() else listOf(Photo(i, x, 0f, x + 256f, 144f, 18f, s.now))) { c ->
                title(c, s, l, 26f, 1824f - l)
                if (s.writing) bones(c, l, if (lone) 90f else 72f, wide, step, Kit.tone(Kit.TEXT))
                all.take(with).forEach { lines(c, s, it, l, p, Kit.tone(tone), Kit.tone(Kit.gold)) }
            }
            var foot = y + h
            for (one in all.drop(with)) {
                val top = one[0].y - 32f
                val from = y + top
                made += Slab(i, from, one.last().y + 18f - top) { c -> c.translate(0f, -top); lines(c, s, one, l, p, Kit.tone(tone), Kit.tone(Kit.gold)); c.translate(0f, top) }
                foot = y + one.last().y + 18f
            }
            y = foot + gap
        }
        val high = y - gap
        val from = maxOf(TOP, 540f - high / 2f)
        slabs = made.map { Slab(it.stop, it.y + from, it.h, it.photos, it.words) }
        rest(1028f)
    }

    private fun title(c: Canvas, s: Stop, x: Float, y: Float, room: Float) {
        val p = if (s.now) gold else name
        c.drawText(s.name, x, y, p)
        val more = listOf(s.title, s.upTo).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        if (more.isNotEmpty()) p.measureText(s.name).let { w -> c.drawText(Kit.cut((if (s.title.isEmpty()) "  " else " \u00b7 ") + more, dull, room - w), x + w, y, dull) }
    }

    private data class Side(val card: Card, val place: String, val into: String, val play: String, val said: String, val does: String, val logo: Bitmap?, val behind: Bitmap?, val worn: Int)
    private val side = if (Build.VERSION.SDK_INT >= 29) Kept("so far", picture = true) else null

    private fun harbour(c: Canvas, t: Told) {
        val does = Prompt.line(if (rests.size > 1) "[Up][Down] The rest" else "", "[Back] Back")
        val s = Side(t.card, t.place, t.into, t.play, if (t.why.isEmpty()) t.note else "", does, pictures.lettering(t.card), behind, worn)
        // All of this stays where it is while the rest goes by over it, and it's as large as the screen.
        if (Build.VERSION.SDK_INT >= 29 && side != null && c.isHardwareAccelerated) Kept.over(c, k) { side.draw(c, k, 0f, 0f, 1920f, 1080f, 1f, s) { left(it, s) } } else left(c, s)
        if (t.why.isNotEmpty()) Kit.wrap(t.why, tale, 930f, 3).let { all -> all.forEachIndexed { i, it -> write(c, it, 760f, 552f + (i - (all.size - 1) / 2f) * 48f, tale, Kit.tone(Kit.TEXT)) } }
        list(c) { y -> ((y - TOP + 45f) / 45f).coerceIn(0f, 1f) }
    }

    private fun left(c: Canvas, s: Side) {
        c.drawColor(0xFF070D17.toInt())
        s.behind?.let { pane(c, it, 0f, 0f, 1920f, 1080f, 0f, 1f) }
        c.drawRect(whole, dim)
        if (s.logo == null) c.drawText(Kit.cut(s.card.title, called, 900f), 96f, 107f, called)
        else { val k = minOf(320f / s.logo.width, 64f / s.logo.height); box.set(96f, 92f - s.logo.height * k / 2, 96f + s.logo.width * k, 92f + s.logo.height * k / 2); c.drawBitmap(s.logo, null, box, smooth) }
        Prompts.draw(c, s.does, 1824f - Prompts.width(s.does, brief), 101f, brief)
        c.drawText("Catch me up", 93f, 372f, head)
        c.drawText(Kit.cut(s.place, meta, ROOM), 96f, 432f, meta)
        val into = Kit.wrap(s.into, words, ROOM, 2)
        into.forEachIndexed { i, it -> c.drawText(it, 96f, 476f + i * 38f, words) }
        val y = 524f + (into.size - 1).coerceAtLeast(0) * 38f
        val play = Kit.cut(s.play, button, ROOM - 112f)
        c.slab(96f, y, 208f + button.measureText(play), y + 80f, 40f, 40f, plate)
        arrow(c, 142f, y + 40f, 28f, Kit.tone(Kit.ink))
        button.tone = Kit.ink
        c.drawText(play, 170f, y + 51f, button)
        Kit.wrap(s.said, quiet, 480f, 4).forEachIndexed { i, it -> c.drawText(it, 96f, y + 136f + i * 34f, quiet) }
    }

    // Hung on the wall, each with its label underneath.

    private fun hung(t: Told) {
        val gap = 32f
        val w = (RIGHT - LEFT - 2 * gap) / 3f
        val h = w * 9f / 16f
        val made = ArrayList<Slab>()
        if (lone) {
            // There's room for the one to be as large as a title's own, or as much of that as leaves some for the words.
            val s = t.stops[0]
            val col = (RIGHT - LEFT - 48f) / 2f
            val all = flow(s, 0f, col, words, 40f)
            val many = all.sumOf { it.size }
            var first = 0
            var half = 0
            while (first < all.size && half * 2 < many) half += all[first++].size
            // Something to read through goes down one and then the other.
            val cols = if (all.size > 1) listOf(all.take(first), all.drop(first)) else all.firstOrNull()?.chunked((many + 1) / 2).orEmpty().map { listOf(it) }
            val tall = cols.maxOfOrNull { it.last().last().y - it.first().first().y } ?: 40f
            val foot = (1040f - 40f - tall - 132f).coerceIn(300f, 600f)
            made += Slab(0, 40f, foot + 72f, listOf(Photo(0, LEFT, 0f, RIGHT, foot, 24f))) { c ->
                write(c, s.name, LEFT, foot + 60f, small, LEAF)
                write(c, Kit.cut(listOf(s.title, s.upTo).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), lesser, 700f), LEFT + small.measureText(s.name) + 16f, foot + 60f, lesser, LOW)
            }
            made += Slab(0, 40f + foot + 82f, tall + 50f) { c ->
                if (s.writing) bones(c, LEFT, 32f, col, 40f, INK)
                cols.forEachIndexed { i, some -> val up = some.first().first().y - 32f; c.translate(0f, -up); some.forEach { lines(c, s, it, LEFT + i * (col + 48f), words, INK, LEAF) }; c.translate(0f, up) }
            }
            slabs = made
            return rest(1040f)
        }
        val before = t.stops.withIndex().filter { !it.value.now }
        val narrow = before.map { (_, s) -> flow(s, h + 128f, w, lesser, 37f) }
        // One can't be hung in a row by itself, and some have too much to say for a column that thin.
        val row = before.size > 1 && narrow.all { it.sumOf { p -> p.size } <= 9 }
        var y = 0f
        if (row) for (three in before.chunked(3)) {
            val from = before.indexOf(three[0])
            val foot = maxOf(h + 165f, three.indices.maxOf { narrow[from + it].lastOrNull()?.last()?.y ?: 0f }) + 12f
            made += Slab(three[0].index, y, foot, three.mapIndexed { i, (n, _) -> (LEFT + i * (w + gap)).let { Photo(n, it, 0f, it + w, h, 24f) } }) { c ->
                three.forEachIndexed { i, (_, s) ->
                    val x = LEFT + i * (w + gap)
                    write(c, Kit.cut(s.name, small, w), x, h + 48f, small, LEAF)
                    write(c, Kit.cut(s.title, name, w), x, h + 86f, name, INK)
                    if (s.writing) bones(c, x, h + 128f, w, 37f, INK)
                    narrow[from + i].forEach { lines(c, s, it, x, lesser, PALE, LEAF) }
                }
            }
            y += maxOf(520f, foot + 48f)
        }
        if (row && y > 0f) y = maxOf(made.last().y + 590f, made.last().y + made.last().h + 60f)
        t.stops.forEachIndexed { i, s ->
            if (row && !s.now) return@forEachIndexed
            val a = LEFT + w + gap
            val titled = if (s.title.isEmpty()) 0f else 38f
            val all = flow(s, 70f + titled, RIGHT - a, lesser, 37f)
            var with = 0
            while (with < all.size && (with == 0 || all.take(with).sumOf { it.size } < 3)) with++
            val foot = maxOf(h, (all.take(with).lastOrNull()?.last()?.y ?: 0f) + 12f)
            made += Slab(i, y, foot, listOf(Photo(i, LEFT, 0f, LEFT + w, h, 24f))) { c ->
                write(c, s.name, a, 26f, small, LEAF)
                if (s.upTo.isNotEmpty()) write(c, s.upTo, a + small.measureText(s.name) + 16f, 26f, lesser, LOW)
                write(c, Kit.cut(s.title, name, RIGHT - a), a, 64f, name, INK)
                if (s.writing) bones(c, a, 70f + titled, RIGHT - a, 37f, INK)
                all.take(with).forEach { lines(c, s, it, a, lesser, PALE, LEAF) }
            }
            var end = y + foot
            for (one in all.drop(with)) {
                val top = one[0].y - 30f
                made += Slab(i, y + top, one.last().y + 12f - top) { c -> c.translate(0f, -top); lines(c, s, one, a, lesser, PALE, LEAF); c.translate(0f, top) }
                end = y + one.last().y + 12f
            }
            y = end + 56f
        }
        val high = made.lastOrNull()?.let { it.y + it.h } ?: return
        val from = if (t.stops.any { it.now }) 40f else (540f - high / 2f).coerceIn(40f, 230f)
        slabs = made.map { Slab(it.stop, it.y + from, it.h, it.photos, it.words) }
        rest(1040f)
    }

    private fun gallery(c: Canvas, t: Told) {
        c.drawColor(Kit.skin.page)
        val x = 88f
        write(c, "Catch me up", x - 2f, 236f, big, INK)
        var y = 290f
        write(c, Kit.cut(t.card.title, meta, WALL), x, y, meta, INK)
        for (l in listOf(Kit.cut(t.place, words, WALL)).filter { it.isNotEmpty() } + Kit.wrap(t.into, words, WALL, 2)) { y += if (y == 290f) 42f else 38f; write(c, l, x, y, words, LOW) }
        y = maxOf(y + 48f, 418f)
        fill(c, x - 24f, y, x + 480f, y + 68f, 20f, INK)
        arrow(c, x + 15f, y + 34f, 30f, Kit.skin.page)
        write(c, Kit.cut(t.play, name, 400f), x + 54f, y + 44f, name, Kit.skin.page)
        if (rests.size > 1) tell(c, "[Up][Down] The rest", x, y + 128f, brief, PALE)
        if (t.why.isEmpty()) Kit.wrap(t.note, quiet, 440f, 4).let { all -> all.forEachIndexed { i, it -> write(c, it, x, 1028f - (all.lastIndex - i) * 34f, quiet, LOW) } }
        else Kit.wrap(t.why, tale, 1100f, 3).forEachIndexed { i, it -> write(c, it, LEFT, 330f + i * 48f, tale, INK) }
        list(c) { 1f }
    }

    /** Whatever of it is on the screen. [seen] is how much, by how far down it is: nothing goes under what's along the top. */
    private fun list(c: Canvas, seen: (Float) -> Float) {
        val down = scroll.step()
        for (s in slabs) {
            val y = s.y - down
            if (y > 1080f || y + s.h < 0f) continue
            val a = if (down <= 0f) 1f else seen(y)
            if (a <= 0f) continue
            for (p in s.photos) {
                photo(c, p.stop, p.l, y + p.t, p.r, y + p.b, p.round * Kit.skin.round, a)
                if (p.now) { ring.alpha = (255 * a).toInt(); c.slab(p.l - 5f, y + p.t - 5f, p.r + 5f, y + p.b + 5f, p.round + 5f, p.round + 5f, ring) }
            }
            if (Build.VERSION.SDK_INT >= 29 && s.kept != null && c.isHardwareAccelerated) Kept.over(c, k) { s.kept.draw(c, k, EDGE, y - 12f, 1920f - EDGE, s.h + 24f, a, worn) { it.translate(-EDGE, 12f); s.words(it) } }
            else {
                val all = if (a < 1f) c.saveLayerAlpha(whole, (255 * a).toInt()) else c.save()
                c.translate(0f, y)
                s.words(c)
                c.restoreToCount(all)
            }
        }
    }

    // One at a time, as large as anything there is, with the light of it on the wall.

    /** As much as there's room for under the picture of one [stop]. What there is to say of it can take more than one. */
    private class Slide(val stop: Int, val lines: List<String>, val small: Boolean)
    private var slides = emptyList<Slide>()
    private var slide = 0
    private val along = Glide(this, 0f, 320)
    private val turn = Glide(this, 1f, 220, fades = true)

    private fun apart(t: Told) {
        slides = t.stops.flatMapIndexed { i, s ->
            val all = s.said.joinToString(" ")
            val few = Kit.wrap(all, story, 1300f, 9)
            if (few.size <= 3) return@flatMapIndexed listOf(Slide(i, few, false))
            val out = ArrayList<String>()
            for (one in s.said) if (out.isNotEmpty() && Kit.wrap(out.last() + " " + one, lower, 1240f, 9).size <= MOST) out[out.lastIndex] += " $one" else out += one
            out.map { Slide(i, Kit.wrap(it, lower, 1240f, MOST), true) }
        }
    }

    /** Where there's a picture of a stop at the size this one has them, if that's here. */
    private fun shot(t: Told, i: Int): Shot? = t.arts.getOrNull(i)?.let { if (it.isEmpty()) pictures.shot(t.card, Cut.WIDE) else if (Veil.under(it) != null) null else pictures.shot(Card("so far", CardKind.TITLE, "", "", art = it), Cut.WIDE) }

    private fun focus(c: Canvas, t: Told) {
        c.drawColor(BLACK)
        val on = along.step()
        val now = slides.getOrNull(slide)
        val near = t.stops.indices.filter { abs(it - on) < 1.5f }
        box.set(-70f, -90f, 1990f, 1150f)
        if (near.isEmpty()) pictures.shot(t.card, Cut.WIDE)?.shine(c, box, .62f)
        for (i in near) shot(t, i)?.let { box.set(-70f, -90f, 1990f, 1150f); it.shine(c, box, .62f * (1f - abs(i - on)).coerceAtLeast(0f)) }
        // The nearest last, as it's in front.
        for (i in near.sortedByDescending { abs(it - on) }) {
            val off = abs(i - on).coerceAtMost(1f)
            val x = MID + (i - on) * 1213f
            val size = 1f - .2f * off
            val r = (56f - 11f * off) * Kit.skin.round
            photo(c, i, x - W / 2f * size, 382f - H / 2f * size, x + W / 2f * size, 382f + H / 2f * size, r, 1f - .45f * off, t)
            val seen = (1f - 2f * off).coerceIn(0f, 1f)
            if (seen > 0f) plate(c, x, seen, r, listOf(t.stops[i].name, t.stops[i].upTo).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), t.stops[i].title.ifEmpty { if (t.place == t.card.title || t.stops[i].number < 0 && t.stops[i].now) t.card.title else "" })
        }
        if (near.isEmpty()) { box.set(MID - W / 2f, 40f, MID + W / 2f, 724f); behind?.let { pane(c, it, box.left, box.top, box.right, box.bottom, 56f, 1f) } ?: fill(c, box.left, box.top, box.right, box.bottom, 56f, Kit.skin.tile); plate(c, MID, 1f, 56f, "Catch me up", t.card.title) }

        if (slides.size > 1) {
            val step = minOf(64f, W / slides.size)
            var x = MID - (slides.size * step - 12f) / 2f
            slides.indices.forEach { i -> fill(c, x, 752f, x + step - 12f, 758f, 3f, if (i == slide) WHITE else 0x4DFFFFFF); x += step }
        }
        val seen = turn.step()
        if (now == null) Kit.wrap(t.why, story, 1300f, 3).forEachIndexed { i, it -> write(c, it, MID - story.measureText(it) / 2f, 818f + i * 46f, story, SNOW) }
        else if (t.stops[now.stop].writing) for ((i, much) in listOf(.8f, .5f).withIndex()) fill(c, MID - 600f * much, 796f + i * 48f, MID + 600f * much, 814f + i * 48f, 9f, 0x29FFFFFF)
        else (if (now.small) lower else story).let { p -> now.lines.forEachIndexed { i, it -> write(c, it, MID - p.measureText(it) / 2f, if (now.small) 800f + i * 41f else 818f + i * 46f, p, part(SNOW, seen)) } }

        val play = Kit.cut(t.play, button, 640f)
        val wide = 112f + button.measureText(play)
        val l = MID - wide / 2f
        fill(c, l, 960f, l + wide, 1040f, 40f, WHITE)
        arrow(c, l + 46f, 1000f, 28f, BLACK)
        write(c, play, l + 74f, 1011f, button, BLACK)
        if (t.why.isEmpty()) Kit.wrap(t.note, quiet, 400f, 3).let { all -> all.forEachIndexed { i, it -> write(c, it, 64f, 1022f - (all.lastIndex - i) * 32f, quiet, 0x99FFFFFF.toInt()) } }
        if (slides.size > 1) (if (slide == 0) "[Right] Next" else if (slide == slides.lastIndex) "[Left] Back" else "[Left][Right] The rest").let { tell(c, it, 1856f - Prompts.width(it, brief), 1022f, brief, 0xC7FFFFFF.toInt()) }
    }

    /** What it's called, along the foot of the picture that's in the middle. */
    private fun plate(c: Canvas, x: Float, seen: Float, r: Float, over: String, title: String) {
        val l = x - W / 2f
        val y = 40f
        within(c, l, y, l + W, y + H, r) { c.save(); c.translate(0f, y); foot.alpha = (255 * seen).toInt(); c.drawRect(l, 0f, l + W, H, foot); c.restore() }
        write(c, Kit.cut(over, meta, W - 112f), l + 56f, y + H - if (title.isEmpty()) 52f else 118f, meta, part(0xD9FFFFFF.toInt(), seen))
        write(c, Kit.cut(title, large, W - 112f), l + 53f, y + H - 48f, large, part(WHITE, seen))
    }

    // Moving about, and drawing.

    fun move(dir: Dir): Boolean {
        if (Kit.skin.plan == Plan.FOCUS) {
            val to = slide + when (dir) { Dir.LEFT -> -1; Dir.RIGHT -> 1; else -> 0 }
            if (to == slide || to !in slides.indices) return false
            slide = to
            along.to(slides[to].stop.toFloat())
            turn.snap(0f)
            turn.to(1f)
            invalidate()
            return true
        }
        val to = at + when (dir) { Dir.UP -> -1; Dir.DOWN -> 1; else -> 0 }
        if (to == at || to !in rests.indices) return false
        at = to
        scroll.to(rests[to])
        invalidate()
        return true
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) { visibility = INVISIBLE; drop() }; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val t = told ?: return
        val all = if (a < 1f) c.saveLayerAlpha(whole, (255 * a).toInt()) else c.save()
        when (Kit.skin.plan) { Plan.HARBOUR -> harbour(c, t); Plan.FOCUS -> focus(c, t); Plan.GALLERY -> gallery(c, t) }
        c.restoreToCount(all)
    }

    private fun drop() { told = null; behind = null; slabs = emptyList(); slides = emptyList(); landed.clear(); panes.clear(); if (Build.VERSION.SDK_INT >= 29) side?.drop() }

    private val panes = LinkedHashMap<Bitmap, Pane>()
    private fun pane(c: Canvas, b: Bitmap, l: Float, t: Float, r: Float, bottom: Float, round: Float, seen: Float) {
        if (panes.size > 24) panes.clear()
        box.set(l, t, r, bottom)
        panes.getOrPut(b) { Pane(b) }.draw(c, box, round, seen)
    }

    /** When each picture was first there to be drawn, so that it comes in gently. */
    private val landed = HashMap<String, Long>()
    private fun since(what: String): Float {
        val a = ((SystemClock.uptimeMillis() - landed.getOrPut(what) { SystemClock.uptimeMillis() }) / 160f).coerceIn(0f, 1f)
        if (a < 1f) postInvalidateOnAnimation()
        return a
    }

    /** The picture of stop [i], or of the title itself if that one has none. [large] is what's told, where they're shown as large as they come. */
    private fun photo(c: Canvas, i: Int, l: Float, t: Float, r: Float, b: Float, round: Float, seen: Float, large: Told? = null) {
        val url = told?.arts?.getOrNull(i)
        val shot = if (large != null) shot(large, i) else null
        val it = if (shot != null || url == null) null else if (url.isEmpty() || missing(url)) behind else picture(url)
        val a = if (shot == null && it == null) 0f else if (url.isNullOrEmpty()) 1f else since(url)
        if (a < 1f) fill(c, l, t, r, b, round, part(Kit.skin.tile, seen))
        if (shot != null) { box.set(l, t, r, b); shot.draw(c, box, round, a * seen) } else if (it != null) pane(c, it, l, t, r, b, round, a * seen)
    }

    private fun arrow(c: Canvas, x: Float, y: Float, size: Float, colour: Int) { solid.color = colour; c.save(); c.translate(x, y); c.scale(size / 28f, size / 28f); c.drawPath(triangle, solid); c.restore() }

    private companion object {
        const val SOFT = 0xFFD5DDE6.toInt()
        /** The first of them stands here in the first skin, under what's along the top, and there's this much room to its left. */
        const val TOP = 148f
        const val ROOM = 620f
        /** What's kept of the words begins here. */
        const val EDGE = 620f
        /** The picture that's in the middle, and how many of the smaller lines go between it and what OK does. */
        const val MID = 960f
        const val W = 1216f
        const val H = 684f
        const val MOST = 4
        const val SNOW = 0xF2FFFFFF.toInt()
        /** The wall, and the colours of what's on it. */
        const val LEFT = 640f
        const val RIGHT = 1880f
        const val WALL = 500f
        const val INK = 0xFFEEF2EE.toInt()
        const val PALE = 0xFFD3DCD6.toInt()
        const val LOW = 0xFFA3B0A8.toInt()
        const val LEAF = 0xFFC5E8CF.toInt()
    }
}
