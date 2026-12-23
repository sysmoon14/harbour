package dev.sysmoon.harbour.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Where [Strokes.trace] sends an icon's outline. */
interface Pen {
    fun move(x: Float, y: Float)
    fun line(x: Float, y: Float)
    fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float)
    fun close()
}

/** Reads the small part of SVG path data the icons use: M m L l H h V v C c A a Z z. */
object Strokes {
    private val TOKEN = Regex("[MmLlHhVvCcAaZz]|-?\\d*\\.?\\d+")

    fun trace(data: String, pen: Pen) {
        val tokens = TOKEN.findAll(data).map { it.value }.toList()
        var i = 0
        var x = 0f
        var y = 0f
        var sx = 0f
        var sy = 0f
        var op = 'M'
        fun num() = tokens[i++].toFloat()
        while (i < tokens.size) {
            if (tokens[i][0].isLetter()) op = tokens[i++][0]
            val rel = op.isLowerCase()
            val ox = if (rel) x else 0f
            val oy = if (rel) y else 0f
            when (op.uppercaseChar()) {
                'M' -> { x = ox + num(); y = oy + num(); sx = x; sy = y; pen.move(x, y); op = if (rel) 'l' else 'L' }
                'L' -> { x = ox + num(); y = oy + num(); pen.line(x, y) }
                'H' -> { x = ox + num(); pen.line(x, y) }
                'V' -> { y = oy + num(); pen.line(x, y) }
                'C' -> {
                    val x1 = ox + num(); val y1 = oy + num()
                    val x2 = ox + num(); val y2 = oy + num()
                    x = ox + num(); y = oy + num()
                    pen.curve(x1, y1, x2, y2, x, y)
                }
                'A' -> {
                    val r = num(); num(); num()
                    val large = num() != 0f
                    val sweep = num() != 0f
                    val nx = ox + num()
                    val ny = oy + num()
                    arc(x, y, r, large, sweep, nx, ny, pen)
                    x = nx; y = ny
                }
                'Z' -> { pen.close(); x = sx; y = sy }
            }
        }
    }

    /** A circular arc as cubic curves, a quarter turn at most in each. */
    private fun arc(x1: Float, y1: Float, radius: Float, large: Boolean, sweep: Boolean, x2: Float, y2: Float, pen: Pen) {
        val dx = (x1 - x2) / 2.0
        val dy = (y1 - y2) / 2.0
        val d2 = dx * dx + dy * dy
        if (d2 == 0.0) return
        val r = maxOf(radius.toDouble(), sqrt(d2))
        val f = sqrt(maxOf(0.0, (r * r - d2) / d2)) * if (large == sweep) -1 else 1
        val cx = f * dy + (x1 + x2) / 2.0
        val cy = -f * dx + (y1 + y2) / 2.0
        fun angle(x: Float, y: Float): Double = acos(((x - cx) / r).coerceIn(-1.0, 1.0)).let { if (y < cy) -it else it }
        val a = angle(x1, y1)
        var turn = angle(x2, y2) - a
        if (sweep && turn < 0) turn += 2 * Math.PI
        if (!sweep && turn > 0) turn -= 2 * Math.PI
        val n = ceil(abs(turn) / (Math.PI / 2) - 1e-9).toInt().coerceAtLeast(1)
        val step = turn / n
        val h = 4.0 / 3 * tan(step / 4)
        for (k in 0 until n) {
            val p = a + k * step
            val q = p + step
            pen.curve(
                (cx + r * (cos(p) - h * sin(p))).toFloat(), (cy + r * (sin(p) + h * cos(p))).toFloat(),
                (cx + r * (cos(q) + h * sin(q))).toFloat(), (cy + r * (sin(q) - h * cos(q))).toFloat(),
                (cx + r * cos(q)).toFloat(), (cy + r * sin(q)).toFloat(),
            )
        }
    }
}
