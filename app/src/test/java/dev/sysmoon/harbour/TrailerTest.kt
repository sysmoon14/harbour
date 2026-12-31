package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import dev.sysmoon.harbour.play.Controls
import dev.sysmoon.harbour.play.TrailerActivity
import dev.sysmoon.harbour.ui.Curtain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** A trailer from YouTube, with somebody else in the part of YouTube's player: what the page says is said for it here. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TrailerTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var c: ActivityController<TrailerActivity>
    private val a get() = c.get()
    private var web: WebView? = null
    private lateinit var page: TrailerActivity.Page

    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private fun <T : View> find(type: Class<T>): T? = seek(a.window.decorView, type)
    private val curtain get() = find(Curtain::class.java)!!
    private val controls get() = find(Controls::class.java)!!
    /** What the page was last told to do. */
    private val told get() = shadowOf(web!!).lastEvaluatedJavascript
    private val awake get() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    private fun rest(ms: Long = 100) = looper.idleFor(Duration.ofMillis(ms))
    private fun says(what: String, code: Int = 0) { page.said(what, code); rest(10) }
    private fun at(place: Double) { page.at(place, 140.0, place + 20); rest(10) }
    private fun key(vararg codes: Int) = codes.forEach { code ->
        val t = SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0)); rest(50)
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT; private val back = KeyEvent.KEYCODE_BACK

    private fun shot(name: String) {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)); view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(3) { view.draw(Canvas(b)); Thread.sleep(60); rest(300) }
        b.eraseColor(0); view.draw(Canvas(b))
        File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Before fun open() {
        val behind = File(Shown.painted("trailer", 1280, 720, 0xFF2E6B62.toInt()))
        c = Robolectric.buildActivity(TrailerActivity::class.java, TrailerActivity.of(Hub.app, listOf("abc-DEF_123", "other_1"), "Official Trailer", "The Lantern \u00b7 Trailer", listOf(behind))).setup()
        rest()
        web = find(WebView::class.java)
        page = shadowOf(web!!).getJavascriptInterface("harbour") as TrailerActivity.Page
    }

    @After fun close() { if (!a.isDestroyed) c.pause().stop().destroy(); Hub.askWho = true; rest(500) }

    private fun begun() { says("ready"); says("waiting"); says("playing"); at(1.0); rest(400) }

    @Test fun `it plays in a page of Harbour's own, which says whose it is and what to play`() {
        val loaded = shadowOf(web!!).lastLoadDataWithBaseURL
        assertEquals("YouTube turns away a page that won't say", "https://dev.sysmoon.harbour/", loaded.baseUrl)
        assertTrue("youtube-nocookie.com" in loaded.data && "https://www.youtube.com/iframe_api" in loaded.data)
        assertEquals("abc-DEF_123,other_1", page.names())
        assertFalse("it starts by itself", web!!.settings.mediaPlaybackRequiresUserGesture)
        assertFalse("and nothing on it can be pressed", web!!.isFocusable)
        assertTrue(awake); assertTrue("there's a picture meanwhile", curtain.up); assertEquals("Official Trailer", curtain.title); shot("trailer-opening")
        begun(); assertFalse(curtain.up); assertFalse("nothing over the start of it", controls.up)
        says("over"); assertTrue("and then back to where they were", a.isFinishing)
    }

    @Test fun `it goes nowhere else, whatever's on the page`() {
        fun asks(url: String, main: Boolean) = shadowOf(web!!).webViewClient.shouldOverrideUrlLoading(web!!, object : android.webkit.WebResourceRequest {
            override fun getUrl() = android.net.Uri.parse(url); override fun isForMainFrame() = main; override fun isRedirect() = false; override fun hasGesture() = true; override fun getMethod() = "GET"; override fun getRequestHeaders() = emptyMap<String, String>()
        })
        assertTrue(asks("https://www.youtube.com/watch?v=abc", true)); assertTrue(asks("vnd.youtube:abc", false)); assertTrue(asks("intent://www.youtube.com/#Intent;end", false))
        assertFalse("the player itself", asks("https://www.youtube-nocookie.com/embed/abc", false))
    }

    @Test fun `the remote does what it does for a film`() {
        key(ok); assertNull("not until it's there", told); begun()
        key(ok); assertTrue(controls.up); assertNull("the first press only shows it", told); shot("trailer-controls")
        key(ok); assertEquals("pause(true)", told); assertFalse(controls.playing); rest(6_000); assertTrue("paused, it stays up", controls.up); shot("trailer-paused")
        rest(11 * 60_000); assertFalse("the screen can rest", awake)
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); assertEquals("pause(false)", told); assertTrue(awake); says("playing"); rest(6_000); assertFalse(controls.up)
        at(30.0); key(right, right); assertEquals("nowhere yet", 50.0, controls.target!!, .01); assertEquals("pause(false)", told)
        rest(700); assertEquals("go(50.0)", told); assertNull(controls.target)
        key(left); assertEquals(40.0, controls.target!!, .01); key(back); assertNull("thought better of it", controls.target); rest(700); assertEquals("go(50.0)", told); assertFalse(a.isFinishing)
        repeat(40) { key(right) }; key(ok); assertEquals("the end is left to come by itself", "go(135.0)", told)
        key(back); assertFalse(controls.up); assertFalse(a.isFinishing); key(back); assertTrue(a.isFinishing)
    }

    @Test fun `YouTube's own player is seen soon enough, whatever it has to show first`() {
        says("ready"); rest(3_000); assertTrue(curtain.up); rest(1_500); assertFalse(curtain.up); rest(60_000); assertFalse(a.isFinishing); assertEquals("", curtain.line)
    }

    @Test fun `when it won't play it says why, and goes back`() {
        val had = web!!; begun(); key(ok); says("none", 150)
        assertEquals(TrailerActivity.KEPT, curtain.line); assertTrue(curtain.up); assertFalse(curtain.busy); assertFalse(controls.up); assertTrue("and lets go of the page", shadowOf(had).wasDestroyCalled()); assertNull(find(WebView::class.java)); shot("trailer-kept")
        rest(3_000); assertFalse(a.isFinishing); rest(6_000); assertTrue(a.isFinishing)
        assertNull("it's never sent to YouTube's app", shadowOf(a).nextStartedActivity)
    }

    @Test fun `YouTube not answering`() {
        rest(15_000); assertEquals("", curtain.line); rest(6_000); assertEquals(TrailerActivity.QUIET, curtain.line)
        page.said("playing", 0); rest(); assertTrue("what's left of the page has no more to say", curtain.up)
        key(ok); assertTrue(a.isFinishing)
    }

    @Test fun `nothing is left running, and home later on could be anybody`() {
        Hub.askWho = false; val had = web!!; begun(); c.pause().stop()
        assertTrue(a.isFinishing); assertTrue(shadowOf(had).wasDestroyCalled())
        repeat(PATIENCE) { if (!Hub.askWho) { rest(20); Thread.sleep(10) } }; assertTrue(Hub.askWho)
    }

    @Test fun `another one while this is still about`() {
        val had = web!!; begun(); c.newIntent(TrailerActivity.of(a, listOf("next-9"), "Teaser", "", emptyList())); rest()
        assertTrue(shadowOf(had).wasDestroyCalled()); val new = shadowOf(find(WebView::class.java)!!).getJavascriptInterface("harbour") as TrailerActivity.Page
        assertEquals("next-9", new.names()); assertTrue(curtain.up); assertEquals("Teaser", curtain.title)
        page.said("over", 0); rest(); assertFalse("the last one's page has no say in it", a.isFinishing)
    }
}
