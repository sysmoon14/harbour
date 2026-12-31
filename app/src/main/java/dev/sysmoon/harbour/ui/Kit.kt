package dev.sysmoon.harbour.ui

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import android.view.KeyEvent
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Pen
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Strokes
import java.util.WeakHashMap
import kotlin.math.abs

/** Colours, type and icons from the designs. Everything is laid out on a 1920 by 1080 grid. The colours are the first [Skin]'s: see there for the others. */
object Kit {
    const val INK = 0xFF060B14.toInt()
    const val TEXT = 0xFFF3F6FA.toInt()
    const val MUTED = 0xFFB4BFCE.toInt()
    const val GOLD = 0xFFF2C14E.toInt()
    const val LIVE = 0xFFFF6B6F.toInt()
    const val CHIP = 0xFF14253B.toInt()
    const val LIT = 0xFFF3E3B4.toInt()
    const val LIT_TEXT = 0xFF1B1606.toInt()
    const val LIT_SUB = 0xFF4A3D12.toInt()

    /** A child's screen: brighter yellow, and navy where grown-ups have black. */
    const val SUN = 0xFFFFD23F.toInt()
    const val NAVY = 0xFF0A1A5C.toInt()
    private const val SHADE = 0x8C061454.toInt()

    private lateinit var grown: List<Typeface>
    private lateinit var small: List<Typeface>
    private lateinit var fonts: (List<String>) -> List<Typeface>
    /** The lettering that's on: the skin's, or a child's. */
    private lateinit var faces: List<Typeface>
    val display get() = faces[0]
    val body get() = faces[1]
    val strong get() = faces[2]

    /** A child is watching, so everything is rounder and brighter. */
    var young = false
        private set
    /** What everything is drawn in. A child's screen is the first one, in clothes of its own. */
    var skin = Skin.HARBOUR
        private set
    val gold get() = if (young) SUN else GOLD
    /** For words on [gold]. */
    val ink get() = if (young) NAVY else INK
    /** How a paint was asked for, so that it can be made over for another skin. */
    private class Made(val colour: Int, val spacing: Float = 0f)
    private val made = WeakHashMap<Paint, Made>()
    private fun <T : Paint> T.keep(how: Made) = apply { synchronized(made) { made[this] = how } }

    fun load(context: Context) {
        if (::grown.isInitialized) return
        val assets = context.applicationContext.assets
        // Each is told from the others by which one it is, so two from the same file have to be two all the same.
        fonts = { names -> names.mapIndexed { i, it -> if (names.indexOf(it) == i) Typeface.createFromAsset(assets, "$it.ttf") else Typeface.Builder(assets, "$it.ttf").setWeight(400 + 100 * i).build() } }
        grown = fonts(Skin.HARBOUR.fonts)
        faces = grown
        dress(young)
    }

    /** Main thread. Changes the colours and lettering of everything there is; what has been measured needs measuring again. */
    fun dress(child: Boolean) {
        val next = if (child) Skin.HARBOUR else Skin.chosen
        if (child == young && next === skin) return
        if (child && !::small.isInitialized) small = fonts(CHILD)
        val from = faces
        val had = skin
        young = child
        skin = next
        faces = if (child) small else if (next === Skin.HARBOUR) grown else fonts(next.fonts)
        val to = faces
        synchronized(made) {
            for ((p, how) in made) {
                from.indexOf(p.typeface).let { if (it >= 0) p.typeface = to[it] }
                if (had === next) continue
                // How much of it is there may have been changed since, and is then up to whoever draws it.
                val seen = p.alpha
                val own = had.tone(how.colour) ushr 24
                p.color = next.tone(how.colour)
                if (seen != own) p.alpha = seen
                if (how.spacing != 0f) p.letterSpacing = how.spacing
            }
        }
    }
    private val CHILD = listOf("fredoka600", "nunito700", "nunito800")

    fun text(face: Typeface, size: Float, colour: Int, tracking: Float = 0f) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face
        textSize = size
        color = skin.tone(colour)
        letterSpacing = tracking / size
    }.keep(Made(colour, tracking / size))

    /** For words drawn into a picture that is kept: always the same, whoever is watching. Any thread. */
    fun print(size: Float, colour: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = grown[0]; textSize = size; color = colour }

    /** Words straight on the background. A child's is bright, so there they stand on a little navy edge. */
    fun words(c: Canvas, s: String, x: Float, y: Float, p: Paint, drop: Float = 3f) {
        if (young) {
            val own = p.color
            p.color = SHADE
            // Its edge fades with it.
            if (own ushr 24 != 255) p.alpha = p.alpha * (own ushr 24) / 255
            c.drawText(s, x, y + drop, p)
            p.color = own
        }
        c.drawText(s, x, y, p)
    }

    /** [s], or as much of it as fits in [width] with an ellipsis. */
    fun cut(s: String, p: Paint, width: Float): String {
        if (p.measureText(s) <= width) return s
        val n = p.breakText(s, true, (width - p.measureText("\u2026")).coerceAtLeast(0f), null)
        return s.take(n).trimEnd() + "\u2026"
    }

    /** [s] in lines that fit [width], [most] of them, the last cut short if it must be. A [Prompt] is measured with its buttons. */
    fun wrap(s: String, p: Paint, width: Float, most: Int): List<String> {
        if (s.isEmpty()) return emptyList()
        val out = arrayListOf("")
        for (w in s.split(' ')) { val next = if (out.last().isEmpty()) w else out.last() + " " + w; if (out.last().isNotEmpty() && Prompts.width(next, p) > width) out += w else out[out.lastIndex] = next }
        return (if (out.size > most) out.take(most - 1) + out.drop(most - 1).joinToString(" ") else out).map { Prompts.cut(it, p, width) }
    }

    fun fill(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = skin.tone(colour) }.keep(Made(colour))

    fun stroke(colour: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = skin.tone(colour)
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }.keep(Made(colour))

    /** What goes round whatever is highlighted. */
    fun ring(width: Float, colour: Int = GOLD) = stroke(colour, width)

    /** The same in every skin: a code to scan has to stay black on white. */
    fun plain(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }

    /** [colour], for words on [gold]. The first skin has browns for some of them, and the others the one ink for all. */
    fun on(colour: Int) = if (skin === Skin.HARBOUR) colour else INK

    /** [colour] as the skin has it, for what isn't drawn with a paint from here. */
    fun tone(colour: Int) = skin.tone(colour)
}

/**
 * Draws a [Prompt], with each button in it drawn as one: a box with its name or its arrow in, the same wherever it is. The button is
 * what's gold, so the words by it are white; with no button in it, it's only words and they're drawn as they come. Main thread.
 */
object Prompts {
    /** Words or a button, and how far it is from what's before it, in the size of the words. */
    private class Bit(val text: String, val key: Boolean, val icon: String?, val gap: Float)
    private val laid = object : LinkedHashMap<String, List<Bit>>(64, .75f, true) { override fun removeEldestEntry(old: Map.Entry<String, List<Bit>>) = size > 64 }

    private val name = Kit.text(Kit.strong, 22f, Kit.GOLD).apply { textAlign = Paint.Align.CENTER }
    private val rim = Kit.stroke(Kit.GOLD, 2f)
    private val face = Kit.fill(Kit.GOLD)
    private val arrow = Kit.stroke(Kit.GOLD, 2.6f)
    private const val WHITE = 0xFFE6EBF2.toInt()

    private fun bits(s: String) = laid.getOrPut(s) {
        val out = ArrayList<Bit>()
        var after = 0f
        for (p in Prompt.parts(s)) {
            val said = p.text.trim()
            // One space is by the button it's about, and three are between one prompt and the next.
            fun gap(spaces: Int) = if (spaces >= Prompt.GAP.length) 1.5f else if (spaces > 0) .42f else 0f
            if (p.key) { out += Bit(said, true, Prompt.PICTURED[said], if (out.isEmpty()) 0f else maxOf(after, if (out.last().key) .22f else 0f)); after = 0f; continue }
            val before = maxOf(after, gap(p.text.length - p.text.trimStart().length))
            if (said.isEmpty()) { after = before; continue }
            // "Watch   Hold" is the end of one prompt and the start of the next.
            said.split(Prompt.GAP).forEachIndexed { i, one -> out += Bit(one.trim(), false, null, if (i > 0) 1.5f else if (out.isEmpty()) 0f else before) }
            after = gap(p.text.length - p.text.trimEnd().length)
        }
        out
    }

    private fun wide(b: Bit, p: Paint): Float {
        if (!b.key) return p.measureText(b.text)
        val t = p.textSize
        if (b.icon != null) return t * HIGH
        name.textSize = t * NAME
        return maxOf(t * HIGH, name.measureText(b.text) + t * .92f)
    }

    fun width(s: String, p: Paint): Float = if (!Prompt.has(s)) p.measureText(s) else bits(s).fold(0f) { x, b -> x + b.gap * p.textSize + wide(b, p) }

    /** As much of [s] as fits in [room]: whole prompts while there's more than one, as half of one says nothing. */
    fun cut(s: String, p: Paint, room: Float): String = if (!Prompt.has(s)) Kit.cut(s, p, room) else Prompt.fit(s, room) { width(it, p) }

    /** On the line [y], from [x] or up to it or about it, as [p] is aligned. [over]: straight on a picture, so a child's has an edge to it. */
    fun draw(c: Canvas, s: String, x: Float, y: Float, p: Paint, over: Boolean = false) {
        if (!Prompt.has(s)) { if (over) Kit.words(c, s, x, y, p) else c.drawText(s, x, y, p); return }
        val align = p.textAlign
        val own = p.color
        val seen = own ushr 24
        var at = when (align) { Paint.Align.RIGHT -> x - width(s, p); Paint.Align.CENTER -> x - width(s, p) / 2f; else -> x }
        val t = p.textSize
        p.textAlign = Paint.Align.LEFT
        if (own and 0xFFFFFF == Kit.tone(Kit.gold) and 0xFFFFFF) p.tone = WHITE and 0xFFFFFF or (seen shl 24)
        // Level with the middle of a capital letter.
        val middle = y - t * .364f
        val half = t * HIGH / 2f
        val round = t * .36f
        for (b in bits(s)) {
            at += b.gap * t
            val w = wide(b, p)
            if (!b.key) { if (over) Kit.words(c, b.text, at, y, p) else c.drawText(b.text, at, y, p); at += w; continue }
            val ink = if (Kit.young) Kit.NAVY else Kit.GOLD
            face.tone = if (Kit.young) Kit.SUN else Kit.GOLD
            face.alpha = if (Kit.young) seen else seen * 0x24 / 255
            c.slab(at, middle - half, at + w, middle + half, round, round, face)
            if (!Kit.young) { rim.strokeWidth = t * .076f; rim.alpha = seen; c.slab(at, middle - half, at + w, middle + half, round, round, rim) }
            if (b.icon != null) {
                arrow.tone = ink
                arrow.alpha = seen
                val size = t * .86f
                Icons.draw(c, b.icon, at + (w - size) / 2f, middle - size / 2f, size, arrow)
            } else {
                name.tone = ink
                name.alpha = seen
                name.textSize = t * NAME
                c.drawText(b.text, at + w / 2f, middle + t * NAME * .364f, name)
            }
            at += w
        }
        p.textAlign = align
        p.color = own
    }

    /** How tall a button is, and its lettering, to the size of the words. */
    private const val HIGH = 1.4f
    private const val NAME = .82f
}

/** The remote's arrows and its OK, whatever this remote calls them. */
fun direction(key: Int): Dir? = when (key) {
    KeyEvent.KEYCODE_DPAD_LEFT -> Dir.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> Dir.RIGHT
    KeyEvent.KEYCODE_DPAD_UP -> Dir.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> Dir.DOWN
    else -> null
}

val OK = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)

/** Line icons on a 24 by 24 grid, the same shapes as the designs. */
object Icons {
    private val shapes = mapOf(
        "lamp" to "M8 3h8l3 9H5z M12 12v8 M8 21h8",
        "ambi" to "M7 7h10a1 1 0 0 1 1 1v6a1 1 0 0 1 -1 1H7a1 1 0 0 1 -1 -1V8a1 1 0 0 1 1 -1z M12 3V2 M4 5L3 4 M20 5l1 -1 M3 11H2 M22 11h-1 M4 17l-1 1 M20 17l1 1 M9 20h6",
        "film" to "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2H5a2 2 0 0 1 -2 -2V6a2 2 0 0 1 2 -2z M8 4v16 M16 4v16 M3 9h5 M3 15h5 M16 9h5 M16 15h5",
        "heat" to "M14 14V5a2 2 0 0 0 -4 0v9a4 4 0 1 0 4 0z M12 9v8",
        "cam" to "M3 7h11a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2H3z M16 11l5 -3v8l-5 -3",
        "garage" to "M3 21V9l9 -5 9 5v12 M7 21v-9h10v9 M7 15h10 M7 18h10",
        "tree" to "M12 3l5 7h-3l4 6H6l4 -6H7z M12 16v5",
        "pad" to "M7.500 7h9a5 5 0 0 1 4.800 3.700l1.100 4.300a2.500 2.500 0 0 1 -4.400 2.100l-1.900 -2.600h-8.200l-1.900 2.600a2.500 2.500 0 0 1 -4.400 -2.100l1.100 -4.300a5 5 0 0 1 4.800 -3.700z M8 9.300v3 M6.500 10.800h3 M15 10.800h0.010 M17.300 10.800h0.010",
        "play" to "M8 5l11 7l-11 7z",
        "power" to "M12 3v8 M7 6a8 8 0 1 0 10 0",
        "up" to "M5 15l7 -7 7 7",
        "down" to "M5 9l7 7 7 -7",
        "left" to "M15 5l-7 7 7 7",
        "right" to "M9 5l7 7 -7 7",
        "find" to "M10.500 4a6.500 6.500 0 1 0 0.010 0z M15.500 15.500L20.500 20.500",
        "mic" to "M12 3a3 3 0 0 0 -3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0 -3 -3z M6 11a6 6 0 0 0 12 0 M12 17v4 M9 21h6",
        "back" to "M9 5h11a1 1 0 0 1 1 1v12a1 1 0 0 1 -1 1H9l-6 -7z M12 9.500l5 5 M17 9.500l-5 5",
        "space" to "M4 10v5h16v-5",
        "clock" to "M12 3a9 9 0 1 0 0.010 0z M12 7v5l3.500 2",
        "fire" to "M12 3c1 4 5 5.500 5 10.500a5 5 0 0 1 -10 0c0 -2 1 -3.500 2 -4.500c0.500 1.500 1.500 2 2 2c0.500 -2.500 -0.500 -5 1 -8z",
        "stop" to "M7 7h10v10H7z",
        "snow" to "M12 3v18 M4.200 7.500l15.600 9 M4.200 16.500l15.600 -9",
        "drop" to "M12 3l5 7.500a6 6 0 1 1 -10 0z",
        "fan" to "M12 10.500a1.500 1.500 0 1 0 0.010 0z M12 10.500c-3 -7 4 -8.500 3 -3 M13.300 12.800c7.500 0.500 5.500 7.500 1 4.200 M10.700 12.800c-4.500 6 -8.500 0 -3.700 -1.500",
        "sun" to "M12 8a4 4 0 1 0 0.010 0z M12 2.500v2 M12 19.500v2 M2.500 12h2 M19.500 12h2 M5.300 5.300l1.400 1.400 M17.300 17.300l1.400 1.400 M5.300 18.700l1.400 -1.400 M17.300 6.700l1.400 -1.400",
        "moon" to "M19 14.500A8 8 0 0 1 9.500 5A8 8 0 1 0 19 14.500z",
        "cloud" to "M7 18.500a4 4 0 0 1 -0.500 -7.970a5.500 5.500 0 0 1 10.700 0.970a3.500 3.500 0 0 1 0.300 7z",
        "rain" to "M7 14.500a4 4 0 0 1 -0.500 -7.970a5.500 5.500 0 0 1 10.700 0.970a3.500 3.500 0 0 1 0.300 7z M8.500 18l-1 3 M12.500 18l-1 3 M16.500 18l-1 3",
        "bolt" to "M13 3l-7 11h6l-1 7 7 -11h-6z",
        "fog" to "M4 8h16 M6 12h12 M4 16h16",
        "wind" to "M3 9h11a2.500 2.500 0 1 0 -2.500 -2.500 M3 14h15a2.500 2.500 0 1 1 -2.500 2.500",
        "bell" to "M6 16v-5a6 6 0 0 1 12 0v5l1.500 2h-15z M10 21h4",
        "plus" to "M12 5.500v13 M5.500 12h13",
        "tick" to "M5.500 12.500l4.500 4.500 9 -10",
        "dot" to "M12 9a3 3 0 1 0 0.01 0z",
        "gear" to "M10.19 5.24 L10.42 2.53 L13.58 2.53 L13.81 5.24 L15.50 5.94 L17.57 4.18 L19.82 6.43 L18.06 8.50 L18.76 10.19 L21.47 10.42 L21.47 13.58 L18.76 13.81 L18.06 15.50 L19.82 17.57 L17.57 19.82 L15.50 18.06 L13.81 18.76 L13.58 21.47 L10.42 21.47 L10.19 18.76 L8.50 18.06 L6.43 19.82 L4.18 17.57 L5.94 15.50 L5.24 13.81 L2.53 13.58 L2.53 10.42 L5.24 10.19 L5.94 8.50 L4.18 6.43 L6.43 4.18 L8.50 5.94z M12 8.800a3.200 3.200 0 1 0 0.010 0z",
        "star" to "M12 3.4l2.500 5.400 5.900 0.700 -4.400 4 1.200 5.800 -5.200 -2.900 -5.200 2.900 1.200 -5.800 -4.400 -4 5.900 -0.700z",
        "heart" to "M12 20.300c-5.500 -3.600 -9 -6.900 -9 -11a4.800 4.800 0 0 1 9 -2.400a4.800 4.800 0 0 1 9 2.400c0 4.100 -3.500 7.400 -9 11z",
        "parts" to "M5.500 5h13a2.500 2.500 0 0 1 2.500 2.500v9a2.500 2.500 0 0 1 -2.500 2.500h-13a2.500 2.500 0 0 1 -2.500 -2.500v-9a2.500 2.500 0 0 1 2.500 -2.500z M9 5v14 M15 5v14",
        "cast" to "M9 5a3.200 3.200 0 1 0 0.010 0z M3 19c0 -3.800 2.500 -6 6 -6c3.500 0 6 2.200 6 6 M15.500 5.300a3 3 0 0 1 0 5.800 M17.500 13.400c2.200 0.800 3.500 2.700 3.500 5.600",
        "words" to "M5.500 5h13a2.500 2.500 0 0 1 2.500 2.500v9a2.500 2.500 0 0 1 -2.500 2.500h-13a2.500 2.500 0 0 1 -2.500 -2.500v-9a2.500 2.500 0 0 1 2.500 -2.500z M7 14.500h5 M14.500 14.500h2.500 M7 11h2.500 M12 11h5",
        "mute" to "M4 9.500v5h3.500l4.500 4v-13l-4.500 4z M16 9.500l5 5 M21 9.500l-5 5",
        "sound" to "M4 9.500v5h3.500l4.500 4v-13l-4.500 4z M15.500 9a4.500 4.500 0 0 1 0 6 M18 6.500a8 8 0 0 1 0 11",
        "version" to "M4 9h11v11h-11z M9 9v-5h11v11h-5",
        "next" to "M6 5l9 7l-9 7z M18.500 5v14",
        "more" to "M5 10.800a1.200 1.200 0 1 0 0.010 0z M12 10.800a1.200 1.200 0 1 0 0.010 0z M19 10.800a1.200 1.200 0 1 0 0.010 0z",
        "shuffle" to "M3 7h3.500c4 0 6.500 10 10.500 10h4 M3 17h3.500c1.500 0 2.800 -1.400 4 -3.100 M13 10.100c1.200 -1.700 2.500 -3.100 4 -3.100h4 M18 4l3 3 -3 3 M18 14l3 3 -3 3",
        "again" to "M5 5v5h5 M5.600 10a7.500 7.500 0 1 1 -1 4",
        "live" to "M12 10a2 2 0 1 0 0.010 0z M8 8a5.700 5.700 0 0 0 0 8 M16 8a5.700 5.700 0 0 1 0 8 M5.200 5.200a9.600 9.600 0 0 0 0 13.600 M18.800 5.200a9.600 9.600 0 0 1 0 13.600",
        "picture" to "M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2z M7 12.500v-3.500h3.500 M17 11.500v3.500h-3.500",
        "match" to "M5 4.500h14a2 2 0 0 1 2 2v8.500a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-8.500a2 2 0 0 1 2 -2z M8.500 20.500h7 M6.500 11h2.500l2 -3.500 2.500 6 1.500 -2.500h2.500",
        "house" to "M3.500 11.500L12 4l8.500 7.500 M6 9.600V20h12V9.600 M10 20v-5.500h4V20",
        "ball" to "M12 3a9 9 0 1 0 0.010 0z M12 8l3.800 2.760 -1.450 4.470h-4.700l-1.450 -4.470z M12 8V3.200 M15.800 10.760l4.600 -1.500 M14.350 15.230l2.900 4 M9.650 15.230l-2.900 4 M8.200 10.760l-4.600 -1.500",
        "note" to "M9 18V6l11 -2.500v12.500 M6 15.500a2.700 2.700 0 1 0 0.010 0z M17 13.500a2.700 2.700 0 1 0 0.010 0z",
        "repeat" to "M17 2l4 4 -4 4 M3 11v-1a4 4 0 0 1 4 -4h14 M7 22l-4 -4 4 -4 M21 13v1a4 4 0 0 1 -4 4H3",
        "clear" to "M3 6h12 M3 12h9 M3 18h7 M16 14l5 5 M21 14l-5 5",
        "speaker" to "M7 3h10v18H7z M12 13.200a2.800 2.800 0 1 0 0.010 0z M12 7.200v0.010",
        "pause" to "M8 5v14 M16 5v14",
        "away" to "M7 18.500a4 4 0 0 1 -0.500 -7.970a5.500 5.500 0 0 1 10.700 0.970a3.500 3.500 0 0 1 0.300 7z M9.500 12l5 4.500 M14.500 12l-5 4.500",
        "info" to "M12 3a9 9 0 1 0 0.010 0z M12 11v5.500 M12 7.500v0.100",
        "sort" to "M4 7h16 M7 12h10 M10 17h4",
        "cross" to "M6 6l12 12 M18 6l-12 12",
        "plug" to "M4 7.500h16v5.500l-3 3.500H7l-3 -3.500z M8.500 12h7",
        "me" to "M12 4a4 4 0 1 0 0.010 0z M4.500 20c0 -4 3.300 -6.500 7.500 -6.500c4.200 0 7.500 2.500 7.500 6.500",
        "tv" to "M5 5.500h14a2 2 0 0 1 2 2v8.500a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-8.500a2 2 0 0 1 2 -2z M8.500 21h7",
        "apps" to "M5.500 4h3a1.500 1.500 0 0 1 1.500 1.500v3a1.500 1.500 0 0 1 -1.500 1.500h-3a1.500 1.500 0 0 1 -1.500 -1.500v-3a1.500 1.500 0 0 1 1.500 -1.500z M15.500 4h3a1.500 1.500 0 0 1 1.500 1.500v3a1.500 1.500 0 0 1 -1.500 1.500h-3a1.500 1.500 0 0 1 -1.500 -1.500v-3a1.500 1.500 0 0 1 1.500 -1.500z M5.500 14h3a1.500 1.500 0 0 1 1.500 1.500v3a1.500 1.500 0 0 1 -1.500 1.500h-3a1.500 1.500 0 0 1 -1.500 -1.500v-3a1.500 1.500 0 0 1 1.500 -1.500z M15.500 14h3a1.500 1.500 0 0 1 1.500 1.500v3a1.500 1.500 0 0 1 -1.500 1.500h-3a1.500 1.500 0 0 1 -1.500 -1.500v-3a1.500 1.500 0 0 1 1.500 -1.500z",
        "recap" to "M4.200 9.500a8.300 8.300 0 1 1 -0.400 4 M3.800 4.800v4.900h4.900 M12 7.600v4.900l3.400 2",
        "ask" to "M5.500 4h13a2.500 2.500 0 0 1 2.500 2.500v8a2.500 2.500 0 0 1 -2.500 2.500h-6.500l-4.500 4v-4h-2a2.500 2.500 0 0 1 -2.500 -2.500v-8a2.500 2.500 0 0 1 2.500 -2.500z M9.700 8.500a2.300 2.300 0 1 1 3.400 2.100c-0.800 0.450 -1.100 0.900 -1.100 1.700 M12 14.400v0.100",
    )
    private val cache = HashMap<String, Path>()

    fun draw(canvas: Canvas, name: String, x: Float, y: Float, size: Float, paint: Paint) {
        val path = cache.getOrPut(name) { path(shapes[name] ?: shapes.getValue("dot")) }
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(size / 24f, size / 24f)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun path(data: String) = Path().apply {
        Strokes.trace(data, object : Pen {
            override fun move(x: Float, y: Float) = moveTo(x, y)
            override fun line(x: Float, y: Float) = lineTo(x, y)
            override fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = cubicTo(x1, y1, x2, y2, x, y)
            override fun close() = this@apply.close()
        })
    }
}

/**
 * A number that slides to its target inside a view's own drawing.
 *
 * A new target starts from wherever the value is now, so fast presses never
 * queue up behind an animation. Nothing is redrawn once it arrives. With animations
 * turned off in the TV's settings it is there at once, unless it only [fades]: one
 * picture turning into another isn't movement, and a sudden cut is worse.
 */
class Glide(private val view: View, start: Float, private var ms: Int, private val fades: Boolean = false) {
    private var from = start
    private var started = 0L
    private var gentle = false
    private var ease: TimeInterpolator? = null
    var target = start
        private set
    var value = start
        private set

    /** [gentle] sets off slowly as well as arriving slowly: for something leaving, rather than answering a press. Or it goes by an [ease] of its own. */
    fun to(next: Float, ms: Int = this.ms, gentle: Boolean = false, ease: TimeInterpolator? = null) {
        if (next == target) return
        if (!fades && !ValueAnimator.areAnimatorsEnabled()) return snap(next)
        this.gentle = gentle
        this.ease = ease
        this.ms = ms
        from = value
        target = next
        started = AnimationUtils.currentAnimationTimeMillis()
        view.invalidate()
    }

    fun snap(next: Float) {
        from = next
        target = next
        value = next
        view.invalidate()
    }

    /** Call once per draw. */
    fun step(): Float {
        if (value == target) return value
        val t = ((AnimationUtils.currentAnimationTimeMillis() - started) / ms.toFloat()).coerceIn(0f, 1f)
        val rest = 1f - t
        value = if (t >= 1f) target else from + (target - from) * (ease?.getInterpolation(t) ?: if (gentle) t * t * (3f - 2f * t) else 1f - rest * rest * rest)
        if (value != target) view.postInvalidateOnAnimation()
        return value
    }

    companion object {
        /** For something that crosses the screen: slowly off, and settling as it arrives. */
        val SWEEP = PathInterpolator(.6f, 0f, .2f, 1f)
        val EVEN = LinearInterpolator()
    }
}

/**
 * Which one in a grid is highlighted. Along a row that slides from one to the next. To another row it goes straight there
 * while the one it has left settles: on its way through all those between, every one of them would light up.
 */
class Roam(view: View, ms: Int) {
    private val along = Glide(view, 0f, ms)
    private val settling = Glide(view, 0f, ms)
    private var at = 0
    private var row = 0
    private var left = -1

    fun snap(i: Int, row: Int) { at = i; this.row = row; left = -1; along.snap(i.toFloat()); settling.snap(0f) }

    fun to(i: Int, row: Int) {
        if (row == this.row) along.to(i.toFloat())
        else if (i != at) { left = at; along.snap(i.toFloat()); settling.snap(1f); settling.to(0f) }
        at = i
        this.row = row
    }

    /** Call once per draw. */
    fun step() { along.step(); settling.step() }

    /** How much of the highlight is on this one. */
    fun lift(i: Int): Float = maxOf((1f - abs(i - along.value)).coerceIn(0f, 1f), if (i == left) settling.value else 0f)
}
