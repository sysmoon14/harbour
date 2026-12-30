package dev.sysmoon.harbour.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathEffect
import android.graphics.RectF
import android.graphics.Shader
import dev.sysmoon.harbour.Hub
import kotlin.reflect.KProperty

/**
 * What Harbour is wearing: colours, lettering, how round things are and what the panels are made of. Where everything is stays the same.
 *
 * All the colours written down in the drawing code are the first skin's, and stay as they are there. The others each say what those
 * turn into, so nothing that draws has to know which one is on: a [Paint] from [Kit] has the right colour already and gets the new
 * one when that changes, and one that's coloured as it's drawn uses [tone].
 */
class Skin private constructor(
    val id: String,
    val label: String,
    /** For large words, for ordinary ones, and for those that matter. */
    internal val fonts: List<String>,
    private val dye: Dye? = null,
    /** How much of its roundness everything keeps. */
    val round: Float = 1f,
    /** How thick the highlight's edge is, beside the first skin's. */
    val ring: Float = 1f,
    /** The highlight's edge is a row of light bulbs. */
    val bulbs: Boolean = false,
    /** Large words are set close together, which only suits some lettering. */
    val tight: Float = 1f,
    /** How solid the panels are, out of 255, with an edge of [rim]. Nought is frosted glass, which is the first skin's own. */
    val solid: Int = 0,
    val rim: Int = 0,
    val rimWidth: Float = 1.5f,
    /** Pictures are seen through this, but for the one the highlight is on. */
    val lamp: ColorFilter? = null,
    /** Over all of a picture behind the menus, as well as what's behind the words. */
    val veil: Int = 0,
    /** Drawn when there's no picture behind the menus. */
    internal val ground: ((Canvas) -> Unit)? = null,
    /** A title's name is in the skin's own lettering, never the title's: that's a picture, and mostly a white one. */
    val letters: Boolean = false,
    /** Dark words on pale, rather than the other way about. */
    val light: Boolean = false,
    /** The picture behind the menus is made of coloured blocks. */
    val blocks: Boolean = false,
) {
    /**
     * What the first skin's colours turn into. Its darks go from [floor], which is what fades in behind words, to [raised], for something
     * standing out from that. [line] is for its whites, which are nearly all see-through: edges, tracks and plates. With a [wash] the
     * faintest of those are that instead. [ink] is for words on [gold], and [page] what's there before there's anything else.
     */
    internal class Dye(
        val floor: Int, val raised: Int, val ink: Int, val text: Int, val soft: Int, val muted: Int, val gold: Int, val live: Int,
        val lit: Int, val litText: Int, val litSub: Int, val line: Int, val wash: Int = 0,
        /** For a card with no picture, which has a colour of its own. */
        val plate: (Int) -> Int = { it },
    )

    val frosted get() = solid == 0

    /** What [colour] is in this skin. How see-through it is stays the same. One that isn't the first skin's own is left alone. */
    fun tone(colour: Int): Int {
        val d = dye ?: return colour
        val rgb = colour and 0xFFFFFF
        val to = when (rgb) {
            0xF3F6FA -> d.text
            0xD5DDE6, 0xE3E8EF, 0xE6EBF2, 0xB9CBD8 -> d.soft
            0xB4BFCE, 0x8D9BB0 -> d.muted
            0xF2C14E -> d.gold
            0x060B14 -> d.ink
            0xFF6B6F -> d.live
            0xF3E3B4 -> d.lit
            0x1B1606 -> d.litText
            0x4A3D12, 0x8A6A12, 0x8E1018 -> d.litSub
            0xFFFFFF -> { if (d.wash != 0 && colour ushr 24 in 1..FAINT) return d.wash; d.line }
            0x020409, 0x04080F, 0x050A12, 0x070D17, 0x08101D, 0x080F19, 0x080F1A, 0x0A1322, 0x0B1420, 0x0B1422, 0x0B1626, 0x0F1B2D, 0x101C2B,
            0x122639, 0x14253B, 0x16263C, 0x1B2440, 0x1B2F4A, 0x22344E, 0x263E5E, 0x2A3B54, 0x33497A, 0x5470AB ->
                mix(d.floor, d.raised, (((rgb and 255) - LOW) / (HIGH - LOW).toFloat()).coerceIn(0f, 1f))
            else -> return colour
        }
        return colour and 0xFF000000.toInt() or (to and 0xFFFFFF)
    }

    /** The colour of a card without its picture. */
    fun plate(colour: Int): Int = tone(colour).let { if (it != colour) it else dye?.plate?.invoke(colour) ?: colour }

    companion object {
        private const val LOW = 0x0F
        private const val HIGH = 0x5E
        /** Up to here a white is only there to lift something off what's behind it. */
        private const val FAINT = 0x5F

        private fun mix(a: Int, b: Int, t: Float): Int {
            fun one(shift: Int) = (a ushr shift and 255).let { it + (((b ushr shift and 255) - it) * t).toInt() } shl shift
            return 0xFF000000.toInt() or one(16) or one(8) or one(0)
        }

        val HARBOUR = Skin("harbour", "Harbour", listOf("outfit600", "inter500", "inter600"))

        /** An old cinema: dark red velvet, and light bulbs round whatever is picked. */
        val PICTURE_HOUSE = Skin("picture-house", "Picture house", listOf("limelight400", "jost500", "jost600"),
            Dye(floor = 0x12040A, raised = 0x6E1F2E, ink = 0x1E0710, text = 0xFBF0DC, soft = 0xEBD6BC, muted = 0xD0AE95, gold = 0xFFBE45, live = 0xFF7D62,
                lit = 0xFCE5B0, litText = 0x2C0B12, litSub = 0x70331F, line = 0xFFDFB0),
            round = .45f, ring = 1.7f, bulbs = true, tight = 0f, solid = 0xF0, rim = 0xB3D9A24A.toInt(), rimWidth = 2f, ground = Grounds::curtain)

        /** A sea chart, and the only one that's light: ink on paper, with magenta for what matters, as on the real ones. */
        val CHART = Skin("chart", "Sea chart", listOf("oldstandard700", "cabin500", "cabin600"),
            Dye(floor = 0xFAF5E6, raised = 0xC4DEE6, ink = 0xFFFAEC, text = 0x13242E, soft = 0x2B3E48, muted = 0x4A5D66, gold = 0xB01068, live = 0xC22B1C,
                lit = 0xF2DC9B, litText = 0x13242E, litSub = 0x57461A, line = 0x163744, plate = { pastel(it) }),
            round = .4f, tight = .4f, solid = 0xF2, rim = 0x8C163744.toInt(), veil = 0x73FAF5E6, ground = Grounds::chart, letters = true, light = true)

        /** For a dark room, as on a ship's bridge at night: black and dim red, with every picture turned down but the one that's picked. */
        val NIGHT_WATCH = Skin("night-watch", "Night watch", listOf("b612mono700", "b612400", "b612700"),
            Dye(floor = 0x000000, raised = 0x3A0E0A, ink = 0x0A0000, text = 0xF08470, soft = 0xD8705C, muted = 0xC06252, gold = 0xFF4A30, live = 0xFF8A3D,
                lit = 0x5E150D, litText = 0xFFC2B4, litSub = 0xE08E7C, line = 0xFF5A44, plate = { night(it) }),
            round = .6f, tight = 0f, solid = 0xF2, rim = 0x73FF4A30, veil = 0x80000000.toInt(), ground = Grounds::radar,
            lamp = ColorMatrixColorFilter(floatArrayOf(
                .26f, .36f, .08f, 0f, 0f,
                .06f, .14f, .03f, 0f, 0f,
                .04f, .09f, .03f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f)))

        /** The telly's own pages, as they were: seven bright colours on black, and nothing round. */
        val TELETEXT = Skin("teletext", "Teletext", listOf("vt323tall", "vt323", "vt323"),
            Dye(floor = 0x000000, raised = 0x0000C8, ink = 0x000000, text = 0xFFFFFF, soft = 0x00FF00, muted = 0x00FFFF, gold = 0xFFFF00, live = 0xFF3B3B,
                lit = 0x00FFFF, litText = 0x000000, litSub = 0x0000A0, line = 0xFFFFFF, wash = 0xFF0000A8.toInt(), plate = { 0xFF0000C8.toInt() }),
            round = 0f, ring = 1.4f, tight = 0f, solid = 0xFF, rim = 0xFF00FFFF.toInt(), rimWidth = 3f, veil = 0x59000000, ground = Grounds::mosaic, letters = true, blocks = true)

        val ALL = listOf(HARBOUR, PICTURE_HOUSE, CHART, NIGHT_WATCH, TELETEXT)

        /** The same colour, as it would be on a map. */
        private fun pastel(c: Int): Int = FloatArray(3).let { hsv -> Color.colorToHSV(c, hsv); hsv[1] *= .3f; hsv[2] = .86f; Color.HSVToColor(hsv) }

        /** What a red light would leave of a colour. */
        private fun night(c: Int): Int {
            val light = ((c ushr 16 and 255) * .3f + (c ushr 8 and 255) * .59f + (c and 255) * .11f) / 255f
            return mix(0x140403, 0x7A2418, light)
        }

        /** The one that has been chosen on this TV. A child's screen has its own look, and never wears it. */
        var chosen: Skin
            get() = Hub.prefs.getString(KEY, null).let { id -> ALL.firstOrNull { it.id == id } } ?: HARBOUR
            set(v) = Hub.prefs.edit().putString(KEY, v.id).apply()
        const val KEY = "skin"

        /** The highlight's edge when it's light bulbs: dots, so far apart. */
        internal val BULBS: PathEffect = DashPathEffect(floatArrayOf(.01f, 17.5f), 0f)
    }
}

/** What this colour of the first skin's is in the one that's on. */
var Paint.tone: Int
    get() = color
    set(v) { color = Kit.skin.tone(v) }

/** A box with its corners off, as far as the skin has them off. */
fun Canvas.slab(l: Float, t: Float, r: Float, b: Float, rx: Float, ry: Float, p: Paint) = Kit.skin.round.let { drawRoundRect(l, t, r, b, rx * it, ry * it, p) }
fun Canvas.slab(box: RectF, rx: Float, ry: Float, p: Paint) = Kit.skin.round.let { drawRoundRect(box, rx * it, ry * it, p) }
fun Path.addSlab(box: RectF, r: Float) = (r * Kit.skin.round).let { addRoundRect(box, it, it, Path.Direction.CW) }

/**
 * What goes over the foot of a picture so that there can be words on it: nothing at [top], and [much] of it out of 255 by [foot]. Under dark
 * words it comes on sooner, as most pictures are dark as well.
 */
fun fade(top: Float, foot: Float, much: Int): Shader {
    val none = Kit.tone(0x0004080F)
    fun some(part: Float) = none and 0xFFFFFF or ((much * part).toInt() shl 24)
    return if (Kit.skin.light) LinearGradient(0f, top, 0f, foot, intArrayOf(none, some(.8f), some(1f)), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        else LinearGradient(0f, top, 0f, foot, none, some(1f), Shader.TileMode.CLAMP)
}

/** Something made for the skin that's on, and made again once there's another: a gradient, or a shape to cut with. Main thread. */
class Fitted<T : Any>(private val make: () -> T) {
    private var of: Skin? = null
    private lateinit var made: T
    operator fun getValue(owner: Any?, name: KProperty<*>): T {
        val now = Kit.skin
        if (of !== now) { made = make(); of = now }
        return made
    }
}
