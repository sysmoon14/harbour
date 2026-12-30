package dev.sysmoon.harbour

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Sealed
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.setup.Courier
import dev.sysmoon.harbour.setup.ShellProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBinder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** What changed after the first evening with it: lettering, faces, channel badges, choosing apps, and a second TV. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class SecondVersionTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<Asked>()
    private lateinit var web: StandIn
    private val key = "00112233445566778899aabbccddeeff"
    private var approved = false

    private fun png(w: Int, h: Int, draw: Canvas.() -> Unit): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).draw()
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
    private fun words(text: String, colour: Int, w: Int, h: Int, size: Float) = png(w, h) { drawText(text, 60f, h - 70f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour; textSize = size; isFakeBoldText = true }) }

    @Before fun open() {
        // The test framework can't load its decoder for the first time from a background thread.
        val file = File(Hub.app.cacheDir, "warm.png").apply { writeBytes(png(2, 2) {}) }
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)).recycle()
        Later.start(looper)
        Hub.askWho = false
        Hub.prefs.edit().putString("bg.mode", "PLAIN").putString("ha.room", "").commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.art.trim(); Hub.art.retryFailed()
        for (kept in listOf("art", "ready")) File(Hub.app.cacheDir, kept).deleteRecursively()
        val pictures = mapOf(
            "/grinch.png" to words("the GRINCH", 0xFF7BC043.toInt(), 900, 260, 150f), "/bluey.png" to words("Bluey", 0xFF101820.toInt(), 700, 400, 220f),
            "/bbc.png" to png(600, 200) { for (i in 0..2) { drawRect(i * 200f + 10, 20f, i * 200f + 180, 180f, Paint().apply { color = Color.WHITE }); drawText("BBC"[i].toString(), i * 200f + 50, 145f, Paint().apply { color = Color.BLACK; textSize = 130f }) } },
            "/four.png" to words("4", 0xFF111111.toInt(), 300, 300, 260f),
            "/still.png" to png(640, 360) { drawColor(0xFF35506B.toInt()); drawCircle(420f, 130f, 90f, Paint().apply { color = 0xFFE8C08A.toInt() }) },
            "/nell.png" to png(256, 256) { drawColor(0xFFB85C8A.toInt()); drawCircle(128f, 110f, 50f, Paint().apply { color = 0xFFF6D7C3.toInt() }) },
        )
        web = StandIn { a ->
            asked += a
            val path = a.path.removePrefix("/api/v2")
            when {
                pictures[a.path] != null -> Answer(200, file = pictures[a.path])
                a.path.startsWith("/slow/") -> { Thread.sleep(300); Answer(200, file = pictures["/grinch.png"]) }
                a.path == "/moved.png" -> Answer(301, location = "/four.png")
                path == "/system/identity" -> Answer(200, """{"server_id":"srv-1"}""")
                path == "/auth/device/start" -> Answer(200, """{"device_code":"dev","user_code":"WXYZ-9876","verification_uri":"http://x","interval":1,"expires_in":60}""")
                path == "/auth/device/poll" -> Answer(200, if (approved) """{"status":"approved","tokens":{"access_token":"a2","refresh_token":"r2"}}""" else """{"status":"pending"}""")
                path == "/auth/device/approve" -> if (a.headers["authorization"] == "Bearer kitchen") { approved = true; Answer(200, """{"status":"approved"}""") } else Answer(401)
                path == "/profiles" -> Answer(200, """{"items":[{"id":"p1","name":"Ana Lee","has_pin":false},{"id":"p2","name":"Nell","has_pin":true,"avatar":"upload:r","avatar_url":"/nell.png?sig=1"},{"id":"p3","name":"Kids","has_pin":false,"avatar":"\uD83E\uDD96"}]}""")
                path.startsWith("/home/sections") -> Answer(200, """{"sections":[]}""")
                else -> Answer(404)
            }
        }
    }

    @After fun close() {
        web.close()
        Hub.prefs.edit().clear().commit()
        for (name in listOf("profiles" to emptyList<Profile>(), "profile" to null)) Hub.silo.javaClass.getDeclaredField(name.first).apply { isAccessible = true }.set(Hub.silo, name.second)
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what")
    }

    private fun HomeActivity.key(code: Int, holdMs: Long = 40) {
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK

    /** Glass remembers what was last behind it, and that may have been another test's picture. */
    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(view: View, name: String) {
        System.getenv("HARBOUR_SCENE")?.let { f ->
            fun find(v: View): Backdrop? = v as? Backdrop ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
            val b = BitmapFactory.decodeFile(f); find(view)!!.show(b, Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK))
        }
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        // Drawing asks for pictures, which arrive from other threads.
        repeat(6) { view.draw(Canvas(b)); Thread.sleep(150); looper.idleFor(Duration.ofMillis(500)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name-30.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun siloWith(people: String) {
        Hub.prefs.edit().putString("silo.url", web.url).putString("silo.refresh", "r").putString("silo.access", "kitchen").putString("silo.profiles", people).commit()
        Hub.silo.loadProfiles()
        until("profiles") { Hub.silo.profiles.size == 3 }
    }

    @Test fun `a card and its lettering want the same file at the same moment, and both get it`() {
        val cards = (1..3).map { Card("s$it", CardKind.TITLE, "Slow $it", "Silo", "", "", art = web.url + "/still.png", logo = web.url + "/slow/$it.png?sig=1", target = "s$it") }
        for (card in cards) { Hub.art.card(card); Hub.art.lettering(card) }
        until("every picture") { cards.all { Hub.art.card(it) != null && Hub.art.lettering(it) != null } }
        assertTrue("with its lettering on it", cards.all { Hub.art.card(it)!!.named })
        for (i in 1..3) assertEquals("fetched once", 1, asked.count { it.path == "/slow/$i.png" })
        assertEquals("one still between them", 1, asked.count { it.path == "/still.png" })
    }

    @Test fun `titles show their lettering, channels their badges, people their faces`() {
        siloWith("[]")
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        val root = a.window.decorView
        val grinch = Card("m1", CardKind.TITLE, "The Grinch", "Silo", "2018 \u00b7 1 h 6 min left", "[OK] Resume", art = web.url + "/still.png?sig=1", logo = web.url + "/grinch.png?sig=1", progress = .23f, target = "m1")
        val bluey = Card("e1", CardKind.TITLE, "Bluey", "Silo", "Series 3, episode 22", "[OK] Play", art = web.url + "/still.png", logo = web.url + "/bluey.png", target = "e1")
        val none = Card("m2", CardKind.TITLE, "No lettering here", "Silo", "2020", "[OK] Play", art = web.url + "/still.png", target = "m2")
        val broken = Card("m3", CardKind.TITLE, "Lettering that never comes", "Silo", "2021", "[OK] Play", art = web.url + "/still.png", logo = web.url + "/gone.png", target = "m3")
        Hub.put(Hub.CARRY_ON, listOf(grinch, bluey, none, broken), save = false)
        Hub.put(Hub.LIVE, LiveCards.on(Wired.cards("""[{"id":"1","name":"BBC One","logo":"${web.url}/bbc.png"},{"id":"2","name":"Channel 4","logo":"${web.url}/moved.png"},{"id":"3","name":"Film4","logo":null},{"id":"4","name":"Gone TV","logo":"${web.url}/gone.png"}]"""), mapOf("live:1" to LiveCards.Showing("The evening news and a long title after it", 0, 100, "", 0), "live:2" to LiveCards.Showing("A quiz", 60, 100, "", 0)), 70) { "21:30" } + LiveCards.links, save = false)
        until("every picture") { listOf(grinch, bluey, none, broken).all { Hub.art.card(it) != null } && listOf(grinch, bluey).all { Hub.art.lettering(it) != null } && !Hub.art.coming(broken) }
        shot(root, "v2-home")
        // Put together once, then only read back: without the still or the lettering to hand, both are still there.
        val ready = File(Hub.app.cacheDir, "ready")
        until("kept pictures") { ready.list().orEmpty().let { l -> l.count { it.endsWith(".named") } >= 4 && l.any { it.endsWith(".plain") } } }
        File(Hub.app.cacheDir, "art").deleteRecursively(); Hub.art.trim()
        until("pictures from last time") { listOf(grinch, bluey, none, broken).all { Hub.art.card(it) != null } && listOf(grinch, bluey).all { Hub.art.lettering(it) != null } }
        assertTrue("only the card that never finished is started again", File(Hub.app.cacheDir, "art").list().orEmpty().size <= 1)
        assertNotNull(Hub.art.lettering(grinch))
        assertTrue("the card says its own name", Hub.art.card(grinch)!!.named)
        assertFalse("no lettering, so the words stay", Hub.art.card(none)!!.named)
        assertFalse("a missing logo keeps the still and the words", Hub.art.card(broken)!!.named)
        assertFalse(Hub.art.coming(broken))
        val dark = Hub.art.lettering(bluey)!!.copy(Bitmap.Config.ARGB_8888, false)
        val seen = (0 until dark.width * dark.height).map { dark.getPixel(it % dark.width, it / dark.width) }.filter { Color.alpha(it) > 250 }
        assertTrue("black lettering turns white", seen.isNotEmpty() && seen.all { Color.red(it) > 200 })
        a.key(right); shot(root, "v2-bluey")
        a.key(right); a.key(right); shot(root, "v2-words")
        a.key(back); a.key(up); a.key(right); a.key(down)
        shot(root, "v2-live")
        val four = Hub.cards(Hub.LIVE)[1]
        assertNotNull("a badge that has moved is followed", Hub.art.card(four))
        val plate = Hub.art.card(four)!!.bitmap.copy(Bitmap.Config.ARGB_8888, false).getPixel(5, 5)
        assertTrue("a black badge gets a light plate", Color.red(plate) > 200)

        // Who's watching.
        a.key(up); a.key(up); a.key(ok)
        shot(root, "v2-who")
        assertNotNull(Hub.art.face(Hub.silo.profiles[1]))
        assertNull(Hub.art.face(Hub.silo.profiles[2])); assertEquals("\uD83E\uDD96", Hub.silo.profiles[2].emoji); assertEquals("AL", Hub.silo.profiles[0].initials)
        a.key(back); assertEquals("back changes nothing", "p1", Hub.silo.profile!!.id)
        a.key(ok); a.key(right); a.key(right); a.key(ok)
        assertEquals("p3", Hub.silo.profile!!.id)
        shot(root, "v2-nell")
        c.pause().stop().destroy()
    }

    private fun install(vararg names: String) {
        val pm = shadowOf(Hub.app.packageManager)
        for (n in names) {
            val at = ComponentName("app.${n.lowercase()}", "app.${n.lowercase()}.Main")
            pm.addOrUpdateActivity(ActivityInfo().apply { packageName = at.packageName; name = at.className; nonLocalizedLabel = n; exported = true
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = at.packageName; nonLocalizedLabel = n } })
            pm.addIntentFilterForActivity(at, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
    }

    /** A corner of the screen as it is now, without waiting for anything on it to go. */
    private fun seen(root: View, x: IntRange, y: IntRange): IntArray {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(5) { root.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(100)) }
        b.eraseColor(0)
        root.draw(Canvas(b))
        return IntArray(x.count() * y.count()).also { b.getPixels(it, 0, x.count(), x.first, y.first, x.count(), y.count()) }
    }

    @Test fun `what's just been said is never on top of the name of what they're on`() {
        install("Netflix", "Plex", "Silo", "YouTube")
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); val a = c.get(); val root = a.window.decorView
        Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false); Hub.apps.refresh(); until("apps") { Hub.cards(Hub.APPS).size == 5 }
        looper.idleFor(Duration.ofSeconds(1)); a.key(right); a.key(right); a.key(right); a.key(down)
        val toast = HomeActivity::class.java.getDeclaredField("toast").apply { isAccessible = true }.get(a) as dev.sysmoon.harbour.ui.Toast
        fun said() = toast.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(toast) as String
        a.key(ok, holdMs = 700); a.key(down); a.key(ok); assertEquals("Netflix removed", said())
        // On the home screen it's under the clock, where it always is.
        val under = seen(root, 1400..1823, 150..223)
        repeat(5) { a.key(right) }; a.key(ok); assertEquals("Netflix removed", said())
        val name = seen(root, 1400..1919, 156..200); val above = seen(root, 1400..1823, 62..140); assertEquals("still up", "Netflix removed", said()); assertEquals(1f, toast.alpha)
        looper.idleFor(Duration.ofSeconds(9)); assertEquals("", said())
        // As it is with nothing said. A message has a soft shadow, which is all that comes near it.
        val plain = seen(root, 1400..1919, 156..200); assertTrue("there's a name there", plain.count { Color.red(it) > 200 } > 200)
        fun off(now: IntArray) = now.indices.maxOf { i -> maxOf(kotlin.math.abs(Color.red(now[i]) - Color.red(plain[i])), kotlin.math.abs(Color.blue(now[i]) - Color.blue(plain[i]))) }
        assertTrue("and nothing was on top of it: ${off(name)}", off(name) < 40)
        assertFalse("it was over it instead", seen(root, 1400..1823, 62..140).contentEquals(above))
        a.key(back); assertFalse("and it was there before", seen(root, 1400..1823, 150..223).contentEquals(under))
        // Two lines of it have room too, and it goes back to its own place when the list closes.
        a.key(ok); toast.say("Scryer didn\u2019t answer. A film with a name that goes on for a good while longer than most isn\u2019t kept yet, so it\u2019s worth another go")
        off(seen(root, 1400..1919, 156..200)).let { assertTrue("nor two lines of it: $it", it < 40) }; shot(root, "v2-said"); a.key(back); assertFalse(toast.above)
        c.pause().stop().destroy()
    }

    @Test fun `apps are yours to choose and arrange`() {
        install("Netflix", "Plex", "Silo", "YouTube", "Zoom", "Iplayer", "Prime")
        fun row() = Hub.cards(Hub.APPS).map { it.title }
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        val root = a.window.decorView
        Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false)
        Hub.apps.refresh()
        until("apps") { row().size == 8 }
        assertEquals(listOf("Iplayer", "Netflix", "Plex", "Prime", "Silo", "YouTube", "Zoom", "Choose apps"), row())
        looper.idleFor(Duration.ofSeconds(1))
        a.key(right); a.key(right); a.key(right); a.key(down)

        // Hold OK, Move, two to the right, OK.
        a.key(ok, holdMs = 700)
        assertNull("holding never opens the app", shadowOf(a).nextStartedActivity)
        shot(root, "v2-app-menu")
        a.key(ok); a.key(right); a.key(right)
        shot(root, "v2-moving")
        a.key(up); a.key(ok)
        assertEquals(listOf("Netflix", "Plex", "Iplayer", "Prime", "Silo", "YouTube", "Zoom", "Choose apps"), row())
        assertNull(shadowOf(a).nextStartedActivity)
        a.key(ok)
        assertEquals("the highlight moved with it", "app.iplayer", shadowOf(a).nextStartedActivity.component!!.packageName)
        looper.idleFor(Duration.ofSeconds(1))

        // Hold OK, Take off this row.
        a.key(ok, holdMs = 700); a.key(down)
        // An app installed that moment doesn't change which one is meant.
        val row = Hub.cards(Hub.APPS)
        Hub.put(Hub.APPS, listOf(row[1]) + row, save = false)
        looper.idleFor(Duration.ofSeconds(2))
        a.key(ok)
        assertEquals(listOf("Netflix", "Plex", "Prime", "Silo", "YouTube", "Zoom", "Choose apps"), row())

        // The last card can't be passed, and opens the list, where the missing one waits at the end.
        repeat(9) { a.key(right) }
        a.key(ok)
        shot(root, "v2-choose")
        a.key(ok); a.key(down); a.key(right); a.key(ok)
        assertEquals("Netflix off, Iplayer back on at the end", listOf("Plex", "Prime", "Silo", "YouTube", "Zoom", "Iplayer", "Choose apps"), row())
        shot(root, "v2-chosen")
        a.key(back)
        assertNull(shadowOf(a).nextStartedActivity)
        assertEquals("kept for next time", "app:app.netflix", Hub.prefs.getString("apps.hidden", ""))
        c.pause().stop().destroy()
    }

    // The second TV.

    @Test fun `a new TV takes the settings and gets a sign-in of its own`() {
        Hub.prefs.edit().putString("ha.room", "Den").putString("ha.chips", "light.a").commit()
        Courier.receive(key)
        until("listening") { runCatching { Socket("127.0.0.1", Courier.PORT).close() }.isSuccess }
        // A stranger with the wrong key gets nothing, and doesn't spoil it.
        Socket("127.0.0.1", Courier.PORT).use { s -> runCatching { Sealed(s.getInputStream(), s.getOutputStream(), key.reversed(), true).run { send("""{"settings":{"ha.url":"http://evil"}}"""); receive() } } }
        assertNull(Hub.prefs.getString("ha.url", null))
        Socket("127.0.0.1", Courier.PORT).use { s ->
            val line = Sealed(s.getInputStream(), s.getOutputStream(), key, caller = true)
            line.send("""{"settings":{"ha.url":"http://ha","ha.token":"T","immich.url":"http://im","immich.key":"K","immich.picks":"favourites","faces.url":"http://im:3003","music.url":"http://127.0.0.1:9","music.voices":"{\"p3\":{\"token\":\"t\",\"user\":\"u\",\"name\":\"Nell\"}}","music.key":"its own","ha.room":"Kitchen","silo.refresh":"stolen"},"silo":"${web.url}","profile":"p3"}""")
            assertEquals("WXYZ-9876", JSONObject(line.receive()).getString("code"))
            approved = true
            line.send("""{"approved":true}""")
            assertEquals("Home Assistant, Immich, Music, Silo", JSONObject(line.receive()).getString("done"))
        }
        until("signed in as the same person") { Hub.silo.profile?.id == "p3" }
        assertEquals(listOf("http://ha", "T", "K", "http://im:3003", "Den", "r2"), listOf("ha.url", "ha.token", "immich.key", "faces.url", "ha.room", "silo.refresh").map { Hub.prefs.getString(it, "") })
        assertEquals("Copied: Home Assistant, Immich, Music, Silo", Courier.status)
        until("music for the same people") { Hub.music.known("p3").map { it.second } == listOf("Nell") }; assertFalse("each TV is a speaker of its own", Hub.prefs.getString("music.key", "") == "its own")
        assertFalse("one use only", runCatching { Socket("127.0.0.1", Courier.PORT).close() }.isSuccess)
    }

    @Test fun `the first TV sends them and approves the sign-in, but keeps its own`() {
        siloWith("[]")
        Hub.prefs.edit().putString("ha.url", "http://ha").putString("ha.token", "T").commit()
        var hello = ""
        val other = ServerSocket(Courier.PORT)
        val t = thread { other.accept().use { s ->
            val line = Sealed(s.getInputStream(), s.getOutputStream(), key, caller = false)
            hello = line.receive()
            line.send("""{"code":"WXYZ-9876"}""")
            assertTrue(JSONObject(line.receive()).getBoolean("approved"))
            line.send("""{"done":"Home Assistant, Silo"}""")
        } }
        assertEquals("Copied: Home Assistant, Silo", Courier.send("127.0.0.1", key))
        t.join(); other.close()
        assertTrue("\"ha.token\":\"T\"" in hello)
        assertFalse("its Silo sign-in stays put", "kitchen" in hello)
        assertEquals("""{"code":"WXYZ-9876"}""", asked.single { it.path.endsWith("/auth/device/approve") }.body)
        assertThrows(IllegalArgumentException::class.java) { Courier.send("8.8.8.8", key) }
    }

    @Test fun `with too many pictures kept, those nobody has wanted for longest go first`() {
        val ready = File(Hub.app.cacheDir, "ready")
        val art = Art(Hub.app)
        val card = Card("t", CardKind.TITLE, "The Grinch", "Silo", art = "${web.url}/still.png", logo = "${web.url}/grinch.png")
        until("a card made") { art.card(card) != null }
        until("and kept") { ready.list().orEmpty().any { it.endsWith(".named") } }
        val everyday = ready.listFiles()!!.single { it.name.endsWith(".named") }
        val lettering = art.lettering(card.logo)!!
        // Both are months old, and everything since is newer.
        val then = everyday.lastModified() / 1000 * 1000 - 90L * 24 * 3600_000
        everyday.setLastModified(then); lettering.setLastModified(then)
        repeat(600) { n -> File(ready, "$n.plain").apply { writeBytes(byteArrayOf(1)); setLastModified(then + 1000L * (n + 1)) } }
        // The TV has been off, and they are the first things anyone sees.
        art.trim(); until("the card again") { art.card(card) != null }
        assertEquals(lettering, art.lettering(card.logo))
        // One more than there's room for.
        assertNotNull(art.lettering("${web.url}/four.png"))
        assertFalse("the oldest has gone", File(ready, "0.plain").exists()); assertTrue("but not the newest", File(ready, "599.plain").exists())
        assertTrue("nor what is used every day", everyday.exists() && lettering.exists())
    }

    @Test fun `set-up over adb is for the shell only, and never gives a token back`() {
        Hub.prefs.edit().putString("ha.url", "http://ha").putString("ha.token", "SECRET").commit()
        val p = Robolectric.setupContentProvider(ShellProvider::class.java)
        ShadowBinder.setCallingUid(10_123)
        assertThrows(SecurityException::class.java) { p.call("status", null, null) }
        ShadowBinder.setCallingUid(2000)
        val state = p.call("do", "/api/state", null).getString("answer")!!
        assertEquals("http://ha", JSONObject(state).getJSONObject("house").getString("url")); assertFalse("SECRET" in state)
        p.call("do", """/api/room {"room":"The Den","chips":["light.a","bad id"]}""", null)
        assertEquals("The Den", Hub.prefs.getString("ha.room", ""))
        assertEquals("light.a", Hub.prefs.getString("ha.chips", ""))
        assertTrue("Failed" in p.call("send", "10.0.0.1", Bundle().apply { putString("key", "short") }).getString("answer")!!)
        ShadowBinder.reset()
    }
}
