package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.core.Story
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.DetailsPage.Pick
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.RecapPage
import dev.sysmoon.harbour.ui.Skin
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Catching up from a title's own page: when there's anything to go over, what has it written, what it says, and how it looks in each skin. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class CatchUpTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val app get() = shadowOf(Hub.app as android.app.Application)
    private val asked = CopyOnWriteArrayList<Asked>()
    private var silo: StandIn? = null
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()

    // What Silo has to say.
    @Volatile private var able = """{"state":"available","allowed":true,"just_said":true,"recaps":true,"ask":true}"""
    /** Which episode of the second series is next, and how far into it and the film they are, in seconds. */
    @Volatile private var next = 4
    @Volatile private var into = 1267
    @Volatile private var suggests = false
    /** How each recap stands. One that isn't here isn't said anything about. */
    private val stands = ConcurrentHashMap<String, String>()
    /** What it says to being asked for one, if it isn't that it has begun, and how often it says it. */
    private val refusals = CopyOnWriteArrayList<Answer>()
    @Volatile private var hold: (Asked) -> Unit = {}
    @Volatile private var broken: (Asked) -> Int = { 0 }

    private val names = listOf("The Pilot Boat", "Moorings", "A Fair Wind", "Slack Tide", "Neaps", "Holding Ground", "The Bar", "Episode 8")
    private val told = listOf("Mara brings the Constance in through a storm and finds nobody aboard. The last page of the ship\u2019s log has been torn out.",
        "Tom admits he let the ship past the bar without a pilot. Mara agrees to keep it quiet until the inquiry.",
        "Isla finds the missing page in her father\u2019s coat. The harbour master offers Tom his job back if he signs a false statement.")
    private val sofar = listOf("Isla shows Mara the page. The ship was meant to be met that night.", "Tom signs the statement, then goes looking for the night watchman.", "The watchman\u2019s cottage is empty and his boat has gone.")

    private fun q(s: String): String = JSONObject.quote(s)
    private fun bullet(series: Int, n: Int, text: String) = """{"text":${q(text)},"episode":{"id":"s${series}e$n","season":$series,"number":$n,"title":${q(names[n - 1])}}}"""
    private fun section(state: String, and: String = "") = """{"state":"$state","language":"en"$and}"""
    private val before get() = section("ready", ""","bullets":[${told.mapIndexed { i, it -> bullet(2, i + 1, it) }.joinToString(",")}]""")
    private val now get() = section("ready", ""","up_to_seconds":1260,"exact":true,"events":[${sofar.joinToString(",") { """{"text":${q(it)}}""" }}]""")

    private fun art(name: String, w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { o ->
        val n = name.hashCode() and 0xFFFF
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).apply { drawColor(Color.HSVToColor(floatArrayOf(n * 47f % 360, .45f, .5f))); drawCircle(w * (.2f + n % 7 * .1f), h * .4f, h * .24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8C08A.toInt() }) }
        }.compress(Bitmap.CompressFormat.JPEG, 90, o)
    }.toByteArray()

    private fun item(id: String, type: String, title: String, year: Int, and: String = "") = """{"content_id":"$id","type":"$type","title":${q(title)},"year":$year,"runtime":104,"content_rating":"PG","genres":["Drama","Mystery","Family"],"backdrop_url":"/api/v2/art/$id.jpg?sig=1&w=530"$and}"""
    private fun place(at: Int, of: Int) = if (at > 0) ""","position_seconds":$at,"duration_seconds":$of,"user_data":{"position_seconds":$at,"duration_seconds":$of}""" else ""
    private val marsh get() = item("marsh", "movie", "North by the Marsh", 2018, place(into, 6240))
    private fun part(series: Int, n: Int) = item("s${series}e$n", "episode", names[n - 1], 2024, ""","series_id":"water","series_title":"Low Water","season_number":$series,"episode_number":$n,"overview":"Somebody in the town knows why.","air_date":"2024-03-0$n","still_url":"/api/v2/art/s${series}e$n.jpg?sig=1","series_backdrop_url":"/api/v2/art/water.jpg?sig=1","files":[{}]""" +
        (if (series < 2 || n < next) ""","user_data":{"played":true}""" else if (n == next) place(into, 2700) else ""))
    private fun about(id: String): String? = when (id) {
        "marsh" -> marsh.dropLast(1) + ""","overview":"A house on the marsh, and a radio that's still on."}"""
        "water" -> item("water", "series", "Low Water", 2023, ""","season_count":2,"play_content_id":"s2e$next","overview":"A ship comes in with nobody aboard."""")
        else -> Regex("s(\\d)e(\\d+)").matchEntire(id)?.let { part(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
    }

    private fun answer(x: Asked): Answer {
        asked += x
        hold(x)
        broken(x).let { if (it > 0) return Answer(it, "") }
        val path = x.path.removePrefix("/api/v2")
        return when {
            path == "/profiles" -> Answer(200, """{"items":[{"id":"dad","name":"Dad","has_pin":false},{"id":"nell","name":"Nell","has_pin":false,"is_child":true}]}""")
            path == Story.CAN -> Answer(200, able)
            path == "/home/sections" -> Answer(200, """{"sections":[{"id":"c","section_type":"continue_watching","title":"Continue","items":[${part(2, next).dropLast(1)},"item_source":"in_progress","progress_updated_at":"2026-12-27T20:00:00Z"},$marsh]},{"id":"n","section_type":"recently_added","title":"New","items":[${item("water", "series", "Low Water", 2023, ""","play_content_id":"s2e$next"""")}]}]}""")
            path.startsWith("/art/") -> Answer(200, file = Regex("w=(\\d+)").find(x.query).let { m -> val w = m?.groupValues?.get(1)?.toInt() ?: 640; art(path, w, w * 9 / 16) })
            path.startsWith("/catalog/items/") -> about(path.substringAfterLast('/'))?.let { Answer(200, it) } ?: Answer(404, "")
            path == "/catalog/series/water/seasons" -> Answer(200, """{"items":[${(1..2).joinToString(",") { """{"content_id":"w$it","season_number":$it,"title":"Season $it","episode_count":8,"user_data":{"watched_count":${if (it == 1) 8 else next - 1}}}""" }}]}""")
            path.startsWith("/catalog/series/water/seasons/") -> path.split('/')[5].toInt().let { n -> Answer(200, """{"items":[${(1..8).joinToString(",") { part(n, it) }}]}""".replace("jpg?sig=1\"", "jpg?sig=1&w=${Regex("still_width=(\\d+)").find(x.query)?.groupValues?.get(1)}\"")) }
            path.endsWith("/companion/recaps") -> refusals.removeFirstOrNull() ?: JSONObject(x.body).getString("kind").let { kind -> stands[kind] = section("preparing"); Answer(202, """{"state":"preparing","retry_after_seconds":3}""", again = 3) }
            path.endsWith("/companion/earlier") -> Answer(200, """{"items":[${(1 until next).joinToString(",") { """{"episode":{"id":"s2e$it","season":2,"number":$it,"title":${q(names[it - 1])}},"events":[],"synopsis":"What part $it was about."}""" }}]}""")
            path.endsWith("/companion") -> path.split('/')[2].let { id -> Answer(200, """{"target":{"content_id":"$id","file_id":"f-$id","resume_seconds":$into,"catch_up_suggested":$suggests},"chip_hidden":false${stands.entries.joinToString("") { ""","${it.key}":${it.value}""" }}}""") }
            path.startsWith("/watch/") -> Answer(200, """{"content_id":"x","type":"movie","title":"T","versions":[{"file_id":"9"}]}""")
            path == "/playback/capabilities" -> Answer(200, """{"installation_id":"home-1"}""")
            path == "/playback/start" -> Answer(201, """{"outcome":"playable","session_id":"s1","stream":{"url":"/x","protocol":"http_progressive"}}""")
            else -> Answer(404, "")
        }
    }

    private fun begin(who: String = "dad", skin: Skin = Skin.HARBOUR) {
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        val s = StandIn(on = ::answer).also { silo = it }
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", s.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.profile", who).putString(Skin.KEY, skin.id).commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.silo.loadProfiles()
        until("signed in") { Hub.silo.profiles.size == 2 }
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("rows") { onward().size == 2 }
        until("what it can do") { Hub.prefs.contains("silo.can.$who.at") }
        looper.idleFor(Duration.ofSeconds(1))
        started()
    }

    @After fun close() {
        c.pause().stop().destroy()
        Hub.silo.player.left()
        Hub.prefs.edit().clear().commit()
        Kit.dress(false)
        looper.idleFor(Duration.ofSeconds(61))
        silo?.close()
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        File(Hub.app.cacheDir, "page").deleteRecursively()
        started()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what\n${seek(a.window.decorView, DetailsPage::class.java)?.now?.run { "$names told=$told recalled=$recalled" }}\n${recap.told}\n" + asked.joinToString("\n") { "${it.method} ${it.path}?${it.query} ${it.body}" } + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n", "\n") { it.msg })
    }
    private fun rest(ms: Long = 600) = looper.idleFor(Duration.ofMillis(ms))
    private fun started() = generateSequence { app.nextStartedActivity }.toList()
    private fun films() = started().filter { it.component?.className == PlayerActivity::class.java.name }
    private fun key(vararg codes: Int) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
        rest(60)
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK; private val play = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE

    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private val page get() = seek(a.window.decorView, DetailsPage::class.java)!!
    private val recap get() = seek(a.window.decorView, RecapPage::class.java)!!
    private val buttons get() = page.now!!.buttons.map { it.label.ifEmpty { it.id } }
    private fun get(what: String) = asked.filter { it.method == "GET" && it.path.endsWith(what) }
    private fun wanted() = asked.filter { it.path.endsWith("/companion/recaps") }.map { it.path.split('/')[4] to JSONObject(it.body) }
    private val stops get() = recap.told!!.stops

    private fun shot(name: String) {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(4) { view.draw(Canvas(b)); Thread.sleep(80); looper.idleFor(Duration.ofMillis(400)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The page of what they're part way through: the show, or the film after it. */
    private fun open(film: Boolean = false) {
        Hub.silo.let { until("the page") { if (!page.open) details.open(onward()[if (film) 1 else 0]); page.now?.told == true } }
        until("all there is to do") { page.now!!.recalled || !Hub.silo.can(Story.RECAPS) }
    }
    private val details get() = a.javaClass.getDeclaredField("details").apply { isAccessible = true }.get(a) as Details
    private fun onto(id: String) { repeat(12) { if ((page.pick as? Pick.Do)?.id == id) return; key(right) }; throw AssertionError("no $id in $buttons") }

    @Test fun `it's next to Resume when there's something to go over, and nothing else moves when it comes`() {
        stands["previously"] = section("not_started"); stands["so_far"] = section("not_started")
        val shut = CountDownLatch(1)
        hold = { if (it.path.endsWith("/companion")) shut.await() }
        begin()
        details.open(onward()[0])
        until("told about it") { page.now!!.told && page.now!!.episodes != null }
        assertEquals("those before it are there from the start", listOf("Resume episode 4", "From the start"), buttons)
        shut.countDown()
        until("the rest") { buttons.size > 2 }
        assertEquals(listOf("Resume episode 4", "From the start", "Catch me up", "Shuffle", "Watchlist"), buttons.take(5))
        assertTrue("they were here the other day, so it's only its icon", page.now!!.buttons[2].quiet); assertEquals("recap", page.now!!.buttons[2].icon)
        val q = get("/companion").single()
        assertEquals("the very episode that Resume begins", "/api/v2/watch/s2e4/companion", q.path); assertEquals("open=last_season&app_language=en-GB", q.query); assertEquals("dad", q.headers["x-profile-id"])
        assertEquals("looking doesn't have anything written", emptyList<Any>(), wanted())
    }

    @Test fun `it's said in full once they've been away a while, and not at all when there's nothing to say`() {
        stands["previously"] = before; suggests = true
        begin(); open()
        assertEquals("Catch me up", buttons[2]); assertFalse(page.now!!.buttons[2].quiet); shot("recap-button")
        // They've watched some of it since, on this TV or another.
        suggests = false; stands["previously"] = section("empty", ""","reason":"nothing_earlier""""); stands["so_far"] = section("off")
        key(back); rest(); open()
        until("nothing to go over") { "Catch me up" !in buttons }; assertEquals(listOf("Resume episode 4", "From the start", "Shuffle"), buttons.take(3))
    }

    @Test fun `with it off in Silo nothing is asked, and it turns up soon after it's turned on`() {
        able = """{"state":"disabled","allowed":false,"just_said":false,"recaps":false}"""; stands["previously"] = before
        begin(); open(); rest(3_000)
        assertFalse("Catch me up" in buttons); assertEquals(emptyList<Asked>(), get("/companion")); assertTrue("the rest didn't wait for anything", "Shuffle" in buttons)
        key(back); rest()
        able = """{"state":"available","allowed":true,"just_said":true,"recaps":true}"""
        looper.idleFor(Duration.ofMinutes(6)); Hub.silo.freshen()
        until("it can now") { Hub.silo.can(Story.RECAPS) && Hub.silo.can(Story.SAID) }; assertFalse(Hub.silo.can(Story.ASK))
        open(); until("there it is") { "Catch me up" in buttons }
    }

    @Test fun `each TV chooses whether a pause shows what was just said, here or from the phone`() {
        able = """{"state":"disabled","allowed":false,"just_said":false,"recaps":false}"""
        begin()
        val phone = SetupActions { true }; fun told() = phone.route("/api/state", JSONObject()).getJSONObject("silo").opt("said")
        val list = seek(a.window.decorView, Chooser::class.java)!!; fun row() = chooserRows(list).firstOrNull { it.id == "said" }
        fun goes(): Set<String> { started(); open(film = true); key(ok); return films().single().getStringArrayExtra("story").orEmpty().toSet().also { Hub.silo.player.left(); c.pause().resume(); key(back); rest() } }
        key(KeyEvent.KEYCODE_MENU); assertEquals("settings", list.kind); assertNull("there's none of it to turn off", row()); assertNull(told()); key(back)
        able = """{"state":"available","allowed":true,"just_said":true,"recaps":false,"ask":true}"""
        // It's looked at every ten minutes. The screensaver has come up by then, and any button ends it.
        Hub.prefs.edit().putBoolean("who.ask", false).commit(); rest(10 * 60_000L); until("it's noticed") { Hub.silo.player.says }; key(back)
        assertEquals("on to begin with", true, told()); assertEquals(setOf(Story.SAID, Story.ASK), goes())
        key(KeyEvent.KEYCODE_MENU); assertEquals("On", row()!!.note); val at = chooserRows(list).indexOfFirst { it.id == "said" }; repeat(at) { key(down) }; assertEquals("said", list.picked!!.id); shot("settings-said")
        key(ok); assertEquals("Off", row()!!.note); assertEquals(false, told()); key(back); assertEquals("the rest of it stays", setOf(Story.ASK), goes())
        phone.route("/api/direct", JSONObject().put("said", true)); assertEquals(true, told()); assertEquals(setOf(Story.SAID, Story.ASK), goes())
        key(KeyEvent.KEYCODE_MENU); assertEquals("On", row()!!.note); key(back)
    }
    @Suppress("UNCHECKED_CAST") private fun chooserRows(list: Chooser) = Chooser::class.java.getDeclaredField("choices").apply { isAccessible = true }.get(list) as List<Choice>

    @Test fun `when Silo is slow to say, the rest don't wait for long`() {
        stands["previously"] = before
        val shut = CountDownLatch(1)
        try {
            hold = { if (it.path.endsWith("/companion")) shut.await() }
            begin(); details.open(onward()[0]); until("told about it") { page.now!!.told }
            until("the rest all the same") { "Shuffle" in buttons }; assertFalse("Catch me up" in buttons)
            // It comes late, and the highlight stays with what it was on.
            onto("mix"); shut.countDown(); until("and there it is") { "Catch me up" in buttons }
            assertEquals("mix", (page.pick as Pick.Do).id)
        } finally { shut.countDown() }
    }

    @Test fun `opening it has it written, once, and it's there to read as it comes`() {
        stands["previously"] = section("not_started"); stands["so_far"] = section("not_started")
        begin(); open(); onto("recap"); key(ok)
        assertTrue(recap.open)
        until("they've been asked for") { wanted().size == 2 && stops.size == 4 }
        assertEquals("what it's about, from the episodes it knows", listOf("Episode 1", "Episode 2", "Episode 3", "So far in this episode"), stops.map { it.name }); assertEquals(names.take(4), stops.map { it.title })
        assertTrue(stops.all { it.writing }); assertEquals(Story.WRITING, recap.told!!.note)
        assertEquals("Series 2, episode 4", recap.told!!.place); assertEquals("Slack Tide \u00b7 21 minutes in", recap.told!!.into); assertEquals("Resume episode 4", recap.told!!.play)
        assertEquals(setOf("previously", "so_far"), wanted().map { it.second.getString("kind") }.toSet())
        for ((id, body) in wanted()) { assertEquals("s2e4", id); assertEquals("a title page has nothing else to say", setOf("kind", "app_language"), body.keys().asSequence().toSet()) }
        shot("recap-writing")
        // One comes before the other.
        stands["previously"] = before
        until("the first of it") { stops.count { it.writing } == 1 }
        assertEquals(told, stops.take(3).flatMap { it.said }); assertTrue(stops[3].writing); assertEquals(Story.WRITING, recap.told!!.note)
        stands["so_far"] = now
        until("the rest of it") { stops.none { it.writing } }
        assertEquals(sofar, stops[3].said); assertEquals(Story.CARE, recap.told!!.note)
        val looks = get("/companion").size; rest(20_000); assertEquals("there's no more to look for", looks, get("/companion").size)
        assertEquals("each was only asked for once", 2, wanted().size)
        assertEquals("file_id=f-s2e4&recapped=true&app_language=en-GB", get("/companion/earlier").single().query)
        until("their pictures") { recap.told!!.arts.all { !it.isNullOrEmpty() } }; assertTrue(recap.told!!.arts[3]!!, "s2e4.jpg" in recap.told!!.arts[3]!!)
        shot("recap")
        key(ok); assertEquals("s2e4", films().single().getStringExtra("film"))
        until("from where they were") { asked.any { it.path.endsWith("/playback/start") } }; assertFalse("it's not from the beginning", JSONObject(asked.last { it.path.endsWith("/playback/start") }.body).optDouble("start_position", -1.0) == 0.0)
        until("it's over by the time they're back") { !recap.open }; assertTrue(page.open)
    }

    @Test fun `Back goes to the title's page, and OK carries on while it's still being written`() {
        stands["previously"] = section("not_started")
        begin(); open(); onto("recap"); key(ok); until("asked for") { wanted().size == 1 && stops.isNotEmpty() }
        assertEquals("nothing's said of this one", listOf(false, false, false), stops.map { it.now })
        key(back); rest(); assertFalse(recap.open); assertTrue(page.open); assertEquals("recap", (page.pick as Pick.Do).id)
        // One can have been on its way.
        Thread.sleep(200); val looks = get("/companion").size; rest(15_000); assertEquals("nobody is waiting for it", looks, get("/companion").size)
        key(ok); assertTrue(recap.open); until("it's still on its way") { stops.isNotEmpty() && stops.all { it.writing } }; assertEquals("Silo has it in hand", 1, wanted().size)
        key(play); assertEquals("s2e4", films().single().getStringExtra("film"))
    }

    @Test fun `a film stopped half way, and the first of a new series`() {
        stands["so_far"] = section("ready", ""","up_to_seconds":1260,"exact":true,"events":[{"text":"Edie comes back to clear out her late uncle\u2019s house."},{"text":"She finds his radio still on."}]""")
        begin(); open(film = true); assertEquals(listOf("Resume", "From the start", "Catch me up"), buttons.take(3)); onto("recap"); key(ok)
        until("the film so far") { recap.told?.stops?.isNotEmpty() == true }
        assertEquals("2018 \u00b7 Drama, Mystery", recap.told!!.place); assertEquals("21 minutes in", recap.told!!.into); assertEquals("Resume", recap.told!!.play)
        stops.single().let { assertEquals("So far", it.name); assertEquals("up to 21:00", it.upTo); assertEquals(2, it.said.size) }; assertEquals("the film's own picture", listOf<String?>(""), recap.told!!.arts)
        assertEquals("/api/v2/watch/marsh/companion", get("/companion").last().path); assertEquals("there's nothing before a film", emptyList<Asked>(), get("/companion/earlier"))
        shot("recap-film"); key(back, back); rest()
        // The next one is the first of its series.
        stands.clear(); next = 1; into = 0
        stands["last_season"] = section("ready", ""","range":{"season":1,"first_episode":6,"last_episode":8},"bullets":[${(6..8).joinToString(",") { bullet(1, it, "What happened in part $it.") }}]"""); stands["previously"] = section("empty")
        Hub.silo.freshen(); looper.idleFor(Duration.ofSeconds(21)); Hub.silo.freshen(); until("it's next") { onward().firstOrNull()?.target == "s2e1" }
        open(); until("nothing begun") { buttons.first() == "Play episode 1" }; assertEquals("Catch me up", buttons[1]); onto("recap"); key(ok)
        until("how it ended") { recap.told?.stops?.size == 3 }
        assertEquals("How series 1 ended", recap.told!!.place); assertEquals("Before series 2, episode 1", recap.told!!.into); assertEquals("Play episode 1", recap.told!!.play)
        until("pictures from the series before") { recap.told!!.arts.map { it?.substringAfterLast('/')?.substringBefore('?') } == listOf("s1e6.jpg", "s1e7.jpg", "s1e8.jpg") }; assertEquals("only called by its number", listOf("Holding Ground", "The Bar", ""), stops.map { it.title })
        shot("recap-series")
    }

    @Test fun `when Silo is busy it's asked again when it said, and when it won't it says so`() {
        stands["previously"] = section("not_started"); refusals += Answer(429, "", again = 7)
        begin(); open(); onto("recap"); key(ok)
        until("asked for") { wanted().size == 1 }; until("the answer is in") { refusals.isEmpty() }
        rest(5_000); Thread.sleep(50); assertEquals("it said seven seconds", 1, wanted().size)
        until("asked again") { wanted().size == 2 }; assertEquals("nothing's wrong with it", Story.WRITING, recap.told!!.note)
        stands["previously"] = section("failed"); until("it couldn't") { recap.told!!.why.isNotEmpty() }; assertEquals(Story.NONE, recap.told!!.why); assertEquals(emptyList<Any>(), stops); shot("recap-failed")
        key(back); rest()
        // One of them is turned down for good.
        stands["previously"] = before; stands["so_far"] = section("not_started"); refusals += Answer(422, "")
        key(ok); until("some of it") { recap.told!!.note == Story.SOME }; assertEquals(3, stops.size); assertEquals(3, wanted().size)
        rest(15_000); assertEquals("it isn't asked again", 3, wanted().size)
    }

    @Test fun `Silo stops answering, and comes back`() {
        stands["previously"] = before
        begin(); open(); onto("recap")
        broken = { if (it.path.endsWith("/companion")) 502 else 0 }
        key(ok); until("it says so") { recap.told!!.why == Story.SILENT }
        broken = { 0 }; until("there it is") { recap.told!!.stops.size == 3 }; assertEquals("", recap.told!!.why); assertEquals(Story.CARE, recap.told!!.note)
        key(back); rest()
        // Whoever looks after it has just turned it off.
        broken = { if (it.path.endsWith("/companion")) 409 else 0 }
        key(ok); until("it's off") { "turned on" in recap.told!!.why }; val looks = get("/companion").size; rest(15_000); assertEquals("so that's that", looks, get("/companion").size)
    }

    @Test fun `it isn't left up over something else`() {
        stands["previously"] = before; stands["so_far"] = now
        begin(); open(); onto("recap"); key(ok); until("it's up") { recap.told!!.stops.size == 4 }
        // Somebody has finished it on another TV.
        next = 5; into = 0; details.again()
        until("the page has moved on") { buttons.first() == "Play episode 5" }; assertFalse("that was about the one before", recap.open)
        until("asked about the new one") { get("/companion").last().path.contains("s2e5") }
        key(play); assertEquals("s2e5", films().single().getStringExtra("film"))
        c.pause().resume(); rest(); until("there's a recap of that too") { "Catch me up" in buttons }; onto("recap"); key(ok); assertTrue(recap.open)
        details.open(onward()[1]); rest(); assertFalse("another title's page", recap.open); assertEquals("North by the Marsh", page.now!!.card.title)
    }

    @Test fun `a child has it too, in their own clothes`() {
        stands["previously"] = before; stands["so_far"] = now; suggests = true
        begin("nell"); open(); assertTrue(Kit.young); assertEquals("Catch me up", buttons[2]); shot("recap-button-child")
        onto("recap"); key(ok); until("it's up") { recap.told!!.stops.size == 4 && recap.told!!.arts.none { it == null } }; shot("recap-child")
        assertEquals("nell", get("/companion").last().headers["x-profile-id"])
    }

    @Test fun `one at a time in Focus, as large as they come`() {
        stands["previously"] = before; stands["so_far"] = now; suggests = true
        begin(skin = Skin.FOCUS); open(); shot("recap-button-focus"); onto("recap"); key(ok)
        until("their pictures") { recap.told!!.stops.size == 4 && recap.told!!.arts.none { it == null } }
        assertTrue("from Silo at that size", asked.any { "still_width=1280" in it.query })
        shot("recap-focus"); key(down); key(right, right, right); shot("recap-focus-last")
        val spot = recap.javaClass.getDeclaredField("slide").apply { isAccessible = true }; assertEquals(3, spot.getInt(recap)); key(right); assertEquals("that's the last", 3, spot.getInt(recap)); key(left); assertEquals(2, spot.getInt(recap))
        // More comes, and what they're reading stays put.
        assertTrue(recap.open); key(ok); assertEquals("s2e4", films().single().getStringExtra("film"))
    }

    @Test fun `on the wall in Gallery, and there's more below`() {
        stands["previously"] = section("ready", ""","bullets":[${(1..3).flatMap { n -> List(4) { bullet(2, n, told[n - 1]) } }.joinToString(",")}]"""); stands["so_far"] = now; suggests = true
        begin(skin = Skin.GALLERY); open(); shot("recap-button-gallery")
        repeat(12) { if ((page.pick as? Pick.Do)?.id != "recap") key(down) }; key(ok); until("it's up") { recap.told!!.stops.size == 4 && recap.told!!.arts.none { it == null } }
        assertEquals("a lot about each is set out one thing at a time", listOf(4, 4, 4, 3), stops.map { it.said.size })
        shot("recap-gallery"); val at = recap.javaClass.getDeclaredField("at").apply { isAccessible = true }
        assertEquals(0, at.getInt(recap)); key(down); assertEquals(1, at.getInt(recap)); shot("recap-gallery-on"); repeat(9) { key(down) }; val last = at.getInt(recap); assertTrue("$last", last in 1..8); key(up); assertEquals(last - 1, at.getInt(recap))
    }
}
