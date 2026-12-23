package dev.sysmoon.harbour.core

import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Choosing another picture of the same film or show, for behind the cards. */
object Others {
    /** [small] is a preview to compare, and [big] the one to fill a screen with. */
    data class Choice(val small: String, val big: String)

    /**
     * Silo's list, best liked first as it comes: only wide pictures without words on, and big enough to fill a screen without
     * being stretched. The addresses in it are of previews, whatever size it gives, so the picture itself has to be worked out.
     */
    fun choices(images: JSONArray): List<Choice> = List(images.length()) { images.getJSONObject(it) }
        .filter { it.optString("type") == "backdrop" && it.optInt("width") >= WIDE && it.optInt("height") >= HIGH && it.optString("url").startsWith("http") }
        .filter { o -> o.optString("language").let { it.isEmpty() || it == "xx" || it == "null" } }
        .map { it.getString("url") }.distinct().map { Choice(it, whole(it)) }

    private fun whole(url: String) = TMDB.replace(url) { it.groupValues[1] + "original/" }.let { TVDB.replace(it) { m -> m.groupValues[1] + m.groupValues[2] } }

    /**
     * How sharp a picture is, from its brightness at each point: about 1 when light meets dark from one point to the next,
     * and a third or less when it was small once and has been stretched. Film has soft backgrounds and faces turned away, so
     * it goes by the crispest of the places with something to see in them.
     */
    fun crispness(light: IntArray, w: Int, h: Int): Float {
        val found = ArrayList<Pair<Int, Float>>()
        for (top in 0..h - TILE step TILE) for (left in 0 until w - TILE - REACH step TILE) {
            var next = 0; var across = 0
            for (y in top until top + TILE) for (x in y * w + left until y * w + left + TILE) {
                next = maxOf(next, abs(light[x + 1] - light[x]))
                across = maxOf(across, abs(light[x + REACH] - light[x]))
            }
            if (across >= EDGE) found += across to next / across.toFloat()
        }
        // Fog, or the night sky: there is nothing in it to look blurred.
        if (found.size < FEW) return 1f
        val best = found.sortedByDescending { it.first }.take(maxOf(FEW, found.size / 2)).map { it.second }.sorted()
        return best[best.size * 4 / 5]
    }

    /**
     * How alike two pictures are: about 1 for the same one, even if it has been moved along, zoomed or turned round, and
     * around a half for two with nothing in common. Studios make several backgrounds out of one painting, so the middle of
     * the card is looked for all over the other picture. Sharing its colours counts too.
     */
    fun alike(card: Look, other: Look): Float {
        val all = other.part(0f, 0f, 1f, 1f, W, H)
        var most = Patch(card.part(0f, 0f, 1f, 1f, W, H), W, H).on(all, 0, 0)
        for (scale in SCALES) {
            val w = (W * (RIGHT - LEFT) * scale).roundToInt()
            val h = (H * (FOOT - TOP) * scale).roundToInt()
            if (w > W || h > H) continue
            val middle = Patch(card.part(LEFT, TOP, RIGHT, FOOT, w, h), w, h)
            for (y in 0..H - h) for (x in 0..W - w) most = maxOf(most, middle.on(all, x, y))
        }
        val shared = card.colours.indices.sumOf { minOf(card.colours[it], other.colours[it]).toDouble() }.toFloat()
        return most + (shared - .3f).coerceAtLeast(0f) / 2
    }

    /** Part of a picture with its brightness and contrast evened out, to lay over another. */
    private class Patch(values: FloatArray, private val w: Int, private val h: Int) {
        private val v = values.average().toFloat().let { mean -> FloatArray(values.size) { values[it] - mean } }
        private val size = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()

        /** Laid with its corner at [x], [y], the right way round or the wrong way, whichever matches better. */
        fun on(all: FloatArray, x: Int, y: Int): Float {
            var sum = 0.0; var squares = 0.0; var same = 0f; var turned = 0f
            for (j in 0 until h) for (i in 0 until w) {
                val o = all[(y + j) * W + x + i]
                sum += o; squares += o * o
                same += v[j * w + i] * o; turned += v[j * w + w - 1 - i] * o
            }
            val other = sqrt((squares - sum * sum / v.size).coerceAtLeast(0.0)).toFloat()
            // A patch of plain sky is like any other.
            return if (minOf(size, other) < FLAT * sqrt(v.size.toFloat())) 0f else maxOf(same, turned) / (size * other)
        }
    }

    /** At or above this it could be taken for the picture on the card. */
    const val SAME = .8f
    /** Different enough to stop looking. */
    const val DIFFERENT = .6f
    /** The least a picture can be, or it would be stretched to fill the screen. */
    const val WIDE = 1920
    const val HIGH = 1080
    /** Below this it looks blurred across a room, however many points it has. */
    const val CRISP = .45f
    /** Sharp enough to stop looking. */
    const val SHARP = .65f
    private const val TILE = 40
    /** How many points a blurred edge is spread over. */
    private const val REACH = 4
    private const val EDGE = 32
    private const val FEW = 24
    /** Less light and shade than this, out of 255, and there is nothing there to compare. */
    private const val FLAT = 4f
    private const val W = 64
    private const val H = 36
    /** The middle of a card, above the lettering. */
    private const val LEFT = .25f
    private const val TOP = .05f
    private const val RIGHT = .75f
    private const val FOOT = .75f
    private val SCALES = floatArrayOf(.5f, .6f, .7f, .85f, 1f, 1.2f, 1.4f)
    private val TMDB = Regex("^(https://image\\.tmdb\\.org/t/p/)[^/]+/")
    private val TVDB = Regex("^(https://artworks\\.thetvdb\\.com/.+)_t(\\.[a-z]+)$")
}

/** A small copy of a picture, [w] by [h], kept as its light and shade and how much there is of each colour. */
class Look(pixels: IntArray, private val w: Int, private val h: Int) {
    /** The brightness of everything above and to the left of each point, which makes the average of any part quick to find. */
    private val sums = IntArray((w + 1) * (h + 1))
    internal val colours = FloatArray(6 * 6 * 6)

    init {
        for (y in 0 until h) for (x in 0 until w) {
            val c = pixels[y * w + x]
            val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            colours[r / 43 * 36 + g / 43 * 6 + b / 43] += 1f / pixels.size
            sums[(y + 1) * (w + 1) + x + 1] = (r * 30 + g * 59 + b * 11) / 100 + sums[y * (w + 1) + x + 1] + sums[(y + 1) * (w + 1) + x] - sums[y * (w + 1) + x]
        }
    }

    /** The part between two corners, each from 0 to 1, as [across] by [down] averages. */
    internal fun part(left: Float, top: Float, right: Float, foot: Float, across: Int, down: Int) = FloatArray(across * down) {
        fun x(i: Int) = ((left + (right - left) * i / across) * w).toInt()
        fun y(j: Int) = ((top + (foot - top) * j / down) * h).toInt()
        val x0 = x(it % across); val x1 = x(it % across + 1).coerceAtLeast(x0 + 1)
        val y0 = y(it / across); val y1 = y(it / across + 1).coerceAtLeast(y0 + 1)
        (sums[y1 * (w + 1) + x1] - sums[y0 * (w + 1) + x1] - sums[y1 * (w + 1) + x0] + sums[y0 * (w + 1) + x0]).toFloat() / ((x1 - x0) * (y1 - y0))
    }
}
