package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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

/** Posters in rows. The highlighted one opens out into its picture, and where you can go is down the side. */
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

    override fun turn(d: Desk, was: Desk?, jump: Boolean) {
        val other = was != null && was.tab != d.tab
        if (jump || other) along.clear()
        if (jump) change.snap(1f) else if (other) { change.snap(0f); change.to(1f, ease = MOVE) }
        if (jump || other) down.snap(d.shelf.toFloat()) else down.to(d.shelf.toFloat(), ease = MOVE)
        d.row?.let { r -> along.getOrPut(r.id) { Glide(this, d.at.toFloat(), MOVES) }.to(d.at.toFloat(), ease = MOVE) }
        open.to(if (aside(d)) 1f else 0f, ease = MOVE)
        (if (d.corner) 1f else 0f).let { if (jump) nook.snap(it) else nook.to(it, ease = MOVE) }
        val spot = spot(d)
        if (jump || bar.value == 0f) bar.snap(spot) else bar.to(spot, ease = MOVE)
    }

    override fun ahead(d: Desk) {
        if (grid(d)) return d.cards.drop(line * APPS).take(4 * APPS).forEach { pictures.shot(it, Cut.WIDE) }
        for (i in d.at - 1..d.at + 4) d.cards.getOrNull(i)?.let { pictures.shot(it, cut(it)) }
        for (i in intArrayOf(d.at, d.at + 1, d.at - 1)) d.cards.getOrNull(i)?.takeIf(::opens)?.let { pictures.shot(it, Cut.WIDE) }
        d.rows.getOrNull(d.shelf + 1)?.cards?.take(7)?.forEach { pictures.shot(it, cut(it)) }
    }

    override fun dress() { super.dress(); along.clear(); bar.snap(0f) }

    private fun aside(d: Desk) = d.focus.zone == Zone.TABS || d.focus.zone == Zone.TOP

    // How large things are. A row is as tall as the tallest thing in it.
    private fun opens(card: Card) = when (card.kind) { CardKind.LINK, CardKind.INPUT, CardKind.APP, CardKind.MUSIC -> false; else -> true }
    private fun cut(card: Card) = when (card.kind) { CardKind.MUSIC -> Cut.SQUARE; CardKind.APP, CardKind.LINK, CardKind.INPUT -> Cut.WIDE; else -> Cut.TALL }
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
        else -> TOP + tall(rows[now]) + 114f + (now + 1 until i).fold(0f) { h, n -> h + 80f + tall(rows[n]) * LESS + 92f }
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
        var x = -gone
        row.cards.forEachIndexed { n, card ->
            val o = if (opens(card)) (1f - abs(n - at)).coerceIn(0f, 1f) * (1f - k) else 0f
            val w = mix(step - GAP, WIDE, o)
            // What has gone past fades as it goes behind the list.
            val left = if (x < 0f) (1f + x / 150f).coerceIn(0f, 1f) else 1f
            if (left > 0f && X + x * s < 1920f) card(c, d, card, x, w, high, o, seen * left, i == d.shelf && n == d.at)
            x += w + GAP
        }
        c.restore()
        if (k < .5f && i == d.shelf) line(c, d, y + TOP - HEAD + high * s + 44f, X + s * (d.at * step - scroll(row.cards, d.at.toFloat(), s)), s * WIDE, seen * (1f - 2f * k))
    }

    /** [o] is how far it has opened out, and [main] whether it's the highlighted one. */
    private fun card(c: Canvas, d: Desk, card: Card, x: Float, w: Float, high: Float, o: Float, seen: Float, main: Boolean) {
        val gap = if (main) air.value * o else 0f
        val at = c.save()
        c.translate(x, 0f)
        box.set(0f, 0f, w, high)
        val shut = pictures.shot(card, cut(card))
        val wide = if (o > 0f) pictures.shot(card, Cut.WIDE) else null
        val here = landed(card.id + card.scene, shut != null)
        val out = if (wide == null) 0f else ((o - .15f) / .6f).coerceIn(0f, 1f) * landed(card.id + card.scene + "wide", true)
        if (gap < 1f) {
            if (here < 1f) plain(c, card, w, high, seen * (1f - gap) * (1f - out))
            if (out < 1f) shut?.draw(c, box, R, seen * here * (1f - gap), high = .3f)
            wide?.draw(c, box, R, seen * out * (1f - gap))
        }
        val said = shut?.named == true && here > 0f
        if (opens(card)) {
            val dark = maxOf(if (said) 0f else 1f, out)
            within(c, 0f, 0f, w, high, R) { shade.alpha = (255 * seen * dark).toInt(); c.drawRect(0f, 0f, w, high, shade) }
            if (!said && o < 1f) called(c, card, high, seen * (1f - o * 2f).coerceAtLeast(0f))
            if (o > .5f) words(c, card, high, seen * (o - .5f) * 2f)
            if (gap > 0f) { val white = part(0xE0FFFFFF.toInt(), gap * seen); icon(c, "mute", 40f, 36f, 34f, white, 2f); write(c, "Muted preview", 86f, 62f, small, white) }
        }
        sign(card)?.let { disc(c, w - 50f, 50f, 26f, part(0xB30F1714.toInt(), seen)); icon(c, it, w - 65f, 35f, 30f, part(INK, seen), 2.4f) }
            ?: card.leaves?.let { val t = small.measureText(it.pill) + 36f; fill(c, w - 24f - t, 24f, w - 24f, 72f, 24f, part(0xB30F1714.toInt(), seen)); write(c, it.pill, w - 6f - t, 57f, small, part(INK, seen)) }
        if (o < .5f && opens(card) && card.progress > 0f && !main) bar(c, 24f, high - 22f, w - 24f, 6f, card.progress, part(0x4DEEF2EE, seen), part(INK, seen))
        if (main && d.focus.zone == Zone.RAIL && !opens(card)) edge(c, -6f, -6f, w + 6f, high + 6f, R + 6f, part(INK, seen), 4f)
        c.restoreToCount(at)
    }

    private fun grid(d: Desk) = d.tab == dev.sysmoon.harbour.Hub.APPS && d.rows.size == 1
    private var line = 0
    private val lines = Glide(this, 0f, 380)
    /** The apps, which are signs and not pictures, all together. */
    private fun apps(c: Canvas, d: Desk, seen: Float) {
        heading.textSize = 52f
        write(c, d.tabs[d.tab], X, HEAD + 54f, heading, part(INK, seen))
        val x = X + heading.measureText(d.tabs[d.tab]) + 32f
        if (d.focus.zone == Zone.RAIL) Pen.tell(c, if (d.told) note(d) else Kit.cut(d.card.title, soft, 700f), x, HEAD + 52f, soft, part(DIM, seen))
        line = dev.sysmoon.harbour.core.railStart(line, d.at / APPS, 3)
        lines.to(line.toFloat(), ease = MOVE)
        val gone = lines.step()
        val w = (1856f - X - (APPS - 1) * GAP) / APPS
        val high = w * 9f / 16f
        for ((i, card) in d.cards.withIndex()) {
            val y = (i / APPS - gone) * (high + GAP)
            if (y > 1080f || y < -high) continue
            c.save()
            c.translate(0f, TOP + y + (Nook.HOME.at.bottom + GAP - TOP) * nook.value)
            card(c, d, card, X + (i % APPS) * (w + GAP), w, high, 0f, seen * if (y < 0f) (1f + y / 90f).coerceAtLeast(0f) else 1f, i == d.at)
            c.restore()
        }
    }

    private fun plain(c: Canvas, card: Card, w: Float, high: Float, seen: Float) {
        fill(c, 0f, 0f, w, high, R, part(if (card.kind == CardKind.APP) card.colour else Kit.skin.tile, seen))
        if (opens(card)) return icon(c, picture(card), w / 2f - 40f, high * .4f - 40f, 80f, part(DIM, seen * .6f), 1.3f)
        if (card.kind != CardKind.APP) icon(c, picture(card), 34f, 34f, 56f, part(LEAF, seen), 1.7f)
        wrap(card.big.ifEmpty { card.title }, slim, w - 68f, 3).let { l -> l.forEachIndexed { i, s -> write(c, s, 34f, high - 36f - (l.lastIndex - i) * 44f, slim, part(INK, seen)) } }
    }

    /** One that's shut and doesn't say what it is. */
    private fun called(c: Canvas, card: Card, high: Float, seen: Float) {
        if (seen <= 0f) return
        val on = aired(card)
        val under = if (card.kind == CardKind.CHANNEL && on.title != card.title) card.title else ""
        var y = high - if (card.progress > 0f) 50f else 32f
        if (under.isNotEmpty()) { write(c, Kit.cut(under, small, SLIM - 56f), 28f, y, small, part(0xCCEEF2EE.toInt(), seen)); y -= 38f }
        wrap(on.title, slim, SLIM - 56f, 3).let { l -> l.forEachIndexed { i, s -> write(c, s, 28f, y - (l.lastIndex - i) * 43f, slim, part(INK, seen)) } }
    }

    /** What it says once it's open. The rest is under it. */
    private fun words(c: Canvas, from: Card, high: Float, seen: Float) {
        val card = aired(from)
        var y = high - 46f
        val ink = part(INK, seen)
        when (val logo = lettering(card)) {
            HOLD -> return
            is Bitmap -> {
                val s = minOf(500f / logo.width, 150f / logo.height, 1f)
                box.set(46f, y - logo.height * s, 46f + logo.width * s, y)
                art.alpha = (255 * seen).toInt()
                c.drawBitmap(logo, null, box, art)
                y = box.top - 24f
            }
            else -> wrap(card.title, name, WIDE - 160f, 2).let { l -> l.forEachIndexed { i, s -> write(c, s, 44f, y - (l.lastIndex - i) * 66f, name, ink) }; y -= l.size * 66f - 2f }
        }
        val tag = if (from.kind == CardKind.CHANNEL && card.title != from.title) card.source else card.tag
        if (tag.isEmpty()) return
        disc(c, 53f, y - 9f, 7f, part(if (from.kind == CardKind.CHANNEL) RED else LEAF, seen))
        write(c, tag, 72f, y, small, ink)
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
        /** How many apps there are side by side. */
        const val APPS = 4
        private const val R = 24f
        /** How large the rows further down are. */
        private const val LESS = .65f
        private const val LEFT = 40f
        private const val SIZE = 72f
        private const val PACE = 84f
        private const val RAIL = 136f
        private const val NAV = 380f
        private const val PUSH = 230f
        /** How far everything gives way to the room's controls. */
        const val ROOM = 556f
        private const val MOVES = 520
        private const val INK = 0xFFEEF2EE.toInt()
        private const val DIM = 0xFFA3B0A8.toInt()
        private const val LEAF = 0xFFC5E8CF.toInt()
        private const val TRACK = 0xFF33413A.toInt()
        private const val RED = 0xFFFF6F66.toInt()
        private val TOPS = mapOf(TopBar.FIND to "find", TopBar.SETTINGS to "gear", TopBar.REST to "moon", TopBar.ROOM to "lamp")
    }
}
