package dev.sysmoon.harbour.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import dev.sysmoon.harbour.ui.aloud
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Following
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.core.Parts
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.Badges
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Fitted
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Icons
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.Prompts
import dev.sysmoon.harbour.ui.Whose
import dev.sysmoon.harbour.ui.fade
import dev.sysmoon.harbour.ui.slab
import dev.sysmoon.harbour.ui.tone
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
        set(v) { field = v; badge.changed(); invalidate() }
    var face: Bitmap? = null
        set(v) { field = v; invalidate() }
    /** Where the film's own chapters begin, and what they're called. */
    var parts = emptyList<Part>()
        set(v) { field = v; invalidate() }
    /** What up and down bring, once there's a film for them to be about. */
    var above = ""
        set(v) { field = v; invalidate() }
    var below = ""
        set(v) { field = v; invalidate() }
    /** What the film looks like at each of a few places round where a skip would land, where that's known yet, and how far apart to have them. */
    var round: (List<Double?>) -> List<Bitmap?> = { it.map { null } }
    var each: () -> Double = { 10.0 }
    /** How far one press goes back, and on. */
    var taps: () -> Pair<Double, Double> = { Skip.TAP to Skip.TAP }
    /** Something OK would skip, such as the intro, and where in the film the offer runs out. */
    var leap = ""
        set(v) { if (field != v) { field = v; jump.to(if (v.isEmpty()) 0f else 1f); if (v.isNotEmpty()) leapt = v; news(); invalidate() } }
    var leapEnds = 0.0
    private var leapt = ""
    /** The last things anybody said, the newest last, for whoever stops it to ask. They're only up while it's paused, and not while there's anything else there. */
    var said = emptyList<String>()
        set(v) { if (field != v) { field = v; if (v.isNotEmpty()) { quotes = v; rows = emptyList() }; invalidate() } }
    private var quotes = emptyList<String>()
    private var rows = emptyList<List<String>>()
    private var place = 0.0
    private var placed = 0L
    private var length = 0.0
    private var buffered = 0.0
    var playing = true
        set(v) { if (field != v) { field = v; mark(); news(); invalidate() } }
    /** Nothing to watch yet, or it has run dry. */
    var waiting = false
        set(v) { if (field != v) { field = v; since = SystemClock.uptimeMillis(); invalidate() } }
    private var since = 0L
    /** Where left and right would take them, before it does. */
    var target: Double? = null
        set(v) {
            val was = field
            if (was == v) return
            field = v
            since = SystemClock.uptimeMillis()
            // The strip goes along by one, whichever way they went.
            slide.snap(if (was == null || v == null) 0f else if (v > was) 1f else -1f)
            slide.to(0f)
            invalidate()
        }
    /** What plays after this, once it's time to say so. */
    var next: Following.Episode? = null
        set(v) { if (field != v) { field = v; offer.to(if (v == null) 0f else 1f); if (v != null) { offered = v; offeredAt = place; called = emptyList() }; news(); invalidate() } }
    /** Runs when there's something new to offer, or it has stopped or started: for whoever is having the screen read to them. */
    var news: () -> Unit = {}
    /** What they're choosing, or else what's offered, or else how the film is getting on. Nothing while there's nothing to see but the film. */
    override val spoken: String get() = target.let { to ->
        val n = next
        when {
            to != null -> Skip.said(to)
            n != null -> aloud("Next episode", n.number, n.name, Prompt.plain(if (nextIn >= 0) "[Back] Keep watching" else "[OK] Play"))
            leap.isNotEmpty() -> aloud(leap, Prompt.plain("[OK] Skip"))
            up -> aloud(if (waiting) "Loading" else if (playing) "Playing" else "Paused", if (length > 0) "${Skip.said(place)} of ${Skip.said(length)}" else null, title, line)
            else -> ""
        }
    }
    /** How long until it does by itself, or -1 if it won't. */
    var nextIn = -1
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A picture from it, if that has come. */
    var ahead: () -> Bitmap? = { null }
    private var offered: Following.Episode? = null
    private var called = emptyList<String>()
    /** Where in the film the offer was first made. */
    private var offeredAt = 0.0
    /** Something else is saying that there's a wait. */
    var quietly = false
        // A wait that's still going on when that stops counts from here, or the ring would flash up over the first of the film.
        set(v) { if (field != v) { field = v; since = SystemClock.uptimeMillis(); invalidate() } }

    /** Whether to say there's a wait. A moment's isn't worth remarking on, nor is one while they're still choosing where to go. */
    internal val turning get() = waiting && !quietly && target == null && SystemClock.uptimeMillis() - since > PATIENT

    private val shown = Glide(this, 0f, 180)
    private val held = Glide(this, 0f, 160)
    private val offer = Glide(this, 0f, 260)
    private val jump = Glide(this, 0f, 180)
    private val quoting = Glide(this, 0f, 220)
    private val slide = Glide(this, 0f, 130)
    var up = false
        private set
    var onUp: (Boolean) -> Unit = {}

    private val head = Kit.text(Kit.display, 56f, Kit.TEXT, -1f)
    private val quiet = Kit.text(Kit.body, 28f, Kit.MUTED)
    private val clock = Kit.text(Kit.strong, 32f, Kit.TEXT)
    private val big = Kit.text(Kit.display, 40f, Kit.TEXT, -.3f)
    private val lesser = Kit.text(Kit.display, 32f, Kit.TEXT)
    private val note = Kit.text(Kit.body, 25f, Kit.MUTED)
    private val small = Kit.text(Kit.strong, 24f, Kit.gold)
    private val name = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val quoted = Kit.text(Kit.body, 30f, Kit.MUTED)
    private val hour = Kit.text(Kit.strong, 30f, Kit.TEXT).apply { fontFeatureSettings = "tnum" }
    private val foot by Fitted { Paint().apply { shader = fade(620f, 1080f, 0xE6) } }
    private val track = Kit.fill(0x3DFFFFFF)
    private val loaded = Kit.fill(0x52FFFFFF)
    private val gone = Kit.fill(Kit.gold)
    private val knob = Kit.fill(Kit.TEXT)
    private val icon = Kit.fill(Kit.TEXT)
    private val ring = Kit.stroke(Kit.TEXT, 6f)
    private val notch = Kit.fill(0xD904080F.toInt())
    private val rim = Kit.stroke(Kit.gold, 5f)
    private val badge = Whose()
    private val badges = Badges()
    private val arrow = Kit.stroke(Kit.gold, 2.2f)
    private val rail = Kit.stroke(0x47FFFFFF, 7f)
    private val left = Kit.stroke(Kit.gold, 7f)
    private val blank = Kit.fill(0xFF1B2F4A.toInt())
    private val shadow = Kit.fill(0xFF04080F.toInt())
    private val dim = Paint().apply { color = 0xFF04080F.toInt() }
    private val plate = Kit.fill(0xFF060B14.toInt())
    private val around = Kit.stroke(Kit.TEXT, 3f)
    private val bars = Kit.fill(Kit.TEXT)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val stills = List(2 * SIDE + 1) { Still() }
    private val coming = Still()
    private val box = RectF()

    override fun dress() { for (p in listOf(gone, small, rim, arrow, left)) p.tone = Kit.gold; called = emptyList(); rows = emptyList(); badge.changed(); invalidate() }

    fun at(place: Double, length: Double, buffered: Double) {
        // The screen only changes when the words or the bar would.
        val same = place.toLong() == this.place.toLong() && length == this.length && buffered.toLong() / 5 == this.buffered.toLong() / 5
        this.place = place
        placed = SystemClock.uptimeMillis()
        this.length = length
        this.buffered = buffered
        if (!same && (up || shown.value > 0f)) invalidate()
    }

    fun show(on: Boolean) {
        if (up == on) return
        up = on
        shown.to(if (on) 1f else 0f)
        removeCallbacks(tick)
        if (on) tick.run()
        mark()
        onUp(on)
        invalidate()
    }

    /** What time it is. */
    internal var wall: () -> Long = System::currentTimeMillis

    /** Nothing else moves while it's paused, so the time has to see to itself. */
    private val tick: Runnable = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 60_000 - wall() % 60_000) }
    }

    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    /** Paused is said large, unless there's something else on the screen to look at. */
    private fun mark() = held.to(if (up && !playing) 1f else 0f)

    /**
     * Draws everything once, too faintly to be seen. The first time costs the graphics chip several times what it does after that,
     * so it's done while the film is still on its way instead of at their first press.
     */
    fun rehearse() { rehearsing = true; invalidate() }
    private var rehearsing = false

    override fun paint(c: Canvas) {
        if (rehearsing) {
            rehearsing = false
            if (shown.value == 0f) {
                val all = c.saveLayerAlpha(0f, 0f, 1920f, 1080f, 1)
                stopped(c, 1f)
                bar(c)
                top(c)
                c.restoreToCount(all)
            }
        }
        val h = held.step()
        if (h > 0f) stopped(c, h)
        val a = shown.step()
        quoting.to(if (said.isNotEmpty() && up && !playing && target == null && next == null && leap.isEmpty()) 1f else 0f)
        val q = quoting.step()
        if (a > 0f) {
            val all = if (a < 1f) c.saveLayerAlpha(0f, 600f, 1920f, 1080f, (255 * a).toInt()) else c.save()
            bar(c)
            c.restoreToCount(all)
            val top = if (a < 1f) c.saveLayerAlpha(0f, 40f, 1920f, 120f, (255 * a).toInt()) else c.save()
            top(c)
            c.restoreToCount(top)
        }
        val j = jump.step()
        if (j > 0f) skippable(c, j)
        val o = offer.step()
        if (o > 0f) after(c, o)
        if (q > 0f) quoted(c, q)
        if (!waiting || quietly || target != null) return
        if (turning) spin(c) else beat.after(PATIENT)
    }

    /** The time on the left, and who's watching on the right. */
    private fun top(c: Canvas) {
        val time = HOUR.format(Date(wall()))
        Glass.pane(c, 96f, 48f, 152f + hour.measureText(time), 112f, 32f, lone = true)
        c.drawText(time, 124f, 91f, hour)
        who?.let { badge.draw(c, it, face, !hold || it.picture.isEmpty()) }
    }

    private fun bar(c: Canvas) {
        c.drawRect(0f, 620f, 1920f, 1080f, foot)
        val to = target ?: place
        val strip = target?.let(::strip)
        if (strip == null) named(c) else film(c, strip)
        fun x(s: Double) = 96f + 1728f * (if (length > 0) (s / length).coerceIn(0.0, 1.0).toFloat() else 0f)
        c.slab(96f, BAR, 1824f, BAR + 8f, 4f, 4f, track)
        if (buffered > place) c.slab(96f, BAR, x(buffered), BAR + 8f, 4f, 4f, loaded)
        c.slab(96f, BAR, x(to), BAR + 8f, 4f, 4f, gone)
        // Gaps where its chapters begin, but not so many that there's more gap than bar.
        if (parts.size in 2..40) for (i in 1 until parts.size) x(parts[i].start).let { c.drawRect(it - 1.5f, BAR - 1f, it + 1.5f, BAR + 9f, notch) }
        c.drawCircle(x(to), BAR + 4f, if (target != null) 17f else 12f, knob)
        if (!playing) { c.slab(97f, 996f, 106f, 1026f, 2f, 2f, icon); c.slab(114f, 996f, 123f, 1026f, 2f, 2f, icon) }
        else c.drawPath(play, icon)
        clock.textAlign = Paint.Align.LEFT
        c.drawText(Skip.clock(to), 142f, LOW, clock)
        if (length <= 0) return
        clock.textAlign = Paint.Align.RIGHT
        val left = "-" + Skip.clock(length - to)
        c.drawText(left, 1824f, LOW, clock)
        quiet.textAlign = Paint.Align.RIGHT
        c.drawText("Ends at ${HOUR.format(Date(wall() + ((length - to) * 1000).toLong()))}", 1824f - clock.measureText(left) - 40f, LOW, quiet)
        quiet.textAlign = Paint.Align.LEFT
        if (target == null) return ways(c)
        val said = parts.getOrNull(Parts.at(parts, to))?.name.orEmpty()
        if (said.isEmpty()) return
        name.textAlign = Paint.Align.CENTER
        c.drawText(Kit.cut(said, name, 700f), 960f, LOW, name)
        name.textAlign = Paint.Align.LEFT
    }

    /** What the other two buttons are for, side by side in the middle. */
    private fun ways(c: Canvas) {
        val all = listOf("up" to above, "down" to below).filter { it.second.isNotEmpty() }
        val wide = all.map { small.measureText(it.second) + 78f }
        var x = 960f - (wide.sum() + 20f * (all.size - 1)) / 2f
        small.tone = Kit.TEXT
        all.forEachIndexed { i, (way, what) ->
            Glass.pane(c, x, 984f, x + wide[i], 1040f, 28f, lone = true)
            Icons.draw(c, way, x + 16f, 998f, 28f, arrow)
            c.drawText(what, x + 54f, 1020.500f, small)
            x += wide[i] + 20f
        }
        small.tone = Kit.gold
    }

    /** What's on: its own lettering, or its name if it has none. Short of what was just said, if that's beside it. */
    private fun named(c: Canvas) {
        val foot = if (line.isEmpty()) 890f else 840f
        val room = if (quoting.target > 0f) 928f else 1500f
        val l = logo
        if (l != null) {
            val s = minOf(1f, 600f / l.width, 150f / l.height)
            val under = foot
            box.set(96f, under - l.height * s, 96f + l.width * s, under)
            c.drawBitmap(l, null, box, smooth)
        } else if (!hold) c.drawText(Kit.cut(title, head, room), 94f, foot, head)
        if (line.isEmpty()) return badges.draw(c, quality, 96f, 890f)
        val said = Kit.cut(line, quiet, room - badges.width(quality))
        c.drawText(said, 96f, 890f, quiet)
        badges.draw(c, quality, 96f + quiet.measureText(said) + 20f, 890f)
    }

    /** The film every few seconds either side of [at], if there is anything of it to be had. */
    private fun strip(at: Double): List<Pair<Double?, Bitmap?>>? {
        val places = taps().let { (back, on) -> Skip.round(at, maxOf(back, each()), length, SIDE, maxOf(on, each())) }
        val all = round(places)
        return if (all.getOrNull(SIDE) == null) null else places.zip(all)
    }

    /** A strip of the film. Where a skip would land is in the middle, large, with what comes just before and after it. */
    private fun film(c: Canvas, strip: List<Pair<Double?, Bitmap?>>) {
        val by = slide.step()
        val shape = checkNotNull(strip[SIDE].second).let { (it.height.toFloat() / it.width).coerceAtMost(9f / 16f) }
        // The outer ones first, so the one in the middle is over the rest.
        for (i in strip.indices.sortedByDescending { abs(it - SIDE + by) }) {
            val (at, b) = strip[i]
            val off = i - SIDE + by
            val far = abs(off)
            if (at == null || far >= 3f) continue
            val near = minOf(far, 1f)
            val s = 1f - (1f - 296f / WIDE) * near
            val h = WIDE * shape
            c.save()
            c.translate(960f + (if (off < 0) -1f else 1f) * (near * 388f + maxOf(far - 1f, 0f) * 320f) - WIDE * s / 2f, 905f - h * s)
            c.scale(s, s)
            if (b != null) stills[i].draw(c, b, WIDE, h, 16f) else c.slab(0f, 0f, WIDE, h, 16f, 16f, blank)
            shadow.alpha = (255 * (if (far <= 1f) .3f * far else .3f + .3f * (far - 1f))).toInt().coerceAtMost(255)
            c.slab(0f, 0f, WIDE, h, 16f, 16f, shadow)
            c.restore()
        }
        c.slab(960f - WIDE / 2f - 2f, 903f - WIDE * shape, 960f + WIDE / 2f + 2f, 907f, 18f, 18f, rim)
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
        for (x in floatArrayOf(932f, 970f)) c.slab(x, MIDDLE - 32f, x + 18f, MIDDLE + 32f, 3f, 3f, bars)
    }

    /** Where the film has got to by now, between one word of it and the next. */
    private fun reached() = place + if (playing && !waiting) ((SystemClock.uptimeMillis() - placed) / 1000.0).coerceIn(0.0, 1.0) else 0.0

    /** A ring that runs down, with [part] of it left. It goes too slowly for every frame to be worth drawing. */
    private fun ring(c: Canvas, x: Float, y: Float, r: Float, part: Float) {
        c.drawCircle(x, y, r, rail)
        if (part <= 0f) return
        c.drawArc(x - r, y - r, x + r, y + r, -90f, 360f * part.coerceAtMost(1f), false, left)
        if (playing && !waiting) beat.after(50)
    }

    private fun skippable(c: Canvas, a: Float) {
        val w = name.measureText(leapt) + 132f
        // Clear of the controls whenever they are up.
        val top = 900f - CLEAR * shown.value
        val all = c.saveLayerAlpha(1200f, top - 40f, 1920f, top + 150f, (255 * a).toInt())
        c.translate((1f - a) * 40f, 0f)
        val l = 1824f - w
        Glass.pane(c, l, top, 1824f, top + 92f, 46f, lone = true)
        ring(c, l + 46f, top + 46f, 31f, ((leapEnds - reached()) / OFFER).toFloat())
        c.save()
        c.translate(l + 32f, top + 31f)
        c.drawPath(over, icon)
        c.restore()
        c.drawText(leapt, l + 98f, top + 57f, name)
        c.restoreToCount(all)
    }

    /** What comes next, bottom right, with a picture from it. */
    private fun after(c: Canvas, o: Float) {
        val e = offered ?: return
        val top = 744f - CLEAR * shown.value
        val all = c.saveLayerAlpha(1000f, top - 40f, 1920f, top + 300f, (255 * o).toInt())
        c.translate((1f - o) * 60f, top)
        Glass.pane(c, 1064f, 0f, 1824f, 240f, 30f, lone = true)
        c.save()
        c.translate(1080f, 16f)
        val b = ahead()
        if (b == null) c.slab(0f, 0f, 370f, 208f, 18f, 18f, blank) else { coming.draw(c, b, 370f, 208f, 18f); shadow.alpha = 72; c.slab(0f, 0f, 370f, 208f, 18f, 18f, shadow) }
        shadow.alpha = 158
        c.drawCircle(185f, 104f, if (nextIn >= 0) 42f else 48f, shadow)
        if (nextIn >= 0) ring(c, 185f, 104f, 48.500f, ((length - reached()) / (length - offeredAt).coerceAtLeast(1.0)).toFloat())
        // The middle of a triangle is nearer its flat side.
        c.translate(185f, 104f)
        c.scale(1.3f, 1.3f)
        c.translate(-108.5f, -1011f)
        c.drawPath(play, icon)
        c.restore()
        c.drawText(if (nextIn < 0) "Next episode" else "Next in " + if (nextIn < 60) "$nextIn" else Skip.clock(nextIn.toDouble()), 1484f, 62f, small)
        val called = e.name.ifEmpty { e.number }
        val one = big.measureText(called) <= 316f
        if (this.called.isEmpty()) this.called = if (one) listOf(called) else Kit.wrap(called, lesser, 316f, 2)
        this.called.forEachIndexed { i, l -> c.drawText(l, 1484f, if (one) 112f else 100f + i * 37f, if (one) big else lesser) }
        val two = this.called.size > 1
        if (e.name.isNotEmpty()) c.drawText(Kit.cut(e.number, note, 316f), 1484f, if (two) 172f else 154f, note)
        Prompts.draw(c, if (nextIn >= 0) "[Back] Keep watching" else "[OK] Play", 1484f, if (two) 208f else 200f, note)
        c.restoreToCount(all)
    }

    /** What was just said, bottom right, level with what's on. The last of it matters most. */
    private fun quoted(c: Canvas, a: Float) {
        if (rows.isEmpty()) rows = quotes.mapIndexed { i, s -> Kit.wrap(s, if (i == quotes.lastIndex) name else quoted, 688f, 2) }
        val top = 890f - 96f - rows.sumOf { it.size } * 40f - (rows.size - 1) * 12f
        val all = c.saveLayerAlpha(1040f, top - 40f, 1920f, 940f, (255 * a).toInt())
        c.translate(0f, (1f - a) * 24f)
        Glass.pane(c, 1064f, top, 1824f, 890f, 30f, lone = true)
        c.drawText("Just said", 1100f, top + 50f, small)
        var y = top + 102f
        rows.forEachIndexed { i, r -> for (s in r) { c.drawText(s, 1100f, y, if (i == rows.lastIndex) name else quoted); y += 40f }; y += 12f }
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
        const val BAR = 936f
        const val LOW = 1023f
        /** How many pictures there are either side of the one in the middle, and how wide that is. The last is only seen coming and going. */
        const val SIDE = 3
        const val WIDE = 432f
        /** How far what's bottom right moves up for the controls. */
        const val CLEAR = 140f
        const val OFFER = 10.0
        val HOUR = SimpleDateFormat("HH:mm", Locale.UK)
        val play = Path().apply { moveTo(98f, 995f); lineTo(125f, 1011f); lineTo(98f, 1027f); close() }
        val over = Path().apply { moveTo(0f, 0f); lineTo(17f, 15f); lineTo(0f, 30f); close(); addRect(20f, 0f, 27f, 30f, Path.Direction.CW) }
    }
}

/** A short list at the top right, so most of the film can still be seen. The first has a symbol for each thing, and what it's set to. */
class Panel(context: Context) : Layer(context) {
    var kind = ""
        private set
    val open get() = kind.isNotEmpty()
    private var title = ""
    private var choices = emptyList<Choice>()
    private var at = 0
    val picked: Choice? get() = choices.getOrNull(at)
    override val spoken get() = aloud(title, lead, picked?.aloud())
    /** The first list has no title: it's plain what it is. */
    private val first get() = title.isEmpty()
    /** Everything in the first is there to be seen, a little closer together if there's a lot of it. */
    private val row get() = if (first) minOf(98f, 946f / choices.size.coerceAtLeast(1)) else 88f
    private val room get() = if (first) choices.size else ROOM
    /** Said under the title, before anything there is to choose. */
    private var lead = ""
    private var about = emptyList<String>()
    /** The title, on two lines if it has to be. */
    private var heads = emptyList<String>()
    private val drop get() = maxOf(0, heads.size - 1) * 46f
    private val start get() = if (first) 24f else drop + (if (lead.isEmpty()) 112f else 150f) + if (about.isEmpty()) 0f else about.size * LINE + 10f

    private val shown = Glide(this, 0f, 160)
    private val spot = Glide(this, 0f, 120)
    private val top = Glide(this, 0f, 140)
    private val head = Kit.text(Kit.display, 40f, Kit.TEXT, -.5f)
    private val large = Kit.text(Kit.strong, 30f, Kit.TEXT)
    private val label = Kit.text(Kit.strong, 28f, Kit.TEXT)
    private val note = Kit.text(Kit.body, 24f, Kit.MUTED)
    private val value = Kit.text(Kit.body, 28f, Kit.MUTED).apply { textAlign = Paint.Align.RIGHT }
    private val key = Kit.text(Kit.strong, 24f, Kit.gold)
    private val words = Kit.text(Kit.body, 25f, 0xFFD5DDE6.toInt())
    private val gold = Kit.fill(Kit.gold)
    private val tick = Kit.stroke(Kit.TEXT, 4.5f)
    private val icon = Kit.stroke(Kit.TEXT, 2.2f)

    override fun dress() { gold.tone = Kit.gold; key.tone = Kit.gold; invalidate() }

    /** It can say something before asking: a [lead], and then what it's [about]. There may be nothing to choose. */
    fun show(kind: String, title: String, choices: List<Choice>, from: Int = 0, lead: String = "", about: String = "") {
        val new = !open
        this.lead = lead
        this.about = Kit.wrap(about, words, W - 96f, 5)
        this.kind = kind
        this.title = title
        heads = Kit.wrap(title, head, W - 96f, 2)
        this.choices = choices
        at = from.coerceIn(0, maxOf(0, choices.size - 1))
        spot.snap(at.toFloat())
        top.snap(wanted())
        shown.to(1f)
        if (new) onOpen(true)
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

    private fun wanted() = (at - room / 2).coerceIn(0, maxOf(0, choices.size - room)).toFloat()

    override fun paint(c: Canvas) {
        val a = shown.step()
        if (a <= 0f) return
        val row = row
        val all = c.saveLayerAlpha(1180f, 0f, 1920f, 1080f, (255 * a).toInt())
        c.translate(L + (1f - a) * 80f, TOP)
        val tall = start + minOf(choices.size, room) * row + 14f
        Glass.pane(c, 0f, 0f, W, tall, 32f, lone = true)
        heads.forEachIndexed { i, s -> c.drawText(s, 48f, 74f + i * 46f, head) }
        if (lead.isNotEmpty()) c.drawText(Kit.cut(lead, key, W - 96f), 48f, 116f + drop, key)
        about.forEachIndexed { i, s -> Prompts.draw(c, s, 48f, (if (lead.isEmpty()) 125f else 163f) + drop + i * LINE, words) }
        val under = c.save()
        // More than there's room for goes on under the edge.
        c.clipRect(0f, if (first) 0f else start - 16f, W, tall - 4f)
        val y0 = start - top.step() * row
        val s = spot.step()
        if (choices.isNotEmpty()) c.slab(22f, y0 + s * row, W - 22f, y0 + s * row + row - 10f, 22f, 22f, gold)
        choices.forEachIndexed { i, it ->
            val y = y0 + i * row
            if (y < -row || y > tall) return@forEachIndexed
            val lit = abs(i - s) < .5f
            val ink = if (lit) Kit.ink else Kit.TEXT
            val faint = if (lit) Kit.ink else Kit.MUTED
            if (first) {
                val mid = y + (row - 10f) / 2f
                icon.tone = ink
                Icons.draw(c, ICONS[it.id] ?: it.id, 50f, mid - 18f, 36f, icon)
                large.tone = ink
                c.drawText(it.label, 110f, mid + 11f, large)
                value.tone = faint
                if (it.note.isNotEmpty()) c.drawText(Kit.cut(it.note, value, W - 50f - 140f - large.measureText(it.label)), W - 50f, mid + 10f, value)
                return@forEachIndexed
            }
            label.tone = ink
            note.tone = faint
            val left = if (it.on == null) 48f else 98f
            if (it.on == true) { tick.tone = ink; c.drawLine(50f, y + 39f, 59f, y + 49f, tick); c.drawLine(59f, y + 49f, 78f, y + 28f, tick) }
            c.drawText(Kit.cut(it.label, label, W - 46f - left), left, y + if (it.note.isEmpty()) 49f else 36f, label)
            if (it.note.isNotEmpty()) c.drawText(Kit.cut(it.note, note, W - 46f - left), left, y + 65f, note)
        }
        c.restoreToCount(under)
        c.restoreToCount(all)
    }

    private companion object {
        const val L = 1300f
        const val TOP = 48f
        const val W = 572f
        const val ROOM = 9
        const val LINE = 36f
        val ICONS = mapOf("sleep" to "moon", "streams" to "version", "facts" to "info", "start" to "again", "now" to "live")
    }
}
