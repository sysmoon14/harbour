package dev.sysmoon.harbour.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where to cut a tall slice out of a wide picture, so that whoever is in it is in the slice too. They're seldom right in the middle.
 *
 * It goes by a very small copy: it looks for where there's most going on, and more so for faces, keeps clear of cutting through
 * something, and otherwise stays near the middle.
 */
object Aim {
    const val W = 64
    const val H = 36

    /** The middle of the best slice, [part] as wide as the picture, from 0 at the left to 1. [pixels] are [W] by [H]. */
    fun of(pixels: IntArray, part: Float): Float {
        require(pixels.size == W * H)
        val light = IntArray(W * H) { pixels[it].let { p -> ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10 } }
        val busy = IntArray(W)
        for (y in 0 until H) for (x in 0 until W) {
            val i = y * W + x
            val lines = (if (x < W - 1) abs(light[i + 1] - light[i]) else 0) + if (y < H - 1) abs(light[i + W] - light[i]) else 0
            // A face has some light and shade in it, and a wall or a desert hasn't.
            val much = min(lines, 60) + if (lines > 5 && skin(pixels[i])) SKIN else 0
            // The foot of it is under the words.
            busy[x] += if (y < H * 5 / 6) much else much / 3
        }
        val all = busy.sum() + 1f
        val wide = (W * part).toInt().coerceIn(1, W)
        val good = FloatArray(W - wide + 1) { l ->
            val r = l + wide
            var inside = 0
            for (x in l until r) inside += busy[x]
            val cut = (if (l > 0) (busy[l - 1] + busy[l]) / 2f else 0f) + if (r < W) (busy[r - 1] + busy[r]) / 2f else 0f
            (inside - CUT * cut) / all - MIDDLE * abs(l + wide / 2f - W / 2f) / (W / 2f)
        }
        // The middle of those that are as good as each other.
        val best = good.max()
        val same = good.indices.filter { good[it] >= best - .01f }
        return ((same.average().toFloat() + wide / 2f) / W).coerceIn(part / 2f, max(part / 2f, 1f - part / 2f))
    }

    private fun skin(p: Int): Boolean {
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        return r > 75 && r > g + 10 && g >= b - 4 && r - b in 21..124 && g > r * .45f
    }

    private const val SKIN = 26
    private const val CUT = 1.6f
    private const val MIDDLE = .2f
}
