package dev.sysmoon.harbour.bg

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaPlayer
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import dev.sysmoon.harbour.core.Drift
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Shade
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The background: a still picture, with an aerial underneath it.
 *
 * The aerial has its own hardware layer, so its frames never pass through the
 * app's drawing. The picture covers it while a clip starts or ends, then fades
 * to let it through. A still picture costs nothing once it is drawn.
 */
class Backdrop(context: Context) : FrameLayout(context) {
    private val still = Still(context)
    private var surface: SurfaceView? = null
    private var player: AerialPlayer? = null

    init {
        setBackgroundColor(Kit.INK)
        addView(still, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** The picture that is up, or is on its way up. */
    val picture: Bitmap? get() = still.now
    val playing: Boolean get() = player?.showing == true
    /** An aerial is playing, or about to. */
    val busy: Boolean get() = player != null

    /**
     * [frosted] is the same picture as seen through glass, [shade] what it needs to be written on, and [drift] how it moves, if it does.
     * [framed] is a photo to go in front of it, and is then what moves. [began] is told once the last change is out of the way and
     * this one sets off, with how long anything crossing the screen takes: nought if nothing should.
     */
    fun show(bitmap: Bitmap, frosted: Bitmap?, shade: Shade = Shade.DARK, ms: Int = SLOW, drift: Drift? = null, framed: Framed? = null, began: (Int) -> Unit = {}) {
        still.show(bitmap, ms, drift, framed, began); Glass.behind(frosted); shaded(shade, ms)
    }
    fun clear() { still.show(null, SLOW, null, null) {}; Glass.behind(null); shaded(Shade.DARK, SLOW) }

    /** Whether pictures may move. They only do with the menus away: behind those one stays wherever it had got to, and costs nothing. */
    fun drifting(on: Boolean) = still.drifting(on)

    private var shade = Shade.DARK
    private fun shaded(next: Shade, ms: Int) { if (next != shade) { shade = next; onShade(next, ms) } }
    var onShade: (Shade, Int) -> Unit = { _, _ -> }

    /** Starts [file] behind the picture. [ended] runs once, whether it finished or failed. */
    fun play(file: File, ended: (failed: Boolean) -> Unit) {
        stopAerial()
        val view = surface ?: SurfaceView(context).also {
            surface = it
            addView(it, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        view.visibility = View.VISIBLE
        player = AerialPlayer(view.holder, file, onFirstFrame = { still.reveal(true); Glass.moving(true) }, onEnd = { failed -> still.reveal(false); Glass.moving(false); ended(failed) })
    }

    /** Gives the video decoder back. Quick to call; the slow part happens on another thread. */
    fun stopAerial() {
        still.reveal(false)
        Glass.moving(false)
        player?.release()
        player = null
    }

    /** After the picture has covered it, the surface can go too. */
    fun hideSurface() { if (player == null) surface?.visibility = View.GONE }

    companion object {
        /** A change nobody asked for takes its time. */
        const val SLOW = 900
        private const val DRIFT_MS = 25L
    }

    private class Still(context: Context) : View(context) {
        var now: Bitmap? = null
            private set
        private var before: Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val mix = Glide(this, 1f, 900)
        private val open = Glide(this, 0f, 900)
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
            if (bitmap === now) return
            if (mix.step() < 1f) { next = { show(bitmap, ms, drift, framed, began) }; return }
            before = now
            driftBefore = this.drift.takeIf { front == null }
            now = bitmap
            this.drift = drift
            val fade = if (before == null) 0 else ms
            // Someone who has turned animations off on their TV means these too.
            val slide = if (fade == 0 || !ValueAnimator.areAnimatorsEnabled()) 0 else if (ms < SLOW) Sheet.QUICK else Sheet.SLIDE
            front?.leave(slide, ms)
            front = framed?.let { Sheet(this, it, drift, slide, fade) }?.also(sheets::add)
            if (before == null) mix.snap(1f) else { mix.snap(0f); mix.to(1f, ms) }
            began(slide)
        }

        fun reveal(aerial: Boolean) = open.to(if (aerial) 1f else 0f)

        override fun hasOverlappingRendering() = false

        override fun onDraw(canvas: Canvas) {
            val shut = 1f - open.step()
            val m = mix.step()
            if (m >= 1f) { before = null; next?.let { post(it); next = null } }
            if (shut <= 0f) return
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
            if (held == 0L && drift?.moving(at) == true) postInvalidateDelayed(DRIFT_MS)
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

/** One muted clip on one surface. Every MediaPlayer call happens on its own thread, because release can take a while. */
private class AerialPlayer(
    private val holder: SurfaceHolder,
    private val file: File,
    private val onFirstFrame: () -> Unit,
    private val onEnd: (failed: Boolean) -> Unit,
) : SurfaceHolder.Callback {
    @Volatile var showing = false
        private set
    @Volatile private var over = false
    private var media: MediaPlayer? = null

    init {
        holder.addCallback(this)
        if (holder.surface?.isValid == true) start()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = start()
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    /** The surface is about to vanish: wait briefly so the decoder never draws into nothing. */
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val done = CountDownLatch(1)
        release { done.countDown() }
        done.await(150, TimeUnit.MILLISECONDS)
    }

    private fun start() {
        worker.post {
            if (over || media != null) return@post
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
    }

    private fun finish(failed: Boolean) { main.post { if (!over) { showing = false; onEnd(failed) } } }

    fun release(then: () -> Unit = {}) {
        over = true
        showing = false
        holder.removeCallback(this)
        worker.post {
            runCatching { media?.release() }
            media = null
            then()
        }
    }

    private companion object {
        val main = Handler(Looper.getMainLooper())
        val worker = Handler(HandlerThread("aerial").apply { start() }.looper)
    }
}
