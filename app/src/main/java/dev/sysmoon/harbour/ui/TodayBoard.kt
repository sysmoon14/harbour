package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.ui.Pen.WHITE
import dev.sysmoon.harbour.ui.Pen.bar
import dev.sysmoon.harbour.ui.Pen.disc
import dev.sysmoon.harbour.ui.Pen.edge
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.mix
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.shape
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write

/** Everything at once: what to carry on with, what's on now and how the room is, each on a tile of its own. */
class TodayBoard(context: Context, pictures: Pictures) : Board(context, pictures) {
    /** The shape of a channel and not of the tile, which is only as much of it as can be seen. */
    override val stage = RectF(L, HIGH_MID - (MID_X - L) * 9f / 32f, MID_X, HIGH_MID + (MID_X - L) * 9f / 32f)
    override val stageRound get() = 0f

    private val large = Kit.text(Kit.display, 54f, Kit.TEXT, -1.2f)
    private val name = Kit.text(Kit.display, 60f, Kit.TEXT, -1.4f)
    private val title = Kit.text(Kit.display, 40f, Kit.TEXT, -.6f)
    private val head = Kit.text(Kit.strong, 30f, Kit.TEXT, -.3f)
    private val bold = Kit.text(Kit.strong, 27f, Kit.TEXT)
    private val soft = Kit.text(Kit.body, 28f, Kit.TEXT)
    private val small = Kit.text(Kit.body, 24f, Kit.TEXT)
    private val shade = Paint(Paint.DITHER_FLAG).apply {
        shader = LinearGradient(0f, 90f, (MID_X - L) * .62f, 0f, intArrayOf(0xD9040E14.toInt(), 0x8C040E14.toInt(), 0x00040E14), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
    }
    private val foot = fall(0f, HIGH - T, .55f to 0, 1f to 0x8C040E14.toInt())
    private val under = fall(0f, 150f, .35f to 0, 1f to 0xB3040E14.toInt())

    // Its colours, which are others at night.
    private var ink = 0
    private var dim = 0
    private var page = 0
    private var tile = 0
    private var well = 0
    private fun tones() { ink = Kit.tone(Kit.TEXT); dim = Kit.tone(Kit.MUTED); page = Kit.skin.page; tile = Kit.skin.tile; well = Kit.skin.well }

    /** One picture giving way to the next. */
    private val turn = Glide(this, 1f, 340, fades = true)
    private var was: Desk? = null
    /** What's in the row along the bottom, and how far along it. */
    private val change = Glide(this, 1f, 300, fades = true)
    private var old: Desk? = null
    private var oldFrom = 0f
    private val from = Glide(this, 0f, 300)
    private var first = 0
    /** The ring goes to whatever has the highlight. */
    private val ring = Glide(this, 1f, 240)
    private var here = floatArrayOf(0f, 0f, 0f, 0f, 0f)
    private var there = here

    override fun turn(d: Desk, was: Desk?, jump: Boolean) {
        val moved = was != null && was.card.id != d.card.id
        if (jump) { turn.snap(1f); this.was = null } else if (moved) { this.was = was; turn.snap(0f); turn.to(1f) }
        val same = was != null && was.tab == d.tab && strip(was).first?.id == strip(d).first?.id
        val cards = strip(d).second
        val at = cards.indexOfFirst { it.id == d.card.id }
        val shown = if (whole(d)) 6 else 3
        if (!same) first = 0
        if (at >= 0) first = railStart(first, at, shown)
        first = first.coerceIn(0, maxOf(0, cards.size - shown))
        if (jump) { change.snap(1f); old = null; from.snap(first.toFloat()) }
        else if (!same) { old = was; oldFrom = from.value; from.snap(first.toFloat()); change.snap(0f); change.to(1f) }
        else from.to(first.toFloat(), ease = MOVE)
        val next = place(d)
        if (!next.contentEquals(there)) { here = if (jump) next else now(); there = next; if (jump) ring.snap(1f) else { ring.snap(0f); ring.to(1f, ease = MOVE) } }
    }

    override fun ahead(d: Desk) {
        val all = d.cards
        for (i in intArrayOf(d.at, d.at + 1, d.at - 1)) all.getOrNull(i)?.let { pictures.shot(it, Cut.WIDE) }
        strip(d).second.drop(first).take(8).forEach { pictures.shot(it, small(it)) }
    }

    override fun dress() { super.dress(); tones(); was = null; old = null; first = 0 }

    private fun small(card: Card) = if (card.kind == CardKind.MUSIC) Cut.SQUARE else Cut.SMALL
    /** The room and what's on now are only on the first tab. The rest have the whole width for their cards. */
    private fun whole(d: Desk) = d.tab != 0 || d.room == null
    /** The row along the bottom: the rest of the first one, or whichever the highlight has gone down to. */
    private fun strip(d: Desk): Pair<Row?, List<Card>> {
        val r = d.rows.getOrNull(d.shelf)
        if (d.shelf > 0 || r == null) return r to r?.cards.orEmpty()
        if (r.cards.size < 2 && d.rows.size > 1) return d.rows[1] to d.rows[1].cards
        return r to r.cards.filterIndexed { i, _ -> i != d.first }
    }

    override fun board(c: Canvas, d: Desk) {
        val gone = bare.step()
        if (gone >= 1f) return c.drawColor(page)
        val gap = air.step()
        c.save()
        if (gap > 0f) c.clipOutPath(shape(L, T, MID_X, HIGH, R))
        c.drawColor(page)
        c.restore()
        val all = if (gone > 0f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * (1f - gone)).toInt()) else c.save()
        header(c, d)
        hero(c, d, gap)
        val side = beside(d)
        side.first?.let { tune(c, d, it) }
        if (d.tab == 0 && d.channels.isNotEmpty()) now(c, d, side.second) else about(c, d, side.second)
        strip(c, d)
        if (!whole(d)) room(c, d)
        tabs(c, d)
        around(c)
        c.restoreToCount(all)
    }

    private fun plate(c: Canvas, l: Float, t: Float, r: Float, b: Float) = fill(c, l, t, r, b, R, tile)

    // Where the highlight is.

    private fun now(): FloatArray { val t = ring.value; return FloatArray(5) { mix(here[it], there[it], t) } }
    private fun around(c: Canvas) {
        ring.step()
        val (l, t, r, b, round) = now()
        if (r <= l) return
        edge(c, l - 2.5f, t - 2.5f, r + 2.5f, b + 2.5f, round + 2.5f, page, 5f)
        edge(c, l - 7.5f, t - 7.5f, r + 7.5f, b + 7.5f, round + 7.5f, ink, 5f)
    }

    private fun place(d: Desk): FloatArray = when (d.focus.zone) {
        Zone.TOP -> buttons(d).let { all -> all.indexOf(d.focus.index).coerceAtLeast(0).let { button(all.size, it) } }.let { floatArrayOf(it, 38f, it + 68f, 106f, 34f) }
        Zone.TABS -> tab(d, d.tab)
        Zone.NOW -> beside(d).second.let { t -> if (d.focus.index < d.channels.size) (t + 80f + d.focus.index * LINE).let { floatArrayOf(SIDE + 22f, it, RIGHT - 22f, it + 104f, 26f) } else floatArrayOf(SIDE + 28f, HIGH - 84f, RIGHT - 28f, HIGH - 24f, 30f) }
        Zone.DEN -> floatArrayOf(DEN, LOW, RIGHT, FOOT, R)
        Zone.CORNER -> if (d.corner) FloatArray(5) else floatArrayOf(SIDE, T, RIGHT, T + TUNE, R)
        Zone.RAIL -> if (d.hero || d.rows.isEmpty()) floatArrayOf(L, T, MID_X, HIGH, R) else strip(d).second.indexOfFirst { it.id == d.card.id }.coerceAtLeast(0).let { L + PAD + (it - first) * (THUMB + GAP) }.let { floatArrayOf(it, LOW + 66f, it + THUMB, LOW + 66f + 150f, 24f) }
        Zone.ROOM -> there
    }

    private fun header(c: Canvas, d: Desk) {
        val main = if (d.tab == 0) time else d.tabs[d.tab]
        write(c, main, L, 92f, large, ink)
        var x = L + large.measureText(main) + 28f
        val says = if (d.tab == 0) day else time
        write(c, says, x, 90f, soft, dim)
        x += soft.measureText(says) + 34f
        d.weather?.let { icon(c, it.icon, x, 64f, 32f, dim); write(c, it.words, x + 44f, 90f, soft, dim) }
        val all = buttons(d)
        all.forEachIndexed { i, b ->
            val l = button(all.size, i)
            disc(c, l + 34f, 72f, 34f, tile)
            if (b == TopBar.WHO) face(c, d, l + 34f, 72f, if (d.who == null) 32f else 30f, ink)
            else icon(c, when (b) { TopBar.FIND -> "find"; TopBar.SETTINGS -> "gear"; TopBar.REST -> "moon"; else -> "lamp" }, l + 18f, 56f, 32f, ink)
            if (b == TopBar.SETTINGS && d.news) disc(c, l + 56f, 48f, 8f, RED)
        }
        if (d.focus.zone != Zone.TOP) return
        val s = when (d.focus.index) { TopBar.WHO -> d.who?.name ?: "Set up"; TopBar.FIND -> "Search"; TopBar.SETTINGS -> "Settings"; TopBar.REST -> "Screensaver"; else -> d.room.orEmpty().ifEmpty { "Home" } }
        write(c, s, button(all.size, 0) - 28f - soft.measureText(s), 82f, soft, ink)
    }
    private fun buttons(d: Desk) = listOfNotNull(TopBar.WHO, TopBar.FIND, TopBar.SETTINGS.takeIf { !d.kept }, TopBar.REST, TopBar.ROOM.takeIf { d.room != null })
    private fun button(of: Int, i: Int) = RIGHT - (of - i) * 84f + 16f

    private fun hero(c: Canvas, d: Desk, gap: Float) {
        val t = turn.step()
        if (t >= 1f) was = null
        val w = MID_X - L
        val h = HIGH - T
        c.save()
        c.translate(L, T)
        box.set(0f, 0f, w, h)
        val next = pictures.shot(d.card, Cut.WIDE)
        val here = landed(d.card.id + d.card.scene, next != null)
        // The one before stays until there's another to go over it.
        val before = was?.card?.let { pictures.shot(it, Cut.WIDE) }
        // A record's cover is in the middle of its picture, where anything else worth seeing is nearer the top.
        fun high(card: Card?) = if (card?.kind == CardKind.MUSIC) .5f else .32f
        if (gap < 1f) {
            if (here < 1f || t < 1f) plain(c, d.card, w, h, 1f - gap)
            before?.draw(c, box, R, (1f - gap), high = high(was?.card))
            next?.draw(c, box, R, here * (if (before == null) 1f else t) * (1f - gap), near = mix(1.05f, 1f, t), high = high(d.card))
        }
        // What stands for a picture says everything already.
        val sign = next?.named == true && (d.card.kind == CardKind.APP || d.card.kind == CardKind.CHANNEL)
        within(c, 0f, 0f, w, h, R) { c.drawRect(0f, 0f, w, h, shade); c.drawRect(0f, 0f, w, h, foot) }
        if (gap > 0f) { val white = part(0xE0FFFFFF.toInt(), gap); icon(c, "mute", 48f, 38f, 34f, white, 2f); write(c, "Muted preview", 94f, 64f, small, white) }
        words(c, d, if (before == null) 1f else t, sign)
        c.restore()
    }

    private fun plain(c: Canvas, card: Card, w: Float, h: Float, seen: Float) {
        fill(c, 0f, 0f, w, h, R, part(if (card.kind == CardKind.APP) card.colour else 0xFF22303A.toInt(), seen))
        icon(c, picture(card), w - 330f, h / 2f - 110f, 220f, part(0x4DFFFFFF, seen), 1f)
    }

    private fun words(c: Canvas, d: Desk, seen: Float, sign: Boolean) {
        val card = aired(d.card)
        val white = part(WHITE, seen)
        val some = part(0xDBFFFFFF.toInt(), seen)
        var y = HIGH - T - 50f
        val (about, left) = said(card)
        if (card.progress >= 0f) {
            icon(c, "play", 50f, y - 25f, 30f, white, 2.6f)
            bar(c, 100f, y - 13f, 420f, 6f, card.progress, part(0x59FFFFFF, seen), white)
            write(c, left, 446f, y, soft, white)
            y -= 54f
        }
        if (d.told) note(d).let { Pen.tell(c, Prompts.cut(it, small, 900f), 52f, y, small, some); y -= 46f }
        // On the other tabs there's a tile beside it that says this.
        if (d.tab == 0 && (about.isNotEmpty() || card.quality.isNotEmpty())) {
            val s = Kit.cut(about, soft, 700f)
            write(c, s, 52f, y, soft, some)
            badges(c, card.quality, if (s.isEmpty()) 52f else 74f + soft.measureText(s), y - 1f, white)
            y -= 52f
        }
        if (sign && card.title == d.card.title) return
        when (val logo = lettering(card)) {
            HOLD -> return
            is Bitmap -> {
                val s = minOf(500f / logo.width, 200f / logo.height, 1f)
                box.set(52f, y - logo.height * s, 52f + logo.width * s, y)
                art.alpha = (255 * seen).toInt()
                c.drawBitmap(logo, null, box, art)
                y = box.top - 24f
            }
            else -> wrap(card.title, name, if (card.kind == CardKind.MUSIC) 560f else 760f, 2).let { l -> l.forEachIndexed { i, s -> write(c, s, 50f, y - (l.lastIndex - i) * 66f, name, white) }; y -= l.size * 66f - 4f }
        }
        val tag = if (d.card.kind == CardKind.CHANNEL && card.title != d.card.title) card.source else card.tag
        if (tag.isEmpty()) return
        disc(c, 59f, y - 9f, 7f, part(if (d.card.kind == CardKind.CHANNEL) RED else WHITE, seen))
        write(c, tag, 78f, y, soft, white)
    }

    /** The music's own tile, if there is any, and where the one under it starts. */
    private fun beside(d: Desk): Pair<Triple<String, String, Float>?, Float> = (if (d.corner) null else tune(d)).let { it to if (it != null) T + TUNE + G else if (d.corner) Nook.HOME.at.bottom + 4f - 80f else T }

    private fun tune(c: Canvas, d: Desk, m: Triple<String, String, Float>) {
        plate(c, SIDE, T, RIGHT, T + TUNE)
        val on = d.focus.zone == Zone.CORNER
        if (d.waiting != null) icon(c, "away", SIDE + 36f, T + 34f, 56f, ink) else cover.draw(c, d.tune?.song?.art.orEmpty(), SIDE + 18f, T + 18f, TUNE - 36f, 24f / Kit.skin.round)
        val x = SIDE + TUNE + 6f
        write(c, Kit.cut(m.first, bold, RIGHT - 32f - x), x, T + 54f, bold, ink)
        if (on) Pen.tell(c, Prompts.cut(tip(d), small, RIGHT - 32f - x), x, T + 90f, small, dim) else write(c, Kit.cut(m.second, small, RIGHT - 32f - x), x, T + 88f, small, dim)
        if (m.third >= 0f) bar(c, x, T + 104f, RIGHT - 32f, 5f, m.third, well, ink)
        if (d.tune?.on == true && isShown) postInvalidateDelayed(1_000)
    }

    /** A few channels, and the way to the rest. */
    private fun now(c: Canvas, d: Desk, t: Float) {
        // A channel in the corner has the top of it.
        plate(c, SIDE, if (d.corner) T else t, RIGHT, HIGH)
        if (!d.corner) write(c, "On now", SIDE + 32f, t + 54f, head, ink)
        d.channels.forEachIndexed { i, card ->
            val y = t + 80f + i * LINE
            if (y + 104f > HIGH - 84f) return@forEachIndexed
            thumb(c, card, SIDE + 32f, y + 6f, 164f, 92f, 18f)
            val on = aired(card)
            val x = SIDE + 220f
            val (_, left) = said(card)
            write(c, Kit.cut(listOf(card.title, left).filter { it.isNotEmpty() && it != on.title }.joinToString(DOT), small, RIGHT - 40f - x), x, y + 44f, small, dim)
            write(c, Kit.cut(on.title, bold, RIGHT - 40f - x), x, y + 78f, bold, ink)
        }
        fill(c, SIDE + 28f, HIGH - 84f, RIGHT - 28f, HIGH - 24f, 30f, well)
        write(c, "TV guide", (SIDE + RIGHT) / 2f - bold.measureText("TV guide") / 2f, HIGH - 45f, bold, ink)
    }

    /** What there is to know about the highlighted one, and which row it's in. */
    private fun about(c: Canvas, d: Desk, t: Float) {
        plate(c, SIDE, if (d.corner) T else t, RIGHT, HIGH)
        val x = SIDE + 36f
        val room = RIGHT - 36f - x
        val card = aired(d.card)
        var y = t + if (d.corner) 124f else 66f
        for (s in wrap(card.title, title, room, 2)) { write(c, s, x, y, title, ink); y += 46f }
        val (about, _) = said(card)
        for (s in wrap(listOf(if (card.title != d.card.title) card.source else "", about).filter { it.isNotEmpty() }.joinToString(DOT), soft, room, 2)) { write(c, s, x, y, soft, dim); y += 38f }
        if (card.quality.isNotEmpty() && y < HIGH - 60f) {
            var l = x
            y += 14f
            for (q in card.quality) { val w = small.measureText(q) + 28f; if (l + w > RIGHT - 36f) break; fill(c, l, y - 30f, l + w, y + 12f, 14f, well); write(c, q, l + 14f, y, small, ink); l += w + 12f }
            y += 44f
        }
        val note = if (d.told) "" else note(d)
        if (d.card.then.isEmpty() || d.rows.size > 1) for (s in wrap(note, small, room, 2)) if (y < HIGH - 30f && s.isNotEmpty()) { write(c, s, x, y + 6f, small, dim); y += 34f }
        if (d.rows.size < 2) return later(c, d.card, note, y)
        val fit = ((HIGH - 26f - y) / 48f).toInt().coerceIn(0, minOf(5, d.rows.size))
        val start = (d.shelf - fit / 2).coerceIn(0, d.rows.size - fit)
        y = HIGH - 34f - (fit - 1) * 48f
        if (fit > 0) fill(c, x, y - 50f, RIGHT - 36f, y - 48f, 1f, well)
        for (i in start until start + fit) {
            val on = i == d.shelf
            if (on) disc(c, x + 7f, y - 9f, 7f, ink)
            write(c, Kit.cut(d.rows[i].title, if (on) bold else soft, room - 30f), x + if (on) 30f else 0f, y, if (on) bold else soft, if (on) ink else dim)
            y += 48f
        }
    }

    /** What's on next on a channel, if there's room for its picture. */
    private fun later(c: Canvas, card: Card, words: String, y: Float) {
        val w = RIGHT - SIDE - 72f
        val t = maxOf(y, HIGH - 36f - w * .56f)
        if (card.then.isEmpty() || HIGH - 36f - t < 120f) return
        within(c, SIDE + 36f, t, RIGHT - 36f, HIGH - 36f, 26f) {
            thumb(c, card.copy(id = card.id + " next", scene = card.then, now = "", progress = -1f), SIDE + 36f, t, w, HIGH - 36f - t, 26f, cut = Cut.WIDE)
            c.save(); c.translate(0f, HIGH - 36f - 150f); under.alpha = 255; c.drawRect(SIDE + 36f, 0f, RIGHT - 36f, 150f, under); c.restore()
        }
        val s = words.removePrefix("Next at ")
        write(c, s.substringBefore(": "), SIDE + 62f, HIGH - 98f, small, 0xDBFFFFFF.toInt())
        write(c, Kit.cut(s.substringAfter(": "), bold, w - 52f), SIDE + 62f, HIGH - 62f, bold, WHITE)
    }

    private fun thumb(c: Canvas, card: Card, x: Float, y: Float, w: Float, h: Float, round: Float, seen: Float = 1f, cut: Cut = small(card)) {
        val shot = pictures.shot(card, cut)
        val here = landed("small" + card.id + card.scene, shot != null)
        if (here < 1f) { fill(c, x, y, x + w, y + h, round, part(if (card.kind == CardKind.APP) card.colour else well, seen)); icon(c, picture(card), x + w / 2f - 22f, y + h / 2f - 22f, 44f, part(if (card.kind == CardKind.APP) WHITE else dim, seen), 1.7f) }
        box.set(x, y, x + w, y + h)
        shot?.draw(c, box, round, seen * here, high = .35f)
    }

    private fun strip(c: Canvas, d: Desk) {
        plate(c, L, LOW, if (whole(d)) RIGHT else DEN - G, FOOT)
        val t = change.step()
        if (t >= 1f) old = null
        old?.let { strip(c, it, d, oldFrom, (1f - 2f * t).coerceAtLeast(0f), -30f * t) }
        strip(c, d, d, from.step(), if (old == null) 1f else ((t - .3f) / .7f).coerceIn(0f, 1f), 30f * (1f - t))
    }

    private fun strip(c: Canvas, d: Desk, now: Desk, from: Float, seen: Float, slip: Float) {
        if (seen <= 0f) return
        val right = if (whole(now)) RIGHT else DEN - G
        val (row, cards) = strip(d)
        val at = c.save()
        c.clipRect(L + 8f, LOW, right - 8f, FOOT)
        c.translate(slip, 0f)
        val called = row?.title.orEmpty().ifEmpty { d.tabs[d.tab] }
        write(c, called, L + PAD, LOW + 46f, bold, part(ink, seen))
        // Which comes after it, and how to get there.
        d.rows.getOrNull(d.rows.indexOf(row) + 1)?.title?.takeIf { it.isNotEmpty() }?.let { s ->
            val w = small.measureText(s)
            write(c, s, right - PAD - w, LOW + 45f, small, part(dim, seen))
            icon(c, "down", right - PAD - w - 34f, LOW + 25f, 24f, part(dim, seen), 2.4f)
        }
        cards.forEachIndexed { i, card ->
            val x = L + PAD + (i - from) * (THUMB + GAP)
            if (x > right || x + THUMB < L) return@forEachIndexed
            thumb(c, card, x, LOW + 66f, THUMB, 150f, 24f, seen)
            val on = aired(card)
            if (card.progress > 0f) {
                within(c, x, LOW + 66f, x + THUMB, LOW + 216f, 24f) { c.save(); c.translate(0f, LOW + 66f); under.alpha = (255 * seen).toInt(); c.drawRect(x, 0f, x + THUMB, 150f, under); c.restore() }
                bar(c, x + 18f, LOW + 196f, x + THUMB - 18f, 5f, card.progress, part(0x59FFFFFF, seen), part(WHITE, seen))
            }
            sign(card)?.let { s -> disc(c, x + THUMB - 32f, LOW + 98f, 20f, part(0xB3040E14.toInt(), seen)); icon(c, s, x + THUMB - 44f, LOW + 86f, 24f, part(WHITE, seen), 2.4f) }
            // Two short things if there's room for both.
            val left = said(card).second.removeSuffix(" left").let { if (it.isEmpty()) "" else it.replace(" minutes", " min") }
            val w = if (left.isEmpty()) 0f else small.measureText(left) + 14f
            write(c, Kit.cut(on.title, bold, THUMB - w - 6f), x + 2f, LOW + 250f, bold, part(ink, seen))
            if (w > 0f) write(c, left, x + THUMB - w + 12f, LOW + 249f, small, part(dim, seen))
        }
        c.restoreToCount(at)
    }

    private fun room(c: Canvas, d: Desk) {
        plate(c, DEN, LOW, RIGHT, FOOT)
        write(c, d.room.orEmpty().ifEmpty { "Home" }, DEN + 32f, LOW + 52f, head, ink)
        val some = d.chips.take(3)
        if (some.isEmpty()) return write(c, Kit.cut(d.note, small, RIGHT - DEN - 64f), DEN + 32f, LOW + 130f, small, dim)
        val rest = d.chips.size - some.size
        if (rest > 0) "and $rest more".let { write(c, it, RIGHT - 32f - small.measureText(it), LOW + 50f, small, dim) }
        val w = (RIGHT - DEN - 56f - 2 * 16f) / 3f
        some.forEachIndexed { i, chip -> control(c, chip, DEN + 28f + i * (w + 16f), LOW + 80f, w, FOOT - LOW - 108f) }
    }

    private fun control(c: Canvas, chip: Chip, x: Float, y: Float, w: Float, h: Float) {
        // The same as when they're opened: heating that's on is warm and not lit, and something open isn't on.
        val hot = chip.lit && Fitting.warm(chip)
        val on = chip.lit && !hot && !chip.entity.startsWith("cover.")
        fill(c, x, y, x + w, y + h, 26f, if (on) LIT else well)
        val words = if (on) OVER else if (hot) Fitting.glowing else ink
        icon(c, chip.icon, x + 24f, y + h / 2f - 22f, 44f, words, 1.7f)
        val value = chip.big.ifEmpty { chip.value.substringAfter(", ") }
        write(c, Kit.cut(value, head, w - 104f), x + 86f, y + h / 2f + 1f, head, words)
        write(c, Kit.cut(chip.label, small, w - 104f), x + 86f, y + h / 2f + 34f, small, if (on) part(OVER, .8f) else if (hot) words else dim)
    }

    private fun tab(d: Desk, i: Int): FloatArray {
        val there = d.tabs.indices.filter { it !in d.gone }
        val w = (RIGHT - L - (there.size - 1) * 16f) / there.size
        val x = L + there.indexOf(i).coerceAtLeast(0) * (w + 16f)
        return floatArrayOf(x, TABS, x + w, TABS + 72f, 36f)
    }

    private fun tabs(c: Canvas, d: Desk) {
        for (i in d.tabs.indices) if (i !in d.gone) {
            val (l, t, r, b) = tab(d, i)
            val on = i == d.tab
            fill(c, l, t, r, b, 36f, if (on) ink else tile)
            val w = bold.measureText(d.tabs[i]) + 48f
            val x = (l + r - w) / 2f
            icon(c, SIGNS[i], x, t + 20f, 32f, if (on) page else ink)
            write(c, d.tabs[i], x + 48f, t + 46f, bold, if (on) page else ink)
        }
    }

    private operator fun FloatArray.component5() = this[4]

    private companion object {
        const val L = 64f
        const val RIGHT = 1856f
        const val G = 24f
        const val R = 40f
        const val T = 128f
        const val HIGH = 652f
        const val HIGH_MID = (T + HIGH) / 2f
        /** Where the large tile ends, and the ones beside it start. */
        const val MID_X = 1244f
        const val SIDE = MID_X + G
        const val LOW = HIGH + G
        const val FOOT = 952f
        const val DEN = 1018f
        const val TABS = 976f
        const val TUNE = 130f
        const val LINE = 112f
        const val PAD = 28f
        const val GAP = 22f
        /** Three of these beside the room's tile, and six without it. */
        const val THUMB = 271f
        const val RED = 0xFFFF6F66.toInt()
        const val LIT = 0xFFFFD76A.toInt()
        const val OVER = 0xFF3B2A00.toInt()
    }
}
