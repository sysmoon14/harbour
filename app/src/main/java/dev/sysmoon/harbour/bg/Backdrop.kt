package dev.sysmoon.harbour.bg

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaPlayer
import android.os.SystemClock
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.text.Cue
import dev.sysmoon.harbour.core.Drift
import dev.sysmoon.harbour.core.Filling
import dev.sysmoon.harbour.core.Ident
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.link.Wears
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Shade
import java.io.File
import kotlin.math.abs

/**
 * The background: a still picture, with an aerial or a channel underneath it.
 *
 * What moves has its own hardware layer, so its frames never pass through the
 * app's drawing. The picture covers it while a clip starts or ends, then fades
 * to let it through. A still picture costs nothing once it is drawn.
 */
class Backdrop(context: Context) : FrameLayout(context) {
    private val still = Still(context)
    /** What the surface stands on. Moving this moves what's playing, with nothing laid out again and nothing about the player changed. */
    private val stage = FrameLayout(context).apply { pivotX = 0f; pivotY = 0f }
    private var surface: SurfaceView? = null
    /** It stands on the same, so it goes wherever the picture does. */
    private val badge = Badge(context)
    private var player: Clip? = null

    /**
     * Plain dark, for wherever there's no picture yet. Not drawn once a picture hides it: the graphics chip would fill the whole
     * screen with it all the same, for every frame of every fade.
     */
    private var floor = true
        set(on) { if (field != on) { field = on; invalidate() } }

    init {
        setWillNotDraw(false)
        still.settled = { floor = !it }
        still.hole = ::gap
        still.ground = { if (surface?.visibility == View.VISIBLE) ground else 0 }
        stage.addView(badge, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(stage, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(still, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onDraw(canvas: Canvas) { if (floor) canvas.drawColor(ground) }
    /** Black round a channel that has the whole screen, and the menus' own behind them. */
    private val ground get() = if (loud && nook == null) 0xFF000000.toInt() else Kit.skin.page

    /** The picture that is up, or is on its way up. */
    val picture: Bitmap? get() = still.due
    val playing: Boolean get() = player?.showing == true
    /** An aerial or a channel is playing, or about to. */
    val busy: Boolean get() = player != null
    /** What's playing is a channel. */
    @Volatile var live = false
        private set

    /**
     * [frosted] is the same picture as seen through glass, [shade] what it needs to be written on, and [drift] how it moves, if it does.
     * [framed] is a photo to go in front of it, and is then what moves. [began] is told once the last change is out of the way and
     * this one sets off, with how long anything crossing the screen takes: nought if nothing should.
     */
    fun show(bitmap: Bitmap, frosted: Bitmap?, shade: Shade = Shade.DARK, ms: Int = SLOW, drift: Drift? = null, framed: Framed? = null, began: (Int) -> Unit = {}) {
        still.show(bitmap, ms, drift, framed, began); Glass.behind(frosted); shaded(shade, ms); up = true; filled()
    }
    fun clear() { still.show(null, SLOW, null, null) {}; Glass.behind(null); shaded(Shade.DARK, SLOW); up = false; filled() }

    /** After [Kit.dress]. */
    fun dress() { invalidate(); still.invalidate() }

    /** Told whether there's a picture here, or a channel, rather than only what the menus stand on. */
    var onFilled: (Boolean) -> Unit = {}
    private var up = false
    private var full = false
    private fun filled() { val now = up || live; if (now != full) { full = now; onFilled(now) } }

    /** Whether pictures may move. They only do with the menus away: behind those one stays wherever it had got to, and costs nothing. */
    fun drifting(on: Boolean) = still.drifting(on)

    private var shade = Shade.DARK
    private fun shaded(next: Shade, ms: Int) { if (next != shade) { shade = next; onShade(next, ms) } }
    var onShade: (Shade, Int) -> Unit = { _, _ -> }

    /**
     * Where a channel has gone to be out of the way: a corner of the screen, on the 1920 by 1080 grid, with the picture all round it.
     * Null when it has the whole screen. It gets there in [ms] without missing a frame.
     */
    var nook: RectF? = null
        private set

    /** How round the corners of that are, on the grid, and how much smaller than the screen it is. */
    private var round = NOOK_R
    private var less = .75f

    fun tuck(into: RectF?, ms: Int = TUCK_MS, round: Float = NOOK_R * Kit.skin.round) {
        removeCallbacks(untuck)
        if (into == nook) return
        nook = into
        // On its way out it keeps the corners it had.
        if (into != null) { this.round = round; less = 1f - into.width() / 1920f }
        if (floor) { invalidate(); still.invalidate() }
        val k = width / 1920f
        stage.animate().cancel()
        val size = if (into == null) 1f else into.width() / 1920f
        val x = (into?.left ?: 0f) * k
        val y = (into?.top ?: 0f) * k
        if (ms <= 0 || !live && !loud) {
            stage.scaleX = size; stage.scaleY = size; stage.translationX = x; stage.translationY = y
            still.invalidate()
        } else stage.animate().scaleX(size).scaleY(size).translationX(x).translationY(y).setDuration(ms.toLong()).setInterpolator(DecelerateInterpolator(1.6f)).setUpdateListener { still.invalidate() }.start()
        still.invalidate()
        Glass.moving(live && nook == null)
    }
    private val untuck = Runnable { tuck(null, 0) }

    /** What was in the corner is over: it fades where it is, and only then is there the whole screen again. */
    fun fade(ms: Int = QUICK) { stopAerial(ms); postDelayed(untuck, ms + 30L) }

    /** Covers whatever was playing at once, for something that has nothing to do with it. */
    fun blank() { still.shut() }

    private val room = Hole()
    /** Where what's playing is to be seen just now. Null when that's the whole screen. */
    private fun gap(): Hole? {
        if (stage.scaleX >= 1f) return null
        val out = (1f - stage.scaleX) / less
        return room.apply {
            box.set(stage.translationX, stage.translationY, stage.translationX + width * stage.scaleX, stage.translationY + height * stage.scaleY)
            path.rewind()
            corners.rewind()
            // Starting it again forgets this.
            corners.fillType = Path.FillType.EVEN_ODD
            corners.addRect(box, Path.Direction.CW)
            (round * out * width / 1920f).let { path.addRoundRect(box, it, it, Path.Direction.CW); corners.addRoundRect(box, it, it, Path.Direction.CW) }
            paint.color = ground
        }
    }

    /** What's playing is a square however it's cut, so its [corners] are drawn over when there's no picture to hide them, in what is behind it. */
    internal class Hole {
        val box = RectF()
        val path = Path()
        val corners = Path()
        val paint = Kit.fill(0)
    }

    /** Something hides all of the picture, so there's no need to draw it. */
    fun hidden(on: Boolean) { still.visibility = if (on) INVISIBLE else VISIBLE; if (on) floor = false else still.settle() }

    /** Starts [file] behind the picture. [ended] runs once, whether it finished or failed. */
    fun play(file: File, ended: (failed: Boolean) -> Unit) {
        stopAerial()
        player = AerialPlayer(layer(), file, onFirstFrame = { still.reveal(true); Glass.moving(true) }, onEnd = { failed -> still.reveal(false); Glass.moving(false); ended(failed) }).open()
    }

    /** Starts a channel behind the picture, which lets it through once there's something to see. [ended] runs at most once, and only if it went by itself. */
    fun tune(stream: Stream, began: () -> Unit, ended: (Snag) -> Unit) {
        val picks = stopped?.takeIf { it.first == stream.id }?.second
        on = stream.id
        // From one channel to another with nothing over them, the last picture stays up until there's a new one.
        if (loud) { letGo(); removeCallbacks(shut); removeCallbacks(untuck); leftAt = 0 } else stopAerial(LEAVING)
        said(emptyList())
        player = make(context, layer(), stream, ::fit, { live = true; filled(); still.reveal(true, COMING); Glass.moving(nook == null); began() }, ended).also { picks?.let(it::keep); it.loud(loud); it.said = { all -> said(all) }; it.learnt = { learnt() }; it.dry = { still -> dry(still) }; it.wears = ::wear }.open()
    }

    /** Somebody is watching the channel, with nothing in front of it: it has its sound, and is all there. */
    var loud = false
        set(on) {
            if (field == on) return
            field = on
            player?.loud(on)
            badge.show(worn.takeIf { on })
            // All there is of it is the last picture, which was only there until the next.
            if (!on && player == null) stopAerial(LEAVING)
            if (floor) { invalidate(); still.invalidate() }
            if (shape > 0f) fit(shape)
        }
    private var shape = 0f
    /** The channel's own logo, in a corner of its picture. Only for somebody watching: behind the menus it would be one more thing in the way. */
    private fun wear(what: Wears?) { worn = what; badge.show(what.takeIf { loud }) }
    private var worn: Wears? = null
    /** What's on is more than belongs behind the menus. */
    val grand get() = player?.grand == true
    fun nudge() { player?.nudge() }
    /** What is playing, for whoever is watching it. */
    val clip: Clip? get() = player
    /** Subtitles, and news of what's playing. */
    var said: (List<Cue>) -> Unit = {}
    var learnt: () -> Unit = {}
    /** What somebody is watching has run dry, or still is. */
    var dry: (Boolean) -> Unit = {}
    /** How somebody watching wants a picture that isn't the shape of the screen. */
    var how = Filling.FIT
        set(v) { if (field != v) { field = v; if (shape > 0f) fit(shape) } }

    private fun layer(): SurfaceHolder {
        val view = surface ?: SurfaceView(context).also { surface = it; stage.addView(it, 0, whole()) }
        shape = 0f
        badge.place(0, 0)
        if (view.layoutParams.width != LayoutParams.MATCH_PARENT || view.layoutParams.height != LayoutParams.MATCH_PARENT) view.layoutParams = whole()
        if (view.visibility != View.VISIBLE || floor) still.invalidate()
        view.visibility = View.VISIBLE
        return view.holder
    }

    private fun whole() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)

    /** A squarer picture fills the screen from side to side and loses a little top and bottom: black bars would show behind the menus. Watched, it has its bars. */
    private fun fit(ratio: Float) {
        shape = ratio
        val view = surface ?: return
        if (width == 0 || height == 0) return
        val screen = width / height.toFloat()
        view.layoutParams = if (abs(ratio / screen - 1f) < .02f) whole()
            else if (loud && how == Filling.FILL) whole()
            else if (loud && how == Filling.FIT) (if (ratio < screen) LayoutParams((height * ratio).toInt(), height, Gravity.CENTER) else LayoutParams(width, (width / ratio).toInt(), Gravity.CENTER))
            else if (ratio < screen) LayoutParams(width, (width / ratio).toInt(), Gravity.CENTER)
            else LayoutParams((height * ratio).toInt(), height, Gravity.CENTER)
        badge.place(view.layoutParams.let { if (it.width > 0) it.width else width }, view.layoutParams.let { if (it.height > 0) it.height else height })
    }

    /** Gives the video decoder back. Quick to call; the slow part happens on another thread. */
    fun stopAerial(ms: Int = SLOW) {
        letGo()
        removeCallbacks(shut)
        leftAt = 0
        still.reveal(false, ms)
        Glass.moving(false)
    }

    /** Lets go of a channel that has stopped by itself, and leaves its last picture where it is. */
    fun drop() { val was = player?.picks?.let { on to it }; letGo(); stopped = was }
    /** Which stream that was, and what had been picked to hear and read, for if it's what's started next. */
    private var stopped: Pair<String, TrackSelectionParameters>? = null
    private var on = ""

    private fun letGo() {
        live = false
        filled()
        wear(null)
        stopped = null
        player?.release()
        player = null
    }

    /**
     * The same for a channel someone is moving on from. Its last picture stays where it is until they've stopped: fading it
     * redraws the whole screen, and until then the cards that are moving should have the graphics chip to themselves.
     */
    fun leave() {
        val shown = player?.showing == true
        letGo()
        // With nothing in front of it, that's however long another channel takes. The menus' picture has no business between the two.
        if (loud) return
        if (!shown) { if (leftAt == 0L) stopAerial(LEAVING); return }
        leftAt = SystemClock.uptimeMillis()
        postDelayed(shut, REST_MS)
    }

    /** Another press, so a picture that's been left waits a little longer, though not for ever. */
    fun press() {
        if (leftAt == 0L || SystemClock.uptimeMillis() - leftAt > LONGEST_MS) return
        removeCallbacks(shut)
        postDelayed(shut, REST_MS)
    }

    private var leftAt = 0L
    private val shut = Runnable { stopAerial(LEAVING) }

    /** After the picture has covered it, the surface can go too. */
    fun hideSurface() { if (player == null) { surface?.visibility = View.GONE; if (floor) still.invalidate() } }

    companion object {
        /** A change nobody asked for takes its time. */
        const val SLOW = 900
        /** A channel's picture comes as soon as it can. */
        private const val COMING = 450
        /** Quicker than it came: it's about something you've left. */
        private const val LEAVING = 300
        /** Into its corner, or back out of it. */
        const val TUCK_MS = 240
        private const val QUICK = 260
        const val NOOK_R = 16f
        /** The cards have arrived by then. */
        private const val REST_MS = 200L
        private const val LONGEST_MS = 1_000L
        /** Tests have one that only pretends. */
        internal var make: (Context, SurfaceHolder, Stream, (Float) -> Unit, () -> Unit, (Snag) -> Unit) -> Clip = ::LivePlayer
        private const val DRIFT_MS = 25L
    }

    /** It comes and goes slowly, so that it's never what anybody looks at. While it's there nothing is drawn, as it stays where it is. */
    private class Badge(context: Context) : View(context) {
        private var now: Wears? = null
        private val there = Glide(this, 0f, 600, fades = true)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val to = RectF()
        /** How much of the screen the picture has. Nought is all of it. */
        private var w = 0
        private var h = 0
        private val along = Runnable { invalidate() }

        fun show(what: Wears?) {
            if (what != null) {
                now = what
                paint.colorFilter = if (what.ident.white) PorterDuffColorFilter(0xFFFFFFFF.toInt(), PorterDuff.Mode.SRC_IN) else null
                invalidate()
            }
            there.to(if (what != null) 1f else 0f, if (what != null) 600 else 300)
        }
        fun place(w: Int, h: Int) { if (w != this.w || h != this.h) { this.w = w; this.h = h; invalidate() } }
        override fun hasOverlappingRendering() = false

        override fun onDraw(canvas: Canvas) {
            removeCallbacks(along)
            val a = there.step()
            val on = now ?: return
            if (a <= 0f) { if (there.target <= 0f) now = null; return }
            // Some of a picture that fills the screen is off the edges of it, and that's no place for a logo.
            val pw = if (on.ident.screen || w == 0) width else minOf(w, width)
            val ph = if (on.ident.screen || h == 0) height else minOf(h, height)
            val (x, y, bw, bh) = on.ident.box(floatArrayOf((width - pw) / 2f, (height - ph) / 2f, pw.toFloat(), ph.toFloat()), on.logo.width, on.logo.height)
            val s = System.currentTimeMillis() / 1000
            val (dx, dy) = Ident.nudge(s)
            to.set(x + dx, y + dy, x + dx + bw, y + dy + bh)
            paint.alpha = (255 * on.ident.opacity * a).toInt()
            canvas.drawBitmap(on.logo, null, to, paint)
            postDelayed(along, (Ident.NUDGE - s % Ident.NUDGE) * 1_000)
        }
    }

    private class Still(context: Context) : View(context) {
        var now: Bitmap? = null
            private set
        private var before: Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val mix = Glide(this, 1f, 900, fades = true)
        private val open = Glide(this, 0f, 900, fades = true)
        private var drift: Drift? = null
        private var driftBefore: Drift? = null
        /** Framed photos in front, the latest last. The others are on their way out. */
        private val sheets = ArrayList<Sheet>(3)
        private var front: Sheet? = null
        /** When everything stopped moving, or nought while it is. */
        private var held = SystemClock.uptimeMillis()
        private val from = Rect()
        private val to = RectF()

        /** Waiting for the last change to finish: a picture can't start from halfway between two others. */
        private var next: (() -> Unit)? = null
        /** What that is. */
        private var then: Bitmap? = null
        /** The picture there'll be once nothing is changing. */
        val due: Bitmap? get() = if (next != null) then else now
        private var hid = false

        fun drifting(on: Boolean) {
            val now = SystemClock.uptimeMillis()
            if (on == (held == 0L)) return
            if (on && held > 0L) { drift = drift?.held(now - held); driftBefore = driftBefore?.held(now - held) }
            held = if (on) 0L else now
            // The menus are coming back, and nothing should be crossing the screen behind them.
            if (!on) for (s in sheets) s.fade(160)
            invalidate()
        }

        fun show(bitmap: Bitmap?, ms: Int, drift: Drift?, framed: Framed?, began: (Int) -> Unit) {
            next = null
            then = null
            if (bitmap === now) return
            if (mix.step() < 1f) { then = bitmap; next = { show(bitmap, ms, drift, framed, began) }; return }
            if (bitmap == null || bitmap.hasAlpha()) bare()
            before = now
            driftBefore = this.drift.takeIf { front == null }
            now = bitmap
            // Put up while nothing moves, it sets off from the start when things do.
            this.drift = if (held == 0L) drift else drift?.held(held - SystemClock.uptimeMillis())
            val fade = if (before == null) 0 else ms
            // Someone who has turned animations off on their TV means these too.
            val slide = if (fade == 0 || !ValueAnimator.areAnimatorsEnabled()) 0 else if (ms < SLOW) Sheet.QUICK else Sheet.SLIDE
            front?.leave(slide, ms)
            front = framed?.let { Sheet(this, it, drift, slide, fade) }?.also(sheets::add)
            if (before == null) mix.snap(1f) else { mix.snap(0f); mix.to(1f, ms) }
            began(slide)
        }

        fun shut() { open.snap(0f); invalidate() }
        fun reveal(moving: Boolean, ms: Int = SLOW) { if (moving) bare(); open.to(if (moving) 1f else 0f, ms) }

        /** Told whether what's here hides everything under it: at once when it no longer will, and after it's been drawn when it does. */
        var settled: (Boolean) -> Unit = {}
        private val tell = Runnable { settled(hides()) }
        private val along = Runnable { invalidate() }
        /** Whatever is wanted by then: something newer may have come in the meantime, and mustn't be put back to what it replaced. */
        private val go = Runnable { next?.invoke() }
        private fun bare() { hid = false; settled(false) }
        private fun hides(): Boolean {
            val new = now ?: return false
            val old = before
            // Between two pictures the old one stays whole, with the new one coming up over it. One in a corner is seen through a hole of its own.
            return (open.target == 0f && open.value == 0f || hole() != null) && !new.hasAlpha() && if (old != null) !old.hasAlpha() else mix.value >= 1f
        }

        /** Says it again. */
        fun settle() = settled(hides())

        override fun hasOverlappingRendering() = false

        /** Where to leave what's playing to be seen, when that isn't everywhere. */
        var hole: () -> Hole? = { null }
        /** What to hide it with when there's no picture for that. Nought when there's nothing to hide. */
        var ground: () -> Int = { 0 }

        override fun onDraw(canvas: Canvas) {
            val shut = 1f - open.step()
            val m = mix.step()
            if (m >= 1f) { before = null; if (next != null) post(go) }
            if (hides() != hid) { hid = !hid; removeCallbacks(tell); post(tell) }
            val h = if (shut < 1f) hole() else null
            if (h == null) return all(canvas, shut, m)
            if (!hid) canvas.drawPath(h.corners, h.paint)
            canvas.save()
            canvas.clipOutPath(h.path)
            pictures(canvas, 1f, m)
            canvas.restore()
            if (shut <= 0f) return
            canvas.save()
            canvas.clipPath(h.path)
            all(canvas, shut, m)
            canvas.restore()
        }

        private fun all(canvas: Canvas, shut: Float, m: Float) {
            if (shut <= 0f) return
            if (now == null) ground().let { if (it != 0) canvas.drawColor(it and 0xFFFFFF or ((255 * shut).toInt() shl 24)) }
            pictures(canvas, shut, m)
        }

        private fun pictures(canvas: Canvas, shut: Float, m: Float) {
            // Fading to nothing, the old picture has to go by itself.
            val at = if (held == 0L) SystemClock.uptimeMillis() else held
            before?.let { draw(canvas, it, if (now == null) (1f - m) * shut else shut, driftBefore, at) }
            now?.let { draw(canvas, it, m * shut, drift.takeIf { front == null }, at) }
            if (sheets.isNotEmpty()) {
                canvas.save()
                canvas.scale(width / 1920f, width / 1920f)
                for (s in sheets) s.draw(canvas, shut, at)
                canvas.restore()
                sheets.removeAll { it.gone }
            }
            // It moves less than a tenth of a point at a time, so half as often as the screen can is plenty.
            // Only ever one waiting: a fade draws every frame, and if each left its own behind they'd never slow down again.
            removeCallbacks(along)
            if (held == 0L && drift?.moving(at) == true) postDelayed(along, DRIFT_MS)
        }

        private fun draw(canvas: Canvas, b: Bitmap, alpha: Float, drift: Drift?, at: Long) {
            paint.alpha = (255 * alpha).toInt()
            val s = maxOf(width / b.width.toFloat(), height / b.height.toFloat())
            val w = (width / s).toInt()
            val h = (height / s).toInt()
            from.set((b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2)
            to.set(0f, 0f, width.toFloat(), height.toFloat())
            if (drift != null) {
                val more = drift.size(at) - 1f
                to.set(-width * drift.x * more, -height * drift.y * more, width * (1f + (1f - drift.x) * more), height * (1f + (1f - drift.y) * more))
            }
            canvas.drawBitmap(b, from, to, paint)
        }
    }
}

/** One muted clip from a file. */
private class AerialPlayer(
    holder: SurfaceHolder,
    private val file: File,
    private val onFirstFrame: () -> Unit,
    private val onEnd: (failed: Boolean) -> Unit,
) : Clip(holder) {
    private var media: MediaPlayer? = null

    override fun begin() {
        if (media != null) return
        val m = MediaPlayer()
        media = m
        try {
            m.setSurface(holder.surface)
            m.setDataSource(file.path)
            m.setVolume(0f, 0f)
            m.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) main.post { if (!over) { showing = true; onFirstFrame() } }
                false
            }
            m.setOnCompletionListener { finish(false) }
            m.setOnErrorListener { _, _, _ -> finish(true); true }
            m.setOnPreparedListener { it.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING); it.start() }
            m.prepareAsync()
        } catch (e: Exception) {
            finish(true)
        }
    }

    override fun end() {
        media?.release()
        media = null
    }

    private fun finish(failed: Boolean) { main.post { if (!over) { showing = false; onEnd(failed) } } }
}
