package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.ui.Choice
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
    private var place = 0.0
    private var length = 0.0
    private var buffered = 0.0
    var playing = true
        set(v) { if (field != v) { field = v; invalidate() } }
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
    private val offer = Glide(this, 0f, 260)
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

    override fun dress() { gone.color = Kit.gold; small.color = Kit.gold; invalidate() }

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
        onUp(on)
        invalidate()
    }

    override fun paint(c: Canvas) {
        val a = shown.step()
        if (a > 0f) {
            val all = if (a < 1f) c.saveLayerAlpha(0f, 600f, 1920f, 1080f, (255 * a).toInt()) else c.save()
            bar(c)
            c.restoreToCount(all)
        }
        val o = offer.step()
        if (o > 0f) after(c, o)
        // A moment's wait isn't worth remarking on.
        if (waiting && SystemClock.uptimeMillis() - since > PATIENT) spin(c) else if (waiting) postInvalidateDelayed(PATIENT)
    }

    private fun bar(c: Canvas) {
        c.drawRect(0f, 620f, 1920f, 1080f, foot)
        c.drawText(Kit.cut(title, head, 1500f), 94f, 868f, head)
        quiet.textAlign = Paint.Align.LEFT
        if (line.isNotEmpty()) c.drawText(Kit.cut(line, quiet, 1500f), 96f, 912f, quiet)
        val to = target ?: place
        fun x(s: Double) = 96f + 1728f * (if (length > 0) (s / length).coerceIn(0.0, 1.0).toFloat() else 0f)
        c.drawRoundRect(96f, 950f, 1824f, 958f, 4f, 4f, track)
        if (buffered > place) c.drawRoundRect(96f, 950f, x(buffered), 958f, 4f, 4f, ahead)
        c.drawRoundRect(96f, 950f, x(to), 958f, 4f, 4f, gone)
        c.drawCircle(x(to), 954f, if (target != null) 17f else 12f, knob)
        // What OK does now is the other one of these.
        if (playing) { c.drawRect(97f, 992f, 104f, 1016f, icon); c.drawRect(111f, 992f, 118f, 1016f, icon) }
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
        c.drawText("Down for sound, subtitles and more", 960f, 1014f, quiet)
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
        c.drawArc(924f, 504f, 996f, 576f, (SystemClock.uptimeMillis() % 1_100) * 360f / 1_100f, 270f, false, ring)
        postInvalidateOnAnimation()
    }

    private companion object {
        const val PATIENT = 450L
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
