package dev.sysmoon.harbour

import android.content.Intent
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
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Browse
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.Dock
import dev.sysmoon.harbour.ui.Doorstep
import dev.sysmoon.harbour.ui.LibraryPage
import dev.sysmoon.harbour.ui.Shade
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Silo's rows, who's watching, search, and what the house can say and do, against stand-ins. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class NightTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<Asked>()
    private lateinit var web: StandIn
    private lateinit var homeServer: StandIn
    private val house = PretendHouse().apply {
        put("light.lamp", "on", """{"friendly_name":"Den Lamp","brightness":102,"supported_color_modes":["brightness"]}""")
        put("climate.den", "auto", """{"friendly_name":"Den Heating","current_temperature":18.9,"temperature":16.0,"min_temp":5,"max_temp":28,"target_temp_step":0.5,"hvac_modes":["auto","heat","off"],"preset_modes":["none","boost"],"preset_mode":"none","hvac_action":"idle"}""")
        put("weather.home", "rainy", """{"friendly_name":"Home","temperature":7.6,"temperature_unit":"°C"}""")
    }
    @Volatile private var gone = false
    @Volatile private var people = """[{"id":"mum","name":"Mum","has_pin":true},{"id":"kids","name":"Kids","has_pin":false},{"id":"ana","name":"Ana Lee","has_pin":false}]"""
    /** Who Silo lets see the other pictures of a title, and what those are. */
    @Volatile private var main = "ana"
    private val others = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun other(name: String) = """{"type":"backdrop","url":"${web.url}/$name.png","language":"xx","width":1920,"height":1080,"rating":5}"""
    /** Whether the PIN proof has to be there for the locked profile, as on the real one. */
    private var slow = false

    private fun titles(who: String) = when (who) {
        "mum" -> listOf("A Frightening Film", "The Long Night")
        "kids" -> listOf("Bluey", "Paddington", "Paddington 2")
        else -> listOf("Paddington", "Quiet Hours", "River Road", "The Lighthouse Keeper", "Small Hours", "Harbour Lights", "North")
    }
    private fun item(t: String, more: String = "") = """{"content_id":"${t.lowercase().replace(' ', '-')}","type":"movie","title":"$t","year":2021,"runtime":96,"content_rating":"PG","genres":["Family","Adventure"],"backdrop_url":"/art/${t.length % 5}.png","overlay_summary":{"resolution":"${if (t.length % 2 == 0) "2160p" else "1080p"}","hdr":"${if (t.length % 2 == 0) "DV HDR10" else ""}","audio":"${if (t.length % 2 == 0) "Atmos" else "EAC3"}","audio_channels":"5.1"}$more}"""

    private fun paint(n: Int, w: Int = 640, h: Int = 360): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val hue = n * 67f
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.HSVToColor(floatArrayOf(hue % 360, .55f, .55f)), Color.HSVToColor(floatArrayOf((hue + 50) % 360, .7f, .2f)), Shader.TileMode.CLAMP) })
        c.drawCircle(w * .7f, h * .38f, h * .24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((hue + 180) % 360, .35f, .92f)) })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Before fun open() {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(Hub.app.cacheDir, "warm.png").apply { writeBytes(paint(1, 2, 2)) })).recycle()
        Later.start(looper)
        val art = (0..4).associateWith { paint(it) }
        val poster = paint(3, 400, 600)
        // Nothing like the others, wherever you look in it: a wall of bricks of all shades.
        fun wall(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b); val k = w / 16f; val shades = java.util.Random(5)
            for (y in 0 until 9) for (x in 0 until 16) c.drawRect(x * k, y * k, x * k + k, y * k + k, Paint().apply { color = Color.rgb(40, 60 + shades.nextInt(180), 80) })
        }
        fun file(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val wide = file(wall(1920, 1080))
        val small = file(wall(640, 360))
        // The size it should be, but made out of one [by] times smaller.
        fun stretched(by: Int) = file(Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { b ->
            val sw = 1920 / by; val sh = 1080 / by
            val from = wall(sw, sh).let { w -> IntArray(sw * sh).also { w.getPixels(it, 0, sw, 0, 0, sw, sh) } }
            b.setPixels(IntArray(1920 * 1080) { n ->
                val x = n % 1920; val row = n / 1920 / by * sw; val l = from[row + x / by]; val r = from[row + minOf(sw - 1, x / by + 1)]
                Color.rgb(40, (Color.green(l) * (by - x % by) + Color.green(r) * (x % by)) / by, 80)
            }, 0, 1920, 0, 0, 1920, 1080)
        })
        val soft = stretched(6)
        val fair = stretched(2)
        house.picture = art[2]
        homeServer = StandIn(on = house::answer)
        web = StandIn { a ->
            asked += a
            val path = a.path.removePrefix("/api/v2")
            val who = a.headers["x-profile-id"] ?: "-"
            val q = a.query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            // Silo itself keeps a locked profile's things to itself.
            val shut = who == "mum" && a.headers["x-profile-token"] != "proof"
            when {
                gone -> Answer(503)
                a.path.startsWith("/art/") -> Answer(200, file = art[a.path.substringAfterLast('/').substringBefore('.').toInt()])
                a.path == "/wide.png" -> Answer(200, file = wide)
                a.path == "/small.png" -> Answer(200, file = small)
                a.path == "/soft.png" -> Answer(200, file = soft)
                a.path == "/fair.png" -> Answer(200, file = fair)
                a.path == "/poster.png" -> Answer(200, file = poster)
                path == "/profiles" -> Answer(200, """{"items":$people}""")
                path == "/profiles/mum/verify-pin" -> if (slow) { Thread.sleep(900); Answer(200, """{"valid":true,"profile_token":"proof"}""") } else if (JSONObject(a.body).getString("pin") == "2468") Answer(200, """{"valid":true,"profile_token":"proof","expires_at":"2027-01-01T00:00:00Z"}""") else Answer(200, """{"valid":false}""")
                shut -> Answer(403, "")
                path == "/home/sections" -> {
                    if (slow && who == "ana") Thread.sleep(1_500)
                    Answer(200, """{"sections":[
                    {"id":"cw","section_type":"continue_watching","title":"Continue Watching","total_count":2,"items":[${item("${titles(who)[0]}", ""","position_seconds":600,"duration_seconds":5400,"item_source":"in_progress","progress_updated_at":"2026-12-22T20:00:00Z"""")},{"content_id":"ep9","type":"episode","title":"The Quiet One","series_title":"Night Boats","series_id":"nb","season_number":2,"episode_number":4,"item_source":"next_up","backdrop_url":"/art/4.png"}]},
                    {"id":"new","section_type":"recently_added","title":"Recently added","total_count":7,"items":[${titles(who).joinToString(",") { item(it) }}]},
                    {"id":"col","section_type":"collections","title":"Collections","total_count":2,"items":[],"collections":[{"id":"c 1","source":"library","title":"Christmas films","poster_url":"/poster.png","item_count":12,"library_id":"3"},{"id":"c2","source":"user","title":"Rainy days","backdrop_url":"/art/1.png","item_count":4}]},
                    {"id":"late","section_type":"custom_filter","title":"Quiet evenings","total_count":3,"items":[]},
                    {"id":"none","section_type":"custom_filter","title":"Nothing in this","total_count":0,"items":[]}]}""")
                }
                path == "/home/sections/late/items" -> Answer(200, """{"items":[${titles(who).reversed().joinToString(",") { item(it) }}]}""")
                path == "/catalog/items/paddington" -> Answer(200, item("Paddington"))
                path == "/catalog/query" -> Answer(200, """{"items":[${titles(who).take(5).joinToString(",") { item(it) }}],"total":5}""")
                path == "/catalog" && "collection_id" in q -> Answer(200, """{"items":[${titles(who).take(5).joinToString(",") { item(it) }}]}""")
                path == "/catalog" -> Answer(200, """{"items":[${titles(who).filter { q["q"]!!.lowercase() in it.lowercase() }.joinToString(",") { item(it) }}]}""")
                path.startsWith("/admin/items/") -> if (who != main) Answer(403) else others[path.split('/')[3]]?.let { Answer(200, """{"items":[$it],"page":{"has_more":false}}""") } ?: Answer(200, """{"items":[]}""")
                path.startsWith("/watchlist/") || path.startsWith("/watched/") || path.startsWith("/home/dismissals/") -> Answer(204)
                else -> Answer(404)
            }
        }
        bare()
        Hub.prefs.edit().putString("bg.mode", "PLAIN").putString("silo.url", web.url).putString("silo.refresh", "r").putString("silo.access", "a").putString("silo.profile", "ana")
            .putString("ha.url", homeServer.url).putString("ha.token", "ha-token").putString("ha.room", "Den").putString("ha.chips", "light.lamp,climate.den").commit()
        Hub.silo.loadProfiles()
        Hub.house.restart()
        until("profiles") { Hub.silo.profiles.size == 3 }
        until("rows") { beyond().size == 3 }
        Hub.askWho = false
    }

    @After fun close() {
        // One that went wrong before it got to this would still be there for the next test, doing everything twice.
        homes.forEach { c -> if (!c.get().isDestroyed) runCatching { c.pause().stop().destroy() } }
        web.close()
        Hub.prefs.edit().clear().commit()
        Hub.house.restart()
        looper.idleFor(Duration.ofSeconds(61))
        homeServer.close()
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        (Hub.silo.javaClass.getDeclaredField("kept").apply { isAccessible = true }.get(Hub.silo) as MutableMap<*, *>).clear()
        Hub.silo.lock()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + asked.joinToString("\n") { "${it.method} ${it.path}?${it.query} ${it.headers["x-profile-id"]}" } + house.asked + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n", "\n") { it.msg })
    }

    private fun HomeActivity.key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK

    private fun <T : View> find(v: View, type: Class<T>): T = seek(v, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }

    /** Glass remembers what was last behind it, and that may have been another test's picture. */
    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(view: View, name: String) {
        System.getenv("HARBOUR_SCENE")?.let { f -> val b = BitmapFactory.decodeFile(f); find(view, Backdrop::class.java).show(b, Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK)) }
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(6) { view.draw(Canvas(b)); Thread.sleep(120); looper.idleFor(Duration.ofMillis(400)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val homes = ArrayList<ActivityController<HomeActivity>>()
    private fun home(): ActivityController<HomeActivity> = Robolectric.buildActivity(HomeActivity::class.java).also { homes += it }.setup().also { looper.idleFor(Duration.ofSeconds(1)) }
    private fun chooser(a: HomeActivity) = find(a.window.decorView, Chooser::class.java)
    private fun browse(a: HomeActivity) = find(a.window.decorView, Browse::class.java)
    private fun page(a: HomeActivity) = find(a.window.decorView, DetailsPage::class.java)
    /** Along the top of a title's page to [what], once it's there. */
    private fun HomeActivity.reach(what: String) {
        until("its page has $what") { page(this).now?.buttons?.any { it.id == what } == true }
        repeat(8) { if (page(this).pick != DetailsPage.Pick.Do(what)) key(right) }
        assertEquals(DetailsPage.Pick.Do(what), page(this).pick)
    }
    /** Without the ways into everything else, which [LibraryScreensTest] is about. */
    private fun library() = beyond().map { r -> r.title to r.cards.filter { !it.id.startsWith("library:") }.map { it.title } }
    private fun stacks(a: HomeActivity) = find(a.window.decorView, LibraryPage::class.java)

    @Test fun `Silo's rows, one under another, and what is inside a collection`() {
        assertEquals("in Silo's order, with the empty ones left out", listOf("Recently added", "Collections", "Quiet evenings"), library().map { it.first })
        assertEquals("a row Silo didn't fill is fetched", "North", library()[2].second.first())
        assertTrue("always as the person watching", asked.filter { "/home/" in it.path }.all { it.headers["x-profile-id"] == "ana" })
        val c = home(); val a = c.get(); val root = a.window.decorView
        shot(root, "n1-carry-on")
        a.key(down)
        shot(root, "n1-row")
        a.key(right, right)
        shot(root, "n1-row-right")
        a.key(down)
        shot(root, "n1-collections")
        a.key(ok)
        until("what's inside") { stacks(a).open && stacks(a).picked != null }
        val q = asked.map { it.body }.last { "collection_id" in it }.let(::JSONObject)
        assertEquals(listOf("library_collection", "c 1", "3"), listOf("source", "collection_id", "library_id").map(q::getString))
        a.key(right)
        shot(root, "n1-inside")
        a.key(back); assertFalse(stacks(a).open)
        a.key(down, down)
        assertTrue("past the last row are the controls", find(root, Dock::class.java).up)
        shot(root, "n1-dock")
        a.key(back, back)
        c.pause().stop().destroy()
    }

    @Test fun `who's watching is asked when you come home and when it wakes, and nobody sees another's rows`() {
        Hub.askWho = true
        val c = home(); val a = c.get(); val root = a.window.decorView
        assertEquals("who", chooser(a).kind); assertTrue(chooser(a).open)
        shot(root, "n2-who")
        a.key(left, ok)
        assertEquals("kids", Hub.silo.profile!!.id)
        assertFalse(chooser(a).open)
        assertTrue("nothing of Ana's is left while theirs come", library().isEmpty() || library()[0].second == titles("kids"))
        until("their own rows") { library().firstOrNull()?.second == titles("kids") }
        assertEquals(listOf("Bluey", "Night Boats"), onward().map { it.title })

        // Settings and back isn't coming home.
        a.key(up, up, right, right, ok, down, ok)
        assertTrue(shadowOf(a).nextStartedActivity.component!!.className.endsWith("SetupActivity"))
        c.pause().stop(); c.restart().start().resume(); looper.idle()
        assertFalse("not after our own screens", chooser(a).open)

        // An app and back is.
        c.pause().stop(); c.restart().start().resume(); looper.idle()
        assertTrue("after anything else", chooser(a).open)
        a.key(back); assertEquals("back keeps who it was", "kids", Hub.silo.profile!!.id)

        // Asleep, with the home screen never having gone away.
        a.sendBroadcast(Intent(Intent.ACTION_DREAMING_STARTED)); looper.idle()
        a.onWindowFocusChanged(true)
        assertTrue("after a screensaver", chooser(a).open)

        // Someone with a PIN.
        a.key(left, ok)
        assertEquals("pin", chooser(a).kind)
        a.key(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_1); shot(root, "n2-pin"); a.key(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_1)
        until("it's refused") { chooser(a).complaint.isNotEmpty() }
        assertEquals("kids", Hub.silo.profile!!.id)
        shot(root, "n2-pin-wrong")
        // 2468 with the arrows, from the 5 in the middle.
        a.key(up, ok, down, left, ok, right, right, ok, down, left, ok)
        until("she's in") { !chooser(a).open && Hub.silo.profile!!.id == "mum" }
        until("her rows") { library().firstOrNull()?.second == titles("mum") }

        // Whoever comes home next has to ask again, and sees none of it meanwhile.
        c.pause().stop(); c.restart().start().resume(); looper.idle()
        assertTrue(Hub.silo.locked); assertEquals(emptyList<Any>(), library()); assertEquals(0, onward().size)
        a.key(back)
        shot(root, "n2-locked")
        a.key(ok); assertEquals("OK asks again", "who", chooser(a).kind)
        a.key(right, ok)
        until("the kids' again") { library().firstOrNull()?.second == titles("kids") }
        c.pause().stop().destroy()
    }

    @Test fun `out of sight for a while, its pictures make room for whatever is on`() {
        val c = home(); val card = onward().first()
        // Asking for one that isn't there also sends for it.
        fun here() = Hub.art.card(card) != null
        fun wait(s: Long) = looper.idleFor(Duration.ofSeconds(s))
        until("its picture") { here() }
        c.pause().stop(); wait(5); assertTrue("not for a moment away", here())
        c.restart().start().resume(); wait(20); assertTrue("nor once it's back", here())

        val power = shadowOf(c.get().getSystemService(android.os.PowerManager::class.java))
        power.turnScreenOn(false)
        c.pause().stop(); wait(20); assertTrue("asleep, nothing else wants the room", here())
        power.turnScreenOn(true)
        c.restart().start().resume(); looper.idle()

        c.pause().stop(); wait(11); assertFalse("a film does", here())
        c.restart().start().resume()
        until("it's back") { here() }
        c.pause().stop().destroy()
    }

    @Test fun `rows that arrive late never land on someone else`() {
        slow = true
        val c = home()
        Hub.silo.javaClass.getDeclaredField("at").apply { isAccessible = true }.set(Hub.silo, 0L)
        val before = asked.size
        Hub.silo.refresh()
        until("Ana's are on their way") { asked.drop(before).any { it.path.endsWith("/home/sections") } }
        Hub.silo.choose("kids")
        until("the kids' are here") { library().firstOrNull()?.second == titles("kids") }
        Thread.sleep(1_700); looper.idleFor(Duration.ofSeconds(1))
        assertEquals(titles("kids"), library()[0].second)
        c.pause().stop().destroy()
    }

    private fun letMumIn() {
        Hub.silo.unlock(Hub.silo.profiles.first { it.id == "mum" }, "2468", { true }) {}
        until("her rows") { !Hub.silo.locked && library().firstOrNull()?.second == titles("mum") }
    }

    @Test fun `the resting screen ends by asking, even when the Home button ends it`() {
        letMumIn()
        val c = home(); val a = c.get()
        until("the weather") { Hub.house.weather != null }
        looper.idleFor(Duration.ofMinutes(5))
        assertEquals("resting", 1f, find(a.window.decorView, dev.sysmoon.harbour.ui.Rest::class.java).alpha)
        assertTrue("with the weather by the date", find(a.window.decorView, dev.sysmoon.harbour.ui.Rest::class.java).day.endsWith("8\u00b0"))
        // What Android does when Home is pressed on the home screen itself.
        c.pause().newIntent(Intent()).resume(); looper.idle()
        assertTrue(chooser(a).open); assertEquals("who", chooser(a).kind)
        assertTrue("her PIN is wanted again", Hub.silo.locked); assertEquals(emptyList<Any>(), library())
        a.key(back)
        // The same press in the middle of things only goes back to the start, and backgrounds carry on.
        c.pause().newIntent(Intent()).resume(); looper.idle()
        assertFalse(chooser(a).open)
        assertTrue(Hub.gate.javaClass.getDeclaredField("open").apply { isAccessible = true }.getBoolean(Hub.gate))
        c.pause().stop().destroy()
    }

    @Test fun `leaving for an app from one of our own screens still counts as leaving`() {
        letMumIn()
        val c = home(); val a = c.get()
        a.key(up, up, right, right, ok, down, ok)
        val settings = Robolectric.buildActivity(dev.sysmoon.harbour.setup.SetupActivity::class.java)
        c.pause(); settings.setup(); c.stop()
        assertFalse(Hub.askWho)
        settings.pause().stop().destroy()
        c.restart().start().resume(); looper.idle()
        assertTrue(chooser(a).open); assertTrue(Hub.silo.locked)
        c.pause().stop().destroy()
    }

    @Test fun `a slow answer about a PIN doesn't put someone else in charge`() {
        Hub.askWho = true
        val c = home(); val a = c.get()
        a.key(left, left, ok); assertEquals("pin", chooser(a).kind)
        slow = true
        a.key(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_8)
        until("Silo is asked") { asked.any { it.path.endsWith("/verify-pin") } }
        a.key(back, left, ok)
        assertEquals("kids", Hub.silo.profile!!.id)
        Thread.sleep(1_200); looper.idleFor(Duration.ofSeconds(1))
        assertEquals("the kids still have it", "kids", Hub.silo.profile!!.id)
        Hub.silo.choose("mum")
        assertTrue("and she isn't left unlocked behind them", Hub.silo.locked)
        c.pause().stop().destroy()
    }

    private fun again() { for (k in listOf("at", "peopleAt")) Hub.silo.javaClass.getDeclaredField(k).apply { isAccessible = true }.set(Hub.silo, 0L); Hub.silo.refresh() }

    @Test fun `a PIN added in Silo hides what is already on screen`() {
        val c = home()
        assertTrue(library().isNotEmpty())
        val a = c.get(); a.key(ok); assertTrue(page(a).open)
        people = people.replace(""""name":"Ana Lee","has_pin":false""", """"name":"Ana Lee","has_pin":true""")
        again()
        until("locked") { Hub.silo.locked }
        until("hidden") { library().isEmpty() && onward().isEmpty() }
        a.key(ok); assertNull("not until it's been entered", shadowOf(a).nextStartedActivity); assertTrue(chooser(a).open); assertEquals("who", chooser(a).kind)
        c.pause().stop().destroy()
    }

    @Test fun `awake before its network, it tries again by itself`() {
        val c = home()
        gone = true
        again()
        until("tried") { asked.count { it.path.endsWith("/home/sections") } >= 3 }
        assertEquals("the rows from before stay up", titles("ana"), library()[0].second)
        gone = false
        val before = asked.size
        until("again") { asked.drop(before).any { it.path.endsWith("/home/sections") } }
        until("no more misses") { Hub.silo.javaClass.getDeclaredField("misses").apply { isAccessible = true }.getInt(Hub.silo) == 0 }
        c.pause().stop().destroy()
    }

    @Test fun `a lamp doesn't wait behind a row of films`() {
        val c = home(); val a = c.get()
        until("the house") { Hub.chips.size == 2 }
        val films = java.util.concurrent.CountDownLatch(1)
        repeat(4) { Hub.io.execute { films.await() } }
        a.room(); a.key(ok); a.key(ok)
        until("told, in order") { house.asked.filter { it.startsWith("light.") }.map { it.substringBefore(' ') } == listOf("light.turn_off", "light.turn_on") }
        films.countDown()
        c.pause().stop().destroy()
    }

    @Test fun `search asks as whoever is watching`() {
        val c = home(); val a = c.get(); val root = a.window.decorView
        a.key(up, up, right, ok)
        assertEquals(Browse.Kind.SEARCH, browse(a).kind); assertTrue(browse(a).open)
        shot(root, "n3-search-empty")
        // P, A, D by the letters: p is on the third row.
        a.key(down, down, right, right, right, ok)
        assertEquals("p", browse(a).text)
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)); a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_D))
        assertEquals("a keyboard works too", "pad", browse(a).text)
        until("found") { asked.count { it.path.endsWith("/catalog") } == 1 && runCatching { a.key(right, right, right); browse(a).picked != null }.getOrDefault(false) }
        assertEquals("Paddington", browse(a).picked!!.title)
        val one = asked.single { it.path.endsWith("/catalog") }
        assertEquals("ana", one.headers["x-profile-id"]); assertTrue(one.query, "q=pad&" in one.query)
        shot(root, "n3-search")

        // What you can do with a title.
        a.key(ok); assertTrue(page(a).open); a.reach("want")
        shot(root, "n3-title")
        a.key(ok)
        until("told Silo") { asked.any { it.method == "PUT" && it.path == "/api/v2/watchlist/paddington" && it.headers["x-profile-id"] == "ana" } }
        until("the menu knows") { browse(a).picked!!.silo!!.listed }
        a.key(back); assertFalse(page(a).open); assertFalse("back to what was found", browse(a).typing)
        a.key(back); assertTrue("back goes to the letters first", browse(a).typing)
        a.key(back); assertFalse(browse(a).open)

        Hub.silo.choose("kids")
        a.key(KeyEvent.KEYCODE_SEARCH)
        "night".forEach { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.keyCodeFromString("KEYCODE_" + it.uppercase()))) }
        until("asked as the kids") { asked.any { it.path.endsWith("/catalog") && "q=night" in it.query && it.headers["x-profile-id"] == "kids" } }
        looper.idleFor(Duration.ofSeconds(1))
        shot(root, "n3-none")
        c.pause().stop().destroy()
    }

    @Test fun `a child's profile can have only Silo`() {
        people = people.replace(""""name":"Kids",""", """"name":"Kids","is_child":true,""")
        Hub.silo.loadProfiles(); until("Silo says so") { Hub.silo.profiles.any { it.child } }
        // Everybody has channels of their own, so they're put there again for whoever is next.
        fun channels() = Hub.put(Hub.LIVE, listOf(Card("live:1", CardKind.CHANNEL, "Bravo", "Live TV")), save = false)
        channels()
        val actions = SetupActions { true }
        val c = home(); val a = c.get(); val root = a.window.decorView
        val nav = nav(a)
        fun tabs(): List<Int> { a.key(back, back); if (nav.focus.zone == dev.sysmoon.harbour.core.Zone.RAIL) a.key(up); return List(5) { nav.tab.also { a.key(right) } }.distinct() }
        assertFalse(actions.route("/api/state", JSONObject()).getJSONObject("silo").getBoolean("only"))
        Hub.silo.choose("kids"); looper.idle(); channels(); looper.idle()
        assertEquals("nothing changes until you ask", listOf(Hub.LIBRARY, Hub.LIVE, Hub.APPS), tabs())
        assertTrue(actions.route("/api/people", JSONObject().put("only", true)).getJSONObject("silo").getBoolean("only")); looper.idle()
        assertTrue("the other choice is left alone", actions.route("/api/state", JSONObject()).getJSONObject("silo").getBoolean("ask"))
        assertEquals("on Apps when it changed", Hub.LIBRARY, nav.tab)
        assertEquals(listOf(Hub.LIBRARY), tabs())
        shot(root, "n6-child")
        a.key(KeyEvent.KEYCODE_SEARCH)
        fun type(s: String) = s.forEach { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.keyCodeFromString("KEYCODE_" + it.uppercase()))) }
        type("br"); until("asked") { asked.any { it.path.endsWith("/catalog") && "q=br" in it.query } }; looper.idleFor(Duration.ofSeconds(1))
        a.key(right, right, right, right, right, right, right); assertEquals("no channels", null, browse(a).picked)
        browse(a).close()
        Hub.silo.choose("ana"); looper.idle(); channels(); looper.idle()
        assertEquals("grown-ups have everything there is here", listOf(Hub.LIBRARY, Hub.LIVE, Hub.APPS), tabs())
        a.key(KeyEvent.KEYCODE_SEARCH); type("br"); looper.idleFor(Duration.ofSeconds(1))
        until("the channel") { a.key(right, right, right, right, right, right, right); browse(a).picked?.title == "Bravo" }
        c.pause().stop().destroy()
    }

    @Test fun `until a PIN is entered it might be the child`() {
        people = people.replace(""""name":"Kids",""", """"name":"Kids","is_child":true,""")
        Hub.silo.loadProfiles(); until("Silo says so") { Hub.silo.profiles.any { it.child } }
        Hub.prefs.edit().putBoolean("child.only", true).commit()
        letMumIn()
        val c = home(); val a = c.get()
        assertEquals("hers is all there, but for games and music, as neither is set up", setOf(Hub.GAMES, Hub.MUSIC), Hub.gone)
        // The TV is woken, and Back is pressed instead of choosing.
        c.pause().stop(); c.restart().start().resume(); looper.idle()
        assertEquals("who", chooser(a).kind); a.key(back)
        assertTrue(Hub.silo.locked); assertEquals(setOf(Hub.LIVE, Hub.GAMES, Hub.MUSIC, Hub.APPS), Hub.gone)
        a.key(right); assertEquals("nothing along from it", Hub.LIBRARY, nav(a).tab)
        c.pause().stop().destroy()
    }

    private val labels: (HomeActivity) -> List<String> = { a -> its(a).map { it.label } }
    private fun its(a: HomeActivity): List<dev.sysmoon.harbour.ui.Choice> { @Suppress("UNCHECKED_CAST") return Chooser::class.java.getDeclaredField("choices").apply { isAccessible = true }.get(chooser(a)) as List<dev.sysmoon.harbour.ui.Choice> }

    @Test fun `there's no way into the settings from a child's profile`() {
        child()
        Hub.put(Hub.APPS, listOf(Card("app:Silo", CardKind.APP, "Silo", "App", hint = "[OK] Open", big = "Silo", target = "Silo/.Main")), save = false)
        val c = home(); val a = c.get(); val root = a.window.decorView
        val top = find(root, dev.sysmoon.harbour.ui.TopBar::class.java)
        fun tops(): Set<Int> { a.key(back, back); a.key(up, up, up); return List(6) { top.focused.also { a.key(right) } }.toSet() }
        until("the house") { Hub.chips.size == 2 }
        assertTrue(dev.sysmoon.harbour.ui.TopBar.SETTINGS in tops()); assertFalse(top.kept)
        a.key(KeyEvent.KEYCODE_MENU); assertTrue(chooser(a).open); a.key(back, back)
        Hub.silo.choose("kids"); looper.idle()
        assertTrue(top.kept)
        tops().let { assertFalse("$it", dev.sysmoon.harbour.ui.TopBar.SETTINGS in it); assertTrue("the rest are there", dev.sysmoon.harbour.ui.TopBar.FIND in it && dev.sysmoon.harbour.ui.TopBar.WHO in it) }
        shot(root, "n7-child-top")
        a.key(back, back); a.key(KeyEvent.KEYCODE_MENU); assertFalse("nor with the Menu button", chooser(a).open)
        assertEquals("the lights, but not the heating", listOf("light.lamp"), Hub.chips.map { it.entity })
        a.key(KeyEvent.KEYCODE_GUIDE); assertFalse(chooser(a).open); assertNull(shadowOf(a).nextStartedActivity)
        // An app can be moved, and that's all: Android's page about one leads everywhere.
        a.key(up); repeat(4) { a.key(left) }; a.key(right, right, down); a.key(ok, holdMs = 700)
        assertTrue(chooser(a).open); assertEquals(listOf("Move", "Choose apps"), labels(a)); a.key(back)
        Hub.silo.choose("ana"); looper.idle()
        assertFalse(top.kept); assertEquals(2, Hub.chips.size); assertTrue(dev.sysmoon.harbour.ui.TopBar.SETTINGS in tops())
        c.pause().stop().destroy()
    }

    @Test fun `which apps are a child's is for a grown-up to say`() {
        child()
        people = people.replace(""""name":"Ana Lee","has_pin":false""", """"name":"Ana Lee","has_pin":true"""); Hub.silo.loadProfiles(); until("Ana has one too") { Hub.silo.profiles.count { it.pin } == 2 }
        Hub.silo.choose("kids"); looper.idle()
        install("Plex", "YouTube")
        val c = home(); val a = c.get(); val root = a.window.decorView
        Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false); Hub.apps.refresh(); until("the apps on it") { Hub.cards(Hub.APPS).count { it.kind == CardKind.APP } >= 2 }
        // Until there are rows to come up from, up goes somewhere else.
        until("their rows") { library().firstOrNull()?.second == titles("kids") }; looper.idleFor(Duration.ofSeconds(1))
        fun choose() { a.key(back, back); a.key(up); repeat(4) { a.key(left) }; a.key(right, right, down); a.key(ok, holdMs = 700); a.key(down, ok) }
        choose(); assertEquals("grown", chooser(a).kind); assertEquals("not the child", listOf("Mum", "Ana Lee"), labels(a)); shot(root, "n7-grown-up")
        a.key(ok); assertEquals("pin", chooser(a).kind); shot(root, "n7-grown-up-pin")
        a.key(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_1); until("it's refused") { chooser(a).complaint.isNotEmpty() }
        assertEquals("pin", chooser(a).kind)
        a.key(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_8); until("the apps") { chooser(a).open && chooser(a).kind != "pin" }
        assertEquals("still theirs", "kids", Hub.silo.profile!!.id); assertFalse("and nobody has been let in anywhere", Hub.silo.locked)
        assertNull("nor is that remembered", Hub.silo.proof("mum"))
        a.key(back); assertFalse(chooser(a).open)
        choose(); assertEquals("asked every time", "grown", chooser(a).kind); a.key(back); assertFalse(chooser(a).open)
        // Once it's their own row, a new app is on everybody else's and not on theirs.
        fun row() = Hub.cards(Hub.APPS).filter { it.kind == CardKind.APP }.map { it.title }
        Hub.apps.show(Hub.apps.everything().first { it.title == "YouTube" }, false); val theirs = row(); assertFalse("YouTube" in theirs)
        install("Zoom"); Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false); Hub.apps.refresh(); until("it's been found") { Hub.apps.everything().any { it.title == "Zoom" } }
        assertEquals(theirs, row()); assertFalse(Hub.apps.shows(Hub.apps.everything().first { it.title == "Zoom" }))
        letMumIn(); assertTrue("${row()}", "Zoom" in row() && "YouTube" in row())
        c.pause().stop().destroy()
    }

    @Test fun `with nobody's PIN entered the settings ask for it, unless there's no way to check one`() {
        child()
        people = people.replace(""""name":"Ana Lee","has_pin":false""", """"name":"Ana Lee","has_pin":true"""); Hub.silo.loadProfiles(); until("Ana has one too") { Hub.silo.profiles.count { it.pin } == 2 }
        letMumIn()
        val c = home(); val a = c.get()
        a.key(KeyEvent.KEYCODE_MENU); assertEquals("it's her", "settings", chooser(a).kind); a.key(back)
        c.pause().stop(); c.restart().start().resume(); looper.idle(); a.key(back)
        assertTrue(Hub.silo.locked)
        a.key(KeyEvent.KEYCODE_MENU); assertEquals("pin", chooser(a).kind)
        a.key(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_8); until("straight there") { chooser(a).open && chooser(a).kind == "settings" }
        assertFalse("and she's in, as that was her own", Hub.silo.locked); a.key(back)
        c.pause().stop(); c.restart().start().resume(); looper.idle(); a.key(back); assertTrue(Hub.silo.locked)
        // Or the way to put it right would be behind the thing that's wrong.
        gone = true
        a.key(KeyEvent.KEYCODE_MENU); assertEquals("pin", chooser(a).kind)
        a.key(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_8); until("nobody is kept out") { chooser(a).open && chooser(a).kind == "settings" }
        assertTrue("but nobody is let in as her", Hub.silo.locked)
        c.pause().stop().destroy()
    }

    @Test fun `the Guide button doesn't get past a PIN, and says what it's waiting for`() {
        child(); letMumIn()
        val c = home(); val a = c.get(); val guide = KeyEvent.KEYCODE_GUIDE
        fun said() = its<Any>(a, "toast").let { t -> t.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(t) as String }
        c.pause().stop(); c.restart().start().resume(); looper.idle()
        assertTrue(Hub.silo.locked); assertEquals("who", chooser(a).kind); assertEquals("", said())
        a.key(guide); assertEquals("Choose who\u2019s watching first", said()); assertEquals("who", chooser(a).kind); shot(a.window.decorView, "n7-guide-who")
        a.key(ok); assertEquals("pin", chooser(a).kind); a.key(KeyEvent.KEYCODE_2, guide); assertEquals("Enter the PIN first", said()); assertEquals("pin", chooser(a).kind); assertEquals("with what they'd typed", 1, chooser(a).digits)
        // With nothing being asked, it asks.
        a.key(back, back); assertFalse(chooser(a).open); assertTrue(Hub.silo.locked)
        a.key(guide); assertTrue(chooser(a).open); assertEquals("who", chooser(a).kind); assertTrue(Hub.silo.locked)
        a.key(ok, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_8); until("she's in") { !Hub.silo.locked && !chooser(a).open }
        looper.idleFor(Duration.ofSeconds(10)); assertEquals("", said()); a.key(guide); assertNotEquals("and now it's only that there's no TV set up", "", said())
        c.pause().stop().destroy()
    }

    private fun <T> its(a: HomeActivity, name: String): T { @Suppress("UNCHECKED_CAST") return HomeActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as T }
    private fun child() {
        people = people.replace(""""name":"Kids",""", """"name":"Kids","is_child":true,""")
        Hub.silo.loadProfiles(); until("Silo says so") { Hub.silo.profiles.any { it.child } }
    }
    /** The screen as it is, with its own background. */
    private fun still(view: View, name: String? = null): Bitmap {
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(8) { view.draw(Canvas(b)); Thread.sleep(120); looper.idleFor(Duration.ofMillis(300)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        if (name != null) { File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return b
    }

    @Test fun `a child's screen is drawn for them, and goes when they do`() {
        child()
        fun channels() = Hub.put(Hub.LIVE, listOf(Card("live:1", CardKind.CHANNEL, "Bravo", "Live TV", now = "The Big Garden", progress = .4f, big = "Bravo")), save = false)
        channels()
        Hub.put(Hub.APPS, listOf("Silo", "iPlayer").map { Card("app:$it", CardKind.APP, it, "App", hint = "[OK] Open", big = it, target = "$it/.Main") }, save = false)
        val c = home(); val a = c.get(); val root = a.window.decorView
        val behind = find(root, Backdrop::class.java)
        until("the house") { Hub.house.weather != null && Hub.chips.size == 2 && Hub.chips.none { it.value.isEmpty() } }
        val before = still(root, "c0-grown"); val then = Hub.chips
        assertFalse(dev.sysmoon.harbour.ui.Kit.young); assertFalse(behind.childs)
        Hub.silo.choose("kids"); looper.idle(); channels(); looper.idle()
        assertTrue(dev.sysmoon.harbour.ui.Kit.young)
        until("a scene") { behind.childs }
        until("their rows") { library().firstOrNull()?.second == titles("kids") }
        still(root, "c1-carry-on")
        a.key(right)
        still(root, "c2-next")
        a.key(up); still(root, "c3-tabs")
        a.key(right, down); still(root, "c4-live")
        a.key(up, left, down, down); still(root, "c5-films")
        a.key(down); until("the collections") { nav(a).shelf == 2 }; still(root, "c6-collections")
        a.key(up, up, up, right, right, down); still(root, "c7-apps")
        a.key(down); still(root, "c8-room"); a.key(back)
        a.key(up, up); still(root, "c9-who"); a.key(ok); still(root, "c10-choose"); a.key(back)
        a.key(back)
        // The grown-ups' is as it was, to the last dot.
        a.key(back); a.key(up); Hub.silo.choose("ana"); looper.idle(); channels(); looper.idle()
        assertFalse(dev.sysmoon.harbour.ui.Kit.young)
        until("the scene has gone, even with nothing to put there instead") { !behind.childs }
        until("their rows") { library().firstOrNull()?.second == titles("ana") }
        a.key(down, back); nav(a).reset(); a.key(left); looper.idleFor(Duration.ofSeconds(3))
        val after = still(root, "c11-grown-again")
        // All but the clock, and the temperature, which may have moved on.
        for (b in listOf(before, after)) { Canvas(b).drawRect(1640f, 20f, 1900f, 120f, Paint()); if (Hub.chips != then) Canvas(b).drawRect(60f, 940f, 900f, 1080f, Paint()) }
        val off = (0 until 1080 step 2).flatMap { y -> (0 until 1920 step 2).filter { before.getPixel(it, y) != after.getPixel(it, y) }.map { it to y } }
        assertEquals("as it was before, but not from ${off.minOfOrNull { it.first }},${off.minOfOrNull { it.second }} to ${off.maxOfOrNull { it.first }},${off.maxOfOrNull { it.second }}", 0, off.size)
        c.pause().stop().destroy()
    }

    @Test fun `each kind of background brings its own shade, and says so once`() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        dev.sysmoon.harbour.ui.Kit.load(a)
        val behind = Backdrop(a); val changes = ArrayList<Shade>(); behind.onShade = { it, _ -> changes += it }
        val back = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888)
        behind.show(back, null); assertTrue(changes.isEmpty())
        repeat(2) { behind.show(back, null, Shade.SOFT) }; assertTrue(behind.childs)
        behind.show(back, null, Shade.NONE); assertTrue(behind.childs)
        repeat(2) { behind.show(back, null) }; assertFalse(behind.childs)
        behind.show(back, null, Shade.SOFT); behind.clear()
        assertEquals(listOf(Shade.SOFT, Shade.NONE, Shade.DARK, Shade.SOFT, Shade.DARK), changes)
    }

    @Test fun `a photo only moves with the menus away, and fills the screen while it does`() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        dev.sysmoon.harbour.ui.Kit.load(a)
        val behind = Backdrop(a); a.setContentView(behind, android.widget.FrameLayout.LayoutParams(960, 540)); looper.idle()
        // Every column its own colour, so that any movement shows.
        val photo = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888).also { b -> b.setPixels(IntArray(960 * 540) { Color.rgb(0, it % 960 / 4, 200) }, 0, 960, 0, 0, 960, 540) }
        fun now(): Bitmap = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888).also { behind.draw(Canvas(it)) }
        fun covered(b: Bitmap) = listOf(0 to 0, 959 to 0, 0 to 539, 959 to 539).all { (x, y) -> Color.blue(b.getPixel(x, y)) > 190 }
        fun wide(b: Bitmap) = Color.green(b.getPixel(959, 270)) - Color.green(b.getPixel(0, 270))
        fun wait(s: Long) = looper.idleFor(Duration.ofSeconds(s))
        val drift = dev.sysmoon.harbour.core.Drift(android.os.SystemClock.uptimeMillis(), 20_000, .2f, .8f, .3f, inward = true)
        behind.drifting(true); behind.show(photo, null, drift = drift); wait(1)
        val early = now(); wait(10); val half = now()
        assertTrue("grown", wide(half) < wide(early) - 10); assertTrue(covered(early) && covered(half))
        behind.drifting(false); val stopped = now(); assertTrue("no jump", stopped.sameAs(half)); wait(5); assertTrue(now().sameAs(half))
        behind.drifting(true); assertTrue("nor on setting off again", now().sameAs(half)); wait(5); assertTrue(wide(now()) < wide(half) - 5); assertTrue(covered(now()))
    }

    /** A child, with pictures to be had for some of what they watch. */
    private fun child(vararg pictures: Pair<String, List<String>>): Pair<ActivityController<HomeActivity>, Backdrop> {
        people = people.replace(""""name":"Ana Lee",""", """"name":"Ana Lee","is_primary":true,""")
        for ((id, n) in pictures) others[id] = n.joinToString(",", transform = ::other)
        File(Hub.app.cacheDir, "behind").deleteRecursively()
        child()
        val c = home(); Hub.silo.choose("kids"); looper.idle()
        until("their rows") { library().firstOrNull()?.second == titles("kids") }
        return c to find(c.get().window.decorView, Backdrop::class.java)
    }
    /** What is up was put there for a child. */
    private val Backdrop.childs get() = shade != Shade.DARK
    private val Backdrop.shade get() = Backdrop::class.java.getDeclaredField("shade").apply { isAccessible = true }.get(this) as Shade

    @Test fun `behind a film is another picture of it, and never the card's own`() {
        val (c, behind) = child("bluey" to listOf("art/0", "wide"), "nb" to listOf("art/4", "art/2"), "paddington" to listOf("gone")); val a = c.get()
        until("Bluey's") { behind.shade == Shade.NONE }
        still(a.window.decorView, "c12-artwork")
        assertTrue("looked for as the main profile, and only for what is on their own rows", asked.filter { "/admin/" in it.path }.let { l -> l.isNotEmpty() && l.all { it.method == "GET" && it.headers["x-profile-id"] == "ana" } })
        a.key(right)
        until("only the card's own picture and one just like it to be had, so a landscape") { behind.shade == Shade.SOFT }
        a.key(left)
        until("back, and read from the disk") { behind.shade == Shade.NONE }
        until("the rest") { asked.any { it.path.endsWith("/admin/items/paddington-2/images") } && File(Hub.app.cacheDir, "behind").listFiles()!!.count { it.extension == "none" } == 2 }
        Thread.sleep(200)
        assertEquals("one that couldn't be fetched is tried again another time", 2, File(Hub.app.cacheDir, "behind").listFiles()!!.count { it.extension == "none" })
        assertEquals("each is looked for once", 1, asked.count { it.path.endsWith("/admin/items/bluey/images") })
        val fetched = asked.count { it.path == "/wide.png" }
        a.key(up, right); looper.idleFor(Duration.ofSeconds(1))
        until("Live TV has no pictures of its own") { behind.shade == Shade.SOFT }
        assertEquals(fetched, asked.count { it.path == "/wide.png" })
        // A grown-up's has no child's shading in it.
        a.key(left, up); Hub.silo.choose("ana"); looper.idle()
        until("the grown-ups' own") { !behind.childs }
        a.key(down, down, right, left); looper.idleFor(Duration.ofSeconds(4)); assertFalse(behind.childs)
        c.pause().stop().destroy()
    }

    @Test fun `a blurred picture is passed over, whatever size it says it is`() {
        val (c, behind) = child("bluey" to listOf("small", "soft", "fair", "wide"), "nb" to listOf("small", "soft"), "paddington" to listOf("fair")); val a = c.get()
        // A child's, that is. A grown-up's copy from before they chose this profile has a g in its name.
        fun kept(what: String) = File(Hub.app.cacheDir, "behind").listFiles()!!.count { it.extension == what && "-g-" !in it.name }
        fun fetched(name: String) = asked.count { it.path == "/$name.png" }
        until("Bluey's, once a sharp one is found") { behind.shade == Shade.NONE }
        assertTrue("one that would do doesn't stop it looking for a better", fetched("fair") >= 2 && fetched("wide") >= 2)
        val sharp = File(Hub.app.cacheDir, "behind").listFiles()!!.filter { it.extension == "jpg" }.maxOf { f ->
            val b = BitmapFactory.decodeFile(f.path); val l = IntArray(b.width * b.height); b.getPixels(l, 0, b.width, 0, 0, b.width, b.height)
            dev.sysmoon.harbour.core.Others.crispness(IntArray(l.size) { l[it] shr 8 and 255 }, b.width, b.height)
        }
        assertTrue("$sharp", sharp > .7f)
        a.key(right)
        until("nothing sharp, so a landscape") { behind.shade == Shade.SOFT && kept("none") > 0 }
        until("with nothing better, the one that would do") { kept("jpg") == 2 }
        c.pause().stop().destroy()
    }

    @Test fun `nothing changes while someone is moving along`() {
        val (c, behind) = child("bluey" to listOf("art/0", "wide")); val a = c.get()
        until("Bluey's") { behind.shade == Shade.NONE }
        val seen = ArrayList<Shade>(); val tell = behind.onShade; behind.onShade = { s, ms -> seen += s; tell(s, ms) }
        // Room after each press for anything asked for too soon to be read from the disk and turn up.
        fun wait(ms: Long) { looper.idleFor(Duration.ofMillis(ms)); repeat(10) { Thread.sleep(30); looper.idle() } }
        repeat(6) { a.key(if (it % 2 == 0) right else left); wait(300) }
        a.key(right); wait(450)
        assertTrue("$seen", seen.isEmpty())
        until("once they stop") { seen == listOf(Shade.SOFT) }
        c.pause().stop().destroy()
    }

    @Test fun `without an administrator's sign-in it is landscapes, and Silo isn't pestered`() {
        main = "nobody"
        val (c, behind) = child("bluey" to listOf("art/0", "wide")); val a = c.get()
        until("a landscape") { behind.shade == Shade.SOFT }
        until("asked") { asked.any { "/admin/" in it.path } }
        repeat(6) { a.key(right); looper.idleFor(Duration.ofSeconds(4)); a.key(left); looper.idleFor(Duration.ofSeconds(4)); Thread.sleep(30) }
        assertEquals(asked.filter { "/admin/" in it.path }.joinToString { it.path }, 1, asked.count { "/admin/" in it.path }); assertEquals(Shade.SOFT, behind.shade)
        c.pause().stop().destroy()
    }

    @Test fun `only a child gets the child's screen`() {
        child(); letMumIn()
        val c = home(); val a = c.get()
        Hub.silo.lock(); looper.idle()
        assertTrue("it might be anyone", Hub.silo.young)
        assertFalse(dev.sysmoon.harbour.ui.Kit.young); assertFalse(find(a.window.decorView, Backdrop::class.java).childs)
        // Another copy of the screen has a child, and this one is still in front of a grown-up.
        dev.sysmoon.harbour.ui.Kit.dress(true); Hub.changed(); looper.idleFor(Duration.ofSeconds(1))
        assertFalse(dev.sysmoon.harbour.ui.Kit.young)
        c.pause().stop().destroy()
    }

    @Test fun `a child's frame takes room from their names, and nobody else's`() {
        val a = org.robolectric.RuntimeEnvironment.getApplication()
        val kit = dev.sysmoon.harbour.ui.Kit
        kit.load(a)
        val art = dev.sysmoon.harbour.ui.CardArt(View(a), object : dev.sysmoon.harbour.ui.Pictures {
            override fun card(card: Card): dev.sysmoon.harbour.ui.Drawn? = null
            override fun lettering(card: Card): Bitmap? = null
            override fun coming(card: Card) = false
            override fun face(profile: Profile): Bitmap? = null
        })
        fun shown(name: String) = art.looks(listOf(Card("t", CardKind.TITLE, name, "Silo")), emptyList(), emptyList())[0].label
        fun widest(size: Float, room: Float): String { val p = kit.text(kit.strong, size, 0); var s = "Night"; while (p.measureText(s + "i") <= room) s += "i"; return s }
        val name = widest(23f, 290f)
        assertEquals("right up to the edge, as ever", name, shown(name)); assertTrue(shown(name + "i").endsWith("\u2026"))
        kit.dress(true); art.dress()
        assertTrue(shown(name).endsWith("\u2026"))
        kit.dress(false); art.dress()
        assertEquals(name, shown(name))
    }

    @Test fun `every drawn scene opens`() {
        val box = dev.sysmoon.harbour.bg.Toybox(a11y())
        assertEquals(5, box.all.size)
        // Enough of them, whatever the time, that the same two don't just take turns.
        assertTrue(box.all.count { it.day } >= 3 && box.all.count { it.night } >= 3)
        for (toy in box.all) {
            val (picture, frosted) = box.open(toy, 1920, 1080)
            assertEquals(toy.name, 1920 to 1080, picture.width to picture.height)
            assertTrue(toy.name, frosted != null)
        }
    }
    private fun a11y() = org.robolectric.RuntimeEnvironment.getApplication()

    @Test fun `moving along a row leaves the top of the screen as it is`() {
        val c = home(); val a = c.get(); val root = a.window.decorView
        a.key(down); shot(root, "n1-still")
        // By name, as the other channels have a row of their own.
        fun layer(name: String) = shadowOf(HomeActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as View)
        val top = layer("top"); val rail = layer("rail"); val tabs = layer("tabs")
        val was = find(root, dev.sysmoon.harbour.ui.TopBar::class.java).time
        for (v in listOf(top, rail, tabs)) v.clearWasInvalidated()
        a.key(right)
        assertTrue("the row moves", rail.wasInvalidated()); assertFalse("the tabs don't", tabs.wasInvalidated())
        assertTrue("nor does the top", !top.wasInvalidated() || find(root, dev.sysmoon.harbour.ui.TopBar::class.java).time != was)
        a.key(up, up); assertTrue("the tabs light up", tabs.wasInvalidated())
        a.key(up); assertTrue("and then the top", top.wasInvalidated())
        c.pause().stop().destroy()
    }

    @Test fun `asked and not answered, it is asked again wherever home opens next`() {
        letMumIn()
        Hub.askWho = true
        val c = home(); assertEquals("who", chooser(c.get()).kind); assertTrue(chooser(c.get()).open)
        // Android starts its own copy of the home screen in front of this one.
        c.pause()
        val d = home()
        assertTrue(chooser(d.get()).open); assertEquals("who", chooser(d.get()).kind)
        c.stop().destroy(); d.pause().stop().destroy()
    }

    @Test fun `a picture that came while the screen was covered fades in by itself`() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        dev.sysmoon.harbour.ui.Kit.load(a)
        var there: dev.sysmoon.harbour.ui.Drawn? = null
        val rail = dev.sysmoon.harbour.ui.Rail(a, object : dev.sysmoon.harbour.ui.Pictures {
            override fun card(card: Card) = there
            override fun lettering(card: Card): Bitmap? = null
            override fun coming(card: Card) = false
            override fun face(profile: Profile): Bitmap? = null
        })
        a.setContentView(rail); looper.idleFor(Duration.ofSeconds(1))
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val picture = dev.sysmoon.harbour.ui.Drawn(BitmapFactory.decodeByteArray(paint(2), 0, paint(2).size), named = true)
        // More than one, as the first is slow to draw, and it's a quick one that used to get stuck.
        val stuck = (1..8).count {
            there = null
            rail.show(listOf(Card("t$it", CardKind.TITLE, "Bluey", "Silo", art = "http://x/$it.png")), "", 0, hot = true, jump = true)
            rail.draw(Canvas(b)); looper.idleFor(Duration.ofSeconds(1)); rail.draw(Canvas(b)); looper.idleFor(Duration.ofSeconds(1))
            there = picture
            shadowOf(rail).clearWasInvalidated()
            rail.draw(Canvas(b)); looper.idleFor(Duration.ofMillis(50))
            !shadowOf(rail).wasInvalidated()
        }
        assertEquals("nobody has pressed anything", 0, stuck)
    }

    /** Down past all the rows, to the controls under them. */
    private fun HomeActivity.room() { val dock = find(window.decorView, Dock::class.java); repeat(8) { if (!dock.up) key(down) }; assertTrue(dock.up) }
    private fun nav(a: HomeActivity) = HomeActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(a) as dev.sysmoon.harbour.core.HomeNav

    @Test fun `what's new waits until someone has said who's watching`() {
        letMumIn()
        val before = Hub.updates
        fun swap(u: Any) = Hub.javaClass.getDeclaredField("updates").apply { isAccessible = true }.set(null, u)
        Hub.prefs.edit().putString("update.was", "0.0.1").commit()
        swap(dev.sysmoon.harbour.link.Updates(org.robolectric.RuntimeEnvironment.getApplication()))
        Hub.askWho = true
        val c = home(); val a = c.get()
        fun said() = HomeActivity::class.java.getDeclaredField("toast").apply { isAccessible = true }.get(a).let { t -> t.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(t) as String }
        assertEquals("who", chooser(a).kind); assertTrue(chooser(a).open)
        assertEquals("", said())
        a.key(back); looper.idle()
        assertEquals("Harbour is now ${BuildConfig.VERSION_NAME}", said())
        c.pause().stop().destroy(); swap(before)
    }

    @Test fun `with the question off, what is highlighted is what opens`() {
        letMumIn()
        Hub.prefs.edit().putBoolean("who.ask", false).commit()
        val c = home(); val a = c.get()
        a.key(down, right)
        assertEquals(1, nav(a).shelf)
        looper.idleFor(Duration.ofMinutes(5))
        a.key(back)
        fun <T> its(name: String) = HomeActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as T
        assertFalse(chooser(a).open)
        assertEquals("on screen and underneath, the same", nav(a).shelf, its<Int>("shownShelf")); assertEquals(0, nav(a).shelf)
        // No waiting for a pause in pressing: they may be holding an arrow down.
        assertTrue(Hub.silo.locked); assertEquals("her rows are gone at once", emptyList<Any>(), its<Array<List<*>>>("shown")[Hub.LIBRARY])
        c.pause().stop().destroy()
    }

    @Test fun `signed out of Silo, a PIN still hides what is on screen`() {
        letMumIn()
        val c = home()
        assertTrue(library().isNotEmpty())
        Hub.prefs.edit().remove("silo.refresh").remove("silo.access").commit()
        c.pause().stop(); c.restart().start().resume(); looper.idle()
        assertTrue(library().isEmpty()); assertTrue(onward().isEmpty())
        c.pause().stop().destroy()
    }

    @Test fun `a PIN taken off in Silo brings the rows back by itself`() {
        people = people.replace(""""name":"Ana Lee","has_pin":false""", """"name":"Ana Lee","has_pin":true""")
        val c = home()
        again(); until("locked") { Hub.silo.locked && library().isEmpty() }
        people = people.replace(""""name":"Ana Lee","has_pin":true""", """"name":"Ana Lee","has_pin":false""")
        again()
        until("hers again") { !Hub.silo.locked && library().firstOrNull()?.second == titles("ana") }
        c.pause().stop().destroy()
    }

    @Test fun `off stays off, even while the lamp is still being dimmed`() {
        val c = home()
        until("the house") { Hub.chips.size == 2 }
        val slow = java.util.concurrent.CountDownLatch(1)
        repeat(3) { Hub.hands.execute { slow.await() } }
        Hub.house.turn(Hub.chips[0], -1, {}) {}; looper.idleFor(Duration.ofMillis(200))
        Hub.house.turn(Hub.chips[0], -1, {}) {}
        // Heating told at the same time has nothing to do with the lamp.
        Hub.house.turn(Hub.chips[1], 1, {}) {}
        Hub.house.press(Hub.chips[0]) {}
        looper.idleFor(Duration.ofSeconds(1)); slow.countDown()
        until("told") { house.asked.count { it.startsWith("light.") } >= 2 && house.asked.any { it.startsWith("climate.") } }
        Thread.sleep(300); looper.idleFor(Duration.ofSeconds(2)); Thread.sleep(300)
        assertEquals("dimmed, then off, and nothing after", listOf("light.turn_on", "light.turn_off"), house.asked.filter { it.startsWith("light.") }.map { it.substringBefore(' ') })
        assertEquals("off", house.states["light.lamp"]!!.getString("s"))
        c.pause().stop().destroy()
    }

    @Test fun `carry on can be cleared`() {
        val c = home(); val a = c.get()
        assertEquals(listOf("Paddington", "Night Boats"), onward().map { it.title })
        a.key(right); a.key(ok); a.reach("more"); a.key(ok)
        shot(a.window.decorView, "n3-episode-menu")
        while (chooser(a).picked!!.id != "drop") { val was = chooser(a).picked!!.id; a.key(down); assertTrue("it's on the list", chooser(a).picked!!.id != was) }
        a.key(ok)
        assertEquals("gone at once", listOf("Paddington"), onward().map { it.title })
        until("told Silo") { asked.any { it.method == "PUT" && it.path == "/api/v2/home/dismissals/next_up/ep9" && JSONObject(it.body).getString("series_id") == "nb" } }
        c.pause().stop().destroy()
    }

    @Test fun `back from watching something, it's first and the highlight is on it`() {
        val c = home(); val a = c.get()
        a.key(right); assertEquals("ep9", onward()[nav(a).card].target)
        a.key(ok, ok); assertEquals("nothing moves while it can still be seen", listOf("Paddington", "Night Boats"), onward().map { it.title })
        c.pause().stop(); assertEquals(listOf("Night Boats", "Paddington"), onward().map { it.title })
        c.start(); assertEquals(dev.sysmoon.harbour.core.Focus(dev.sysmoon.harbour.core.Zone.RAIL, 0), nav(a).focus); c.resume(); shot(a.window.decorView, "n3-back-again")
        c.pause().stop().destroy()
    }

    @Test fun `heating by degrees, by mode and boosted`() {
        val c = home(); val a = c.get(); val root = a.window.decorView
        until("the house") { Hub.chips.size == 2 }
        until("the weather") { Hub.house.weather?.words?.contains("8") == true }
        assertTrue("nothing about its schedule, which it is following", Hub.chips[1].value.endsWith("\u00b0 now"))
        a.room(); a.key(right)
        shot(root, "n4-climate")
        a.key(ok); shot(root, "n4-climate-options")
        assertEquals("nothing is told for looking", 0, house.asked.count { it.startsWith("climate") })
        a.key(ok, right, right, right)
        shot(root, "n4-climate-turning")
        until("told once") { house.asked.any { it.startsWith("climate.set_temperature") } }
        assertEquals(17.5, JSONObject(house.asked.single { it.startsWith("climate") }.substringAfter(' ')).getDouble("temperature"), 0.0)
        a.key(back); looper.idleFor(Duration.ofSeconds(2)); a.key(back)
        a.key(ok, holdMs = 700); a.key(left)
        until("holding goes straight to the temperature") { house.asked.count { it.startsWith("climate.set_temperature") } == 2 }
        a.key(back, ok, down, ok)
        until("boosting") { house.asked.any { it.startsWith("climate.set_preset_mode") && "boost" in it } }
        until("and says so") { "oost" in Hub.chips[1].value }
        shot(root, "n4-climate-boost")
        c.pause().stop().destroy()
    }

    @Test fun `a plug dressed up as a light is found out, once`() {
        house.plugs += "light.lamp"
        val actions = SetupActions { true }
        val c = home(); val a = c.get(); val root = a.window.decorView; val dock = find(root, Dock::class.java)
        until("the house") { Hub.chips.size == 2 }
        assertTrue("it says it can dim", Hub.chips[0].dial != null)
        a.room(); a.key(ok, holdMs = 700); a.key(left, left, left)
        until("told") { house.asked.any { "brightness_pct" in it } }
        until("it can't") { Hub.chips[0].dial == null }
        assertEquals("On", Hub.chips[0].value); assertTrue("the panel stays", dock.up)
        assertEquals("light.lamp", Hub.prefs.getString("ha.plain", ""))
        shot(root, "p1-plug")
        val before = house.asked.size
        a.key(ok, holdMs = 700); looper.idleFor(Duration.ofSeconds(2)); a.key(left, right); looper.idleFor(Duration.ofSeconds(2)); Thread.sleep(100)
        assertFalse("and it isn't offered again", house.asked.drop(before).any { "brightness_pct" in it })
        // If Harbour got it wrong, the phone page puts it right.
        assertEquals("[\"light.lamp\"]", actions.route("/api/state", JSONObject()).getJSONObject("house").getJSONArray("plain").toString())
        assertEquals("[]", actions.route("/api/dims", JSONObject().put("light", "light.lamp").put("on", true)).getJSONObject("house").getJSONArray("plain").toString())
        until("it dims") { Hub.chips.size == 2 && Hub.chips[0].dial != null }
        actions.route("/api/dims", JSONObject().put("light", "switch.x,light.lamp").put("on", false)); assertEquals("", Hub.prefs.getString("ha.plain", ""))
        c.pause().stop().destroy()
    }

    @Test fun `a real light that dims is left alone`() {
        val c = home(); val a = c.get()
        until("the house") { Hub.chips.size == 2 }
        a.room(); a.key(ok, holdMs = 700); a.key(left, left, left)
        until("dimmed") { house.asked.any { "brightness_pct" in it } }
        looper.idleFor(Duration.ofSeconds(12)); Thread.sleep(200); looper.idleFor(Duration.ofSeconds(12))
        assertTrue(Hub.chips[0].dial != null); assertEquals("", Hub.prefs.getString("ha.plain", ""))
        c.pause().stop().destroy()
    }

    // Left alone.

    /** Ana, with another picture to be had of the first thing on her row. */
    private fun ana(): Pair<ActivityController<HomeActivity>, HomeActivity> {
        people = people.replace(""""name":"Ana Lee",""", """"name":"Ana Lee","is_primary":true,""")
        others["paddington"] = other("wide")
        File(Hub.app.cacheDir, "behind").deleteRecursively()
        Hub.silo.loadProfiles(); looper.idleFor(Duration.ofSeconds(1))
        val c = home()
        return c to c.get()
    }
    private fun behind(a: HomeActivity) = its<Any>(a, "director").let { d -> d.javaClass.getDeclaredField("up").apply { isAccessible = true }.get(d) as String? }
    private fun resting(a: HomeActivity) = find(a.window.decorView, dev.sysmoon.harbour.ui.Rest::class.java).let { it.visibility == View.VISIBLE && it.alpha == 1f }

    @Test fun `everyone has pictures from what they're on, until it is turned off`() {
        val (c, a) = ana(); val root = a.window.decorView; val back = find(root, Backdrop::class.java)
        until("Paddington's") { behind(a) != null }
        assertEquals("shaded as landscapes are", Shade.DARK, back.shade)
        still(root, "p2-artwork")
        a.key(right); until("an episode with no other picture") { behind(a) == null }
        a.key(left); until("back") { behind(a) != null }
        dev.sysmoon.harbour.bg.Habits.change(art = dev.sysmoon.harbour.core.Idling.Art.CHILD); looper.idle()
        until("a grown-up's goes") { behind(a) == null }
        a.key(right, left); looper.idleFor(Duration.ofSeconds(3)); assertNull(behind(a))
        dev.sysmoon.harbour.bg.Habits.change(art = dev.sysmoon.harbour.core.Idling.Art.ALL); looper.idle()
        until("and comes back without a press being needed") { behind(a) != null }
        c.pause().stop().destroy()
    }

    /** How bright the cards, words, top line and picture are. */
    private fun dims(a: HomeActivity) = listOf("cards", "words", "top").map { its<View>(a, it).alpha } + (1f - its<View>(a, "veil").alpha)
    private val lit = listOf(1f, 1f, 1f, 1f)
    private fun dimmed(a: HomeActivity) = dims(a).all { it in .35f..<.75f }

    @Test fun `glass is about as dark as what's round it`() {
        fun seen(shade: dev.sysmoon.harbour.ui.Shade, x: Int, y: Int): Float {
            val glass = dev.sysmoon.harbour.link.Art.frosted(Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }, shade)
            return android.graphics.Color.luminance(glass.getPixel(x * glass.width / 1920, y * glass.height / 1080))
        }
        val dark = dev.sysmoon.harbour.ui.Shade.DARK
        assertTrue("under the cards", seen(dark, 300, 950) < .12f); assertTrue("and behind the menus", seen(dark, 200, 80) < .2f); assertTrue("but out in the open it's lighter", seen(dark, 1700, 420) > .3f)
        assertTrue("a child's has only a wash", seen(dev.sysmoon.harbour.ui.Shade.SOFT, 300, 950) > .6f)
    }

    @Test fun `left alone everything dims where it is, and then it rests`() {
        val (c, a) = ana(); val root = a.window.decorView
        until("something to look at") { behind(a) != null }
        a.key(right, left); looper.idleFor(Duration.ofSeconds(2)); val was = behind(a)
        looper.idleFor(Duration.ofSeconds(7)); assertEquals(lit, dims(a))
        looper.idleFor(Duration.ofSeconds(3))
        assertTrue("${dims(a)}", dimmed(a)); assertEquals("nothing moves", 0f, its<View>(a, "cards").translationY)
        still(root, "p3-dimmed")
        looper.idleFor(Duration.ofSeconds(60)); assertEquals("and the film's picture stays", was, behind(a)); assertNotNull(was)
        a.key(up); val tabs = nav(a).focus; looper.idleFor(Duration.ofSeconds(12)); assertTrue(dimmed(a))
        a.key(back); looper.idleFor(Duration.ofSeconds(1)); assertEquals(lit, dims(a)); assertEquals("Back only brings it back", tabs, nav(a).focus)
        a.key(back); assertEquals("and then goes back", dev.sysmoon.harbour.core.Zone.RAIL, nav(a).focus.zone)
        looper.idleFor(Duration.ofSeconds(12)); assertTrue(dimmed(a))
        a.key(ok, holdMs = 700); looper.idleFor(Duration.ofSeconds(1))
        assertEquals(lit, dims(a)); assertTrue("it can be seen, so holding OK opens its list", chooser(a).open); assertEquals("title", chooser(a).kind)
        looper.idleFor(Duration.ofSeconds(30)); assertEquals("not under that", lit, dims(a))
        a.key(back); looper.idleFor(Duration.ofSeconds(12)); assertTrue(dimmed(a))
        a.key(right); looper.idleFor(Duration.ofSeconds(1))
        assertEquals("an arrow goes straight on", 1, nav(a).card); assertEquals(lit, dims(a))
        looper.idleFor(Duration.ofSeconds(170)); assertFalse(resting(a))
        looper.idleFor(Duration.ofSeconds(15)); assertTrue(resting(a))
        a.key(back); looper.idleFor(Duration.ofSeconds(1))
        assertFalse(resting(a)); assertEquals("who", chooser(a).kind); assertTrue(chooser(a).open); assertEquals("as it was, when it clears", lit, dims(a))
        looper.idleFor(Duration.ofSeconds(30)); assertEquals("not while it's asking", lit, dims(a))
        a.key(back); until("the picture is back") { behind(a) != null }; looper.idleFor(Duration.ofSeconds(12)); assertTrue(dimmed(a))
        a.key(ok); looper.idleFor(Duration.ofSeconds(1)); assertTrue(page(a).open)
        a.key(ok); looper.idleFor(Duration.ofSeconds(1))
        assertEquals("OK again plays it", dev.sysmoon.harbour.play.PlayerActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        c.pause().stop().destroy()
    }

    @Test fun `either stage can be longer, or never`() {
        val (c, a) = ana(); val actions = SetupActions { true }
        until("something to look at") { behind(a) != null }
        val state = actions.route("/api/habits", JSONObject().put("aside", 0).put("away", 10)); looper.idle()
        assertEquals(0 to 10, state.getJSONObject("habits").let { it.getInt("aside") to it.getInt("away") })
        looper.idleFor(Duration.ofMinutes(9)); assertEquals(lit, dims(a)); assertFalse(resting(a))
        looper.idleFor(Duration.ofMinutes(2)); assertTrue(resting(a))
        a.key(back); a.key(back); until("the picture is back") { behind(a) != null }
        actions.route("/api/habits", JSONObject().put("aside", 5).put("away", 0)); looper.idleFor(Duration.ofSeconds(8))
        assertTrue("in force at once, with no press", dimmed(a))
        actions.route("/api/habits", JSONObject().put("aside", 7).put("art", "NONSENSE")); assertEquals("only what is offered", 5, dev.sysmoon.harbour.bg.Habits.aside)
        looper.idleFor(Duration.ofHours(1)); assertFalse(resting(a))
        c.pause().stop().destroy()
    }

    @Test fun `with nothing behind them the cards stay as they are`() {
        val c = home(); val a = c.get()
        looper.idleFor(Duration.ofSeconds(60)); assertEquals(lit, dims(a))
        c.pause().stop().destroy()
    }

    @Test fun `the moon starts the screensaver`() {
        val c = home(); val a = c.get(); val root = a.window.decorView
        a.key(up, up, right, right, right); shot(root, "p4-moon")
        a.key(ok); looper.idleFor(Duration.ofSeconds(2)); assertTrue(resting(a))
        a.key(ok); looper.idleFor(Duration.ofSeconds(1)); assertFalse(resting(a)); assertEquals("who", chooser(a).kind)
        a.key(back, up, up, right, right, right)
        // Held down, it keeps on repeating after the screensaver has started.
        val t = android.os.SystemClock.uptimeMillis()
        for (i in 0..20) a.dispatchKeyEvent(KeyEvent(t, t + i * 60, KeyEvent.ACTION_DOWN, ok, i))
        a.dispatchKeyEvent(KeyEvent(t, t + 1300, KeyEvent.ACTION_UP, ok, 0)); looper.idleFor(Duration.ofSeconds(2))
        assertTrue(resting(a))
        a.key(back); a.key(back)
        // From the settings, and from a phone.
        a.key(KeyEvent.KEYCODE_MENU, down, down, down, down, down, down, down, ok); shot(root, "p4-idle"); assertEquals("idle", chooser(a).kind)
        a.key(down, ok); assertEquals(20, dev.sysmoon.harbour.bg.Habits.aside); a.key(down, ok); assertEquals(5, dev.sysmoon.harbour.bg.Habits.away)
        a.key(left, left); assertEquals("and back again", 2, dev.sysmoon.harbour.bg.Habits.away); a.key(right); assertEquals(3, dev.sysmoon.harbour.bg.Habits.away); assertEquals("without going anywhere", "away", chooser(a).picked!!.id)
        val since = android.os.SystemClock.uptimeMillis(); for (i in 0..9) a.dispatchKeyEvent(KeyEvent(since, since + i * 60, KeyEvent.ACTION_DOWN, right, i)); a.dispatchKeyEvent(KeyEvent(since, since + 600, KeyEvent.ACTION_UP, right, 0)); assertEquals("one press, however long", 5, dev.sysmoon.harbour.bg.Habits.away)
        a.key(back); assertEquals("back to the list it came from", "settings", chooser(a).kind); a.key(ok, down, down, down, ok); looper.idleFor(Duration.ofSeconds(2))
        assertTrue(resting(a)); a.key(back); a.key(back); looper.idleFor(Duration.ofSeconds(1)); assertFalse(resting(a))
        SetupActions { true }.route("/api/rest", JSONObject()); looper.idleFor(Duration.ofSeconds(2)); assertTrue(resting(a))
        c.pause().stop().destroy()
        org.junit.Assert.assertThrows(IllegalStateException::class.java) { SetupActions { true }.route("/api/rest", JSONObject()) }
    }

    // Apps.

    private fun install(vararg names: String) {
        val pm = shadowOf(Hub.app.packageManager)
        for (n in names) {
            val at = android.content.ComponentName("app.${n.lowercase()}", "app.${n.lowercase()}.Main")
            pm.addOrUpdateActivity(android.content.pm.ActivityInfo().apply { packageName = at.packageName; name = at.className; nonLocalizedLabel = n; exported = true
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = at.packageName; nonLocalizedLabel = n } })
            pm.addIntentFilterForActivity(at, android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
    }
    private fun row() = Hub.cards(Hub.APPS).map { it.title }

    @Test fun `each person has apps of their own`() {
        // As it was when everyone shared one list.
        Hub.prefs.edit().putString("apps.order", "app:app.netflix\napp:app.plex\napp:app.zoom").putString("apps.hidden", "app:app.zoom").commit()
        Hub.apps.javaClass.getDeclaredField("who").apply { isAccessible = true }.set(Hub.apps, "nobody")
        install("Netflix", "Plex", "Zoom")
        Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false)
        val c = home(); val a = c.get(); val root = a.window.decorView
        Hub.apps.present(); Hub.apps.refresh()
        until("apps") { row() == listOf("Netflix", "Plex", "Choose apps") }
        looper.idleFor(Duration.ofSeconds(1))
        a.key(up, right, right, down)
        a.key(ok, holdMs = 700); a.key(down, ok)
        assertEquals(listOf("Plex", "Choose apps"), row())
        Hub.silo.choose("kids"); looper.idle()
        assertEquals("theirs is still the one everyone had", listOf("Netflix", "Plex", "Choose apps"), row())
        looper.idleFor(Duration.ofSeconds(1)); a.key(right, right, ok); shot(root, "p5-choose")
        assertTrue(find(root, Chooser::class.java).let { ch -> Chooser::class.java.declaredFields.any { f -> f.isAccessible = true; (f.get(ch) as? String)?.contains("For Kids") == true } })
        a.key(right, ok); assertEquals(listOf("Netflix", "Choose apps"), row()); a.key(back)
        Hub.silo.choose("ana"); looper.idle(); assertEquals(listOf("Plex", "Choose apps"), row())
        Hub.silo.choose("kids"); looper.idle(); assertEquals(listOf("Netflix", "Choose apps"), row())
        assertEquals("app:app.zoom", Hub.prefs.getString("apps.hidden", ""))
        c.pause().stop().destroy()
    }

    /** A pack with these pictures, as if it had been installed and read. */
    private fun pack(id: String, vararg pictures: String) {
        shadowOf(Hub.app.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = id; lastUpdateTime = 5; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = id } })
        val packs = Hub.packs.javaClass; val opened = packs.declaredClasses.first { it.simpleName == "Opened" }.declaredConstructors.first().apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (packs.getDeclaredField("opened").apply { isAccessible = true }.get(Hub.packs) as MutableMap<String, Any>)[id] = opened.newInstance(dev.sysmoon.harbour.core.Pack(pictures.map { "" to it }), Hub.app.resources, 5L, { it: String -> it != "never_made" })
        packs.getDeclaredField("all").apply { isAccessible = true }.set(Hub.packs, listOf(dev.sysmoon.harbour.link.IconPacks.Found(id, "Some Icons")))
    }

    @Test fun `any icon in a pack can be found from the TV, and worn`() {
        install("Netflix", "Plex")
        Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false); Hub.apps.refresh()
        until("apps") { "Plex" in row() }
        val c = home(); val a = c.get(); val root = a.window.decorView; val browse = find(root, dev.sysmoon.harbour.ui.Browse::class.java)
        @Suppress("UNCHECKED_CAST") fun found() = (browse.javaClass.getDeclaredField("cards").apply { isAccessible = true }.get(browse) as List<Card>).map { it.big }
        looper.idleFor(Duration.ofSeconds(1))
        pack("a.pack", "zebra", "youtube", "never_made", "youtube_kids", "apple_tv", "bbc_iplayer")
        a.key(up, right, right, down); a.key(ok, holdMs = 700); a.key(down, down, ok); assertEquals("face", chooser(a).kind)
        val app = Hub.cards(Hub.APPS).first()
        a.key(right); assertEquals("All icons", chooser(a).picked!!.label); a.key(ok); assertTrue(browse.open); assertFalse(chooser(a).open)
        until("all of them, by name") { found() == listOf("apple tv", "bbc iplayer", "youtube", "youtube kids", "zebra") }
        shot(root, "p6-icons")
        for (l in "you") a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.keyCodeFromString("KEYCODE_" + l.uppercase())))
        until("those called that") { found() == listOf("youtube", "youtube kids") }
        a.key(back); assertEquals("back to where it was opened", "face", chooser(a).kind); assertTrue(chooser(a).open); assertFalse(browse.open)
        a.key(right, ok); until("again") { found().size == 5 }
        a.key(right, right, right, right, right, right); a.key(right, right); assertEquals("youtube", browse.picked!!.title)
        a.key(back); assertTrue("first back to the letters", browse.typing); a.key(right, left, left, ok)
        assertFalse(browse.open); assertFalse(chooser(a).open); assertNull(shadowOf(a).nextStartedActivity)
        assertEquals(dev.sysmoon.harbour.core.Face.pack("a.pack", "apple_tv", 5), Hub.cards(Hub.APPS).first { it.id == app.id }.art)
        c.pause().stop().destroy()
        Hub.packs.look()
    }

    @Test fun `an app can wear a picture of yours`() {
        install("Netflix", "Plex")
        Hub.apps.javaClass.getDeclaredField("loaded").apply { isAccessible = true }.set(Hub.apps, false); Hub.apps.refresh()
        until("apps") { "Plex" in row() && "Netflix" in row() }
        val actions = SetupActions { true }
        fun plex() = Hub.cards(Hub.APPS).first { it.title == "Plex" }
        val plain = plex().picture
        val ours = java.util.Base64.getEncoder().encodeToString(paint(2, 400, 400))
        actions.route("/api/apps/upload", JSONObject().put("app", "app:app.plex").put("picture", "data:image/png;base64,$ours"))
        val worn = plex(); assertTrue(worn.art.startsWith("file:")); assertFalse(worn.picture == plain)
        assertEquals("the shape of a card", 16f / 9, Hub.art.worn(worn.art).let { it.width.toFloat() / it.height }, .02f)
        assertTrue(actions.route("/api/apps", JSONObject()).getJSONArray("apps").let { l -> List(l.length()) { l.getJSONObject(it) } }.first { it.getString("name") == "Plex" }.getBoolean("chosen"))
        val kept = File(Hub.app.filesDir, "icons"); assertEquals(1, kept.list()!!.size)
        fun refused(path: String, vararg o: Pair<String, String>) = org.junit.Assert.assertThrows(Exception::class.java) { actions.route(path, JSONObject(o.toMap())) }
        refused("/api/apps/upload", "app" to "app:app.plex", "picture" to java.util.Base64.getEncoder().encodeToString("not a picture".toByteArray()))
        assertEquals("nothing of it is left behind", 1, kept.list()!!.size); assertEquals(worn.art, plex().art)
        refused("/api/apps/face", "app" to "app:app.plex", "face" to "file:../../shared_prefs/x"); refused("/api/apps/face", "app" to "app:app.plex", "face" to "pack:not.here/x@1"); refused("/api/apps/pack", "id" to "not.here"); refused("/api/apps/face", "app" to "app:app.gone")
        actions.route("/api/apps/face", JSONObject().put("app", "app:app.plex")); looper.idle()
        assertEquals("", plex().art); assertEquals(plain, plex().picture); until("the old picture is thrown away") { kept.list()!!.isEmpty() }
    }

    @Test fun `messages from automations`() {
        val actions = SetupActions { true }
        val c = home(); val a = c.get(); val root = a.window.decorView
        until("connected") { house.listening == 1 }
        assertEquals("nothing is added to Home Assistant unasked", 0, house.registered.size)
        val state = actions.route("/api/notices", JSONObject().put("on", true)).let { actions.route("/api/state", JSONObject()) }.getJSONObject("house")
        assertEquals("notify.mobile_app_den_tv", state.getString("action")); assertTrue(state.getBoolean("told"))
        val r = house.registered.values.single()
        assertEquals("Den TV", r.getString("device_name")); assertTrue(r.getJSONObject("app_data").getBoolean("push_websocket_channel"))
        until("listening for them") { house.reading() == 1 }
        val card = find(root, Doorstep::class.java)
        house.notify("The washing machine has finished. It has been going since ten this morning, so it may want emptying.", "Laundry")
        until("the card") { card.visibility == View.VISIBLE && card.notice?.title == "Laundry" }
        shot(root, "n5-notice")
        house.notify("With a picture", "Garden", """{"image":"/washing.jpg","tag":"garden","color":"#6FBF73"}""")
        until("the next, once the first has had its time") { card.notice?.title == "Garden" }
        shot(root, "n5-notice-picture")
        house.notify("clear_notification", null, """{"tag":"garden"}""")
        until("taken back") { card.notice == null }
        // It restarts. It takes calls long before it's ready to send anything, or even to know this TV.
        house.starting = true; val before = house.begged
        Hub.house.restart()
        until("it isn't ready") { Hub.house.deaf }
        fun page() = actions.route("/api/state", JSONObject()).getJSONObject("house")
        assertTrue("the page can say so", page().getBoolean("deaf")); assertTrue("it's still wanted", page().getBoolean("told"))
        assertEquals(before + 1, house.begged); assertEquals(0, house.reading())
        looper.idleFor(Duration.ofSeconds(31)); until("asked again") { house.begged == before + 2 }
        val known = java.util.HashMap(house.registered); house.registered.clear(); house.starting = false
        looper.idleFor(Duration.ofSeconds(31)); until("it hasn't got as far as this TV") { house.begged == before + 3 }
        assertTrue("which isn't being told to go away", Hub.house.told); house.registered += known
        looper.idleFor(Duration.ofSeconds(31)); until("ready") { house.reading() == 1 && !Hub.house.deaf }
        assertFalse(page().getBoolean("deaf"))
        house.notify("Unloaded", "Dishwasher")
        until("messages again, with nobody having touched anything") { card.notice?.title == "Dishwasher" }
        looper.idleFor(Duration.ofMinutes(2)); Thread.sleep(200); assertEquals("asked no more than it needs", before + 4, house.begged)
        house.registered.clear()
        Hub.house.restart()
        until("removed in Home Assistant means off here") { !Hub.prefs.getBoolean("ha.told", true) && !Hub.house.told }
        looper.idleFor(Duration.ofMinutes(2)); Thread.sleep(200)
        assertEquals("and it isn't put back", 0, house.registered.size)
        c.pause().stop().destroy()
    }
}
