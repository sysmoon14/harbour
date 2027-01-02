package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import dev.sysmoon.harbour.core.About
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Episode
import dev.sysmoon.harbour.core.Extra
import dev.sysmoon.harbour.core.Recaps
import dev.sysmoon.harbour.core.Series
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.core.Tastes
import dev.sysmoon.harbour.play.Still
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A film or a show before it plays: what it is, who's in it, what comes with it, and what else is like it. It's one page.
 * The top has the picture to itself, with what can be done along the bottom of it, and further down the picture dims and
 * the rows go by over it. It is up at once with what the card already said, and the rest arrives in place.
 */
class DetailsPage(context: Context, private val pictures: Pictures, private val picture: (String) -> Bitmap?, private val missing: (String) -> Boolean) : Layer(context) {
    /** The rows there can be, in order: how large what's in them is, how many fit, and how far it is to the next. */
    enum class Kind(val title: String, val w: Float, val h: Float, val gap: Float, val shown: Int, val tall: Float) {
        EPISODES("Episodes", 414f, 233f, 24f, 4, 656f),
        PEOPLE("Cast & crew", 214f, 250f, 28f, 7, 460f),
        BOX("Box set", 414f, 233f, 24f, 4, 460f),
        EXTRAS("Extras", 414f, 233f, 24f, 4, 460f),
        ALIKE("More like this", 414f, 233f, 24f, 4, 460f),
        DETAILS("Details", 414f, 104f, 14f, 6, 460f),
    }

    /** What can be done from the top. [id] says which it is to whoever is asked to do it. A [quiet] one is only its icon until the highlight is on it, and [on] fills that in. */
    data class Button(val id: String, val label: String, val icon: String, val quiet: Boolean = false, val on: Boolean = false)

    /** Whatever the highlight is on. */
    sealed interface Pick {
        data class Do(val id: String) : Pick
        data class Watch(val episode: Episode) : Pick
        data class Person(val who: Actor) : Pick
        data class Look(val extra: Extra) : Pick
        data class Title(val card: Card) : Pick
        data class Take(val file: String) : Pick
        data object Seasons : Pick
    }

    /** One title's page, and where they are on it. */
    inner class Sheet internal constructor(val card: Card) {
        /** It's on the gaming PC rather than in Silo. */
        val game = card.kind == CardKind.GAME
        val show = !game && card.silo?.type != "movie"
        /** What Silo said about it. Null until it has, or if it didn't. */
        var about: About? = null
        /** Silo has answered, or isn't going to. */
        var told = false
        /** When it's to be deleted, if it is. */
        var going = ""
        var buttons = emptyList<Button>()
        var seasons = emptyList<Series>()
        var season: Series? = null
        /** Null while they're on their way. */
        var episodes: List<Episode>? = null
        /** How whoever is looking likes them shown. */
        var tastes = Tastes()
        /** Those after them that aren't here yet, and which asking that was for. */
        var coming = emptyList<Episode>()
        var awaited = ""
        /** Instead of the episodes, why there aren't any. */
        var note = ""
        var alike = emptyList<Card>()
        /** The other films it goes with, and what they're called together. */
        var box = emptyList<Card>()
        var boxed = ""
        /** What they're about to give it, in half stars, while they choose. */
        var stars: Int? = null
        /** What plays from the top. Null while that isn't known, or if nothing does. */
        var play: Card? = null
        /** The episode that is, once there's more of it than its card. */
        var next: Episode? = null
        /** What there is to go over before that, and which it was when Silo was last asked. */
        var recaps: Recaps? = null
        var recalls = ""
        /** Silo has answered, or has had long enough to. */
        var recalled = false
        /** The copy that's to play, and whether they've chosen it. */
        var file = ""
        var took = false
        /** It has as good a picture as there is, or one's on its way. If not, whether it has been looked for here. */
        var sharp = false
        var searched = false
        /** Silo has said which series there are, or isn't going to. */
        var counted = false
        /** How often it has been marked from here. What was asked for before that is out of date. */
        var marks = 0
        /** How often Silo has been asked about it, and about its episodes. It can be asked again before it has answered, and then only the last time counts. */
        var loads = 0
        var lists = 0

        internal var picture: Bitmap? = null
        internal var wears = card
        internal var at = 0
        /** The row the highlight is in, or null at the top. */
        internal var focus: Kind? = null
        /** On which series it is, over the episodes. */
        internal var over = false
        internal val all = Kind.entries.associateWith { Band(it) }
        internal var bands = emptyList<Band>()
        internal var name = emptyList<String>()
        internal var size = 92f
        internal var words = emptyList<String>()
        internal val people get() = about?.run { cast + crew }.orEmpty()
        internal val copies get() = about?.copies.orEmpty()
        internal val parts get() = episodes.orEmpty() + coming
        internal val picks get() = copies.size > 1
        /** The details fit on the screen under the row before them, so they needn't be gone down to. */
        internal val shared get() = bands.size > 1 && bands.last().kind == Kind.DETAILS && bands[bands.size - 2].let { it.kind != Kind.EPISODES && !it.upright } && copies.size <= 2
        internal fun band(k: Kind) = all.getValue(k)
        internal fun drop() = all.values.forEach { it.drop() }
        internal fun stops() = bands.filter { it.kind != Kind.DETAILS || picks || !shared }
        internal fun away(k: Kind?): Float = if (k == null) 0f else (if (k == Kind.DETAILS && shared) bands[bands.size - 2] else band(k)).top - HEAD
    }

    /** A row of things that go by sideways. */
    internal inner class Band(val kind: Kind) {
        /** What's in it is shown as posters, so it's a different shape. */
        var upright = false
        val w get() = if (upright) 268f else kind.w
        val h get() = if (upright) 402f else kind.h
        val shown get() = if (upright) 6 else kind.shown
        val tall get() = kind.tall - kind.h + h
        /** Where its name stands on the page. */
        var top = 0f
        var at = 0
            private set
        var count = 0
            private set
        /** How many at the front stand apart from the rest. */
        private var split = 0
        private var start = 0
        private val spot = Glide(this@DetailsPage, 0f, 130)
        private val scroll = Glide(this@DetailsPage, 0f, 150)
        /** Whether the highlight is in it. */
        val heat = Glide(this@DetailsPage, 0f, 110)
        val seen = Glide(this@DetailsPage, 1f, 200)
        private val stills = ArrayList<Still>()
        private val since = ArrayList<Long>()

        fun fill(n: Int, apart: Int = 0, posters: Boolean = false) {
            if (n == count && apart == split && posters == upright) return
            if (posters != upright) { upright = posters; drop() }
            count = n
            split = apart
            while (stills.size < n) { stills += Still(if (kind == Kind.PEOPLE) .12f else .5f); since += 0L }
            go(at, jump = true)
        }

        private fun rest(i: Int) = i * (w + kind.gap) + if (split in 1..i) APART else 0f

        /** [first] is the one to have at the left. */
        fun go(to: Int, jump: Boolean = false, first: Int = -1) {
            at = to.coerceIn(0, maxOf(0, count - 1))
            start = (if (first >= 0) first else railStart(start, at, shown)).coerceIn(0, maxOf(0, count - shown))
            if (jump) { spot.snap(at.toFloat()); scroll.snap(rest(start)) } else { spot.to(at.toFloat()); scroll.to(rest(start)) }
        }

        /** Lets go of its pictures. Any that are drawn again are asked for again. */
        fun drop() { for (i in stills.indices) { stills[i] = Still(if (kind == Kind.PEOPLE) .12f else .5f); since[i] = 0L } }

        fun move(right: Boolean): Boolean {
            val was = at
            go(at + if (right) 1 else -1)
            return at != was
        }

        /** The highlighted one last, as it's larger. */
        fun row(c: Canvas, y: Float, draw: (Int, Float) -> Unit) {
            val x0 = 96f - scroll.step()
            val s = spot.step()
            val hot = heat.step()
            if (split > 0) (x0 + rest(split) - kind.gap - 2f).let { c.drawRect(it, y, it + 2f, y + h, divide) }
            for (i in (if (count == 0) BLANKS else count) - 1 downTo 0) if (i != at) one(c, x0 + rest(i), y, i, hot * lift(i, s), draw)
            one(c, x0 + rest(at), y, at, hot * lift(at, s), draw)
        }
        private fun lift(i: Int, s: Float) = if (count == 0) 0f else (1f - abs(i - s)).coerceIn(0f, 1f)

        private fun one(c: Canvas, x: Float, y: Float, i: Int, lift: Float, draw: (Int, Float) -> Unit) {
            if (x > 1920f || x + w < 0f) return
            c.save()
            c.translate(x, y)
            if (lift > 0f) (1f + .03f * lift).let { c.scale(it, it, w / 2f, h / 2f) }
            draw(i, lift)
            c.restore()
        }

        /** The picture at [url], coming in gently the first time. False until it's there. */
        fun still(c: Canvas, i: Int, url: String, r: Float, lift: Float): Boolean {
            val b = if (i < count && url.isNotEmpty()) picture(url) else null
            if (i < count) { if (b == null) since[i] = 0L else if (since[i] == 0L) since[i] = SystemClock.uptimeMillis() }
            val a = if (b == null) 0f else ((SystemClock.uptimeMillis() - since[i]) / 140f).coerceIn(0f, 1f)
            if (a < 1f) c.slab(0f, 0f, w, h, r, r, blank)
            if (b != null) { stills[i].draw(c, b, w, h, r, a); if (a < 1f) postInvalidateOnAnimation() }
            return b != null
        }

        fun ring(c: Canvas, r: Float, lift: Float) {
            if (lift <= 0f) return
            ring.alpha = (255 * lift).toInt()
            c.slab(-3f, -3f, w + 3f, h + 3f, r + 3f, r + 3f, ring)
        }
    }

    var open = false
        private set
    /** The way back: each came from the one before it. */
    private val sheets = ArrayList<Sheet>()
    val now: Sheet? get() = sheets.lastOrNull()
    /** Something else has the bottom of the screen, so the rows down there make way for it. */
    var aside = false
        set(v) { if (field != v) { field = v; aim() } }
    /** Runs when it has covered the screen, and again as it starts to clear. */
    var covering: (Boolean) -> Unit = {}
    private var covered = false
    private var openedAt = 0L

    private val shade = Glide(this, 0f, 150, fades = true)
    /** From one title to another. */
    private val turn = Glide(this, 1f, 180, fades = true)
    /** Away from the top, where the picture is for looking at. */
    private val deep = Glide(this, 0f, 260, fades = true)
    private val slide = Glide(this, 0f, 280)
    private val along = Glide(this, 0f, 150)
    /** The picture on its way in, and what's there meanwhile. */
    private val clear = Glide(this, 1f, 240, fades = true)
    private var under: Bitmap? = null

    private val title = Kit.text(Kit.display, 92f, Kit.TEXT, -2.5f)
    private val meta = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val gone = Kit.text(Kit.strong, 28f, Kit.GOLD)
    private val words = Kit.text(Kit.body, 28f, SOFT)
    private val button = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val head = Kit.text(Kit.display, 36f, Kit.TEXT)
    private val small = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val brief = Kit.text(Kit.body, 26f, SOFT)
    private val which = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val called = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val line = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val label = Kit.text(Kit.strong, 24f, Kit.MUTED)
    private val fact = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val came = Kit.text(Kit.strong, 26f, Kit.MUTED)
    private val initials = Kit.text(Kit.display, 64f, 0x9EFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER }
    private val badges = Badges()

    private val plate = Kit.fill(0x2EFFFFFF)
    private val brim = Kit.stroke(0x24FFFFFF, 1.5f)
    private val gold = Kit.fill(Kit.gold)
    private val star = Kit.stroke(Kit.gold, 2.6f)
    private val pen = Kit.stroke(Kit.TEXT, 2.8f)
    private val tick = Kit.stroke(Kit.ink, 2.8f)
    private val ring = Kit.ring(6f, Kit.gold)
    private val blank = Kit.fill(0xFF1B2F4A.toInt())
    private val divide = Kit.fill(0x47FFFFFF)
    private val track = Kit.fill(0x66FFFFFF)
    private val dark = Kit.fill(0xB8060B14.toInt())
    private val solid = Kit.fill(Kit.TEXT)
    private val filled = Kit.fill(Kit.gold)
    /** Over one that isn't here yet. */
    private val away = Kit.fill(0xA60B1422.toInt())
    private val grey = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) }) }
    private val whenOn = Pill()
    internal val triangle = Path().apply { moveTo(-7.5f, -11.5f); lineTo(12f, 0f); lineTo(-7.5f, 11.5f); close() }

    private val ground = Kit.fill(0xFF070D17.toInt())
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val across by Fitted { Paint().apply { shader = LinearGradient(0f, 0f, 1920f, 0f, intArrayOf(Kit.tone(0xEB04080F.toInt()), Kit.tone(0xB304080F.toInt()), Kit.tone(0x1F04080F), Kit.tone(0x0004080F)), floatArrayOf(0f, .36f, .7f, 1f), Shader.TileMode.CLAMP) } }
    private val foot by Fitted { Paint().apply { shader = LinearGradient(0f, 648f, 0f, 1080f, intArrayOf(Kit.tone(0x0004080F), Kit.tone(0xD904080F.toInt()), Kit.tone(0xF204080F.toInt())), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP) } }
    private val dim by Fitted { Paint().apply { shader = LinearGradient(0f, 0f, 0f, 1080f, intArrayOf(Kit.tone(0xE604080F.toInt()), Kit.tone(0xCC04080F.toInt()), Kit.tone(0xDB04080F.toInt())), floatArrayOf(0f, .3f, 1f), Shader.TileMode.CLAMP) } }
    private val whole = RectF(0f, 0f, 1920f, 1080f)
    private val place = RectF()
    private val from = Rect()

    /** Another skin has a look of its own for the top of it. */
    private var look: TitleLook? = null
    internal val before get() = under
    internal fun coming() = clear.value
    internal fun lettering(s: Sheet) = pictures.lettering(s.wears)
    /** Its lettering is nearly here, so writing its name out first would only flash. */
    internal fun waits(s: Sheet): Boolean {
        val wait = 350 - (SystemClock.uptimeMillis() - openedAt)
        return (pictures.coming(s.wears) && wait > 0).also { if (it) postInvalidateDelayed(wait) }
    }

    init { visibility = INVISIBLE }

    override fun dress() {
        look = TitleLook.of(Kit.skin.plan, this, pictures)
        sheets.forEach(::lay)
        for (p in listOf(gold, star, ring)) p.tone = Kit.gold
        tick.tone = Kit.ink
        invalidate()
    }

    /** Opens [card]'s page, over whichever is open already. [behind] is a picture of it that's here now. */
    fun open(card: Card, behind: Bitmap?): Sheet {
        if (!open) sheets.clear()
        val was = now
        // Back can be a long way, and their pictures are large. Only the nearest is kept.
        sheets.dropLast(1).forEach { it.picture = null; it.drop() }
        return Sheet(card).also {
            it.picture = behind
            sheets += it
            arrive(was?.picture)
        }
    }

    fun has(s: Sheet) = open && s in sheets

    /** Nobody can see it, and something else needs the room. What's behind it stays, as that's the slowest to have again. */
    fun trim() { sheets.forEach { it.drop() }; sheets.dropLast(1).forEach { it.picture = null } }

    private fun arrive(was: Bitmap?) {
        openedAt = SystemClock.uptimeMillis()
        aside = false
        val first = !open
        open = true
        visibility = VISIBLE
        shade.to(1f)
        under = was
        clear.snap(if (first) 1f else 0f)
        clear.to(1f)
        turn.snap(if (first) 1f else 0f)
        turn.to(1f)
        lay(now!!)
        aim(jump = true)
    }

    /** A better picture of it. */
    fun picture(s: Sheet, b: Bitmap) {
        if (!has(s)) return
        if (s === now) { under = s.picture; clear.snap(0f); clear.to(1f) }
        s.picture = b
    }
    /** Whether it has lost its picture since it was last looked at. */
    fun bare(s: Sheet) = s.picture == null

    /** Something about [s] is known that wasn't. The highlight stays with whatever it was on. */
    fun lay(s: Sheet) {
        val a = s.about
        s.wears = s.card.copy(logo = a?.logo?.ifEmpty { null } ?: s.card.logo)
        val name = a?.title?.ifEmpty { null } ?: s.card.title
        title.textSize = 92f
        if (title.measureText(name) > WIDE) title.textSize = 72f
        s.size = title.textSize
        s.name = Kit.wrap(name, title, WIDE, 2)
        s.words = Kit.wrap(a?.overview.orEmpty(), words, 1010f, 4)

        s.band(Kind.EPISODES).fill(s.parts.size)
        fun posters(all: List<Card>) = look?.posters == true && all.isNotEmpty() && all.all { it.tall.isNotEmpty() }
        s.band(Kind.BOX).fill(s.box.size, posters = posters(s.box))
        s.band(Kind.PEOPLE).fill(s.people.size, a?.cast?.size?.takeIf { it < s.people.size } ?: 0)
        s.band(Kind.EXTRAS).fill(a?.extras?.size ?: 0)
        s.band(Kind.ALIKE).fill(s.alike.size, posters = posters(s.alike))
        s.band(Kind.DETAILS).fill(if (s.picks) s.copies.size.coerceAtMost(Kind.DETAILS.shown) else 0)
        s.bands = s.all.values.filter { b ->
            when (b.kind) {
                Kind.EPISODES -> s.show && (s.episodes == null || s.parts.isNotEmpty() || s.note.isNotEmpty() || s.seasons.size > 1)
                // There nearly always are some, so there are places for them until it's known.
                Kind.PEOPLE -> s.people.isNotEmpty() || !s.told && !s.show && !s.game
                // How it was made and sent isn't what a child came to see.
                Kind.DETAILS -> a != null && !Kit.young && (s.copies.isNotEmpty() || a.lines.isNotEmpty())
                else -> b.count > 0
            }
        }
        var y = look?.first ?: FIRST
        for (b in s.bands) { b.top = y; y += b.tall }
        val kept = s.stops().any { it.kind == s.focus }
        if (!kept) s.focus = null
        if (s.focus != Kind.EPISODES || s.seasons.size < 2) s.over = false
        if (s === now) aim(jump = s.focus != null)
        invalidate()
    }

    /** What can be done from the top. The highlight stays on the same one, wherever that has got to. */
    fun buttons(s: Sheet, next: List<Button>) {
        val on = s.buttons.getOrNull(s.at)?.id
        s.buttons = next
        s.at = next.indexOfFirst { it.id == on }.let { if (it < 0) s.at.coerceIn(0, maxOf(0, next.lastIndex)) else it }
        invalidate()
    }

    /** Puts the highlight on one of the episodes, with the one before it in sight. */
    fun episode(s: Sheet, i: Int) { s.band(Kind.EPISODES).go(i, jump = true, first = maxOf(0, i - 1)); invalidate() }
    /** Whether they've gone down to the episodes, where nothing should move by itself. */
    fun among(s: Sheet) = s.focus == Kind.EPISODES

    /** Up to the top, or back to the title they came from. False when there's nowhere to go back to but home. */
    fun back(): Boolean {
        val s = now ?: return false
        if (s.focus != null) { s.focus = null; s.over = false; s.at = 0; aim(); return true }
        if (sheets.size < 2) return false
        sheets.removeAt(sheets.lastIndex)
        arrive(s.picture)
        return true
    }

    fun close() {
        if (!open) return
        open = false
        if (covered) { covered = false; covering(false) }
        shade.to(0f)
        invalidate()
    }

    /** The stars change by a half, from none to five. */
    fun star(right: Boolean) { val s = now ?: return; s.stars = ((s.stars ?: return) + if (right) 1 else -1).coerceIn(0, 10); invalidate() }

    override val spoken: String get() = now?.let { s -> aloud(s.card.title, when (val p = pick) {
        is Pick.Do -> s.buttons.getOrNull(s.at)?.label
        is Pick.Watch -> aloud("Episode ${p.episode.number}", p.episode.title)
        is Pick.Person -> aloud(p.who.name, p.who.part)
        is Pick.Look -> p.extra.title
        is Pick.Title -> p.card.title
        is Pick.Take -> "Another copy of it"
        Pick.Seasons -> "Seasons"
        null -> null
    }) }.orEmpty()

    val pick: Pick? get() {
        val s = now ?: return null
        val i = s.focus?.let { s.band(it).at } ?: return s.buttons.getOrNull(s.at)?.let { Pick.Do(it.id) }
        return when (s.focus!!) {
            Kind.EPISODES -> if (s.over) Pick.Seasons else s.parts.getOrNull(i)?.let(Pick::Watch)
            Kind.PEOPLE -> s.people.getOrNull(i)?.let(Pick::Person)
            Kind.EXTRAS -> s.about?.extras?.getOrNull(i)?.let(Pick::Look)
            Kind.BOX -> s.box.getOrNull(i)?.let(Pick::Title)
            Kind.ALIKE -> s.alike.getOrNull(i)?.let(Pick::Title)
            Kind.DETAILS -> if (s.picks) s.copies.getOrNull(i)?.let { Pick.Take(it.file) } else null
        }
    }

    fun move(dir: Dir): Boolean {
        val s = now ?: return false
        val stops = s.stops()
        val f = s.focus
        val i = stops.indexOfFirst { it.kind == f }
        val sideways = dir == Dir.LEFT || dir == Dir.RIGHT
        val moved = when {
            f == null && look?.upright == true -> when (dir) {
                Dir.LEFT -> false
                Dir.RIGHT -> stops.isNotEmpty().also { if (it) s.focus = stops[0].kind }
                else -> (s.at + if (dir == Dir.DOWN) 1 else -1).let { to -> if (to in s.buttons.indices) { s.at = to; true } else (dir == Dir.DOWN && stops.isNotEmpty()).also { if (it) s.focus = stops[0].kind } }
            }
            f == null && sideways -> (s.at + if (dir == Dir.RIGHT) 1 else -1).let { to -> (to in s.buttons.indices).also { if (it) s.at = to } }
            f == null -> if (dir == Dir.DOWN && stops.isNotEmpty()) { s.focus = stops[0].kind; true } else false
            s.over -> when (dir) { Dir.DOWN -> { s.over = false; true }; Dir.UP -> { s.over = false; s.focus = null; true }; else -> false }
            // The copies are one above another.
            f == Kind.DETAILS -> if (sideways) false else s.band(f).move(dir == Dir.DOWN) || dir == Dir.UP && up(s, stops, i)
            sideways -> s.band(f).move(dir == Dir.RIGHT)
            dir == Dir.DOWN -> if (i < stops.lastIndex) { s.focus = stops[i + 1].kind; true } else false
            // Which series it is stands over the episodes, so that's what's above them.
            f == Kind.EPISODES && s.seasons.size > 1 -> { s.over = true; true }
            else -> up(s, stops, i)
        }
        if (moved) aim()
        return moved
    }

    private fun up(s: Sheet, stops: List<Band>, i: Int): Boolean { s.focus = stops.getOrNull(i - 1)?.kind; return true }

    /** Sends everything to where it belongs, now that the highlight is where it is. */
    private fun aim(jump: Boolean = false) {
        val s = now ?: return
        fun Glide.send(to: Float) = if (jump) snap(to) else to(to)
        deep.send(if (s.focus == null) 0f else 1f)
        slide.send(s.away(s.focus))
        val on = s.bands.indexOfFirst { it.kind == s.focus }
        val first = if (s.focus == Kind.DETAILS && s.shared) on - 1 else on
        s.bands.forEachIndexed { i, b ->
            b.heat.send(if (i == on && !s.over && !aside) 1f else 0f)
            b.seen.send(if (i >= first && !(aside && i > on)) 1f else 0f)
        }
        invalidate()
    }

    override fun paint(c: Canvas) {
        val a = shade.step()
        if (a <= 0f) { if (!open) { visibility = INVISIBLE; sheets.clear(); under = null; drop() }; return }
        if (a >= 1f && open && !covered) { covered = true; post { if (covered) covering(true) } }
        val s = now ?: return
        val all = if (a < 1f) c.saveLayerAlpha(whole, (255 * a).toInt()) else c.save()
        val d = deep.step()
        val y = slide.step()
        look?.let { if (clear.step() >= 1f) under = null; it.ground(c, s, d) } ?: behind(c, s, d)
        val t = turn.step()
        val sheet = if (t < 1f) c.saveLayerAlpha(whole, (255 * t).toInt()) else c.save()
        if (d < 1f) {
            val top = if (d > 0f) c.saveLayerAlpha(whole, (255 * (1f - d)).toInt()) else c.save()
            c.translate(0f, -y)
            look?.top(c, s) ?: top(c, s)
            c.restoreToCount(top)
        }
        for (b in s.bands) band(c, s, b, b.top - y)
        if (d > 0f) corner(c, s, d)
        c.restoreToCount(sheet)
        c.restoreToCount(all)
    }

    private fun behind(c: Canvas, s: Sheet, d: Float) {
        val seen = clear.step()
        val b = s.picture
        val u = under
        if (seen >= 1f) under = null
        if (b == null || seen < 1f) {
            c.drawRect(whole, ground)
            if (u != null) fill(c, u, if (b == null) 255 - (255 * seen).toInt() else 255)
            if (b != null) fill(c, b, (255 * seen).toInt())
            shaded(c)
        } else if (!still(c, b)) { fill(c, b, 255); shaded(c) }
        if (d > 0f) { dim.alpha = (255 * d).toInt(); c.drawRect(whole, dim) }
    }

    private fun shaded(c: Canvas) {
        c.drawRect(whole, across)
        c.drawRect(0f, 648f, 1920f, 1080f, foot)
    }

    /**
     * The picture with its shading on, which the graphics chip keeps as a picture of its own. Everything on the page goes by in front
     * of it, and working it all out again for every frame of that is more than some TVs can do sixty times a second: see [Scrim].
     */
    private val kept = if (Build.VERSION.SDK_INT >= 29) RenderNode("behind").apply { setUseCompositingLayer(true, null) } else null
    private var holds: Bitmap? = null

    /** Draws [b] from what's kept, once it has finished arriving. False where nothing can be. */
    private fun still(c: Canvas, b: Bitmap): Boolean {
        if (Build.VERSION.SDK_INT < 29 || kept == null || !c.isHardwareAccelerated) return false
        // Android lets go of it while something else is in front.
        if (holds !== b || !kept.hasDisplayList()) {
            kept.setPosition(0, 0, ceil(1920f * k).toInt(), ceil(1080f * k).toInt())
            val on = kept.beginRecording()
            try { on.scale(k, k); fill(on, b, 255); shaded(on) } finally { kept.endRecording() }
            holds = b
        }
        c.save()
        c.scale(1f / k, 1f / k)
        c.drawRenderNode(kept)
        c.restore()
        return true
    }

    /** Nobody is looking at it any more, and it's as large as the screen. */
    private fun drop() {
        holds = null
        if (Build.VERSION.SDK_INT >= 29) kept?.discardDisplayList()
    }

    /** Fills the screen, losing what hangs over. */
    private fun fill(c: Canvas, b: Bitmap, alpha: Int) {
        val s = maxOf(1920f / b.width, 1080f / b.height)
        val w = (1920f / s).toInt()
        val h = (1080f / s).toInt()
        from.set((b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2)
        smooth.alpha = alpha
        c.drawBitmap(b, from, whole, smooth)
    }

    private fun top(c: Canvas, s: Sheet) {
        val logo = pictures.lettering(s.wears)
        val wait = 350 - (SystemClock.uptimeMillis() - openedAt)
        if (logo != null) {
            place.set(96f, NAME - logo.height, 96f + logo.width, NAME)
            smooth.alpha = 255
            c.drawBitmap(logo, null, place, smooth)
        } else if (pictures.coming(s.wears) && wait > 0) postInvalidateDelayed(wait)
        else {
            title.textSize = s.size
            s.name.asReversed().forEachIndexed { up, it -> c.drawText(it, 92f, NAME - up * s.size * 1.02f, title) }
        }
        val a = s.about
        val said = Kit.cut(a?.facts()?.ifEmpty { null } ?: s.card.meta, meta, 1200f)
        var x = 96f
        if (said.isNotEmpty()) { c.drawText(said, x, 540f, meta); x += meta.measureText(said) + 22f }
        val score = a?.score.orEmpty()
        if (score.isNotEmpty()) {
            Icons.draw(c, "star", x, 515f, 28f, star)
            c.drawText(score, x + 36f, 540f, meta)
            x += 36f + meta.measureText(score) + 20f
        }
        val good = a?.quality?.ifEmpty { null } ?: s.card.quality
        badges.draw(c, good, x, 540f)
        if (s.going.isNotEmpty()) c.drawText(s.going, x + badges.width(good), 540f, gone)
        s.words.forEachIndexed { i, it -> c.drawText(it, 96f, 604f + i * 42f, words) }
        x = 96f
        // They close up a little when there are so many that the last would be too near the edge.
        fun hot(i: Int) = i == s.at && s.focus == null
        // There's always room for one of the quiet ones to say what it is, so that nothing moves when it does.
        val more = s.buttons.filter { it.quiet }.maxOfOrNull { (if (it.id == RATE) maxOf(STARS, wide(it, true)) else wide(it, true)) - wide(it, false) } ?: 0f
        val gap = ((1824f - 96f - more - s.buttons.sumOf { wide(it, false).toDouble() }.toFloat()) / (s.buttons.size - 1).coerceAtLeast(1)).coerceIn(8f, 20f)
        fun wide(i: Int) = if (hot(i) && s.stars != null) STARS else wide(s.buttons[i], hot(i))
        // With all there can be, that's more than fits, so the row goes along with the highlight.
        along.to(if (s.focus != null || s.buttons.isEmpty()) 0f else maxOf(0f, 96f + (0..s.at).sumOf { wide(it).toDouble() }.toFloat() + s.at * gap - 1824f))
        x -= along.step()
        s.buttons.forEachIndexed { i, b -> val n = s.stars; x += (if (n != null && hot(i)) stars(c, n, x, 768f) else button(c, b, x, 768f, hot(i))) + gap }
    }

    private fun wide(b: Button, hot: Boolean) = if (b.label.isEmpty() || b.quiet && !hot) 80f else 112f + button.measureText(b.label)

    /** Five of them to fill in, a half at a time, and how. */
    private fun stars(c: Canvas, n: Int, x: Float, y: Float): Float {
        c.slab(x, y, x + STARS, y + 80f, 40f, 40f, gold)
        pen.tone = Kit.ink
        filled.tone = Kit.ink
        for (i in 0 until 5) {
            val at = x + 32f + i * 46f
            val much = (n - i * 2).coerceIn(0, 2) / 2f
            if (much > 0f) { c.save(); c.clipRect(at, y, at + 38f * much, y + 80f); Icons.draw(c, "star", at, y + 21f, 38f, filled); c.restore() }
            Icons.draw(c, "star", at, y + 21f, 38f, pen)
        }
        val does = "[Left][Right] Stars   [OK] Save"
        Prompts.draw(c, does, minOf(x + 8f, 1824f - Prompts.width(does, brief)), y + 122f, brief)
        return STARS
    }

    private fun button(c: Canvas, b: Button, x: Float, y: Float, hot: Boolean): Float {
        val bare = b.label.isEmpty() || b.quiet && !hot
        val w = wide(b, hot)
        c.slab(x, y, x + w, y + 80f, 40f, 40f, if (hot) gold else plate)
        if (!hot) c.slab(x + 1f, y + 1f, x + w - 1f, y + 79f, 39f, 39f, brim)
        val ink = if (hot) Kit.ink else Kit.TEXT
        button.tone = ink
        pen.tone = ink
        if (b.icon == PLAY) { solid.tone = ink; arrow(c, x + 46f, y + 40f) }
        else {
            val (at, size) = if (bare) 23f to 34f else 32f to 28f
            if (b.on) { filled.tone = if (hot) ink else Kit.gold; pen.color = filled.color; Icons.draw(c, b.icon, x + at, y + 40f - size / 2, size, filled) }
            Icons.draw(c, b.icon, x + at, y + 40f - size / 2, size, pen)
        }
        if (!bare) c.drawText(b.label, x + 74f, y + 51f, button)
        return w
    }

    private fun arrow(c: Canvas, x: Float, y: Float) { c.translate(x, y); c.drawPath(triangle, solid); c.translate(-x, -y) }

    /** What it is, small and out of the way, for as long as they're further down. */
    private fun corner(c: Canvas, s: Sheet, d: Float) {
        val all = if (d < 1f) c.saveLayerAlpha(0f, 40f, 1920f, 140f, (255 * d).toInt()) else c.save()
        val logo = pictures.lettering(s.wears)
        var x = 96f
        if (logo != null) {
            val k = minOf(320f / logo.width, 60f / logo.height)
            place.set(x, 92f - logo.height * k / 2, x + logo.width * k, 92f + logo.height * k / 2)
            smooth.alpha = 255
            c.drawBitmap(logo, null, place, smooth)
            x = place.right
        } else Kit.cut(s.about?.title ?: s.card.title, small, 900f).let { c.drawText(it, x, 107f, small); x += small.measureText(it) }
        s.about?.let { c.drawText(it.facts(brief = true), x + 28f, 101f, brief) }
        val does = if ((s.focus == Kind.EPISODES || s.focus == Kind.ALIKE || s.focus == Kind.BOX) && (pick as? Pick.Watch)?.episode?.here != false) MORE else BACK
        if (!aside) Prompts.draw(c, does, 1824f - Prompts.width(does, brief), 101f, brief)
        c.restoreToCount(all)
    }

    private fun band(c: Canvas, s: Sheet, b: Band, y: Float) {
        val v = b.seen.step()
        if (v <= 0f || y > 1120f || y + b.tall < 0f) return
        val all = if (v < 1f) c.saveLayerAlpha(0f, y - 60f, 1920f, minOf(1080f, y + b.tall), (255 * v).toInt()) else c.save()
        look?.let { it.under(c, y, b.tall); if (it.edge < 1920f) c.clipRect(1920f - it.edge, 0f, it.edge, 1080f) }
        c.drawText(if (b.kind == Kind.BOX && s.boxed.isNotEmpty()) Kit.cut(s.boxed, head, 1700f) else b.kind.title, 96f, y, head)
        val under = y + 30f
        when (b.kind) {
            Kind.EPISODES -> {
                if (s.seasons.size > 1) s.season?.let { season(c, Kit.cut(it.name, which, 900f), y - 12f, s.over) }
                if (s.note.isNotEmpty()) c.drawText(s.note, 96f, under + 50f, words)
                else b.row(c, under) { i, lift -> episode(c, b, s, s.parts.getOrNull(i), i, lift) }
                s.parts.getOrNull(b.at)?.let { e ->
                    c.drawText(e.came, 96f, y + 412f, came)
                    read(e.id, e.about(s.tastes)).forEachIndexed { i, it -> c.drawText(it, 96f, y + (if (e.came.isEmpty()) 412f else 460f) + i * 42f, words) }
                }
            }
            Kind.PEOPLE -> b.row(c, under) { i, lift -> person(c, b, s.people.getOrNull(i), i, lift) }
            Kind.EXTRAS -> b.row(c, under) { i, lift -> extra(c, b, s, s.about?.extras?.getOrNull(i), i, lift) }
            Kind.BOX -> b.row(c, under) { i, lift -> alike(c, b, s.box.getOrNull(i), i, lift) }
            Kind.ALIKE -> b.row(c, under) { i, lift -> alike(c, b, s.alike.getOrNull(i), i, lift) }
            Kind.DETAILS -> details(c, s, b, y)
        }
        c.restoreToCount(all)
    }

    /** Which series these are. Another is chosen from here. */
    private fun season(c: Canvas, s: String, y: Float, hot: Boolean) {
        val left = 1788f - which.measureText(s)
        if (hot) c.slab(left - 26f, y - 32f, 1842f, y + 32f, 32f, 32f, gold)
        which.tone = if (hot) Kit.ink else Kit.TEXT
        pen.color = which.color
        c.drawText(s, left, y + 10f, which)
        Icons.draw(c, "down", 1798f, y - 13f, 26f, pen)
    }

    private fun names(c: Canvas, b: Band, name: String, under: String) {
        c.drawText(Kit.cut(name, called, b.w + 12f), 0f, b.h + 41f, called)
        c.drawText(Kit.cut(under, line, b.w + 12f), 0f, b.h + 71f, line)
    }

    private fun ticked(c: Canvas, b: Band) { c.drawCircle(b.w - 38f, 38f, 22f, gold); Icons.draw(c, "tick", b.w - 52f, 24f, 28f, tick) }

    private fun episode(c: Canvas, b: Band, s: Sheet, e: Episode?, i: Int, lift: Float) {
        val k = b.kind
        val here = e?.here != false
        val layer = if (here) 0 else c.saveLayer(-4f, -4f, k.w + 4f, k.h + 4f, grey)
        b.still(c, i, e?.picture(s.tastes)?.ifEmpty { s.card.art }.orEmpty(), R, lift)
        if (e == null) return
        // It's there to be seen that it's coming, and no more than that.
        if (!here) {
            c.restoreToCount(layer)
            c.slab(0f, 0f, k.w, k.h, R, R, away)
            whenOn.draw(c, e.airs, 0f, k.h - 52f, from = 14f)
            b.ring(c, R, lift)
            return names(c, b, e.name, "")
        }
        if (e.progress >= 0f) {
            c.slab(18f, k.h - 23f, k.w - 18f, k.h - 16f, 3.5f, 3.5f, track)
            c.slab(18f, k.h - 23f, 18f + maxOf(7f, (k.w - 36f) * e.progress), k.h - 16f, 3.5f, 3.5f, gold)
        } else if (e.seen) ticked(c, b)
        b.ring(c, R, lift)
        names(c, b, e.name, e.line)
    }

    private var reading = ""
    private var read = emptyList<String>()
    /** What the highlighted episode is about, set out once. */
    private fun read(id: String, said: String): List<String> { if (reading != id + said.length) { reading = id + said.length; read = Kit.wrap(said, words, 1180f, 4) }; return read }

    private fun person(c: Canvas, b: Band, p: Actor?, i: Int, lift: Float) {
        val there = b.still(c, i, p?.picture.orEmpty(), FACE, lift)
        if (p == null) return
        if (!there && (p.picture.isEmpty() || missing(p.picture))) c.drawText(p.initials, b.kind.w / 2f, b.kind.h / 2f + 22f, initials)
        b.ring(c, FACE, lift)
        names(c, b, p.name, p.part)
    }

    private fun extra(c: Canvas, b: Band, s: Sheet, x: Extra?, i: Int, lift: Float) {
        // One from YouTube has no picture here, and fetching theirs would tell them what's being looked at.
        b.still(c, i, x?.still?.ifEmpty { s.card.art }.orEmpty(), R, lift)
        if (x == null) return
        c.drawCircle(44f, b.kind.h - 44f, 26f, dark)
        solid.tone = Kit.TEXT
        arrow(c, 44f, b.kind.h - 44f)
        b.ring(c, R, lift)
        names(c, b, x.title, x.line)
    }

    private fun alike(c: Canvas, b: Band, o: Card?, i: Int, lift: Float) {
        b.still(c, i, (if (b.upright) o?.tall else o?.art).orEmpty(), R, lift)
        if (o == null) return
        if (o.silo?.seen == true) ticked(c, b)
        b.ring(c, R, lift)
        names(c, b, o.title, o.meta.split(" \u00b7 ").take(2).joinToString(" \u00b7 "))
    }

    private fun details(c: Canvas, s: Sheet, b: Band, y: Float) {
        val a = s.about ?: return
        val mine = s.copies.firstOrNull { it.file == s.file } ?: s.copies.firstOrNull()
        val heat = b.heat.step()
        var x = 96f
        if (s.picks) {
            c.drawText("Choose a version", x, y + 52f, label)
            s.copies.take(b.count).forEachIndexed { i, it -> copy(c, it.name, it.size, x, y + 74f + i * 118f, it === mine, heat > .5f && i == b.at) }
            x += 463f
        } else if (s.copies.size > 1) x += column(c, "Copies", s.copies.map { listOf(it.name, it.size).filter { p -> p.isNotEmpty() }.joinToString(", ") }, x, y, 330f)
        if (mine != null) { x += column(c, "Sound", mine.sounds, x, y, 330f); x += column(c, "Subtitles", mine.words, x, y, 330f) }
        column(c, "About it", a.lines, x, y, 1824f - x)
    }

    private fun column(c: Canvas, what: String, all: List<String>, x: Float, y: Float, wide: Float): Float {
        if (all.isEmpty()) return 0f
        c.drawText(what, x, y + 52f, label)
        About.few(all, if (what == "About it") 5 else 4).forEachIndexed { i, it -> c.drawText(Kit.cut(it, fact, wide), x, y + 96f + i * 46f, fact) }
        return wide + 24f
    }

    private fun copy(c: Canvas, name: String, size: String, x: Float, y: Float, mine: Boolean, hot: Boolean) {
        c.slab(x, y, x + 414f, y + 104f, 20f, 20f, if (hot) gold else plate)
        if (!hot) c.slab(x + 1f, y + 1f, x + 413f, y + 103f, 19f, 19f, brim)
        val ink = if (hot) Kit.ink else Kit.TEXT
        button.tone = ink
        brief.tone = ink
        val room = if (mine) 310f else 358f
        c.drawText(Kit.cut(name, button, room), x + 28f, y + if (size.isEmpty()) 62f else 47f, button)
        c.drawText(size, x + 28f, y + 79f, brief)
        brief.tone = SOFT
        pen.tone = ink
        if (mine) Icons.draw(c, "tick", x + 354f, y + 36f, 32f, pen)
    }

    companion object {
        const val PLAY = "play"
        const val RATE = "rate"
        private const val BACK = "[Back] Top"
        private const val MORE = "Hold [OK] More   $BACK"
        private const val SOFT = 0xFFD5DDE6.toInt()
        private const val WIDE = 1100f
        private const val STARS = 64f + 5 * 46f - 8f
        /** Where the name of the first row stands when the page opens, and where any row's does once it's the one they're on. */
        private const val FIRST = 934f
        private const val HEAD = 236f
        /** What the title and its lettering stand on. */
        private const val NAME = 474f
        private const val R = 16f
        private const val FACE = 20f
        /** Between the cast and the crew, on top of what's between any two. */
        private const val APART = 30f
        /** Places for what isn't here yet. */
        private const val BLANKS = 8
    }
}
