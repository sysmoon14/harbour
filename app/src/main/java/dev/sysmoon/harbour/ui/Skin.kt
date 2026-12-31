package dev.sysmoon.harbour.ui

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import dev.sysmoon.harbour.Hub
import kotlin.reflect.KProperty

/** How the home screen, the guide, a title's page and the room's controls are laid out. Everything else keeps its places. */
enum class Plan {
    /** Words over a picture that fills the screen, with a row of cards under them. */
    HARBOUR,
    /** One large picture at a time, with nothing else to look at. */
    FOCUS,
    /** Tall posters in rows, and the sections down the side. */
    GALLERY,
}

/**
 * What Harbour is wearing: how it's laid out, its colours and lettering, how round things are and what the panels are made of.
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
    val plan: Plan,
    private val dye: Dye? = null,
    /** How much of its roundness everything keeps. */
    val round: Float = 1f,
    /** How solid the panels are, out of 255, with an edge of [rim]. Nought is frosted glass, which is the first skin's own. */
    val solid: Int = 0,
    val rim: Int = 0,
    val rimWidth: Float = 1.5f,
    /** What the menus stand on, and what a tile of them is made of. */
    val page: Int = 0xFF060B14.toInt(),
    val tile: Int = 0xFF14253B.toInt(),
    /** Something set into a tile. */
    val well: Int = 0xFF1B2F4A.toInt(),
) {
    /**
     * What the first skin's colours turn into. Its darks go from [floor], which is what fades in behind words, to [raised], for something
     * standing out from that. [line] is for its whites, which are nearly all see-through: edges, tracks and plates.
     * [ink] is for words on [gold].
     */
    internal class Dye(
        val floor: Int, val raised: Int, val ink: Int, val text: Int, val soft: Int, val muted: Int, val gold: Int, val live: Int,
        val lit: Int, val litText: Int, val litSub: Int, val line: Int,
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
            0xFFFFFF -> d.line
            0x020409, 0x04080F, 0x050A12, 0x070D17, 0x08101D, 0x080F19, 0x080F1A, 0x0A1322, 0x0B1420, 0x0B1422, 0x0B1626, 0x0F1B2D, 0x101C2B,
            0x122639, 0x14253B, 0x16263C, 0x1B2440, 0x1B2F4A, 0x22344E, 0x263E5E, 0x2A3B54, 0x33497A, 0x5470AB ->
                mix(d.floor, d.raised, (((rgb and 255) - LOW) / (HIGH - LOW).toFloat()).coerceIn(0f, 1f))
            else -> return colour
        }
        return colour and 0xFF000000.toInt() or (to and 0xFFFFFF)
    }

    companion object {
        private const val LOW = 0x0F
        private const val HIGH = 0x5E

        private fun mix(a: Int, b: Int, t: Float): Int {
            fun one(shift: Int) = (a ushr shift and 255).let { it + (((b ushr shift and 255) - it) * t).toInt() } shl shift
            return 0xFF000000.toInt() or one(16) or one(8) or one(0)
        }

        val HARBOUR = Skin("harbour", "Harbour", listOf("outfit600", "inter500", "inter600"), Plan.HARBOUR)

        /** Black, lit by whatever picture is up. */
        val FOCUS = Skin("focus", "Focus", listOf("manrope700", "manrope500", "manrope600"), Plan.FOCUS,
            Dye(floor = 0x000000, raised = 0x3A3A3E, ink = 0x000000, text = 0xFFFFFF, soft = 0xE2E2E4, muted = 0xABABB0, gold = 0xFFFFFF, live = 0xFF5A52,
                lit = 0xFFDA85, litText = 0x2B1D00, litSub = 0x604A14, line = 0xFFFFFF),
            round = 1.35f, solid = 0xF5, rim = 0x24FFFFFF, page = 0xFF000000.toInt(), tile = 0xFF1C1C1F.toInt(), well = 0xFF2A2A2E.toInt())

        /** The green of a gallery wall, and otherwise only the pictures. */
        val GALLERY = Skin("gallery", "Gallery", listOf("hanken600", "hanken500", "hanken600"), Plan.GALLERY,
            Dye(floor = 0x0F1714, raised = 0x3C4B43, ink = 0x0F1714, text = 0xEEF2EE, soft = 0xD3DCD6, muted = 0xA3B0A8, gold = 0xC5E8CF, live = 0xFF6F66,
                lit = 0xEEF2EE, litText = 0x0F1714, litSub = 0x3F4F46, line = 0xE3F0E8),
            solid = 0xFF, rim = 0x14E3F0E8, page = 0xFF0F1714.toInt(), tile = 0xFF1B2621.toInt(), well = 0xFF26332D.toInt())

        /** Those there are to choose from. */
        val ALL = listOf(HARBOUR, FOCUS, GALLERY)

        /** The one that has been chosen on this TV. A child's screen has its own look, and never wears it. */
        var chosen: Skin
            get() = if (Hub.here) of(Hub.prefs.getString(KEY, null)) else told
            set(v) = Hub.prefs.edit().putString(KEY, v.id).apply()
        const val KEY = "skin"

        /** A film, a trailer and a game each run apart from the home screen, with no settings to look in. What opens one says which it is. */
        fun told(by: Intent) { told = of(by.getStringExtra(KEY)) }
        private var told = HARBOUR
        private fun of(id: String?) = ALL.firstOrNull { it.id == id } ?: HARBOUR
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

/** What goes over the foot of a picture so that there can be words on it: nothing at [top], and [much] of it out of 255 by [foot]. */
fun fade(top: Float, foot: Float, much: Int): Shader {
    val none = Kit.tone(0x0004080F)
    return LinearGradient(0f, top, 0f, foot, none, none and 0xFFFFFF or (much shl 24), Shader.TileMode.CLAMP)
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
