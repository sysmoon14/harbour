package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Focus
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.ui.Pen.bar
import dev.sysmoon.harbour.ui.Pen.blend
import dev.sysmoon.harbour.ui.Pen.disc
import dev.sysmoon.harbour.ui.Pen.edge
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.mix
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.shape
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Tall pictures in rows. The highlighted one opens out until all of it can be seen, and where you can go is down the side. */
class GalleryBoard(context: Context, pictures: Pictures) : Board(context, pictures) {
    private val place = RectF()
    override val stage: RectF get() {
        val d = desk
        val s = more(d)
        val x = X + (if (d != null && aside(d)) PUSH else 0f) + s * (d?.row?.let { d.at * STEP - scroll(it.cards, d.at.toFloat(), s) } ?: 0f)
        return place.apply { set(x, TOP, x + WIDE * s, TOP + TALL * s) }
    }
    override val stageRound get() = R
    /** A tab with only one row of pictures has the room for larger ones. */
    private fun more(d: Desk?) = if (d != null && d.rows.size <= 1 && d.cards.any(::opens)) MORE else 1f

    private val heading = Kit.text(Kit.display, 52f, Kit.TEXT, -.8f)
    private val clock = Kit.text(Kit.body, 36f, Kit.TEXT).apply { textAlign = Paint.Align.RIGHT }
    private val name = Kit.text(Kit.display, 60f, Kit.TEXT, -1f)
    private val slim = Kit.text(Kit.display, 38f, Kit.TEXT, -.4f)
    private val bold = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val soft = Kit.text(Kit.body, 32f, Kit.TEXT)
    private val small = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val label = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val shade = fall(0f, TALL, 0f to 0, .5f to 0, .76f to 0x66040C0A, 1f to 0xD6040C0A.toInt())

    /** Down the rows, and how far each has gone along. */
    private val down = Glide(this, 0f, MOVES)
    private val along = HashMap<String, Glide>()
    /** The list down the side has its names out. */
    private val open = Glide(this, 0f, 280)
    /** From one tab to another. */
    private val change = Glide(this, 1f, 420)
    private val bar = Glide(this, 0f, 260)
    /** A channel in the corner has some of the room there was for the rest. */
    private val nook = Glide(this, 0f, 380)
    /** When there was last a new lot of cards, whose names are then still on their way. */
    private var began = 0L

    override fun turn(d: Desk, was: Desk?, jump: Boolean) {
        val other = was != null && was.tab != d.tab
        if (jump || other) began = SystemClock.uptimeMillis()
        if (jump || other) { along.clear(); ready.clear() }
        if (jump) change.snap(1f) else if (other) { change.snap(0f); change.to(1f, ease = MOVE) }
        if (jump || other) down.snap(d.shelf.toFloat()) else down.to(d.shelf.toFloat(), ease = MOVE)
        // Each of them is where it will be when the highlight comes to it, so that none has to jump there.
        d.rows.forEachIndexed { i, r -> (if (i == d.shelf) d.at else d.places.getOrElse(i) { 0 }).toFloat().let { at -> along.getOrPut(r.id) { Glide(this, at, MOVES) }.to(at, ease = MOVE) } }
        open.to(if (aside(d)) 1f else 0f, ease = MOVE)
        (if (d.corner) 1f else 0f).let { if (jump) nook.snap(it) else nook.to(it, ease = MOVE) }
        val spot = spot(d)
        if (jump || bar.value == 0f) bar.snap(spot) else bar.to(spot, ease = MOVE)
    }

    override fun ahead(d: Desk) {
        if (grid(d)) return d.rows.forEach { r -> r.cards.take(MOST).forEach { pictures.shot(it, Cut.SMALL) } }
        fun whole(card: Card?) { if (card != null && opens(card)) pictures.soon(card, Cut.WIDE) }
        fun shut(shelf: Int, from: Int, vararg by: Int) { val l = d.rows.getOrNull(shelf)?.cards ?: return; for (i in by) l.getOrNull(from + i)?.let { pictures.soon(it, cut(it)) } }
        // If nothing else is being fetched, whatever is asked for first has somebody on it at once.
        whole(d.cards.getOrNull(d.at))
        shut(d.shelf - 1, d.places.getOrElse(d.shelf - 1) { 0 }, 6, 5, 4, 3, 2, 1, 0)
        whole(d.beyond(-1))
        // One down from here, this is the row that comes in at the foot.
        shut(d.shelf + 2, d.places.getOrElse(d.shelf + 2) { 0 }, 6, 5, 4, 3, 2, 1, 0)
        shut(d.shelf + 1, d.places.getOrElse(d.shelf + 1) { 0 }, 6, 5, 4, 3, 2, 1, 0)
        whole(d.beyond(1))
        for (i in intArrayOf(-1, 1)) whole(d.cards.getOrNull(d.at + i))
        shut(d.shelf, d.at, 6, 5, 4, 3, 2, -1, 1, 0)
        whole(d.cards.getOrNull(d.at))
    }

    override fun dress() { super.dress(); along.clear(); ready.clear(); bar.snap(0f) }

    private fun aside(d: Desk) = d.focus.zone == Zone.TABS || d.focus.zone == Zone.TOP

    // How large things are. A row is as tall as the tallest thing in it.
    private fun opens(card: Card) = when (card.kind) { CardKind.LINK, CardKind.INPUT, CardKind.APP, CardKind.MUSIC -> false; else -> true }
    private fun cut(card: Card) = when (card.kind) { CardKind.MUSIC -> Cut.SQUARE; CardKind.APP, CardKind.LINK, CardKind.INPUT -> Cut.SMALL; else -> Cut.TALL }
    private fun tall(row: Row?) = when {
        row == null || row.cards.any(::opens) -> TALL
        row.cards.any { it.kind == CardKind.MUSIC } -> SLIM
        else -> LOW
    }
    private fun wide(card: Card, row: Float) = if (row == LOW) LOW * 16f / 9f else SLIM
    private fun pitch(cards: List<Card>) = if (tall(Row("", "", cards)) == LOW) LOW * 16f / 9f + GAP else STEP
    /** How far a row has gone along with [at] of its cards behind it: the highlight stays at the left until there's no more to come. */
    private fun scroll(cards: List<Card>, at: Float, s: Float = 1f): Float {
        val step = pitch(cards)
        val all = cards.size * step - GAP + if (cards.any(::opens)) WIDE - SLIM else 0f
        return minOf(at * step, maxOf(0f, all - (mix(1856f, Nook.HOME.at.left - 32f, nook.value) - X) / s))
    }

    override fun board(c: Canvas, d: Desk) {
        val o = open.step()
        nook.step()
        val room = bare.step()
        val push = PUSH * o + ROOM * room
        c.save()
        // The channel itself is behind this, where its picture was.
        if (air.step() > 0f) { val s = more(d); val x = X + push + s * (d.at * STEP - scroll(d.cards, d.at.toFloat(), s)); c.clipOutPath(shape(x, TOP, x + WIDE * s, TOP + TALL * s, R * s)) }
        c.drawColor(Kit.skin.page)
        c.restore()
        val t = change.step()
        c.save()
        c.clipRect(RAIL + (NAV - RAIL) * o, 0f, 1920f, 1080f)
        c.translate(push, 26f * (1f - t))
        if (grid(d)) apps(c, d, t) else rows(c, d, t)
        c.restore()
        if (o > 0f || room > 0f) c.drawColor(part(Kit.skin.page, .55f * o + .72f * room))
        side(c, d, o)
        head(c, d)
    }

    /** The time, and what's on in another room or on its way to this one. */
    private fun head(c: Canvas, d: Desk) {
        var r = 1856f
        if (d.corner) r = Nook.HOME.at.left - 32f
        write(c, time, r, 96f, clock, INK)
        r -= clock.measureText(time) + 36f
        val music = tune(d)
        if (music != null && !d.corner) song(c, d, music, r - 320f, r, 84f, 20f, Kit.skin.tile, INK, INK, Kit.skin.page, before = true)
        else d.weather?.let {
            r -= small.measureText(it.words)
            write(c, it.words, r, 93f, small, DIM)
            icon(c, it.icon, r - 42f, 68f, 32f, DIM)
        }
    }

    private fun rows(c: Canvas, d: Desk, seen: Float) {
        val rows = d.rows.ifEmpty { listOf(Row("none", "", listOf(d.card))) }
        val at = down.step().coerceIn(0f, rows.lastIndex.toFloat())
        val a = floor(at).toInt()
        val b = ceil(at).toInt()
        val f = at - a
        for (i in rows.indices) {
            val y = mix(top(rows, i, a), top(rows, i, b), f)
            if (y > 1080f || y < -900f) continue
            // How far it is from being the one that matters.
            val k = abs(i - at).coerceAtMost(1f)
            row(c, d, rows[i], i, y, k, seen * (1f - .2f * k) * if (i < at) 1f - k else 1f)
        }
    }

    /** Where a row starts, with [now] the one that matters. */
    private fun top(rows: List<Row>, i: Int, now: Int): Float = when {
        i == now -> HEAD
        i < now -> HEAD - 200f - (i until now).fold(0f) { h, n -> h + tall(rows[n]) }
        else -> TOP + tall(rows[now]) + 122f + (now + 1 until i).fold(0f) { h, n -> h + 80f + tall(rows[n]) * LESS + 92f }
    }

    private fun row(c: Canvas, d: Desk, row: Row, i: Int, y: Float, k: Float, seen: Float) {
        if (seen <= 0f) return
        val called = row.title.ifEmpty { d.tabs[d.tab] }
        heading.textSize = mix(52f, 36f, k)
        write(c, called, X, y + mix(54f, 36f, k), heading, part(blend(INK, DIM, k), seen))
        val s = mix(more(d), LESS, k)
        val high = tall(row)
        val at = along[row.id]?.step() ?: 0f
        val step = pitch(row.cards)
        val gone = scroll(row.cards, at, s)
        c.save()
        c.translate(X, y + mix(TOP - HEAD, 80f, k))
        c.scale(s, s)
        // The highlighted one is last, as its light falls on those either side.
        for (main in listOf(false, true)) {
            var x = -gone
            row.cards.forEachIndexed { n, card ->
                val o = if (opens(card)) opened(row, card, (1f - abs(n - at)).coerceIn(0f, 1f) * (1f - k)) else 0f
                val w = mix(step - GAP, WIDE, o)
                // What has gone past fades as it goes behind the list.
                val left = if (x < 0f) (1f + x / 150f).coerceIn(0f, 1f) else 1f
                if ((i == d.shelf && n == d.at) == main && left > 0f && X + x * s < 1920f) card(c, d, card, x, w, high, o, seen * left, main)
                x += w + GAP
            }
        }
        c.restore()
        if (k < .5f && i == d.shelf) line(c, d, y + TOP - HEAD + high * s + 58f, X + s * (d.at * step - scroll(row.cards, d.at.toFloat(), s)), s * WIDE, seen * (1f - 2f * k))
    }

    /** Those that are opening out, or would be but for their pictures. */
    private val ready = HashMap<String, Glide>()
    /**
     * How far one has opened out, when it's [o] of the way to being the highlighted one. It stays shut until all of its picture is here, or there
     * would be a slice of it in the middle of an empty box. That's nearly always here first, and then it opens as the highlight comes.
     */
    private fun opened(row: Row, card: Card, o: Float): Float {
        val key = "${row.id} ${card.id}"
        if (o <= 0f) { ready.remove(key); return 0f }
        val here = pictures.shot(card, Cut.WIDE) != null || air.value > 0f || pictures.lacks(card, Cut.WIDE) && pictures.shot(card, cut(card)) == null
        val far = ready.getOrPut(key) { Glide(this, if (here) 1f else 0f, OPENS) }
        if (here) far.to(1f, ease = MOVE)
        return o * far.step()
    }

    /** [o] is how far it has opened out, and [main] whether it's the highlighted one. */
    private fun card(c: Canvas, d: Desk, card: Card, x: Float, w: Float, high: Float, o: Float, seen: Float, main: Boolean) {
        val gap = if (main) air.value * o else 0f
        val at = c.save()
        c.translate(x, 0f)
        box.set(0f, 0f, w, high)
        val shut = pictures.shot(card, cut(card))
        // It's the same picture, with all of it there.
        val wide = if (o > 0f) pictures.shot(card, Cut.WIDE) else null
        val here = landed(card.id + card.scene, wide != null || shut != null && o <= 0f)
        if (gap < 1f) {
            if (here < 1f || o > 0f && wide == null) plain(c, card, w, high, seen * (1f - gap), blank = here > 0f)
            if (!opens(card)) shut?.draw(c, box, R, seen * here * (1f - gap))
            // The next programme's picture can still be on its way, with the box open for the last one's. A slice of it is no good there.
            else (wide ?: shut.takeIf { o <= 0f })?.open(c, box, R, seen * here * (1f - gap))
        }
        val said = shut?.named == true && here > 0f
        if (opens(card)) {
            val dark = maxOf(if (said) 0f else 1f, o)
            within(c, 0f, 0f, w, high, R) { shade.alpha = (255 * seen * dark).toInt(); c.drawRect(0f, 0f, w, high, shade) }
            words(c, card, high, o, seen, said)
            if (gap > 0f) { val white = part(0xE0FFFFFF.toInt(), gap * seen); icon(c, "mute", 40f, 36f, 34f, white, 2f); write(c, "Muted preview", 86f, 62f, small, white) }
        }
        sign(card)?.let { disc(c, w - 50f, 50f, 26f, part(0xB30F1714.toInt(), seen)); icon(c, it, w - 65f, 35f, 30f, part(INK, seen), 2.4f) }
            ?: card.leaves?.let { val t = small.measureText(it.pill) + 36f; fill(c, w - 24f - t, 24f, w - 24f, 72f, 24f, part(0xB30F1714.toInt(), seen)); write(c, it.pill, w - 6f - t, 57f, small, part(INK, seen)) }
        if (o < .5f && opens(card) && card.progress > 0f) (seen * (1f - o * 2f)).let { bar(c, 24f, high - 22f, w - 24f, 6f, card.progress, part(0x4DEEF2EE, it), part(INK, it)) }
        if (main && d.focus.zone == Zone.RAIL) ring(c, w, high, seen)
        c.restoreToCount(at)
    }

    /** Round whatever has the highlight, clear of its picture, with a little light coming off it. */
    private fun ring(c: Canvas, w: Float, high: Float, seen: Float) {
        // Each part of it reaches a little further than the last, so it fades with nothing to show where one stops.
        for (n in 1..HALO) { val off = 10f + n * 1.4f; edge(c, -off, -off, w + off, high + off, R + off, part(LEAF, seen * .034f), n * 2.8f) }
        edge(c, -8f, -8f, w + 8f, high + 8f, R + 8f, part(INK, seen), 5f)
    }

    private fun grid(d: Desk) = d.tab == Hub.APPS && d.rows.isNotEmpty()
    /** How far down it has gone. */
    private var gone = 0f
    private val lines = Glide(this, 0f, 380)
    /** The apps, which are signs and not pictures, all together. */
    private fun apps(c: Canvas, d: Desk, seen: Float) {
        heading.textSize = 52f
        write(c, d.tabs[d.tab], X, HEAD + 54f, heading, part(INK, seen))
        val x = X + heading.measureText(d.tabs[d.tab]) + 32f
        if (d.focus.zone == Zone.RAIL) Pen.tell(c, if (d.told) note(d) else Kit.cut(d.card.title, soft, 700f), x, HEAD + 52f, soft, part(DIM, seen))
        val w = (1856f - X - (APPS - 1) * GAP) / APPS
        val high = w * 9f / 16f
        val all = Lines(d.rows, APPS, high, GAP, NAMED)
        val from = TOP + (Nook.HOME.at.bottom + GAP - TOP) * nook.value
        gone = all.down(gone, d.shelf, d.at, 1040f - from)
        lines.to(gone, ease = MOVE)
        val down = lines.step()
        for (main in listOf(false, true)) for ((r, row) in d.rows.withIndex()) {
            if (r > 0 && !main) (from + all.y(r, 0) - down).let { heading.textSize = 36f; write(c, row.title, X, it - 26f, heading, part(DIM, seen * if (it < TOP + 60f) 0f else 1f)) }
            for ((i, card) in row.cards.withIndex()) {
                val y = all.y(r, i) - down
                if ((r == d.shelf && i == d.at) != main || from + y > 1080f || y < -high) continue
                c.save()
                c.translate(0f, from + y)
                card(c, d, card, X + (i % APPS) * (w + GAP), w, high, 0f, seen * if (y < 0f) (1f + y / 90f).coerceAtLeast(0f) else 1f, main)
                c.restore()
            }
        }
    }

    /** What's there without a picture, or [blank] for only what's behind one. */
    private fun plain(c: Canvas, card: Card, w: Float, high: Float, seen: Float, blank: Boolean = false) {
        fill(c, 0f, 0f, w, high, R, part(if (card.kind == CardKind.APP) card.colour else Kit.skin.tile, seen))
        if (blank) return
        if (opens(card)) return icon(c, picture(card), w / 2f - 40f, high * .4f - 40f, 80f, part(DIM, seen * .6f), 1.3f)
        if (card.kind != CardKind.APP) icon(c, picture(card), 34f, 34f, 56f, part(LEAF, seen), 1.7f)
        wrap(card.big.ifEmpty { card.title }, slim, w - 68f, 3).let { l -> l.forEachIndexed { i, s -> write(c, s, 34f, high - 36f - (l.lastIndex - i) * 44f, slim, part(INK, seen)) } }
    }

    /**
     * What it's called, at the foot of its picture. A name in its own lettering grows as the picture opens out, [o] of the way there, and one that's
     * written out gives way to a larger one. A picture that has [said] it needn't be told again until there's more of it.
     */
    private fun words(c: Canvas, from: Card, high: Float, o: Float, all: Float, said: Boolean) {
        val card = aired(from)
        val seen = all * if (said) o else 1f
        if (seen <= 0f) return
        val other = from.kind == CardKind.CHANNEL && card.title != from.title
        val logo = pictures.lettering(card)
        val y: Float
        if (logo != null) {
            val here = seen * landed("$NAME ${card.id}", true)
            val s = mix(minOf((SLIM - 72f) / logo.width, 116f / logo.height, 1f), minOf(500f / logo.width, 150f / logo.height, 1f), o)
            val l = mix(36f, 46f, o)
            val foot = high - mix(if (card.progress > 0f) 58f else 40f, 46f, o)
            box.set(l, foot - logo.height * s, l + logo.width * s, foot)
            art.alpha = (255 * here).toInt()
            c.drawBitmap(logo, null, box, art)
            y = box.top - 24f
        } else {
            // It's nearly here, and writing the name first would only flash.
            val wait = 1200 - (SystemClock.uptimeMillis() - began)
            if ((card.kind == CardKind.TITLE || card.kind == CardKind.GAME) && pictures.coming(card) && wait > 0) { landed("$NAME ${card.id}", false); postInvalidateDelayed(wait); return }
            if (o < .5f) {
                val part = seen * (1f - o * 2f)
                var foot = high - if (card.progress > 0f) 50f else 32f
                if (other) { write(c, Kit.cut(from.title, small, SLIM - 56f), 28f, foot, small, part(0xCCEEF2EE.toInt(), part)); foot -= 38f }
                wrap(card.title, slim, SLIM - 56f, 3).let { l -> l.forEachIndexed { i, s -> write(c, s, 28f, foot - (l.lastIndex - i) * 43f, slim, part(INK, part)) } }
                return
            }
            val part = part(INK, seen * (o - .5f) * 2f)
            y = wrap(card.title, name, WIDE - 160f, 2).let { l -> l.forEachIndexed { i, s -> write(c, s, 44f, high - 46f - (l.lastIndex - i) * 66f, name, part) }; high - 44f - l.size * 66f }
        }
        val tag = if (other) card.source else card.tag
        val part = seen * ((o - .5f) * 2f).coerceIn(0f, 1f)
        if (tag.isEmpty() || part <= 0f) return
        disc(c, 53f, y - 9f, 7f, part(if (from.kind == CardKind.CHANNEL) RED else LEAF, part))
        write(c, tag, 72f, y, small, part(INK, part))
    }

    /** What there is to know about the highlighted one, under it. */
    private fun line(c: Canvas, d: Desk, y: Float, from: Float, wide: Float, seen: Float) {
        val card = aired(d.card)
        val (about, left) = said(card)
        val plain = !opens(d.card)
        val a = if (plain) card.title else about.substringBefore(DOT)
        val b = if (plain) about else about.substringAfter(DOT, "")
        var end = minOf(from + wide, 1856f)
        val note = note(d)
        if (left.isNotEmpty()) { write(c, left, end - soft.measureText(left), y, soft, part(INK, seen)); end -= soft.measureText(left) + 28f }
        if (card.progress >= 0f) { bar(c, end - 200f, y - 14f, end, 6f, card.progress, part(TRACK, seen), part(LEAF, seen)); end -= 232f }
        if (from + wide > 1700f || note.isEmpty() || plain) Unit else Prompts.cut(note, small, 1856f - from - wide - 28f).let { Pen.tell(c, it, from + wide + 28f, y, small, part(DIM, seen)) }
        var x = maxOf(from, X)
        if (plain) end = 1856f
        val first = Kit.cut(a, bold, end - x)
        write(c, first, x, y, bold, part(INK, seen))
        x += bold.measureText(first) + 26f
        if (b.isNotEmpty() && end - x > 120f) { val s = Kit.cut(b, soft, end - x - badges(card.quality)); write(c, s, x, y, soft, part(DIM, seen)); x += soft.measureText(s) + 24f }
        if (x + badges(card.quality) < end) x = badges(c, card.quality, x, y - 2f, part(INK, seen))
        if (plain && note.isNotEmpty()) Pen.tell(c, Prompts.cut(note, small, end - x), x, y, small, part(DIM, seen))
    }

    /** Where in the list each is. */
    private fun places(d: Desk): List<Pair<Focus, Float>> {
        val head = listOf(Focus(Zone.TOP, TopBar.WHO), Focus(Zone.TOP, TopBar.FIND))
        val mid = d.tabs.indices.filter { it !in d.gone }.map { Focus(Zone.TABS, it) }
        val foot = listOfNotNull(Focus(Zone.TOP, TopBar.ROOM).takeIf { d.room != null }, Focus(Zone.TOP, TopBar.SETTINGS).takeIf { !d.kept }, Focus(Zone.TOP, TopBar.REST))
        val top = 48f
        val low = 1032f - foot.size * PACE + (PACE - SIZE)
        val m = (top + 2 * PACE + low - mid.size * PACE) / 2f
        return head.mapIndexed { i, f -> f to top + i * PACE } + mid.mapIndexed { i, f -> f to m + i * PACE } + foot.mapIndexed { i, f -> f to low + i * PACE }
    }
    private fun now(d: Desk) = when (d.focus.zone) { Zone.TOP -> d.focus; Zone.ROOM -> Focus(Zone.TOP, TopBar.ROOM); else -> Focus(Zone.TABS, d.tab) }
    private fun spot(d: Desk) = places(d).let { all -> (all.firstOrNull { it.first == now(d) } ?: all.first()).second }

    private fun side(c: Canvas, d: Desk, o: Float) {
        if (o > 0f) fill(c, 0f, 0f, mix(RAIL, NAV, o), 1080f, 0f, part(0xFF121C18.toInt(), o))
        val at = bar.step()
        val on = now(d)
        val w = mix(SIZE, 300f, o)
        fill(c, LEFT, at, LEFT + w, at + SIZE, 22f, INK)
        for ((f, y) in places(d)) {
            // It changes colour as the plate goes past.
            val lit = (1f - abs(at - y) / SIZE).coerceIn(0f, 1f)
            val ink = blend(if (f.zone == Zone.TABS && f.index == d.tab) INK else DIM, Kit.skin.page, lit)
            if (f.zone == Zone.TABS && f.index == d.tab && f != on) fill(c, LEFT, y, LEFT + w, y + SIZE, 22f, Kit.skin.tile)
            val x = LEFT + SIZE / 2f
            if (f == Focus(Zone.TOP, TopBar.WHO)) face(c, d, x, y + SIZE / 2f, if (d.who == null) 30f else 24f, ink)
            else icon(c, if (f.zone == Zone.TABS) SIGNS[f.index] else TOPS.getValue(f.index), x - 16f, y + SIZE / 2f - 16f, 32f, ink)
            if (f == Focus(Zone.TOP, TopBar.SETTINGS) && d.news) disc(c, x + 16f, y + 20f, 7f, RED)
            if (o > 0f) write(c, Kit.cut(called(d, f), label, 208f), LEFT + 80f, y + SIZE / 2f + 10f, label, part(ink, o))
        }
    }
    private fun called(d: Desk, f: Focus) = if (f.zone == Zone.TABS) d.tabs[f.index] else when (f.index) {
        TopBar.WHO -> d.who?.name ?: "Set up"; TopBar.FIND -> "Search"; TopBar.SETTINGS -> "Settings"; TopBar.REST -> "Screensaver"; else -> d.room.orEmpty().ifEmpty { "Home" } }

    companion object {
        private const val NAME = "name"
        private const val X = 176f
        private const val HEAD = 48f
        private const val TOP = 152f
        private const val SLIM = 400f
        private const val WIDE = 1066f
        private const val TALL = 600f
        /** Apps, which say what they are across and not down. */
        private const val LOW = 288f
        private const val GAP = 28f
        private const val STEP = SLIM + GAP
        private const val MORE = 1.22f
        /** How many apps there are side by side, and how many of a row's have their pictures ready. */
        const val APPS = 4
        private const val MOST = 32
        /** What the name of another row of them has above it. */
        private const val NAMED = 62f
        private const val R = 24f
        /** How many parts there are to the light off the ring. */
        private const val HALO = 11
        /** How large the rows further down are. */
        private const val LESS = .65f
        private const val LEFT = 40f
        private const val SIZE = 72f
        private const val PACE = 84f
        private const val RAIL = 122f
        private const val NAV = 380f
        private const val PUSH = 230f
        /** How far everything gives way to the room's controls. */
        const val ROOM = 556f
        private const val MOVES = 520
        /** For one whose picture came after the highlight did. */
        private const val OPENS = 380
        private const val INK = 0xFFEEF2EE.toInt()
        private const val DIM = 0xFFA3B0A8.toInt()
        private const val LEAF = 0xFFC5E8CF.toInt()
        private const val TRACK = 0xFF33413A.toInt()
        private const val RED = 0xFFFF6F66.toInt()
        private val TOPS = mapOf(TopBar.FIND to "find", TopBar.SETTINGS to "gear", TopBar.REST to "moon", TopBar.ROOM to "lamp")
    }
}
