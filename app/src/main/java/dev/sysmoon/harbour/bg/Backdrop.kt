package dev.sysmoon.harbour.bg

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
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
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import dev.sysmoon.harbour.ui.Glass
import dev.sysmoon.harbour.ui.Glide
import dev.sysmoon.harbour.ui.Kit
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A drawn character, and what it stands behind. Places are on the 1920 by 1080 grid. */
class Cast(val friend: Bitmap, val x: Int, val y: Int, val front: Bitmap?, val frontX: Int, val frontY: Int)

/**
 * The background: a still picture, with an aerial underneath it.
 *
 * The aerial has its own hardware layer, so its frames never pass through the
 * app's drawing. The picture covers it while a clip starts or ends, then fades
 * to let it through. A still picture costs nothing once it is drawn.
 *
 * On a child's screen a character stands in the picture and bobs about, but
 * only while nobody is pressing anything.
 */
class Backdrop(context: Context) : FrameLayout(context) {
    private val still = Still(context)
    private var surface: SurfaceView? = null
    private var player: AerialPlayer? = null
    private val friend = Cutout(context)
    private val front = Cutout(context)
    private var cast: Cast? = null
    private var awake = false
    private var bob: ObjectAnimator? = null
    private val sway = Runnable { bob?.let { if (awake) if (it.isStarted) it.resume() else it.start() } }

    init {
        setBackgroundColor(Kit.INK)
        addView(still, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(friend, LayoutParams(0, 0))
        addView(front, LayoutParams(0, 0))
    }

    val playing: Boolean get() = player?.showing == true

    /** [frosted] is the same picture as seen through glass. */
    fun show(bitmap: Bitmap, frosted: Bitmap?, cast: Cast? = null) { still.show(bitmap); Glass.behind(frosted); enter(cast) }
    fun clear() { still.show(null); Glass.behind(null); enter(null) }

    /** Told when a drawn scene takes over from pictures, or they from it. */
    var drawn: (Boolean) -> Unit = {}

    /** The last character slips away with its picture, and the next pops up once its own has arrived. */
    private fun enter(next: Cast?) {
        if (next === cast) return
        val before = cast
        cast = next
        if ((before == null) != (next == null)) drawn(next != null)
        bob?.cancel()
        bob = null
        removeCallbacks(sway)
        for (v in arrayOf(friend, front)) v.animate().cancel()
        if (before == null) return pop(next)
        front.animate().alpha(0f).setDuration(260)
        friend.animate().alpha(0f).setStartDelay(0).setDuration(260).withEndAction { pop(cast) }
    }

    private fun pop(next: Cast?) {
        friend.show(next?.friend, next?.x ?: 0, next?.y ?: 0)
        front.show(next?.front, next?.frontX ?: 0, next?.frontY ?: 0)
        if (next == null) return
        val k = resources.displayMetrics.widthPixels / 1920f
        friend.rotation = 0f
        friend.translationY = 70f * k
        front.animate().alpha(1f).setStartDelay(420).setDuration(200)
        friend.animate().alpha(1f).translationY(-REACH * k).setStartDelay(520).setDuration(620).setInterpolator(OvershootInterpolator(1.6f)).withEndAction {
            friend.pivotX = friend.width / 2f
            friend.pivotY = friend.height * .8f
            bob = ObjectAnimator.ofPropertyValuesHolder(friend, PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -REACH * k, REACH * k), PropertyValuesHolder.ofFloat(View.ROTATION, 0f, 1.3f)).apply {
                duration = 3_400
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
            }
            postDelayed(sway, STILL_FOR)
        }
    }

    /** Someone is pressing buttons. The character waits, wherever it is, so every frame is theirs. */
    fun hush() {
        if (cast == null) return
        bob?.pause()
        removeCallbacks(sway)
        if (awake) postDelayed(sway, STILL_FOR)
    }

    /** Whether anyone can see it. */
    fun wake(on: Boolean) {
        awake = on
        hush()
    }

    /** A drawn scene is up, or on its way out. */
    val cartoon get() = cast != null

    /** True while the character is moving. */
    val lively: Boolean get() = bob?.let { it.isStarted && !it.isPaused } == true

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

    /** A picture only as big as itself, so moving it redraws only the screen it covers. */
    private class Cutout(context: Context) : View(context) {
        private var picture: Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val to = RectF()

        fun show(next: Bitmap?, x: Int, y: Int) {
            picture = next
            alpha = 0f
            val k = resources.displayMetrics.widthPixels / 1920f
            layoutParams = (layoutParams as LayoutParams).apply {
                width = ((next?.width ?: 0) * k).toInt()
                height = ((next?.height ?: 0) * k).toInt()
                leftMargin = (x * k).toInt()
                topMargin = (y * k).toInt()
            }
            invalidate()
        }

        override fun hasOverlappingRendering() = false
        override fun onDraw(canvas: Canvas) {
            to.set(0f, 0f, width.toFloat(), height.toFloat())
            picture?.let { canvas.drawBitmap(it, null, to, paint) }
        }
    }

    private companion object {
        /** How far the character moves either way, on the grid. */
        const val REACH = 8f
        const val STILL_FOR = 1_500L
    }

    private class Still(context: Context) : View(context) {
        private var now: Bitmap? = null
        private var before: Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val mix = Glide(this, 1f, 900)
        private val open = Glide(this, 0f, 900)
        private val from = Rect()
        private val to = RectF()

        fun show(bitmap: Bitmap?) {
            if (bitmap === now) return
            before = now
            now = bitmap
            if (before == null) mix.snap(1f) else { mix.snap(0f); mix.to(1f) }
        }

        fun reveal(aerial: Boolean) = open.to(if (aerial) 1f else 0f)

        override fun hasOverlappingRendering() = false

        override fun onDraw(canvas: Canvas) {
            val shut = 1f - open.step()
            val m = mix.step()
            if (m >= 1f) before = null
            if (shut <= 0f) return
            // Fading to nothing, the old picture has to go by itself.
            before?.let { draw(canvas, it, if (now == null) (1f - m) * shut else shut) }
            now?.let { draw(canvas, it, m * shut) }
        }

        private fun draw(canvas: Canvas, b: Bitmap, alpha: Float) {
            paint.alpha = (255 * alpha).toInt()
            val s = maxOf(width / b.width.toFloat(), height / b.height.toFloat())
            val w = (width / s).toInt()
            val h = (height / s).toInt()
            from.set((b.width - w) / 2, (b.height - h) / 2, (b.width + w) / 2, (b.height + h) / 2)
            to.set(0f, 0f, width.toFloat(), height.toFloat())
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

    private fun finish(failed: Boolean) { main.post { if (!over) onEnd(failed) } }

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
