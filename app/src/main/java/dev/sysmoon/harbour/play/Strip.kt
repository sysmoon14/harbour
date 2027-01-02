package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.core.railStart
import dev.sysmoon.harbour.ui.Fitted
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.aloud
import dev.sysmoon.harbour.ui.fade
import dev.sysmoon.harbour.ui.slab
import dev.sysmoon.harbour.ui.tone
import kotlin.math.abs

/** A picture made ready to fill a shape, cutting off what hangs over: [top] is how much of that comes from the top. */
class Still(private val top: Float = .5f) {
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
            fit.postTranslate((w - b.width * s) / 2f, (h - b.height * s) * top)
            paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(fit) }
        }
        paint.alpha = (255 * seen).toInt()
        c.slab(0f, 0f, w, h, r, r, paint)
    }
}

/** The parts of the film as a row of pictures along the bottom, with the film still going behind. */
class Strip(context: Context, private val picture: (Part) -> Bitmap?) : Layer(context) {
    /** The name as much of it as fits, and the picture. */
    private class Tile(val name: String) { val still = Still(); var since = 0L }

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
    override val spoken get() = picked?.let { aloud(it.name, Skip.said(it.start)) }.orEmpty()
    var onOpen: (Boolean) -> Unit = {}

    private val shown = Glide(this, 0f, 170)
    private val spot = Glide(this, 0f, 130)
    private val scroll = Glide(this, 0f, 150)
    private val head = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val name = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val time = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val small = Kit.text(Kit.strong, 25f, Kit.TEXT)
    private val arrow = Kit.stroke(Kit.TEXT, 2f)
    /** What up goes on to, if anything. */
    var above = ""
        set(v) { if (field != v) { field = v; if (open) invalidate() } }
    private val foot by Fitted { Bill.footing() }
    private val blank = Kit.fill(0xFF1B2F4A.toInt())
    /** For words on a picture. */
    private val under by Fitted { Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = fade(H - 160f, H, 0xE0) } }
    private val shape = Path()
    private val track = Kit.fill(0x66FFFFFF)
    private val gone = Kit.fill(Kit.gold)
    private val ring = Kit.ring(6f, Kit.gold)
    /** A child's have a chunky white frame, as on their home screen. */
    private val frame = Kit.stroke(Kit.TEXT, 7f)
    private var round = R
        set(v) { field = v; shape.rewind(); (v * Kit.skin.round).let { shape.addRoundRect(0f, 0f, W, H, it, it, Path.Direction.CW) } }
    init { round = R }

    override fun dress() {
        gone.tone = Kit.gold
        ring.tone = Kit.gold
        ring.strokeWidth = if (Kit.young) 9f else 6f
        round = if (Kit.young) 34f else R
        tiles = parts.map(::tile)
        invalidate()
    }

    fun show(parts: List<Part>, title: String, here: Int, place: Double) {
        if (this.parts !== parts) { this.parts = parts; tiles = parts.map(::tile) }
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
        val all = if (a < 1f) c.saveLayerAlpha(0f, 480f, 1920f, 1080f, (255 * a).toInt()) else c.save()
        c.drawRect(0f, 480f, 1920f, 1080f, foot)
        c.translate(0f, (1f - a) * 50f)
        c.drawText(title, 96f, TOP - 40f, head)
        if (above.isNotEmpty()) Bill.way(c, "up", above, small, arrow)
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
        if (lift > 0f) (1f + .03f * lift).let { c.scale(it, it, W / 2f, H / 2f) }
        val seen = if (b == null) 0f else ((SystemClock.uptimeMillis() - t.since) / 140f).coerceIn(0f, 1f)
        if (seen < 1f) c.slab(0f, 0f, W, H, round, round, blank)
        if (b != null) { t.still.draw(c, b, W, H, round, seen); if (seen < 1f) postInvalidateOnAnimation() }
        c.slab(0f, 0f, W, H, round, round, under)
        val edge = if (Kit.young) 30f else 24f
        val low = H - if (Kit.young) 34f else 30f
        val said = Skip.clock(p.start)
        // A scene without a name has its time where the name would be.
        c.drawText(said, if (t.name.isEmpty()) edge else W - edge - time.measureText(said), low, time)
        c.drawText(t.name, edge, low, name)
        if (i == here) {
            c.save()
            c.clipPath(shape)
            // Clear of the white edge a child's have.
            val on = H - if (Kit.young) 15f else 9f
            c.drawRect(0f, on, W, H, track)
            c.drawRect(0f, on, W * ((place - p.start) / (p.end - p.start)).coerceIn(.02, 1.0).toFloat(), H, gone)
            c.restore()
        }
        if (Kit.young) c.slab(3f, 3f, W - 3f, H - 3f, round - 3f, round - 3f, frame)
        if (lift > 0f) { ring.alpha = (255 * lift).toInt(); c.slab(-3f, -3f, W + 3f, H + 3f, round + 3f, round + 3f, ring) }
        c.restore()
    }

    private fun tile(p: Part) = Tile(Kit.cut(p.name, name, W - 78f - time.measureText(Skip.clock(p.start))))

    private companion object {
        const val W = 500f
        const val H = 281f
        const val R = 20f
        const val STEP = W + 24f
        const val TOP = 712f
        /** Nearly four fit across, so there is always some of the next one to be seen. */
        const val SHOWN = 3
    }
}
