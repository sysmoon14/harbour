package dev.sysmoon.harbour

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioManager
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Frame
import dev.sysmoon.harbour.core.HomeNav
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.core.Zone
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.music.Deck
import dev.sysmoon.harbour.setup.SetupServer
import dev.sysmoon.harbour.ui.Browse
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Dock
import dev.sysmoon.harbour.ui.Headline
import dev.sysmoon.harbour.ui.Murmur
import dev.sysmoon.harbour.ui.MusicCard
import dev.sysmoon.harbour.ui.NowPage
import dev.sysmoon.harbour.ui.Question
import dev.sysmoon.harbour.ui.Rest
import dev.sysmoon.harbour.ui.Speakers
import dev.sysmoon.harbour.ui.Toast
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/** Music, from the remote. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class MusicScreensTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var ma: PretendMusic
    private lateinit var web: StandIn
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()
    private val music get() = Hub.music
    /** Silo says nothing about what it has until this is let go, and with [lost] it can't then either. */
    private var shut = java.util.concurrent.CountDownLatch(0)
    @Volatile private var lost = false

    private fun paint(n: Int, w: Int = 300, h: Int = 300): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val hue = n * 67f
        Canvas(b).apply {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.HSVToColor(floatArrayOf(hue % 360, .55f, .75f)), Color.HSVToColor(floatArrayOf((hue + 50) % 360, .75f, .28f)), Shader.TileMode.CLAMP) })
            drawCircle(w * .6f, h * .42f, h * .24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((hue + 180) % 360, .35f, .92f)) })
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Before fun open() {
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(File(Hub.app.cacheDir, "warm.png").apply { writeBytes(paint(1, 2, 2)) })).recycle()
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        val art = (0..12).map { paint(it) }
        ma = PretendMusic { art[it] }
        web = StandIn { x ->
            when (x.path.removePrefix("/api/v2")) {
                "/profiles" -> Answer(200, """{"items":[{"id":"ben","name":"Ben"},{"id":"ana","name":"Ana"},{"id":"kid","name":"Kit","is_child":true}]}""")
                "/home/sections" -> Answer(200, """{"sections":[]}""")
                "/catalog" -> if (shut.await(20, java.util.concurrent.TimeUnit.SECONDS) && lost) Answer(500) else Answer(200, """{"items":[{"content_id":"low","type":"movie","title":"Low Tide at Dawn","year":2019},{"content_id":"turn","type":"movie","title":"The Tide Turns","year":2021}]}""")
                else -> Answer(404)
            }
        }
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", web.url).putString("silo.refresh", "r").putString("silo.access", "a").putString("silo.profile", "ben").putString("music.key", PretendMusic.KEY).commit()
        reset()
        Hub.silo.loadProfiles()
        until("profiles") { Hub.silo.profiles.size == 3 }
        Hub.askWho = false
        for (who in listOf("ben", "ana")) Thread { music.join(ma.url, who, who, "right", "") }.apply { start(); join(5_000) }
        music.wake()
        until("music") { music.up && music.me == "tv" && Hub.cards(Hub.MUSIC).isNotEmpty() }
    }

    private fun reset() {
        fun set(on: Any, vararg to: Pair<String, Any?>) = to.forEach { (name, v) -> on.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(on, v) }
        set(Hub.silo, "profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)
    }

    @After fun close() {
        if (::c.isInitialized) c.pause().stop().destroy()
        Hub.prefs.edit().clear().commit()
        music.restart(); music.sleep(); looper.idleFor(Duration.ofSeconds(2))
        web.close(); ma.close()
        reset()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE / 3) { looper.idleFor(Duration.ofMillis(20)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. ${music.here()} ${ma.asked}\n" + ShadowLog.getLogsForTag("Harbour").joinToString("\n") { it.msg })
    }
    private fun wait(ms: Int) = repeat(ms / 20) { looper.idleFor(Duration.ofMillis(20)); Thread.sleep(20) }
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK; private val play = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE

    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private inline fun <reified T : View> the() = find(T::class.java)
    private fun <T> of(v: Any, field: String): T { @Suppress("UNCHECKED_CAST") return v.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(v) as T }

    /** It takes a slow TV a moment to make one, just as Harbour starts, and most have no use for it. */
    @Test fun `there's no key made for music on a TV without any`() {
        Hub.prefs.edit().remove("music.key").remove("music.url").remove("music.voices").commit()
        val fresh = dev.sysmoon.harbour.link.MusicLink(Hub.app)
        fresh.refresh(); looper.idleFor(Duration.ofSeconds(2))
        assertFalse(fresh.set); assertNull(fresh.here()); assertNull(fresh.house()); assertNull(fresh.me)
        assertFalse(Hub.prefs.contains("music.key"))
    }

    /** On the Music tab, on its first card. */
    private fun home() {
        c = Robolectric.buildActivity(HomeActivity::class.java).setup(); looper.idleFor(Duration.ofSeconds(1))
        if (of<HomeNav>(a, "nav").focus.zone == Zone.RAIL) key(up)
        repeat(6) { if (of<HomeNav>(a, "nav").tab != Hub.MUSIC) key(right) }
        key(down)
    }
    private fun begun() = until("playing") { music.here()?.let { it.on && !it.starting } == true }

    private fun shot(name: String) {
        val view = a.window.decorView
        System.getenv("HARBOUR_SCENE")?.let { f -> val b = BitmapFactory.decodeFile(f); the<Backdrop>().show(b, Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK)) }
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(4) { view.draw(Canvas(b)); Thread.sleep(60); looper.idleFor(Duration.ofMillis(200)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `OK plays it, and its card says so before anything has answered`() {
        ma.slow = 300
        home()
        assertEquals(listOf("", "Playlists", "Albums"), Hub.shelves[Hub.MUSIC].map { it.title })
        shot("music-tab")
        key(ok)
        val card = the<MusicCard>()
        assertTrue(card.up); assertEquals("Starting\u2026", music.here()!!.line); assertEquals("Liked Songs", music.here()!!.song.title)
        shot("music-starting")
        begun(); until("name") { music.here()!!.song.title == "Paper Lanterns" }
        assertEquals("The Low Tide", music.here()!!.line); assertEquals("Ben", music.here()!!.who?.name); assertEquals("Snug TV", music.here()!!.where)
        shot("music-card")
        // The same one again is the way to it.
        key(ok); assertTrue(the<NowPage>().open); assertEquals("Ben's music \u00b7 Liked Songs", music.here()!!.whose)
        shot("music-now")
        key(back); assertFalse(the<NowPage>().open); assertTrue(music.here()!!.on)
        // Up in the corner, and Back stops it there.
        key(up, up, right, right, right, right, right); assertTrue(card.lit); shot("music-corner")
        key(ok); assertTrue(the<NowPage>().open); key(back)
        key(back); assertNull(music.here()); wait(300); assertFalse(card.up)
        until("told") { ma.tv.state == "idle" }
    }

    @Test fun `the song has the screen to itself, and what's next is up from there`() {
        home(); key(ok); begun(); key(ok)
        val page = the<NowPage>()
        until("songs") { of<List<*>>(page, "songs").size > 5 }
        key(right); assertEquals("Slack Water", page.now!!.song.title); until("skipped") { ma.tv.at == 1 }
        key(ok); assertFalse(page.now!!.on); until("paused") { ma.tv.state == "paused" }; shot("music-now-paused")
        key(ok); assertTrue(page.now!!.on); until("on") { ma.tv.state == "playing" }
        key(up); assertTrue(page.listing); shot("music-next-first")
        key(down, down); shot("music-next")
        key(ok); assertEquals("Low Sun", page.now!!.song.title); until("jumped") { ma.tv.at == 3 }
        wait(400); assertEquals("the highlight went with it", 0, of<Int>(page, "at"))
        repeat(12) { key(down) }; shot("music-next-last"); key(left); assertFalse(page.listing); assertTrue(page.open)
        // Home comes back to the menus, and Home again to this.
        c.newIntent(android.content.Intent()); assertFalse(page.open); c.newIntent(android.content.Intent()); assertTrue(page.open)
    }

    @Test fun `speakers come and go, and each has its own volume`() {
        home(); key(ok); begun(); key(ok, down)
        val s = the<Speakers>()
        assertTrue(s.open)
        assertEquals(listOf("Snug TV", "Bedroom Portal", "Hall Tablet", "Kitchen TV", "Living Room Speaker"), music.choices("tv").map { it.speaker.name })
        key(down, down, ok); assertTrue("ticked at once", music.choices("tv").first { it.speaker.id == "hall" }.on)
        until("joined") { ma.hall.leader == "tv" }
        repeat(3) { key(right) }; until("louder") { ma.hall.volume == 55 }
        shot("music-speakers")
        assertEquals("Snug TV and Hall Tablet", music.here()!!.where)
        // The TV itself can stop, and the music goes on where it was going.
        key(up, up, ok); until("gone") { ma.tv.with.isEmpty() && ma.hall.state == "playing" }
        until("said") { music.here() == null }
        assertEquals("hall", music.house()!!.lead)
        // This page was about this TV.
        wait(300); assertFalse(the<NowPage>().open)
    }

    @Test fun `one Spotify in two rooms is a question`() {
        ma.put(ma.kitchen, ma.liked, "ben"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        home(); key(right, ok)
        val q = the<Question>()
        assertTrue(q.open); shot("music-ask"); assertNull(music.here())
        key(back); assertFalse(q.open); assertNull(music.here()); assertEquals("playing", ma.kitchen.state)
        key(ok, ok); assertTrue(music.here()!!.starting); until("here instead") { ma.tv.state == "playing" && ma.kitchen.state == "idle" }
        music.stop(); until("stopped") { ma.tv.state == "idle" }
        ma.put(ma.kitchen, ma.liked, "ben"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        key(ok, down, ok); until("both") { ma.kitchen.with == listOf("kitchen", "tv") && ma.kitchen.songs[0].getJSONObject("origin").getJSONObject("container").getString("name") == "Summer BBQ" }
        until("card") { music.here()?.let { !it.starting && it.rooms.size == 2 } == true }; assertEquals("Kitchen TV and Snug TV", music.here()!!.where)
        // Somebody else's is no business of theirs.
        music.stop(); until("left") { music.house()?.rooms == listOf("kitchen") }; music.stop(music.house()); until("quiet") { ma.kitchen.state == "idle" }
        ma.put(ma.kitchen, ma.liked, "ana"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        key(ok); assertFalse(q.open); until("both of them") { ma.tv.state == "playing" && ma.kitchen.state == "playing" }
    }

    @Test fun `something else with the sound pauses it, and Play brings it back`() {
        home(); key(ok); begun(); wait(200)
        ma.asked.clear()
        music.make("Sintel"); music.giveWay("Sintel")
        assertEquals("Paused for Sintel", music.here()!!.line); shot("music-aside")
        until("paused") { ma.tv.state == "paused" }; wait(1_500); assertFalse(music.here()!!.on)
        assertTrue(ma.asked.toString(), ma.asked.none { "cmd/play " in it })
        key(play); assertTrue(music.here()!!.on); until("on again") { ma.tv.state == "playing" }
        key(KeyEvent.KEYCODE_MEDIA_NEXT); until("next") { ma.tv.at == 1 }
        key(KeyEvent.KEYCODE_MEDIA_STOP); until("stopped") { ma.tv.state == "idle" }
        // Over a film it's a line at the foot of the picture.
        val m = Murmur(a, lone = true); m.say("Your music is paused here. The kitchen carries on")
        val b = Bitmap.createBitmap(1920, 160, Bitmap.Config.ARGB_8888); m.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY)); m.layout(0, 0, 1920, 160); m.draw(Canvas(b))
        File("build/screens/music-murmur.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `holding Home has a line for music anywhere`() {
        ma.put(ma.kitchen, ma.slowWeather, "ana"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        home(); key(down, down, down)
        val dock = the<Dock>()
        assertTrue(dock.up); shot("music-dock")
        key(ok); until("paused") { ma.kitchen.state == "paused" }; key(ok); until("on") { ma.kitchen.state == "playing" }
        key(right, ok); until("next") { ma.kitchen.at == 1 }
        key(right, ok); assertTrue(the<Speakers>().open); shot("music-dock-speakers"); key(back); assertFalse(the<Speakers>().open); assertTrue(dock.up)
    }

    @Test fun `nobody answering, it waits and says so`() {
        home()
        ma.close(); until("down") { !music.up }
        key(ok); wait(1_800)
        val card = the<MusicCard>(); assertTrue(card.up); shot("music-waiting")
        assertEquals("Waiting to play", Hub.cards(Hub.MUSIC)[0].hint)
        key(back); assertNull(music.waiting); wait(100); assertFalse(card.up)
    }

    @Test fun `each person has their own, and a child has none`() {
        home(); key(ok); begun()
        assertEquals("Ben's Spotify", Hub.cards(Hub.MUSIC)[0].source)
        Hub.silo.choose("ana"); until("hers") { Hub.cards(Hub.MUSIC).firstOrNull()?.source == "Ana's Spotify" }
        assertEquals("Ben", music.here()!!.who?.name); assertTrue(music.here()!!.on)
        Hub.silo.choose("kid"); wait(100); assertTrue(Hub.MUSIC in Hub.gone)
        assertTrue("it's still theirs to pause", music.house()!!.on)
        ma.put(ma.kitchen, ma.slowWeather, "ana"); music.stop(); until("quiet here") { music.here() == null }; wait(300)
        assertNull("but the other rooms aren't", music.house())
        Hub.silo.choose("ana"); until("they are hers") { music.house()?.lead == "kitchen" }
    }

    @Test fun `a line that drops before the answer doesn't have the same thing done twice`() {
        home(); key(ok); begun(); wait(200)
        ma.asked.clear(); ma.slow = 600
        key(KeyEvent.KEYCODE_MEDIA_NEXT); until("heard") { ma.asked.any { "cmd/next" in it } }
        ma.drop(); until("down") { !music.up }; ma.slow = 0; until("back") { music.up }; wait(500)
        assertEquals(ma.asked.toString(), 1, ma.asked.count { "cmd/next" in it }); assertEquals(1, ma.tv.at)
    }

    @Test fun `music that stops as soon as it has started never has Android stop Harbour`() {
        val app = RuntimeEnvironment.getApplication(); val on = shadowOf(app)
        val deck = Deck(app, music)
        while (on.nextStartedService != null) Unit
        while (on.nextStoppedService != null) Unit
        deck.show(null, true); assertEquals(Deck.Playing::class.java.name, on.nextStartedService.component!!.className)
        deck.show(null, false); assertNull("it hasn't said it's there yet, so it can't be told to go", on.nextStoppedService)
        val s = Robolectric.buildService(Deck.Playing::class.java).create().startCommand(0, 1)
        assertTrue("so it goes by itself", shadowOf(s.get()).isStoppedBySelf); assertTrue(shadowOf(s.get()).lastForegroundNotification != null); s.destroy()
        // And in the ordinary way.
        deck.show(null, true); val t = Robolectric.buildService(Deck.Playing::class.java).create().startCommand(0, 2)
        assertFalse(shadowOf(t.get()).isStoppedBySelf)
        deck.show(null, false); assertEquals(Deck.Playing::class.java.name, on.nextStoppedService.component!!.className); t.destroy()
    }

    @Test fun `search has music above the films, and a room can be said`() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(PackageManager.FEATURE_MICROPHONE, true)
        home(); key(KeyEvent.KEYCODE_SEARCH); "low".forEach { key(KeyEvent.KEYCODE_A + (it - 'a')) }
        val b = the<Browse>()
        until("both") { b.cards.any { it.kind == CardKind.TITLE } && b.cards.any { it.title == "The Low Tide" } }
        assertEquals(CardKind.MUSIC, b.cards[0].kind); wait(500)
        repeat(6) { key(right) }; assertFalse(b.typing); key(right, right); shot("music-search")
        assertEquals(b.cards[2], b.picked); key(down); assertEquals("under it", CardKind.TITLE, b.picked!!.kind); key(up)
        val picked = b.picked!!; assertEquals(CardKind.MUSIC, picked.kind)
        key(ok); assertTrue(the<NowPage>().open); assertEquals(picked.title, music.here()!!.song.title); begun(); key(back, back, back)
        assertFalse(b.open)
        val r = music.order("play Slow Weather in the hall")!!; assertEquals("hall", r.where)
        var got: String? = null; music.fetch(r) { t, room -> got = "${t.title} $room" }; until("found") { got != null }; assertEquals("Slow Weather hall", got)
        assertNull(music.order("slow weather"))
    }

    @Test fun `their own music is there before Silo has answered, and still is if it doesn't`() {
        shut = java.util.concurrent.CountDownLatch(1); lost = true
        try {
            home(); key(KeyEvent.KEYCODE_SEARCH); "low".forEach { key(KeyEvent.KEYCODE_A + (it - 'a')) }; wait(300)
            val b = the<Browse>()
            until("theirs") { b.cards.any { it.kind == CardKind.MUSIC } }
            assertEquals("Searching\u2026", of<String>(b, "note")); assertTrue(b.cards.none { it.kind == CardKind.TITLE }); shot("music-search-early")
            // On one of them already as Silo gives up: it stays where they are.
            repeat(8) { key(right) }; assertFalse(b.typing); val on = b.picked!!; assertEquals(CardKind.MUSIC, on.kind)
            shut.countDown(); until("Silo has given up") { of<String>(b, "note").endsWith("Silo isn't answering") }
            assertTrue(of<String>(b, "note"), "result" in of<String>(b, "note")); assertEquals(on.id, b.picked!!.id); shot("music-search-alone")
        } finally { shut.countDown() }
    }

    @Test fun `the menu and search buttons work from a song's page`() {
        home(); key(ok); begun(); key(ok); val page = the<NowPage>(); val menu = the<Chooser>(); assertTrue(page.open)
        key(KeyEvent.KEYCODE_MENU); assertTrue(menu.open); assertEquals("settings", menu.kind); shot("music-now-settings")
        key(back); assertFalse(menu.open); assertTrue("it's still there after", page.open)
        // With the speakers up they're what's being asked about.
        key(down); if (!the<Speakers>().open) key(down); assertTrue(the<Speakers>().open); key(KeyEvent.KEYCODE_MENU); assertFalse(menu.open); key(KeyEvent.KEYCODE_SEARCH); assertTrue(page.open); key(back)
        key(KeyEvent.KEYCODE_SEARCH); assertFalse(page.open); assertTrue(the<Browse>().open); assertTrue("and it plays on", music.here()!!.on)
        key(back); assertFalse(the<Browse>().open); assertTrue(the<MusicCard>().up)
    }

    @Test fun `left alone, the pictures have the song by them`() {
        home(); key(ok); begun()
        Hub.onRest!!(); wait(1_600)
        val rest = the<Rest>()
        assertEquals("Paper Lanterns", rest.tune!!.song.title); shot("music-rest")
        key(KeyEvent.KEYCODE_MEDIA_NEXT); until("next") { ma.tv.at == 1 }; assertEquals("still there", View.VISIBLE, rest.visibility); assertEquals("Slack Water", rest.tune!!.song.title)
        // An upright photo of theirs has one side to itself, and all of this has the other.
        for (left in listOf(true, false)) {
            val f = Frame(690f, 920f, left)
            rest.show(Scene("x", SceneKind.OWN, "", "", "2024-08-14"), f, right = left); wait(300)
            val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888); Canvas(b).let { c -> c.scale(1920f / rest.width, 1920f / rest.width); rest.draw(c) }
            var on = 0; for (y in f.y.toInt() until (f.y + f.height).toInt() step 3) for (x in f.x.toInt() until (f.x + f.width).toInt() step 3) if (Color.red(b.getPixel(x, y)) > 60) on++
            assertEquals("nothing's written on it", 0, on)
            val whole = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888); Canvas(whole).run { drawColor(0xFF1B2A38.toInt()); drawRoundRect(f.x, f.y, f.x + f.width, f.y + f.height, 26f, 26f, Paint().apply { color = 0xFF7A8C5A.toInt() }); drawBitmap(b, 0f, 0f, null) }
            File("build/screens/music-rest-${if (left) "left" else "right"}.png").outputStream().use { whole.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
        key(play); assertNull(rest.tune); assertTrue(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0)
    }

    @Test fun `holding OK has the rest of what can be done, and settings have the speakers`() {
        home(); key(ok); begun(); key(right); key(ok, holdMs = 700)
        val list = the<Chooser>()
        assertTrue(list.open); assertEquals(4, list.count); shot("music-hold")
        key(down, down, ok); until("next") { ma.tv.songs[1].getString("name") == "Small Hours" }
        until("said") { of<String>(the<Toast>(), "text").contains("Summer BBQ is next") }
        key(KeyEvent.KEYCODE_MENU); assertTrue(list.open)
        until("line") { repeat(12) { if (list.picked?.id != "music") key(down) }; list.picked?.id == "music" }; assertEquals("On", list.picked!!.note)
        key(ok); assertEquals("music", list.kind); shot("music-settings"); key(right); assertEquals(20, music.delay); key(left, left); assertEquals(600, music.delay); music.delay = 0
        key(down, ok); assertEquals(4, list.count); key(ok); assertEquals(setOf("bedroom"), music.hidden); key(back); assertEquals("music", list.kind); key(back); assertEquals("settings", list.kind)
        assertFalse(music.choices("tv").any { it.speaker.id == "bedroom" })
    }

    @Test fun `it's all set up from a phone, and nothing secret comes back`() {
        val setup = SetupServer(Hub.app).also { it.start() }
        fun page(path: String, vararg o: Pair<String, Any>): Pair<Int, String> {
            var got: Pair<Int, String>? = null
            Thread {
                got = runCatching {
                    val c = java.net.URL("http://127.0.0.1:${SetupServer.PORT}$path").openConnection() as java.net.HttpURLConnection
                    c.setRequestProperty("X-Key", setup.key); if (o.isNotEmpty()) { c.doOutput = true; c.outputStream.use { it.write(org.json.JSONObject(mapOf(*o)).toString().toByteArray()) } }
                    c.responseCode to (if (c.responseCode < 400) c.inputStream else c.errorStream).use { it.readBytes().decodeToString() }
                }.getOrDefault(0 to "")
            }.start()
            until(path) { got != null }; return got!!
        }
        until("page") { page("/api/state").first == 200 }
        try {
            fun people() = org.json.JSONObject(page("/api/state").second).getJSONObject("music").getJSONArray("people").let { l -> List(l.length()) { l.getJSONObject(it) }.map { it.getString("name") + (if (it.isNull("as")) "" else " as " + it.getString("as")) } }
            assertEquals("never a child", listOf("Ben as ben", "Ana as ana"), people())
            page("/api/music/leave", "who" to "ana"); page("/api/music/leave", "who" to "ben"); assertEquals(listOf("Ben", "Ana"), people()); assertFalse(music.set)
            until("no music") { Hub.MUSIC in Hub.gone }
            // Where Home Assistant is, it looks there.
            Hub.prefs.edit().remove("music.url").putString("ha.url", "http://127.0.0.1:8123").commit(); music.restart(); dev.sysmoon.harbour.link.MusicLink.PORT = java.net.URL(ma.url).port
            assertEquals("""{"url":"${ma.url}"}""", page("/api/music/look").second.replace("\\/", "/"))
            val at = ma.url.removePrefix("http://")
            assertEquals(400 to "Music Assistant doesn't know that name and password", page("/api/music", "url" to at, "who" to "ana", "name" to "ana", "password" to "wrong").let { it.first to org.json.JSONObject(it.second).getString("error") })
            assertTrue("isn't answering" in page("/api/music", "url" to "127.0.0.1:1", "who" to "ana", "name" to "ana", "password" to "right").second)
            assertEquals(400, page("/api/music", "url" to at, "who" to "kid", "name" to "kid", "password" to "right").first)
            assertFalse(music.set)
            val said = page("/api/music", "url" to " 127.0.0.1/ ", "who" to "ana", "name" to "ana", "password" to "right"); assertEquals(said.second, 200, said.first)
            assertEquals(200, page("/api/music", "url" to at, "who" to "ben", "token" to "t-benny").first)
            assertEquals(listOf("Ben as benny", "Ana as ana"), people())
            assertFalse("t-" in page("/api/state").second.substringAfter("\"music\"").substringBefore("\"scryer\"")); assertFalse("right" in Hub.prefs.all["music.voices"].toString())
            until("their music") { music.up && Hub.MUSIC !in Hub.gone }
        } finally { setup.stop(); dev.sysmoon.harbour.link.MusicLink.PORT = 8095 }
    }

    @Test fun `with nothing of theirs yet it says where it comes from`() {
        ma.empty = true
        assertEquals("tune:spotify://playlist/1", Hub.cards(Hub.MUSIC)[0].id)
        Hub.lay(Hub.MUSIC, emptyList(), save = null)
        home(); shot("music-empty")
        assertTrue(the<Headline>().isShown)
        assertEquals(Card("none", CardKind.LINK, "", "").kind, CardKind.LINK)
    }
}
