package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.core.Caption
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer

/** The subtitles. Laid out once as each appears, and not drawn again until the next. */
@UnstableApi
class Lines(context: Context) : Layer(context) {
    /** Words set in type, or a picture of them, which is what discs have. [anchor] is which part of it [y] is: 0 the top, 1 the bottom. */
    private class Block(val fill: StaticLayout?, val edge: StaticLayout?, val x: Float, val y: Float, val anchor: Float, val foot: Boolean, val picture: Cue? = null)

    private var blocks = emptyList<Block>()
    private var showing: List<Caption> = emptyList()
    private val lift = Glide(this, 0f, 180)
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Kit.strong; textSize = SIZE; color = 0xFFFFFFFF.toInt() }
    /** Black round the letters, so they can be read over snow. */
    private val rim = TextPaint(ink).apply { style = Paint.Style.STROKE; strokeWidth = 9f; strokeJoin = Paint.Join.ROUND; color = 0xE6000000.toInt() }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()

    /** Out of the way of whatever is up: 1 clears the controls, and a little more the chapters. */
    fun raise(by: Float) = lift.to(by)

    fun clear() { showing = emptyList(); if (blocks.isNotEmpty()) { blocks = emptyList(); invalidate() } }

    fun say(captions: List<Caption>) {
        if (captions == showing) return
        showing = captions
        blocks = captions.map { q -> block(if (q.slanted) SpannableString(q.text).apply { setSpan(StyleSpan(Typeface.ITALIC), 0, length, 0) } else q.text, 960f, if (q.high) 70f else FOOT, if (q.high) 0f else 1f, !q.high, Layout.Alignment.ALIGN_CENTER) }
        invalidate()
    }

    /** What the player found in the film itself. */
    fun found(cues: List<Cue>) {
        showing = emptyList()
        blocks = cues.mapNotNull { q ->
            val words = q.text
            when {
                q.bitmap != null -> Block(null, null, 0f, 0f, 0f, false, q)
                words.isNullOrBlank() -> null
                q.line != Cue.DIMEN_UNSET && q.lineType == Cue.LINE_TYPE_FRACTION -> {
                    val anchor = when (q.lineAnchor) { Cue.ANCHOR_TYPE_MIDDLE -> .5f; Cue.ANCHOR_TYPE_END -> 1f; else -> 0f }
                    val x = if (q.position == Cue.DIMEN_UNSET) 960f else (q.position * 1920f).coerceIn(200f, 1720f)
                    // Along the bottom is along the bottom, wherever the file drew that line.
                    if (q.line > .8f) block(words, x, FOOT, 1f, true, q.textAlignment) else block(words, x, q.line * 1080f, anchor, false, q.textAlignment)
                }
                q.line != Cue.DIMEN_UNSET && q.line >= 0f && q.line < 5f -> block(words, 960f, 70f, 0f, false, q.textAlignment)
                else -> block(words, 960f, FOOT, 1f, true, q.textAlignment)
            }
        }
        invalidate()
    }

    private fun block(words: CharSequence, x: Float, y: Float, anchor: Float, foot: Boolean, align: Layout.Alignment?): Block {
        fun set(s: CharSequence, p: TextPaint) = StaticLayout.Builder.obtain(s, 0, s.length, p, WIDE).setAlignment(align ?: Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.05f).setIncludePad(false).build()
        val plain = SpannableString(words).apply { if (words is Spanned) for (s in getSpans(0, length, Any::class.java)) if (s is ForegroundColorSpan || s is BackgroundColorSpan) removeSpan(s) }
        return Block(set(words, ink), set(plain, rim), x, y, anchor, foot)
    }

    override fun paint(c: Canvas) {
        val up = lift.step()
        var foot = FOOT - up * 330f
        // The last said goes lowest, and anything else said at the same time stands on top of it.
        for (b in blocks.asReversed()) {
            val cue = b.picture
            if (cue != null) { picture(c, cue, up); continue }
            val fill = b.fill ?: continue
            val h = fill.height.toFloat()
            val top = if (b.foot) (foot - h).also { foot = it - 10f } else (b.y - h * b.anchor).coerceIn(30f, 1050f - h)
            c.save()
            c.translate(b.x - WIDE / 2f, top)
            b.edge?.draw(c)
            fill.draw(c)
            c.restore()
        }
    }

    /** Placed on a screen of its own shape, which is the disc's and not always the film's. */
    private fun picture(c: Canvas, q: Cue, up: Float) {
        val b = q.bitmap ?: return
        if (q.size == Cue.DIMEN_UNSET || b.width == 0 || b.height == 0) return
        val shape = if (q.bitmapHeight == Cue.DIMEN_UNSET) 16f / 9f else (b.width / q.size) / (b.height / q.bitmapHeight)
        val w = minOf(1920f, 1080f * shape)
        val h = w / shape
        val wide = q.size * w
        val tall = if (q.bitmapHeight == Cue.DIMEN_UNSET) wide * b.height / b.width else q.bitmapHeight * h
        fun part(anchor: Int) = when (anchor) { Cue.ANCHOR_TYPE_MIDDLE -> .5f; Cue.ANCHOR_TYPE_END -> 1f; else -> 0f }
        val x = (1920f - w) / 2f + (if (q.position == Cue.DIMEN_UNSET) .5f else q.position) * w - wide * (if (q.position == Cue.DIMEN_UNSET) .5f else part(q.positionAnchor))
        var y = (1080f - h) / 2f + (if (q.line == Cue.DIMEN_UNSET) .95f else q.line) * h - tall * (if (q.line == Cue.DIMEN_UNSET) 1f else part(q.lineAnchor))
        if (y > 540f) y -= up * 310f
        box.set(x, y, x + wide, y + tall)
        c.drawBitmap(b, null, box, smooth)
    }

    private companion object {
        const val SIZE = 52f
        const val WIDE = 1500
        const val FOOT = 1010f
    }
}
