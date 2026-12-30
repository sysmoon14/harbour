package dev.sysmoon.harbour

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.bg.Backdrop
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.core.Sign
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.LiveLink
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.Browse
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.Doorstep
import dev.sysmoon.harbour.ui.WishPage
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** Asking for what Silo hasn't got, and being reminded of what's on later. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class AskingTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<Asked>()
    @Volatile private var slow: Long? = null
    /** Silo's library doesn't answer until this is opened. */
    @Volatile private var shut: CountDownLatch? = null
    private lateinit var web: StandIn
    private lateinit var tv: StandIn
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()

    // Silo's requests, as its own answers look.
    private val requests = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var open = true
    @Volatile private var refuse = 0
    private val missing = listOf("Faraway Hill" to "movie", "Farewell, Captain" to "movie", "As Far as the River" to "movie", "Far and Away North" to "movie", "The Farrier" to "series")

    private fun request(n: Int): String = requests.firstOrNull { it.getInt("tmdb_id") == n && it.getString("state") != "cancelled" }
        ?.let { """{"state":"${it.getString("state")}","requestable":false,"reason":"already_requested","request_id":"${it.getString("id")}","requested_by_viewer":true}""" } ?: """{"requestable":true}"""
    private fun entry(n: Int, more: String = "") = missing[n - 1].let { (t, type) ->
        """{"media_type":"$type","tmdb_id":$n,"title":"$t","year":${2020 + n},"overview":"A mapmaker sets out to prove that the last blank space on her map is empty. It isn't, and it would rather not be drawn.","poster_path":"/p.png","backdrop_path":${if (n == 3) "null" else "\"/$n.png\""},"availability":"missing","request":${request(n)}$more}"""
    }

    // Reminders for live TV.
    private val bells = CopyOnWriteArrayList<JSONObject>()
    private val due = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var old = false
    @Volatile private var deaf = false
    @Volatile private var short: String? = null
    private val start = System.currentTimeMillis() - 900_000
    private val listing = listOf("The Build-up", "City v Rovers", "Highlights of the Week", "Darts from the Hall", "Overnight Golf").mapIndexed { i, t -> Triple(t, start + i * 3_600_000L, start + (i + 1) * 3_600_000L) }

    private fun paint(n: Int, w: Int = 640, h: Int = 360): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val hue = n * 67f
        Canvas(b).apply {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.HSVToColor(floatArrayOf(hue % 360, .55f, .75f)), Color.HSVToColor(floatArrayOf((hue + 50) % 360, .7f, .3f)), Shader.TileMode.CLAMP) })
            drawCircle(w * .7f, h * .38f, h * .24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((hue + 180) % 360, .35f, .92f)) })
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Before fun open() {
        // The first picture has to be opened on this thread, or the ones opened on others bring the whole run down.
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(File(Hub.app.cacheDir, "warm.png").apply { writeBytes(paint(1, 2, 2)) })).recycle()
        Later.start(looper)
        val art = (0..5).associateWith { paint(it) }
        val poster = paint(4, 400, 600)
        web = StandIn { x ->
            asked += x
            val path = x.path.removePrefix("/api/v2")
            val q = x.query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            when {
                path.startsWith("/t/") -> Answer(200, file = path.substringAfterLast('/').substringBefore('.').toIntOrNull()?.let { art[it % 6] } ?: poster)
                path == "/profiles" -> Answer(200, """{"items":[{"id":"ana","name":"Ana Lee"},{"id":"kid","name":"Kit","is_child":true}]}""")
                path == "/home/sections" -> Answer(200, """{"sections":[]}""")
                path == "/catalog" -> shut?.await().let { Answer(200, JSONObject().put("items", JSONArray(listOf("Far From Home", "The Far Shore").plus(requests.filter { it.getString("state") == "available" }.map { it.getString("title") })
                    .filter { q["q"]!!.lowercase() in it.lowercase() }.map { JSONObject().put("content_id", it.lowercase().replace(' ', '-')).put("type", "movie").put("title", it).put("year", 2019).put("runtime", 100) })).toString()) }
                path.startsWith("/watched/") -> Answer(204, "")
                path.endsWith("/verify-pin") -> Answer(200, """{"valid":false}""")
                path == "/requests/status" -> Answer(200, """{"state":"available","allowed":$open,"requests_enabled":$open}""")
                path == "/requests/search" -> Answer(200, """{"results":[${missing.indices.filter { q["q"]!!.lowercase() in missing[it].first.lowercase() }.joinToString(",") { entry(it + 1) }}]}""")
                path == "/requests/mine" -> Answer(200, JSONObject().put("items", JSONArray(requests)).toString())
                path.startsWith("/requests/detail/") -> path.substringAfterLast('/').toInt().let { n -> Answer(200, entry(n, if (n == 5) ""","content_rating":"15","genres":["Drama"],"seasons":[${(1..4).joinToString(",") { s -> """{"season_number":$s,"episode_count":8,"air_date":"202$s-01-01","availability":"missing"}""" }}]""" else ""","runtime":112,"content_rating":"12","genres":["Adventure","Drama"]""")) }
                path == "/requests" && x.method == "POST" -> if (refuse > 0) Answer(refuse) else {
                    val b = JSONObject(x.body)
                    val r = JSONObject(x.body).put("id", "r${requests.size + 1}").put("state", "approved").put("status", "approved").put("seasons", b.optJSONArray("seasons") ?: JSONArray())
                    requests.add(0, r); Answer(201, r.toString())
                }
                path.endsWith("/cancel") -> { requests.first { it.getString("id") == path.split('/')[2] }.put("state", "cancelled"); Answer(200, "{}") }
                else -> Answer(404)
            }
        }
        tv = StandIn { x ->
            asked += x
            when {
                x.path == "/api/favourites" -> Answer(200, """[{"id":"one","name":"Sport One","tvgId":"SportOne.uk"},{"id":"two","name":"Bravo","tvgId":"Bravo.uk"}]""")
                x.path == "/api/favourites/now" -> short?.let { Answer(200, it) } ?: Answer(200, """[{"id":"one","title":"${listing[0].first}","start":${listing[0].second},"stop":${listing[0].third},"next":"${listing[1].first}","nextStop":${listing[1].third}}]""")
                x.path == "/api/popular/now" -> Answer(200, "[]")
                old -> Answer(404)
                x.path == "/api/programmes" -> {
                    slow?.let { Thread.sleep(it) }
                    Answer(200, JSONArray(listing.filter { (t, _, _) -> URLDecoder.decode(x.query.substringAfter("q="), "UTF-8").lowercase() in t.lowercase() }.map { (t, from, to) ->
                        JSONObject().put("channel", JSONObject("""{"id":"one","name":"Sport One","tvgId":"SportOne.uk"}""")).put("title", t).put("start", from).put("stop", to).put("reminder", bells.any { it.getLong("start") == from }) }).toString())
                }
                x.path == "/api/programmes/past" -> Answer(200, if ("the" !in x.query) "[]" else """[{"channel":{"id":"one","name":"Sport One","tvgId":"SportOne.uk"},"title":"The Final Again","start":${listing[0].second - 7_200_000},"stop":${listing[0].second - 3_600_000}}]""")
                x.path == "/api/channels" -> Answer(200, if ("the" in x.query) """[{"id":"far","name":"The Other Channel"},{"id":"odd","name":"Not Another"}]""" else "[]")
                x.path == "/api/channels/one/later" -> Answer(200, JSONArray(listing.map { (t, from, to) -> JSONObject().put("title", t).put("start", from).put("stop", to).put("reminder", bells.any { it.getLong("start") == from }) }).toString())
                x.path == "/api/channels/two/later" -> Answer(200, "[]")
                x.path == "/api/reminders" && x.method == "GET" -> Answer(200, JSONArray(bells).toString())
                x.path == "/api/reminders" -> if (deaf) Answer(500) else {
                    val b = JSONObject(x.body); val from = b.getLong("start"); val p = listing.first { it.second == from }
                    bells.removeIf { it.getLong("start") == from }
                    if (b.getBoolean("on")) bells += JSONObject().put("channelId", b.getString("channelId")).put("channel", "Sport One").put("title", p.first).put("start", from).put("stop", p.third)
                    Answer(200, """{"ok":true}""")
                }
                x.path == "/api/reminders/take" -> { val all = JSONArray(due).toString(); due.clear(); Answer(200, all) }
                else -> Answer(404)
            }
        }
        Wanted.PICTURES = web.url + "/t"
        Hub.live.pretend = Wired { tv.url }
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", web.url).putString("silo.refresh", "r").putString("silo.access", "a").putString("silo.profile", "ana").commit()
        reset()
        Hub.silo.loadProfiles()
        until("profiles") { Hub.silo.profiles.size == 2 }
        Hub.askWho = false
    }

    /** What the app remembers from one test to the next. */
    private fun reset() {
        fun set(on: Any, vararg to: Pair<String, Any?>) = to.forEach { (name, v) -> on.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(on, v) }
        set(Hub.live, "at" to 0L, "bells" to null, "heard" to false)
        set(Hub.wishes, "at" to 0L, "whose" to "")
        for (name in listOf("mine", "seen")) (Hub.wishes.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(Hub.wishes) as MutableMap<*, *>).clear()
        set(Hub.silo, "profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)
    }

    @After fun close() {
        shut?.countDown()
        if (::c.isInitialized) c.pause().stop().destroy()
        Hub.overlay = null
        web.close(); tv.close()
        Wanted.PICTURES = "https://image.tmdb.org/t/p"
        Hub.live.pretend = null
        Hub.prefs.edit().clear().commit()
        reset()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + asked.joinToString("\n") { "${it.method} ${it.path}?${it.query} ${it.body}" } + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n", "\n") { it.msg })
    }
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private fun type(s: String) = s.forEach { key(KeyEvent.KEYCODE_A + (it - 'a')) }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK; private val find = KeyEvent.KEYCODE_SEARCH

    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private val browse get() = find(Browse::class.java)
    private val page get() = find(WishPage::class.java)
    private val list get() = find(Chooser::class.java)
    private val details get() = find(DetailsPage::class.java)
    private fun cards() = browse.cards
    private fun home() { c = Robolectric.buildActivity(HomeActivity::class.java).setup(); looper.idleFor(Duration.ofSeconds(1)) }
    private fun posts(path: String) = asked.filter { it.method == "POST" && it.path.endsWith(path) }

    @Before fun clearGlass() = dev.sysmoon.harbour.ui.Glass.behind(null)

    private fun shot(name: String) {
        val view = a.window.decorView
        System.getenv("HARBOUR_SCENE")?.let { f -> val b = BitmapFactory.decodeFile(f); find(Backdrop::class.java).show(b, Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK)) }
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(5) { view.draw(Canvas(b)); Thread.sleep(100); looper.idleFor(Duration.ofMillis(300)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun ready() { home(); until("Silo says asking is allowed") { Hub.wishes.on } }

    @Test fun `what isn't in the library comes underneath, and is asked for from its own page`() {
        ready()
        key(find); type("far")
        until("the library's own") { cards().size >= 2 }
        assertEquals(listOf("Far From Home", "The Far Shore"), cards().take(2).map { it.title })
        // On to the second of yours before the others come.
        key(right, right, right, right, right, right, right); val on = browse.picked
        until("the rest") { cards().size == 7 }
        assertEquals("the highlight stays where it was", on, browse.picked)
        assertEquals(listOf(Sign.NONE, Sign.NONE) + List(5) { Sign.WANT }, cards().map { it.mark })
        assertEquals("asked once, for all that was typed", 1, asked.count { it.path.endsWith("/requests/search") })
        while (browse.picked?.title != "Faraway Hill") { if (browse.typing) key(right) else if (!browse.move(dev.sysmoon.harbour.core.Dir.DOWN)) break else browse.move(dev.sysmoon.harbour.core.Dir.LEFT) }
        assertEquals("Faraway Hill", browse.picked?.title)
        shot("a1-search")
        key(ok)
        assertTrue("its page is up at once", page.open); assertEquals("Faraway Hill", page.wish?.title)
        until("the rest of it") { page.wish?.facts == "1 h 52 min \u00b7 12 \u00b7 Adventure, Drama" }
        assertTrue("nothing has been asked for by looking", posts("/requests").isEmpty())
        shot("a2-page")
        key(KeyEvent.KEYCODE_MENU); assertTrue("the settings, over it", list.open); assertEquals("settings", list.kind); key(back); assertFalse(list.open); assertTrue(page.open)
        key(right, ok); assertFalse("Not now", page.open); assertTrue(browse.open); assertTrue(posts("/requests").isEmpty())
        key(ok); key(ok); key(ok)
        until("it has been asked for") { !page.open }
        assertEquals("a second press asks for nothing", 1, posts("/requests").size)
        JSONObject(posts("/requests").single().body).let { assertEquals(1, it.getInt("tmdb_id")); assertEquals("movie", it.getString("media_type")); assertFalse(it.has("seasons")) }
        assertEquals("ana", posts("/requests").single().headers["x-profile-id"])
        assertEquals(Sign.ASKED, cards().first { it.title == "Faraway Hill" }.mark)
        assertEquals("Faraway Hill", browse.picked?.title)
        shot("a3-asked")
        // Looking again, it can be taken back.
        key(ok); until("its page") { page.open }
        shot("a4-asked-page")
        key(ok); assertFalse("the first button only closes it", page.open)
        key(ok, right, ok); until("taken back") { !page.open }
        assertEquals(1, posts("/cancel").size); assertEquals(Sign.WANT, cards().first { it.title == "Faraway Hill" }.mark)
    }

    private val note get() = Browse::class.java.getDeclaredField("note").apply { isAccessible = true }.get(browse) as String
    /** What the library has been searched for. */
    private fun sought() = asked.filter { it.path.endsWith("/api/v2/catalog") }.map { it.query.substringAfter("q=").substringBefore('&') }
    /** A letter, and then a look at the screen before the next. */
    private fun slowly(s: String) = s.forEach { type("$it"); repeat(8) { looper.idleFor(Duration.ofMillis(50)); Thread.sleep(10) } }

    @Test fun `what's here is found at once, however long Silo takes`() {
        ready(); until("the channels") { Hub.cards(Hub.LIVE).size >= 2 }
        shut = CountDownLatch(1)
        key(find); type("bra"); until("a channel") { cards().map { it.title } == listOf("Bravo") }
        assertEquals("Searching\u2026", note); shot("a1-waiting")
        // What's on TV waits a moment, as Silo's go above it. Not for as long as Silo likes.
        key(KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_DEL); type("the")
        until("what's on TV") { cards().any { it.title == "Highlights of the Week" } }
        assertEquals("Searching\u2026", note); assertTrue(cards().none { it.id.startsWith("silo:") })
        repeat(7) { key(right) }; assertFalse(browse.typing); val on = browse.picked!!; val at = cards().indexOf(on)
        shut!!.countDown()
        until("the library, above it") { cards().first().title == "The Far Shore" }
        assertEquals("the highlight stays where it was", on.id, browse.picked!!.id); assertEquals(at + 1, cards().indexOfFirst { it.id == on.id })
        assertTrue(note, note.endsWith(" results"))
        // On the letters it's on nothing yet, so the first there is comes first.
        shut = CountDownLatch(1); key(find); type("the"); until("what's on TV") { cards().isNotEmpty() }; assertTrue(browse.typing)
        shut!!.countDown(); until("the library") { cards().first().id.startsWith("silo:") }
        repeat(6) { key(right) }; assertEquals("The Far Shore", browse.picked!!.title)
    }

    @Test fun `nothing they've typed past is asked for, and nothing else waits for it`() {
        ready(); shut = CountDownLatch(1)
        key(find); slowly("fars"); assertEquals("two at once", listOf("fa", "far"), sought())
        val done = CopyOnWriteArrayList<String>()
        Hub.silo.unlock(Hub.silo.profiles[1], "1234", { true }) { done += "PIN" }
        Hub.silo.seen(Card("silo:x", CardKind.TITLE, "X", "Silo", silo = dev.sysmoon.harbour.core.SiloFacts("x", "movie")), true) { done += "watched" }
        Hub.live.ask("A channel", { 5 }) { done += "channel" }
        until("all three") { done.size == 3 }; assertEquals(listOf("fa", "far"), sought())
        slowly("h"); shut!!.countDown()
        until("the last of them") { note.startsWith("Nothing called") }; assertEquals(listOf("fa", "far", "farsh"), sought())
        // What fewer letters found does until there's an answer for these, if it still belongs.
        key(find); slowly("far"); until("both") { cards().size >= 2 }
        shut = CountDownLatch(1); key(KeyEvent.KEYCODE_SPACE); type("f")
        until("only that") { cards().map { it.title } == listOf("Far From Home") }; assertEquals("Searching\u2026", note)
        shut!!.countDown(); until("and so it was") { note == "1 result" }
    }

    @Test fun `it says when Silo isn't there, and still has what it can`() {
        ready(); until("the channels") { Hub.cards(Hub.LIVE).size >= 2 }
        web.close()
        key(find); type("bravo"); until("that much") { note == "1 result \u00b7 Silo isn't answering" }; assertEquals("Bravo", cards().single().title); shot("a1-silent")
        key(find); type("zzz"); until("or nothing") { note == "Silo isn't answering" }; assertTrue(cards().isEmpty())
    }

    @Test fun `a show is asked for by the series`() {
        ready()
        key(find); type("farrier")
        until("found") { cards().singleOrNull()?.title == "The Farrier" }
        key(right, right, right, right, right, right, right, ok)
        // OK before its series are known presses nothing.
        if (page.wish?.parts?.isEmpty() == true) { key(ok); assertTrue(page.open) }
        until("its series") { page.wish?.parts?.size == 4 }
        assertEquals("the first that isn't here", listOf(1), page.wanted)
        shot("a5-show")
        key(up, right, ok); assertEquals(listOf(1, 2), page.wanted)
        key(left, ok); assertEquals(listOf(2), page.wanted)
        key(right, right); shot("a6-show-chosen")
        key(down, ok)
        until("asked for") { !page.open }
        assertEquals("[2]", JSONObject(posts("/requests").single().body).getJSONArray("seasons").toString())
    }

    @Test fun `it says when Silo won't, and asks for nothing twice`() {
        ready()
        key(find); type("hill"); until("found") { cards().size == 1 }
        key(right, right, right, right, right, right, right, ok); until("its page") { page.wish?.facts?.isNotEmpty() == true }
        refuse = 429; key(ok)
        until("the answer") { shot("a7-refused"); true }
        assertTrue(page.open); assertEquals(1, posts("/requests").size)
        looper.idleFor(Duration.ofSeconds(90)); assertEquals("it doesn't try again by itself", 1, posts("/requests").size)
        assertEquals(Sign.WANT, cards().single().mark)
        refuse = 0; key(ok); until("asked for") { !page.open }
        assertEquals(2, posts("/requests").size)
    }

    @Test fun `what's on its way is on the search page before you type`() {
        val fresh = java.time.Instant.now().toString()
        requests += JSONObject(entry(1)).put("id", "r1").put("state", "processing").put("download", JSONObject().put("phase", "downloading").put("percent", 43).put("updated_at", fresh))
        requests += JSONObject(entry(5)).put("id", "r2").put("state", "approved").put("seasons", JSONArray(listOf(1)))
        requests += JSONObject(entry(3)).put("id", "r3").put("state", "pending")
        requests += JSONObject(entry(2)).put("id", "r4").put("state", "available")
        ready(); until("what's on its way") { Hub.wishes.way().size == 3 }
        key(find)
        assertEquals("there at once, and not what has already come", listOf("Faraway Hill", "The Farrier", "As Far as the River"), cards().map { it.title })
        shot("a8-way")
        type("z"); looper.idleFor(Duration.ofSeconds(1)); assertTrue("gone once you type", cards().isEmpty())
        key(KeyEvent.KEYCODE_DEL); assertEquals("and back when you don't", 3, cards().size)
        // Kept for next time.
        assertEquals(3, Wanted.list(Hub.prefs.getString("wish.mine.ana", "")!!).size)
    }

    @Test fun `a child can ask for as much as Silo lets them`() {
        Hub.silo.choose("kid"); until("the child") { Hub.silo.young }
        until("Silo says they may") { Hub.wishes.on }
        home(); asked.clear()
        key(find); type("far"); until("what isn't here, under what is") { cards().any { it.kind == CardKind.WISH } }
        assertTrue("asked as them", asked.filter { "/requests" in it.path }.let { all -> all.isNotEmpty() && all.all { it.headers["x-profile-id"] == "kid" } })
        shot("a8-child")
        val before = requests.size
        // Silo is asked for it as the child, so it's Silo's rules for them that count, and its yes that's needed.
        assertNull(Hub.wishes.ask(Hub.wishes.of(cards().first { it.kind == CardKind.WISH })!!.ask(emptyList()), Hub.silo.profile!!, null))
        assertEquals(before + 1, requests.size)
        assertEquals("kid", asked.last { it.method == "POST" && it.path.endsWith("/requests") }.headers["x-profile-id"])
    }

    @Test fun `a child Silo won't let ask isn't offered any of it`() {
        open = false
        Hub.silo.choose("kid"); until("the child") { Hub.silo.young }
        until("Silo has been asked") { asked.any { it.path.endsWith("/requests/status") && it.headers["x-profile-id"] == "kid" } }
        home(); asked.clear()
        key(find); type("far"); until("the library's own") { cards().size == 2 }
        looper.idleFor(Duration.ofSeconds(5)); Thread.sleep(200); looper.idle()
        assertEquals(2, cards().size)
        assertTrue(asked.none { it.path.endsWith("/requests/search") })
    }

    @Test fun `what's on TV is in search, to watch now or be reminded of`() {
        ready()
        until("the channels") { Hub.cards(Hub.LIVE).size >= 2 }
        key(find); type("the")
        until("what's on TV, and what has been") { cards().count { it.id.startsWith("tv:") } == 4 }
        assertEquals("the library is first", "silo:", cards().first().id.take(5))
        val tv = cards().filter { it.id.startsWith("tv:") }
        assertEquals("channels by name come first, and what can be watched again last", listOf("The Other Channel", "The Build-up", "Highlights of the Week", "Darts from the Hall", "The Final Again"), cards().filter { it.kind == CardKind.CHANNEL }.map { it.title })
        assertEquals(listOf("The Build-up", "Highlights of the Week", "Darts from the Hall", "The Final Again"), tv.map { it.title })
        until("and what could be asked for, last") { cards().last().kind == CardKind.WISH }
        shot("a8-tv-search")
        fun go(title: String) {
            val to = cards().indexOfFirst { it.title == title }
            while (browse.typing) key(right)
            repeat(30) {
                val at = cards().indexOf(browse.picked)
                if (at < to) { if (!browse.move(dev.sysmoon.harbour.core.Dir.RIGHT)) browse.move(dev.sysmoon.harbour.core.Dir.DOWN) }
                else if (at > to) { browse.move(dev.sysmoon.harbour.core.Dir.LEFT); if (browse.typing) { key(right); browse.move(dev.sysmoon.harbour.core.Dir.UP) } }
            }
            assertEquals(title, browse.picked?.title)
        }
        go("Highlights of the Week"); key(ok)
        assertEquals("a bell at once", Sign.BELL, browse.picked?.mark)
        until("it's set") { bells.size == 1 }
        assertEquals(listing[2].second, bells.single().getLong("start")); assertTrue("still searching", browse.open)
        shot("a9-tv-reminder")
        key(ok); assertEquals(Sign.NONE, browse.picked?.mark); until("taken off") { bells.isEmpty() }
        // One that couldn't be set has no bell in the end.
        deaf = true; key(ok); assertEquals(Sign.BELL, browse.picked?.mark); until("put right") { browse.picked?.mark == Sign.NONE }
        while (shadowOf(a).nextStartedActivity != null) Unit
        browse.letters(); go("The Build-up"); key(ok)
        until("it's put on") { asked.any { it.path == "/api/channels/one/stream" } }
    }

    @Test fun `what has been on plays from the start`() {
        val tapes = ArrayList<Pair<String, Long>>()
        val wired = Wired { tv.url }
        Hub.live.pretend = object : dev.sysmoon.harbour.link.Telly by wired {
            override fun replay(id: String, show: dev.sysmoon.harbour.core.Show, from: Long): dev.sysmoon.harbour.core.Stream? { tapes += id to show.start; return null }
        }
        ready(); until("the channels") { Hub.cards(Hub.LIVE).size >= 2 }
        key(find); type("the"); until("it") { cards().any { it.title == "The Final Again" } }
        while (browse.typing) key(right)
        repeat(30) { if (browse.picked?.title != "The Final Again") if (!browse.move(dev.sysmoon.harbour.core.Dir.RIGHT)) browse.move(dev.sysmoon.harbour.core.Dir.DOWN) }
        assertEquals("The Final Again", browse.picked?.title); shot("a9-watch-again"); key(ok)
        until("it's asked for") { tapes.isNotEmpty() }; assertEquals("one" to listing[0].second - 7_200_000, tapes.first()); assertFalse(browse.open)
    }

    @Test fun `a slow answer about TV moves nothing from under the highlight`() {
        ready(); slow = 1_500
        key(find); type("far"); until("the library") { cards().size >= 2 }
        until("what could be asked for") { cards().size == 7 }
        slow = null
        key(find); type("the"); until("on TV") { cards().any { it.id.startsWith("tv:") } }
        until("the rest") { cards().last().kind == CardKind.WISH }
        while (browse.typing) key(right); while (browse.move(dev.sysmoon.harbour.core.Dir.DOWN)) Unit
        val on = browse.picked!!; val at = cards().indexOf(on)
        val under = listOf("On TV" to emptyList<Card>(), "Not in your library" to cards().filter { it.kind == CardKind.WISH })
        val tv = cards().filter { it.id.startsWith("tv:") }; val own = cards() - tv.toSet() - under[1].second.toSet()
        browse.show(own, "", keep = true, under = under); assertEquals(on, browse.picked); assertTrue(cards().indexOf(on) < at)
        browse.show(own, "", keep = true, under = listOf("On TV" to tv, under[1])); assertEquals(on, browse.picked); assertEquals(at, cards().indexOf(on))
    }

    @Test fun `with no channels here, a search has nothing from TV`() {
        Hub.live.pretend = null; ready()
        key(find); type("the"); until("the library") { cards().isNotEmpty() }
        until("asked for") { cards().last().kind == CardKind.WISH }
        assertTrue(cards().none { it.id.startsWith("tv:") })
    }

    // Speaking instead of typing.

    private val app get() = org.robolectric.RuntimeEnvironment.getApplication()
    private val ear get() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    private val lit get() = Browse::class.java.getDeclaredField("ear").apply { isAccessible = true }.get(browse) as String?
    private val told get() = find(dev.sysmoon.harbour.ui.Toast::class.java).let { v -> v.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(v) as String }
    private fun said(sure: String, maybe: String = "") = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(sure)); if (maybe.isNotEmpty()) putStringArrayList("android.speech.extra.UNSTABLE_TEXT", arrayListOf(maybe))
    }

    /** On the microphone, on a TV that has something to listen with. */
    private fun microphone(allowed: Boolean = true) {
        val by = ComponentName("some.voice", "some.voice.Ear")
        shadowOf(app.packageManager).run { addServiceIfNotPresent(by); addIntentFilterForService(by, IntentFilter(RecognitionService.SERVICE_INTERFACE)) }
        if (allowed) shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ready(); key(find); key(*IntArray(7) { down }); assertEquals(dev.sysmoon.harbour.core.Finding.SPEAK, browse.key)
    }

    @Test fun `what's said is looked for as it's being said`() {
        microphone(); key(ok); looper.idle()
        assertEquals("not yet", "One moment", lit); assertEquals("nobody else's screen", null, shadowOf(a).nextStartedActivityForResult)
        ear.triggerOnReadyForSpeech(Bundle()); ear.triggerOnRmsChanged(8f); looper.idle(); assertEquals("Listening", lit); shot("a9-listening")
        ear.triggerOnPartialResults(said("Far", " fr")); looper.idle(); assertEquals("far fr", browse.text); assertEquals("still on", "", lit)
        ear.triggerOnPartialResults(said("Far")); looper.idle(); assertEquals("far", browse.text)
        until("found before they've finished") { cards().size >= 2 }; assertEquals("", lit); shot("a9-hearing")
        val heard = ear
        ear.triggerOnResults(said("Far away.")); looper.idle()
        assertEquals("far away", browse.text); assertNull(lit); assertTrue("the microphone is let go", heard.isDestroyed)
        until("and found again") { asked.any { "q=far+away" in it.query || "q=far%20away" in it.query } }
    }

    @Test fun `nothing heard is said, and leaves what was typed`() {
        microphone(); repeat(7) { key(up) }; key(ok); val was = browse.text; repeat(7) { key(down) }
        key(ok); looper.idle(); ear.triggerOnReadyForSpeech(Bundle()); ear.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT); looper.idle()
        assertNull(lit); assertEquals(was, browse.text); assertTrue(told, told.startsWith("I didn't catch that"))
        key(ok); looper.idle(); ear.triggerOnError(SpeechRecognizer.ERROR_CLIENT); looper.idle(); assertEquals("Voice search isn't working", told)
        // Something that never answers doesn't leave it lit for good.
        key(ok); looper.idle(); assertEquals("One moment", lit); looper.idleFor(Duration.ofSeconds(7)); assertNull(lit); assertTrue(told, told.startsWith("The microphone didn't start"))
        // Still letting go of the last time: once more, by itself.
        key(ok); looper.idle(); val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer(); ear.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); looper.idleFor(Duration.ofSeconds(1))
        assertTrue(first !== ShadowSpeechRecognizer.getLatestSpeechRecognizer()); assertEquals("One moment", lit)
    }

    @Test fun `it stops listening for anything else`() {
        microphone()
        fun on(): org.robolectric.shadows.ShadowSpeechRecognizer { while (browse.key != dev.sysmoon.harbour.core.Finding.SPEAK) key(down); key(ok); looper.idle(); ear.triggerOnReadyForSpeech(Bundle()); looper.idle(); assertEquals("Listening", lit); return ear }
        on().let { key(back); assertTrue("Back only stops that", browse.open); assertNull(lit); assertTrue(it.isDestroyed) }
        on().let { key(up, ok); assertNull("typing instead", lit); assertTrue(it.isDestroyed); it.triggerOnResults(said("Too late")); looper.idle(); assertFalse("late" in browse.text) }
        on().let { it.triggerOnPartialResults(said("far")); looper.idle(); until("found") { cards().size >= 2 }; while (browse.typing) key(right); assertFalse("still on while they look", it.isDestroyed)
            assertTrue("found one", browse.picked != null); key(ok); looper.idle(); assertTrue("chosen", it.isDestroyed); assertNull(lit) }
        if (page.open || details.open) key(back); browse.letters(); browse.type("")
        on().let { c.pause(); assertNull("another app", lit); assertTrue(it.isDestroyed); c.resume() }
    }

    @Test fun `Android asks first, once`() {
        microphone(allowed = false); val none = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        key(ok); looper.idle(); assertTrue("not before it may", none === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        val ask = shadowOf(a).lastRequestedPermission; assertEquals(listOf(Manifest.permission.RECORD_AUDIO), ask.requestedPermissions.toList())
        a.onRequestPermissionsResult(ask.requestCode, ask.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)); looper.idle()
        assertNull(lit); assertTrue(told, "microphone is off" in told)
        a.onRequestPermissionsResult(ask.requestCode, ask.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED)); looper.idle(); assertEquals("One moment", lit)
    }

    @Test fun `with asking switched off in Silo, search is as it was`() {
        open = false
        home(); until("asked whether it may") { asked.any { it.path.endsWith("/requests/status") } }
        key(find); type("far"); until("the library's own") { cards().size == 2 }
        looper.idleFor(Duration.ofSeconds(5)); Thread.sleep(200); looper.idle()
        assertTrue(asked.none { it.path.endsWith("/requests/search") || it.path.endsWith("/requests/mine") }); assertEquals(2, cards().size)
    }

    @Test fun `it says once when something has come, and only where it was asked for`() {
        // Somebody else's, asked for elsewhere and here already.
        requests += JSONObject(entry(2)).put("id", "x").put("state", "available")
        ready()
        val said = ArrayList<Post.Say>()
        Hub.overlay = { if (it is Post.Say) said += it }
        key(find); type("hill"); until("found") { cards().size == 1 }
        key(right, right, right, right, right, right, right, ok); until("its page") { page.wish?.facts?.isNotEmpty() == true }
        key(ok); until("asked for") { !page.open }
        looper.idleFor(Duration.ofMinutes(9)); assertTrue(said.isEmpty())
        // It comes while the child is watching: that isn't the time to say so.
        requests.first { it.getInt("tmdb_id") == 1 }.put("state", "available").put("library_content_id", "faraway-hill")
        Hub.silo.choose("kid"); looper.idleFor(Duration.ofMinutes(9)); Thread.sleep(200); looper.idle(); assertTrue(said.isEmpty())
        Hub.silo.choose("ana"); until("it is said") { said.isNotEmpty() }
        val n = said.single().notice
        assertEquals("Faraway Hill is ready", n.title); assertEquals("silo:faraway-hill:Faraway Hill", n.opens); assertTrue(n.image.endsWith("/w780/1.png"))
        looper.idleFor(Duration.ofMinutes(30)); Thread.sleep(200); looper.idle(); assertEquals("once", 1, said.size)
        // Holding Home on it comes back here, to its page.
        Hub.askWho = true
        c.newIntent(Intent().putExtra(HomeActivity.ABOUT, n.opens.removePrefix("silo:")))
        until("its page") { details.open }
        assertFalse(Hub.askWho); assertEquals("silo:faraway-hill", details.now?.card?.id); assertEquals("ready to play", DetailsPage.Pick.Do("play"), details.pick)
        shot("a9-ready")
    }

    // Reminders.

    private fun live() {
        home(); until("the channels") { Hub.shelves[Hub.LIVE].flatMap { it.cards }.any { it.now.isNotEmpty() } }
        looper.idleFor(Duration.ofSeconds(1))
        val home = HomeActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(a) as dev.sysmoon.harbour.core.HomeNav
        key(right, down)
        assertEquals(Hub.LIVE, home.tab)
    }
    private fun channel() = Hub.cards(Hub.LIVE).first { it.id == "live:one" }

    @Test fun `holding OK on a channel is what's on later, and OK there sets a reminder`() {
        live()
        assertTrue(channel().hint, channel().hint.endsWith(": City v Rovers")); assertEquals(Sign.NONE, channel().mark)
        key(ok, holdMs = 700)
        assertTrue("up at once", list.open); assertEquals("later", list.kind)
        assertEquals("on the first that can be reminded of", listing[1].second.toString(), list.picked?.id)
        until("the rest") { list.count == 6 }
        assertEquals("the highlight hasn't moved", listing[1].second.toString(), list.picked?.id)
        key(ok)
        assertEquals("the bell is there at once", true, list.picked?.on)
        until("it's set") { bells.size == 1 }
        JSONObject(posts("/reminders").single().body).let { assertEquals("one", it.getString("channelId")); assertEquals(listing[1].second, it.getLong("start")); assertTrue(it.getBoolean("on")) }
        assertTrue("the list stays", list.open)
        shot("b1-later")
        until("the card has a bell") { channel().mark == Sign.BELL }
        key(back); assertFalse("said once, as it's next", "City v Rovers" in channel().meta); assertTrue(channel().hint, channel().hint.endsWith(": City v Rovers"))
        looper.idleFor(Duration.ofSeconds(1)); shot("b2-afterwards")
        // The same again takes it off.
        key(ok, holdMs = 700); until("the rest") { list.count == 6 }; key(ok); until("taken off") { bells.isEmpty() }
        until("the bell has gone") { channel().mark == Sign.NONE }
        // What's on now is for watching.
        key(up, ok); assertFalse(list.open)
        until("it's put on") { asked.any { it.path == "/api/channels/one/stream" } }
    }

    @Test fun `short programmes don't leave a card with nothing on it`() {
        val now = System.currentTimeMillis()
        fun on(title: String, next: String, stop: Long) = """[{"id":"one","title":"$title","start":${now - 300_000},"stop":$stop,"next":"$next","nextStop":${stop + 300_000}}]"""
        short = on("First", "Second", now + 3_600_000); home()
        until("the first") { Hub.cards(Hub.LIVE).any { it.now == "First" } }
        fun calls() = asked.count { it.path == "/api/favourites/now" }
        val before = calls()
        looper.idleFor(Duration.ofMinutes(4)); Thread.sleep(200); looper.idle(); assertEquals("nothing has ended, so nothing is asked", before, calls())
        // The first ends. What's next is already known, and by the time it ends so is what follows.
        LiveLink::class.java.getDeclaredField("showing").apply { isAccessible = true }.set(Hub.live, Wired.showing(on("First", "Second", now - 1_000)))
        short = on("Second", "Third", now + 240_000)
        looper.idleFor(Duration.ofSeconds(61)); assertEquals("never empty in between", "Second", channel().now)
        until("asked again") { calls() > before }
        looper.idleFor(Duration.ofSeconds(1)); assertEquals("Second", channel().now)
    }

    @Test fun `if it can't be set, the bell goes again`() {
        live(); deaf = true
        key(ok, holdMs = 700); until("the rest") { list.count == 6 }; key(ok)
        assertEquals(true, list.picked?.on)
        until("it's gone") { list.picked?.on == false }
    }

    @Test fun `a channel with no guide can still be watched`() {
        live(); key(right); key(ok, holdMs = 700)
        assertEquals("now", list.picked?.id); key(ok); assertFalse(list.open); until("it's put on") { asked.any { it.path == "/api/channels/two/stream" } }
    }

    @Test fun `what's known already stays if the rest never comes`() {
        old = true
        live()
        key(ok, holdMs = 700); looper.idleFor(Duration.ofSeconds(1)); Thread.sleep(200); looper.idle()
        assertTrue(list.open); assertEquals("what's known is still there", 3, list.count); shot("b3-no-more")
    }

    @Test fun `one that comes due is shown over anything, and only if somebody would see it`() {
        val soon = System.currentTimeMillis() + 118_000
        fun ring() { due += JSONObject().put("channelId", "one").put("channel", "Sport One").put("title", "City v Rovers").put("start", soon).put("stop", soon + 7_200_000) }
        // Nothing to show it with, so it is kept.
        ring(); Hub.live.take(); Thread.sleep(200); looper.idle(); assertEquals(1, due.size)
        home(); until("shown on the home screen") { find(Doorstep::class.java).notice != null }
        find(Doorstep::class.java).notice!!.let { assertEquals("City v Rovers", it.title); assertEquals("In 2 minutes on Sport One", it.message); assertEquals("live://channel/one", it.opens) }
        assertTrue(due.isEmpty()); shot("b4-due-home")
        // The service's own says what holding Home does as well, and still has to fit between the buttons and the time.
        val bar = dev.sysmoon.harbour.ui.TopBar; val ends = bar.ends; assertTrue("$ends", ends > 300f)
        val tall = listOf(ends, 625f, 700f).map { e ->
            val over = Doorstep(c.get(), lone = true) {}; bar.ends = ends
            c.get().addContentView(over, ViewGroup.LayoutParams(Doorstep.W.toInt(), Doorstep.H.toInt()))
            over.post(Post.Say(find(Doorstep::class.java).notice!!)); looper.idle()
            // Another button may appear while it's there.
            bar.ends = e; over.draw(Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))); (over.parent as ViewGroup).removeView(over)
            assertTrue("clear of buttons that end at $e", Doorstep.LEFT + over.full.left > e); over.full.height() > 120f
        }
        bar.ends = ends
        assertEquals("with less room, what to do goes under what it says", listOf(false, true, true), tall)
        looper.idleFor(Duration.ofSeconds(31)); assertNull("it goes by itself", find(Doorstep::class.java).notice)
        // Over anything, by the service that sees the Home button.
        val said = ArrayList<Post>(); Hub.overlay = { said += it }
        ring(); Hub.live.take(); until("said") { said.size == 1 }
        // A child is told it's nearly time, but can't be taken there.
        Hub.silo.choose("kid"); until("the child") { Hub.silo.young }
        ring(); Hub.live.take(); until("said again") { said.size == 2 }
        assertEquals(listOf("live://channel/one", ""), said.map { (it as Post.Say).notice.opens })
    }

    /** Each one as the service shows it, over something bright, when it arrives and once there has been time to read it. */
    @Test fun `a note over a film says it all, then gets out of the way`() {
        val s = Robolectric.setupService(RemoteService::class.java)
        dev.sysmoon.harbour.ui.Kit.load(s)
        val now = System.currentTimeMillis()
        val host = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val behind = paint(2, 1920, 1080).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        fun note(name: String, n: dev.sysmoon.harbour.core.Notice, shrinks: Boolean = true) {
            val d = Doorstep(s, lone = true) {}
            host.addContentView(d, ViewGroup.LayoutParams(Doorstep.W.toInt(), Doorstep.H.toInt())); looper.idle()
            fun drawn(file: String) {
                val b = behind.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(b); c.translate(Doorstep.LEFT, 0f)
                // It shrinks by the clock, a little more each time it's drawn.
                repeat(3) { d.draw(Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))); looper.idleFor(Duration.ofMillis(300)) }; d.draw(c)
                File("build/screens").mkdirs(); File("build/screens/$file.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            d.post(Post.Say(n)); looper.idleFor(Duration.ofSeconds(1)); assertFalse(d.small); drawn(name)
            looper.idleFor(Duration.ofSeconds(9)); assertEquals(name, shrinks, d.small); assertEquals("and holding Home is still about it", n, d.notice); drawn("$name-small")
            // Something new about the same thing is there to be read.
            if (n.tag.isNotEmpty()) { d.post(Post.Say(n.copy(message = "Started"))); looper.idle(); assertFalse(d.small) }
            d.away(); looper.idleFor(Duration.ofSeconds(1)); assertNull(d.notice)
        }
        note("b5-due", dev.sysmoon.harbour.core.LiveCards.Bell("one", "Sport One", "City v Rovers", now + 118_000, now + 7_200_000).notice(now) { "21:00" })
        note("b6-due-long", dev.sysmoon.harbour.core.LiveCards.Bell("one", "Channel North East and Cumbria", "A Programme With Quite a Long Name: The Christmas Special", now + 118_000, now + 7_200_000).notice(now) { "21:00" })
        note("b7-ready", dev.sysmoon.harbour.core.Notice("Faraway Hill is ready", "", opens = "silo:x:y", stays = 30_000, icon = "film", short = "Faraway Hill"))
        note("b8-door", dev.sysmoon.harbour.core.Notice("Someone's at the door", "", "caller:x", camera = "camera.bell", full = "camera.bell", stays = 20_000), shrinks = false)
    }

    @Test fun `holding Home on a note opens what it's about`() {
        val s = Robolectric.setupService(RemoteService::class.java)
        RemoteService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s); looper.idle()
        val press = RemoteService::class.java.getDeclaredMethod("onKeyEvent", KeyEvent::class.java).apply { isAccessible = true }
        fun hold() { press.invoke(s, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME)); looper.idleFor(Duration.ofMillis(600)); press.invoke(s, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME)); looper.idle() }
        while (shadowOf(s).nextStartedActivity != null) Unit
        val now = System.currentTimeMillis()
        Hub.say(dev.sysmoon.harbour.core.LiveCards.Bell("one", "Sport One", "City v Rovers", now + 118_000, now + 7_200_000).notice(now) { "21:00" }); looper.idle(); hold()
        assertEquals("one", shadowOf(s).nextStartedActivity.getStringExtra(HomeActivity.CHANNEL))
        Hub.say(dev.sysmoon.harbour.core.Notice("Faraway Hill is ready", "", opens = "silo:id:Faraway Hill")); looper.idle(); hold()
        assertEquals("id:Faraway Hill", shadowOf(s).nextStartedActivity.getStringExtra(HomeActivity.ABOUT))
        RemoteService::class.java.getDeclaredMethod("onUnbind", Intent::class.java).apply { isAccessible = true }.invoke(s, null)
    }
}
