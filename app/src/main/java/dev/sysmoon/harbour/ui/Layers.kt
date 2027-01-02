package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Sheet
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Sign
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Frame
import dev.sysmoon.harbour.core.Immich
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Small
import dev.sysmoon.harbour.core.Weather
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.link.Profile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

/** Base for the drawn layers: one design grid, scaled to whatever the TV gives us. */
abstract class Layer(context: Context) : View(context) {
    protected var k = 1f
        private set

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /**
     * How much of the grid it draws on, from top to foot, if that is less than all of it. However little of a layer changes, Android
     * draws again everything under the whole of it, so one that keeps to its own part leaves the rest of the screen alone while it
     * moves. Places on the canvas stay places on the screen. Anything outside it is cut off.
     */
    protected open val reach: ClosedFloatingPointRange<Float>? get() = null
    /** Whole pixels, or everything would land a fraction out and go soft. */
    private var above = 0

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        val own = reach ?: return super.layout(l, t, r, b)
        val k = (r - l) / 1920f
        above = floor(own.start * k).toInt()
        super.layout(l, t + above, r, t + ceil(own.endInclusive * k).toInt())
    }

    override fun hasOverlappingRendering() = false
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { k = w / 1920f }

    final override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(0f, -above.toFloat())
        canvas.scale(k, k)
        paint(canvas)
        canvas.restore()
    }

    protected abstract fun paint(c: Canvas)
    protected val beat = Beat(this)

    /** What the highlight is on, for [Aloud] to say. */
    open val spoken: String get() = ""

    /** After [Kit.dress]: the lettering has changed, so whatever was measured or chosen for it must be again. */
    open fun dress() = invalidate()
}

/** One more look in a while, however often it's drawn before then. Asked for while drawing, [View.postInvalidateDelayed] would be one more each time, and each of those another, for as long as it's there. */
class Beat(private val view: View) {
    private val look = Runnable { view.invalidate() }
    fun after(ms: Long) { view.removeCallbacks(look); view.postDelayed(look, ms) }
}

/** What goes between a background and the words on it. */
enum class Shade {
    DARK,
    /** A child's landscapes keep their colours, so they get a light navy wash. */
    SOFT,
    /** The picture has its own already. */
    NONE,
}

/** One gradient on the 1920 by 1080 grid: across the screen if it has a [side], and otherwise from [top] to [foot]. In the skin's colours unless it's [kept], as part of a picture. */
internal class Fall(private val top: Float, private val foot: Float, side: Boolean, colours: List<Long>, at: List<Float>, kept: Boolean = false) {
    private fun make(side: Boolean, colours: IntArray, at: FloatArray) = Paint(Paint.DITHER_FLAG).apply {
        shader = LinearGradient(0f, if (side) 0f else top, if (side) 1920f else 0f, if (side) 0f else foot, colours, at, Shader.TileMode.CLAMP)
    }
    private val plain = if (kept) make(side, colours.map(Long::toInt).toIntArray(), at.toFloatArray()) else null
    private val worn by Fitted { make(side, colours.map { Kit.tone(it.toInt()) }.toIntArray(), at.toFloatArray()) }
    private val paint get() = plain ?: worn
    fun draw(c: Canvas, amount: Float = 1f) { paint.alpha = (255 * amount).toInt(); c.drawRect(0f, top, 1920f, foot, paint) }
}

/**
 * Darkens the background behind the words. Drawn once, and again only as one kind of background gives way to another. In between
 * the graphics chip keeps it as a picture: working three gradients out again for every frame of a fade is more than some TVs can
 * do sixty times a second.
 */
class Scrim(context: Context) : Layer(context) {
    fun to(shade: Shade, ms: Int) {
        black.to(if (shade == Shade.DARK) 1f else 0f, ms)
        wash.to(if (shade == Shade.SOFT) 1f else 0f, ms)
        if (!still) setLayerType(LAYER_TYPE_NONE, null)
    }
    private val black = Glide(this, 1f, 900, fades = true)
    private val wash = Glide(this, 0f, 900, fades = true)
    private val still get() = black.value == black.target && wash.value == wash.target
    /** A channel is carrying on here, and isn't to be shaded. */
    var gap: Nook? = null
        set(v) { if (field !== v) { field = v; invalidate() } }
    private val keep = Runnable { if (still) setLayerType(LAYER_TYPE_HARDWARE, null) }

    private val navy = listOf(
        Fall(0f, 1080f, true, listOf(0x6B081454, 0x3D081454, 0x00081454), listOf(0f, .28f, .56f)),
        Fall(580f, 1080f, false, listOf(0x00081454, 0x47081454, 0x80081454), listOf(0f, .44f, 1f)),
        Fall(0f, 162f, false, listOf(0x4D081454, 0x00081454), listOf(0f, 1f)))

    override fun dress() { setLayerType(LAYER_TYPE_NONE, null); super.dress() }

    override fun paint(c: Canvas) {
        val b = black.step()
        val w = wash.step()
        gap?.let { c.clipOutPath(it.path) }
        if (b > 0f) DARK.forEach { it.draw(c, b) }
        if (w > 0f) navy.forEach { it.draw(c, w) }
        if (still && layerType == LAYER_TYPE_NONE) { removeCallbacks(keep); post(keep) }
    }

    internal companion object {
        private val DARK by lazy { dark(kept = false) }
        /** A set of its own for each who draws it: a worker making glass and the screen would otherwise change each other's. */
        fun dark(kept: Boolean = true) = listOf(
            Fall(0f, 1080f, true, listOf(0xE604080F, 0xAA04080F, 0x1F04080F, 0x0004080F), listOf(0f, .34f, .68f, 1f), kept),
            Fall(460f, 1080f, false, listOf(0x0004080F, 0xD204080F, 0xF004080F), listOf(0f, .58f, 1f), kept),
            // For the weather and the time, over a bright sky.
            Fall(0f, 210f, false, listOf(0x9904080F, 0x6604080F, 0x0004080F), listOf(0f, .5f, 1f), kept))
        /** For a photograph with a child's words on it, which could be any colour. */
        val DEEP by lazy { listOf(
            Fall(0f, 1080f, true, listOf(0xB8081454, 0x80081454, 0x00081454), listOf(0f, .24f, .54f), kept = true),
            Fall(605f, 1080f, false, listOf(0x00081454, 0x99081454, 0xDB081454), listOf(0f, .5f, 1f), kept = true),
            // The time is up here, and some pictures are white.
            Fall(0f, 210f, false, listOf(0xB3081454, 0x8C081454, 0x00081454), listOf(0f, .5f, 1f), kept = true)) }
    }
}

/** Who's watching, search, settings, the screensaver and this room on the left; weather, date and time on the right. */
class TopBar(context: Context, private val pictures: Pictures) : Layer(context) {
    var profile: Profile? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var day = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var time = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var weather: Weather? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A dot on the settings button: there is something new in there. */
    var news = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** The settings aren't for whoever is watching, so there's no button for them. */
    var kept = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** What the room is called, for the button that goes to its controls. Null when it has none, and then there's no button. */
    var room: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** One of [WHO], [FIND], [SETTINGS], [REST] and [ROOM], or -1. */
    var focused = -1
        set(v) { if (field != v) { field = v; invalidate() } }

    private val name = Kit.text(Kit.strong, 26f, Kit.TEXT)
    /** What a button with only an icon is for, under it while the highlight is there. */
    private val called = Kit.text(Kit.strong, 24f, Kit.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val faces = Faces(20f)
    private val date = Kit.text(Kit.body, 26f, Kit.TEXT).apply { textAlign = Paint.Align.RIGHT }
    private val clock = Kit.text(Kit.display, 52f, Kit.TEXT, -1f).apply { textAlign = Paint.Align.RIGHT; fontFeatureSettings = "tnum" }
    private val ring = Kit.ring(5f)
    private val line = Kit.stroke(Kit.TEXT, 1.8f)
    private val dot = Kit.fill(Kit.GOLD)

    /** A child's buttons are this much bigger all round, and the sky in their weather is coloured in. */
    private var more = 0f
    private val sky = Kit.stroke(Kit.TEXT, 1.4f).apply { style = Paint.Style.FILL_AND_STROKE }
    private val rim = Kit.stroke(0xFFFFFFFF.toInt(), 4f)

    override val reach get() = 0f..240f

    init { Glass.watch(this) }

    /** Their picture was still on its way when this was last drawn. */
    private var faceless = false
    /** Something has arrived, and it may be that. The glass up here takes a while to draw, so it isn't done again for nothing. */
    fun look() { if (faceless) invalidate() }

    override fun dress() {
        val young = Kit.young
        more = if (young) 4f else 0f
        name.typeface = if (young) Kit.display else Kit.strong
        name.textSize = if (young) 31f else 26f
        called.textSize = if (young) 28f else 24f
        date.typeface = if (young) Kit.strong else Kit.body
        clock.textSize = if (young) 57f else 52f
        line.strokeWidth = if (young) 2.8f else 1.8f
        ring.tone = Kit.gold
        ring.strokeWidth = if (young) 8f else 5f
        dot.tone = Kit.gold
        invalidate()
    }

    override fun paint(c: Canvas) {
        pressable(c)
        Kit.words(c, time, 1824f, 94f + more / 2f, clock)
        var right = 1824f - clock.measureText(time) - 26f
        Kit.words(c, day, right, 94f, date)
        weather?.let {
            right -= date.measureText(day) + 30f
            Kit.words(c, it.words, right, 94f, date)
            val left = right - date.measureText(it.words)
            if (more == 0f) Icons.draw(c, it.icon, left - 42f, 67f, 32f, line)
            else {
                sky.tone = if (it.icon in BRIGHT) Kit.SUN else Kit.TEXT
                Icons.draw(c, it.icon, left - 50f, 60f, 40f, sky)
            }
        }
    }

    private fun pressable(c: Canvas) {
        val p = profile
        val who = p?.name ?: "Set up"
        val x0 = (if (p == null) 128f else 168f) + more * 1.5f
        val w = x0 - 96f + name.measureText(who) + if (p == null) 32f else 28f
        round(c, 96f, 96f + w, focused == WHO)
        if (p != null) {
            val face = pictures.face(p)
            faceless = face == null && p.picture.isNotEmpty()
            faces.draw(c, p, face, 129f + more, 80f, 25f + more / 2f)
            if (more > 0f) c.drawCircle(129f + more, 80f, 25f + more / 2f, rim)
        }
        c.drawText(who, x0, 89f + more / 3f, name)
        var x = 96f + w + 18f
        val wide = 64f + 2 * more
        for ((i, icon) in ICONS.withIndex()) {
            if (i + 1 == ROOM && room == null) break
            if (i + 1 == SETTINGS && kept) continue
            round(c, x, x + wide, focused == i + 1)
            if (focused == i + 1) Kit.words(c, if (i + 1 == ROOM) room.orEmpty().ifEmpty { "Home" } else NAMES[i], x + wide / 2f, 148f + more * 2f, called)
            Icons.draw(c, icon, x + 17f + more / 2f, 65f - more / 2f, 30f + more, line)
            if (news && i + 1 == SETTINGS) c.drawCircle(x + wide - 12f, 60f - more, 8f, dot)
            x += wide + 18f
        }
        ends = x - 18f
    }

    private fun round(c: Canvas, l: Float, r: Float, on: Boolean) {
        val t = 48f - more
        val b = 112f + more
        Glass.pane(c, l, t, r, b, 32f + more)
        val out = 3f + more / 2f
        if (on) c.slab(l - out, t - out, r + out, b + out, 32f + more + out, 32f + more + out, ring)
    }

    companion object {
        /** Where the last button ended, for whatever has to fit between them and the time. */
        var ends = 0f
            internal set

        const val WHO = 0
        const val FIND = 1
        const val SETTINGS = 2
        const val REST = 3
        /** After the [COUNT] that are always there. */
        const val ROOM = 4
        const val COUNT = 4
        private val ICONS = listOf("find", "gear", "moon", "lamp")
        private val NAMES = listOf("Search", "Settings", "Screensaver")
        private val BRIGHT = setOf("sun", "moon", "bolt")
    }
}

/** What the highlighted card is, in words. */
class Headline(context: Context, private val pictures: Pictures) : Layer(context) {
    private val source = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val title = Kit.text(Kit.display, 92f, Kit.TEXT, -2.5f)
    private val meta = Kit.text(Kit.body, 30f, Kit.TEXT)
    private val hint = Kit.text(Kit.strong, 26f, Kit.GOLD)
    private val dot = Kit.fill(Kit.GOLD)
    private var now: Said? = null
    /** What it said before, for as long as that takes to go. */
    private var was: Said? = null
    private val turn = Glide(this, 1f, TURN, fades = true)
    private val art = Paint(Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()
    private val shade = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFF061454.toInt(), PorterDuff.Mode.SRC_IN) }
    private val sun = Kit.fill(Kit.SUN)
    private val badges = Badges()
    /** What's as solid as the words are. */
    private val solid = listOf(source, title, meta, hint, art, sun)
    private val quiet = Kit.text(Kit.body, 24f, 0xCCFFFFFF.toInt())
    private val muted = Kit.stroke(0xCCFFFFFF.toInt(), 1.9f)
    /** The channel this is about is playing behind it, without its sound. */
    var silent = false
        set(v) { if (field != v) { field = v; hush.to(if (v) 1f else 0f) } }
    private val hush = Glide(this, 0f, 300, fades = true)

    override val reach get() = 200f..700f

    override fun dress() {
        title.letterSpacing = if (Kit.young) 0f else -2.5f / 92f
        source.textSize = if (Kit.young) 28f else 26f
        meta.typeface = if (Kit.young) Kit.strong else Kit.body
        meta.textSize = if (Kit.young) 32f else 30f
        hint.textSize = if (Kit.young) 30f else 26f
        hint.tone = if (Kit.young) 0xFFFFE36E.toInt() else Kit.GOLD
        now?.lay()
        was = null
        invalidate()
    }

    override val spoken get() = now?.card?.let { aloud(it.title, it.meta) }.orEmpty()

    private inner class Said(var card: Card, var told: Boolean) {
        var lines = emptyList<String>()
        var size = 0f
        var about = ""
        var does = ""
        val since = SystemClock.uptimeMillis()
        /** Whether it has been drawn, and with what: its lettering, or its name in words, or neither yet. */
        var drawn = false
        var logo: Bitmap? = null
        var named = false
        /** Its name comes when it comes, which can be after the rest. */
        val name = Glide(this@Headline, 1f, TURN, fades = true)
        /** How much of it there was when it began to go. */
        var left = 1f

        init { lay() }

        fun lay() {
            lines = wrap(card.title)
            size = title.textSize
            about = if (Kit.young) Small.about(card) else card.meta
            does = Prompts.cut(if (Kit.young) Small.hint(card).let { if (told) it else Prompt.bare(it) } else Holding.home(card, told), hint, 1300f)
        }
    }

    /** One title gives way to the next with a short fade. The same one with something changed about it only changes. What the buttons do is only said when they've been [told] something needs doing: the rest of the time the screen is kept clear. */
    fun show(next: Card?, told: Boolean = false) {
        val had = now
        if (next == had?.card && told == (had?.told ?: told)) { if (next?.logo?.isNotEmpty() == true) invalidate(); return }
        if (next != null && next.id == had?.card?.id) { had.card = next; had.told = told; had.lay(); invalidate(); return }
        now = next?.let { Said(it, told) }
        // With nothing there before there's nothing to fade from, and the first is there at once.
        was = had?.takeIf { it.drawn }?.apply { left = turn.value }
        if (was == null) turn.snap(1f) else { turn.snap(0f); turn.to(1f) }
        invalidate()
    }

    /** Two lines at most: a long title drops a size before it is cut. */
    private fun wrap(text: String): List<String> {
        val large = if (Kit.young) 108f else 92f
        title.textSize = if (title.apply { textSize = large }.measureText(text) <= WIDTH) large else if (Kit.young) 82f else 72f
        if (title.measureText(text) <= WIDTH) return listOf(text)
        val words = text.split(' ')
        var first = ""
        var used = 0
        for (w in words) {
            val next = if (first.isEmpty()) w else "$first $w"
            if (title.measureText(next) > WIDTH) break
            first = next
            used++
        }
        if (used == 0) return listOf(Kit.cut(text, title, WIDTH))
        return listOf(first, Kit.cut(words.drop(used).joinToString(" "), title, WIDTH))
    }

    override fun paint(c: Canvas) {
        val here = turn.step()
        if (here >= 1f) was = null
        val old = was
        val new = now
        // Most say the same about what OK does, and that needn't go to come back.
        val same = old != null && new != null && old.does == new.does
        if (old != null) say(c, old, old.left * (1f - here), if (same) 0f else old.left * (1f - here), going = true)
        if (new != null) say(c, new, here, if (same) 1f else here, going = false)
    }

    private fun faint(by: Float) {
        val a = (255 * by).toInt()
        for (p in solid) p.alpha = a
        shade.alpha = 120 * a / 255
        badges.faint = by
    }

    /** [solid] is how much of it is there, and [press] how much of what OK does. */
    private fun say(c: Canvas, s: Said, solid: Float, press: Float, going: Boolean) {
        val it = s.card
        val does = s.does
        val about = s.about
        val young = Kit.young
        var y = if (young) 646f else 652f
        faint(press)
        if (does.isNotEmpty()) {
            if (press > 0f) Prompts.draw(c, does, 96f, y, hint, over = true)
            y -= if (young) 58f else 48f
        }
        faint(solid)
        val good = if (young) emptyList() else it.quality
        if (about.isNotEmpty() || good.isNotEmpty()) {
            val said = Kit.cut(about, meta, 1080f - badges.width(good))
            Kit.words(c, said, 96f, y, meta)
            badges.draw(c, good, if (said.isEmpty()) 96f else 116f + meta.measureText(said), y)
            y -= if (young) 60f else 56f
        }
        if (!going) {
            val logo = pictures.lettering(it)
            // Lettering already on this TV is here within a few frames, so don't flash the words first.
            val wait = 350 - (SystemClock.uptimeMillis() - s.since)
            val hold = logo == null && (it.kind == CardKind.TITLE || it.kind == CardKind.GAME) && pictures.coming(it) && wait > 0
            if (hold) postInvalidateDelayed(wait)
            // What comes later than the rest has a fade of its own.
            if (s.drawn && (logo != null && s.logo == null || logo == null && !hold && !s.named)) { s.name.snap(0f); s.name.to(1f) }
            s.logo = logo
            s.named = logo == null && !hold
            s.drawn = true
        }
        val logo = s.logo
        val name = s.name.step()
        if (name < 1f) faint(solid * name)
        title.textSize = s.size
        if (logo != null) {
            place.set(96f, y + 10f - logo.height, 96f + logo.width, y + 10f)
            if (young) { place.offset(0f, 5f); c.drawBitmap(logo, null, place, shade); place.offset(0f, -5f) }
            c.drawBitmap(logo, null, place, art)
            y = place.top - 34f
        } else {
            if (s.named) s.lines.asReversed().forEachIndexed { up, line -> Kit.words(c, line, if (young) 94f else 92f, y - up * title.textSize * 1.02f, title, 7f) }
            y -= s.lines.size * title.textSize * 1.02f - title.textSize * .2f + 14f
        }
        if (name < 1f) faint(solid)
        val note = if (going) 0f else hush.step()
        if (note > 0f) {
            val x = if (it.tag.isEmpty()) 96f else 122f + source.measureText(it.tag) + 30f
            quiet.alpha = (0xCC * note).toInt()
            muted.alpha = quiet.alpha
            Icons.draw(c, "mute", x, y - 25f, 32f, muted)
            Kit.words(c, SILENT, x + 44f, y, quiet)
        }
        if (it.tag.isEmpty()) return
        if (young) Icons.draw(c, "star", 92f, y - 28f, 36f, sun) else c.drawCircle(102f, y - 9f, 6f, dot.apply { tone = if (silent) Kit.LIVE else Kit.GOLD; alpha = source.alpha })
        Kit.words(c, it.tag, if (young) 134f else 122f, y, source)
    }

    private companion object { const val WIDTH = 1080f; const val TURN = 200; const val SILENT = "Muted preview" }
}

/** How good something looks and sounds, each in a small outline of its own. */
class Badges {
    private val words = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val edge = Kit.stroke(0xA0F3F6FA.toInt(), 2f)
    private val under = Kit.fill(0x4D060B14)
    /** How much of them is there, while they come or go. */
    var faint = 1f
        set(v) { if (field != v) { field = v; words.alpha = (255 * v).toInt(); edge.alpha = (0xA0 * v).toInt(); under.alpha = (0x4D * v).toInt() } }

    /** With the room before them. */
    fun width(all: List<String>) = if (all.isEmpty()) 0f else all.fold(20f - GAP) { w, it -> w + GAP + PAD * 2 + words.measureText(it) }

    /** [y] is where the words they follow stand. */
    fun draw(c: Canvas, all: List<String>, x: Float, y: Float) {
        var left = x
        for (it in all) {
            val right = left + PAD * 2 + words.measureText(it)
            c.slab(left, y - 29f, right, y + 8f, 9f, 9f, under)
            c.slab(left + 1f, y - 28f, right - 1f, y + 7f, 8f, 8f, edge)
            c.drawText(it, left + PAD, y - 2f, words)
            left = right + GAP
        }
    }

    private companion object { const val PAD = 13f; const val GAP = 10f }
}

class Tabs(context: Context, private val names: List<String>) : Layer(context) {
    private val label = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val gold = Kit.fill(Kit.GOLD)
    private val under = Kit.fill(Kit.TEXT)
    private var widths = names.map { label.measureText(it) }
    private var gap = 40f
    private val spot = Glide(this, 0f, 130)
    private val heat = Glide(this, 0f, 110)
    private var selected = 0
    private var gone = emptySet<Int>()

    override val reach get() = 660f..770f

    fun show(tab: Int, focused: Boolean, without: Set<Int> = emptySet()) {
        if (tab != selected || without != gone) invalidate()
        selected = tab
        gone = without
        spot.to(tab.toFloat())
        heat.to(if (focused) 1f else 0f)
    }

    override fun dress() {
        label.typeface = if (Kit.young) Kit.display else Kit.strong
        label.textSize = if (Kit.young) 31f else 28f
        widths = names.map { label.measureText(it) }
        gap = if (Kit.young) 54f else 40f
        gold.tone = Kit.gold
        under.tone = if (Kit.young) Kit.SUN else Kit.TEXT
        invalidate()
    }

    private fun left(i: Int): Float {
        var x = 96f
        for (n in 0 until i) if (n !in gone) x += widths[n] + gap
        return x
    }

    override fun paint(c: Canvas) {
        val at = spot.step()
        val hot = heat.step()
        val i = at.toInt().coerceIn(names.indices)
        val j = (i + 1).coerceAtMost(names.lastIndex)
        val f = at - i
        val l = left(i) + (left(j) - left(i)) * f
        val w = widths[i] + (widths[j] - widths[i]) * f
        val young = Kit.young
        if (hot > 0f) {
            gold.alpha = (255 * hot).toInt()
            if (young) c.slab(l - 24f, 686f, l + w + 24f, 746f, 30f, 30f, gold) else c.slab(l - 18f, 700f, l + w + 18f, 750f, 14f, 14f, gold)
        }
        if (hot < 1f) {
            under.alpha = (255 * (1f - hot)).toInt()
            if (young) c.slab(l, 738f, l + w, 746f, 4f, 4f, under) else c.slab(l, 745f, l + w, 749f, 2f, 2f, under)
        }
        names.forEachIndexed { n, s ->
            if (n in gone) return@forEachIndexed
            label.tone = when {
                n != selected -> if (young) Kit.TEXT else Kit.MUTED
                hot > .5f -> if (young) Kit.NAVY else Kit.INK
                else -> Kit.TEXT
            }
            if (young && n == selected && hot > .5f) c.drawText(s, left(n), 727f, label) else Kit.words(c, s, left(n), if (young) 727f else 735f, label)
        }
    }
}

/** A finished picture, and whether it already says what it is. */
class Drawn(val bitmap: Bitmap, val named: Boolean)

/** Supplies pictures; a view asks again when told one has arrived. */
interface Pictures {
    fun card(card: Card): Drawn?
    /** The title's own lettering, for the headline. */
    fun lettering(card: Card): Bitmap?
    /** True while lettering may still arrive. */
    fun coming(card: Card): Boolean
    /** Already round. */
    fun face(profile: Profile): Bitmap?
    /** A football club's badge. */
    fun crest(address: String): Bitmap? = null
    /** A title's poster, or null and a word when it has [landed]. */
    fun poster(address: String, landed: () -> Unit): Bitmap? = null
    /** Its picture for a skin that draws them large. Null until it's here, or if there's none: listeners hear when it lands. */
    fun shot(card: Card, cut: Cut): Shot? = null
    /** Asks for that one to be fetched before any others that are still waiting. */
    fun soon(card: Card, cut: Cut) { shot(card, cut) }
    /** Whether there's no use waiting for that one. */
    fun lacks(card: Card, cut: Cut): Boolean = false
}

/** How a picture is cut for a skin that draws them large: the shape of a TV, a poster or a record's cover, or small beside some words. */
enum class Cut(val w: Int, val h: Int) { WIDE(1296, 729), TALL(424, 636), SQUARE(480, 480), SMALL(384, 216) }

/**
 * One of those, with its [glow]: a small one of its colours, softened, to light what's behind it. [named] when what it's called is in the picture.
 * [eye] is the middle of what there is to see in it, from 0 at the left to 1, which is where a tall one was cut from. A [sign] isn't a picture, but
 * something with nothing round it to go in the middle of a plate.
 */
class Shot(val bitmap: Bitmap, val glow: Bitmap, val named: Boolean, internal val from: String = "", internal val sharp: Boolean = true, val eye: Float = .5f, internal val sign: Sign? = null) {
    /** The colours of its plate, and how large it's drawn next to one of the same on the first skin's cards. */
    class Sign(val top: Int, val foot: Int, val size: Float)

    private val picture by lazy { Pane(bitmap) }
    /** Fills [box], cut to its shape. [slip] moves the picture along inside it, and [near] is how much larger it is than it need be. */
    fun draw(c: Canvas, box: RectF, r: Float, seen: Float = 1f, slip: Float = 0f, near: Float = 1f) { plate(c, box, r, seen); picture.draw(c, box, r, seen, slip, near) }

    /**
     * Fills a [box] that opens out from the tall shape to the wide one. It's the one picture all along, and stays as large as it is: there's only
     * more of it to be seen. It can start as a tall one, and nobody can tell when the wide one takes over.
     */
    fun open(c: Canvas, box: RectF, r: Float, seen: Float) {
        if (seen <= 0f || box.isEmpty) return
        val high = box.height()
        val shut = high * Cut.TALL.w / Cut.TALL.h
        val whole = high * Cut.WIDE.w / Cut.WIDE.h
        val o = ((box.width() - shut) / (whole - shut)).coerceIn(0f, 1f)
        if (sign != null) {
            plate(c, box, r, seen)
            val s = (SHUT + (OPEN - SHUT) * o) * high / 600f / sign.size
            return picture.put(c, box, r, seen, s, box.centerX() - bitmap.width * s / 2f, box.centerY() - bitmap.height * s / 2f)
        }
        val s = high / bitmap.height
        // Where the left of the whole picture is, and the slice's place along that.
        val left = (eye * whole - shut / 2f).coerceIn(0f, whole - shut)
        val at = box.left - left * (1f - o)
        if (bitmap.width * s > shut * 1.2f) picture.put(c, box, r, seen, s, at, box.top)
        else { slice.set(maxOf(box.left, at + left), box.top, minOf(box.right, at + left + shut), box.bottom); picture.put(c, slice, r, seen, s, at + left, box.top) }
    }
    private val slice = RectF()

    private fun plate(c: Canvas, box: RectF, r: Float, seen: Float) {
        val s = sign ?: return
        if (shade == null || top != box.top || foot != box.bottom) { top = box.top; foot = box.bottom; shade = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, top, 0f, foot, s.top, s.foot, Shader.TileMode.CLAMP) } }
        shade?.let { it.alpha = (255 * seen).toInt(); c.drawRoundRect(box, r, r, it) }
    }
    private var shade: Paint? = null
    private var top = 0f
    private var foot = 0f

    fun shine(c: Canvas, box: RectF, seen: Float) { if (seen > 0f) c.drawBitmap(glow, null, box, LIGHT.apply { alpha = (255 * seen).toInt() }) }

    private companion object {
        val LIGHT = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        /** How large a sign is on something six hundred high, shut and open. */
        const val SHUT = 1.12f
        const val OPEN = 2.5f
    }
}

/** A picture that fills a box with round corners, whatever shape either is. */
class Pane(private val b: Bitmap) {
    private val fit = Matrix()
    private val shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).also { it.shader = shader }
    fun draw(c: Canvas, box: RectF, r: Float, seen: Float = 1f, slip: Float = 0f, near: Float = 1f) {
        val s = maxOf(box.width() / b.width, box.height() / b.height) * near
        put(c, box, r, seen, s, box.left + (box.width() - b.width * s) / 2f + slip, box.top + (box.height() - b.height * s) / 2f)
    }
    /** As much of it as there is in [box], with its corner at [x] and [y]. */
    fun put(c: Canvas, box: RectF, r: Float, seen: Float, s: Float, x: Float, y: Float) {
        if (seen <= 0f || box.isEmpty) return
        fit.setScale(s, s)
        fit.postTranslate(x, y)
        shader.setLocalMatrix(fit)
        paint.alpha = (255 * seen).toInt()
        if (r <= 0f) c.drawRect(box, paint) else c.drawRoundRect(box, r, r, paint)
    }
}

/** A person's picture, or their emoji, or their initials. */
class Faces(size: Float) {
    private val letters = Kit.text(Kit.strong, size, Kit.INK).apply { textAlign = Paint.Align.CENTER }
    private val emoji = Kit.text(Kit.strong, size * 1.6f, Kit.INK).apply { textAlign = Paint.Align.CENTER }
    private val disc = Kit.fill(Kit.TEXT)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()

    fun draw(c: Canvas, who: Profile, picture: Bitmap?, x: Float, y: Float, r: Float) {
        if (picture != null) {
            box.set(x - r, y - r, x + r, y + r)
            c.drawBitmap(picture, null, box, smooth)
            return
        }
        c.drawCircle(x, y, r, disc)
        val p = if (who.emoji.isEmpty()) letters else emoji
        c.drawText(who.emoji.ifEmpty { who.initials }, x, y + p.textSize * .36f, p)
    }
}

/** A card's picture and words, measured once and kept while the card is the same. */
class Look(val picture: String, val label: String, val big: List<String>, val belled: Boolean, val shape: CardShape) {
    var bitmap: Bitmap? = null
    var named = false
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    var bornAt = 0L
    var asked = false
}

/** A few words in the corner of a picture: how long there is left to watch it. */
class Pill {
    private val words = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val under = Kit.fill(0xD6060B14.toInt())
    private fun width(s: String) = 32f + words.measureText(s)

    /** Up against [right], unless [from] says where it starts. */
    fun draw(c: Canvas, s: String, right: Float, top: Float, from: Float = right - width(s)) {
        c.slab(from, top, from + width(s), top + 46f, 23f, 23f, under)
        c.drawText(s, from + 16f, top + 31f, words)
    }
}

/** How big a card is, and what is cut to fit it. */
class CardShape(val w: Float, val h: Float) {
    val box = RectF(0f, 0f, w, h)
    val clip by Fitted { Path().apply { addSlab(box, CardArt.R) } }
    val shade by Fitted { Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = fade(h * .4f, h, 0xEB) } }

    // A child's card: a chunky white frame, and the name on a strip of its own.
    val inner = RectF(CardArt.RIM, CardArt.RIM, w - CardArt.RIM, h - CardArt.RIM)
    val foot = Path().apply { (CardArt.ROUND - CardArt.RIM).let { r -> addRoundRect(inner.left, inner.bottom - CardArt.FOOT, inner.right, inner.bottom, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW) } }

    companion object {
        val CARD = CardShape(CardArt.W, CardArt.H)
        /** Steam's wide picture is 920 by 430, and its name often goes right to the edges. So a game's card is that shape: wider in a row, and in a grid not so tall. */
        private const val GAME = 920f / 430f
        val WIDE = CardShape(CardArt.H * GAME, CardArt.H)
        val LOW = CardShape(CardArt.W, CardArt.W / GAME)
        /** Records are square. */
        val SQUARE = CardShape(CardArt.H, CardArt.H)

        fun grid(card: Card) = if (card.kind == CardKind.GAME) LOW else if (card.kind == CardKind.MUSIC) SQUARE else CARD
        /** In a row of games, the cards at its ends that aren't one match them. */
        fun row(cards: List<Card>): (Card) -> CardShape {
            val games = cards.any { it.kind == CardKind.GAME } && cards.all { it.kind == CardKind.GAME || it.kind == CardKind.LINK }
            return { if (games || it.kind == CardKind.GAME) WIDE else if (it.kind == CardKind.MUSIC) SQUARE else CARD }
        }
    }
}

/** Draws cards, the same way wherever they are. */
class CardArt(private val view: View, private val pictures: Pictures) {
    private val label = Kit.text(Kit.strong, 24f, Kit.TEXT)
    private val small = Kit.text(Kit.strong, 22f, Kit.TEXT)
    private val big = Kit.text(Kit.display, 34f, Kit.TEXT)
    private val faint = Kit.stroke(Kit.MUTED, 1.6f)
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strip = Kit.fill(0xE608101D.toInt())
    private val track = Kit.fill(0x47FFFFFF)
    private val bar = Kit.fill(Kit.GOLD)
    private val ring = Kit.ring(5f)
    private val glow = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shadow = softShadow()
    private val fit = Matrix()
    private val spread = RectF()

    private val frame = Kit.fill(0xFFFFFFFF.toInt())
    private val navy = Kit.fill(Kit.NAVY)
    private val dim = Kit.fill(0xB30A1A5C.toInt())
    private val halo = Kit.stroke(Kit.SUN, 9f)

    // What isn't in the library is a little darker than what is, and says in its corner what can be done about it.
    private val hush = Kit.fill(0xFF04080F.toInt())
    private val disc = Kit.fill(0)
    private val sign = Kit.stroke(Kit.TEXT, 2.8f)
    private val state = Kit.text(Kit.body, 24f, 0xFFD5DDE6.toInt())
    private val days = Pill()

    /** The names need measuring again afterwards: ask for new [looks]. */
    fun dress() {
        label.typeface = if (Kit.young) Kit.display else Kit.strong
        label.textSize = if (Kit.young) 25f else 24f
    }

    /** Looks for [next], keeping those of [old] cards that are the same. */
    fun looks(next: List<Card>, old: List<Card>, had: List<Look>, shape: (Card) -> CardShape = CardShape::grid): List<Look> {
        val known = old.zip(had).associate { it.first.id to it.second }
        return next.map { card ->
            val s = shape(card)
            known[card.id]?.takeIf { o -> o.picture == card.picture && o.shape === s && o.label == cut(card, s.w) && o.belled == belled(card) } ?: Look(card.picture, cut(card, s.w), wrapBig(card, s.w), belled(card), s)
        }
    }

    /** A child's card has a frame, which takes a little of the room. */
    private fun cut(card: Card, w: Float): String {
        val room = w - if (Kit.young) 48f else 36f
        return when {
            card.kind == CardKind.WISH -> Kit.cut(card.title, label, room)
            card.kind == CardKind.MUSIC -> Kit.cut(card.title, if (Kit.young) label else small, w - if (Kit.young) 48f else 26f)
            card.now.isNotEmpty() -> Kit.cut(card.now, label, room)
            // Said large on the card already, but for a child a collection's name goes on the strip.
            card.big.isNotEmpty() && card.title == card.big && !(Kit.young && card.kind == CardKind.COLLECTION) -> ""
            else -> Kit.cut(card.title, label, room)
        }
    }

    /** Clear of the strip along the bottom, if it has one, and of what's in its corner. */
    private fun wrapBig(card: Card, w: Float) = Kit.wrap(card.big, big, w - if (belled(card)) 88f else 44f, if (card.now.isNotEmpty()) 2 else 3)
    private fun belled(card: Card) = card.mark != Sign.NONE && card.logo.isEmpty()

    fun draw(c: Canvas, card: Card, look: Look, x: Float, y: Float, lift: Float) {
        if (Kit.young) return chunky(c, card, look, x, y, lift)
        val w = look.shape.w
        val h = look.shape.h
        c.save()
        // One that isn't as tall goes in the middle of its place.
        c.translate(x, y + (H - h) / 2f)
        if (lift > 0f) {
            val s = 1f + .06f * lift
            c.scale(s, s, w / 2f, h / 2f)
            glow.alpha = (150 * lift).toInt()
            spread.set(-60f, -36f, w + 60f, h + 84f)
            c.drawBitmap(shadow, null, spread, glow)
        }
        picture(card, look)
        val seen = seen(look)
        if (seen < 1f) {
            plate.color = Kit.tone(card.colour)
            c.slab(look.shape.box, R, R, plate)
        }
        if (seen > 0f) {
            look.paint.alpha = (255 * seen).toInt(); c.slab(look.shape.box, R, R, look.paint)
        }
        val wish = card.kind == CardKind.WISH
        val game = card.kind == CardKind.GAME
        val said = wish && card.now.isNotEmpty()
        val titled = card.kind == CardKind.TITLE || card.kind == CardKind.COLLECTION || wish
        if (titled && (!look.named || said)) c.slab(look.shape.box, R, R, look.shape.shade)
        // How long it has left goes where the big name would be. Its name is along the bottom as well.
        if (look.bitmap == null && card.kind == CardKind.MUSIC) Icons.draw(c, "note", w / 2f - 30f, (h - 46f) / 2f - 30f, 60f, faint)
        else if (look.bitmap == null && !wish && card.leaves == null && card.kind != CardKind.COLLECTION) look.big.forEachIndexed { n, s -> c.drawText(s, 22f, 54f + n * 38f, big) }
        if (card.kind == CardKind.INPUT) Icons.draw(c, "plug", w - 64f, h - STRIP - 50f, 42f, faint)
        else if (card.kind == CardKind.COLLECTION && !look.named) look.big.asReversed().forEachIndexed { n, s -> c.drawText(s, 20f, h - 22f - n * 38f, big) }
        if (card.kind == CardKind.MUSIC) {
            c.save()
            c.clipPath(look.shape.clip)
            c.drawRect(0f, h - 46f, w, h, strip)
            c.restore()
        } else if (card.now.isNotEmpty() || card.progress >= 0f) {
            c.save()
            c.clipPath(look.shape.clip)
            if (card.now.isNotEmpty() && !wish && !game) c.drawRect(0f, h - STRIP, w, h, strip)
            if (card.progress >= 0f) {
                c.drawRect(0f, h - 7f, w, h, track)
                bar.tone = if (card.kind == CardKind.CHANNEL) Kit.LIVE else Kit.GOLD
                c.drawRect(0f, h - 7f, w * card.progress, h, bar)
            }
            c.restore()
        }
        if (said) { if (!look.named) c.drawText(look.label, 20f, h - 52f, label); c.drawText(Kit.cut(card.now, state, w - 36f), 20f, h - 20f, state) }
        else if (game && card.now.isNotEmpty()) days.draw(c, card.now, 0f, h - 58f, from = 12f)
        else if (card.now.isNotEmpty()) c.drawText(look.label, 20f, h - 21f, label)
        else if (card.kind == CardKind.MUSIC) c.drawText(look.label, 14f, h - 15f, small)
        else if (look.label.isNotEmpty() && !look.named && card.kind != CardKind.APP) c.drawText(look.label, 20f, if (card.progress >= 0f) h - 28f else h - 22f, label)
        if (card.mark != Sign.NONE) {
            if (wish && lift < 1f) { hush.alpha = (76 * (1f - lift)).toInt(); c.slab(look.shape.box, R, R, hush) }
            val quiet = card.mark == Sign.WANT
            disc.tone = if (quiet) 0xD1060B14.toInt() else Kit.GOLD
            sign.tone = if (quiet) Kit.TEXT else Kit.INK
            c.drawCircle(w - 35f, 35f, 23f, disc)
            Icons.draw(c, when (card.mark) { Sign.WANT -> "plus"; Sign.ASKED -> "tick"; else -> "bell" }, w - 48f, 22f, 26f, sign)
        }
        // When it goes, or that somebody has kept it.
        card.leaves?.let {
            if (it.kept) {
                disc.tone = Kit.GOLD
                sign.tone = Kit.INK
                c.drawCircle(w - 35f, 35f, 23f, disc)
                Icons.draw(c, "tick", w - 48f, 22f, 26f, sign)
            } else days.draw(c, it.pill, w - 12f, 12f)
        }
        if (lift > 0f) {
            ring.alpha = (255 * lift).toInt()
            c.slab(-2f, -2f, w + 2f, h + 2f, R + 2f, R + 2f, ring)
        }
        c.restore()
    }

    private fun chunky(c: Canvas, card: Card, look: Look, x: Float, y: Float, lift: Float) {
        val w = look.shape.w
        val h = look.shape.h
        c.save()
        // One that isn't as tall goes in the middle of its place.
        c.translate(x, y + (H - h) / 2f)
        if (lift > 0f) {
            val s = 1f + .05f * lift
            c.scale(s, s, w / 2f, h / 2f)
            c.rotate(-lift, w / 2f, h / 2f)
            glow.alpha = (120 * lift).toInt()
            spread.set(-60f, -36f, w + 60f, h + 84f)
            c.drawBitmap(shadow, null, spread, glow)
        }
        c.slab(look.shape.box, ROUND, ROUND, frame)
        picture(card, look)
        val seen = seen(look)
        val r = ROUND - RIM
        if (seen < 1f) {
            plate.color = Kit.tone(card.colour)
            c.slab(look.shape.inner, r, r, plate)
        }
        if (seen > 0f) {
            look.paint.alpha = (255 * seen).toInt()
            c.slab(look.shape.inner, r, r, look.paint)
        }
        if (look.bitmap == null && card.kind != CardKind.COLLECTION) look.big.forEachIndexed { n, s -> c.drawText(s, 28f, 58f + n * 38f, big) }
        if (card.kind == CardKind.INPUT) Icons.draw(c, "plug", w - 72f, h - RIM - FOOT - 50f, 42f, faint)
        val going = card.progress >= 0f
        val game = card.kind == CardKind.GAME && card.now.isNotEmpty()
        if (game) days.draw(c, card.now, 0f, h - 68f, from = 22f)
        val said = !game && look.label.isNotEmpty() && (card.now.isNotEmpty() || !look.named && card.kind != CardKind.APP)
        if (said) {
            c.drawPath(look.shape.foot, navy)
            c.drawText(look.label, 26f, if (going) h - 34f else h - 27f, label)
        }
        if (going) {
            val t = h - RIM - 18f
            // Straight on a picture, the bar needs something dark behind it.
            if (!said) c.slab(20f, t - 4f, w - 20f, t + 12f, 8f, 8f, dim)
            c.slab(24f, t, w - 24f, t + 8f, 4f, 4f, track)
            bar.tone = if (card.kind == CardKind.CHANNEL) Kit.LIVE else Kit.SUN
            c.slab(24f, t, 24f + maxOf(8f, (w - 48f) * card.progress), t + 8f, 4f, 4f, bar)
        }
        if (lift > 0f) {
            halo.alpha = (255 * lift).toInt()
            c.slab(-4.5f, -4.5f, w + 4.5f, h + 4.5f, ROUND + 4.5f, ROUND + 4.5f, halo)
        }
        c.restore()
    }

    /** How far a picture has faded in. It starts from nothing, and that is the frame that has to ask for the rest. */
    private fun seen(look: Look): Float {
        if (look.bitmap == null) return 0f
        val seen = ((System.nanoTime() / 1_000_000 - look.bornAt) / 160f).coerceIn(0f, 1f)
        if (seen < 1f) view.postInvalidateOnAnimation()
        return seen
    }

    private fun picture(card: Card, look: Look) {
        if (look.bitmap != null || card.picture == "|") return
        val drawn = pictures.card(card)
        if (drawn == null) { look.asked = true; return }
        val b = drawn.bitmap
        look.bitmap = b
        look.named = drawn.named
        // Fades in only if you saw the card without it.
        look.bornAt = if (look.asked) System.nanoTime() / 1_000_000 else 0L
        look.paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            val (w, h) = look.shape.w to look.shape.h
            val s = maxOf(w / b.width, h / b.height)
            fit.setScale(s, s)
            // A badge moves up to make room for the programme's name.
            fit.postTranslate((w - b.width * s) / 2f, (h - b.height * s) / 2f - if (card.now.isNotEmpty() && card.kind != CardKind.WISH && card.kind != CardKind.GAME) STRIP / 2f else 0f)
            setLocalMatrix(fit)
        }
    }

    /** Blurred once at a quarter size, then stretched: a live blur would cost every frame. */
    private fun softShadow(): Bitmap {
        val b = Bitmap.createBitmap(((W + 120f) / 4).toInt(), ((H + 120f) / 4).toInt(), Bitmap.Config.ARGB_8888)
        val p = Kit.fill(0xFF000000.toInt()).apply { maskFilter = BlurMaskFilter(11f, BlurMaskFilter.Blur.NORMAL) }
        Canvas(b).slab(15f, 15f, b.width - 15f, b.height - 15f, 6f, 6f, p)
        return b
    }

    companion object {
        const val W = 326f
        const val H = 184f
        const val R = 16f
        const val STRIP = 54f
        const val ROUND = 38f
        const val RIM = 8f
        const val FOOT = 54f
    }
}

/** The rail. One view draws every card, so moving along it costs one redraw. */
class Rail(context: Context, pictures: Pictures) : Layer(context) {
    private val art = CardArt(this, pictures)
    private var cards = emptyList<Card>()
    private var looks = emptyList<Look>()
    /** Where each card starts, and where one after the last would. */
    private var lefts = floatArrayOf(0f)
    private var name = ""
    private var start = 0
    private var focused = 0
    private val spot = Glide(this, 0f, 130)
    private val scroll = Glide(this, 0f, 150)
    private val heat = Glide(this, 1f, 110)
    private val title = Kit.text(Kit.strong, 26f, Kit.TEXT)

    override val reach get() = 690f..1080f

    override fun dress() {
        art.dress()
        looks = art.looks(cards, emptyList(), emptyList(), CardShape.row(cards))
        title.textSize = if (Kit.young) 29f else 26f
        invalidate()
    }

    /** [from] is which way a different row comes in: 1 from below, -1 from above, 0 without any fuss. */
    fun show(next: List<Card>, title: String, index: Int, hot: Boolean, jump: Boolean, from: Int = 0) {
        if (next !== cards) {
            looks = art.looks(next, cards, looks, CardShape.row(next))
            cards = next
            lefts = looks.runningFold(0f) { x, l -> x + l.shape.w + if (l.shape === CardShape.SQUARE) 20f else GAP }.toFloatArray()
        }
        name = title
        focused = index
        if (jump) start = 0
        val shown = if (looks.any { it.shape.w > W }) SHOWN - 1 else if (looks.any { it.shape.w < W }) SQUARES else SHOWN
        start = railStart(start, index, shown).coerceIn(0, maxOf(0, next.size - 1))
        if (jump) { spot.snap(index.toFloat()); scroll.snap(lefts[start]) } else { spot.to(index.toFloat()); scroll.to(lefts[start]) }
        heat.to(if (hot) 1f else 0f)
        // Moved and faded by the system, so the row is drawn once and slides for free.
        if (from != 0) {
            animate().cancel()
            translationY = from * 84f * width / 1920f
            alpha = .15f
            animate().translationY(0f).alpha(1f).setStartDelay(0).setDuration(190).setInterpolator(EASE)
        }
        invalidate()
    }

    override fun paint(c: Canvas) {
        val at = spot.step()
        val x0 = 96f - scroll.step()
        val hot = heat.step()
        if (name.isNotEmpty()) Kit.words(c, name, 96f, TOP - 28f, title)
        var top = -1
        for (i in cards.indices) {
            val x = x0 + lefts[i]
            if (x > 1920f || x + looks[i].shape.w < 0f) continue
            if (i == focused) { top = i; continue }
            art.draw(c, cards[i], looks[i], x, TOP, (1f - abs(i - at)).coerceIn(0f, 1f) * hot)
        }
        // The highlighted card last, so its shadow falls on its neighbours.
        if (top >= 0) art.draw(c, cards[top], looks[top], x0 + lefts[top], TOP, (1f - abs(top - at)).coerceIn(0f, 1f) * hot)
    }

    companion object {
        const val W = CardArt.W
        const val H = CardArt.H
        const val R = CardArt.R
        const val TOP = 772f
        private const val GAP = 24f
        const val STEP = W + GAP
        const val SHOWN = 5
        /** Nearly twice as many of those that are square. */
        const val SQUARES = 8
        private val EASE = DecelerateInterpolator(2f)
    }
}

/** A short message, top right. A longer one has a second line, and stays for as long as it takes to read. */
class Toast(context: Context) : Layer(context) {
    private var text = ""
    private var lines = emptyList<String>()
    private val words = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val hide = Runnable { animate().alpha(0f).setDuration(160).withEndAction { text = ""; invalidate() } }

    /** The corner has something in it, so this goes beneath. */
    var low = false
        set(v) { if (field != v) { field = v; if (text.isNotEmpty()) invalidate() } }
    /** Something else is written where it goes, so it's above that for now. */
    var above = false
        set(v) { if (field != v) { field = v; invalidate() } }

    init { alpha = 0f }

    fun say(message: String) {
        text = message
        lines = Kit.wrap(message, words, 900f, 2)
        animate().cancel()
        animate().alpha(1f).setDuration(160)
        invalidate()
        removeCallbacks(hide)
        postDelayed(hide, (1_000L + 60L * message.length).coerceIn(3_400, 8_000))
    }

    /** Something has come up where it is. */
    fun hush() { if (text.isNotEmpty()) { removeCallbacks(hide); hide.run() } }

    override fun paint(c: Canvas) {
        if (text.isEmpty()) return
        if (low && !above) c.translate(0f, 220f)
        val left = 1824f - 72f - lines.maxOf { Prompts.width(it, words) }
        val tall = 40f + 38f * lines.size
        val top = if (above) 140f - tall else 146f
        Glass.pane(c, left, top, 1824f, top + tall, 39f)
        lines.forEachIndexed { i, s -> Prompts.draw(c, s, left + 36f, top + 49f + 38f * i, words) }
    }
}

/** What is left when nobody is pressing anything: time, date and whose picture this is. It drifts, to spare OLED screens. */
class Rest(context: Context) : Layer(context) {
    var time = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var day = ""
        set(v) { if (field != v) { field = v; nudge(); place(ifSeen(Sheet.SLIDE)) } }

    /** What is said about a picture. By a [frame] it goes underneath, and otherwise in the corner away from the clock. */
    private class Words(val first: String, val second: String, val frame: Frame?, val right: Boolean, val drift: Int)
    private var words = Words("", "", null, true, 0)
    private var old: Words? = null
    private var oldSeen = 0f

    /** The clock is on the right, as the photo is on the left. */
    private var right = false
    /** So that nothing stays on the same spot for hours. */
    private var drift = 0
    private fun nudge() { drift = (drift + 1) % 5 }

    private val x = Glide(this, EDGE, 0)
    private val y = Glide(this, 0f, 0)
    private val dark = Glide(this, 1f, 0, fades = true)
    /** From one picture's words to the next: the old go first, and the new come as their photo arrives. */
    private val turn = Glide(this, 1f, 0, fades = true)

    /** What's playing here, which then has the clock make room for it. */
    var tune: MusicLink.Showing? = null
        set(v) { val had = field; field = v; if ((had == null) != (v == null) || had?.song != v?.song) invalidate() }
    private val cover by lazy { Cover(this) }

    /** Whether there's a picture behind it, or only what the skin has. */
    var pictured = false
        set(v) { if (field != v) { field = v; invalidate() } }
    private val glow get() = Kit.tone(0xB304080F.toInt())
    private val hour by Fitted { Kit.text(Kit.display, 116f, Kit.TEXT, -2f).apply { fontFeatureSettings = "tnum"; textAlign = Paint.Align.RIGHT; setShadowLayer(18f, 0f, 2f, glow) } }
    private val today by Fitted { Kit.text(Kit.body, 30f, 0xFFE3E8EF.toInt()).apply { textAlign = Paint.Align.RIGHT; setShadowLayer(14f, 0f, 2f, glow) } }
    private val song by Fitted { Kit.text(Kit.strong, 32f, Kit.TEXT).apply { setShadowLayer(14f, 0f, 2f, glow) } }
    private val by by Fitted { Kit.text(Kit.body, 27f, 0xFFD5DDE6.toInt()).apply { setShadowLayer(14f, 0f, 2f, glow) } }

    /** With music on: the record in one corner and the time in the other, and the picture has the rest. */
    private fun playing(c: Canvas, t: MusicLink.Showing) {
        foot.alpha = 255
        c.drawRect(0f, 620f, 1920f, 1080f, foot)
        val x = 96f + drift * 14f
        val y = -drift * 9f
        cover.draw(c, t.song.art, x, 900f + y, 104f, 14f)
        c.drawText(Kit.cut(t.song.title, song, 900f), x + 130f, 943f + y, song)
        c.drawText(Kit.cut(t.song.by, by, 900f), x + 130f, 984f + y, by)
        c.drawText(time, 1824f - drift * 14f, 948f + y, hour)
        c.drawText(day, 1824f - drift * 14f, 1003f + y, today)
    }

    /** The time, and the date with the weather by it. */
    fun at(now: Date) {
        time = HOUR.format(now)
        day = listOfNotNull(DAY.format(now), Hub.house.weather?.words).joinToString("  \u00b7  ")
    }

    /**
     * A landscape's name and maker, or when and where one of your photos was taken. The clock crosses to the [right], or back,
     * in the time the photo takes.
     */
    fun show(scene: Scene?, frame: Frame? = null, right: Boolean = false, ms: Int = 0) {
        val (first, second) = if (scene?.kind == SceneKind.OWN) Immich.caption(scene, LocalDate.now()) else scene?.title.orEmpty() to scene?.credit.orEmpty()
        oldSeen = arrived(turn.value)
        old = words
        nudge()
        words = Words(first, second, frame, !right, drift)
        this.right = right
        val slide = ifSeen(ms)
        turn.snap(if (slide > 0) 0f else 1f)
        turn.to(1f, slide, ease = Glide.EVEN)
        place(slide)
        // A framed photo has something dark enough behind it already, or nearly.
        go(dark, if (frame == null) 1f else .5f, slide)
        invalidate()
    }

    /** Out of sight there is nothing to see move. */
    private fun ifSeen(ms: Int) = if (visibility == VISIBLE && alpha > 0f) ms else 0
    private fun go(what: Glide, to: Float, ms: Int) = if (ms > 0) what.to(to, ms, ease = Glide.SWEEP) else what.snap(to)
    private fun arrived(t: Float) = ((t - COME) / (1f - COME)).coerceIn(0f, 1f)

    private fun place(ms: Int) {
        val across = maxOf(clock.measureText(time) - lean, date.measureText(day))
        go(x, if (right) 1920f - EDGE - drift * 14f - across else EDGE + drift * 14f, ms)
        go(y, -drift * 9f, ms)
    }

    override fun dress() { place(0); super.dress() }

    private val clock = Kit.text(Kit.display, 200f, Kit.TEXT, -6f).apply { fontFeatureSettings = "tnum" }
    /** Large figures have room on their left, so they start sooner to look level with the date. How much depends on the lettering. */
    private val lean by Fitted {
        if (Kit.skin === Skin.HARBOUR) LEAN else Rect().let { box -> listOf("0", "1", "2").minOf { clock.getTextBounds(it, 0, 1, box); box.left }.toFloat() }
    }
    private val date = Kit.text(Kit.body, 40f, Kit.TEXT)
    private val where = Kit.text(Kit.strong, 26f, Kit.TEXT)
    private val who = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val whoAlpha = who.alpha
    private val foot by Fitted { Paint().apply { shader = LinearGradient(0f, 620f, 0f, 1080f, Kit.tone(0x0004080F), Kit.tone(0xB804080F.toInt()), Shader.TileMode.CLAMP) } }

    override fun paint(c: Canvas) {
        tune?.takeIf { words.frame == null }?.let { return playing(c, it) }
        foot.alpha = (255 * dark.step()).toInt()
        c.drawRect(0f, 620f, 1920f, 1080f, foot)
        val x = x.step()
        val y = y.step()
        c.drawText(time, x - lean, 910f + y, clock)
        c.drawText(day, x, 980f + y, date)
        val t = turn.step()
        if (t < GO) old?.let { write(c, it, oldSeen * (1f - t / GO)) }
        write(c, words, arrived(t))
        val f = words.frame ?: return
        tune?.let { beside(c, it, x, y, (if (right) 1824f else f.x - 80f) - x) }
    }

    /** With a photo down one side, it goes over the time on the other: they'd both be on the photo in their corners. */
    private fun beside(c: Canvas, t: MusicLink.Showing, x: Float, y: Float, wide: Float) {
        cover.draw(c, t.song.art, x, 604f + y, 104f, 14f)
        c.drawText(Kit.cut(t.song.title, song, wide - 130f), x + 130f, 647f + y, song)
        c.drawText(Kit.cut(t.song.by, by, wide - 130f), x + 130f, 688f + y, by)
    }

    private fun write(c: Canvas, w: Words, seen: Float) {
        if (seen <= 0f) return
        where.alpha = (255 * seen).toInt()
        who.alpha = (whoAlpha * seen).toInt()
        val f = w.frame
        if (f == null) {
            // Going the other way from the clock, so both stay clear of their edges.
            val at = if (w.right) 1760f + w.drift * 14f else 160f - w.drift * 14f
            where.textAlign = if (w.right) Paint.Align.RIGHT else Paint.Align.LEFT
            who.textAlign = where.textAlign
            c.drawText(Kit.cut(w.first, where, 760f), at, 946f - w.drift * 9f, where)
            c.drawText(Kit.cut(w.second, who, 760f), at, 980f - w.drift * 9f, who)
            return
        }
        // One line, in the middle, no wider than there is room for on the photo's nearer side.
        val middle = f.x + f.width / 2
        val most = 2 * (minOf(middle, 1920f - middle) - 48f)
        val rest = if (w.second.isEmpty()) "" else "  \u00b7  " + w.second
        val after = who.measureText(rest)
        val first = Kit.cut(w.first, where, most - after)
        val from = middle - (where.measureText(first) + after) / 2
        where.textAlign = Paint.Align.LEFT
        who.textAlign = Paint.Align.LEFT
        c.drawText(first, from, f.y + f.height + 48f, where)
        c.drawText(rest, from + where.measureText(first), f.y + f.height + 48f, who)
    }

    companion object {
        /** What a button does to the photos: the one before, the next one, or null if it isn't for them. */
        fun turn(key: Int): Int? = when (direction(key)) { Dir.LEFT -> -1; Dir.RIGHT -> 1; else -> null }

        /** Turning the sound down shouldn't end anything. */
        fun ignores(key: Int) = key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN || key == KeyEvent.KEYCODE_VOLUME_MUTE

        private const val EDGE = 96f
        private const val LEAN = 8f
        /** When the old words have gone, and when the new begin to come. */
        private const val GO = .2f
        private const val COME = .6f

        private val HOUR = SimpleDateFormat("HH:mm", Locale.UK)
        private val DAY = SimpleDateFormat("EEEE d MMMM", Locale.UK)
    }
}
