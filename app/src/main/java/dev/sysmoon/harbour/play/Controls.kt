package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.core.Parts
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.Badges
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Faces
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** What the film is, where it has got to, and what comes next. Only drawn while there is something to see. */
class Controls(context: Context) : Layer(context) {
    var title = ""
        set(v) { field = v; invalidate() }
    var line = ""
        set(v) { field = v; invalidate() }
    /** How good what's reaching the TV is. */
    var quality = emptyList<String>()
        set(v) { if (field != v) { field = v; invalidate() } }
    /** The film's own lettering, which says it better than [title] does. */
    var logo: Bitmap? = null
        set(v) { field = v; invalidate() }
    /** The lettering is on its way, so nothing is said until it's here: words and then a logo would be a flicker. */
    var hold = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Whose film it is. */
    var who: Profile? = null
        set(v) { field = v; wide = 0f; invalidate() }
    var face: Bitmap? = null
        set(v) { field = v; invalidate() }
    private var wide = 0f
    /** Where the film's own chapters begin, and what they're called. */
    var parts = emptyList<Part>()
        set(v) { field = v; invalidate() }
    var hint = ""
    /** What the film looks like somewhere else in it, if that's known yet. */
    var glimpse: (Double) -> Bitmap? = { null }
    /** Something OK would skip, such as the intro. */
    var leap = ""
        set(v) { if (field != v) { field = v; jump.to(if (v.isEmpty()) 0f else 1f); if (v.isNotEmpty()) leapt = v; invalidate() } }
    private var leapt = ""
    private var place = 0.0
    private var length = 0.0
    private var buffered = 0.0
    var playing = true
        set(v) { if (field != v) { field = v; mark(); invalidate() } }
    /** Nothing to watch yet, or it has run dry. */
    var waiting = false
        set(v) { if (field != v) { field = v; since = SystemClock.uptimeMillis(); invalidate() } }
    private var since = 0L
    /** Where left and right would take them, before it does. */
    var target: Double? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** What plays after this, once it's time to say so, and how long until it does by itself. */
    var next = ""
        set(v) { if (field != v) { field = v; offer.to(if (v.isEmpty()) 0f else 1f); if (v.isNotEmpty()) offered = v; invalidate() } }
    var nextIn = -1
        set(v) { if (field != v) { field = v; invalidate() } }
    private var offered = ""

    private val shown = Glide(this, 0f, 180)
    private val held = Glide(this, 0f, 160)
    private val offer = Glide(this, 0f, 260)
    private val jump = Glide(this, 0f, 180)
    var up = false
        private set
    var onUp: (Boolean) -> Unit = {}

    private val head = Kit.text(Kit.display, 56f, Kit.TEXT, -1f)
    private val quiet = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val clock = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val small = Kit.text(Kit.strong, 24f, Kit.GOLD)
    private val name = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val foot = Paint().apply { shader = LinearGradient(0f, 620f, 0f, 1080f, 0x0004080F, 0xE604080F.toInt(), Shader.TileMode.CLAMP) }
    private val track = Kit.fill(0x3DFFFFFF)
    private val ahead = Kit.fill(0x52FFFFFF)
    private val gone = Kit.fill(Kit.gold)
    private val knob = Kit.fill(Kit.TEXT)
    private val icon = Kit.fill(Kit.TEXT)
    private val ring = Kit.stroke(Kit.TEXT, 6f)
    private val notch = Kit.fill(0xD904080F.toInt())
    private val rim = Kit.stroke(Kit.TEXT, 3f)
    private val pressed = Kit.text(Kit.strong, 30f, Kit.ink)
    private val faces = Faces(18f)
    private val badges = Badges()
    private val dim = Paint().apply { color = 0xFF04080F.toInt() }
    private val plate = Kit.fill(0xFF060B14.toInt())
    private val around = Kit.stroke(Kit.TEXT, 3f)
    private val bars = Kit.fill(Kit.TEXT)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val still = Still()
    private val box = RectF()

    override fun dress() { gone.color = Kit.gold; small.color = Kit.gold; pressed.color = Kit.ink; invalidate() }

    fun at(place: Double, length: Double, buffered: Double) {
        // The screen only changes when the words or the bar would.
        val same = place.toLong() == this.place.toLong() && length == this.length && buffered.toLong() / 5 == this.buffered.toLong() / 5
        this.place = place
        this.length = length
        this.buffered = buffered
        if (!same && (up || shown.value > 0f)) invalidate()
    }

    fun show(on: Boolean) {
        if (up == on) return
        up = on
        shown.to(if (on) 1f else 0f)
        mark()
        onUp(on)
        invalidate()
    }

    /** Paused is said large, unless there's something else on the screen to look at. */
    private fun mark() = held.to(if (up && !playing) 1f else 0f)

    override fun paint(c: Canvas) {
        val h = held.step()
        if (h > 0f) stopped(c, h)
        val a = shown.step()
        if (a > 0f) {
            val all = if (a < 1f) c.saveLayerAlpha(0f, 600f, 1920f, 1080f, (255 * a).toInt()) else c.save()
            bar(c)
            c.restoreToCount(all)
            who?.let { w ->
                val top = if (a < 1f) c.saveLayerAlpha(1000f, 40f, 1920f, 120f, (255 * a).toInt()) else c.save()
                whose(c, w)
                c.restoreToCount(top)
            }
        }
        val j = jump.step()
        if (j > 0f) skippable(c, j)
        val o = offer.step()
        if (o > 0f) after(c, o)
        // A moment's wait isn't worth remarking on.
        if (waiting && SystemClock.uptimeMillis() - since > PATIENT) spin(c) else if (waiting) postInvalidateDelayed(PATIENT)
    }

    private fun bar(c: Canvas) {
        c.drawRect(0f, 620f, 1920f, 1080f, foot)
        val to = target ?: place
        val there = target?.let(glimpse)
        if (there == null) named(c)
        fun x(s: Double) = 96f + 1728f * (if (length > 0) (s / length).coerceIn(0.0, 1.0).toFloat() else 0f)
        c.drawRoundRect(96f, 950f, 1824f, 958f, 4f, 4f, track)
        if (buffered > place) c.drawRoundRect(96f, 950f, x(buffered), 958f, 4f, 4f, ahead)
        c.drawRoundRect(96f, 950f, x(to), 958f, 4f, 4f, gone)
        // Gaps where its chapters begin, but not so many that there's more gap than bar.
        if (parts.size in 2..40) for (i in 1 until parts.size) x(parts[i].start).let { c.drawRect(it - 1.5f, 949f, it + 1.5f, 959f, notch) }
        if (there != null) seen(c, there, x(to), to)
        c.drawCircle(x(to), 954f, if (target != null) 17f else 12f, knob)
        if (!playing) { c.drawRect(97f, 992f, 104f, 1016f, icon); c.drawRect(111f, 992f, 118f, 1016f, icon) }
        else c.drawPath(play, icon)
        clock.textAlign = Paint.Align.LEFT
        c.drawText(Skip.clock(to), 140f, 1014f, clock)
        if (length <= 0) return
        clock.textAlign = Paint.Align.RIGHT
        val left = "-" + Skip.clock(length - to)
        c.drawText(left, 1824f, 1014f, clock)
        quiet.textAlign = Paint.Align.RIGHT
        c.drawText("Ends at ${HOUR.format(Date(System.currentTimeMillis() + ((length - to) * 1000).toLong()))}", 1824f - clock.measureText(left) - 28f, 1014f, quiet)
        quiet.textAlign = Paint.Align.CENTER
        c.drawText(hint, 960f, 1014f, quiet)
    }

    /** What's on: its own lettering, or its name if it has none. */
    private fun named(c: Canvas) {
        val foot = if (line.isEmpty()) 912f else 868f
        val l = logo
        if (l != null) {
            val s = minOf(1f, 600f / l.width, 150f / l.height)
            val under = if (line.isEmpty()) foot else foot + 4f
            box.set(96f, under - l.height * s, 96f + l.width * s, under)
            c.drawBitmap(l, null, box, smooth)
        } else if (!hold) c.drawText(Kit.cut(title, head, 1500f), 94f, foot, head)
        quiet.textAlign = Paint.Align.LEFT
        if (line.isEmpty()) return
        val said = Kit.cut(line, quiet, 1500f - badges.width(quality))
        c.drawText(said, 96f, 912f, quiet)
        badges.draw(c, quality, 96f + quiet.measureText(said) + 20f, 912f)
    }

    /** The film dims a little behind a mark in the middle, to be seen from anywhere in the room. */
    private fun stopped(c: Canvas, h: Float) {
        dim.alpha = (DIM * h).toInt()
        c.drawRect(0f, 0f, 1920f, 1080f, dim)
        val r = 95f * (.9f + .1f * h)
        plate.alpha = (0xB8 * h).toInt()
        c.drawCircle(960f, MIDDLE, r, plate)
        around.alpha = (0x80 * h).toInt()
        c.drawCircle(960f, MIDDLE, r - 1.5f, around)
        bars.alpha = (255 * h).toInt()
        for (x in floatArrayOf(932f, 970f)) c.drawRoundRect(x, MIDDLE - 32f, x + 18f, MIDDLE + 32f, 3f, 3f, bars)
    }

    /** The film where a skip would land, over that place on the bar. */
    private fun seen(c: Canvas, b: Bitmap, x: Float, at: Double) {
        val h = minOf(400f * b.height / b.width, 240f)
        val w = h * b.width / b.height
        val left = (x - w / 2).coerceIn(96f, 1824f - w)
        c.save()
        c.translate(left, 918f - h)
        still.draw(c, b, w, h, 14f)
        c.drawRoundRect(0f, 0f, w, h, 14f, 14f, rim)
        c.restore()
        val said = parts.getOrNull(Parts.at(parts, at))?.name.orEmpty()
        if (said.isEmpty()) return
        name.textAlign = Paint.Align.CENTER
        val cut = Kit.cut(said, name, 700f)
        val half = name.measureText(cut) / 2
        c.drawText(cut, (left + w / 2).coerceIn(96f + half, 1824f - half), 900f - h, name)
        name.textAlign = Paint.Align.LEFT
    }

    /** Who is watching, top right, to be seen at a glance. */
    private fun whose(c: Canvas, w: Profile) {
        if (wide == 0f) wide = minOf(name.measureText(w.name), 420f)
        val left = 1824f - wide - 100f
        Glass.pane(c, left, 48f, 1824f, 112f, 32f, lone = true)
        if (face != null || !hold || w.picture.isEmpty()) faces.draw(c, w, face, left + 34f, 80f, 26f)
        c.drawText(Kit.cut(w.name, name, 421f), left + 74f, 91f, name)
    }

    private fun skippable(c: Canvas, a: Float) {
        val w = pressed.measureText(leapt) + 80f
        val all = c.saveLayerAlpha(1300f, 730f, 1920f, 840f, (255 * a).toInt())
        c.translate((1f - a) * 40f, 0f)
        c.drawRoundRect(1824f - w, 748f, 1824f, 820f, 36f, 36f, gone)
        c.drawText(leapt, 1864f - w, 795f, pressed)
        c.restoreToCount(all)
    }

    /** What comes next, bottom right, clear of the controls whether or not they are up. */
    private fun after(c: Canvas, o: Float) {
        val all = c.saveLayerAlpha(1100f, 560f, 1920f, 840f, (255 * o).toInt())
        c.translate((1f - o) * 60f, 0f)
        Glass.pane(c, 1164f, 640f, 1824f, 800f, 30f, lone = true)
        c.drawText("Next episode" + if (nextIn >= 0) " in $nextIn" else "", 1200f, 692f, small)
        c.drawText(Kit.cut(offered, name, 588f), 1200f, 734f, name)
        quiet.textAlign = Paint.Align.LEFT
        c.drawText("OK plays it now", 1200f, 774f, quiet)
        c.restoreToCount(all)
    }

    private fun spin(c: Canvas) {
        // Round the mark, if that's there.
        val r = if (held.target > 0f) 110f else 36f
        val y = if (held.target > 0f) MIDDLE else 540f
        c.drawArc(960f - r, y - r, 960f + r, y + r, (SystemClock.uptimeMillis() % 1_100) * 360f / 1_100f, 270f, false, ring)
        postInvalidateOnAnimation()
    }

    private companion object {
        const val PATIENT = 450L
        const val DIM = 84
        const val MIDDLE = 430f
        val HOUR = SimpleDateFormat("HH:mm", Locale.UK)
        val play = android.graphics.Path().apply { moveTo(97f, 990f); lineTo(119f, 1004f); lineTo(97f, 1018f); close() }
    }
}

/** A short list down the right-hand side, so the film can still be seen. */
class Panel(context: Context) : Layer(context) {
    var kind = ""
        private set
    val open get() = kind.isNotEmpty()
    private var title = ""
    private var choices = emptyList<Choice>()
    private var at = 0
    val picked: Choice? get() = choices.getOrNull(at)

    private val shown = Glide(this, 0f, 160)
    private val spot = Glide(this, 0f, 120)
    private val top = Glide(this, 0f, 140)
    private val head = Kit.text(Kit.display, 44f, Kit.TEXT, -.5f)
    private val label = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val note = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val gold = Kit.fill(Kit.gold)
    private val tick = Kit.stroke(Kit.TEXT, 4.5f)

    override fun dress() { gold.color = Kit.gold; invalidate() }

    fun show(kind: String, title: String, choices: List<Choice>, start: Int = 0) {
        if (!open) onOpen(true)
        this.kind = kind
        this.title = title
        this.choices = choices
        at = start.coerceIn(0, maxOf(0, choices.size - 1))
        spot.snap(at.toFloat())
        top.snap(wanted())
        shown.to(1f)
        invalidate()
    }

    fun close() { if (!open) return; kind = ""; shown.to(0f); onOpen(false); invalidate() }
    var onOpen: (Boolean) -> Unit = {}

    fun move(dir: Dir) {
        val to = (at + if (dir == Dir.DOWN) 1 else if (dir == Dir.UP) -1 else 0).coerceIn(0, maxOf(0, choices.size - 1))
        if (to == at) return
        at = to
        spot.to(at.toFloat())
        top.to(wanted())
        invalidate()
    }

    private fun wanted() = (at - ROOM / 2).coerceIn(0, maxOf(0, choices.size - ROOM)).toFloat()

    override fun paint(c: Canvas) {
        val a = shown.step()
        if (a <= 0f) return
        val all = c.saveLayerAlpha(1000f, 0f, 1920f, 1080f, (255 * a).toInt())
        c.translate((1f - a) * 80f, 0f)
        Glass.pane(c, 1120f, 48f, 1872f, minOf(1032f, 196f + choices.size * ROW), 36f, lone = true)
        c.drawText(title, 1168f, 130f, head)
        val under = c.save()
        c.clipRect(1120f, 160f, 1872f, 1016f)
        val y0 = 176f - top.step() * ROW
        val s = spot.step()
        c.drawRoundRect(1148f, y0 + s * ROW, 1844f, y0 + s * ROW + ROW - 10f, 20f, 20f, gold)
        choices.forEachIndexed { i, it ->
            val y = y0 + i * ROW
            if (y < 80f || y > 1080f) return@forEachIndexed
            val lit = abs(i - s) < .5f
            label.color = if (lit) Kit.ink else Kit.TEXT
            note.color = if (lit) Kit.ink else Kit.MUTED
            val left = if (it.on == null) 1176f else 1228f
            if (it.on == true) { tick.color = label.color; c.drawLine(1178f, y + 40f, 1187f, y + 50f, tick); c.drawLine(1187f, y + 50f, 1206f, y + 29f, tick) }
            c.drawText(Kit.cut(it.label, label, 1816f - left), left, y + if (it.note.isEmpty()) 50f else 37f, label)
            if (it.note.isNotEmpty()) c.drawText(Kit.cut(it.note, note, 1816f - left), left, y + 65f, note)
        }
        c.restoreToCount(under)
        c.restoreToCount(all)
    }

    private companion object {
        const val ROW = 90f
        const val ROOM = 9
    }
}
