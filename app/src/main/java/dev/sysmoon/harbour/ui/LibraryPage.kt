package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import dev.sysmoon.harbour.core.Aisle
import dev.sysmoon.harbour.core.Aisle.Part
import dev.sysmoon.harbour.core.Aisle.Spot
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.Library
import dev.sysmoon.harbour.core.Lists
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Sieve
import dev.sysmoon.harbour.core.Source
import dev.sysmoon.harbour.core.Stock
import dev.sysmoon.harbour.core.Wing
import dev.sysmoon.harbour.core.railStart
import kotlin.math.floor

/** Draws titles as posters. */
class Posters(private val view: View, private val pictures: Pictures) {
    /** One that has been drawn lately, ready to be drawn again. */
    private class Face {
        var bitmap: Bitmap? = null
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        var bornAt = 0L
        var asked = false
        var name: List<String>? = null
    }
    private val faces = object : LinkedHashMap<String, Face>(96, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Face>) = size > 64
    }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blank = Kit.fill(0x14FFFFFF)
    private val name = Kit.text(Kit.display, 27f, Kit.TEXT)
    private val foot by Fitted { Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, H * .7f, 0f, H, Kit.tone(0x0004080F), Kit.tone(0xB304080F.toInt()), Shader.TileMode.CLAMP) } }
    private val track = Kit.fill(0x66FFFFFF)
    private val away = Kit.fill(0x9E060B14.toInt())
    private val bar = Kit.fill(Kit.GOLD)
    private val ring = Kit.ring(5f)
    private val white = Kit.stroke(0xEBF3F6FA.toInt(), 4f)
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val disc = Kit.fill(0xFF0F1B2D.toInt())
    private val rim = Kit.stroke(0x38FFFFFF, 1.5f)
    private val tick = Kit.stroke(Kit.TEXT, 3f)
    private val days = Pill()
    private val box = RectF(0f, 0f, W, H)
    private val fit = Matrix()

    fun forget() = faces.clear()

    /** [card] is null until it's known what goes there. [aimed] is where a letter would go. */
    fun draw(c: Canvas, card: Card?, x: Float, y: Float, lift: Float, aimed: Boolean = false) {
        c.save()
        c.translate(x, y)
        if (lift > 0f) {
            val s = 1f + .06f * lift
            c.scale(s, s, W / 2f, H / 2f)
            dark.tone = 0x8C04080F.toInt()
            dark.setShadowLayer(26f, 0f, 14f, ((0xB0 * lift).toInt() shl 24) or 0x04080F)
            c.slab(box, R, R, dark)
        }
        if (card == null) c.slab(box, R, R, blank) else titled(c, card)
        if (lift > 0f) {
            ring.alpha = (255 * lift).toInt()
            c.slab(-2f, -2f, W + 2f, H + 2f, R + 2f, R + 2f, ring)
        } else if (aimed) c.slab(-2f, -2f, W + 2f, H + 2f, R + 2f, R + 2f, white)
        // Hanging over the corner, where a poster has nothing written. On it, it covered names. The highlight goes behind it.
        if (card?.silo?.seen == true) {
            val (cx, cy) = W + 11f - 20f to 9f
            c.drawCircle(cx, cy, 20f, disc)
            c.drawCircle(cx, cy, 19.25f, rim)
            Icons.draw(c, "tick", cx - 12f, cy - 12f, 24f, tick)
        }
        c.restore()
    }

    private fun titled(c: Canvas, card: Card) {
        val face = faces.getOrPut(card.id) { Face() }
        if (face.bitmap == null && card.tall.isNotEmpty()) {
            val b = pictures.poster(card.tall) { view.invalidate() }
            if (b == null) face.asked = true
            else {
                face.bitmap = b
                // Fades in only if you saw it without.
                face.bornAt = if (face.asked) System.nanoTime() / 1_000_000 else 0L
                val s = maxOf(W / b.width, H / b.height)
                face.paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { fit.setScale(s, s); fit.postTranslate((W - b.width * s) / 2f, (H - b.height * s) / 2f); setLocalMatrix(fit) }
            }
        }
        val seen = if (face.bitmap == null) 0f else ((System.nanoTime() / 1_000_000 - face.bornAt) / 160f).coerceIn(0f, 1f)
        if (seen > 0f && seen < 1f) view.postInvalidateOnAnimation()
        if (seen < 1f) {
            plate.color = Kit.tone(card.colour)
            c.slab(box, R, R, plate)
            (face.name ?: Kit.wrap(card.title, name, W - 36f, 6).also { face.name = it }).forEachIndexed { i, s -> c.drawText(s, 18f, 48f + i * 34f, name) }
        }
        if (seen > 0f) { face.paint.alpha = (255 * seen).toInt(); c.slab(box, R, R, face.paint) }
        if (card.progress >= 0f) {
            c.slab(box, R, R, foot)
            c.slab(14f, H - 20f, W - 14f, H - 13f, 3.5f, 3.5f, track)
            c.slab(14f, H - 20f, 14f + maxOf(7f, (W - 28f) * card.progress), H - 13f, 3.5f, 3.5f, bar)
        }
        // It's there to be read about, but not to be played now.
        if (card.kind == CardKind.GAME && (card.target.isEmpty() || card.now.isNotEmpty() && !GameCards.on(card))) c.slab(box, R, R, away)
        if (card.kind == CardKind.GAME && card.now.isNotEmpty()) days.draw(c, card.now, 0f, H - 58f, from = 12f)
        card.leaves?.let { if (!it.kept) days.draw(c, it.pill, 0f, H - if (card.progress >= 0f) 80f else 58f, from = 12f) }
    }

    companion object {
        /** Eight across, between the same edges as everything else. */
        const val GAP = 24f
        const val W = (1728f - GAP * 7) / 8
        const val H = W * 1.5f
        const val R = 16f
    }
}

/**
 * Everything in Silo, or every game, on frosted glass: films, shows and collections, with what narrows them down above and, from A to Z, the
 * letters beside. [Library] knows what's on it and where the highlight goes, and this only draws it.
 */
class LibraryPage(context: Context, pictures: Pictures, stock: Stock, private val shelved: () -> Unit = {}) : Layer(context) {
    private val library = Library(stock, ::landed)
    var open = false
        private set
    val picked: Card? get() = library.aisle?.picked
    override val spoken get() = library.aisle?.let { a -> aloud(a.source.title, a.picked?.title, a.picked?.meta) }.orEmpty()
    /** See [Aisle.among]. */
    val among: Lists? get() = library.aisle?.among

    private val posters = Posters(this, pictures)
    private val art = CardArt(this, pictures)
    private var cards = emptyList<Card>()
    private var looks = emptyList<Look>()

    private val shade = Glide(this, 0f, 150)
    private val spot = Roam(this, 130)
    private val scroll = Glide(this, 0f, 170)
    private val heat = Glide(this, 0f, 110)
    /** Where the titles start: lower while there's a list open above them. */
    private val head = Glide(this, TOP, 170)
    private val fold = Glide(this, 0f, 150)
    private val turn = Glide(this, 0f, 130)

    private val heading = Kit.text(Kit.display, 52f, Kit.TEXT, -1f)
    private val name = Kit.text(Kit.display, 60f, Kit.TEXT, -1.5f)
    private val count = Kit.text(Kit.body, 30f, Kit.MUTED).apply { textAlign = Paint.Align.RIGHT }
    private val word = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val title = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val meta = Kit.text(Kit.body, 27f, Kit.MUTED)
    private val hint = Kit.text(Kit.strong, 25f, Kit.GOLD).apply { textAlign = Paint.Align.RIGHT }
    private val sorry = Kit.text(Kit.display, 44f, Kit.TEXT)
    private val letter = Kit.text(Kit.strong, 24f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val body = Kit.fill(0)
    private val edge = Kit.stroke(0x2EFFFFFF, 1.5f)
    private val ring = Kit.ring(5f)
    private val gold = Kit.fill(Kit.GOLD)
    private val under = Kit.fill(Kit.TEXT)
    private val icon = Kit.stroke(Kit.TEXT, 2.4f)
    private val badges = Badges()

    /** The page and the lot of titles that were showing: with others, everything jumps to its place rather than sliding there. */
    private var shown: Pair<Aisle?, Int> = null to 0
    /** The first line of choices that can be seen, in a list too long to show whole. */
    private var line = 0

    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false

    init { visibility = INVISIBLE; Glass.watch(this) }

    override fun dress() { art.dress(); looks = art.looks(cards, emptyList(), emptyList()); invalidate() }

    fun open(at: Wing) = begin { library.open(at) }
    fun open(source: Source) = begin { library.open(source) }
    private fun begin(what: () -> Unit) {
        what()
        open = true
        led = false
        visibility = VISIBLE
        shade.to(1f)
        aim()
    }

    /** A search led here, and Back goes to that. */
    var led = false
    /** The search is on top of it and about to clear, so it's all there already. */
    fun follow(source: Source) {
        open(source)
        led = true
        shade.snap(1f)
        if (!covered) { covered = true; covering(true) }
    }
    /** The search is coming back over it, and it stays until that has. */
    fun leave() {
        if (!open) return
        open = false
        postDelayed({ if (!open) gone() }, 160)
    }

    /** Into a collection that's on it. */
    fun enter(card: Card) { library.inside(card); aim() }

    fun close() {
        if (!open) return
        open = false
        gone()
    }
    private fun gone() {
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    fun move(dir: Dir): Boolean = library.move(dir).also { if (it) aim() }
    /** OK. A title is for the home screen to open. */
    fun act(): Card? = library.act().also { aim() }
    /** False when there's nowhere further back in it. */
    fun back(): Boolean = library.back().also { if (it) aim() }

    fun swap(card: Card) { if (open) { library.swap(card); invalidate() } }
    /** Something was put on one of their lists, or taken off. */
    fun listed() { if (open) library.listed() }
    /** Nobody can see it, and something else needs the room. */
    fun trim() = posters.forget()
    fun mark(how: (List<Card>) -> List<Card>) { if (open) { library.mark(how); invalidate() } }

    private fun landed() { if (open) aim() }
    private val later = Runnable { landed() }

    // Where everything is.

    private val Aisle.wide get() = source.grouped
    private val Aisle.lines get() = options?.let { (it.size + Aisle.OPTIONS - 1) / Aisle.OPTIONS } ?: 0
    /** The titles start below whatever is above them. */
    private val Aisle.top get() = if (panel != null) PANEL + 24f + (lines.coerceIn(1, LINES)).let { it * 58f + (it - 1) * 10f } + 98f + 38f else if (wide) 216f else if (chips.isEmpty()) 214f else TOP
    private fun Aisle.x(i: Int) = 96f + racks.column(i) * if (wide) CardArt.W + 24f else Posters.W + Posters.GAP
    /** From the top of the first one. Groups of collections have their names above them. */
    private fun Aisle.y(i: Int) = racks.row(i) * tall + if (wide) (0..racks.group(i)).sumOf { (if (names[it].isEmpty()) 0 else 52).toInt() } + racks.group(i) * 22f else 0f
    private val Aisle.tall get() = if (wide) CardArt.H + 26f else Posters.H + 26f
    private val Aisle.high get() = if (wide) CardArt.H else Posters.H

    private fun middle(a: Aisle, s: Spot): Float = when (s.part) {
        Part.HEAD -> heads().getOrNull(s.at)?.let { (it.first + it.second) / 2f }
        Part.CHIP -> chips(a).firstOrNull { it.by.ordinal == s.at }?.let { (it.left + it.right) / 2f }
        Part.OPTION -> 120f + s.at % Aisle.OPTIONS * (CHOICE + 10f) + CHOICE / 2f
        Part.JOIN -> joins()[s.at].let { (it.first + it.second) / 2f }
        Part.CARD -> if (a.racks.count == 0) 96f else a.x(s.at) + (if (a.wide) CardArt.W else Posters.W) / 2f
        Part.LETTER -> STRIP
        Part.WIPE -> 200f
    } ?: 96f

    private fun heads(): List<Pair<Float, Float>> { var x = 76f; return Wing.entries.map { w -> (x to x + 40f + heading.measureText(w.title)).also { x = it.second + 12f } } }
    private fun joins(): List<Pair<Float, Float>> { var x = 120f; return JOINS.map { s -> (x to x + 48f + word.measureText(s)).also { x = it.second + 10f } } }

    private class Button(val by: Sieve, val words: String, val sign: String, val left: Float, val right: Float)
    private fun chips(a: Aisle): List<Button> {
        var x = 96f
        return a.chips.map { by ->
            val words = a.sift.words(by).let { if (by == Sieve.SORT) a.sift.order.label else Kit.cut(it, word, 420f) }
            val sign = when (by) { Sieve.SORT -> "sort"; Sieve.CLEAR -> "cross"; Sieve.SHUFFLE -> "shuffle"; Sieve.UNSEEN, Sieve.UHD, Sieve.READY, Sieve.COUCH -> if (a.sift.lit(by)) "tick" else ""; else -> "down" }
            val w = 52f + word.measureText(words) + if (sign.isEmpty()) 0f else 28f
            // These two aren't about what's left out, so they're at the other end.
            if (by == Sieve.SORT) Button(by, words, sign, 1824f - w, 1824f)
            else if (by == Sieve.SHUFFLE) (if (a.chips.last() == Sieve.SORT) 1824f - 14f - 80f - word.measureText(a.sift.order.label) else 1824f).let { r -> Button(by, words, sign, r - w, r) } else Button(by, words, sign, x, x + w).also { x += w + 14f }
        }
    }

    /** Everything to where it now belongs. */
    private fun aim() {
        val a = library.aisle ?: return
        val jump = shown != a to a.lot
        a.middle = { middle(a, it) }
        if (a.wide && jump) { cards = (0 until a.racks.count).mapNotNull(a::card); looks = art.looks(cards, emptyList(), emptyList()) }
        val s = a.spot
        val top = a.top
        val on = if (s.part == Part.CARD) s.at else if (s.part == Part.LETTER) a.strip[s.at].at else 0
        val to = if (a.racks.count == 0) 0f
            else if (a.wide) (a.y(on) - 262f).coerceIn(0f, maxOf(0f, a.y(a.racks.count - 1) + CardArt.H + 60f - (1080f - top)))
            else {
                val fit = maxOf(1, floor((1080f - top + 26f) / a.tall).toInt())
                // The second row down, where there's room for two: what comes before it can still be seen.
                (a.racks.row(on) - if (fit > 1) 1 else 0).coerceIn(0, maxOf(0, a.racks.rows - fit)) * a.tall
            }
        if (a.panel != null) line = if (s.part == Part.OPTION) railStart(line, s.at / Aisle.OPTIONS, LINES) else line.coerceIn(0, maxOf(0, a.lines - LINES)) else line = 0
        if (shown.first !== a) { head.snap(top); fold.snap(if (a.panel != null) 1f else 0f) } else head.to(top)
        if (a.panel == null) fold.snap(0f) else fold.to(1f)
        val row = if (a.racks.count == 0) 0 else a.racks.row(on)
        if (jump) { scroll.snap(to); spot.snap(on, row); turn.snap(line.toFloat()) } else { scroll.to(to); turn.to(line.toFloat()); if (s.part == Part.CARD) spot.to(on, row) }
        heat.to(if (s.part == Part.CARD) 1f else 0f)
        shown = a to a.lot
        if (!a.wide) {
            val first = (to / a.tall).toInt()
            a.look(first * a.source.across until (first + 5) * a.source.across)
            // Some didn't come. Somebody who stays where they are still gets them, once Silo is back.
            removeCallbacks(later)
            a.wait?.let { postDelayed(later, it + 50) }
        }
        invalidate()
    }

    // Drawing it.

    override fun paint(c: Canvas) {
        val clear = shade.step()
        if (clear <= 0f) {
            // Its pictures go only once nobody can see them going.
            if (!open && visibility == VISIBLE) { visibility = INVISIBLE; library.close(); posters.forget(); cards = emptyList(); looks = emptyList(); shown = null to 0; shelved() }
            return
        }
        if (clear >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val a = library.aisle ?: return
        val all = if (clear < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * clear).toInt()) else c.save()
        Glass.screen(c)
        if (a.source.wing == null) c.drawText(Kit.cut(a.source.title, name, 1200f), 92f, 124f, name) else headings(c, a)
        c.drawText(a.count, 1824f, 114f, count)
        for (b in chips(a)) button(c, b.words, b.left, 164f, b.right, 224f, 30f, a.sift.lit(b.by), a.spot == Spot(Part.CHIP, b.by.ordinal), b.sign, before = b.by == Sieve.SORT || b.by == Sieve.SHUFFLE)
        if (a.panel != null) choosing(c, a) else about(c, a)
        titles(c, a)
        if (a.strip.isNotEmpty()) letters(c, a)
        c.restoreToCount(all)
    }

    private fun headings(c: Canvas, a: Aisle) = heads().forEachIndexed { i, (l, r) ->
        val here = i == a.source.wing?.ordinal
        val on = here && a.spot.part == Part.HEAD
        if (on) c.slab(l, 66f, r, 142f, 20f, 20f, gold) else if (here) c.slab(l + 20f, 137f, r - 20f, 142f, 2.5f, 2.5f, under)
        heading.tone = if (on) Kit.INK else if (here) Kit.TEXT else Kit.MUTED
        c.drawText(Wing.entries[i].title, l + 20f, 122f, heading)
    }

    /** Something to press: [lit] while it's in force, with a ring round it when it's highlighted. */
    private fun button(c: Canvas, words: String, l: Float, t: Float, r: Float, b: Float, radius: Float, lit: Boolean, on: Boolean, sign: String = "", before: Boolean = false, p: Paint = word) {
        body.tone = if (lit) Kit.LIT else 0x1AFFFFFF
        c.slab(l, t, r, b, radius, radius, body)
        if (!lit) c.slab(l + .75f, t + .75f, r - .75f, b - .75f, radius, radius, edge)
        if (on) c.slab(l - 2f, t - 2f, r + 2f, b + 2f, radius + 2f, radius + 2f, ring)
        val y = (t + b) / 2f
        p.tone = if (lit) Kit.LIT_TEXT else Kit.TEXT
        icon.color = p.color
        c.drawText(words, l + if (before) 54f else 26f, y + p.textSize * .36f, p)
        if (sign.isNotEmpty()) Icons.draw(c, sign, if (before) l + 22f else r - 44f, y - 11f, 22f, icon)
    }

    /** What the highlight is on. */
    private fun about(c: Canvas, a: Aisle) {
        val y = if (a.wide || a.chips.isEmpty()) 188f else 278f
        val s = a.spot
        val card = a.picked
        var left = 96f
        val does = when {
            card != null -> card.leaves?.hint ?: if (a.wide || card.kind == CardKind.TITLE) Holding.does(card, home = false) else Prompt.line("[OK] Details", Holding.hint(card, home = false))
            s.part == Part.LETTER -> "[OK] Go   [Up][Down] Letter"
            else -> ""
        }
        hint.tone = Kit.gold
        Prompts.draw(c, does, 1824f, y, hint)
        val room = 1824f - Prompts.width(does, hint) - 40f
        val big = if (card != null) Kit.cut(card.title, title, minOf(900f, room - 96f)) else if (s.part == Part.LETTER) a.strip[s.at].name else ""
        if (big.isNotEmpty()) { c.drawText(big, left, y, title); left += title.measureText(big) + 28f }
        val good = card?.quality.orEmpty()
        val said = Kit.cut(when {
            card != null -> card.meta
            s.part == Part.LETTER -> ""
            s.part == Part.CHIP -> Sieve.entries[s.at].about
            a.wide -> if (a.empty || a.source.wing == Wing.LISTS) "" else "Yours and shared ones"
            else -> ""
        }, meta, room - left - badges.width(good))
        c.drawText(said, left, y, meta)
        badges.draw(c, good, if (said.isEmpty()) left else left + meta.measureText(said) + 20f, y)
    }

    private fun titles(c: Canvas, a: Aisle) {
        spot.step()
        val hot = heat.step()
        val down = scroll.step()
        val top = head.step()
        if (a.empty) return nothing(c, a, top)
        val clip = c.save()
        c.clipRect(0f, top - 26f, 1920f, 1080f)
        if (a.total < 0) for (i in 0 until a.source.across * 3) {
            val x = 96f + i % a.source.across * (1728f + 24f) / a.source.across
            body.tone = 0x0FFFFFFF
            (top + i / a.source.across * a.tall).let { y -> c.slab(x, y, x + if (a.wide) CardArt.W else Posters.W, y + a.high, 16f, 16f, body) }
        } else {
            val aimed = if (a.spot.part == Part.LETTER) a.strip[a.spot.at].at else -1
            val first = if (a.wide) 0 else maxOf(0, floor((down - 60f) / a.tall).toInt()) * a.source.across
            val last = if (a.wide) a.racks.count - 1 else minOf(a.racks.count, first + a.source.across * 6) - 1
            var over = -1
            for (i in first..last) {
                val y = top + a.y(i) - down
                if (a.wide && a.racks.column(i) == 0 && a.racks.top(a.racks.group(i)) == a.racks.row(i)) c.drawText(a.names[a.racks.group(i)], 96f, y - 27f, meta)
                if (y > 1080f || y + a.high < top - 40f) continue
                if (a.spot.part == Part.CARD && i == a.spot.at) { over = i; continue }
                one(c, a, i, y, spot.lift(i) * hot, i == aimed)
            }
            if (over >= 0) one(c, a, over, top + a.y(over) - down, hot, false)
        }
        c.restoreToCount(clip)
    }

    private fun one(c: Canvas, a: Aisle, i: Int, y: Float, lift: Float, aimed: Boolean) {
        if (!a.wide) posters.draw(c, a.card(i), a.x(i), y, lift, aimed)
        else if (i < cards.size) art.draw(c, cards[i], looks[i], a.x(i), y, lift)
    }

    private fun nothing(c: Canvas, a: Aisle, top: Float) {
        c.drawText(if (a.failed) "Silo isn\u2019t answering" else if (a.sift.on) "Nothing matches those filters" else if (a.source.wing == Wing.LISTS) "Nothing on them yet" else if (a.wide) "No collections yet" else "Nothing here yet", 96f, top + 44f, sorry)
        if (!a.wipes) return
        val s = if (a.failed) "Try again" else "Clear the filters"
        button(c, s, 96f, top + 78f, 96f + 52f + word.measureText(s), top + 138f, 30f, false, a.spot.part == Part.WIPE)
    }

    private fun choosing(c: Canvas, a: Aisle) {
        val by = a.panel ?: return
        val inside = fold.step()
        val lines = a.lines.coerceIn(1, LINES)
        val foot = PANEL + 24f + lines * 58f + (lines - 1) * 10f
        val layer = if (inside < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * inside).toInt()) else c.save()
        body.tone = 0x660A1322
        c.slab(96f, PANEL, 1824f, foot + 98f, 36f, 36f, body)
        c.slab(96.75f, PANEL + .75f, 1823.25f, foot + 97.25f, 36f, 36f, edge)
        val all = a.options
        if (all.isNullOrEmpty()) Prompts.draw(c, if (a.lost) "Silo didn\u2019t answer   [OK] Try again" else if (all == null) "One moment" else "Nothing to choose from", 120f, PANEL + 62f, meta)
        else {
            val on = a.sift.picked(by)
            val down = turn.step() * 68f
            c.save()
            c.clipRect(96f, PANEL + 12f, 1824f, foot + 12f)
            all.forEachIndexed { i, s ->
                val x = 120f + i % Aisle.OPTIONS * (CHOICE + 10f)
                val y = PANEL + 24f + i / Aisle.OPTIONS * 68f - down
                if (y < foot && y + 58f > PANEL + 12f) button(c, Kit.cut(s, word, CHOICE - 84f), x, y, x + CHOICE, y + 58f, 18f, s in on, a.spot == Spot(Part.OPTION, i), if (s in on) "tick" else "")
            }
            c.restore()
        }
        val y = foot + 26f
        var x = 120f
        if (a.joins) joins().forEachIndexed { i, (l, r) -> button(c, JOINS[i], l, y, r, y + 52f, 26f, a.sift.every == (i == 1), a.spot == Spot(Part.JOIN, i)); x = r + 24f }
        c.drawText((if (by == Sieve.SORT) "Sort by" else "Choose as many as you like") + if (a.lines > LINES && line + LINES < a.lines) " \u00b7 More below" else "", x, y + 35f, meta)
        hint.tone = Kit.gold
        Prompts.draw(c, "[Back] Done", 1800f, y + 35f, hint)
        c.restoreToCount(layer)
    }

    private fun letters(c: Canvas, a: Aisle) {
        val top = head.value
        val high = minOf(44f, floor((1050f - top) / a.strip.size) - 2f)
        val here = if (a.spot.part == Part.CARD) a.letter(a.spot.at) else -1
        letter.textSize = minOf(24f, high * .72f)
        a.strip.forEachIndexed { i, l ->
            val y = top + i * (high + 2f)
            val on = a.spot == Spot(Part.LETTER, i)
            if (on) c.slab(STRIP - 24f, y, STRIP + 24f, y + high, 12f, 12f, gold)
            letter.tone = if (on) Kit.INK else if (i == here) Kit.TEXT else Kit.MUTED
            c.drawText(l.name, STRIP, y + high / 2f + letter.textSize * .36f, letter)
        }
    }

    private companion object {
        const val TOP = 318f
        const val PANEL = 244f
        const val CHOICE = (1728f - 48f - 40f) / 5f
        /** As many lines of choices as leave a row of titles below them. */
        const val LINES = 5
        const val STRIP = 1864f
        val JOINS = listOf("Any of these", "All of these")
    }
}
