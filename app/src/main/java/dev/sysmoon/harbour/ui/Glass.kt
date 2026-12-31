package dev.sysmoon.harbour.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import java.util.Collections
import java.util.WeakHashMap

/**
 * Frosted glass, which only the first [Skin] has: the others' panels are nearly solid. The blur is made once for each background, a stamp at a time,
 * on a worker, with the glass's own colour already in it; drawing it is one stretched
 * picture, a little light and a thin edge. Nothing is blurred while anything moves.
 *
 * Draw on the 1920 by 1080 grid: what shows through lines up with what is
 * behind only if places on the canvas are places on the screen.
 */
object Glass {
    private var stamp: Bitmap? = null
    private var aerial = false
    private val watching = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    /** Goes up by one whenever it looks different, for whoever keeps what they drew with it. */
    var turn = 0
        private set

    private val through = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frost = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val wash = Kit.fill(0)
    private val tint = Kit.fill(0)
    /** A breath of light under the top edge, and the edge itself, as if lit from above. */
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f }
    private val trim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowOver = LinearGradient(0f, 0f, 0f, .5f, 0x0FFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
    private val edgeOver = LinearGradient(0f, 0f, 0f, 1f, intArrayOf(0x75FFFFFF, 0x2BFFFFFF, 0x17FFFFFF, 0x2EFFFFFF), floatArrayOf(0f, .25f, .75f, 1f), Shader.TileMode.CLAMP)
    private val fit = Matrix()
    private val box = RectF()
    private val rim = Kit.stroke(0xEBFFFFFF.toInt(), 4f)

    init { glow.shader = glowOver; edge.shader = edgeOver }

    /** Main thread. The background as glass shows it, or null when there is none. */
    fun behind(picture: Bitmap?) {
        if (picture === stamp) return
        stamp = picture
        val shader = picture?.let { b ->
            BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(1920f / b.width, 1080f / b.height) }) }
        }
        through.shader = shader
        frost.shader = shader
        turn++
        watching.forEach { it.invalidate() }
    }

    /** While an aerial plays there is no picture to blur, so the glass is clear and smoky instead. */
    fun moving(on: Boolean) {
        if (on == aerial) return
        aerial = on
        turn++
        watching.forEach { it.invalidate() }
    }

    /** Redraws [view] whenever what is behind the glass changes. */
    fun watch(view: View) { watching += view }

    /**
     * A pane. [lone] is for one floating over a film or another app, where what's behind can't be known. [raised] ones have a
     * soft shadow, which needs room round them to fall on.
     */
    fun pane(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, lone: Boolean = false, raised: Boolean = true) {
        box.set(l, t, r, b)
        // Over another app it stays as it is: what's there isn't a child's screen.
        if (Kit.young && !lone) return thick(c, radius)
        if (!Kit.skin.frosted) return solid(c, radius, raised)
        val clear = !lone && !aerial && stamp != null
        val body = if (clear) through else tint
        if (!clear) tint.color = if (lone) 0xDB0B1420.toInt() else 0xC70B1420.toInt()
        if (raised) body.setShadowLayer(30f, 0f, 8f, 0x66000000) else body.clearShadowLayer()
        c.drawRoundRect(box, radius, radius, body)
        fit.setScale(r - l, b - t)
        fit.postTranslate(l, t)
        glowOver.setLocalMatrix(fit)
        c.drawRoundRect(box, radius, radius, glow)
        edgeOver.setLocalMatrix(fit)
        box.inset(.75f, .75f)
        c.drawRoundRect(box, radius - .75f, radius - .75f, edge)
    }

    /** One the skin has the look of: a colour of its own, and a plain edge. The same over a film as it is at home. */
    private fun solid(c: Canvas, radius: Float, raised: Boolean) {
        val skin = Kit.skin
        tint.color = Kit.tone(0x0B1420 or (skin.solid shl 24))
        if (raised) tint.setShadowLayer(30f, 0f, 8f, 0x66000000) else tint.clearShadowLayer()
        c.slab(box, radius, radius, tint)
        trim.color = skin.rim
        trim.strokeWidth = skin.rimWidth
        (skin.rimWidth / 2f).let { box.inset(it, it); c.slab(box, radius - it, radius - it, trim) }
    }

    /** For a child: the same glass, with a chunky white rim. A big pane is darker, as there's more to read on it. */
    private fun thick(c: Canvas, radius: Float) {
        through.clearShadowLayer()
        tint.clearShadowLayer()
        if (stamp != null) c.drawRoundRect(box, radius, radius, through)
        tint.color = if (stamp == null) 0xE60A1A5C.toInt() else if (box.height() > 150f) 0xB8061454.toInt() else 0x6B061454
        c.drawRoundRect(box, radius, radius, tint)
        box.inset(2f, 2f)
        c.drawRoundRect(box, radius - 2f, radius - 2f, rim)
    }

    /** The whole screen frosted over, for choosing something. A little of the picture shows in the other dark skins too. */
    fun screen(c: Canvas) {
        if (stamp != null && !plain) c.drawRect(0f, 0f, 1920f, 1080f, frost) else c.drawColor(bare)
        c.drawColor(over)
    }

    /** Only [piece] of the same, with [dim] over it, so that it can't be told from the rest. */
    fun screen(c: Canvas, piece: Path, dim: Int) {
        if (stamp != null && !plain) c.drawPath(piece, frost) else c.drawPath(piece, wash.apply { color = bare })
        c.drawPath(piece, wash.apply { color = over })
        c.drawPath(piece, wash.apply { color = Kit.tone(dim) })
    }
    /** On something pale the frost only looks dirty. */
    private val plain get() = Kit.skin.light
    private val bare get() = Kit.tone(if (Kit.young) Kit.NAVY else 0xFF0B1626.toInt())
    /** The frost is made for the first skin, so in the others there's less of it to be seen. */
    private val over get() = Kit.tone(if (Kit.young) 0xA6061454.toInt() else if (Kit.skin.frosted) 0x6B080F1A else 0xD6080F1A.toInt())
}
