package dev.sysmoon.harbour.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import dev.sysmoon.harbour.ui.DetailsPage.Button
import dev.sysmoon.harbour.ui.DetailsPage.Sheet
import dev.sysmoon.harbour.ui.Pen.BLACK
import dev.sysmoon.harbour.ui.Pen.WHITE
import dev.sysmoon.harbour.ui.Pen.fill
import dev.sysmoon.harbour.ui.Pen.icon
import dev.sysmoon.harbour.ui.Pen.part
import dev.sysmoon.harbour.ui.Pen.tell
import dev.sysmoon.harbour.ui.Pen.within
import dev.sysmoon.harbour.ui.Pen.write

/** The top of a title's page in a skin with a layout of its own. What's on it, and the rows further down, are up to the [DetailsPage]. */
internal abstract class TitleLook(protected val page: DetailsPage, protected val pictures: Pictures) {
    /** Where the name of the first row stands when the page opens. */
    abstract val first: Float
    /** What can be done is one above another, so the arrows go up and down it, and right goes on to the rows. */
    open val upright = false
    /** Films like it are posters, where there are any. */
    open val posters = false

    /** Behind everything. [d] is how far down the page they are, from nought at the top. */
    abstract fun ground(c: Canvas, s: Sheet, d: Float)
    abstract fun top(c: Canvas, s: Sheet)
    /** Behind a row, from the line its name is on. */
    open fun under(c: Canvas, y: Float, tall: Float) = Unit
    /** What a row is cut to, if it doesn't go from one side of the screen to the other. */
    open val edge = 1920f

    protected val button = Kit.text(Kit.strong, 28f, Kit.TEXT)
    protected val meta = Kit.text(Kit.body, 27f, Kit.TEXT)
    protected val words = Kit.text(Kit.body, 27f, Kit.TEXT)
    protected val box = RectF()
    private val art = Paint(Paint.FILTER_BITMAP_FLAG)

    private var one: Pair<Bitmap, Pane>? = null
    private var two: Pair<Bitmap, Pane>? = null
    private fun pane(b: Bitmap): Pane = (one?.takeIf { it.first === b } ?: two?.takeIf { it.first === b } ?: (b to Pane(b)).also { two = one; one = it }).second

    /** Its picture, and the one before it for as long as that takes to give way. */
    protected fun photo(c: Canvas, s: Sheet, l: Float, t: Float, r: Float, b: Float, round: Float) {
        val now = s.picture
        val seen = page.coming()
        box.set(l, t, r, b)
        if (now == null || seen < 1f) {
            fill(c, l, t, r, b, round, Kit.skin.tile)
            page.before?.let { pane(it).draw(c, box, round, if (now == null) 1f - seen else 1f) }
        }
        if (now != null) pane(now).draw(c, box, round, seen)
    }

    /** Its name, up from [y], in its own lettering if it has some. Where the top of that is. */
    protected fun name(c: Canvas, s: Sheet, x: Float, y: Float, wide: Float, high: Float, p: TextPaint, lines: Int, colour: Int): Float {
        val logo = page.lettering(s)
        if (logo != null) {
            val k = minOf(wide / logo.width, high / logo.height, 1.2f)
            box.set(x, y - logo.height * k, x + logo.width * k, y)
            c.drawBitmap(logo, null, box, art)
            return box.top
        }
        if (page.waits(s)) return y
        val step = p.textSize * 1.06f
        val l = wrap(s.about?.title?.ifEmpty { null } ?: s.card.title, p, wide, lines)
        l.asReversed().forEachIndexed { i, it -> write(c, it, x - 2f, y - i * step, p, colour) }
        return y - l.size * step
    }

    protected fun facts(s: Sheet) = s.about?.facts()?.ifEmpty { null } ?: s.card.meta
    protected fun good(s: Sheet) = s.about?.quality?.ifEmpty { null } ?: s.card.quality
    protected fun next(s: Sheet) = s.stops().firstOrNull()?.let { if (it.kind == DetailsPage.Kind.BOX && s.boxed.isNotEmpty()) s.boxed else it.kind.title }.orEmpty()
    /** With a star before it. How wide that was. */
    protected fun score(c: Canvas, s: Sheet, x: Float, y: Float, colour: Int): Float {
        val n = s.about?.score.orEmpty()
        if (n.isEmpty()) return 0f
        icon(c, "star", x, y - 24f, 27f, colour, 2.4f)
        write(c, n, x + 35f, y, meta, colour)
        return 35f + meta.measureText(n) + 24f
    }

    protected fun sign(c: Canvas, b: Button, x: Float, y: Float, size: Float, colour: Int) {
        if (b.icon == DetailsPage.PLAY) { solid.color = colour; c.save(); c.translate(x + size / 2f, y + size / 2f); c.scale(size / 28f, size / 28f); c.drawPath(page.triangle, solid); c.restore(); return }
        if (b.on) { solid.color = colour; Icons.draw(c, b.icon, x, y, size, solid) }
        icon(c, b.icon, x, y, size, colour, 2.6f)
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Five to fill in, a half at a time. */
    protected fun stars(c: Canvas, n: Int, x: Float, y: Float, size: Float, step: Float, colour: Int) = repeat(5) { i ->
        val at = x + i * step
        val much = (n - i * 2).coerceIn(0, 2) / 2f
        if (much > 0f) { c.save(); c.clipRect(at, y, at + size * much, y + size); solid.color = colour; Icons.draw(c, "star", at, y, size, solid); c.restore() }
        icon(c, "star", at, y, size, colour, 2.4f)
    }

    private val wraps = HashMap<String, List<String>>()
    protected fun wrap(s: String, p: TextPaint, width: Float, most: Int): List<String> {
        if (wraps.size > 60) wraps.clear()
        return wraps.getOrPut("$most ${p.textSize} $width $s") { Kit.wrap(s, p, width, most) }
    }
    protected fun middle(p: Paint, x: Float, s: String) = x - p.measureText(s) / 2f

    companion object {
        const val HOW = "[Left][Right] Stars   [OK] Save"
        fun of(plan: Plan, page: DetailsPage, pictures: Pictures): TitleLook? = when (plan) { Plan.HARBOUR -> null; Plan.FOCUS -> Poised(page, pictures); Plan.GALLERY -> Labelled(page, pictures); Plan.TODAY -> Tiled(page, pictures) }
    }
}

/** The picture in the middle with its light on the wall, and what there is to do underneath. */
internal class Poised(page: DetailsPage, pictures: Pictures) : TitleLook(page, pictures) {
    override val first = 1140f
    private val title = Kit.text(Kit.display, 68f, Kit.TEXT, -2f)
    private val shade = Board.fall(0f, H, 0f to 0, .42f to 0, .72f to 0x61000000, 1f to 0xE0000000.toInt())
    private val from = Glide(page, 0f, 180)

    override fun ground(c: Canvas, s: Sheet, d: Float) {
        c.drawColor(BLACK)
        box.set(-70f, -90f, 1990f, 1150f)
        pictures.shot(s.card, Cut.WIDE)?.shine(c, box, .62f - .4f * d)
    }

    override fun top(c: Canvas, s: Sheet) {
        val l = MID - W / 2f
        val b = Y + H
        photo(c, s, l, Y, l + W, b, ROUND)
        within(c, l, Y, l + W, b, ROUND) { c.save(); c.translate(0f, Y); c.drawRect(l, 0f, l + W, H, shade); c.restore() }
        val said = Kit.cut(facts(s), meta, 620f)
        var x = l + 56f
        if (said.isNotEmpty()) { write(c, said, x, b - 50f, meta, SOFT); x += meta.measureText(said) + 24f }
        x += score(c, s, x, b - 50f, WHITE)
        Pen.badges(c, good(s), x, b - 50f, WHITE)
        if (s.going.isNotEmpty()) write(c, s.going, l + W - 56f - button.measureText(s.going), b - 50f - 46f, button, LIGHT)
        name(c, s, l + 56f, b - 106f, 600f, 170f, title, 2, WHITE)
        wrap(s.about?.overview.orEmpty(), words, 1240f, 2).forEachIndexed { i, it -> write(c, it, middle(words, MID, it), b + 58f + i * 38f, words, SOFT) }
        buttons(c, s, 846f)
        val more = next(s)
        if (more.isNotEmpty() && s.stars == null) {
            val w = meta.measureText(more)
            icon(c, "down", MID - w / 2f - 38f, 1002f, 28f, 0x99FFFFFF.toInt(), 2.4f)
            write(c, more, MID - w / 2f, 1025f, meta, 0x99FFFFFF.toInt())
        }
    }

    private fun wide(s: Sheet, b: Button, hot: Boolean) = if (hot && s.stars != null) 284f else if (b.label.isEmpty() || b.quiet && !hot) 76f else 108f + button.measureText(b.label)

    private fun buttons(c: Canvas, s: Sheet, y: Float) {
        fun hot(i: Int) = i == s.at && s.focus == null
        val all = s.buttons.indices.sumOf { wide(s, s.buttons[it], hot(it)).toDouble() }.toFloat() + 16f * (s.buttons.size - 1).coerceAtLeast(0)
        // In the middle, or as far along as the highlight needs when there are too many for that.
        val to = if (all <= 1792f) MID - all / 2f else {
            var x = 0f
            for (i in 0..s.at.coerceAtMost(s.buttons.lastIndex)) x += wide(s, s.buttons[i], hot(i)) + 16f
            64f - (x - 1792f).coerceIn(0f, all - 1792f)
        }
        if (of !== s) { of = s; from.snap(to) } else from.to(to)
        var x = from.step()
        s.buttons.forEachIndexed { i, b ->
            val on = hot(i)
            val w = wide(s, b, on)
            fill(c, x, y, x + w, y + 76f, 38f, if (on) WHITE else 0x29FFFFFF)
            val ink = if (on) BLACK else WHITE
            val n = s.stars
            if (on && n != null) {
                stars(c, n, x + 30f, y + 20f, 36f, 47f, ink)
                tell(c, HOW, x + w / 2f - Prompts.width(HOW, meta) / 2f, y + 128f, meta, SOFT)
            } else if (b.label.isEmpty() || b.quiet && !on) sign(c, b, x + 22f, y + 22f, 32f, ink)
            else { sign(c, b, x + 32f, y + 24f, 28f, ink); write(c, b.label, x + 74f, y + 48f, button, ink) }
            x += w + 16f
        }
    }
    private var of: Sheet? = null

    private companion object {
        const val MID = 960f
        const val W = 1216f
        const val H = 684f
        const val Y = 40f
        const val ROUND = 56f
        const val SOFT = 0xC7FFFFFF.toInt()
        const val LIGHT = 0xFFFFDA85.toInt()
    }
}

/** The picture hung on the wall, with its label beside it. */
internal class Labelled(page: DetailsPage, pictures: Pictures) : TitleLook(page, pictures) {
    override val first = 1140f
    override val upright = true
    override val posters = true
    private val title = Kit.text(Kit.display, 56f, Kit.TEXT, -1.2f)
    private val spot = Glide(page, 0f, 150)
    private var of: Sheet? = null

    override fun ground(c: Canvas, s: Sheet, d: Float) = c.drawColor(Kit.skin.page)

    override fun top(c: Canvas, s: Sheet) {
        photo(c, s, L, 40f, R, 40f + (R - L) * 9f / 16f, 28f)
        name(c, s, X, 236f, 460f, 180f, title, 3, INK)
        var y = 290f
        for (l in wrap(facts(s), meta, 500f, 2)) { write(c, l, X, y, meta, DIM); y += 36f }
        val w = score(c, s, X, y + 6f, INK)
        Pen.badges(c, good(s), X + w, y + 6f, SOFT)
        buttons(c, s)
        wrap(s.about?.overview.orEmpty(), words, 1180f, 4).forEachIndexed { i, it -> write(c, it, L, 794f + i * 39f, words, SOFT) }
        val more = next(s)
        val does = if (s.stars != null) HOW else if (more.isEmpty()) "" else "[Right] $more"
        tell(c, does, L, 1028f, button, INK)
        if (s.going.isNotEmpty()) { val w = button.measureText(s.going); icon(c, "clock", R - w - 42f, 1004f, 28f, LEAF, 2.4f); write(c, s.going, R - w, 1028f, button, LEAF) }
    }

    private fun buttons(c: Canvas, s: Sheet) {
        val n = s.buttons.size
        if (n == 0) return
        val step = minOf(76f, 632f / n)
        val y0 = 1050f - 632f
        val h = step - 8f
        if (of !== s) { of = s; spot.snap(s.at.toFloat()) } else spot.to(s.at.toFloat())
        val on = spot.step()
        if (s.focus == null) fill(c, X - 24f, y0 + on * step, X + 480f, y0 + on * step + h, 20f, INK)
        s.buttons.forEachIndexed { i, b ->
            val y = y0 + i * step
            val hot = i == s.at && s.focus == null
            val ink = if (hot) Kit.skin.page else SOFT
            val stars = s.stars
            if (hot && stars != null) return@forEachIndexed stars(c, stars, X, y + h / 2f - 17f, 34f, 48f, ink)
            sign(c, b, X, y + h / 2f - 15f, 30f, if (b.on && !hot) LEAF else ink)
            write(c, Kit.cut(b.label.ifEmpty { "More" }, button, 400f), X + 54f, y + h / 2f + 10f, button, ink)
        }
    }

    private companion object {
        const val X = 88f
        const val L = 640f
        const val R = 1880f
        const val INK = 0xFFEEF2EE.toInt()
        const val SOFT = 0xFFD3DCD6.toInt()
        const val DIM = 0xFFA3B0A8.toInt()
        const val LEAF = 0xFFC5E8CF.toInt()
    }
}

/** Tiles: the picture, what it's about, and one for each thing there is to do. */
internal class Tiled(page: DetailsPage, pictures: Pictures) : TitleLook(page, pictures) {
    override val first = 936f
    override val edge = 1856f
    private val title = Kit.text(Kit.display, 68f, Kit.TEXT, -2f)
    private val small = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val shade = Board.fall(0f, H, 0f to 0, .5f to 0, .78f to 0x66000000, 1f to 0xCC000000.toInt())
    private val ink get() = Kit.tone(Kit.TEXT)
    private val dim get() = Kit.tone(Kit.MUTED)

    override fun ground(c: Canvas, s: Sheet, d: Float) = c.drawColor(Kit.skin.page)
    override fun under(c: Canvas, y: Float, tall: Float) = fill(c, L, y - 62f, R, y + tall - 86f, ROUND, Kit.skin.tile)

    override fun top(c: Canvas, s: Sheet) {
        photo(c, s, L, Y, L + W, Y + H, ROUND)
        within(c, L, Y, L + W, Y + H, ROUND) { c.save(); c.translate(0f, Y); c.drawRect(L, 0f, L + W, H, shade); c.restore() }
        name(c, s, L + 48f, Y + H - 48f, 620f, 180f, title, 2, WHITE)
        val good = good(s)
        if (good.isNotEmpty()) Pen.badges(c, good, L + W - 38f - Pen.badges(good), Y + H - 50f, WHITE)

        val l = L + W + G
        fill(c, l, Y, R, Y + H, ROUND, Kit.skin.tile)
        val x = l + 40f
        val wide = R - x - 40f
        var y = Y + 72f
        for (it in wrap(facts(s), button, wide, 3)) { write(c, it, x, y, button, ink); y += 40f }
        if (score(c, s, x, y + 8f, ink) > 0f) y += 52f
        if (s.going.isNotEmpty()) for (it in wrap(s.going, button, wide, 2)) { write(c, it, x, y + 8f, button, if (Kit.skin.light) 0xFFB2420C.toInt() else 0xFFFF9E5C.toInt()); y += 44f }
        y += 18f
        wrap(s.about?.overview.orEmpty(), words, wide, ((Y + H - (if (s.stars != null) 90f else 36f) - y) / 39f).toInt().coerceAtLeast(1)).forEachIndexed { i, it -> write(c, it, x, y + i * 39f, words, dim) }
        if (s.stars != null) tell(c, HOW, x, Y + H - 38f, small, ink)
        buttons(c, s)
    }

    private fun wide(b: Button) = maxOf(158f, small.measureText(b.label) + 40f)

    private fun buttons(c: Canvas, s: Sheet) {
        val n = s.buttons.size
        if (n == 0) return
        val t = Y + H + G
        val b = t + HIGH
        // Playing it matters most, and says which episode, so that has whatever the others leave.
        val rest = R - L - s.buttons.drop(1).sumOf { wide(it) + GAP.toDouble() }.toFloat()
        val one = rest.coerceIn(300f, 760f)
        val more = if (n > 1) (rest - one) / (n - 1) else 0f
        var x = L
        s.buttons.forEachIndexed { i, k ->
            val w = if (i == 0) one else wide(k) + more
            val hot = i == s.at && s.focus == null
            fill(c, x, t, x + w, b, 34f, if (hot) ink else Kit.skin.tile)
            val over = if (hot) Kit.skin.page else ink
            val stars = s.stars
            val mid = x + w / 2f
            if (hot && stars != null) {
                val step = minOf(38f, (w - 30f) / 5f)
                stars(c, stars, mid - step * 2.5f + 2f, t + HIGH / 2f - 17f, step - 4f, step, over)
            } else if (i == 0) {
                val label = Kit.cut(k.label, button, w - 110f)
                val at = mid - (button.measureText(label) + 48f) / 2f
                sign(c, k, at, t + HIGH / 2f - 16f, 32f, over)
                write(c, label, at + 50f, t + HIGH / 2f + 10f, button, over)
            } else {
                sign(c, k, mid - 16f, t + 24f, 32f, over)
                val label = Kit.cut(k.label.ifEmpty { "More" }, small, w - 20f)
                write(c, label, middle(small, mid, label), b - 24f, small, over)
            }
            x += w + GAP
        }
    }

    private companion object {
        const val L = 64f
        const val R = 1856f
        const val Y = 40f
        const val W = 1160f
        const val H = 652f
        const val G = 24f
        const val GAP = 20f
        const val HIGH = 118f
        const val ROUND = 40f
    }
}
