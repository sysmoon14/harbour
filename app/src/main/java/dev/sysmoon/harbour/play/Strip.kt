package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import kotlin.math.abs

/** A picture made ready to fill a shape, cutting off what hangs over. */
class Still {
    private var from: Bitmap? = null
    private var wide = 0f
    private val fit = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Draws [b] over [w] by [h] from the corner, [seen] of the way there. */
    fun draw(c: Canvas, b: Bitmap, w: Float, h: Float, r: Float, seen: Float = 1f) {
        if (b !== from || w != wide) {
            from = b
            wide = w
            val s = maxOf(w / b.width, h / b.height)
            fit.setScale(s, s)
            fit.postTranslate((w - b.width * s) / 2f, (h - b.height * s) / 2f)
            paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(fit) }
        }
        paint.alpha = (255 * seen).toInt()
        c.drawRoundRect(0f, 0f, w, h, r, r, paint)
    }
}

/** The parts of the film as a row of pictures along the bottom, with the film still going behind. */
class Strip(context: Context, private val picture: (Part) -> Bitmap?) : Layer(context) {
    /** The name in lines that fit, and the picture. */
    private class Tile(val lines: List<String>) { val still = Still(); var since = 0L }

    var open = false
        private set
    private var parts = emptyList<Part>()
    private var tiles = emptyList<Tile>()
    private var title = ""
    private var at = 0
    private var here = 0
    private var place = 0.0
    private var start = 0
    val picked: Part? get() = parts.getOrNull(at)
    var onOpen: (Boolean) -> Unit = {}

    private val shown = Glide(this, 0f, 170)
    private val spot = Glide(this, 0f, 130)
    private val scroll = Glide(this, 0f, 150)
    private val head = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val name = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val time = Kit.text(Kit.strong, 23f, Kit.TEXT)
    private val foot = Paint().apply { shader = LinearGradient(0f, 540f, 0f, 1080f, intArrayOf(0x0004080F, 0xD904080F.toInt(), 0xF204080F.toInt()), floatArrayOf(0f, .4f, 1f), Shader.TileMode.CLAMP) }
    private val blank = Kit.fill(0xFF1B2F4A.toInt())
    private val plate = Kit.fill(0xC704080F.toInt())
    private val track = Kit.fill(0x66FFFFFF)
    private val gone = Kit.fill(Kit.gold)
    private val ring = Kit.stroke(Kit.gold, 6f)
    /** A child's have a chunky white frame, as on their home screen. */
    private val frame = Kit.stroke(Kit.TEXT, 7f)
    private var round = R

    override fun dress() {
        gone.color = Kit.gold
        ring.color = Kit.gold
        ring.strokeWidth = if (Kit.young) 9f else 6f
        round = if (Kit.young) 30f else R
        tiles = parts.map { Tile(lines(it.name)) }
        invalidate()
    }

    fun show(parts: List<Part>, title: String, here: Int, place: Double) {
        if (this.parts !== parts) { this.parts = parts; tiles = parts.map { Tile(lines(it.name)) } }
        this.title = title
        this.here = here
        this.place = place
        at = here.coerceIn(0, maxOf(0, parts.size - 1))
        // The one that's on, with the one before it still in sight.
        start = (at - 1).coerceIn(0, maxOf(0, parts.size - SHOWN))
        spot.snap(at.toFloat())
        scroll.snap(start * STEP)
        if (!open) { open = true; onOpen(true) }
        shown.to(1f)
        invalidate()
    }

    fun close() { if (!open) return; open = false; shown.to(0f); onOpen(false); invalidate() }

    fun move(right: Boolean) {
        val to = (at + if (right) 1 else -1).coerceIn(0, maxOf(0, parts.size - 1))
        if (to == at) return
        at = to
        start = railStart(start, at, SHOWN)
        spot.to(at.toFloat())
        scroll.to(start * STEP)
        invalidate()
    }

    /** The film has gone on a little. */
    fun at(here: Int, place: Double) {
        if (!open || here == this.here && place.toLong() / 5 == this.place.toLong() / 5) return
        this.here = here
        this.place = place
        invalidate()
    }

    override fun paint(c: Canvas) {
        val a = shown.step()
        if (a <= 0f) return
        val all = if (a < 1f) c.saveLayerAlpha(0f, 540f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        c.drawRect(0f, 540f, 1920f, 1080f, foot)
        c.translate(0f, (1f - a) * 50f)
        c.drawText(title, 96f, TOP - 32f, head)
        val x0 = 96f - scroll.step()
        val s = spot.step()
        for (i in parts.indices) if (i != at) tile(c, i, x0 + i * STEP, (1f - abs(i - s)).coerceIn(0f, 1f))
        // The highlighted one last: it's larger, and its picture is the one to fetch first.
        if (at < parts.size) tile(c, at, x0 + at * STEP, (1f - abs(at - s)).coerceIn(0f, 1f))
        c.restoreToCount(all)
    }

    private fun tile(c: Canvas, i: Int, x: Float, lift: Float) {
        if (x > 1920f || x + W < 0f) return
        val t = tiles[i]
        val p = parts[i]
        val b = picture(p)
        if (b == null) t.since = 0L else if (t.since == 0L) t.since = SystemClock.uptimeMillis()
        c.save()
        c.translate(x, TOP)
        if (lift > 0f) (1f + .06f * lift).let { c.scale(it, it, W / 2f, H / 2f) }
        val seen = if (b == null) 0f else ((SystemClock.uptimeMillis() - t.since) / 140f).coerceIn(0f, 1f)
        if (seen < 1f) c.drawRoundRect(0f, 0f, W, H, round, round, blank)
        if (b != null) { t.still.draw(c, b, W, H, round, seen); if (seen < 1f) postInvalidateOnAnimation() }
        if (Kit.young) c.drawRoundRect(3f, 3f, W - 3f, H - 3f, round - 3f, round - 3f, frame)
        val said = Skip.clock(p.start)
        val wide = time.measureText(said) + 24f
        val edge = if (Kit.young) 18f else 12f
        c.drawRoundRect(edge, H - edge - 38f, edge + wide, H - edge - 2f, 10f, 10f, plate)
        c.drawText(said, edge + 12f, H - edge - 12f, time)
        if (i == here) {
            c.drawRoundRect(14f, H + 12f, W - 14f, H + 18f, 3f, 3f, track)
            c.drawRoundRect(14f, H + 12f, 14f + (W - 28f) * ((place - p.start) / (p.end - p.start)).coerceIn(.02, 1.0).toFloat(), H + 18f, 3f, 3f, gone)
        }
        if (lift > 0f) { ring.alpha = (255 * lift).toInt(); c.drawRoundRect(-3f, -3f, W + 3f, H + 3f, round + 3f, round + 3f, ring) }
        c.restore()
        t.lines.forEachIndexed { n, l -> c.drawText(l, x + 6f, TOP + H + 52f + n * 32f, name) }
    }

    private fun lines(s: String): List<String> {
        if (s.isEmpty()) return emptyList()
        val out = arrayListOf("")
        for (w in s.split(' ')) { val next = if (out.last().isEmpty()) w else out.last() + " " + w; if (out.last().isNotEmpty() && name.measureText(next) > W - 12f) out += w else out[out.lastIndex] = next }
        return if (out.size > 2) listOf(out[0], Kit.cut(out.drop(1).joinToString(" "), name, W - 12f)) else out.map { Kit.cut(it, name, W - 12f) }
    }

    private companion object {
        const val W = 326f
        const val H = 184f
        const val R = 16f
        const val STEP = W + 24f
        const val TOP = 770f
        const val SHOWN = 5
    }
}
