package dev.sysmoon.harbour

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import dev.sysmoon.harbour.core.Camera
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.link.Stills
import dev.sysmoon.harbour.ui.Fitted
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Layer
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Prompts
import dev.sysmoon.harbour.ui.direction

/**
 * One camera, full screen; left and right change which.
 *
 * Still pictures appear at once and keep coming until the video is ready, and
 * come back if it fails. The film behind stops by itself, as for any app.
 */
@OptIn(UnstableApi::class)
class CameraActivity : Activity() {
    private lateinit var stage: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var still: Still
    private lateinit var words: Words
    private val stills = Stills(1280, 720) { _, b -> still.picture = b }
    private var player: ExoPlayer? = null
    private var showing = ""
    private var visit = 0
    private var failures = 0
    /** How this visit is being shown, so it starts again if Home Assistant says it's another kind of camera. */
    private var live = false
    private val onData: () -> Unit = { camera()?.let { if (it.live != live) open(showing) else words.show(names(), index(), live) } }
    private val restful = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Kit.load(this)
        video = SurfaceView(this)
        still = Still(this)
        words = Words(this)
        stage = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            listOf(video, still, words).forEach(::addView)
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
        }
        setContentView(stage)
        stage.requestFocus()
        stage.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        showing = intent.getStringExtra(CAMERA).orEmpty()
    }

    override fun onStart() {
        super.onStart()
        Hub.listen(onData)
        Hub.house.watch()
        open(showing)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(CAMERA)?.let(::open)
    }

    /** Nothing is left running, and Home never comes back to a camera. */
    override fun onStop() {
        visit++
        stills.stop()
        release()
        Hub.main.removeCallbacks(restful)
        Hub.forget(onData)
        Hub.house.unwatch()
        // Left for somewhere other than home, so coming home later is coming home.
        if (Hub.onHome == null) Hub.askWho = true
        super.onStop()
        finish()
    }

    /** The chosen cameras, and the one asked for if it isn't among them. */
    private fun all(): List<Camera> = Hub.cameras.let { l -> if (l.any { it.entity == showing }) l else listOf(Hub.house.known[showing] ?: Camera(showing, "", live = false, there = true)) + l }
    private fun names() = all().map { it.name }
    private fun index() = all().indexOfFirst { it.entity == showing }
    private fun camera() = all().getOrNull(index())?.takeIf { showing.isNotEmpty() }

    private fun open(entity: String) {
        showing = entity
        failures = 0
        val camera = camera() ?: return finish()
        release()
        still.picture = Hub.house.pictures[entity]
        still.visibility = View.VISIBLE
        words.show(names(), index(), camera.live)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Hub.main.removeCallbacks(restful)
        Hub.main.postDelayed(restful, 10 * 60_000)
        watch(camera)
    }

    private fun watch(camera: Camera) {
        val mine = ++visit
        live = camera.live
        // A battery camera is kept awake for a minute at most. OK asks for more.
        stills.start(listOf(camera.entity), if (camera.live) 300 else 1_500, if (camera.live) Long.MAX_VALUE else 60_000)
        if (!camera.live) return
        // On its own thread: this can take a while, and a light switch mustn't wait behind it.
        Thread({
            val url = runCatching { Hub.house.stream(camera.entity) }.onFailure { Log.w("Harbour", "Camera video: ${it.message}") }.getOrNull() ?: return@Thread
            Hub.main.post { if (visit == mine) play(url, mine) }
        }, "camera video").start()
    }

    private fun play(url: String, mine: Int) {
        val p = ExoPlayer.Builder(this).build()
        player = p
        p.setVideoSurfaceView(video)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (visit != mine) return
                stills.stop()
                still.visibility = View.INVISIBLE
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width == 0 || size.height == 0 || stage.width == 0) return
                val s = minOf(stage.width.toFloat() / size.width, stage.height.toFloat() / size.height)
                video.layoutParams = FrameLayout.LayoutParams((size.width * s).toInt(), (size.height * s).toInt(), Gravity.CENTER)
            }

            override fun onPlayerError(e: PlaybackException) {
                if (visit != mine) return
                Log.w("Harbour", "Camera video: ${e.errorCodeName}")
                release()
                still.visibility = View.VISIBLE
                val camera = camera() ?: return
                // Once more from the start, in case it was only slow to begin. After that, pictures will do.
                if (failures++ == 0) watch(camera) else stills.start(listOf(camera.entity), 300)
            }
        })
        p.setMediaSource(HlsMediaSource.Factory(DefaultHttpDataSource.Factory().setConnectTimeoutMs(5_000).setReadTimeoutMs(15_000)).createMediaSource(MediaItem.fromUri(url)))
        p.playWhenReady = true
        p.prepare()
    }

    private fun release() {
        player?.release()
        player = null
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val dir = direction(e.keyCode)
        when {
            dir == Dir.LEFT || dir == Dir.RIGHT -> if (down && e.repeatCount == 0) {
                val l = all()
                if (l.size > 1) open(l[(index() + if (dir == Dir.RIGHT) 1 else l.size - 1) % l.size].entity)
            }
            dir != null -> if (down) words.wake()
            e.keyCode in OK -> if (down && e.repeatCount == 0) { words.wake(); camera()?.takeIf { !it.live }?.let(::watch) }
            e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE -> if (!down) finish()
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }

    companion object {
        private const val CAMERA = "camera"
        fun of(context: Context, entity: String): Intent = Intent(context, CameraActivity::class.java).putExtra(CAMERA, entity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

/** The latest picture, as large as it goes without cutting any off. */
private class Still(context: Context) : View(context) {
    var picture: Bitmap? = null
        set(v) { field = v; invalidate() }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val word = Kit.text(Kit.body, 32f, Kit.MUTED).apply { textAlign = Paint.Align.CENTER }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF000000.toInt())
        val b = picture
        // A camera on a battery takes a few seconds to wake.
        if (b == null) { word.textSize = 32f * height / 1080f; c.drawText("Getting a picture\u2026", width / 2f, height / 2f, word); return }
        val s = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
        box.set((width - b.width * s) / 2f, (height - b.height * s) / 2f, (width + b.width * s) / 2f, (height + b.height * s) / 2f)
        c.drawBitmap(b, null, box, smooth)
    }
}

/** Which camera this is, for a few seconds. */
private class Words(context: Context) : Layer(context) {
    private var name = ""
    private var hint = ""
    private var at = 0
    private var of = 0
    private val title = Kit.text(Kit.display, 48f, Kit.TEXT, -.5f)
    private val small = Kit.text(Kit.body, 26f, Kit.TEXT)
    private val dot = Kit.fill(Kit.TEXT)
    /** Along the bottom: cameras write their own date and time along the top. */
    private val foot by Fitted { Paint().apply { shader = LinearGradient(0f, 800f, 0f, 1080f, Kit.tone(0x0004080F), Kit.tone(0xD904080F.toInt()), Shader.TileMode.CLAMP) } }
    private val fade = Runnable { animate().alpha(0f).setDuration(400) }

    fun show(names: List<String>, index: Int, live: Boolean) {
        if (names.getOrNull(index) == name && of == names.size && at == index) return
        name = names.getOrNull(index).orEmpty()
        at = index
        of = names.size
        hint = listOf(if (of > 1) "[Left][Right] Change camera" else "", if (live) "" else "[OK] New picture").filter { it.isNotEmpty() }.joinToString(Prompt.GAP)
        wake()
        invalidate()
    }

    fun wake() {
        animate().cancel()
        alpha = 1f
        removeCallbacks(fade)
        postDelayed(fade, 4_000)
    }

    override fun paint(c: Canvas) {
        c.drawRect(0f, 800f, 1920f, 1080f, foot)
        c.drawText(name, 96f, if (hint.isEmpty()) 1016f else 972f, title)
        Prompts.draw(c, hint, 96f, 1016f, small)
        if (of > 1) for (i in 0 until of) {
            dot.alpha = if (i == at) 255 else 90
            c.drawCircle(1824f - (of - 1 - i) * 28f, 1007f, 7f, dot)
        }
    }
}
