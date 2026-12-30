package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import dev.sysmoon.harbour.bg.Director
import dev.sysmoon.harbour.core.Scene
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.setup.SetupServer
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/** Your own photos, from the phone page to the resting screen, against a stand-in for Immich that is as strict as the real one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ImmichTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val calls = CopyOnWriteArrayList<String>()
    private val servers = ArrayList<StandIn>()
    private lateinit var setup: SetupServer
    private var key = ""
    private var allowed = setOf("asset.read", "asset.view", "album.read", "person.read", "memory.read")
    private var version = """{"major":4,"minor":0,"patch":1}"""

    private fun id(n: Int) = "00000000-0000-4000-8000-%012d".format(n)
    private val coast = id(900)
    private val nell = id(901)
    private val big = id(905)
    private var many = 320

    /** Odd photos are upright. HARBOUR_SCENE is a picture to cut them from. */
    private val pictures = List(2) { n ->
        val (w, h) = if (n == 1) 1080 to 1440 else 1920 to 1440
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val scene = System.getenv("HARBOUR_SCENE")?.let { BitmapFactory.decodeFile(it) }
        if (scene != null) { val s = h / scene.height.toFloat(); c.scale(s, s); c.drawBitmap(scene, -(scene.width - w / s) / 2, 0f, null) }
        else c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.BLUE, Color.YELLOW, Shader.TileMode.CLAMP) })
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun asset(n: Int, taken: String = "2019-08-14") = """{"id":"${id(n)}","type":"IMAGE","localDateTime":"${taken}T10:00:00.000Z","width":${if (n % 2 == 1) 3024 else 4032},"height":${if (n % 2 == 1) 4032 else 3024},
        "visibility":"timeline","isTrashed":false,"isArchived":false,"isOffline":false,"exifInfo":{"city":"Coast","country":"United Kingdom"}}"""

    private fun immich() = StandIn { a ->
        calls += "${a.method} ${a.path}?${a.query} ${a.body}"
        fun need(permission: String, answer: () -> Answer) = when {
            a.headers["x-api-key"] != "secret-key" -> Answer(401, """{"message":"Invalid API key"}""")
            permission !in allowed -> Answer(403, """{"message":"Missing required permission: $permission"}""")
            else -> answer()
        }
        when {
            a.path == "/api/server/version" -> Answer(200, version)
            a.path == "/api/albums" -> need("album.read") { Answer(200, if (a.query.isEmpty()) """[{"id":"$coast","albumName":"Coast 2019","assetCount":212},{"id":"${id(902)}","albumName":"Empty","assetCount":0}]""" else "[]") }
            a.path == "/api/people" -> need("person.read") { Answer(200, """{"people":[{"id":"$nell","name":"Nell"},{"id":"${id(903)}","name":""},{"id":"${id(904)}","name":null}],"total":3,"hidden":0}""") }
            a.path == "/api/memories" -> need("memory.read") { Answer(200, """[{"type":"on_this_day","data":{"year":2021},"assets":[${asset(1, LocalDate.now().minusYears(5).toString())}]}]""") }
            a.path == "/api/search/random" -> need("asset.read") {
                val o = JSONObject(a.body)
                val f = o.optJSONObject("filter")
                val old = listOf("albumIds", "personIds", "isFavorite", "type", "visibility").any(o::has)
                when {
                    f != null && (old || version.contains("\"major\":2")) -> Answer(400, "{}")
                    o.getInt("size") > 1000 -> Answer(400, "{}")
                    big in a.body -> Answer(200, (1000 until 1000 + many).shuffled().joinToString(",", "[", "]") { asset(it) })
                    coast in a.body -> Answer(200, "[${(10..15).joinToString(",") { asset(it) }}]")
                    nell in a.body -> Answer(200, "[${(20..22).joinToString(",") { asset(it) }}]")
                    o.length() == 1 -> Answer(200, "[${asset(2)}]")
                    else -> Answer(200, "[]")
                }
            }
            a.path.endsWith("/thumbnail") -> need("asset.view") { Answer(200, file = pictures[a.path.substringBeforeLast('/').last().digitToInt() % 2]) }
            else -> Answer(404)
        }
    }.also { servers += it }.url

    private fun page(path: String, body: JSONObject? = null): JSONObject {
        val c = URL("http://127.0.0.1:${SetupServer.PORT}$path").openConnection() as HttpURLConnection
        c.setRequestProperty("X-Key", key)
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
        return JSONObject((if (c.responseCode < 400) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) })
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + calls.joinToString("\n") + "\n" + Hub.prefs.getString("bg.note.OWN", ""))
    }

    private fun own() = Hub.backdrops.ready.filter { it.kind == SceneKind.OWN }
    private fun files() = File(Hub.app.noBackupFilesDir, "backdrops").list().orEmpty().filter { ".own" in it }
    private fun choose(vararg picks: String) = page("/api/photos", JSONObject().put("picks", JSONArray(picks.toList())))

    @Before fun open() {
        Later.start(looper)
        // The test framework can't load its decoder for the first time from a background thread.
        val file = File(Hub.app.cacheDir, "warm.jpg").apply { writeBytes(pictures[0]) }
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)).recycle()
        Hub.prefs.edit().putString("bg.mode", "PLAIN").commit()
        Hub.gate.hold("setup")
        setup = SetupServer(Hub.app).also { it.start() }
        until("page up") { runCatching { page("/api/state").has("error") }.getOrDefault(false) }
        key = page("/api/unlock", JSONObject().put("pin", setup.pin)).getString("key")
    }

    @After fun close() {
        page("/api/immich/forget", JSONObject())
        setup.stop(); servers.forEach(StandIn::close); Hub.gate.release("setup")
    }

    @Test fun `where the face matcher is`() {
        val matcher = StandIn { x -> if (x.path == "/ping") Answer(200, "pong") else Answer(404) }.also { servers += it }
        assertEquals("", page("/api/state").getJSONObject("immich").getString("faces"))
        assertEquals(matcher.url, page("/api/faces", JSONObject().put("url", matcher.url.removePrefix("http://") + "/ping")).getJSONObject("immich").getString("faces"))
        // A wrong one is said now, and what there was is kept.
        assertTrue("face matcher" in page("/api/faces", JSONObject().put("url", StandIn { Answer(200, "<html>Immich</html>") }.also { servers += it }.url)).getString("error"))
        assertTrue("nothing answered" in page("/api/faces", JSONObject().put("url", "127.0.0.1:9")).getString("error"))
        assertEquals(matcher.url, Hub.silo.player.faces); assertEquals("", page("/api/faces", JSONObject().put("url", " ")).getJSONObject("immich").getString("faces")); assertEquals("", Hub.silo.player.faces)
    }

    @Test fun `a key for TMDB`() {
        val good = "0123456789abcdef0123456789abcdef"; val long = "a.b_c.".padEnd(60, 'x')
        dev.sysmoon.harbour.core.Fame.API = StandIn { x -> if (x.path == "/3/configuration" && (x.query == "api_key=$good" || x.headers["authorization"] == "Bearer $long")) Answer(200, "{}") else Answer(401, "{}") }.also { servers += it }.url + "/3"
        fun put(key: String) = page("/api/tmdb", JSONObject().put("key", key))
        try {
            assertFalse(page("/api/state").getJSONObject("silo").getBoolean("tmdb")); assertTrue("look like TMDB" in put("hello").getString("error")); assertTrue("doesn't know that one" in put("f".repeat(32)).getString("error")); assertEquals("", Hub.silo.player.tmdb)
            put(" $good ").let { assertTrue(it.getJSONObject("silo").getBoolean("tmdb")); assertFalse("it's never sent back", good in it.toString()) }; assertEquals(good, Hub.silo.player.tmdb)
            put(long); assertEquals(long, Hub.silo.player.tmdb); put("f".repeat(32)); assertEquals("what there was is kept", long, Hub.silo.player.tmdb); assertFalse(put("").getJSONObject("silo").getBoolean("tmdb")); assertEquals("", Hub.silo.player.tmdb)
        } finally { dev.sysmoon.harbour.core.Fame.API = "https://api.themoviedb.org/3"; Hub.prefs.edit().remove("tmdb.key").commit() }
    }

    @Test fun `from an address and a key to photos on the TV, and off again`() {
        val url = immich()
        assertTrue("refused" in page("/api/immich", JSONObject().put("url", url).put("key", "wrong")).getString("error"))
        val found = page("/api/immich", JSONObject().put("url", "$url/photos").put("key", "secret-key"))
        assertEquals("empty albums are left out", listOf("Coast 2019"), found.getJSONArray("albums").let { a -> List(a.length()) { a.getJSONObject(it).getString("name") } })
        assertEquals("only people with names", 1, found.getJSONArray("people").length())
        assertEquals(0, found.getJSONArray("missing").length())

        choose("today", "album:$coast", "person:$nell", "album:../../users")
        until("photos from all three") { own().size == 10 }
        assertEquals("each pick is asked for by itself", 2, calls.count { "/search/random" in it && "\"filter\"" in it })
        assertTrue("the screen-sized copy, not the original", calls.filter { "/assets/" in it }.all { "size=preview" in it })
        val state = page("/api/state")
        assertFalse("the key never goes back to the page", "secret-key" in state.toString())
        page("/api/immich/look", JSONObject()).let { assertEquals("and it isn't wanted again to change what's chosen", found.toString(), it.toString()) }
        assertEquals(10, state.getJSONObject("immich").getInt("photos"))

        choose("person:$nell")
        assertTrue("unpicked photos go at once", own().all { it.url in (20..22).map { n -> "immich:${id(n)}" } })
        until("only the new choice") { own().size == 3 && files().size == 3 }

        page("/api/immich/forget", JSONObject())
        assertEquals(emptyList<Scene>(), own()); assertEquals(emptyList<String>(), files())
        assertFalse(Hub.immich.connected)
        assertTrue("nor is there anything to look at", page("/api/immich/look", JSONObject()).has("error")); assertFalse(Hub.immich.connected)
    }

    @Test fun `the ones that have been shown make way for others the next day`() {
        page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        choose("album:$big"); until("as many as it keeps") { own().size == 300 && !Hub.prefs.getLong("bg.drawn.OWN", 0).equals(0L) }
        val before = own().toSet(); val shown = List(15) { Hub.backdrops.rotation.next(own(), SceneKind.OWN)!! }.toSet()
        assertEquals(15, shown.size)
        // Today has to be over with first. It's noted down just after the last of the files has gone.
        fun tomorrow() { until("today is done") { Hub.prefs.getLong("bg.drawn.OWN", 0) > 1 }; calls.clear(); Hub.prefs.edit().putLong("bg.drawn.OWN", 1).commit(); Hub.backdrops.askAgain(); Hub.backdrops.refill({ false }) }
        tomorrow(); until("the new ones") { own().none { it in shown } && own().size == 300 }
        assertEquals("the rest are not fetched again", 15, calls.count { "/thumbnail" in it }); until("their files have gone too") { files().size == 300 }
        assertEquals(15, (own() - before).size)
        // Most of the album is deleted, so it is off the TV too.
        many = 100; tomorrow(); until("only what is left") { own().size in 1..100 && files().size == own().size }
        until("all that is left") { own().size == 100 }
        page("/api/immich/forget", JSONObject()); assertEquals("nor any trace of them", emptyList<String>(), Hub.backdrops.rotation.seen().keys.filter { it.endsWith(".own") })
    }

    @Test fun `choices made just as the last photo lands are still answered`() {
        page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        fun wait(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 20_000_000_000; while (!ok()) { if (System.nanoTime() > end) throw AssertionError("Never happened: $what"); looper.idleFor(Duration.ofMillis(1)) } }
        repeat((System.getenv("HARBOUR_TIMES") ?: "12").toInt()) {
            choose("album:$coast"); wait("the album, time $it") { own().size == 6 }
            choose("person:$nell"); wait("the person, time $it") { own().size == 3 && own().all { p -> p.url in (20..22).map { n -> "immich:${id(n)}" } } }
        }
    }

    @Test fun `immich 2 is asked in its own form, and missing permissions are named`() {
        version = """{"major":2,"minor":7,"patch":5}"""
        allowed = setOf("asset.read", "asset.view", "album.read")
        val found = page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        assertEquals("""["person.read","memory.read"]""", found.getJSONArray("missing").toString())
        choose("today", "album:$coast")
        until("the album still arrives without the memories") { own().size == 6 }
        assertTrue(calls.any { "/search/random" in it && "\"albumIds\":[\"$coast\"]" in it })
        allowed = setOf("asset.read", "album.read")
        choose("album:$coast")
        until("said on the page") { "permission" in page("/api/state").getJSONObject("immich").getString("note") }
    }

    @Test fun `the key goes nowhere but the address it was given for`() {
        val elsewhere = StandIn { a -> calls += "ELSEWHERE ${a.headers["x-api-key"]}"; Answer(200, version) }.also { servers += it }
        val sly = StandIn { Answer(302, location = elsewhere.url + "/api/server/version") }.also { servers += it }
        assertTrue(page("/api/immich", JSONObject().put("url", sly.url).put("key", "secret-key")).has("error"))
        page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        assertTrue("a saved key is not lent to a new address", "API key" in page("/api/immich", JSONObject().put("url", elsewhere.url).put("key", "")).getString("error"))
        assertEquals(emptyList<String>(), calls.filter { "ELSEWHERE" in it })
    }

    @Test fun `choosing plain takes the picture down`() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val director = HomeActivity::class.java.getDeclaredField("director").apply { isAccessible = true }.get(c.get()) as Director
        val still = Director::class.java.getDeclaredField("still").apply { isAccessible = true }
        c.pause()
        still.set(director, Scene("http://x/a.jpg", SceneKind.PHOTO, "Skye", "Someone"))
        c.resume()
        until("plain") { still.get(director) == null }
        c.pause().stop().destroy()
    }

    @Test fun `resting shows your photos and waking puts them away`() {
        page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        choose("today", "album:$coast")
        until("photos") { own().size == 7 }
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        val director = HomeActivity::class.java.getDeclaredField("director").apply { isAccessible = true }.get(a) as Director
        fun showing() = (Director::class.java.getDeclaredField("still").apply { isAccessible = true }.get(director) as Scene?)
        looper.idleFor(Duration.ofSeconds(30)); Thread.sleep(300); looper.idle()
        assertEquals("never behind the menus", null, showing())
        looper.idleFor(Duration.ofMinutes(4))
        val root = a.window.decorView
        val seen = HashSet<Int>()
        until("an upright and a wide one") {
            // Long enough for one change, with real time for the picture to be made ready.
            looper.idleFor(Duration.ofSeconds(20)); Thread.sleep(500); looper.idleFor(Duration.ofSeconds(2))
            val n = showing()?.takeIf { it.kind == SceneKind.OWN }?.url?.last()?.digitToInt() ?: return@until false
            if (seen.add(n % 2)) shot(root, if (n % 2 == 1) "rest-upright" else "rest-wide")
            seen.size == 2
        }
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, 0))
        until("put away") { showing() == null }
        c.pause().stop().destroy()
    }

    @Test fun `left and right go through your photos, and back ends it`() {
        page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        choose("today", "album:$coast")
        until("photos") { own().size == 7 }
        fun Any.shown(): String? = (Director::class.java.getDeclaredField("still").apply { isAccessible = true }.get(this) as Scene?)?.takeIf { it.kind == SceneKind.OWN }?.key
        fun key(to: (KeyEvent) -> Unit, code: Int) { val t = android.os.SystemClock.uptimeMillis(); to(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); to(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0)) }
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        val home = HomeActivity::class.java.getDeclaredField("director").apply { isAccessible = true }.get(a)
        fun resting() = HomeActivity::class.java.getDeclaredField("resting").apply { isAccessible = true }.getBoolean(a)
        val left = KeyEvent.KEYCODE_DPAD_LEFT; val right = KeyEvent.KEYCODE_DPAD_RIGHT
        looper.idleFor(Duration.ofMinutes(4)); until("resting on one") { home.shown() != null }
        // They changed by themselves meanwhile, faster than any TV could open them.
        repeat(5) { Thread.sleep(100); looper.idle() }
        val first = home.shown()
        fun Any.moving(): Any? = Director::class.java.getDeclaredField("view").apply { isAccessible = true }.get(this).let { v -> v.javaClass.getDeclaredField("still").apply { isAccessible = true }.get(v) }.let { s -> s.javaClass.getDeclaredField("drift").apply { isAccessible = true }.get(s) }
        assertTrue(home.moving() != null)
        fun latest(): Any? = Director::class.java.getDeclaredField("drift").apply { isAccessible = true }.get(null)
        key(a::dispatchKeyEvent, right); until("the next one") { home.shown().let { it != null && it != first } }
        val second = home.shown()
        key(a::dispatchKeyEvent, left); until("and back again") { home.shown() == first }
        key(a::dispatchKeyEvent, right); until("the same way round") { home.shown() == second }
        repeat(2) { key(a::dispatchKeyEvent, left) }; until("one from before the first") { home.shown().let { it != null && it != first && it != second } }
        assertTrue(resting())
        key(a::dispatchKeyEvent, KeyEvent.KEYCODE_VOLUME_DOWN); assertTrue("nor does turning the sound down end it", resting())
        // The TV's own screensaver takes over from the one that was up.
        val last = home.shown(); val move = latest()
        c.pause()
        val dream = Robolectric.buildService(dev.sysmoon.harbour.bg.Screensaver::class.java).create().get()
        val saver = Director(dev.sysmoon.harbour.bg.Backdrop(a), Hub.backdrops, Hub.gate) { _, _, _, _ -> }.also { it.rest(true); it.start() }
        dev.sysmoon.harbour.bg.Screensaver::class.java.getDeclaredField("director").apply { isAccessible = true }.set(dream, saver)
        until("the same photo") { saver.shown() != null }; assertEquals(last, saver.shown()); assertEquals("moving on from where it was", move, saver.moving())
        key({ assertTrue(dream.dispatchKeyEvent(it)) }, right); until("which can be gone through too") { saver.shown().let { it != null && it != last } }
        assertFalse("the sound is the TV's", dream.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
        assertFalse("and Play is for what is paused underneath", dream.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
        key({ assertTrue("nothing underneath hears of it", dream.dispatchKeyEvent(it)) }, KeyEvent.KEYCODE_BACK)
        saver.stop()
        c.resume(); assertTrue(resting())
        key(a::dispatchKeyEvent, KeyEvent.KEYCODE_BACK); looper.idle(); assertFalse(resting())
        c.pause().stop().destroy()
    }

    @Test fun `upright photos take turns at either side, and the clock has the other`() {
        page("/api/immich", JSONObject().put("url", immich()).put("key", "secret-key"))
        choose("today", "album:$coast")
        until("photos") { own().size == 7 }
        class Told(val scene: Scene, val frame: dev.sysmoon.harbour.core.Frame?, val right: Boolean, val ms: Int)
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        dev.sysmoon.harbour.ui.Kit.load(a)
        fun saver(told: ArrayList<Told>): Director {
            val behind = dev.sysmoon.harbour.bg.Backdrop(a); a.setContentView(behind); looper.idle()
            return Director(behind, Hub.backdrops, Hub.gate) { s, f, r, ms -> if (s != null) told += Told(s, f, r, ms) }.also { it.rest(true); it.start() }
        }
        val told = ArrayList<Told>()
        val one = saver(told)
        until("the first") { told.size == 1 }
        assertEquals("nothing to cross over from", 0, told[0].ms)
        while (told.size < 12) { val n = told.size; looper.idleFor(Duration.ofSeconds(1)); one.flip(1); until("photo ${n + 1}") { told.size > n } }
        for (t in told) assertEquals("odd ones are upright", t.scene.url.last().digitToInt() % 2 == 1, t.frame != null)
        val framed = told.filter { it.frame != null }
        assertTrue(framed.size in 3..11)
        for ((x, y) in framed.zipWithNext()) assertEquals("each on the other side from the last", x.frame!!.left, !y.frame!!.left)
        for (t in framed) assertEquals("the clock where the photo isn't", t.frame!!.left, t.right)
        for ((x, y) in told.zipWithNext()) if (y.frame == null) assertEquals("a wide one leaves the clock alone", x.right, y.right)
        assertTrue("quicker when asked for", told.drop(1).all { it.ms == dev.sysmoon.harbour.bg.Sheet.QUICK })
        // Left by itself, it takes its time.
        val n = told.size
        until("the next by itself") { Thread.sleep(20); told.size > n }
        assertEquals(dev.sysmoon.harbour.bg.Sheet.SLIDE, told[n].ms)
        // Another screen takes over the photo that is up, where it is.
        one.stop()
        val last = told.last(); val more = ArrayList<Told>()
        val two = saver(more)
        until("the same one") { more.size == 1 }
        assertEquals(last.scene, more[0].scene); assertEquals(last.frame, more[0].frame); assertEquals(last.right, more[0].right); assertEquals(0, more[0].ms)
        two.stop()
    }

    /** Glass remembers what was last behind it, and that may have been another test's picture. */
    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(view: View, name: String) {
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(3) { view.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(500)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

}
