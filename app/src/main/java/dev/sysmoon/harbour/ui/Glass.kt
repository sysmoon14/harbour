package dev.sysmoon.harbour.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import java.util.Collections
import java.util.WeakHashMap

/**
 * Frosted glass. The blur is made once for each background, a stamp at a time,
 * on a worker; drawing it is one stretched picture and two thin lines. Nothing
 * is blurred while anything moves.
 *
 * Draw on the 1920 by 1080 grid: what shows through lines up with what is
 * behind only if places on the canvas are places on the screen.
 */
object Glass {
    private var stamp: Bitmap? = null
    private var aerial = false
    private val watching = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    private val through = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frost = Paint(Paint.FILTER_BITMAP_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val tint = Kit.fill(0)
    private val sheenOver = LinearGradient(0f, 0f, 1f, 1f, intArrayOf(0x33FFFFFF, 0x12FFFFFF, 0x1CFFFFFF), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
    private val edgeOver = LinearGradient(0f, 0f, 0f, 1f, intArrayOf(0x8CFFFFFF.toInt(), 0x2EFFFFFF, 0x1FFFFFFF), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP)
    private val fit = Matrix()
    private val box = RectF()
    private val rim = Kit.stroke(0xEBFFFFFF.toInt(), 4f)

    init { sheen.shader = sheenOver; edge.shader = edgeOver }

    /** Main thread. The background as glass shows it, or null when there is none. */
    fun behind(picture: Bitmap?) {
        if (picture === stamp) return
        stamp = picture
        val shader = picture?.let { b ->
            BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(1920f / b.width, 1080f / b.height) }) }
        }
        through.shader = shader
        frost.shader = shader
        watching.forEach { it.invalidate() }
    }

    /** While an aerial plays there is no picture to blur, so the glass is clear and smoky instead. */
    fun moving(on: Boolean) {
        if (on == aerial) return
        aerial = on
        watching.forEach { it.invalidate() }
    }

    /** Redraws [view] whenever what is behind the glass changes. */
    fun watch(view: View) { watching += view }

    /** A pane. [lone] is for one floating over another app, where what's behind can't be known. */
    fun pane(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, lone: Boolean = false) {
        box.set(l, t, r, b)
        // Over another app it stays as it is: what's there isn't a child's screen.
        if (Kit.young && !lone) return thick(c, radius)
        if (!lone && !aerial && stamp != null) {
            c.drawRoundRect(box, radius, radius, through)
            tint.color = 0x700B1828
        } else tint.color = if (lone) 0xF20C1726.toInt() else 0xB30C1726.toInt()
        c.drawRoundRect(box, radius, radius, tint)
        fit.setScale(r - l, b - t)
        fit.postTranslate(l, t)
        sheenOver.setLocalMatrix(fit)
        c.drawRoundRect(box, radius, radius, sheen)
        edgeOver.setLocalMatrix(fit)
        box.inset(1f, 1f)
        c.drawRoundRect(box, radius - 1f, radius - 1f, edge)
    }

    /** For a child: the same glass, with a chunky white rim. A big pane is darker, as there's more to read on it. */
    private fun thick(c: Canvas, radius: Float) {
        if (stamp != null) c.drawRoundRect(box, radius, radius, through)
        tint.color = if (stamp == null) 0xE60A1A5C.toInt() else if (box.height() > 150f) 0xB8061454.toInt() else 0x6B061454
        c.drawRoundRect(box, radius, radius, tint)
        box.inset(2f, 2f)
        c.drawRoundRect(box, radius - 2f, radius - 2f, rim)
    }

    /** The whole screen frosted over, for choosing something. */
    fun screen(c: Canvas) {
        if (stamp != null) c.drawRect(0f, 0f, 1920f, 1080f, frost) else c.drawColor(if (Kit.young) Kit.NAVY else 0xFF0B1626.toInt())
        c.drawColor(if (Kit.young) 0xA6061454.toInt() else 0xB8081220.toInt())
    }
}
