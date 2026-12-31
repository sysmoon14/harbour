package dev.sysmoon.harbour.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AnimationUtils
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.Profile
import java.io.File

/**
 * What there is to see while a film gets itself ready: a picture from it, with its name in the middle. The home screen
 * puts this up the moment OK is pressed, over whatever is behind the cards. The player has one the same, so
 * nothing seems to change until the film itself begins.
 */
class Curtain(context: Context) : Layer(context) {
    var title = ""
        set(v) { field = v; invalidate() }
    /** Its own lettering, which says it better than [title] does. */
    var logo: Bitmap? = null
        set(v) { field = v; invalidate() }
    /** The lettering is on its way: words and then a logo would be a flicker. */
    var hold = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var who: Profile? = null
        set(v) { field = v; badge.changed(); invalidate() }
    var face: Bitmap? = null
        set(v) { field = v; invalidate() }
    /** Nothing but the picture, when something else has come up over it. */
    var bare = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Something is still on its way. */
    var busy = true
        set(v) { if (field != v) { field = v; invalidate() } }
    /** What's happening, under the line that says something is. */
    var line = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var up = false
        private set
    /** The picture has come, or there turned out not to be one. */
    var settled = false
        private set
    /** There was nothing to see behind it, so it's solid from the start. */
    private var solid = false
    private var drawn = false
    private var picture: Bitmap? = null
    private var turn = 0
    private val main = Handler(Looper.getMainLooper())
    private val shown = Glide(this, 0f, 140, fades = true)
    private val there = Glide(this, 0f, 180, fades = true)

    private val name = Kit.text(Kit.display, 96f, Kit.TEXT, -1.5f).apply { textAlign = Paint.Align.CENTER }
    private val quiet = Kit.text(Kit.strong, 30f, 0xFFD5DDE6.toInt()).apply { textAlign = Paint.Align.CENTER }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dim = Paint()
    private val track = Kit.fill(0x40FFFFFF)
    private val gold = Kit.fill(Kit.gold)
    private val badge = Whose()
    private val box = RectF()

    init { visibility = View.GONE }

    override fun dress() { gold.tone = Kit.gold; invalidate() }

    /**
     * [pictures] are files there may be, the best first, unless there's one [ready]. Until that is known what's behind
     * this shows through it, dimmed, or with [solid] nothing does, as there was nothing there.
     */
    fun show(pictures: List<File>, ready: Bitmap? = null, solid: Boolean = false) {
        val mine = ++turn
        up = true
        bare = false
        busy = true
        this.solid = solid
        drawn = false
        settled = ready != null || pictures.isEmpty()
        picture = ready
        there.snap(if (ready != null) 1f else 0f)
        if (settled) there.to(1f)
        shown.snap(if (solid) 1f else 0f)
        shown.to(1f)
        animate().cancel()
        alpha = 1f
        visibility = View.VISIBLE
        invalidate()
        if (settled) return
        val metrics = resources.displayMetrics
        Thread({
            val found = pictures.firstNotNullOfOrNull { f -> if (f.exists() && !tall(f)) runCatching { Art.decode(f, metrics.widthPixels, metrics.heightPixels) }.getOrNull() else null }
            main.post {
                if (mine != turn || !up) return@post
                settled = true
                picture = found
                if (solid && !drawn) there.snap(1f) else there.to(1f)
                invalidate()
            }
        }, "curtain").start()
    }

    /** A poster would be a strip of itself over the whole screen. */
    private fun tall(f: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.let { BitmapFactory.decodeFile(f.path, it); it.outHeight > it.outWidth }

    /** The film is there to be seen. */
    fun lift() {
        if (!up) return
        up = false
        animate().alpha(0f).setDuration(220).withEndAction { if (!up) away() }
    }

    /** Gone, without anyone seeing it go. */
    fun away() {
        turn++
        up = false
        animate().cancel()
        picture = null
        visibility = View.GONE
    }

    override fun paint(c: Canvas) {
        val a = shown.step()
        val t = there.step()
        drawn = true
        val b = picture
        if (solid && t < 1f) c.drawColor(Kit.tone(Kit.ink))
        if (b != null) { smooth.alpha = (255 * a * t).toInt(); box.set(0f, 0f, 1920f, 1080f); c.drawBitmap(b, null, box, smooth) }
        else if (t > 0f) { dim.tone = Kit.ink; dim.alpha = (255 * a * t).toInt(); c.drawRect(0f, 0f, 1920f, 1080f, dim) }
        // Nothing needs dimming where there's nothing.
        if (b != null || t < 1f) { dim.tone = 0xFF04080F.toInt(); dim.alpha = (DIM * a * (if (solid && b != null) t else 1f)).toInt(); c.drawRect(0f, 0f, 1920f, 1080f, dim) }
        if (bare) return
        val all = if (a < 1f) c.saveLayerAlpha(0f, 0f, 1920f, 730f, (255 * a).toInt()) else c.save()
        val l = logo
        if (l != null) {
            val by = minOf(760f / l.width, 200f / l.height, 1.15f)
            box.set(960f - l.width * by / 2, MIDDLE - l.height * by / 2, 960f + l.width * by / 2, MIDDLE + l.height * by / 2)
            smooth.alpha = 255
            c.drawBitmap(l, null, box, smooth)
        } else if (!hold) c.drawText(Kit.cut(title, name, 1600f), 960f, MIDDLE + 34f, name)
        if (busy) going(c)
        if (line.isNotEmpty()) c.drawText(Kit.cut(line, quiet, 1400f), 960f, 712f, quiet)
        who?.let { badge.draw(c, it, face, !hold || it.picture.isEmpty()) }
        c.restoreToCount(all)
    }

    /** A line with a bit of gold going along it. */
    private fun going(c: Canvas) {
        c.slab(840f, 640f, 1080f, 645f, 2.5f, 2.5f, track)
        val at = AnimationUtils.currentAnimationTimeMillis() % LAP / LAP.toFloat()
        val x = 840f + 350f * at * at * (3f - 2f * at) - 110f
        c.slab(x.coerceAtLeast(840f), 640f, (x + 110f).coerceAtMost(1080f), 645f, 2.5f, 2.5f, gold)
        postInvalidateOnAnimation()
    }

    private companion object {
        const val MIDDLE = 512f
        /** How dark the picture goes, out of 255. */
        const val DIM = 140
        const val LAP = 1_300L
    }
}

/** Who is watching, top right, to be seen at a glance. */
class Whose {
    private val name = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val faces = Faces(18f)
    private var wide = 0f

    /** Someone else, or in other lettering. */
    fun changed() { wide = 0f }

    /** Without [sure] their picture is on its way, and nothing is put in its place. */
    fun draw(c: Canvas, w: Profile, face: Bitmap?, sure: Boolean) {
        if (w.name.isEmpty()) return
        if (wide == 0f) wide = minOf(name.measureText(w.name), 420f)
        val left = 1824f - wide - 100f
        Glass.pane(c, left, 48f, 1824f, 112f, 32f, lone = true)
        if (face != null || sure) faces.draw(c, w, face, left + 34f, 80f, 26f)
        c.drawText(Kit.cut(w.name, name, 421f), left + 74f, 91f, name)
    }
}
