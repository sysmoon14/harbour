package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Finder
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.Small
import kotlin.math.abs

/**
 * Titles on frosted glass: what a collection holds, or what a search finds with
 * the letters to spell it beside them. An icon pack is gone through the same way.
 */
class Browse(context: Context, pictures: Pictures) : Layer(context) {
    enum class Kind { COLLECTION, SEARCH, ICONS }

    var open = false
        private set
    var kind = Kind.COLLECTION
        private set
    var text = ""
        private set
    private var finder = Finder(emptyList(), 1, 5)
    var cards = emptyList<Card>()
        private set
    private var looks = emptyList<Look>()
    private var note = ""
    /** What the second group is called. The first is what was asked for, and needs no name. */
    private var heading = ""

    val typing get() = finder.typing
    val key: String? get() = finder.keys.getOrNull(finder.key)
    val picked: Card? get() = if (finder.typing) null else cards.getOrNull(finder.at)

    private val art = CardArt(this, pictures)
    private val shade = Glide(this, 0f, 150)
    private val spot = Glide(this, 0f, 130)
    private val scroll = Glide(this, 0f, 170)
    private val heat = Glide(this, 0f, 110)
    private val head = Kit.text(Kit.display, 60f, Kit.TEXT, -1.5f)
    private val title = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val meta = Kit.text(Kit.body, 27f, Kit.MUTED)
    private val hint = Kit.text(Kit.strong, 25f, Kit.GOLD)
    private val letter = Kit.text(Kit.display, 36f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val plate = Kit.fill(0x1AFFFFFF)
    private val gold = Kit.fill(Kit.GOLD)
    private val icon = Kit.stroke(Kit.TEXT, 1.8f)
    private val badges = Badges()

    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false

    init { visibility = INVISIBLE; Glass.watch(this) }

    override fun dress() {
        art.dress()
        looks = art.looks(cards, emptyList(), emptyList())
        hint.color = Kit.gold
        gold.color = Kit.gold
        invalidate()
    }

    fun collection(name: String, about: String) = begin(Kind.COLLECTION, name, Finder(emptyList(), 1, 5), about)
    fun search(speech: Boolean) = begin(Kind.SEARCH, "", Finder(Finding.keys + if (speech) listOf(Finding.SPEAK) else emptyList(), 6, 3, wideFrom = Finding.WIDE), START)

    fun icons() = begin(Kind.ICONS, "", Finder(Finding.keys, 6, 3, wideFrom = Finding.WIDE), "")

    private fun begin(what: Kind, name: String, with: Finder, about: String) {
        kind = what
        text = name
        finder = with
        note = about
        heading = ""
        cards = emptyList()
        looks = emptyList()
        spot.snap(0f); scroll.snap(0f); heat.snap(0f)
        open = true
        visibility = VISIBLE
        shade.to(1f)
        invalidate()
    }

    fun close() {
        open = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    /** What has been typed so far. */
    fun type(next: String) { text = next; if (next.isBlank() && kind == Kind.SEARCH) note = START; invalidate() }

    /** [keep] when these are the same results with something changed about them. Those after the [first] few go under [heading]. */
    fun show(next: List<Card>, about: String, keep: Boolean = false, first: Int = next.size, heading: String = "") {
        looks = art.looks(next, cards, looks)
        cards = next
        note = about
        this.heading = if (first < next.size) heading else ""
        finder.results(next.size, keep, first)
        aim(jump = !keep)
    }

    /** The same title with something changed about it. */
    fun swap(card: Card) { if (open) show(cards.map { if (it.id == card.id) card else it }, note, keep = true, finder.first, heading) }

    fun letters() { finder.letters(); aim(false) }

    fun move(dir: Dir): Boolean = finder.move(dir).also { if (it) aim(false) }

    private fun aim(jump: Boolean) {
        val top = (finder.row - 1).coerceIn(0, maxOf(0, finder.rows - 3))
        val down = top * ROW + if (top > finder.split) gap else 0f
        if (jump) { spot.snap(finder.at.toFloat()); scroll.snap(down) } else { spot.to(finder.at.toFloat()); scroll.to(down) }
        heat.to(if (finder.typing) 0f else 1f)
        invalidate()
    }

    /** Room between the groups for the second one's name. With nothing above it, there is room already. */
    private val gap get() = if (heading.isEmpty() || finder.first == 0) 0f else HEAD
    private fun top(i: Int) = finder.row(i).let { TOP + it * ROW + if (i >= finder.first) gap else 0f }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) visibility = INVISIBLE; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val all = if (a < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        Glass.screen(c)
        val search = kind != Kind.COLLECTION
        if (search) letters(c)
        val x0 = if (search) 750f else 96f
        if (!search) c.drawText(Kit.cut(text, head, 1000f), 92f, 124f, head)
        // What the highlighted one is, or how the search is going.
        val card = picked
        val top = if (search) 104f else 180f
        if (card == null) c.drawText(note, x0, top + if (search) 12f else 0f, meta)
        else {
            val name = Kit.cut(card.title, title, if (search) 700f else 900f)
            c.drawText(name, x0, top, title)
            val good = if (Kit.young) emptyList() else card.quality
            val left = if (search) x0 else x0 + title.measureText(name) + 28f
            val line = if (search) top + 42f else top
            val said = Kit.cut(if (Kit.young) Small.about(card) else card.meta, meta, (if (search) 1060f else 1300f - title.measureText(name)) - badges.width(good))
            c.drawText(said, left, line, meta)
            badges.draw(c, good, if (said.isEmpty()) left else left + meta.measureText(said) + 20f, line)
            hint.textAlign = Paint.Align.RIGHT
            c.drawText(if (Kit.young && Small.presses(card)) "OK  \u00b7  ${Small.does(card)}" else card.hint, 1824f, if (search) top else 118f, hint)
        }
        results(c, x0)
        c.restoreToCount(all)
    }

    private fun results(c: Canvas, x0: Float) {
        val at = spot.step()
        val hot = heat.step()
        val down = scroll.step()
        if (heading.isNotEmpty() && finder.first == 0 && down < 60f) { meta.alpha = (255 * (1f - down / 60f)).toInt(); c.drawText(heading, x0, TOP - 26f, meta); meta.alpha = 255 }
        val clip = c.save()
        c.clipRect(x0 - 60f, TOP - 26f, 1920f, 1080f)
        var last = -1
        for (i in cards.indices) {
            val y = top(i) - down
            if (i == finder.first && gap > 0f) c.drawText(heading, x0, y - 26f, meta)
            if (y > 1080f || y + CardArt.H < TOP - 40f) continue
            if (i == finder.at && !finder.typing) { last = i; continue }
            // Along a row the highlight slides; between rows it just moves.
            val near = if (finder.row(i) == finder.row(at.toInt())) (1f - abs(i - at)).coerceIn(0f, 1f) else 0f
            art.draw(c, cards[i], looks[i], x0 + finder.column(i) * STEP, y, near * hot)
        }
        if (last >= 0) art.draw(c, cards[last], looks[last], x0 + finder.column(last) * STEP, top(last) - down, hot)
        c.restoreToCount(clip)
    }

    private fun letters(c: Canvas) {
        if (text.isEmpty()) { head.color = Kit.MUTED; c.drawText(if (kind == Kind.ICONS) "Find an icon" else "Search", 92f, 124f, head); head.color = Kit.TEXT }
        else {
            // The end of what you typed is the part worth seeing.
            var shown = text
            while (shown.length > 1 && head.measureText(shown) > 560f) shown = shown.drop(1)
            c.drawText(shown, 92f, 124f, head)
            val x = 98f + head.measureText(shown)
            c.drawRoundRect(x, 76f, x + 5f, 132f, 2f, 2f, gold)
        }
        finder.keys.forEachIndexed { i, k ->
            val on = finder.typing && i == finder.key
            val wide = i >= Finding.WIDE
            val col = if (wide) (i - Finding.WIDE) % 3 * 2 else i % 6
            val row = if (wide) 6 + (i - Finding.WIDE) / 3 else i / 6
            val across = if (wide) 2 else 1
            val x = 96f + col * KEY
            val y = TOP + row * TALL
            val w = across * KEY - 10f
            c.drawRoundRect(x, y, x + w, y + TALL - 10f, 20f, 20f, if (on) gold else plate)
            letter.color = if (on) Kit.INK else Kit.TEXT
            icon.color = letter.color
            val mx = x + w / 2f
            val my = y + (TALL - 10f) / 2f
            when (k) {
                Finding.SPACE -> Icons.draw(c, "space", mx - 20f, my - 22f, 40f, icon)
                Finding.BACK -> Icons.draw(c, "back", mx - 20f, my - 20f, 40f, icon)
                Finding.SPEAK -> Icons.draw(c, "mic", mx - 20f, my - 20f, 40f, icon)
                Finding.CLEAR -> c.drawText("Clear", mx, my + 11f, letter)
                else -> c.drawText(k.uppercase(), mx, my + 13f, letter)
            }
        }
    }

    companion object {
        private const val HEAD = 66f
        private const val TOP = 214f
        private const val ROW = CardArt.H + 26f
        private const val STEP = CardArt.W + 24f
        private const val KEY = 98f
        private const val TALL = 84f
        const val START = "Films and shows on Silo, your channels and your apps"
    }
}
