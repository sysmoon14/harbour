package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Finder
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.Small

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
    /** What was found in groups, by name. The first is what was asked for, and needs none. */
    private var groups = emptyList<Pair<String, List<Card>>>()

    val typing get() = finder.typing
    val key: String? get() = finder.keys.getOrNull(finder.key)
    val picked: Card? get() = if (finder.typing) null else cards.getOrNull(finder.at)

    private val art = CardArt(this, pictures)
    private val shade = Glide(this, 0f, 150)
    private val spot = Roam(this, 130)
    private val scroll = Glide(this, 0f, 170)
    private val heat = Glide(this, 0f, 110)
    private val loud = Glide(this, 0f, 90)
    /** While it's listening: what to say in place of what was typed, or nothing once there are words. */
    private var ear: String? = null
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
    /** What it says before anything is typed: see [Companion.start]. */
    var start = START
    fun search(speech: Boolean) = begin(Kind.SEARCH, "", Finder(Finding.keys + if (speech) listOf(Finding.SPEAK) else emptyList(), 6, 3, wideFrom = Finding.WIDE), start)

    fun icons() = begin(Kind.ICONS, "", Finder(Finding.keys, 6, 3, wideFrom = Finding.WIDE), "")

    private fun begin(what: Kind, name: String, with: Finder, about: String) {
        kind = what
        text = name
        finder = with
        note = about
        groups = emptyList()
        cards = emptyList()
        looks = emptyList()
        spot.snap(0, 0); scroll.snap(0f); heat.snap(0f)
        ear = null
        aside = false
        open = true
        visibility = VISIBLE
        shade.to(1f)
        invalidate()
    }

    /** Still as it was, behind something it led to. */
    private var aside = false
    fun aside() { close(); aside = true }
    /** Back from there. */
    fun again() {
        aside = false
        open = true
        visibility = VISIBLE
        shade.to(1f)
        invalidate()
    }

    fun close() {
        open = false
        aside = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    /** The microphone is on, with [prompt] where the words will go. Null is off. */
    fun listen(prompt: String?) { ear = prompt; if (prompt == null) loud.snap(0f); invalidate() }
    fun loud(level: Float) = loud.to(level)

    /** What has been typed so far. */
    fun type(next: String) { text = next; if (next.isBlank() && kind == Kind.SEARCH) note = start; invalidate() }

    /** [keep] when these are the same results with something changed about them: the highlight stays on the one it was on. Others go [under] them, by name. */
    fun show(next: List<Card>, about: String, keep: Boolean = false, under: List<Pair<String, List<Card>>> = emptyList()) {
        val was = cards.getOrNull(finder.at)?.id
        groups = listOf("" to next) + under.filter { it.second.isNotEmpty() }
        val all = groups.flatMap { it.second }
        looks = art.looks(all, cards, looks)
        cards = all
        note = about
        // Nobody has gone to them yet while the highlight is on the letters, so what turns up in front of the first is where they'd start.
        val to = if (!keep || finder.typing && finder.at == 0) 0 else if (all.getOrNull(finder.at)?.id == was) finder.at else all.indexOfFirst { it.id == was }.takeIf { it >= 0 } ?: finder.at
        finder.results(*IntArray(groups.size) { groups[it].second.size }, to = to)
        aim(jump = !keep)
    }

    /** The same title with something changed about it. */
    fun swap(card: Card) {
        if (!open && !aside || groups.isEmpty()) return
        val next = groups.map { (name, list) -> name to list.map { if (it.id == card.id) card else it } }
        show(next[0].second, note, keep = true, next.drop(1))
    }

    /** The same titles, with something else to say about some of them. */
    fun mark(how: (List<Card>) -> List<Card>) {
        if (!open && !aside || groups.isEmpty()) return
        val next = groups.map { (name, list) -> name to how(list) }
        if (next != groups) show(next[0].second, note, keep = true, next.drop(1))
    }

    fun letters() { finder.letters(); aim(false) }

    fun move(dir: Dir): Boolean = finder.move(dir).also { if (it) aim(false) }

    private fun aim(jump: Boolean) {
        val top = (finder.row - 1).coerceIn(0, maxOf(0, finder.rows - 3))
        val down = top * ROW + HEAD * groups.indices.count { headed(it) && finder.line(it) < top }
        if (jump) { spot.snap(finder.at, finder.row); scroll.snap(down) } else { spot.to(finder.at, finder.row); scroll.to(down) }
        heat.to(if (finder.typing) 0f else 1f)
        invalidate()
    }

    /** Whether a group needs room above it for its name. With nothing above it, there is room already. */
    private fun headed(group: Int) = groups[group].first.isNotEmpty() && finder.line(group) > 0
    private fun top(i: Int) = finder.group(i).let { g -> TOP + finder.row(i) * ROW + HEAD * (0..g).count(::headed) }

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
            Prompts.draw(c, if (Kit.young) Small.hint(card) else card.does, 1824f, if (search) top else 118f, hint)
        }
        results(c, x0)
        c.restoreToCount(all)
    }

    private fun results(c: Canvas, x0: Float) {
        spot.step()
        val hot = heat.step()
        val down = scroll.step()
        val names = groups.takeIf { cards.isNotEmpty() }?.getOrNull(finder.group(0))?.first.orEmpty()
        if (names.isNotEmpty() && down < 60f) { meta.alpha = (255 * (1f - down / 60f)).toInt(); c.drawText(names, x0, TOP - 26f, meta); meta.alpha = 255 }
        val clip = c.save()
        c.clipRect(x0 - 60f, TOP - 26f, 1920f, 1080f)
        var last = -1
        for (i in cards.indices) {
            val y = top(i) - down
            val g = finder.group(i)
            if (headed(g) && (i == 0 || finder.group(i - 1) != g)) c.drawText(groups[g].first, x0, y - 26f, meta)
            if (y > 1080f || y + CardArt.H < TOP - 40f) continue
            if (i == finder.at && !finder.typing) { last = i; continue }
            art.draw(c, cards[i], looks[i], x0 + finder.column(i) * STEP, y, spot.lift(i) * hot)
        }
        if (last >= 0) art.draw(c, cards[last], looks[last], x0 + finder.column(last) * STEP, top(last) - down, hot)
        c.restoreToCount(clip)
    }

    private fun letters(c: Canvas) {
        val prompt = ear.orEmpty().ifEmpty { if (text.isNotEmpty()) "" else if (kind == Kind.ICONS) "Find an icon" else "Search" }
        if (prompt.isNotEmpty()) { head.color = Kit.MUTED; c.drawText(prompt, 92f, 124f, head); head.color = Kit.TEXT }
        else {
            // The end of what you typed is the part worth seeing.
            var shown = text
            while (shown.length > 1 && head.measureText(shown) > 560f) shown = shown.drop(1)
            c.drawText(shown, 92f, 124f, head)
            val x = 98f + head.measureText(shown)
            c.drawRoundRect(x, 76f, x + 5f, 132f, 2f, 2f, gold)
        }
        finder.keys.forEachIndexed { i, k ->
            val listening = ear != null && k == Finding.SPEAK
            val on = finder.typing && i == finder.key || listening
            val wide = i >= Finding.WIDE
            val col = if (wide) (i - Finding.WIDE) % 3 * 2 else i % 6
            val row = if (wide) 6 + (i - Finding.WIDE) / 3 else i / 6
            val across = if (wide) 2 else 1
            val x = 96f + col * KEY
            val y = TOP + row * TALL
            val w = across * KEY - 10f
            if (listening) (4f + 12f * loud.step()).let { r -> gold.alpha = 90; c.drawRoundRect(x - r, y - r, x + w + r, y + TALL - 10f + r, 20f + r, 20f + r, gold); gold.alpha = 255 }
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
        private const val START = "Films and shows on Silo"
        /** What a search looks through, for whoever is watching. */
        fun start(live: Boolean, games: Boolean, apps: Boolean, people: Boolean = false): String {
            val also = listOfNotNull("who\u2019s in them".takeIf { people }, "your channels".takeIf { live }, "your games".takeIf { games }, "your apps".takeIf { apps })
            return START + if (also.isEmpty()) "" else also.dropLast(1).joinToString("") { ", $it" } + " and " + also.last()
        }
    }
}
