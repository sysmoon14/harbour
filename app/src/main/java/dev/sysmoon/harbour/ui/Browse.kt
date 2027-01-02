package dev.sysmoon.harbour.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Finder
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.Recent
import dev.sysmoon.harbour.core.Small
import dev.sysmoon.harbour.core.railStart

/**
 * Titles on frosted glass: what a collection holds, or what a search finds with
 * the letters to spell it beside them. An icon pack is gone through the same way.
 * A search has a row for each kind of thing, as long as there are things to put in it.
 * Once somebody is going along one the letters make way, and it has the whole screen.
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
    /** What was found, a row for each kind, by name. A collection or some icons are all one, which needs none. */
    private var groups = emptyList<Pair<String, List<Card>>>()
    /** Rows that have their place before there's anything in them, as it's still being looked for. */
    private var waiting = emptySet<String>()
    /** Those there's more of than has been asked for. */
    private var longer = emptySet<String>()
    /** Somebody is near the end of the row of that name, or has nowhere further to go in it. */
    var near: (String) -> Unit = {}
    /** They're laid out as rows, and not as a grid. */
    private val along get() = kind == Kind.SEARCH
    /** Something is still being looked for. */
    var busy = false
        private set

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
    override val spoken get() = if (finder.typing) finder.keys.getOrNull(finder.key).orEmpty().let { when (it) { Finding.SPACE -> "Space"; Finding.BACK -> "Delete"; Finding.SPEAK -> "Say it"; Finding.CLEAR -> "Clear"; else -> it } } else picked?.let { aloud(groups.getOrNull(finder.group(finder.at))?.first, it.title, it.meta) }.orEmpty()
    private val hint = Kit.text(Kit.strong, 25f, Kit.GOLD)
    private val letter = Kit.text(Kit.display, 36f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val plate = Kit.fill(0x1AFFFFFF)
    private val faint = Kit.fill(0x0DFFFFFF)
    private val gold = Kit.fill(Kit.GOLD)
    private val icon = Kit.stroke(Kit.TEXT, 1.8f)
    private val badges = Badges()

    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false

    init { visibility = INVISIBLE; Glass.watch(this) }

    override fun dress() {
        art.dress()
        look(emptyList(), emptyList())
        hint.tone = Kit.gold
        gold.tone = Kit.gold
        invalidate()
    }

    fun collection(name: String, about: String) = begin(Kind.COLLECTION, name, Finder(emptyList(), 1, 5), about)
    /** What it says before anything is typed: see [Companion.start]. */
    var start = START
    fun search(speech: Boolean) = begin(Kind.SEARCH, "", Finder(Finding.keys + if (speech) listOf(Finding.SPEAK) else emptyList(), 6, 3, wideFrom = Finding.WIDE, along = true), start)

    fun icons() = begin(Kind.ICONS, "", Finder(Finding.keys, 6, 3, wideFrom = Finding.WIDE), "")

    private fun begin(what: Kind, name: String, with: Finder, about: String) {
        kind = what
        text = name
        finder = with
        note = about
        groups = emptyList()
        downs = FloatArray(1)
        waiting = emptySet()
        longer = emptySet()
        busy = false
        cards = emptyList()
        drawn = emptyList()
        looks = emptyList()
        covers.clear()
        rails.clear()
        slip.snap(0f)
        spot.snap(0, 0); scroll.snap(0f); heat.snap(0f)
        ear = null
        aside = false
        open = true
        visibility = VISIBLE
        shade.to(1f)
        invalidate()
    }

    /** Still as it was, behind something it led to. */
    var aside = false
        private set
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

    /** Lets go of its pictures, as nobody can see it and something else needs the room. They come again as it's drawn. */
    fun trim() { covers.clear(); look(emptyList(), emptyList()) }

    /** The microphone is on, with [prompt] where the words will go. Null is off. */
    fun listen(prompt: String?) { ear = prompt; if (prompt == null) loud.snap(0f); invalidate() }
    fun loud(level: Float) = loud.to(level)

    /** What has been typed so far. */
    fun type(next: String) { text = next; if (next.isBlank() && kind == Kind.SEARCH) note = start; invalidate() }

    /** A grid of [next]. [keep] when these are the same ones with something changed about them: the highlight stays on the one it was on. */
    fun show(next: List<Card>, about: String, keep: Boolean = false) = set(listOf("" to next), about, keep)

    /**
     * What a search has found, in [rows] by name. Those with nothing in them aren't there, unless they're among the ones still [waiting] for something. [longer] are the names of
     * those there's more of. Whatever comes or goes above it, the one the highlight is on stays where it is on the screen. [busy] is whether there's more to come of any kind.
     */
    fun found(rows: List<Pair<String, List<Card>>>, about: String, keep: Boolean = false, waiting: Set<String> = emptySet(), longer: Set<String> = emptySet(), busy: Boolean = false) {
        this.waiting = waiting
        this.longer = longer
        this.busy = busy
        set(rows.filter { it.second.isNotEmpty() || it.first in waiting }, about, keep)
    }

    private fun set(next: List<Pair<String, List<Card>>>, about: String, keep: Boolean) {
        val from = finder.at
        val was = cards.getOrNull(from)?.id
        val height = if (along && count > 0) downs[finder.row] else 0f
        // How far along each row they'd got to.
        val kept = if (keep) groups.indices.associate { groups[it].first to finder.kept(it) } else emptyMap()
        val all = next.flatMap { it.second }
        // Nobody has gone to them yet while the highlight is on the letters, so what turns up in front of the first is where they'd start.
        val to = if (!keep || finder.typing && from == 0) 0 else if (all.getOrNull(from)?.id == was) from else all.indexOfFirst { it.id == was }.takeIf { it >= 0 } ?: from
        groups = next
        val old = drawn
        cards = all
        look(old, looks)
        note = about
        finder.results(*IntArray(groups.size) { groups[it].second.size }, to = to, least = IntArray(groups.size) { if (groups[it].first in waiting) 1 else 0 }, kept = IntArray(groups.size) { kept[groups[it].first] ?: 0 })
        downs = FloatArray(finder.rows + 1).also { d -> if (along) groups.indices.forEach { g -> d[finder.line(g) + 1] = d[finder.line(g)] + shape(g).row } else for (l in 0 until finder.rows) d[l + 1] = d[l] + ROW }
        if (!keep) rails.clear()
        // It's on the same one, which has only been counted differently.
        val same = keep && count > 0 && all.getOrNull(finder.at)?.id == was
        if (same && from != finder.at) spot.snap(finder.at, finder.row)
        if (along && same && !(finder.typing && from == 0)) { slide(downs[finder.row] - height); along(kept); rails(jump = true); heat.to(if (finder.typing) 0f else 1f); invalidate() } else aim(jump = !keep)
    }
    private val count get() = cards.size

    /** What's above it has got taller or shorter by so much, so everything goes along with it and it looks as if nothing has. */
    private fun slide(by: Float) {
        if (by == 0f) return
        val goal = maxOf(0f, scroll.target + by)
        scroll.snap(maxOf(0f, scroll.value + by))
        scroll.to(goal)
    }

    /** And the same for what's in front of it in its own row, which has more or fewer in it than when they'd got [this far][kept]. */
    private fun along(kept: Map<String, Int>) {
        val g = finder.group(finder.at)
        val by = finder.kept(g) - (kept[groups[g].first] ?: return)
        val r = rails[groups[g].first]
        if (by == 0 || r == null) return
        r.first += by
        val to = r.at.target
        val step = by * shape(g).step
        r.at.snap(maxOf(0f, r.at.value + step))
        r.at.to(maxOf(0f, to + step))
    }

    /** Only these are drawn as cards. A record or a face is only its picture, and what it's called goes underneath. */
    private var drawn = emptyList<Card>()
    /** Where in those each of them is. */
    private var place = IntArray(0)
    private fun look(old: List<Card>, had: List<Look>) {
        place = IntArray(cards.size)
        var n = 0
        drawn = cards.filterIndexed { i, it -> (!along || shape(it) == Shape.FILM).also { on -> if (on) place[i] = n++ } }
        looks = art.looks(drawn, old, had)
    }

    /** The same title with something changed about it. */
    fun swap(card: Card) {
        if (!open && !aside || groups.isEmpty()) return
        set(groups.map { (name, list) -> name to list.map { if (it.id == card.id) card else it } }, note, keep = true)
    }

    /** The same titles, with something else to say about some of them. */
    fun mark(how: (List<Card>) -> List<Card>) {
        if (!open && !aside || groups.isEmpty()) return
        val next = groups.map { (name, list) -> name to how(list) }
        if (next != groups) set(next, note, keep = true)
    }

    fun letters() { finder.letters(); aim(false) }

    fun move(dir: Dir): Boolean = finder.move(dir).also { if (it) aim(false); if (!finder.typing) nearing() }

    /** Whether they're close enough to the end of what there is that it's time to have more. */
    private fun nearing() {
        if (count == 0) return
        val g = finder.group(finder.at)
        val (name, all) = groups[g]
        if (finder.at - finder.start(g) >= all.size - if (along) SOON else 3 * finder.columns) near(name)
    }

    private fun aim(jump: Boolean) {
        val down = if (along) (if (count == 0) 0f else downs[finder.row]).coerceIn(0f, maxOf(0f, downs.last() - DEEP))
            // Until they've gone to any of them it's from the top, whether or not there's anything there yet.
            else downs[if (finder.typing && finder.at == 0) 0 else (finder.row - 1).coerceIn(0, maxOf(0, finder.rows - 3))]
        if (jump) { spot.snap(finder.at, finder.row); scroll.snap(down) } else { spot.to(finder.at, finder.row); scroll.to(down) }
        heat.to(if (finder.typing) 0f else 1f)
        if (along) { slip.to(if (finder.typing) 0f else 1f); rails(jump) }
        invalidate()
    }

    // Along the rows of a search.

    /** What's in a row: how large each is, how far it is to the next, and from the top of one row to the top of whatever is under it. */
    private enum class Shape(val w: Float, val h: Float, val step: Float, val row: Float) { FILM(CardArt.W, CardArt.H, CardArt.W + 24f, 290f), TUNE(190f, 190f, 221f, 358f), FACE(190f, 190f, 221f, 358f), WORDS(250f, 72f, 270f, 152f) }
    private fun shape(card: Card) = when { card.kind == CardKind.MUSIC -> Shape.TUNE; card.id.startsWith(Cast.CARD) -> Shape.FACE; card.id.startsWith(Recent.ID) -> Shape.WORDS; else -> Shape.FILM }
    private fun shape(group: Int) = groups[group].let { (name, all) -> all.firstOrNull()?.let(::shape) ?: if (name == FILMS) Shape.FILM else Shape.TUNE }

    /** How far each row has gone along, by name: the first that's wholly on the screen, and how far that is. */
    private inner class Rail { var first = 0; val at = Glide(this@Browse, 0f, 170) }
    private val rails = HashMap<String, Rail>()
    /** From beside the letters to the whole width of the screen. */
    private val slip = Glide(this, 0f, 200)

    private fun rails(jump: Boolean) {
        val room = if (finder.typing) 1824f - BESIDE else 1824f - EDGE
        for (g in groups.indices) {
            val s = shape(g)
            val fits = ((room + s.step - s.w) / s.step).toInt()
            val n = groups[g].second.size
            val r = rails.getOrPut(groups[g].first) { Rail() }
            // With some of the next one to be seen, if there is one, and of the one before.
            val at = finder.kept(g)
            r.first = railStart(r.first, at, fits).coerceIn(0, maxOf(0, n - fits))
            if (jump && r.at.value == r.at.target) r.at.snap(r.first * s.step) else r.at.to(r.first * s.step)
        }
    }

    /** How far down each line is. Worked out once: there can be thousands of icons, and every one is asked after for each frame. */
    private var downs = FloatArray(1)
    /** How far down the screen the one that's picked will be when everything has stopped moving. */
    internal val perch: Float get() = TOP + downs[finder.row] - scroll.target

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) { visibility = INVISIBLE; if (!aside) { cards = emptyList(); drawn = emptyList(); groups = emptyList(); waiting = emptySet(); finder.results(0); downs = FloatArray(1); rails.clear(); trim() } }; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val all = if (a < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        Glass.screen(c)
        when (kind) {
            Kind.SEARCH -> {
                val p = slip.step()
                if (p < 1f) {
                    c.save(); c.translate(-760f * p, 0f); letters(c); c.restore()
                    meta.alpha = (255 * (1f - p)).toInt(); c.drawText(Kit.cut(note, meta, 1824f - BESIDE), BESIDE + (EDGE - BESIDE) * p, 116f, meta); meta.alpha = 255
                }
                rows(c, BESIDE + (EDGE - BESIDE) * p)
                if (p > 0f) bar(c, p)
            }
            Kind.ICONS -> { letters(c); about(c, BESIDE, 104f); grid(c, BESIDE) }
            Kind.COLLECTION -> { c.drawText(Kit.cut(text, head, 1000f), 92f, 124f, head); about(c, EDGE, 180f); grid(c, EDGE) }
        }
        c.restoreToCount(all)
        if (busy && open && ValueAnimator.areAnimatorsEnabled()) beat.after(BEAT - SystemClock.uptimeMillis() % BEAT)
    }

    /** What the highlighted one of a grid is, or how the search is going. */
    private fun about(c: Canvas, x0: Float, top: Float) {
        val card = picked
        val under = kind == Kind.ICONS
        if (card == null) return c.drawText(note, x0, top + if (under) 12f else 0f, meta)
        val name = Kit.cut(card.title, title, if (under) 700f else 900f)
        c.drawText(name, x0, top, title)
        val left = if (under) x0 else x0 + title.measureText(name) + 28f
        meta(c, card, left, if (under) top + 42f else top, if (under) 1060f else 1300f - title.measureText(name))
        hint.textAlign = Paint.Align.RIGHT
        Prompts.draw(c, if (Kit.young) Small.hint(card) else Holding.does(card, home = false), 1824f, if (under) top else 118f, hint)
    }

    private fun meta(c: Canvas, card: Card, x: Float, y: Float, room: Float) {
        val good = if (Kit.young) emptyList() else card.quality
        val said = Kit.cut(if (Kit.young) Small.about(card) else card.meta, meta, room - badges.width(good))
        c.drawText(said, x, y, meta)
        badges.draw(c, good, if (said.isEmpty()) x else x + meta.measureText(said) + 20f, y)
    }

    /** What was typed, and what the highlight is on, along the top where the letters were. */
    private fun bar(c: Canvas, p: Float) {
        val card = picked ?: cards.getOrNull(finder.at) ?: return
        val all = if (p < 1f) c.saveLayerAlpha(0f, 40f, 1920f, 160f, (255 * p).toInt()) else c.save()
        c.translate(160f * (1f - p), 0f)
        val words = Kit.cut(text.trim().ifEmpty { "Search" }, typed, 340f)
        val x = EDGE + 104f + typed.measureText(words)
        c.slab(EDGE, 56f, x, 128f, 36f, 36f, plate)
        icon.color = gold.color
        Icons.draw(c, "find", EDGE + 24f, 75f, 34f, icon)
        c.drawText(words, EDGE + 72f, 103f, typed)
        hint.textAlign = Paint.Align.RIGHT
        val does = if (Kit.young) Small.hint(card) else Holding.does(card, home = false)
        Prompts.draw(c, does, 1824f, 103f, hint)
        val room = 1824f - Prompts.width(does, hint) - 40f - x - 36f
        val told = if (Kit.young) Small.about(card) else card.meta
        c.drawText(Kit.cut(card.title, title, room), x + 36f, if (told.isEmpty() && card.quality.isEmpty()) 103f else 88f, title)
        meta(c, card, x + 36f, 126f, room)
        c.restoreToCount(all)
    }
    private val typed = Kit.text(Kit.display, 32f, Kit.TEXT)

    /** Three dots that light up in turn for as long as something is being looked for. A few times a second is plenty, and nothing to a slow TV. */
    private fun dots(c: Canvas, x: Float, y: Float) {
        val on = if (ValueAnimator.areAnimatorsEnabled()) (SystemClock.uptimeMillis() / BEAT % 3).toInt() else -1
        for (i in 0..2) { gold.alpha = if (on < 0 || i == on) 255 else 90; c.drawCircle(x + 6f + i * 19f, y, 6f, gold) }
        gold.alpha = 255
    }

    /** What a row is called, and how many are in it: all there are, or where in them the highlight is. */
    private fun heading(c: Canvas, group: Int, x: Float, y: Float) {
        val (name, all) = groups[group]
        c.drawText(name, x, y, called)
        val at = x + called.measureText(name) + 18f
        if (name in waiting && all.isEmpty()) { dots(c, at + 6f, y - 9f); c.drawText("Still searching", at + 72f, y, meta); return }
        if (shape(group) == Shape.WORDS) return
        val n = "${all.size}" + if (name in longer) "+" else ""
        val told = if (!finder.typing && finder.group(finder.at) == group) "${finder.at - finder.start(group) + 1} of $n" else n
        c.drawText(told, at, y, meta)
        // There's some of it, and more may be on its way.
        if (name in waiting) dots(c, at + meta.measureText(told) + 20f, y - 9f)
    }
    private val called = Kit.text(Kit.strong, 27f, Kit.TEXT)

    private fun rows(c: Canvas, x0: Float) {
        spot.step()
        val hot = heat.step()
        val down = scroll.step()
        val clip = c.save()
        // As far as the letters, and to the edge of the screen once they've gone.
        val edge = (x0 - EDGE) * (BESIDE - 60f) / (BESIDE - EDGE)
        c.clipRect(edge, TOP - 62f, 1920f, 1080f)
        frame++
        for (g in groups.indices) {
            val y = TOP + downs[finder.line(g)] - down
            val s = shape(g)
            if (y - 60f > 1080f || y + s.row < TOP) continue
            heading(c, g, x0, y - 26f)
            val all = groups[g].second
            val off = rails[groups[g].first]?.at?.step() ?: 0f
            val from = finder.start(g)
            // Only those that can be seen. There can be hundreds, and this is for every frame.
            val one = ((off - x0 + edge - s.w) / s.step).toInt().coerceAtLeast(0)
            val last = ((off + 1920f - x0) / s.step).toInt()
            if (all.isEmpty()) { for (i in 0..last) (x0 + i * s.step).let { x -> if (s == Shape.FACE || groups[g].first == "Artists") c.drawCircle(x + s.w / 2f, y + s.h / 2f, s.w / 2f, faint) else c.slab(x, y, x + s.w, y + s.h, 16f, 16f, faint) }; continue }
            var on = -1
            for (i in from + one..from + minOf(last, all.lastIndex)) {
                if (i == finder.at && !finder.typing) { on = i; continue }
                piece(c, s, i, x0 + (i - from) * s.step - off, y, if (finder.typing) 0f else spot.lift(i) * hot)
            }
            // Over the ones on either side, as it's a little larger.
            if (on >= 0) piece(c, s, on, x0 + (on - from) * s.step - off, y, hot)
        }
        c.restoreToCount(clip)
        // Going along hundreds, those that are long gone needn't be kept.
        if (covers.size > 60) covers.values.removeAll { it.frame != frame }
    }

    private fun piece(c: Canvas, s: Shape, i: Int, x: Float, y: Float, lit: Float) = when (s) {
        Shape.FILM -> art.draw(c, cards[i], looks[place[i]], x, y, lit)
        Shape.WORDS -> {
            c.slab(x, y, x + s.w, y + s.h, 36f, 36f, plate)
            if (lit > 0f) ring(c, x, y, s, 36f, lit)
            said.textAlign = Paint.Align.CENTER
            c.drawText(Kit.cut(cards[i].title, said, s.w - 48f), x + s.w / 2f, y + 46f, said)
        }
        Shape.TUNE, Shape.FACE -> tune(c, cards[i], s, x, y, lit)
    }
    private val said = Kit.text(Kit.strong, 27f, Kit.TEXT)

    /** A plain grid, as many across as there's room for. */
    private fun grid(c: Canvas, x0: Float) {
        spot.step()
        val hot = heat.step()
        val down = scroll.step()
        val clip = c.save()
        c.clipRect(x0 - 60f, TOP - 26f, 1920f, 1080f)
        val step = Shape.FILM.step
        val first = ((down - ROW) / ROW).toInt().coerceAtLeast(0) * finder.columns
        for (i in first until minOf(cards.size, first + finder.columns * 7)) {
            val y = TOP + downs[finder.row(i)] - down
            if (y > 1080f) break
            if (i != finder.at || finder.typing) art.draw(c, cards[i], looks[place[i]], x0 + finder.column(i) * step, y, spot.lift(i) * hot)
        }
        if (!finder.typing && finder.at in cards.indices) art.draw(c, cards[finder.at], looks[place[finder.at]], x0 + finder.column(finder.at) * step, TOP + downs[finder.row] - down, hot)
        c.restoreToCount(clip)
    }

    private class Kept(val cover: Cover) { var frame = 0 }
    private val covers = HashMap<String, Kept>()
    /** Counts them, to tell which pictures were in the last. */
    private var frame = 0
    private val name = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val what = Kit.text(Kit.body, 22f, Kit.MUTED)
    private val ring = Kit.ring(5f)
    private fun ring(c: Canvas, x: Float, y: Float, s: Shape, r: Float, lit: Float) { ring.tone = Kit.gold; ring.alpha = (255 * lit).toInt(); c.slab(x - 3f, y - 3f, x + s.w + 3f, y + s.h + 3f, r + 3f, r + 3f, ring) }

    /** A record, or a face: those are round, as are the people who make the records. */
    private fun tune(c: Canvas, card: Card, s: Shape, x: Float, y: Float, lit: Float) {
        val face = s == Shape.FACE
        val round = face || Hub.music.tune(card)?.kind == "artist"
        val r = if (round) s.w / 2f else 16f
        val k = covers.getOrPut(card.id) { Kept(Cover(this, initials = if (face) Actor("", card.title, "", "").initials else null)) }
        k.frame = frame
        k.cover.draw(c, card.art, x, y, s.w, r)
        if (lit > 0f) ring(c, x, y, s, r, lit)
        val align = if (round) Paint.Align.CENTER else Paint.Align.LEFT
        val at = if (round) x + s.w / 2f else x
        name.textAlign = align; what.textAlign = align
        c.drawText(Kit.cut(card.title, name, s.w + 14f), at, y + s.h + 40f, name)
        // What kind of thing it is the row says already.
        if (!round) c.drawText(Kit.cut(card.meta.substringAfter(" \u00b7 ", ""), what, s.w + 14f), at, y + s.h + 70f, what)
    }

    /** Something to try saying, under the letters, or empty. */
    var tip = ""

    private fun letters(c: Canvas) {
        val prompt = ear.orEmpty().ifEmpty { if (text.isNotEmpty()) "" else if (kind == Kind.ICONS) "Find an icon" else "Search" }
        if (prompt.isNotEmpty()) { head.tone = Kit.MUTED; c.drawText(prompt, 92f, 124f, head); head.tone = Kit.TEXT }
        else {
            // The end of what you typed is the part worth seeing.
            var shown = text
            while (shown.length > 1 && head.measureText(shown) > 560f) shown = shown.drop(1)
            c.drawText(shown, 92f, 124f, head)
            val x = 98f + head.measureText(shown)
            c.slab(x, 76f, x + 5f, 132f, 2f, 2f, gold)
        }
        // Level with what's beside them: how the search is going, or the name of what's picked, which is higher up.
        if (busy) dots(c, 674f, 107f)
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
            if (listening) (4f + 12f * loud.step()).let { r -> gold.alpha = 90; c.slab(x - r, y - r, x + w + r, y + TALL - 10f + r, 20f + r, 20f + r, gold); gold.alpha = 255 }
            c.slab(x, y, x + w, y + TALL - 10f, 20f, 20f, if (on) gold else plate)
            letter.tone = if (on) Kit.INK else Kit.TEXT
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
        if (tip.isNotEmpty()) Kit.wrap(tip, meta, 580f, 2).forEachIndexed { i, s -> c.drawText(s, 96f, TOP + (6 + (finder.keys.size - Finding.WIDE + 2) / 3) * TALL + 42f + i * 38f, meta) }
    }

    companion object {
        /** The row of what Silo has, which has its place from the start. */
        const val FILMS = "Films and shows"
        private const val BEAT = 300L
        private const val TOP = 214f
        private const val ROW = CardArt.H + 26f
        private const val KEY = 98f
        private const val TALL = 84f
        /** Where they start beside the letters, and without them. */
        private const val BESIDE = 750f
        private const val EDGE = 96f
        /** How much of the screen the rows have, from the first picture down. */
        private const val DEEP = 1080f - TOP
        /** This many from the end it's time for more. */
        private const val SOON = 6
        private const val START = "Films and shows on Silo"
        /** What a search looks through, for whoever is watching. */
        fun start(live: Boolean, games: Boolean, apps: Boolean, people: Boolean = false, music: Boolean = false): String {
            val also = listOfNotNull("who\u2019s in them".takeIf { people }, "music".takeIf { music }, "your channels".takeIf { live }, "your games".takeIf { games }, "your apps".takeIf { apps })
            return START + if (also.isEmpty()) "" else also.dropLast(1).joinToString("") { ", $it" } + " and " + also.last()
        }
    }
}
