package dev.sysmoon.harbour.play

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.sysmoon.harbour.core.Dir
import dev.sysmoon.harbour.core.Skip
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.OK
import dev.sysmoon.harbour.ui.Pace
import dev.sysmoon.harbour.ui.Skin
import dev.sysmoon.harbour.ui.direction
import java.io.File

/**
 * A trailer that's only on YouTube, full screen, in the player YouTube has for other people's pages: see trailer.html. It needs no
 * app and asks nobody to sign in.
 *
 * It has a film's controls and none of YouTube's. The remote never reaches the page, so nothing on it can lead away from here.
 */
class TrailerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var stage: FrameLayout
    private lateinit var curtain: Curtain
    private lateinit var controls: Controls
    private var web: WebView? = null
    /** YouTube's player is there to be told things. */
    private var ready = false
    private var paused = false
    /** Why there's nothing to see, once that's been said. */
    private var failed = false
    private var touched = false
    private var place = 0.0
    private var length = 0.0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Skin.told(intent)
        Kit.load(this)
        Kit.dress(child = false)
        curtain = Curtain(this)
        controls = Controls(this)
        stage = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            listOf(curtain, controls).forEach(::addView)
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
        }
        setContentView(stage)
        @Suppress("DEPRECATION") Pace.keep(stage, windowManager.defaultDisplay.refreshRate)
        stage.requestFocus()
        stage.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        controls.onUp = { curtain.bare = it && !failed }
        begin()
        // The home screen has the same picture up, and stays until this one is ready to take its place.
        val by = SystemClock.uptimeMillis() + 400
        stage.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!curtain.settled && SystemClock.uptimeMillis() < by) return false
                stage.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Skin.told(intent)
        Kit.dress(child = false)
        begin()
    }

    /** Nothing is left running behind another app, and a trailer isn't worth coming back to the middle of. */
    override fun onStop() {
        end()
        // Whoever comes home from somewhere else later could be anybody.
        val counter = Counter(applicationContext)
        Thread({ runCatching { counter.left() }; counter.close() }, "trailer over").start()
        super.onStop()
        finish()
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }

    private fun begin() {
        end()
        paused = false; failed = false; touched = false; place = 0.0; length = 0.0
        controls.title = intent.getStringExtra(TITLE).orEmpty()
        controls.line = intent.getStringExtra(LINE).orEmpty()
        controls.playing = true
        controls.waiting = false
        controls.target = null
        controls.at(0.0, 0.0, 0.0)
        controls.show(false)
        cover()
        awake(true)
        main.postDelayed(late, PATIENCE)
        // The first web page a TV opens takes it a moment, so what's in front of it goes up first.
        main.post(::open)
    }

    private fun cover() { curtain.title = controls.title; curtain.line = ""; curtain.show(intent.getStringArrayExtra(BEHIND).orEmpty().map(::File), solid = true) }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open() {
        // A TV can come without the part of Android that shows web pages, or have it turned off or half way through an update.
        val w = runCatching { WebView(this) }.onFailure { Log.w("Harbour", "Trailer: ${it.message}") }.getOrNull() ?: return fail(NO_PAGES)
        web = w
        w.setBackgroundColor(0xFF000000.toInt())
        w.isFocusable = false
        w.isFocusableInTouchMode = false
        w.settings.run {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
        }
        w.addJavascriptInterface(Page(w), "harbour")
        w.webViewClient = object : WebViewClient() {
            /** It stays on this page, whatever is on it. */
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame || request.url.scheme !in setOf("https", "about", "blob", "data")
            /** Without an answer to this, Android would end the whole of it. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { if (view === web) fail(STOPPED); return true }
        }
        w.webChromeClient = object : WebChromeClient() {
            /** Otherwise it's a large grey arrow, until there's a picture. */
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        stage.addView(w, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Too old for this, and it plays as YouTube sees fit.
        runCatching { if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(w, read("trailer.js"), PLAYERS) }.onFailure { Log.w("Harbour", "Trailer: ${it.message}") }
        // YouTube has to be told who's asking, which for an app is its own name as an address.
        w.loadDataWithBaseURL("https://$packageName/", read("trailer.html"), "text/html", "utf-8", null)
    }

    private fun read(name: String) = assets.open(name).use { it.reader().readText() }

    private fun end() {
        main.removeCallbacksAndMessages(null)
        ready = false
        val w = web ?: return
        web = null
        stage.removeView(w)
        w.destroy()
    }

    /** What the page can say, and all it can ask. YouTube's half of it could too, so nothing here matters to anything but this trailer. */
    inner class Page internal constructor(private val of: WebView) {
        private fun heard(what: () -> Unit) { main.post { if (web === of) what() } }

        @JavascriptInterface fun names(): String = intent.getStringArrayExtra(NAMES).orEmpty().joinToString(",")
        @JavascriptInterface fun at(place: Double, length: Double, loaded: Double) = heard {
            this@TrailerActivity.place = place
            this@TrailerActivity.length = length
            controls.at(place, length, loaded)
        }
        @JavascriptInterface fun said(what: String, code: Int) = heard { on(what, code) }
    }

    private fun on(what: String, code: Int) {
        when (what) {
            "ready" -> {
                ready = true
                main.removeCallbacks(late)
                // It has things of its own to show before a picture, and they aren't to be hidden for long.
                main.postDelayed(lift, 4_000)
            }
            "playing" -> { lift.run(); controls.waiting = false; stopped(false) }
            "paused" -> { controls.waiting = false; stopped(true) }
            "waiting" -> controls.waiting = true
            "over" -> finish()
            "lost" -> fail(QUIET)
            "none" -> { Log.w("Harbour", "Trailer: YouTube said $code"); fail(if (code == 101 || code == 150) KEPT else if (code == 100) GONE else STOPPED) }
        }
    }

    private val lift = Runnable { curtain.lift() }
    private val late = Runnable { fail(QUIET) }

    /** Says why, in place of the trailer, for long enough to be read. */
    private fun fail(why: String) {
        end()
        failed = true
        controls.target = null
        controls.waiting = false
        controls.show(false)
        if (!curtain.up) cover()
        curtain.bare = false
        curtain.busy = false
        curtain.line = why
        main.postDelayed(::finish, 8_000)
    }

    // The remote.

    private fun tell(what: String) { web?.evaluateJavascript(what, null) }

    /** It has been paused or set going, here or by YouTube itself. */
    private fun stopped(on: Boolean) {
        if (paused == on) return
        paused = on
        controls.playing = !on
        wake()
    }

    private fun pause(on: Boolean) { if (!ready) return; tell("pause($on)"); stopped(on) }

    private fun skip(forward: Boolean, repeats: Int) {
        if (!ready || length <= 0) return
        controls.target = Skip.to(controls.target ?: place, forward, repeats, length)
        wake()
        main.removeCallbacks(land)
        main.postDelayed(land, 550)
    }
    private val land: Runnable = Runnable {
        val to = controls.target ?: return@Runnable
        main.removeCallbacks(land)
        controls.target = null
        place = to
        controls.at(to, length, to)
        tell("go($to)")
        wake()
    }

    private fun wake() {
        controls.show(true)
        main.removeCallbacks(settle)
        main.postDelayed(settle, 4_000)
        main.removeCallbacks(restful)
        awake(true)
        // Left paused, the screen may rest like any other.
        if (paused) main.postDelayed(restful, 10 * 60_000)
    }
    private val settle = Runnable { if (!paused && controls.target == null) controls.show(false) }
    private val restful = Runnable { if (paused) awake(false) }

    /** Only when it's news: Android lays the whole window out again each time it's told. */
    private fun awake(on: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if ((window.attributes.flags and flag != 0) != on) if (on) window.addFlags(flag) else window.clearFlags(flag)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val once = down && e.repeatCount == 0
        val dir = direction(e.keyCode)
        val back = e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE
        when {
            back -> if (!down) when {
                controls.target != null -> { main.removeCallbacks(land); controls.target = null; wake() }
                controls.up && !paused && touched -> controls.show(false)
                else -> finish()
            }
            dir == Dir.LEFT || dir == Dir.RIGHT -> if (down) skip(dir == Dir.RIGHT, e.repeatCount)
            dir != null -> if (once && ready) wake()
            e.keyCode in OK -> if (once) when {
                failed -> finish()
                !ready -> Unit
                controls.target != null -> land.run()
                // The first press shows what's on and how far along it is. The next, while that's up, pauses.
                controls.up || paused -> pause(!paused)
                else -> wake()
            }
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || e.keyCode == KeyEvent.KEYCODE_SPACE -> if (once) pause(!paused)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY -> if (once) pause(false)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE -> if (once) pause(true)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_STOP -> if (once) finish()
            e.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || e.keyCode == KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> if (down) skip(true, e.repeatCount)
            e.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || e.keyCode == KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> if (down) skip(false, e.repeatCount)
            else -> return super.dispatchKeyEvent(e)
        }
        if (once && !back) touched = true
        return true
    }

    companion object {
        private const val NAMES = "names"
        private const val TITLE = "title"
        private const val LINE = "line"
        private const val BEHIND = "behind"
        /** Where YouTube's player comes from. */
        private val PLAYERS = setOf("https://www.youtube-nocookie.com", "https://www.youtube.com")
        /** How long YouTube has to answer. */
        private const val PATIENCE = 20_000L
        const val QUIET = "YouTube isn\u2019t answering"
        const val KEPT = "YouTube won\u2019t let this one play here"
        const val GONE = "This has been taken off YouTube"
        const val STOPPED = "YouTube couldn\u2019t play this"
        const val NO_PAGES = "Turn on or update Android System WebView in this TV\u2019s apps to watch this"

        /** [names] are what YouTube calls it, and then any others to try if that won't play. */
        fun of(context: Context, names: List<String>, title: String, line: String, behind: List<File>): Intent = Intent(context, TrailerActivity::class.java)
            .putExtra(NAMES, names.toTypedArray()).putExtra(TITLE, title).putExtra(LINE, line).putExtra(BEHIND, behind.map { it.path }.toTypedArray()).putExtra(Skin.KEY, Skin.chosen.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
