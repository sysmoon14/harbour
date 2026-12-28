package dev.sysmoon.harbour

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Leaving
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.link.ScryerLink
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Browse
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.Doorstep
import dev.sysmoon.harbour.ui.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** What Scryer is about to delete: where it's said, keeping it, and what happens when Scryer doesn't agree. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class LeavingTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var silo: StandIn
    private lateinit var scryer: StandIn
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()
    private val asked = CopyOnWriteArrayList<String>()
    private val silos = CopyOnWriteArrayList<String>()

    // Scryer, as far as it matters here.
    private class Title(val id: String, val name: String, val days: Long, val source: String, val number: Int, val show: Boolean = false, @Volatile var tags: List<String> = emptyList(), @Volatile var listed: Boolean = true) {
        /** What Silo calls it. */
        val silo get() = "${if (show) "series" else "movie"}-$source-$number"
    }
    private val names = listOf("The Quiet Shore", "Snowbound", "Lantern Bay", "Harbour Lights", "Paper Boats", "The Long Tide", "Field of Glass", "Night Ferry", "Small Hours", "Copper Sky", "The Orchard", "Winter Wheat")
    private var titles = names.mapIndexed { i, n -> Title("t-$i", n, if (i < 9) 8 else 11, if (i == 3) "tvdb" else if (i == 5) "imdb" else "tmdb", 100 + i, i == 3) } + Title("t-lost", "Only in Scryer", 14, "tmdb", 999)
    /** They have a collection of their own in Silo. */
    @Volatile private var shelved = false
    @Volatile private var paused = false
    @Volatile private var dead = false
    @Volatile private var slow = 0L
    @Volatile private var wait = 0L
    @Volatile private var tag = true
    @Volatile private var may = true

    private fun due(t: Title) = LocalDate.now().plusDays(t.days).toString() + "T12:00:00Z"
    private fun graph(x: Asked): Answer {
        if (dead) { asked += "dead"; Thread.sleep(slow); throw java.io.IOException("gone") }
        if (x.path != "/graphql") return Answer(404, "")
        if (x.headers["authorization"] != "Bearer ska_good") return Answer(401, """{"error":"no"}""")
        val o = JSONObject(x.body); val q = o.getString("query")
        return Answer(200, when {
            "updateTitleTags" in q -> {
                val input = o.getJSONObject("variables").getJSONObject("input"); asked += input.toString(); Thread.sleep(slow)
                if (!may) return Answer(200, """{"data":null,"errors":[{"message":"not yours","extensions":{"code":"UNAUTHORIZED"}}]}""")
                val t = titles.first { it.id == input.getJSONArray("titleIds").getString(0) }
                input.optJSONArray("add")?.let { t.tags += it.getString(0) }; input.optJSONArray("remove")?.let { r -> t.tags = t.tags - r.getString(0) }
                """{"data":{"updateTitleTags":[{"id":"${t.id}","tags":${JSONArray(t.tags)}}]}}"""
            }
            "lifecycleCandidates" in q -> { val was = paused; if (wait > 0) { asked += "waiting"; Thread.sleep(wait) } else asked += "list"; """{"data":{"lifecycleInstanceGates":{"enabled":true,"actionsPaused":$was},"titleTagDefinitions":[{"label":"kids"}${if (tag) ",{\"label\":\"keep\"}" else ""}],
                "lifecycleCandidates":[${titles.filter { it.listed }.joinToString(",") { """{"titleId":"${it.id}","titleName":"${it.name}","subjectKind":"title","dueAt":"${due(it)}","actions":{"heads":["DELETE_FILES"]}}""" }}]}}""" }
            else -> """{"data":{${Regex("(t\\d+): title\\(id: \"([^\"]+)\"\\)").findAll(q).joinToString(",") { m -> titles.first { it.id == m.groupValues[2] }.let { t -> """"${m.groupValues[1]}":{"id":"${t.id}","facet":"${if (t.show) "SERIES" else "MOVIE"}","tags":${JSONArray(t.tags)},"imdbId":${if (t.source == "imdb") "\"tt${t.number}\"" else "null"},"externalIds":[${if (t.source == "imdb") "" else """{"source":"${t.source}","value":"${t.number}"}"""}]}""" } }}}}"""
        })
    }

    private fun art(n: Int): ByteArray = ByteArrayOutputStream().also { o ->
        Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).apply { drawColor(Color.HSVToColor(floatArrayOf(n * 47f % 360, .5f, .6f))); drawCircle(430f, 150f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8C08A.toInt() }) } }.compress(Bitmap.CompressFormat.JPEG, 90, o)
    }.toByteArray()

    private fun called(t: Title) = if (t.source == "imdb") "movie-imdb-tt${t.number}" else t.silo
    private fun item(t: Title, and: String = "") = """{"content_id":"${called(t)}","type":"${if (t.show) "series" else "movie"}","title":"${t.name}","year":2021,"runtime":104,"content_rating":"PG","genres":["Drama","Family"],"overview":"What the sea gives back changes everyone in the village.","backdrop_url":"/api/v2/art/${t.number}.jpg?sig=1"$and}"""
    private val other = """{"content_id":"movie-tmdb-7","type":"movie","title":"Staying Put","year":2020,"runtime":90,"backdrop_url":"/api/v2/art/7.jpg?sig=1"}"""
    private val episode = """{"content_id":"ep-4","type":"episode","title":"Part 4","series_id":"series-tvdb-103","series_title":"Harbour Lights","season_number":2,"episode_number":4,"position_seconds":700,"duration_seconds":2700,"backdrop_url":"/api/v2/art/103.jpg?sig=1"}"""

    private fun answer(x: Asked): Answer {
        val path = x.path.removePrefix("/api/v2"); silos += path
        val here = titles.filter { it.id != "t-lost" }
        return when {
            path == "/profiles" -> Answer(200, """{"items":[{"id":"dad","name":"Dad","has_pin":false},{"id":"nell","name":"Nell","has_pin":false,"is_child":true}]}""")
            path == "/home/sections" -> Answer(200, """{"sections":[{"id":"c","section_type":"continue_watching","title":"Continue","items":[$episode,$other]},{"id":"n","section_type":"recently_added","title":"Recently added","items":[$other,${item(here[1])}]},{"id":"m","section_type":"genre","title":"Drama","items":[${item(here[0])},${item(here[4])}]}]}""")
            path == "/user/libraries" && shelved -> Answer(200, """{"items":[]}""")
            path == "/collections" && shelved -> Answer(200, """{"items":[{"id":"u1","name":"Rainy days","item_count":2,"poster_url":"/art/5.jpg"}]}""")
            path == "/art/102.jpg" -> Answer(404, "")
            path.startsWith("/art/") -> Answer(200, file = art(path.filter(Char::isDigit).toInt()))
            path == "/catalog/items/ep-4" -> Answer(200, episode)
            path.startsWith("/catalog/items/") -> here.firstOrNull { called(it) == path.substringAfterLast('/') }?.let { Answer(200, item(it, ""","user_state":{"in_watchlist":false,"played":false}""" + (if (it.show) ""","season_count":2,"play_content_id":"ep-4"""" else "") +
                (if (it.name == "The Long Tide") ""","user_data":{"position_seconds":1900,"duration_seconds":6240},"extras":[{"content_id":"x2","kind":"trailer","title":"Trailer","duration_seconds":140}]""" else ""))) } ?: Answer(404, "")
            path == "/catalog/series/series-tvdb-103/seasons" -> Answer(200, """{"items":[{"season_number":2,"title":"Season 2"}]}""")
            path.startsWith("/catalog/series/") -> Answer(200, """{"items":[$episode]}""")
            path.startsWith("/recommendations/") -> Answer(200, """{"items":[]}""")
            path == "/catalog" -> Answer(200, """{"items":[${item(here[1])},$other]}""")
            path.startsWith("/watch") -> Answer(204, "")
            else -> Answer(404, "")
        }
    }

    @Before fun open() {
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        silo = StandIn(on = ::answer); scryer = StandIn(on = ::graph)
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", silo.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.profile", "dad").commit()
        Hub.silo.loadProfiles()
        until("signed in") { Hub.silo.profiles.size == 2 }
    }

    /** The home screen, with Scryer's key already saved unless it's still to come. */
    private fun home(connected: Boolean = true) {
        if (connected) Hub.prefs.edit().putString("scryer.url", scryer.url).putString("scryer.key", "ska_good").commit()
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("rows") { Hub.shelves[Hub.LIBRARY].isNotEmpty() && Hub.shelves[Hub.CARRY_ON].isNotEmpty() }
        if (connected) until("what's leaving") { (row?.cards?.size ?: 0) == titles.count { it.listed } }
        looper.idleFor(Duration.ofSeconds(1))
    }

    @After fun close() {
        if (::c.isInitialized) c.pause().stop().destroy()
        Hub.leaving.forget()
        Hub.prefs.edit().clear().commit()
        looper.idleFor(Duration.ofSeconds(61))
        silo.close(); scryer.close()
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        (Hub.silo.javaClass.getDeclaredField("all").apply { isAccessible = true }.get(Hub.silo) as MutableMap<*, *>).clear()
        for (tab in intArrayOf(Hub.CARRY_ON, Hub.LIBRARY)) Hub.lay(tab, emptyList(), save = null)
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what. Rows: ${Hub.shelves[Hub.LIBRARY].map { r -> r.title to r.cards.map { it.title to it.leaves } }}\nScryer: $asked\nSilo: ${silos.takeLast(40)}\n" + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n") { it.msg })
    }
    private fun rest(ms: Long = 600) = looper.idleFor(Duration.ofMillis(ms))
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
        rest(60)
    }
    private fun hold() = key(ok, holdMs = 700)
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK
    private fun type(s: String) = s.forEach { key(KeyEvent.KEYCODE_A + (it - 'a')) }

    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private val chooser get() = find(Chooser::class.java)
    private val page get() = find(DetailsPage::class.java)
    private val note get() = find(Doorstep::class.java).notice
    private fun <T> its(v: Any, name: String): T = v.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(v).let { @Suppress("UNCHECKED_CAST") (it as T) }
    private val told: String get() = its(find(Toast::class.java), "text")
    private val choices: List<dev.sysmoon.harbour.ui.Choice> get() = its(chooser, "choices")
    private val hint: String get() = its(chooser, "hint")

    private val row get() = Hub.shelves[Hub.LIBRARY].firstOrNull { it.id == Leaving.ROW }
    private fun card(name: String): Card = row!!.cards.first { it.title == name }
    private val day get() = Leaving.date(LocalDate.now().plusDays(8))
    private fun onto(tab: Int, steps: Int = 0) { key(up); repeat(4) { key(left) }; repeat(tab) { key(right) }; key(down); repeat(steps) { key(right) } }

    private fun shot(name: String) {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(6) { view.draw(Canvas(b)); Thread.sleep(100); looper.idleFor(Duration.ofMillis(300)) }
        b.eraseColor(0); view.draw(Canvas(b))
        File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The phone page's own requests, which come on a thread of their own. */
    private fun phone(path: String, body: JSONObject = JSONObject()): Result<JSONObject> {
        val got = AtomicReference<Result<JSONObject>>()
        thread { got.set(runCatching { SetupActions { false }.route(path, body) }) }
        until("an answer to $path") { got.get() != null }
        return got.get()
    }
    private fun wrong(url: String, key: String) = phone("/api/scryer", JSONObject().put("url", url).put("key", key)).exceptionOrNull()?.message.orEmpty()

    @Test fun `a row of its own, and OK held on one keeps it`() {
        home(); onto(Hub.LIBRARY)
        assertEquals(listOf("Recently added", "Drama", "Leaving soon"), Hub.shelves[Hub.LIBRARY].map { it.title })
        assertEquals("the one Silo hasn't got isn't a card", listOf("Choose what to keep") + names, row!!.cards.map { it.title })
        assertEquals("but it is counted", "13 titles", row!!.cards[0].now)
        assertEquals("on other rows too", listOf(null, "8 days"), Hub.shelves[Hub.LIBRARY][0].cards.drop(1).map { it.leaves?.pill })
        assertEquals("and an episode goes with its show", listOf("8 days", null), Hub.cards(Hub.CARRY_ON).map { it.leaves?.pill })
        assertEquals("a show opens where they've got to", "ep-4", card("Harbour Lights").target); assertTrue(card("Harbour Lights").progress > 0)
        key(down, down); rest(); shot("leaving-row")

        hold(); assertTrue(chooser.open); assertEquals("title", chooser.kind)
        assertEquals("that's what it was held for", "Keep it", chooser.picked!!.label); assertTrue(chooser.picked!!.note, chooser.picked!!.note.startsWith("Leaves "))
        assertEquals("Play", choices[0].label); rest(); shot("leaving-menu")
        slow = 700; key(ok); assertFalse(chooser.open)
        assertTrue("shown as done at once", card("The Quiet Shore").leaves!!.kept); assertTrue("before Scryer has said so", titles[0].tags.isEmpty())
        until("Scryer has it") { "keep" in titles[0].tags }; until("and it says so") { told == "Kept. The Quiet Shore won't be deleted." }; slow = 0
        assertEquals("one tag on one title", """{"titleIds":["t-0"],"add":["keep"]}""".let { JSONObject(it).toString() }, asked.last { "titleIds" in it })
        assertTrue("on its other row as well", Hub.shelves[Hub.LIBRARY][1].cards[0].leaves!!.kept)
        rest(); shot("leaving-kept")

        // Scryer stops listing it, but it stays for now, so it can be undone.
        titles[0].listed = false; Hub.leaving.refresh(now = true); until("Scryer has dropped it") { Hub.leaving.undated("t-0") }
        assertTrue(card("The Quiet Shore").leaves!!.kept); assertEquals("where it was", names, row!!.cards.drop(1).map { it.title })
        hold(); assertEquals("Don't keep it", chooser.picked!!.label); key(ok)
        until("let go again") { titles[0].tags.isEmpty() }; until("nobody knows when") { told == "The Quiet Shore isn't kept any more." }
        key(right); hold(); key(ok); until("kept") { "keep" in titles[1].tags }; hold(); key(ok); until("and not") { told == "Snowbound leaves $day." }
        assertTrue(titles[1].tags.isEmpty())
    }

    @Test fun `it isn't kept if Scryer doesn't say so`() {
        home(); onto(Hub.LIBRARY); key(down, down)
        // It takes a moment to refuse, or on a busy machine the tick has gone again before anyone looks.
        slow = 700; dead = true; hold(); key(ok); assertTrue(card("The Quiet Shore").leaves!!.kept)
        until("the tick comes off") { !card("The Quiet Shore").leaves!!.kept }; slow = 0
        assertEquals("Scryer didn't answer. The Quiet Shore isn't kept yet.", told); rest(); shot("leaving-refused")
        dead = false; may = false; hold(); key(ok); until("off again") { !card("The Quiet Shore").leaves!!.kept }; assertTrue(titles[0].tags.isEmpty())
        may = true; hold(); key(ok); until("third time") { "keep" in titles[0].tags }; assertTrue(card("The Quiet Shore").leaves!!.kept)
    }

    @Test fun `going through them all`() {
        home(); onto(Hub.LIBRARY); key(down, down, left)
        rest(); shot("leaving-first"); key(ok)
        assertEquals("leaving", chooser.kind); assertEquals(names + "Only in Scryer", choices.map { it.label }); assertEquals("OK keeps one, and OK again lets it go. 0 kept, 13 leaving.", hint)
        slow = 300
        key(ok, right, ok, down, ok); assertEquals("OK keeps one, and OK again lets it go. 3 kept, 10 leaving.", hint); assertTrue("they're ticked before any of them is sent", titles.count { "keep" in it.tags } < 3)
        until("all three") { titles.filter { "keep" in it.tags }.map { it.id } == listOf("t-0", "t-1", "t-6") }
        assertEquals("is staying", chooser.picked!!.says)
        // Twice in a row ends up as it was last pressed.
        key(ok, ok, ok); until("not that one") { "keep" !in titles[6].tags && asked.last { "titleIds" in it }.contains("remove") }; rest(3_000); assertFalse("keep" in titles[6].tags); assertEquals(false, choices[6].on)
        slow = 0
        // One that Silo hasn't got can still be kept.
        key(down, right, ok); assertEquals("Only in Scryer", chooser.picked!!.label); until("that one too") { "keep" in titles.last().tags }
        key(up, left); rest(); shot("leaving-grid")
        // Something new, or gone, doesn't move them while they're being gone through.
        titles[2].listed = false; Hub.leaving.refresh(now = true); rest(3_000); assertEquals(13, choices.size)
        slow = 700; dead = true; key(ok); assertEquals(true, chooser.picked!!.on); until("not that one") { chooser.picked!!.on == false }; slow = 0; assertTrue(told, told.startsWith("Scryer didn't answer. ")); dead = false
        key(back); assertFalse(chooser.open); assertTrue(card("Snowbound").leaves!!.kept)
    }

    @Test fun `a child sees none of it`() {
        home(); assertNotNull(row)
        Hub.silo.choose("nell"); until("theirs") { Hub.silo.young && Hub.shelves[Hub.LIBRARY].isNotEmpty() }; rest(3_000)
        assertNull(row); assertTrue(Hub.TABS.indices.flatMap(Hub::cards).none { it.leaves != null })
        assertTrue(Hub.leaving.going().isEmpty()); onto(Hub.LIBRARY); hold(); assertFalse(choices.any { it.id == "keep" }); rest(); shot("leaving-child"); key(back)
        assertNull("not that they'd be told", note)
        FrontDoor.follow(a, Leaving.OPENS); c.newIntent(Intent().putExtra(HomeActivity.LEAVING, true)); rest(); assertFalse(chooser.open)
        var said: Boolean? = null; Hub.leaving.keep("t-0", true) { said = it }; assertEquals(false, said); assertTrue(titles[0].tags.isEmpty())
        key(KeyEvent.KEYCODE_SEARCH); type("sno"); until("found") { find(Browse::class.java).cards.isNotEmpty() }; assertTrue(find(Browse::class.java).cards.none { it.leaves != null }); key(back, back)
        Hub.silo.choose("dad"); until("and it's back for a grown-up") { row != null }
    }

    @Test fun `a word about it three days before, once`() {
        titles = titles.map { Title(it.id, it.name, if (it.days == 8L) 3 else it.days, it.source, it.number, it.show) }
        home(); until("said") { note != null }
        val weekday = LocalDate.now().plusDays(3).format(java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.UK))
        assertEquals("9 titles go on $weekday", note!!.title); assertEquals("Nobody has kept them", note!!.message); shot("leaving-note")
        rest(31_000); assertNull("it goes by itself", note)
        Hub.leaving.refresh(now = true); rest(65_000); assertNull("and once is enough", note)
        // Holding Home on it.
        FrontDoor.follow(a, note?.opens ?: Leaving.OPENS)
        assertTrue(shadowOf(Hub.app as android.app.Application).nextStartedActivity.getBooleanExtra(HomeActivity.LEAVING, false))
        c.newIntent(Intent().putExtra(HomeActivity.LEAVING, true)); rest(); assertEquals("leaving", chooser.kind); assertTrue(chooser.open)
        key(back); assertFalse(chooser.open)

        val s = Robolectric.setupService(RemoteService::class.java); dev.sysmoon.harbour.ui.Kit.load(s)
        val d = Doorstep(s, lone = true) {}
        d.measure(View.MeasureSpec.makeMeasureSpec(Doorstep.W.toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(Doorstep.H.toInt(), View.MeasureSpec.EXACTLY)); d.layout(0, 0, Doorstep.W.toInt(), Doorstep.H.toInt())
        d.post(dev.sysmoon.harbour.core.Post.Say(Leaving.notice(Hub.leaving.going(), LocalDate.now(), java.time.ZoneId.systemDefault(), "")!!.first)); rest(2_000)
        // Where the service puts it, over whatever is on: here, the home screen.
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888); Canvas(b).run { a.window.decorView.draw(this); translate(Doorstep.LEFT, 0f); d.draw(this) }
        File("build/screens").mkdirs(); File("build/screens/leaving-note-over.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; d.away()
    }

    @Test fun `the row is last until something is close, and never moves while they're on it`() {
        titles = titles.map { Title(it.id, it.name, if (it.days == 8L) 3 else it.days, it.source, it.number, it.show) }
        val order = { Hub.shelves[Hub.LIBRARY].map { it.title } }; val nav = { its<dev.sysmoon.harbour.core.HomeNav>(a, "nav") }; val on = { its<Array<List<dev.sysmoon.harbour.core.Row>>>(a, "shown")[Hub.LIBRARY][nav().shelf].title }
        val near = listOf("Recently added", "Leaving soon", "Drama"); val far = listOf("Recently added", "Drama", "Leaving soon")
        home(); assertEquals(near, order()); onto(Hub.LIBRARY); key(down); assertEquals("Leaving soon", on())
        titles.filter { it.days == 3L }.forEach { Hub.leaving.keep(it.id, true) {} }
        until("they're all kept") { titles.count { "keep" in it.tags } == 9 }; rest(65_000); assertEquals("not from under them", near, order())
        // It's put right the moment they've left it. The screen waits until they've stopped pressing.
        key(down); Hub.dress(); assertEquals(far, order()); assertEquals("Drama", on()); rest(1_000); assertEquals("they're where they were", "Drama", on())
        Hub.leaving.keep("t-2", false) {}; until("one is going after all") { order() == near }; rest(1_000); assertEquals("Drama", on())
        // The rest of them have longer than that.
        Hub.leaving.keep("t-2", true) {}; until("and not") { order() == far }; rest(1_000); key(down); assertEquals("Leaving soon", on())
    }

    @Test fun `it goes before their collections when something is close, and after everything when not`() {
        shelved = true; val order = { Hub.shelves[Hub.LIBRARY].map { it.title } }
        home(); until("last, with a row of collections") { order() == listOf("Recently added", "Collections", "Drama", "Leaving soon") }
        titles = titles.map { Title(it.id, it.name, if (it.days == 8L) 3 else it.days, it.source, it.number, it.show) }
        rest(20 * 60_000); until("second") { order() == listOf("Recently added", "Leaving soon", "Collections", "Drama") }
        assertEquals("the way into everything is still at the front", dev.sysmoon.harbour.core.Library.DOOR, Hub.shelves[Hub.LIBRARY][0].cards[0].id)
    }

    @Test fun `in search, and on its own page`() {
        home(); key(KeyEvent.KEYCODE_SEARCH); type("sno"); val browse = find(Browse::class.java)
        until("found") { browse.cards.size == 2 }; assertEquals(listOf("8 days", null), browse.cards.map { it.leaves?.pill })
        repeat(6) { key(right) }; assertEquals("Snowbound", browse.picked!!.title); assertTrue(browse.picked!!.does.startsWith("Leaves in 8 days")); rest(); shot("leaving-search")
        hold(); key(ok); assertTrue(browse.cards[0].leaves!!.kept); until("kept") { "keep" in titles[1].tags }
        key(ok); assertTrue(page.open); until("all about it") { page.now!!.about != null && page.now!!.buttons.size > 3 }
        assertTrue(page.now!!.buttons.any { it.label == "Kept" }); assertEquals("", page.now!!.going)
        key(right); assertEquals("keep", (page.pick as DetailsPage.Pick.Do).id); key(ok); until("let go") { titles[1].tags.isEmpty() }
        assertTrue(page.now!!.buttons.any { it.label == "Keep it" }); assertTrue(page.now!!.going, page.now!!.going.startsWith("Leaves ")); rest(); shot("leaving-page")
        slow = 700; dead = true; key(ok); assertTrue(page.now!!.buttons.any { it.label == "Kept" }); until("put back") { page.now!!.buttons.any { it.label == "Keep it" } }; dead = false; slow = 0
        key(back, back, back); rest()
        // Part way through, with a trailer: as many buttons as there ever are.
        onto(Hub.LIBRARY); key(down, down, right, right, right, right, right); key(ok); until("the lot") { page.now?.buttons?.size == 6 }
        assertEquals(listOf("play", "start", "keep", "trailer", "want", "seen"), page.now!!.buttons.map { it.id }); shot("leaving-page-full"); key(back); rest(); key(up, up)
        // Nothing for something that's staying.
        onto(Hub.CARRY_ON, 1); key(ok); until("its page") { page.now?.told == true }; assertTrue(page.now!!.buttons.none { it.id == "keep" }); key(back); rest(); hold(); assertFalse("and that is held for its page as ever", chooser.open); assertTrue(page.open)
    }

    @Test fun `setting it up from a phone`() {
        home(connected = false); assertNull(row)
        assertTrue("doesn't know that key" in wrong(scryer.url, "ska_bad")); assertFalse(Hub.leaving.connected)
        assertTrue("add an API key" in wrong(scryer.url, ""))
        val asks = CopyOnWriteArrayList<Asked>(); val sly = StandIn { x -> asks += x; if (x.path == "/graphql") Answer(302, location = "/elsewhere") else Answer(200, "{}") }
        assertTrue("sends you somewhere else" in wrong(sly.url, "ska_good")); assertEquals("the key wasn't taken there", listOf("/graphql"), asks.map { it.path }); sly.close()
        assertTrue("isn't answering" in wrong("http://127.0.0.1:9", "ska_good")); StandIn { Answer(200, "<html>") }.run { assertTrue("isn't Scryer" in wrong(url, "ska_good")); close() }
        tag = false; assertTrue("no tag called keep" in wrong(scryer.url, "ska_good")); assertFalse(Hub.leaving.connected); tag = true

        val s = phone("/api/scryer", JSONObject().put("url", "${scryer.url}/settings/profile").put("key", " ska_good ")).getOrThrow()
        assertEquals(scryer.url, s.getJSONObject("scryer").getString("url")); assertTrue(s.getJSONObject("scryer").getBoolean("key")); assertFalse("it's never given back", "ska_good" in s.toString())
        until("what's leaving") { (row?.cards?.size ?: 0) == 13 }
        phone("/api/state").getOrThrow().getJSONObject("scryer").let { assertEquals(13, it.getInt("count")); assertEquals(12, it.getInt("found")) }
        assertTrue("only for the address it was saved for", "add an API key" in wrong("http://127.0.0.1:9", "")); phone("/api/scryer", JSONObject().put("url", scryer.url)).getOrThrow()

        // Asked again while it's still being asked: the second one counts.
        wait = 400; Hub.leaving.refresh(now = true); until("on its way") { asked.last() == "waiting" }; paused = true; wait = 0; Hub.leaving.refresh(now = true); until("nothing goes while it's paused") { row == null }; assertTrue(phone("/api/state").getOrThrow().getJSONObject("scryer").getString("note").contains("paused"))
        paused = false; Hub.leaving.refresh(now = true); until("and back") { row != null }
        assertFalse(phone("/api/scryer/forget").getOrThrow().getJSONObject("scryer").getBoolean("key")); assertNull(row); assertFalse(Hub.prefs.contains("scryer.key")); rest(65_000); assertNull(row)
        until("nothing left behind") { !File(Hub.app.filesDir, "leaving.json").exists() }
    }

    @Test fun `there straight away next time, whatever Scryer is doing`() {
        home(); key(down); dead = true
        // It's saved as soon as Scryer has said what's going, and again once Silo has said what those are.
        until("saved") { runCatching { JSONObject(File(Hub.app.filesDir, "leaving.json").readText()).getJSONObject("who").getJSONObject("dad").length() >= names.size }.getOrDefault(false) }
        val again = ScryerLink(Hub.silo); again.restore(); until("read back") { again.going().size == 13 }
        assertEquals(names, again.onto(Hub.LIBRARY, Hub.shelves[Hub.LIBRARY], emptyList()).first { it.id == Leaving.ROW }.cards.drop(1).map { it.title })
        // Scryer stops answering: what was known still stands.
        rest(11 * 60_000); assertEquals(13, row!!.cards.size); dead = false; titles[0].listed = false; rest(11 * 60_000); until("it's asked again") { row!!.cards.size == 12 }
        assertTrue("nothing here is only for show", row!!.cards.drop(1).all { it.kind == CardKind.TITLE })
    }
}
