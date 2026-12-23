package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextUtils
import android.view.View
import android.view.animation.DecelerateInterpolator
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Board
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.link.Stills

/**
 * What the house has to say, in the corner over whatever is on: someone at the
 * door, or a message from an automation. It never takes a press, and it goes by
 * itself. Still pictures only: a second video would fight the film for the TV's
 * decoder.
 */
class Doorstep(context: Context, private val lone: Boolean = false, private val gone: () -> Unit) : View(context) {
    private val board = Board(SystemClock::elapsedRealtime)
    var notice: Notice? = null
        private set
    private var picture: Bitmap? = null
    private var visit = 0
    private val stills = Stills(640, 360) { _, b -> put(b) }
    private val turn = Runnable { turn() }

    private val dark = Kit.fill(0x1FFFFFFF)
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Kit.stroke(Kit.MUTED, 1.6f)
    private val title = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val small = Kit.text(Kit.body, 25f, 0xFFD5DDE6.toInt())
    private val dot = Kit.fill(Kit.GOLD)
    private val fit = Matrix()
    private var head: StaticLayout? = null
    private var body: StaticLayout? = null
    private var hint = ""

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; Glass.watch(this) }

    fun post(p: Post) {
        when (p) { is Post.Say -> board.post(p.notice); is Post.Clear -> board.clear(p.tag) }
        turn()
    }

    private fun turn() {
        removeCallbacks(turn)
        val next = board.turn()
        if (next == null) { if (notice != null) leave() } else if (next != notice) enter(next)
        board.wait()?.let { postDelayed(turn, it + 20) }
    }

    private fun enter(next: Notice) {
        // The same thing said again changes in place; anything else arrives.
        val same = notice != null && next.tag.isNotEmpty() && notice?.tag == next.tag
        if (!same || notice?.camera != next.camera || notice?.image != next.image) { picture = null; load(next) }
        notice = next
        hint = if (lone && next.full.isNotEmpty()) "Hold Home to open it" else ""
        val wide = (W - 2 * SIDE - 34f).toInt()
        head = text(next.title, title, wide, 2)
        body = if (next.message.isEmpty() && hint.isEmpty()) null else text(listOf(next.message, hint).filter { it.isNotEmpty() }.joinToString("  \u00b7  "), small, wide, 3)
        visibility = VISIBLE
        animate().cancel()
        if (alpha == 0f || !same) { alpha = 0f; translationY = -24f }
        animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator(2f))
        invalidate()
    }

    private fun text(s: String, p: android.text.TextPaint, wide: Int, lines: Int) = StaticLayout.Builder.obtain(s, 0, s.length, p, wide).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()

    private fun load(n: Notice) {
        val mine = ++visit
        // A bell camera has just been pressed awake, so asking again costs its battery next to nothing.
        if (n.camera.isNotEmpty()) return stills.start(listOf(n.camera), 1_200)
        stills.stop()
        if (n.image.isNotEmpty()) Hub.background("Notification picture") {
            val b = Hub.house.picture(n.image, 640, 360)
            Hub.main.post { if (visit == mine && b != null) put(b) }
        }
    }

    private fun put(b: Bitmap) {
        picture = b
        image.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            val s = maxOf(PW / b.width, PH / b.height)
            fit.setScale(s, s)
            fit.postTranslate(SIDE + (PW - b.width * s) / 2f, SIDE + (PH - b.height * s) / 2f)
            setLocalMatrix(fit)
        }
        invalidate()
    }

    private fun leave() {
        stills.stop()
        visit++
        notice = null
        animate().alpha(0f).setDuration(160).withEndAction { if (notice == null) { visibility = INVISIBLE; picture = null; gone() } }
    }

    fun away() {
        board.clear("")
        removeCallbacks(turn)
        if (notice != null) leave()
    }

    override fun onDetachedFromWindow() { stills.stop(); removeCallbacks(turn); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val n = notice ?: return
        val k = width / W
        c.scale(k, k)
        val head = head ?: return
        val top = SIDE + if (n.pictured) PH + 20f else 10f
        val tall = top + head.height + (body?.let { it.height + 8f } ?: 0f) + if (n.pictured) 22f else 26f
        // The glass is drawn where it is on the screen, so what shows through is what's behind.
        c.save()
        c.translate(-LEFT, -TOP)
        Glass.pane(c, LEFT, TOP, LEFT + W, TOP + tall, 40f, lone, raised = false)
        c.restore()
        if (n.pictured) {
            if (picture != null) c.drawRoundRect(SIDE, SIDE, SIDE + PW, SIDE + PH, 26f, 26f, image) else {
                c.drawRoundRect(SIDE, SIDE, SIDE + PW, SIDE + PH, 26f, 26f, dark)
                Icons.draw(c, "cam", W / 2f - 28f, SIDE + PH / 2f - 28f, 56f, line)
            }
        }
        dot.color = n.colour
        c.drawCircle(SIDE + 15f, top + 18f, 7f, dot)
        c.translate(SIDE + 34f, top)
        head.draw(c)
        c.translate(0f, head.height + 8f)
        body?.draw(c)
    }

    companion object {
        /** On the 1920 by 1080 grid. */
        const val W = 560f
        private const val SIDE = 18f
        const val PW = W - 2 * SIDE
        const val PH = PW * 9f / 16f
        /** Tall enough for the most it can say. */
        const val H = SIDE + PH + 220f
        const val TOP = 150f
        const val RIGHT = 64f
        const val LEFT = 1920f - RIGHT - W
    }
}
