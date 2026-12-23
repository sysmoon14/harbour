package dev.sysmoon.harbour.core

/**
 * What a logo needs before it can be drawn over anything: where its ink is, and
 * whether that ink would vanish on a dark screen. A solid one is a badge with
 * its own background rather than lettering.
 */
class Marks private constructor(val left: Int, val top: Int, val right: Int, val bottom: Int, val dark: Boolean, val solid: Boolean) {
    val width get() = right - left
    val height get() = bottom - top

    companion object {
        /** Null when there is nothing to see. [pixels] are unpremultiplied ARGB, row by row. */
        fun of(pixels: IntArray, w: Int, h: Int): Marks? {
            var l = w; var t = h; var r = 0; var b = 0
            var light = 0.0; var ink = 0.0
            for (y in 0 until h) for (x in 0 until w) {
                val p = pixels[y * w + x]
                val a = p ushr 24
                if (a < 24) continue
                if (x < l) l = x
                if (x >= r) r = x + 1
                if (y < t) t = y
                if (y >= b) b = y + 1
                val red = p shr 16 and 255; val green = p shr 8 and 255; val blue = p and 255
                light += a * (.2126 * red + .7152 * green + .0722 * blue)
                ink += a
            }
            if (ink == 0.0) return null
            return Marks(l, t, r, b, dark = light / ink < 62, solid = ink > .82 * 255 * (r - l) * (b - t))
        }

        /** The largest size with this shape that fits, evening out how heavy wide and tall logos look. */
        fun fit(w: Int, h: Int, mostWide: Float, mostHigh: Float): Pair<Float, Float> {
            val s = minOf(mostWide / w, mostHigh / h)
            // A near-square badge at full height would shout beside a long wordmark.
            val calm = if (w < h * 1.6f) .86f else 1f
            return w * s * calm to h * s * calm
        }
    }
}
