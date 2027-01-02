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
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Murmur
import dev.sysmoon.harbour.ui.MusicCard
import dev.sysmoon.harbour.ui.NowPage
import dev.sysmoon.harbour.ui.Question
import dev.sysmoon.harbour.ui.RecordPage
import dev.sysmoon.harbour.ui.Rest
import dev.sysmoon.harbour.ui.Skin
import dev.sysmoon.harbour.ui.Speakers
import dev.sysmoon.harbour.ui.Toast
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    /** Somebody on a stage, near enough, at the size of a TV. */
    private fun scene(n: Int): ByteArray {
        val other = n == 1
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 1920f, 1080f, if (other) 0xFF6A3B1E.toInt() else if (n == 0) 0xFF20405E.toInt() else Color.HSVToColor(floatArrayOf(n * 95f % 360, .7f, .45f)), if (other) 0xFF1D0F12.toInt() else 0xFF3A1838.toInt(), Shader.TileMode.CLAMP) })
            for (i in 0 until 5) drawPath(android.graphics.Path().apply { moveTo(260f + i * 350f, 0f); lineTo(60f + i * 380f, 1080f); lineTo(420f + i * 380f, 1080f); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(60, floatArrayOf(190f + i * 28f, .5f, 1f)) })
            for (i in 0 until 4) { val x = 420f + i * 360f; val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF07090F.toInt() }; drawCircle(x, 470f, 62f, p); drawRoundRect(x - 95f, 540f, x + 95f, 1080f, 70f, 70f, p) }
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    @Before fun open() {
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(File(Hub.app.cacheDir, "warm.png").apply { writeBytes(paint(1, 2, 2)) })).recycle()
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        val art = (0..15).map { paint(it) }
        val wide = (0..4).map { b -> lazy { scene(b) } }
        ma = PretendMusic { if (it >= 20) wide[it - 20].value else art[it] }
        File(Hub.app.cacheDir, "behind").deleteRecursively()
        web = StandIn { x ->
            when (x.path.removePrefix("/api/v2")) {
                "/profiles" -> Answer(200, """{"items":[{"id":"ben","name":"Ben"},{"id":"ana","name":"Ana"},{"id":"kid","name":"Kit","is_child":true}]}""")
                "/home/sections" -> Answer(200, """{"sections":[]}""")
                "/catalog" -> if (shut.await(20, java.util.concurrent.TimeUnit.SECONDS) && lost) Answer(500) else Answer(200, """{"items":[{"content_id":"low","type":"movie","title":"Low Tide at Dawn","year":2019},{"content_id":"turn","type":"movie","title":"The Tide Turns","year":2021}]}""")
                else -> Answer(404)
            }
        }
        bare()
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
        Kit.dress(false)
        music.restart(); music.sleep(); looper.idleFor(Duration.ofSeconds(2))
        web.close(); ma.close()
        reset()
        bare()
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

    @Test fun `Play plays it, and its card says so before anything has answered`() {
        ma.slow = 300
        home()
        assertEquals(listOf("", "Playlists", "Albums"), Hub.shelves[Hub.MUSIC].map { it.title })
        shot("music-tab")
        key(play)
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
        home(); key(play); begun(); key(ok)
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
        home(); key(play); begun(); key(ok, down)
        val s = the<Speakers>()
        assertTrue(s.open); assertEquals("Snug TV, on, This TV", s.spoken.substringBefore(", Volume"))
        assertEquals(listOf("Snug TV", "Bedroom Portal", "Hall Tablet", "Kitchen TV", "Living Room Speaker"), music.choices("tv").map { it.speaker.name })
        key(down, down, ok); assertTrue("ticked at once", music.choices("tv").first { it.speaker.id == "hall" }.on)
        until("joined") { ma.hall.leader == "tv" }
        repeat(3) { key(right) }; until("louder") { ma.hall.volume == 55 }; assertTrue(s.spoken, s.spoken.startsWith("Hall Tablet, on, ") && s.spoken.endsWith("Volume 55"))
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
        home(); key(right, play)
        val q = the<Question>()
        assertTrue(q.open); shot("music-ask"); assertNull(music.here())
        key(back); assertFalse(q.open); assertNull(music.here()); assertEquals("playing", ma.kitchen.state)
        key(play, ok); assertTrue(music.here()!!.starting); until("here instead") { ma.tv.state == "playing" && ma.kitchen.state == "idle" }
        music.stop(); until("stopped") { ma.tv.state == "idle" }
        ma.put(ma.kitchen, ma.liked, "ben"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        key(play, down, ok); until("both") { ma.kitchen.with == listOf("kitchen", "tv") && ma.kitchen.songs[0].getJSONObject("origin").getJSONObject("container").getString("name") == "Summer BBQ" }
        until("card") { music.here()?.let { !it.starting && it.rooms.size == 2 } == true }; assertEquals("Kitchen TV and Snug TV", music.here()!!.where)
        // Somebody else's is no business of theirs.
        music.stop(); until("left") { music.house()?.rooms == listOf("kitchen") }; music.stop(music.house()); until("quiet") { ma.kitchen.state == "idle" }
        ma.put(ma.kitchen, ma.liked, "ana"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        key(play); assertFalse(q.open); until("both of them") { ma.tv.state == "playing" && ma.kitchen.state == "playing" }
    }

    @Test fun `something else with the sound pauses it, and Play brings it back`() {
        home(); key(play); begun(); wait(200)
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
        assertTrue(dock.up); shot("music-dock"); assertTrue(dock.spoken, dock.spoken.startsWith("Pause, "))
        key(ok); until("paused") { ma.kitchen.state == "paused" }; key(ok); until("on") { ma.kitchen.state == "playing" }
        key(right, ok); until("next") { ma.kitchen.at == 1 }
        key(right); assertTrue(dock.spoken, dock.spoken.startsWith("Speakers, ")); key(ok); assertTrue(the<Speakers>().open); shot("music-dock-speakers"); key(back); assertFalse(the<Speakers>().open); assertTrue(dock.up)
    }

    @Test fun `nobody answering, it waits and says so`() {
        home()
        ma.close(); until("down") { !music.up }
        key(play); wait(1_800)
        val card = the<MusicCard>(); assertTrue(card.up); shot("music-waiting")
        assertEquals("Waiting to play", Hub.cards(Hub.MUSIC)[0].hint)
        key(back); assertNull(music.waiting); wait(100); assertFalse(card.up)
    }

    @Test fun `each person has their own, and a child has none`() {
        home(); key(play); begun()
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
        home(); key(play); begun(); wait(200)
        ma.asked.clear(); ma.slow = 600
        key(KeyEvent.KEYCODE_MEDIA_NEXT); until("heard") { ma.asked.any { "play_index" in it } }
        ma.drop(); until("down") { !music.up }; ma.slow = 0; until("back") { music.up }; wait(500)
        assertEquals(ma.asked.toString(), 1, ma.asked.count { "play_index" in it }); assertEquals(1, ma.tv.at)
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

    @Test fun `search has music under the films, and a room can be said`() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(PackageManager.FEATURE_MICROPHONE, true)
        home(); key(KeyEvent.KEYCODE_SEARCH); "low".forEach { key(KeyEvent.KEYCODE_A + (it - 'a')) }
        val b = the<Browse>()
        until("both") { b.cards.any { it.kind == CardKind.TITLE } && b.cards.any { it.title == "The Low Tide" } }
        assertEquals(CardKind.TITLE, b.cards[0].kind); wait(500); shot("music-search-typing")
        repeat(6) { key(right) }; assertFalse(b.typing); key(right); assertEquals(b.cards[1], b.picked); key(down); assertEquals("under it", CardKind.MUSIC, b.picked!!.kind); shot("music-search")
        key(up); assertEquals("where it was left", b.cards[1], b.picked); key(down); repeat(4) { if (b.picked!!.title != "Slow Weather") key(down) }
        val picked = b.picked!!; assertEquals(CardKind.MUSIC, picked.kind)
        // It has a page, over the results, and Play is where the highlight is.
        key(ok); val page = the<RecordPage>(); assertTrue(page.open); assertEquals(picked.title, page.tune!!.title); assertFalse(the<NowPage>().open)
        key(ok); assertTrue(the<NowPage>().open); assertEquals(picked.title, music.here()!!.song.title); begun(); key(back); assertTrue(page.open); key(back); assertFalse(page.open); assertTrue(b.open); key(back, back)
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
            repeat(6) { key(right) }; assertFalse(b.typing); val on = b.picked!!; assertEquals(CardKind.MUSIC, on.kind)
            shut.countDown(); until("Silo has given up") { of<String>(b, "note").endsWith("Silo isn't answering") }
            assertTrue(of<String>(b, "note"), "result" in of<String>(b, "note")); assertEquals(on.id, b.picked!!.id); shot("music-search-alone")
        } finally { shut.countDown() }
    }

    /** Every search, without what was only asked of their library: its words, and whether it was for playlists. */
    private fun sought() = ma.asked.filter { it.startsWith("music/search ") }.map { org.json.JSONObject(it.removePrefix("music/search ")) }.filter { !it.has("providers") }.map { it.getString("search_query") to ("playlist" in it.getString("media_types")) }
    private fun Browse.groups() = of<List<Pair<String, List<Card>>>>(this, "groups")
    private fun Browse.group(name: String) = groups().firstOrNull { it.first == name }?.second?.map { it.title }
    private fun Browse.note() = of<String>(this, "note")
    /** How far down the screen the highlighted card is. */
    private fun Browse.spot(): Float = perch
    /** All the music that isn't playlists, by the rows it's in. */
    private fun Browse.tunes() = listOf("Songs", "Artists", "Albums").flatMap { group(it).orEmpty() }
    private fun seek(words: String): Browse { key(KeyEvent.KEYCODE_SEARCH); words.forEach { key(if (it == ' ') KeyEvent.KEYCODE_SPACE else KeyEvent.KEYCODE_A + (it - 'a')) }; wait(300); return the() }

    @Test fun `songs don't wait for playlists, and a search says it's still looking until they're here`() {
        ma.late = 2_500; home(); val b = seek("low")
        until("songs and films") { b.group("Songs")?.contains("Low Sun") == true && b.cards.any { it.kind == CardKind.TITLE } }
        assertEquals("theirs are there already", listOf("Low Tide, Late"), b.group("Playlists")); assertTrue(b.busy); assertTrue(b.note(), b.note().endsWith("results \u00b7 Still searching for playlists\u2026")); shot("music-search-waiting")
        // On to a film, which stays where it is when the playlists come.
        repeat(6) { key(right) }; assertFalse(b.typing); val on = b.picked!!; assertEquals(CardKind.TITLE, on.kind); val at = b.spot()
        until("playlists") { b.group("Playlists") == listOf("Low Tide, Late", "Low Light", "Slow Sunday") }; assertEquals(on.id, b.picked!!.id); assertEquals(at, b.spot()); assertFalse(b.busy); assertTrue(b.note(), b.note().endsWith(" results")); shot("music-search-lists")
        repeat(4) { key(down) }; assertEquals("Low Tide, Late", b.picked!!.title); key(right); assertEquals("Low Light", b.picked!!.title); key(ok); assertTrue(page.open); assertEquals("Low Light", page.tune!!.title)
    }

    @Test fun `music has its place before it's here, so a film that's being looked at stays where it is`() {
        ma.slow = 1_200; home(); val b = seek("lante")
        until("films") { b.cards.any { it.kind == CardKind.TITLE } }; assertEquals("none of theirs", emptyList<String>(), b.tunes()); assertEquals(listOf("Films and shows", "Songs", "Artists", "Albums", "Playlists"), b.groups().map { it.first }); assertTrue(b.note(), b.note().endsWith("Still searching for music\u2026")); shot("music-search-first")
        repeat(7) { key(right) }; val on = b.picked!!; assertEquals("The Tide Turns", on.title); val at = b.spot()
        until("all of it") { !b.busy }; assertEquals(listOf("Lanterns", "Paper Lanterns"), b.tunes().sorted()); assertNull("there are none", b.group("Playlists")); assertEquals(on.id, b.picked!!.id); assertEquals(at, b.spot())
        // Along the music, what's there stays in its place too.
        ma.slow = 0; ma.late = 0; val c = seek("low"); until("some") { c.cards.any { it.kind == CardKind.MUSIC } }; repeat(6) { if (c.typing) key(right) }; repeat(3) { if (c.picked!!.kind != CardKind.MUSIC) key(down) }; val song = c.picked!!; assertEquals(CardKind.MUSIC, song.kind); val place = c.cards.indexOf(song)
        until("all of it") { !c.busy }; assertEquals(song.id, c.picked!!.id); assertEquals(place, c.cards.indexOf(song))
    }

    @Test fun `playlists are asked for once the typing has stopped, and not for every letter`() {
        home(); val b = the<Browse>(); key(KeyEvent.KEYCODE_SEARCH)
        for (c in "low li") { key(if (c == ' ') KeyEvent.KEYCODE_SPACE else KeyEvent.KEYCODE_A + (c - 'a')); wait(400) }
        until("found") { b.group("Playlists") == listOf("Low Light") }
        assertEquals("songs as they type", listOf("lo", "low", "low l", "low li"), sought().filter { !it.second }.map { it.first }.distinct() - "low "); assertEquals(listOf("low li"), sought().filter { it.second }.map { it.first })
        // Closed before the second is up, and there's nobody left to want them.
        key(back, back); key(back, back); assertFalse(b.open); seek("tide"); while (b.open) key(back); wait(1_500); assertTrue(sought().none { it == "tide" to true })
    }

    @Test fun `there's more of a row as they near the end of it, and only of that one`() {
        ma.many = List(45) { PretendMusic.Record("album", 200 + it, "Breaker $it") }; home(); val b = seek("breaker"); until("found") { !b.busy }
        val first = b.group("Albums")!!; assertEquals(dev.sysmoon.harbour.link.MusicLink.FOUND, first.size); assertTrue(b.note(), "+ results" in b.note()); shot("search-more")
        fun asked() = sought().count { it.first == "breaker" }
        val before = asked()
        repeat(6) { if (b.typing) key(right) }; repeat(6) { if (b.picked!!.title != first[0]) key(down) }; assertEquals(first[0], b.picked!!.title); wait(300); assertEquals("not for only looking", before, asked())
        repeat(4) { key(right) }; val on = b.picked!!; val at = b.spot(); until("the rest") { b.group("Albums")!!.size == 45 }
        assertEquals("what was there is where it was", first, b.group("Albums")!!.take(10)); assertEquals(on.id, b.picked!!.id); assertEquals(at, b.spot()); assertEquals("once", before + 1, asked())
        repeat(60) { key(right) }; wait(300); assertEquals("to the end, and there's nothing else to ask for", b.group("Albums")!!.last(), b.picked!!.title); assertEquals(before + 1, asked()); assertFalse("+" in b.note()); shot("search-along")
        // Only so much of any of that is kept in hand.
        assertTrue(of<Map<*, *>>(b, "covers").size <= 60)
        assertEquals("Albums, ${b.picked!!.title}", b.spoken.split(", ").take(2).joinToString(", "))
        key(up); key(down); assertEquals("where it was left", b.group("Albums")!!.last(), b.picked!!.title)
    }

    @Test fun `all of their library is there at once, and not only what's on the shelves`() {
        ma.deep = listOf(PretendMusic.Record("album", 40, "Tideway Sessions", "Fen", at = "library")); ma.late = 3_000; home(); val b = seek("tidew")
        until("it") { b.tunes() == listOf("Tideway Sessions") }; assertTrue(b.busy)
        assertTrue(ma.asked.any { "\"providers\":[\"library\"]" in it })
    }

    @Test fun `with nothing to show for it, or nobody answering, it says which`() {
        ma.no["music/search"] = "Spotify isn't available"; home(); val b = seek("dawn"); until("films") { b.group("Films and shows") != null }
        until("that it can't") { !b.busy }; assertEquals("2 results \u00b7 Spotify isn't available", b.note()); assertEquals(listOf("Films and shows"), b.groups().map { it.first }); shot("music-search-wrong")
        ma.no.clear(); seek("zzz"); until("nothing") { !b.busy }; assertEquals("no rows with nothing in them", listOf("Films and shows"), b.groups().map { it.first }); assertTrue(b.note(), b.note().endsWith("2 results")); shot("music-search-none")
        // With nobody there at all there's no row that waits for them.
        while (b.open) key(back); ma.close(); until("down") { !music.up }; seek("dawn"); until("films") { b.cards.any { it.kind == CardKind.TITLE } }; assertNull(b.group("Playlists")); assertEquals("2 results \u00b7 Music Assistant isn't answering", b.note())
    }

    @Test fun `playlists that come while they're looking inside something else are there when they're back`() {
        ma.late = 1_500; home(); val b = seek("low"); until("songs") { b.tunes().isNotEmpty() && b.note().endsWith("playlists\u2026") }; wait(900)
        b.aside(); assertFalse(b.open); wait(2_500); assertFalse(b.open)
        a.javaClass.getDeclaredMethod("regain").apply { isAccessible = true }.invoke(a); assertTrue(b.open); assertEquals(listOf("Low Tide, Late", "Low Light", "Slow Sunday"), b.group("Playlists")); assertFalse(b.busy)
    }

    @Test fun `something said by its name doesn't wait to hear about playlists`() {
        var got = ""; fun say(words: String) { got = ""; ma.asked.clear(); music.fetch(music.order(words)!!) { t, _ -> got = t.title }; until(words) { got.isNotEmpty() } }
        say("play Slow Weather"); assertEquals("Slow Weather", got); assertEquals(listOf("Slow Weather" to false), sought())
        say("play Low Light"); assertEquals("Low Light", got); assertEquals(listOf(false, true), sought().map { it.second })
    }

    @Test fun `the menu and search buttons work from a song's page`() {
        home(); key(play); begun(); key(ok); val page = the<NowPage>(); val menu = the<Chooser>(); assertTrue(page.open)
        key(KeyEvent.KEYCODE_MENU); assertTrue(menu.open); assertEquals("settings", menu.kind); shot("music-now-settings")
        key(back); assertFalse(menu.open); assertTrue("it's still there after", page.open)
        // With the speakers up they're what's being asked about.
        key(down); if (!the<Speakers>().open) key(down); assertTrue(the<Speakers>().open); key(KeyEvent.KEYCODE_MENU); assertFalse(menu.open); key(KeyEvent.KEYCODE_SEARCH); assertTrue(page.open); key(back)
        key(KeyEvent.KEYCODE_SEARCH); assertFalse(page.open); assertTrue(the<Browse>().open); assertTrue("and it plays on", music.here()!!.on)
        key(back); assertFalse(the<Browse>().open); assertTrue(the<MusicCard>().up)
    }

    @Test fun `with a channel in the corner they don't start the music it stopped`() {
        home(); key(play); begun(); music.make("BBC One"); music.giveWay("BBC One"); until("paused") { ma.tv.state == "paused" }; wait(600)
        val viewer = of<Any>(a, "viewer"); val small = viewer.javaClass.getDeclaredField("small").apply { isAccessible = true }
        ma.asked.clear(); small.set(viewer, true)
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_NEXT)
        small.set(viewer, false); wait(1_500)
        assertEquals("paused", ma.tv.state); assertEquals("Paper Lanterns", music.here()!!.song.title); assertTrue(ma.asked.toString(), ma.asked.none { "play" in it.substringBefore(" ").substringAfter("/") })
    }

    /** Few TVs' remotes have a button for the next song. They have the arrows for winding a film on and back. */
    @Test fun `the arrows for winding on and back change songs wherever they are`() {
        val on = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD; val back = KeyEvent.KEYCODE_MEDIA_REWIND
        home(); key(on); wait(600); assertTrue("nothing's on, so there's nothing to change", ma.asked.none { "player_queues/play" in it || "cmd/next" in it })
        key(play); begun()
        fun song() = music.here()!!.song.title
        // The menus, a list of songs, the settings and the song's own page.
        key(on); assertEquals("at once", "Slack Water", song()); until("it plays") { ma.tv.at == 1 }
        key(back); assertEquals("Paper Lanterns", song()); until("the first again") { ma.tv.at == 0 }
        page.show(music.tune(Hub.cards(Hub.MUSIC).first { it.title == "Summer BBQ" })!!); key(on); assertEquals("Slack Water", song()); assertTrue(page.open); until("over a record") { ma.tv.at == 1 }; page.close()
        key(KeyEvent.KEYCODE_MENU); assertTrue(the<Chooser>().open); key(on); assertEquals("Everything the Lighthouse Knew About Us", song()); assertTrue(the<Chooser>().open); until("over the settings") { ma.tv.at == 2 }; key(this.back)
        // Held down it's still one press, and a few quick ones land on the last.
        val t = android.os.SystemClock.uptimeMillis(); for (n in 0..20) a.dispatchKeyEvent(KeyEvent(t, t + n * 50, KeyEvent.ACTION_DOWN, on, n)); a.dispatchKeyEvent(KeyEvent(t, t + 1_050, KeyEvent.ACTION_UP, on, 0))
        assertEquals("Low Sun", song()); until("held") { ma.tv.at == 3 }
        ma.began.clear(); key(on, on); assertEquals("The Long Way Home", song()); wait(1_500); assertEquals(listOf("The Long Way Home"), ma.began.toList())
        // The pictures needn't end for it.
        Hub.onRest!!(); wait(1_600); key(back); assertEquals("Harbour Lights", song()); assertEquals("still there", View.VISIBLE, the<Rest>().visibility); until("over the pictures") { ma.tv.at == 4 }
    }

    @Test fun `left alone, the pictures have the song by them`() {
        home(); key(play); begun()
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
        home(); key(play); begun(); key(right); key(ok, holdMs = 700)
        val list = the<Chooser>()
        assertTrue(list.open); assertEquals(7, list.count); shot("music-hold")
        key(down, down, down, ok); until("next") { ma.tv.songs[1].getString("name") == "Small Hours" }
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
            fun people() = org.json.JSONObject(page("/api/state").second).getJSONObject("music").getJSONArray("people").let { l -> List(l.length()) { l.getJSONObject(it) }.map { it.getString("name") + it.getJSONArray("as").let { l -> List(l.length()) { l.getJSONObject(it).getString("name") } }.let { if (it.isEmpty()) "" else " as " + it.joinToString(" and ") } } }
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
            // Two to a profile, the same one twice being only once, and either can go.
            assertEquals(200, page("/api/music", "url" to at, "who" to "ben", "name" to "alex", "password" to "right").first); assertEquals(200, page("/api/music", "url" to at, "who" to "ben", "name" to "alex", "password" to "right").first)
            assertEquals(listOf("Ben as benny and alex", "Ana as ana"), people())
            page("/api/music/leave", "who" to "ben", "user" to "u-alex"); assertEquals(listOf("Ben as benny", "Ana as ana"), people())
            assertFalse("t-" in page("/api/state").second.substringAfter("\"music\"").substringBefore("\"scryer\"")); assertFalse("right" in Hub.prefs.all["music.voices"].toString())
            until("their music") { music.up && Hub.MUSIC !in Hub.gone }
        } finally { setup.stop(); dev.sysmoon.harbour.link.MusicLink.PORT = 8095 }
    }

    // An album, a playlist or an artist, and what's in it.

    private val page get() = the<RecordPage>()
    private fun rows() = of<List<*>>(page, "pile").last()!!.let { l -> l.javaClass.getDeclaredField("songs").apply { isAccessible = true }.get(l) as List<*> }
    private fun playing(title: String) = until("$title is playing") { music.here()?.let { it.on && !it.starting && it.song.title == title } == true }

    @Test fun `OK opens an album, and any song on it can be played`() {
        home(); key(down); repeat(6) { if (of<HomeNav>(a, "nav").shelf < 2) key(down) }; assertEquals("Slow Weather", Hub.shelves[Hub.MUSIC][2].cards[0].title); assertEquals("[OK] Open", Hub.shelves[Hub.MUSIC][2].cards[0].hint)
        key(ok); assertTrue(page.open); assertNull("nothing plays yet", music.here()); until("songs") { rows().size == 9 }; shot("record-album")
        key(right, right); assertTrue(page.listing); assertEquals("Paper Lanterns", page.picked!!.title)
        key(down, down, down); assertEquals("Low Sun", page.picked!!.title); shot("record-song")
        key(ok); assertTrue("it's shown", the<NowPage>().open); assertEquals("Low Sun", music.here()!!.song.title); assertTrue(music.here()!!.starting)
        playing("Low Sun"); assertEquals("and the rest of it after", "Harbour Lights", ma.tv.songs[1].getString("name")); assertEquals("Ben's music \u00b7 Slow Weather", music.here()!!.whose)
        // Back is the list, where it was, and OK on what's playing is the way to that.
        key(back); assertTrue(page.open); assertEquals("Low Sun", page.picked!!.title); shot("record-playing"); key(ok); assertTrue(the<NowPage>().open); key(back)
        key(left); assertFalse(page.listing); key(back); assertFalse(page.open); assertTrue(music.here()!!.on)
    }

    @Test fun `from an album to who made it, to another of theirs, and all the way back`() {
        home(); key(down); repeat(6) { if (of<HomeNav>(a, "nav").shelf < 2) key(down) }; key(ok); until("songs") { rows().size == 9 }
        key(down); key(ok); assertEquals("The Low Tide", page.tune!!.title); until("best") { rows().size == 5 }; wait(200); shot("record-artist")
        key(right, right); assertEquals("Paper Lanterns", page.picked!!.title); key(down); ma.asked.clear(); key(ok); playing("Slack Water"); assertEquals("only from there on", 4, ma.tv.songs.size); key(back)
        repeat(4) { key(down) }; assertEquals("Slow Weather", page.picked!!.title); key(down); assertEquals("Tidelands", page.picked!!.title); shot("record-artist-albums")
        key(ok); assertEquals("Tidelands", page.tune!!.title); until("its songs") { rows().size == 9 }
        key(back); assertEquals("The Low Tide", page.tune!!.title); assertEquals("where it was left", "Tidelands", page.picked!!.title)
        key(back); assertEquals("Slow Weather", page.tune!!.title); key(back); assertFalse(page.open)
    }

    @Test fun `holding OK on a song has the rest, and a long playlist comes a piece at a time`() {
        ma.long = true
        home(); key(ok); assertEquals("Liked Songs", page.tune!!.title); until("songs") { rows().size == 100 }; shot("record-playlist")
        key(play); begun(); assertTrue(the<NowPage>().open); key(back); key(right, right); assertTrue(page.listing); key(down)
        key(ok, holdMs = 700); val list = the<Chooser>(); assertTrue(list.open); assertEquals("Slack Water", of<String>(list, "title")); shot("record-hold")
        until("the album") { if (list.picked?.id != "album") key(down); list.picked?.id == "album" }; key(ok); assertFalse(list.open); assertEquals("Slow Weather", page.tune!!.title)
        key(back); assertEquals("Liked Songs", page.tune!!.title); assertEquals("Slack Water", page.picked!!.title)
        repeat(75) { key(down) }; until("more of them") { rows().size == 200 }; repeat(100) { key(down) }; until("all of them") { rows().size == 250 }; repeat(90) { key(down) }; assertEquals(249, of<List<*>>(page, "pile").last()!!.let { l -> l.javaClass.getDeclaredField("at").apply { isAccessible = true }.get(l) })
        shot("record-playlist-end")
    }

    private fun hold(what: String) { val list = the<Chooser>(); if (!list.open) key(ok, holdMs = 700); assertTrue(list.open); repeat(20) { if (list.picked?.id != what) key(down) }; assertEquals(what, list.picked?.id) }

    @Test fun `holding OK plays songs like a playlist's, or like the one that's on`() {
        home(); hold("radio"); assertEquals("Play playlist radio", the<Chooser>().picked!!.label); shot("radio-hold"); ma.asked.clear(); key(ok)
        assertEquals("Liked Songs radio", music.here()!!.song.title); until("it") { music.here()?.let { it.on && !it.starting } == true }
        assertTrue(ma.asked.toString(), ma.asked.any { it.startsWith("player_queues/play_media") && org.json.JSONObject(it.substringAfter(' ')).getString("media") == "radio_playlist://playlist/spotify://playlist/1" })
        assertEquals("Ben's music \u00b7 Liked Songs radio", music.here()!!.whose)
        // The card for it is the way to the song's own page.
        ma.put(ma.tv, ma.liked, "ben"); until("the list") { music.here()?.song?.list == "Liked Songs" }; key(ok); assertTrue(the<NowPage>().open); val on = music.here()!!.song.title
        hold("radio"); assertEquals("Play song radio", the<Chooser>().picked!!.label); key(ok); until("songs like it") { music.here()?.let { it.on && !it.starting && it.song.list == "$on radio" } == true }
        // There's no sound here to say it has begun, so it's paused, which the page does hear of.
        key(ok); until("the page has it") { the<NowPage>().now?.let { !it.starting && it.song.list == "$on radio" } == true }; hold("view"); key(ok); assertFalse(the<NowPage>().open); assertTrue(page.open); assertTrue(page.tune!!.endless); until("songs") { rows().size == 6 }
    }

    @Test fun `a radio that's looked at first plays the songs that were there, and has others another time`() {
        home(); hold("view"); key(ok); assertEquals("Liked Songs radio", page.tune!!.title); assertNull("nothing plays yet", music.here()); until("songs") { rows().size == 6 && answered() }; val seen = names(); shot("radio-page")
        key(ok); playing(seen[0]); until("those, in order") { there() == seen }; assertEquals("Ben's music \u00b7 Liked Songs radio", music.here()!!.whose); key(back)
        key(right, right); key(down, down); key(ok); playing(seen[2]); until("the rest") { there() == seen.drop(2) }; key(back)
        // The same while it's being gone in and out of, and after a while it's asked again and never changes under them.
        key(back); hold("view"); key(ok); assertEquals(seen, names()); key(back); looper.idleFor(Duration.ofSeconds(61)); hold("view"); key(ok); assertEquals(0, rows().size); until("others") { rows().size == 6 }; assertNotEquals(seen, names())
        // Or one that doesn't stop.
        ma.asked.clear(); key(right, ok); until("it") { ma.asked.any { it.startsWith("player_queues/play_media") && "radio_playlist://playlist/" in org.json.JSONObject(it.substringAfter(' ')).getString("media") } }; key(back)
        // There's no radio of a radio.
        key(ok, holdMs = 700); val list = the<Chooser>(); assertTrue(list.open); val all = of<List<dev.sysmoon.harbour.ui.Choice>>(list, "choices").map { it.id }; assertFalse("$all", "radio" in all || "mix" in all || "next" in all)
    }

    @Test fun `a song chosen after a shuffle has the rest in order, and its page opens as it does for any other`() {
        fun coming() = music.here()!!.let { music.ready(it.lead); music.coming(it).map { one -> one.title } }
        home(); key(ok); assertEquals("Liked Songs", page.tune!!.title); until("songs") { rows().size > 5 }; val all = rows().map { it!!.javaClass.getMethod("getTitle").invoke(it) as String }
        key(right, ok); until("shuffled") { music.here()?.let { it.on && !it.starting && it.shuffled } == true && coming().size == all.size }; assertNotEquals(all, coming()); assertTrue(the<NowPage>().open); key(back)
        // The same list is on already, so it isn't that which says this has begun.
        key(right, right, down, down, down); assertEquals(all[3], page.picked!!.title); key(ok); assertTrue("it's shown", the<NowPage>().open); assertTrue(music.here()!!.starting); assertEquals(all[3], music.here()!!.song.title)
        playing(all[3]); until("in order") { coming() == all.drop(3) }; assertFalse(ma.tv.shuffled); assertFalse(music.here()!!.shuffled); key(back); assertTrue(page.open)
        // And from the top.
        music.shuffle(music.here()!!); until("shuffled") { ma.tv.shuffled }; key(left, left); key(ok); assertTrue(the<NowPage>().open); playing(all[0]); until("in order") { coming() == all }; assertFalse(ma.tv.shuffled)
    }

    @Test fun `a record that can't be read says why`() {
        ma.no["music/playlists/playlist_tracks"] = "Spotify isn't available"
        home(); key(ok); until("why") { of<List<*>>(page, "pile").last()!!.let { l -> l.javaClass.getDeclaredField("wrong").apply { isAccessible = true }.get(l) } == "Spotify isn't available" }; shot("record-wrong")
        key(right, right); assertFalse("there's nothing there to go to", page.listing); key(back); assertFalse(page.open)
    }

    /** Everything that was asked about what's up has come back, and it's kept. */
    private fun answered() = music.known(page.tune!!)?.second == false
    private fun asks(what: String) = ma.asked.count { it.startsWith("music/$what ") }
    private fun at() = of<List<*>>(page, "pile").last()!!.let { l -> l.javaClass.getDeclaredField("at").apply { isAccessible = true }.get(l) }
    private fun names() = rows().map { it!!.javaClass.getMethod("getTitle").invoke(it) as String }

    @Test fun `a record that has been opened is there at once the next time, and is asked for again only after a while`() {
        home(); key(ok); assertEquals("Liked Songs", page.tune!!.title); assertEquals(0, rows().size); until("songs") { rows().size == 9 }; assertEquals(1, asks("playlists/playlist_tracks"))
        key(back); ma.slow = 400; key(ok); assertEquals("without waiting for anybody", 9, rows().size); wait(600); assertEquals(1, asks("playlists/playlist_tracks"))
        // A song has gone in at the top since, and one has come out. The highlight stays on its own.
        key(right, right, down, down, down, down); assertEquals("Harbour Lights", page.picked!!.title); key(back); assertFalse(page.open)
        looper.idleFor(Duration.ofSeconds(61)); ma.liked.songs = listOf("Small Hours") + ma.liked.songs.dropLast(1) - "Slack Water" - "Low Sun"; key(ok)
        assertEquals("as it was, meanwhile", 9, rows().size); key(right, right, down, down, down, down); assertEquals("Harbour Lights", page.picked!!.title)
        until("what's in it now") { names() == ma.liked.songs }; assertEquals("Harbour Lights", page.picked!!.title); assertEquals(3, at()); assertEquals(2, asks("playlists/playlist_tracks"))
        // Nobody answers, which is no reason to take it away.
        key(back); looper.idleFor(Duration.ofSeconds(61)); ma.no["music/playlists/playlist_tracks"] = "Spotify isn't available"; key(ok); wait(900); assertEquals(3, asks("playlists/playlist_tracks")); assertEquals(7, rows().size)
        // What's gone is gone, and the highlight is on something.
        key(back); ma.no.clear(); ma.slow = 0; key(ok); until("again") { asks("playlists/playlist_tracks") == 4 && answered() }; key(right, right); repeat(6) { key(down) }; assertEquals("Salt", page.picked!!.title); key(back)
        looper.idleFor(Duration.ofSeconds(61)); ma.slow = 300; ma.liked.songs = ma.liked.songs.take(2); key(ok); key(right, right); repeat(6) { key(down) }; until("fewer") { rows().size == 2 }; assertEquals(1, at())
    }

    @Test fun `a playlist that takes a while says it's still loading, and is asked for only once`() {
        ma.late = 3_000; home(); fun said() = page.javaClass.getDeclaredMethod("waiting", of<List<*>>(page, "pile").last()!!.javaClass).apply { isAccessible = true }.invoke(page, of<List<*>>(page, "pile").last()!!)
        key(ok); assertEquals("Liked Songs", page.tune!!.title); assertEquals("One moment", said())
        // Longer than anything else is given.
        looper.idleFor(Duration.ofSeconds(25)); assertEquals(0, rows().size); assertEquals("Still loading. A long playlist can take a minute the first time", said()); shot("record-loading")
        // Away and back before it's here.
        key(back); assertFalse(page.open); wait(300); key(ok); assertTrue(page.open); until("songs") { rows().size == 9 }; assertEquals(1, asks("playlists/playlist_tracks"))
    }

    @Test fun `an artist from their library is looked up once, for both what's theirs`() {
        ma.deep = listOf(PretendMusic.Record("artist", 41, "Lowland Choir", at = "library")); home(); val b = seek("lowla"); until("them") { b.group("Artists") == listOf("Lowland Choir") }
        repeat(6) { if (b.typing) key(right) }; repeat(4) { if (b.picked!!.title != "Lowland Choir") key(down) }; assertEquals("Lowland Choir", b.picked!!.title); key(ok); until("songs") { rows().size == 5 && answered() }; assertEquals(1, asks("item_by_uri")); assertEquals(1, asks("artists/top_tracks")); assertEquals(1, asks("artists/artist_albums"))
    }

    @Test fun `an artist's songs and albums are both there at once, and signing out leaves nothing of theirs`() {
        home(); key(down); repeat(6) { if (of<HomeNav>(a, "nav").shelf < 2) key(down) }; key(ok); until("songs") { rows().size == 9 }; key(down); key(ok); assertEquals("The Low Tide", page.tune!!.title); until("best") { rows().size == 5 && answered() }
        key(right, right); repeat(6) { key(down) }; assertEquals("Tidelands", page.picked!!.title); val years = page.picked!!.year
        key(back, back); assertFalse(page.open); ma.asked.clear(); key(ok); assertEquals(9, rows().size); key(down); key(ok); assertEquals(5, rows().size)
        key(right, right); repeat(6) { key(down) }; assertEquals("Tidelands", page.picked!!.title); assertEquals(years, page.picked!!.year); wait(300); assertEquals("nothing is asked for", emptyList<String>(), ma.asked.filter { "tracks" in it || "artist_albums" in it })
        val t = page.tune!!; assertTrue(music.known(t) != null); music.leave("ben"); assertNull(music.known(t))
    }

    @Test fun `songs that can't be played don't end a playlist early, nor have any there twice`() {
        ma.long = true; ma.withdrawn = setOf("Salt", "Low Sun")
        val all = List(250) { ma.liked.songs[it % 9] }.filter { it !in ma.withdrawn }
        home(); key(ok); until("songs") { rows().isNotEmpty() }; assertEquals(all.take(rows().size), names()); assertTrue("${rows().size}", rows().size < 100); shot("record-withdrawn")
        key(right, right); repeat(all.size + 5) { key(down); if (it % 20 == 0) wait(120) }; until("all of them") { rows().size == all.size }; assertEquals(all, names())
        // It's kept as far as they got, and asked for again as far as that in one go.
        key(back); key(ok); assertEquals(all, names()); key(back); looper.idleFor(Duration.ofSeconds(61)); ma.asked.clear(); key(ok); until("again") { asks("playlists/playlist_tracks") == 1 && answered() }
        assertEquals(all, names()); assertEquals(1, asks("playlists/playlist_tracks")); assertTrue(ma.asked.toString(), "\"limit\":250" in ma.asked.first { "playlist_tracks" in it })
    }

    @Test fun `the covers in a list are fetched small, and once each`() {
        File(Hub.app.cacheDir, "tunes").deleteRecursively(); File(Hub.app.cacheDir, "pictures").deleteRecursively(); Hub.art.trim()
        ma.covers = 13; home(); key(ok); until("songs") { rows().size == 9 }; repeat(4) { shot("record-small"); wait(200) }
        assertEquals((13..15).map { "/imageproxy/$it?size=160&fmt=jpg" }, ma.fetched.filter { it.substringBefore('?').substringAfterLast('/').toInt() >= 13 }.sorted())
        // Songs with the pictures of records that have been seen already have nothing to fetch.
        ma.covers = 3; key(back); shot("record-small-home"); music.trim(); ma.fetched.clear(); key(ok); until("songs") { rows().size == 9 }; repeat(3) { shot("record-small"); wait(200) }; assertEquals(emptyList<String>(), ma.fetched.filter { "size=160" in it })
    }

    /** By way of the code a TV draws with, as in FadesTest: there's no graphics chip here to keep anything, so this is how it looks and not how quick it is. */
    @Test @Config(sdk = [34]) fun `a list looks the same kept as it does drawn, wherever it is and whatever has changed`() {
        ma.long = true
        home(); key(ok); until("songs") { rows().size == 100 }; val page = page
        fun drawn() = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { page.draw(Canvas(it)) }
        val view = a.window.decorView; view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)); view.layout(0, 0, 1920, 1080)
        val node = android.graphics.RenderNode("root").apply { setPosition(0, 0, 1920, 1080) }
        android.media.ImageReader.newInstance(1920, 1080, android.graphics.PixelFormat.RGBA_8888, 2).use { screen ->
            val chip = android.graphics.HardwareRenderer().apply { setSurface(screen.surface); setContentRoot(node) }
            fun shown(): Bitmap {
                try { page.draw(node.beginRecording()) } finally { node.endRecording() }
                assertEquals(android.graphics.HardwareRenderer.SYNC_OK, chip.createRenderRequest().setWaitForPresent(true).syncAndDraw())
                return screen.acquireNextImage().use { i -> Bitmap.createBitmap(i.planes[0].rowStride / 4, 1080, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(i.planes[0].buffer) } }
            }
            fun apart(x: Bitmap, y: Bitmap): Int { var most = 0; for (v in 0 until 1080 step 5) for (u in 0 until 1920 step 3) { val p = x.getPixel(u, v); val q = y.getPixel(u, v); most = maxOf(most, Math.abs(Color.red(p) - Color.red(q)), Math.abs(Color.green(p) - Color.green(q)), Math.abs(Color.blue(p) - Color.blue(q))) }; return most }
            var n = 0
            fun same(what: String) {
                val x = shown(); val y = drawn(); val far = apart(x, y)
                if (far > 2) { File("build/screens").mkdirs(); for ((w, b) in listOf("kept" to x, "drawn" to y)) File("build/screens/apart-$w.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                assertTrue("$what: $far", far <= 2); n++
            }
            fun settle() = repeat(6) { shown(); wait(100) }
            settle(); same("just opened")
            fun kept(on: Any) = of<android.graphics.RenderNode>(on, "node").hasDisplayList()
            assertTrue(kept(of(page, "side"))); assertTrue(of<Map<Int, Any>>(page, "strips").values.count { kept(of(it, "kept")) } >= 9)
            key(down); settle(); same("another button"); key(right, right); settle(); same("into the list")
            repeat(14) { key(down) }; settle(); same("down it"); repeat(9) { key(down) }; shown(); looper.idleFor(Duration.ofMillis(60)); val moving = shown(); assertTrue("it's moving", apart(moving, shown()) >= 0); settle(); same("further")
            key(play); until("playing") { music.here()?.let { it.on && !it.starting } == true }; if (the<NowPage>().open) key(back); settle(); same("something's on"); music.toggle(music.here()!!); until("paused") { music.here()?.on == false }; settle(); same("and paused")
            Kit.dress(true); page.dress(); settle(); same("in other colours"); Kit.dress(false); page.dress(); settle(); same("and back")
            key(ok, holdMs = 700); val list = the<Chooser>(); until("the artist") { if (list.picked?.id != "artist") key(down); list.picked?.id == "artist" }; key(ok); until("theirs") { rows().size == 5 }; settle(); same("whoever made it"); key(right, right); repeat(6) { key(down) }; settle(); same("their albums")
            key(back); settle(); same("back again"); assertEquals(12, n)
            key(back); assertFalse(page.open); repeat(8) { shown(); wait(100) }; assertEquals("nothing is kept for a page that's closed", 0, of<Map<*, *>>(page, "strips").size); assertFalse(kept(of(page, "side")))
            chip.destroy()
        }
    }

    // Going through songs, and changing what's to come.

    private fun titles() = of<List<dev.sysmoon.harbour.core.Song>>(the<NowPage>(), "songs").map { it.title }
    private fun there() = ma.tv.songs.map { it.getString("name") }

    @Test fun `a few quick presses go to the song they stop at, and none of the others is played`() {
        ma.loads = 500
        home(); key(play); begun(); key(ok); val page = the<NowPage>(); until("songs") { titles().size == 9 }; ma.asked.clear(); ma.began.clear()
        for (name in listOf("Slack Water", "Everything the Lighthouse Knew About Us", "Low Sun", "Harbour Lights")) { key(right); assertEquals("each is named as it's passed", name, page.now!!.song.title); wait(120) }
        repeat(100) { wait(20); assertEquals("and it never goes back to one of them", "Harbour Lights", page.now!!.song.title) }
        assertEquals(listOf("Harbour Lights"), ma.began.toList()); assertEquals(1, ma.asked.count { "play_index" in it }); assertTrue(ma.asked.none { "cmd/next" in it }); assertFalse(page.now!!.held); assertTrue(page.now!!.on)
        // Back two, one after the other, and on again before the first of them has begun.
        ma.began.clear(); key(left); wait(60); key(left); assertEquals("Everything the Lighthouse Knew About Us", page.now!!.song.title); wait(600); key(right, right)
        repeat(100) { wait(20); assertEquals("Harbour Lights", page.now!!.song.title) }
        assertEquals("the one it had set off for is all that got in the way", listOf("Everything the Lighthouse Knew About Us", "Harbour Lights"), ma.began.toList())
        // The remote's own buttons do the same with the page shut.
        key(back); ma.began.clear(); key(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT); assertEquals("Salt", music.here()!!.song.title); wait(1_500); assertEquals(listOf("Salt"), ma.began.toList())
        key(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT); assertEquals("there's nothing past the last", "Small Hours", music.here()!!.song.title); wait(1_500); assertEquals("Small Hours", ma.began.last())
    }

    @Test fun `next does nothing to what was on, once something else has been chosen`() {
        ma.put(ma.tv, ma.slowWeather, "ben"); home(); begun(); ma.slow = 500; ma.asked.clear(); key(right); key(ok); assertEquals("Summer BBQ", page.tune!!.title); key(ok); assertEquals("Summer BBQ", music.here()!!.song.title)
        key(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT); assertEquals("Summer BBQ", music.here()!!.song.title); until("on") { music.here()?.let { it.on && !it.starting && it.song.list == "Summer BBQ" } == true }; wait(800)
        assertEquals("Small Hours", music.here()!!.song.title); assertTrue(ma.asked.none { "play_index" in it })
    }

    @Test fun `well into a song, back is to its start, and one that won't play says so`() {
        ma.put(ma.tv, ma.liked, "ben", place = 60.0); home(); begun(); key(ok); val page = the<NowPage>(); if (!page.open) { key(up, up, up); music.here()?.let { a.javaClass.getDeclaredMethod("sing", dev.sysmoon.harbour.link.MusicLink.Showing::class.java).apply { isAccessible = true }.invoke(a, it) } }
        until("songs") { titles().size == 9 }; ma.asked.clear()
        key(right); wait(1_000); key(left); wait(1_000); assertEquals("Paper Lanterns", page.now!!.song.title)
        ma.put(ma.tv, ma.liked, "ben", place = 60.0); until("a minute in") { page.now!!.place() > 50 && titles().size == 9 }; val id = page.now!!.song.id; ma.asked.clear()
        key(left); assertEquals(id, page.now!!.song.id); assertTrue(page.now!!.place() < 1); until("begun again") { ma.asked.any { "play_index" in it } && !page.now!!.held }; assertTrue(page.now!!.place() < 3)
        ma.no["player_queues/play_index"] = "Spotify isn't answering"; key(right); assertEquals("Slack Water", page.now!!.song.title); until("back to what's on") { page.now!!.song.title == "Paper Lanterns" }; assertFalse(page.now!!.held)
    }

    @Test fun `what's next can be moved about, taken out, shuffled and cleared`() {
        home(); key(play); begun(); key(ok, up); val page = the<NowPage>(); until("songs") { titles().size == 9 }; val list = the<Chooser>()
        fun choose(what: String) { key(ok, holdMs = 700); assertTrue(list.open); until(what) { if (list.picked?.id != what) key(down); list.picked?.id == what }; key(ok); assertFalse(list.open) }
        key(down, down, down); assertEquals("Low Sun", page.picked!!.title); key(ok, holdMs = 700); shot("music-line-hold"); key(back)
        choose("soon"); assertEquals("at once", "Low Sun", titles()[1]); assertEquals("the highlight went with it", "Low Sun", page.picked!!.title); until("there too") { there()[1] == "Low Sun" }
        choose("last"); assertEquals("Low Sun", titles().last()); until("there too") { there().last() == "Low Sun" }; assertEquals("Low Sun", page.picked!!.title)
        repeat(6) { key(up) }; assertEquals("Everything the Lighthouse Knew About Us", page.picked!!.title); choose("out"); assertFalse("Everything the Lighthouse Knew About Us" in titles()); until("gone") { there().size == 8 }; assertEquals("the next is where it was", "Harbour Lights", page.picked!!.title)
        // By hand, and Back leaves it where it was.
        choose("move"); assertTrue(page.lifting); key(down, down); assertEquals("The Long Way Home, Weather Station, Harbour Lights", titles().subList(2, 5).joinToString()); shot("music-line-move"); key(ok); assertFalse(page.lifting); until("moved") { there() == titles() }
        val was = titles(); choose("move"); key(up, up, up, up, up, up); assertEquals("never in front of what's on", 1, titles().indexOf("Harbour Lights")); key(back); assertEquals(was, titles()); assertTrue(page.listing); wait(500); assertEquals(was, there())
        // Somebody adds one from their phone.
        ma.put(ma.tv, PretendMusic.Record("track", 0, "", songs = listOf("Everything the Lighthouse Knew About Us")), "ana", "add"); until("it's here too") { titles().last() == "Everything the Lighthouse Knew About Us" }
        // The buttons over them.
        repeat(6) { key(up) }; assertEquals(-1, of<Int>(page, "at")); shot("music-line-buttons"); key(ok); assertTrue("it says so at once", page.now!!.shuffled); until("shuffled") { ma.tv.shuffled && there() == titles() }
        key(right); key(ok); until("all of it") { ma.tv.again == "all" }; key(ok); assertEquals("one", page.now!!.again); until("the one") { ma.tv.again == "one" }; shot("music-line-on"); key(ok); until("off") { ma.tv.again == "off" }
        key(right); key(ok); assertEquals("not until it's been asked twice", 9, titles().size); shot("music-line-clear"); key(ok); assertEquals(1, titles().size); until("cleared") { there().size == 1 }; assertTrue(page.now!!.on); shot("music-line-none")
        key(down); key(back); assertFalse(page.listing); assertTrue(page.open)
    }

    @Test fun `one that's about to play stays, and from a song there's its album and who made it`() {
        home(); key(play); begun(); key(ok); val page = the<NowPage>(); until("songs") { titles().size == 9 }; val list = the<Chooser>()
        ma.no["player_queues/delete_item"] = "This item was already played, is playing or is lined up next on Snug TV, so it can not be moved or removed anymore."
        key(up, down); assertEquals("Slack Water", page.picked!!.title); key(ok, holdMs = 700); until("out") { if (list.picked?.id != "out") key(down); list.picked?.id == "out" }; key(ok); assertFalse("Slack Water" in titles()); until("it's back") { titles()[1] == "Slack Water" }
        key(left); key(ok, holdMs = 700); assertTrue("the one that's on, too", list.open); shot("music-now-hold"); until("artist") { if (list.picked?.id != "artist") key(down); list.picked?.id == "artist" }; key(ok); assertFalse(page.open); assertEquals("The Low Tide", the<RecordPage>().tune!!.title)
    }

    @Test fun `whoever made it is behind the song, or its cover until there's a picture of them`() {
        fun behind() = the<Backdrop>().let { a.javaClass.getDeclaredField("director").apply { isAccessible = true }.get(a) }.let { d -> d!!.javaClass.getDeclaredField("up").apply { isAccessible = true }.get(d) as String? }
        ma.scenic = true
        home(); key(play); begun(); key(ok); until("them") { behind()?.endsWith("/imageproxy/20?size=0&fmt=jpg") == true }; assertTrue(behind()!!.startsWith("song ")); wait(600); shot("music-behind"); key(up); wait(200); shot("music-behind-next"); key(back)
        // Somebody there's no picture of.
        repeat(4) { key(right) }; assertEquals("Harbour Lights", the<NowPage>().now!!.song.title); until("the cover") { behind()?.let { "/imageproxy/20" !in it && it.endsWith("?size=0&fmt=jpg") } == true }; wait(600); shot("music-behind-cover")
        key(back); assertFalse(the<NowPage>().open); wait(600)
        // A record's page has whoever made it too.
        key(down, down); key(ok); assertEquals("Slow Weather", the<RecordPage>().tune!!.title); until("them again") { behind()?.endsWith("/imageproxy/20?size=0&fmt=jpg") == true }; wait(600); shot("music-behind-record")
    }

    @Test fun `there's another picture of them before long, as long as there's one to be looked at`() {
        fun behind() = of<Any>(a, "director").let { d -> d.javaClass.getDeclaredField("up").apply { isAccessible = true }.get(d) as String? }?.substringAfterLast("/imageproxy/")?.substringBefore('?')?.toInt()
        fun pass(s: Int) { looper.idleFor(Duration.ofSeconds(s.toLong())); wait(400) }
        fun moved(): Boolean { val still = of<Any>(the<Backdrop>(), "still"); return of<Long>(still, "held") == 0L }
        ma.scenic = true; ma.scenes = listOf(20, 22, 23, 24); ma.broken = setOf(23)
        home(); key(play); begun(); assertFalse(moved()); key(ok); until("them") { behind() != null }; assertTrue(moved())
        val first = behind()!!; assertTrue("$first", first in listOf(20, 22, 24)); pass(8); assertEquals("not yet", first, behind()); shot("music-turn-one")
        val seen = mutableListOf(first); repeat(5) { val was = behind(); pass(20); until("another") { behind() != was }; seen += behind()!! }; shot("music-turn-another")
        assertEquals("each in its turn, and never the one that can't be had", setOf(20, 22, 24), seen.take(3).toSet()); assertEquals(seen.take(3), seen.drop(3))
        // Still while there's something to read over it, or nothing playing.
        key(up); assertFalse(moved()); var was = behind(); pass(45); assertEquals(was, behind()); key(back)
        assertTrue(moved()); key(ok); assertFalse(moved()); pass(45); assertEquals(was, behind()); key(ok); until("on") { moved() }; assertEquals(was, behind())
        // The next song by them starts with another.
        until("known") { music.coming(music.here()!!).size > 2 }; pass(5); was = behind(); key(right); until("the next song's") { behind() != was }
        key(back); assertFalse(the<NowPage>().open); assertFalse(moved()); was = behind(); pass(45)
    }

    @Test fun `with only one picture of them it stays, and still moves`() {
        fun behind() = of<Any>(a, "director").let { d -> d.javaClass.getDeclaredField("up").apply { isAccessible = true }.get(d) as String? }
        ma.scenic = true; home(); key(play); begun(); key(ok); until("them") { behind()?.endsWith("/imageproxy/20?size=0&fmt=jpg") == true }; val was = behind()
        repeat(3) { looper.idleFor(Duration.ofSeconds(20)); wait(200); assertEquals(was, behind()) }
        val still = of<Any>(the<Backdrop>(), "still"); assertTrue(of<dev.sysmoon.harbour.core.Drift?>(still, "drift")!!.moving(android.os.SystemClock.uptimeMillis())); assertEquals(0L, of<Long>(still, "held"))
    }

    private fun sing() { a.javaClass.getDeclaredMethod("sing", dev.sysmoon.harbour.link.MusicLink.Showing::class.java).apply { isAccessible = true }.invoke(a, music.here()!!); key(KeyEvent.KEYCODE_VOLUME_UP) }
    private fun resting() = of<Boolean>(a, "resting")
    /** As long as it takes the screensaver to come up. */
    private fun leave() { looper.idleFor(Duration.ofSeconds(181)); wait(1_200) }

    @Test fun `left alone with a song's page up it stays for as long as there's music, and nothing stays on one spot`() {
        ma.scenic = true; ma.scenes = listOf(20, 22, 23); home(); key(play); begun(); key(ok); val page = the<NowPage>(); wait(600); assertFalse(page.alone)
        fun spot() = of<dev.sysmoon.harbour.ui.Glide>(page, "across").target
        leave(); assertFalse(resting()); assertTrue(page.open && page.alone && page.bare); shot("music-alone")
        val spots = (1..6).map { looper.idleFor(Duration.ofSeconds(20)); spot() }; assertEquals("$spots", 5, spots.toSet().size)
        leave(); leave(); leave(); assertFalse(resting()); assertTrue(page.open)
        // A press does what it always does, and it's all as it was.
        key(up); assertTrue(page.listing); assertFalse(page.alone); assertEquals(0f, spot(), 0f); wait(400); shot("music-alone-pressed")
        leave(); assertFalse(resting()); assertTrue("what was open over it goes", page.alone && !page.listing)
        key(down); val rooms = the<Speakers>(); assertTrue(rooms.open); leave(); assertFalse(rooms.open); assertTrue(page.alone)
        // Paused from somewhere else, there's nothing to stay for.
        music.toggle(music.here()!!); until("paused") { !music.here()!!.on }; assertFalse(resting()); leave(); assertTrue(resting()); assertFalse(page.open)
    }

    @Test fun `whoever comes back to a song's page may be somebody else, so they're asked as they leave it`() {
        home(); key(play); begun(); key(ok); val page = the<NowPage>(); val list = the<Chooser>()
        key(back); wait(300); assertFalse("not if they were here all along", list.open); sing(); assertTrue(page.open)
        leave(); assertTrue(page.alone); key(right); assertTrue("still theirs to use", page.open); assertFalse(list.open)
        key(back); until("asked") { list.open && list.kind == "who" }; assertFalse(page.open)
    }

    @Test fun `with the music over there's the screensaver, as there is from anywhere else`() {
        home(); key(play); begun(); assertFalse(the<NowPage>().open); leave(); assertTrue("it's only in the corner", resting()); key(ok); wait(300); assertFalse(resting())
        if (the<Chooser>().open) key(ok); wait(300)
        sing(); leave(); assertFalse(resting()); assertTrue(the<NowPage>().alone)
        music.stop(); until("over") { resting() }; assertFalse(the<NowPage>().open); assertFalse(the<Chooser>().open)
    }

    /** The first card on the Music tab, wherever its tabs are. */
    private fun tab(skin: Skin) {
        c = Robolectric.buildActivity(HomeActivity::class.java).setup(); looper.idleFor(Duration.ofSeconds(1))
        val nav = of<HomeNav>(a, "nav")
        // Focus has them along the top, and Gallery down the side.
        val (there, next, into) = if (skin === Skin.GALLERY) Triple(left, down, right) else Triple(up, right, down)
        repeat(12) { if (nav.focus.zone != Zone.TABS) key(there) }; assertEquals(Zone.TABS, nav.focus.zone)
        repeat(6) { if (nav.tab != Hub.MUSIC) key(next) }; assertEquals(Hub.MUSIC, nav.tab)
        key(into); assertEquals(Zone.RAIL, nav.focus.zone)
    }
    /** Each layout has a home screen of its own under the song, but it's the same page over it, and it's left the same way. */
    private fun anywhere(skin: Skin, name: String) {
        Skin.chosen = skin
        fun behind() = of<Any>(a, "director").let { d -> d.javaClass.getDeclaredField("up").apply { isAccessible = true }.get(d) as String? }?.substringAfterLast("/imageproxy/")?.substringBefore('?')
        fun moved() = of<Long>(of(the<Backdrop>(), "still"), "held") == 0L
        ma.scenic = true; ma.scenes = listOf(20, 22)
        tab(skin); key(play); begun(); shot("music-$name-home"); sing(); val page = the<NowPage>(); val list = the<Chooser>()
        until("them") { behind() in listOf("20", "22") }; assertTrue(page.bare); assertTrue(moved()); wait(600); shot("music-$name")
        val was = behind(); looper.idleFor(Duration.ofSeconds(20)); until("another") { behind() != was && behind() in listOf("20", "22") }
        leave(); assertFalse(resting()); assertTrue(page.open && page.alone && page.bare); shot("music-$name-alone")
        key(up); assertTrue(page.listing); assertFalse(page.alone); assertFalse(moved()); wait(400); shot("music-$name-next"); key(back); assertTrue(moved())
        leave(); assertTrue(page.alone); key(back); until("asked") { list.open && list.kind == "who" }; assertFalse(page.open); assertFalse(moved())
        key(ok); until("theirs") { !list.open }; wait(400); shot("music-$name-back"); leave(); assertTrue("it's the screensaver from the home screen", resting())
    }
    @Test fun `a song's page stays up in Focus`() = anywhere(Skin.FOCUS, "focus")
    @Test fun `a song's page stays up in Gallery`() = anywhere(Skin.GALLERY, "gallery")

    // Two people on one profile.

    @Test fun `somebody's own playlist can be played from the other's account, though only they can see it`() {
        both(); home(); at(2); assertEquals("Running", the<Headline>().let { Hub.shelves[Hub.MUSIC][2].cards[0].title }); val list = the<Chooser>()
        key(ok, holdMs = 700); until("his") { if (list.picked?.label != "Play from Ben's Spotify") key(down); list.picked?.label == "Play from Ben's Spotify" }; key(ok)
        playing("Low Sun"); assertEquals("ben", ma.starters.last()); assertEquals("Ben's music \u00b7 Running", music.here()!!.whose); until("all of it") { there() == listOf("Low Sun", "Harbour Lights", "The Long Way Home", "Weather Station", "Salt", "Small Hours") }; assertTrue(ma.starters.all { it == "ben" })
        // It's still hers, and looking inside it is still up to her.
        assertEquals("Alex's Spotify", Hub.shelves[Hub.MUSIC][0].cards.take(2).single { it.title == "Running" }.source)
        key(ok); assertEquals("Running", page.tune!!.title); until("songs") { rows().size == 6 }; key(down); key(ok); assertEquals("whose", list.kind); until("Ben") { if (list.picked?.label != "Ben's Spotify") key(up); list.picked?.label == "Ben's Spotify" }; key(ok); assertFalse(list.open); shot("two-list-his")
        key(up); key(right, right); key(down, down); assertEquals("The Long Way Home", page.picked!!.title); key(ok); playing("The Long Way Home"); assertEquals("ben", ma.starters.last()); until("the rest") { there() == listOf("The Long Way Home", "Weather Station", "Salt", "Small Hours") }
    }

    @Test fun `the radio of somebody's own playlist is looked up by them, whoever's account plays it`() {
        both(); home(); at(2); hold("view"); key(ok); assertEquals("Running radio", page.tune!!.title); until("songs") { rows().size == 6 }
        key(down); key(ok); val list = the<Chooser>(); assertEquals("whose", list.kind); until("Ben") { if (list.picked?.label != "Ben's Spotify") key(up); list.picked?.label == "Ben's Spotify" }; key(ok); key(up)
        ma.starters.clear(); ma.asked.clear(); key(right, ok); until("it") { ma.starters.size == 2 && there().size == 6 }; assertTrue(ma.starters.all { it == "ben" }); assertTrue(ma.asked.none { it.startsWith("player_queues/play_media") && "radio_playlist" in it })
        assertEquals("Ben's music \u00b7 Running radio", music.here()!!.whose)
    }

    private fun both() {
        Thread { music.join(ma.url, "ben", "alex", "right", "") }.apply { start(); join(5_000) }
        until("both") { music.up && Hub.shelves[Hub.MUSIC].size == 5 }
    }
    private fun at(shelf: Int) { key(up, up, up, up, up, up); if (of<HomeNav>(a, "nav").focus.zone != Zone.TABS) key(down); key(down); repeat(shelf) { key(down) } }

    @Test fun `two people on one profile each have their own, and the last played is everybody's`() {
        both()
        val rows = Hub.shelves[Hub.MUSIC]
        assertEquals(listOf("", "Ben's playlists", "Alex's playlists", "Ben's albums", "Alex's albums"), rows.map { it.title })
        assertEquals(listOf("Liked Songs", "Running", "Summer BBQ", "Slow Weather"), rows[0].cards.take(4).map { it.title }); assertEquals(listOf("Ben's Spotify", "Alex's Spotify"), rows[0].cards.take(2).map { it.source }); assertEquals("what both have played is there once", 1, rows[0].cards.count { it.title == "Slow Weather" })
        assertEquals("the same record is a card for each", 2, (rows[3].cards + rows[4].cards).filter { it.title == "Slow Weather" }.map { it.id }.distinct().size)
        home(); shot("two-tab"); key(down, down); shot("two-hers")
        // Hers is hers, whoever's line it is.
        key(play); playing("Low Sun"); assertEquals(listOf("alex"), ma.starters.toList()); assertEquals("Alex's music \u00b7 Running", music.here()!!.whose); assertEquals("Ben", music.here()!!.who?.name)
        key(ok); shot("two-now"); key(back)
        // It's still all there with nobody answering, and gone when she has.
        val f = dev.sysmoon.harbour.link.MusicLink(Hub.app); f.restore(); until("kept") { f.javaClass.getDeclaredField("shelves").apply { isAccessible = true }.get(f).let { (it as Map<*, *>).size >= 2 } }
        music.leave("ben", "u-alex"); until("only his") { Hub.shelves[Hub.MUSIC].map { it.title } == listOf("", "Playlists", "Albums") }; assertFalse(File(Hub.app.filesDir, "music.u_alex.json").exists())
    }

    @Test fun `hers is looked for apart from the films, and never keeps them waiting`() {
        both(); Hub.prefs.edit().putString("music.last.ben", "u-alex").commit(); ma.late = 2_500; ma.asker.clear(); home(); val b = seek("low")
        until("songs") { b.group("Songs")?.contains("Low Sun") == true }; assertEquals("Alex's Spotify", b.cards.first { it.title == "Low Sun" }.source)
        fun busy(on: java.util.concurrent.ExecutorService) = (on as java.util.concurrent.ThreadPoolExecutor).activeCount
        until("playlists are being looked for") { ma.asker.count { it == "alex music/search" } == 3 }; assertEquals(1, busy(Hub.records)); assertEquals(0, busy(Hub.pages))
        until("they're here") { b.group("Playlists")?.takeLast(2) == listOf("Low Light", "Slow Sunday") }; assertTrue(b.groups().first { it.first == "Playlists" }.second.takeLast(2).all { it.source == "Alex's Spotify" })
    }

    @Test fun `whose account is a choice, and a busy one says so`() {
        both(); ma.put(ma.kitchen, ma.liked, "ben"); until("heard of") { music.house()?.let { it.lead == "kitchen" && it.on } == true }
        home(); at(3); key(ok); assertEquals("Slow Weather", page.tune!!.title); until("songs") { rows().size == 9 }; shot("two-record-busy")
        // He's busy in the kitchen, so hers comes first.
        key(ok); val q = the<Question>(); assertTrue(q.open); shot("two-ask"); assertEquals("Ben's Spotify is playing in the kitchen", of<String>(q, "title"))
        key(ok); playing("Paper Lanterns"); assertEquals("alex", ma.starters.last()); assertEquals("playing", ma.kitchen.state); assertEquals("and this page is hers now", "u-alex", page.tune!!.whose)
        key(back); shot("two-record-hers"); key(down); assertFalse(q.open); key(ok); val list = the<Chooser>(); assertEquals("whose", list.kind); assertEquals("Alex's Spotify", list.picked!!.label); assertEquals("Playing here", list.picked!!.note); shot("two-whose")
        key(up); assertEquals("Playing in the kitchen", list.picked!!.note); key(ok); assertFalse(list.open); assertEquals("u-ben", page.tune!!.whose)
        // From the list that holding OK brings up, too.
        key(back); key(ok, holdMs = 700); until("hers") { if (list.picked?.label != "Play from Alex's Spotify") key(down); list.picked?.label == "Play from Alex's Spotify" }; shot("two-hold"); ma.starters.clear(); key(ok); until("again") { ma.starters.toList() == listOf("alex") }
        // With both busy there's only the one to take over, or to leave.
        music.stop(); until("quiet") { music.here() == null }; ma.put(ma.hall, ma.running, "alex"); wait(300)
        key(play); assertTrue(q.open); assertEquals(listOf("Play Slow Weather here instead", "Play it in both rooms", "Leave the kitchen alone"), of<List<Question.Answer>>(q, "answers").map { it.what }); key(back)
    }

    @Test fun `an account that's busy on a phone says so, going by Home Assistant`() {
        val house = PretendHouse(); val ha = StandIn { house.answer(it) }
        try {
            house.put("media_player.spotifyplus_ben", "playing", """{"friendly_name":"SpotifyPlus Ben","source":"iPhone","sp_user_display_name":"Ben"}""")
            house.put("light.den", "on")
            Hub.prefs.edit().putString("ha.url", ha.url).putString("ha.token", "ha-token").putString("ha.chips", "light.den").commit(); Hub.house.restart()
            both(); home(); until("heard of it") { Hub.house.accounts.size == 1 }
            key(play); val q = the<Question>(); assertTrue(q.open); assertEquals("Ben's Spotify is playing on iPhone", of<String>(q, "title")); shot("two-phone")
            assertEquals(listOf("Play it from Alex's Spotify", "Play Liked Songs here instead", "Leave iPhone alone"), of<List<Question.Answer>>(q, "answers").map { it.what }); assertEquals("iPhone carries on", of<List<Question.Answer>>(q, "answers")[0].then)
            key(down, ok); playing("Paper Lanterns"); assertEquals(listOf("ben"), ma.starters.toList()); assertTrue("there's nothing to stop but the phone, and that does it by itself", ma.asked.none { "cmd/stop" in it })
            music.stop(); until("quiet") { music.here() == null }
            // It's this TV that's playing it, as far as Spotify knows, or nothing is.
            house.put("media_player.spotifyplus_ben", "playing", """{"friendly_name":"SpotifyPlus Ben","source":"Music Assistant Playback","sp_user_display_name":"Ben"}"""); until("told") { Hub.house.accounts[0].elsewhere == null }
            key(play); assertFalse(q.open); begun()
            // Home Assistant only knows of his. Hers could be on her phone, so nothing is said of it.
            at(3); repeat(2) { if (of<HomeNav>(a, "nav").shelf < 3) key(down) }; key(ok); assertEquals("Slow Weather", page.tune!!.title); until("songs") { rows().size == 9 }; val list = the<Chooser>(); key(down); key(ok); assertEquals("whose", list.kind); assertEquals("Ben's Spotify", list.picked!!.label); assertEquals("Playing here", list.picked!!.note)
            key(down); assertEquals("Alex's Spotify", list.picked!!.label); assertEquals("", list.picked!!.note); shot("two-unsaid"); key(back)
            // It's stopped as soon as they've said so, however long that takes to get round to everybody.
            ma.slow = 1_500; music.stop(); until("quiet again") { music.here() == null }; key(ok); assertEquals("Ben's Spotify", list.picked!!.label); assertEquals("Not in use", list.picked!!.note); ma.slow = 0
        } finally { Hub.prefs.edit().remove("ha.url").remove("ha.chips").commit(); Hub.house.restart(); ha.close() }
    }

    @Test fun `accounts that everybody can see aren't there twice, and one that nobody owns is said to be`() {
        ma.shared = true; both()
        val rows = Hub.shelves[Hub.MUSIC]
        assertEquals("each only has their own", listOf("Running"), rows[2].cards.map { it.title }); assertTrue(rows[1].cards.none { it.title == "Running" }); assertEquals("", music.trouble)
        ma.owned = false; music.restart(); until("said") { "Set an owner for each Spotify account" in music.trouble }
        ma.gone = "alex"; ma.owned = true; music.restart(); until("signed out") { music.trouble == "Sign Alex in to Music Assistant again" }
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
