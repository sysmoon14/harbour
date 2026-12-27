package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.bg.Clip
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.link.FerryLink
import dev.sysmoon.harbour.link.Updates
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Headline
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.CopyOnWriteArrayList

/** Channels playing behind their cards: when they start, that there's only ever one, and that they're gone before anything else opens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class LiveBehindTest {
    /** A player that does as the test says. */
    private class Pretend(holder: SurfaceHolder, val stream: Stream, private val first: () -> Unit, private val end: (Snag) -> Unit) : Clip(holder) {
        val gone get() = over
        /** How long it takes to let go of the decoder. */
        var slow = 0L
        override fun begin() = Unit
        override fun end() = Thread.sleep(slow)
        fun picture() { showing = true; first() }
        fun trouble(why: Snag) { showing = false; end(why) }
    }

    private val looper = shadowOf(Looper.getMainLooper())
    private val played = ArrayList<Pretend>()
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var ferry: StandIn
    /** Not just what to play, but everything. */
    @Volatile private var frozen: java.util.concurrent.CountDownLatch? = null
    @Volatile private var answer: (Asked) -> Answer = { r -> Answer(200, """{"id":"${r.path.split('/')[3]}-1","url":"http://tv/${r.path.split('/')[3]}.ts","agent":"Ferry/0.1"}""") }
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()

    private fun channel(id: String, name: String, now: String = "") = Card("ferry:$id", CardKind.CHANNEL, name, "Ferry", if (now.isEmpty()) "" else "$now \u00b7 until 21:00", "OK tunes in. Hold OK for what's on later.", big = name, now = now, target = "ferry://channel/$id")
    private val channels = listOf(channel("bbc1", "BBC One", "The Repair Shop"), channel("itv1", "ITV1"), channel("c4", "Channel 4")) + FerryCards.links

    @Before fun start() {
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        ferry = StandIn { r -> frozen?.await(); asked += "${r.method} ${r.path.removePrefix("/api")}${if (r.query.isEmpty()) "" else "?${r.query}"}${r.body}"; if (r.path.endsWith("/stream")) answer(r) else Answer(200, "{}") }
        FerryLink.BASE = ferry.url
        Updates.BASE = "http://127.0.0.1:9"
        Backdrop.make = { _, holder, stream, _, first, end -> Pretend(holder, stream, first, end).also { played += it } }
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("ferry.token", "t").commit()
        Live.on = true
        Live.starts.clear()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
    }

    @After fun stop() {
        if (::c.isInitialized) c.pause().stop().destroy()
        ferry.close()
        FerryLink.BASE = "http://127.0.0.1:8765"
        Backdrop.make = ::LivePlayer
        Live.on = false
        Hub.prefs.edit().clear().commit()
    }

    /** At the first channel, just arrived. */
    private fun home() {
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        looper.idleFor(Duration.ofSeconds(1))
        Hub.lay(Hub.LIVE, listOf(Row("only", "", channels)), save = null)
        looper.idleFor(Duration.ofSeconds(1))
        key(above, above, down, right, down)
    }
    private fun pass(ms: Long) = looper.idleFor(Duration.ofMillis(ms))
    /** The clock only moves in here while something real is being waited for, so what comes too soon would be seen. */
    private fun until(what: String, step: Long = 0, ok: () -> Boolean) {
        repeat(PATIENCE) { if (step > 0) pass(step) else looper.idle(); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what. Asked: $asked. Played: ${played.map { it.stream.id }}\n" + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n") { it.msg })
    }
    /** Whatever Ferry has been asked, it has answered, and that has been taken in: both of the threads that ask are free. */
    private fun answered() {
        val free = java.util.concurrent.CountDownLatch(2)
        repeat(2) { Hub.tuner.execute { free.countDown(); free.await() } }
        assertTrue(free.await(10, java.util.concurrent.TimeUnit.SECONDS))
        looper.idle()
    }
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val above = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK; private val menu = KeyEvent.KEYCODE_MENU

    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private val note get() = find(Headline::class.java).silent
    private val streams get() = asked.filter { "/stream?" in it }
    private val playing get() = played.filterNot { it.gone }
    /** Stopped on the first channel until its picture is up. */
    private fun watching() { home(); until("the first channel starts", 100) { played.size == 1 }; played[0].picture() }

    @Test fun `stopping on a channel plays it, and moving on lets go of it at once`() {
        home()
        assertTrue("nothing before anyone has stopped", asked.none { "/stream" in it })
        pass(300)
        until("Ferry is asked ahead of time") { streams.size == 1 }
        assertEquals("GET /channels/bbc1/stream?max=1080", streams[0])
        answered()
        assertTrue("the account's stream waits for a real stop", played.isEmpty())
        pass(300)
        until("it plays") { played.size == 1 }
        assertEquals(Stream("bbc1-1", "http://tv/bbc1.ts", "Ferry/0.1"), played[0].stream)
        assertFalse("nothing is said until there's a picture", note)
        played[0].picture()
        assertTrue(note)
        assertEquals(1, Live.starts.total)
        // One press, before anything else has run.
        key(right)
        assertTrue(played[0].gone)
        assertFalse(note)
        until("the next one plays", 100) { played.size == 2 }
        assertEquals("itv1-1", played[1].stream.id)
        assertEquals(1, playing.size)
    }

    @Test fun `going straight past channels never opens a stream`() {
        home()
        repeat(6) { key(right); pass(200); key(left); pass(200) }
        answered()
        assertTrue(played.isEmpty())
        assertTrue(asked.none { "/stream" in it })
    }

    @Test fun `it is let go before Ferry opens, and joined again on the way back`() {
        watching()
        key(ok)
        assertTrue(played[0].gone)
        assertEquals("ferry://channel/bbc1", shadowOf(a).nextStartedActivity.dataString)
        c.pause()
        pass(5_000)
        assertEquals("nothing plays behind another app", 1, played.size)
        // Ferry takes a moment to let go of its own.
        var busy = 2
        val usual = answer
        answer = { if (busy-- > 0) Answer(200, """{"why":"playing"}""") else usual(it) }
        c.resume()
        until("it comes back", 100) { played.size == 2 }
        assertEquals("bbc1-1", played[1].stream.id)
    }

    @Test fun `one that won't play has another stream tried, and then what was there stays`() {
        answer = { r -> Answer(200, if ("skip" in r.query) """{"id":"bbc1-2","url":"http://tv/2.ts","agent":"x"}""" else """{"id":"bbc1-1","url":"http://tv/1.ts","agent":"x"}""") }
        home()
        until("it starts", 100) { played.size == 1 }
        played[0].trouble(Snag.GONE)
        until("the other starts", 100) { played.size == 2 }
        assertEquals("GET /channels/bbc1/stream?max=1080&skip=bbc1-1", streams.last())
        until("Ferry hears about the first") { asked.any { it == """POST /channels/bbc1/stream/failed{"stream":"bbc1-1"}""" } }
        assertEquals(1, playing.size)
        played[1].trouble(Snag.LATE)
        pass(20_000)
        assertEquals("it's left alone after that", 2, played.size)
        assertFalse(note)
        assertEquals("BBC One: no picture came", Live.note)
        // The others are still worth trying.
        key(right)
        until("the next channel plays", 100) { played.size == 3 }
    }

    @Test fun `a full account is left alone`() {
        answer = { Answer(200, """{"why":"full"}""") }
        home()
        until("asked twice", 200) { streams.size == 2 }
        answered()
        pass(5_000); key(right); pass(5_000); answered()
        assertEquals("not once for every channel", 2, streams.size)
        assertTrue(played.isEmpty())
    }

    @Test fun `an older Ferry is asked once, and settings say so`() {
        answer = { Answer(404) }
        home()
        until("asked", 100) { streams.size == 1 }
        until("known", 0) { Live.old }
        pass(3_000); key(right); pass(3_000)
        assertEquals(1, streams.size)
        key(menu); pass(500)
        assertEquals("Ferry needs updating", find(Chooser::class.java).let { l -> repeat(8) { if (l.picked?.id != "live") key(down) }; l.picked!!.note })
    }

    @Test fun `it is off until asked for, and off means nothing is asked`() {
        Live.on = false
        home()
        pass(3_000); answered()
        assertTrue(asked.none { "/stream" in it })
        // From settings it starts straight away.
        key(menu); pass(500)
        val list = find(Chooser::class.java)
        repeat(8) { if (list.picked?.id != "live") key(down) }
        assertEquals("Off", list.picked!!.note)
        key(ok)
        assertEquals("On", list.picked!!.note)
        pass(2_000); answered()
        assertTrue("not while the settings are over it", played.isEmpty())
        key(back)
        until("it plays", 100) { played.size == 1 }
        played[0].picture()
        key(menu); pass(500); repeat(8) { if (list.picked?.id != "live") key(down) }; key(ok)
        assertTrue(played[0].gone)
        assertFalse(note)
    }

    @Test fun `it stays while the menus dim, and goes for the screensaver`() {
        watching()
        pass(15_000)
        assertFalse(played[0].gone)
        Hub.onRest!!()
        assertTrue(played[0].gone)
        assertFalse(note)
        pass(60_000)
        assertEquals(1, played.size)
    }

    @Test fun `left alone with no screensaver it gives the stream back, until someone comes`() {
        Hub.prefs.edit().putInt("idle.away", 0).commit()
        watching()
        pass(170_000); assertFalse(played[0].gone)
        pass(20_000); assertTrue(played[0].gone)
        // The cards change by themselves every minute, and that isn't somebody.
        Hub.lay(Hub.LIVE, listOf(Row("only", "", channels.map { it.copy(progress = .5f) })), save = null)
        pass(10_000); answered()
        assertEquals(1, played.size)
        key(above)
        until("back it comes", 100) { played.size == 2 }
    }

    @Test fun `new facts about the same channel don't interrupt it`() {
        watching()
        pass(5_000)
        Hub.lay(Hub.LIVE, listOf(Row("only", "", channels.map { it.copy(progress = .5f, meta = "Something else \u00b7 until 22:00", now = "Something else") })), save = null)
        pass(3_000)
        key(above); pass(3_000)
        assertFalse(played[0].gone)
        assertEquals(1, played.size)
    }

    @Test fun `a drop is joined again`() {
        watching()
        played[0].trouble(Snag.DROPPED)
        assertFalse(note)
        assertTrue(playing.isEmpty())
        until("it's joined again", 100) { played.size == 2 }
        played[1].picture()
        assertTrue(note)
        pass(5_000)
        assertFalse("nothing left over from the first stops the second", played[1].gone)
    }

    @Test fun `a press never waits for a channel, however slow it or Ferry is`() {
        watching()
        played[0].slow = 1_500
        answer = { Thread.sleep(1_500); Answer(503) }
        // The first of each is the test's own warming up.
        key(above, down)
        val spent = listOf(right, right, left, right, ok).map { code -> val t = System.nanoTime(); key(code); (System.nanoTime() - t) / 1_000_000 }
        assertTrue(played[0].gone)
        assertTrue("took $spent ms", spent.all { it < 500 })
    }

    @Test fun `lights don't wait for a Ferry that has frozen`() {
        val stuck = java.util.concurrent.CountDownLatch(1)
        answer = { frozen = stuck; stuck.await(); Answer(503) }
        try {
            home()
            until("the first is asked about", 100) { streams.size == 1 }
            key(right)
            for (i in 0..5) { key(if (i % 2 == 0) right else left); pass(1_000); Thread.sleep(20) }
            // Nor for a search of what's on, or what's on later.
            repeat(3) { Hub.ferry.find("news", { true }) {}; Hub.ferry.later(channels[0]) { _, _ -> } }
            Thread.sleep(50)
            // What a light switch is sent on.
            val sent = java.util.concurrent.CountDownLatch(3)
            repeat(3) { Hub.hands.execute { sent.countDown(); sent.await() } }
            assertTrue("all three are free", sent.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val typed = java.util.concurrent.CountDownLatch(1)
            Hub.quick.execute { typed.countDown() }
            assertTrue("and so is searching the library", typed.await(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally { stuck.countDown() }
    }

    @Test fun `the picture that was left holds still until the pressing stops, and its layer longer`() {
        watching()
        pass(1_000)
        val behind = find(Backdrop::class.java)
        val still = behind.getChildAt(1)
        val shut = { still.javaClass.getDeclaredField("open").apply { isAccessible = true }.get(still).let { (it as dev.sysmoon.harbour.ui.Glide).target } }
        assertEquals(1f, shut())
        key(right)
        assertTrue("the stream goes at once", played[0].gone)
        repeat(4) { pass(150); key(if (it % 2 == 0) left else right); assertEquals("nothing else moves meanwhile", 1f, shut()) }
        pass(250)
        assertEquals(0f, shut())
        // Going along the row for a while, the layer isn't taken down under the cards.
        answer = { Answer(200, """{"why":"none"}""") }
        repeat(20) { key(if (it % 2 == 0) right else left); pass(200); assertEquals(View.VISIBLE, behind.getChildAt(0).visibility) }
        until("the layer goes once it's quiet", 200) { behind.getChildAt(0).visibility == View.GONE }
    }

    @Test fun `search has no channel playing unseen behind it`() {
        watching()
        key(KeyEvent.KEYCODE_SEARCH); pass(1_500); shot(null)
        until("it's let go", 100) { played[0].gone }
        pass(3_000)
        assertEquals(1, played.size)
    }

    @Test fun `a child's screen has its own pictures, not channels`() {
        home()
        a.javaClass.getDeclaredField("director").apply { isAccessible = true }.get(a).let { it as dev.sysmoon.harbour.bg.Director }.young = true
        pass(5_000); answered()
        assertTrue(asked.none { "/stream" in it })
        assertTrue(played.isEmpty())
    }

    @Test fun `a landscape clip that is playing isn't stopped by a channel that can't be`() {
        answer = { Answer(200, """{"why":"none"}""") }
        home()
        val behind = find(Backdrop::class.java)
        var ended = 0
        behind.play(File("clip")) { ended++ }
        until("asked", 100) { streams.size == 1 }
        pass(3_000)
        assertTrue(behind.busy)
        key(right); pass(200)
        assertTrue(behind.busy)
    }

    private fun shot(name: String?) {
        val view = a.window.decorView
        pass(1_000)
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(3) { view.draw(Canvas(b)); pass(600) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        if (name == null) return
        File("build/screens").mkdirs()
        File("build/screens/$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the words over a channel's own picture`() {
        watching()
        shot("live-behind")
        key(right); shot("live-tuning")
    }

    @Test fun `what goes wrong is told apart`() {
        fun http(code: Int) = androidx.media3.common.PlaybackException("", androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), androidx.media3.datasource.DataSpec(android.net.Uri.parse("http://tv/1.ts")), ByteArray(0)), androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertEquals(Snag.FULL, LivePlayer.snag(http(458)))
        assertEquals(Snag.GONE, LivePlayer.snag(http(404)))
        assertEquals(Snag.REFUSED, LivePlayer.snag(http(403)))
        assertEquals(Snag.REFUSED, LivePlayer.snag(androidx.media3.common.PlaybackException("", java.net.ProtocolException("Received HTTP_PROXY_AUTH (407) code while not using proxy"), 2000)))
        assertEquals(Snag.LATE, LivePlayer.snag(androidx.media3.common.PlaybackException("", java.net.SocketTimeoutException(), 2002)))
        assertEquals(Snag.BROKEN, LivePlayer.snag(androidx.media3.common.PlaybackException("", null, 4001)))
    }
}
