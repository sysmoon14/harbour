package dev.sysmoon.harbour.bg

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import dev.sysmoon.harbour.core.Drift
import dev.sysmoon.harbour.core.Frame
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit

/**
 * One of your upright photos, with round corners and a shadow. Make it on a worker. [scale] is how much of a screen 1920
 * across each of its points is.
 */
class Framed(private val photo: Bitmap, scale: Float) {
    private val width = photo.width * scale
    private val height = photo.height * scale
    var frame = Frame(width, height, false)
        private set

    /** Which side of the screen it has. */
    fun on(left: Boolean) = apply { frame = Frame(width, height, left) }

    private val shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.shader = shader }
    private val fit = Matrix()

    // An eighth of the size. It is all blur, so nobody can tell.
    private val shadow = Bitmap.createBitmap(((width + 2 * SPREAD) / 8).toInt(), ((height + 2 * SPREAD) / 8).toInt(), Bitmap.Config.ARGB_8888).also {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80000000.toInt(); maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL) }
        val s = SPREAD / 8
        Canvas(it).drawRoundRect(s, s, s + width / 8, s + height / 8, ROUND / 8, ROUND / 8, p)
    }
    private val under = RectF(-SPREAD, -SPREAD + DROP, width + SPREAD, height + SPREAD + DROP)
    private val shade = Paint(Paint.FILTER_BITMAP_FLAG)

    /** On a canvas 1920 across. [out] is from 0, in its place, to 1, out of sight. */
    fun draw(c: Canvas, out: Float, alpha: Float, drift: Drift?, at: Long) {
        c.save()
        c.translate(frame.x + frame.away * out, frame.y)
        c.rotate(if (frame.left) -TILT * out else TILT * out, width / 2, height / 2)
        shade.alpha = (255 * alpha).toInt()
        c.drawBitmap(shadow, null, under, shade)
        // It moves inside its frame, which stays as it is.
        val size = drift?.size(at) ?: 1f
        fit.setScale(width / photo.width * size, height / photo.height * size)
        if (drift != null) fit.postTranslate(-width * drift.x * (size - 1f), -height * drift.y * (size - 1f))
        shader.setLocalMatrix(fit)
        paint.alpha = (255 * alpha).toInt()
        if (paint.colorFilter !== Kit.skin.lamp) paint.colorFilter = Kit.skin.lamp
        c.drawRoundRect(0f, 0f, width, height, ROUND, ROUND, paint)
        c.restore()
    }

    private companion object {
        const val ROUND = 26f
        const val TILT = 5f
        const val SPREAD = 128f
        const val DROP = 30f
    }
}

/** A framed photo that is up: floating in, there, or on its way out by the edge it came in by. With no [slide] it fades instead. */
class Sheet(view: View, private val framed: Framed, val drift: Drift?, slide: Int, ms: Int) {
    private val out = Glide(view, if (slide > 0) 1f else 0f, SLIDE).also { it.to(0f, slide, ease = Glide.SWEEP) }
    private val seen = Glide(view, if (slide > 0 || ms == 0) 1f else 0f, SLIDE, fades = true).also { it.to(1f, ms) }

    fun leave(slide: Int, ms: Int) { if (slide > 0) out.to(1f, slide, ease = Glide.SWEEP) else fade(ms) }
    fun fade(ms: Int) = seen.to(0f, ms)
    val gone get() = out.value >= 1f && out.target == 1f || seen.value <= 0f && seen.target == 0f

    fun draw(c: Canvas, alpha: Float, at: Long) = framed.draw(c, out.step(), seen.step() * alpha, drift, at)

    companion object {
        /** By itself it takes its time. Asked for, it doesn't. */
        const val SLIDE = 1_700
        const val QUICK = 700
    }
}
