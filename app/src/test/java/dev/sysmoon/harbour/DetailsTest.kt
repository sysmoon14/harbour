package dev.sysmoon.harbour

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Fame
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.play.Bill
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.play.TrailerActivity
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.DetailsPage.Kind
import dev.sysmoon.harbour.ui.DetailsPage.Pick
import dev.sysmoon.harbour.ui.WishPage
import org.json.JSONObject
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** What a film or a show says about itself before it plays: what's on the page, how to get about on it, and what each thing there does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class DetailsTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val app get() = shadowOf(Hub.app as android.app.Application)
    private val asked = CopyOnWriteArrayList<Asked>()
    private lateinit var silo: StandIn
    private lateinit var c: ActivityController<HomeActivity>
    private val a get() = c.get()
    private val api = Fame.API
    private val pictures = Wanted.PICTURES

    // What Silo has to say, and whether it does.
    @Volatile private var silent = false
    @Volatile private var refuses = false
    @Volatile private var slow = 0L
    /** How far they are through the film, and which episode of the show is next. */
    @Volatile private var at = 2160
    @Volatile private var next = 7
    /** Waits on the server for as long as an answer is to be late. */
    @Volatile private var hold: (Asked) -> Unit = {}
    /** Silo has no trailer of its own for the film, and knows of some on YouTube. */
    @Volatile private var tubes = false
    /** The one of the third series they've watched. */
    @Volatile private var watched = 0
    @Volatile private var listed = false
    /** What Silo has been told of the second series: null for as it was. */
    @Volatile private var ticks: Boolean? = null
    @Volatile private var forgotten = false
    @Volatile private var copies = 2
    /** What a newer Silo has to say: favourites and ratings, the rest of a box set, what's still to come, and names for some series. */
    @Volatile private var newer = false
    /** How long it takes over which series there are. */
    @Volatile private var counting = 0L
    @Volatile private var loved = false
    @Volatile private var rated = 0
    /** What a phone has asked of this TV, and what it said. */
    private val orders = CopyOnWriteArrayList<String>()
    private val told = CopyOnWriteArrayList<String>()
    @Volatile private var revision = 0
    /** What they've turned on in Silo's apps. */
    @Volatile private var likes = emptyList<String>()
    private val opinions get() = if (newer) ""","is_favorite":$loved""" else ""
    private fun day(n: Long) = java.time.LocalDate.now().plusDays(n)
    @Volatile private var more = true

    private fun art(n: Int, w: Int = 640, h: Int = 360): ByteArray = ByteArrayOutputStream().also { o ->
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).apply {
                drawColor(android.graphics.Color.HSVToColor(floatArrayOf(n * 47f % 360, .5f, .55f)))
                drawCircle(w * .68f, h * .4f, h * .24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8C08A.toInt() })
            }
        }.compress(Bitmap.CompressFormat.JPEG, 90, o)
    }.toByteArray()

    private fun item(id: String, type: String, title: String, year: Int, and: String = "") = """{"content_id":"$id","type":"$type","title":"$title","year":$year,"runtime":104,"content_rating":"PG","genres":["Drama","Family"],"backdrop_url":"/api/v2/art/$id.jpg?sig=1&w=530"$and}"""
    private val lantern get() = item("lantern", "movie", "The Lantern", 2021, if (at > 0) ""","position_seconds":$at,"duration_seconds":6240,"user_data":{"position_seconds":$at,"duration_seconds":6240}""" else "")
    private fun part(series: Int, n: Int) = item("s${series}e$n", "episode", "Part $n", 2024, ""","series_id":"harbour","series_title":"Harbour Lights","season_number":$series,"episode_number":$n,"overview":"The boat comes in with nobody aboard, and part $n is about finding out why. The keeper has seen it before, a long time ago.","air_date":"2024-03-0$n","still_url":"/api/v2/art/s${series}e$n.jpg?sig=1","series_backdrop_url":"/api/v2/art/harbour.jpg?sig=1","files":[{}]${if (series < 2 || series == 2 && n < next || series == 3 && n == watched) ""","user_data":{"played":true}""" else if (series == 2 && n == next) ""","position_seconds":700,"duration_seconds":2700,"user_data":{"position_seconds":700,"duration_seconds":2700}""" else ""}""")

    private val people = """"cast":[${(1..9).joinToString(",") { """{"person_id":"$it","name":"${listOf("Ada Vale", "Bo Marsh", "Cleo Hart", "Dan Osei", "Edie Lund", "Finn Adair", "Greta Moss", "Hal Brandt-Williamson", "Ivy Stone")[it - 1]}","character":"The Keeper $it","order":$it${if (it == 7) "" else ""","photo_url":"/api/v2/art/face$it.jpg?sig=1""""}}""" }}],
        "crew":[{"person_id":"20","name":"Jo Reed","job":"Producer"},{"person_id":"21","name":"Kit Lowe","job":"Director"},{"person_id":"21","name":"Kit Lowe","job":"Writer"}]"""
    private fun copy(file: String, tall: String, bytes: Long, sound: String, words: String) = """{"file_id":"$file","resolution":"$tall","file_size":$bytes,"audio_tracks":[{"codec":"$sound","channels":6,"language":"en","title":""}],"subtitle_tracks":[$words]}"""
    private val versions get() = """"versions":[${listOf(copy("9", "2160p", 41_800_000_000, "truehd", """{"language":"en"},{"language":"fr"}"""), copy("10", "1080p", 9_200_000_000, "eac3", """{"language":"en"}""")).take(copies).joinToString(",")}],"playback_variants":[{"default_file_id":"9","part_count":1}]"""

    private fun about(id: String): String? = when (id) {
        "lantern" -> lantern.dropLast(1) + ""","overview":"A lighthouse keeper's daughter finds a boat with nobody in it, and goes to sea to find out whose it was. What she brings back changes everyone in the village.","rating_imdb":7.4,"advisory_age":8,"advisory_source":"commonsense","rating_rt_critic":91,"release_date":"2021-10-08","studios":["Longshore Films"],"countries":["GB"],"user_state":{"in_watchlist":$listed$opinions}${if (rated > 0) ""","user_rating":$rated""" else ""},$people,$versions,
            "extras":[{"content_id":"x1","kind":"behind_the_scenes","title":"Building the lighthouse","duration_seconds":900,"still_url":"/api/v2/art/x1.jpg?sig=1"}${if (tubes) "" else """,{"content_id":"x2","kind":"trailer","title":"Trailer","duration_seconds":140}"""}],"videos":[${if (tubes) """{"site":"YouTube","site_key":"first-1","kind":"trailer","name":"Official Trailer"},""" else ""}{"site":"YouTube","site_key":"abc-DEF_123","kind":"Featurette","name":"Meet the keeper"}${if (tubes) """,{"site":"YouTube","site_key":"second_2","kind":"teaser","name":"Teaser"}""" else ""}]}"""
        "snow" -> item("snow", "movie", "Snowbound", 2019, ""","overview":"A train stops in the snow.",$people""")
        "harbour" -> item("harbour", "series", "Harbour Lights", 2023, ""","season_count":2,"play_content_id":"s2e$next","overview":"Everyone in the village has a reason to watch the sea.","first_air_date":"2023-02-05","networks":["BBC One"],"user_state":{"in_watchlist":$listed$opinions}${if (rated > 0) ""","user_rating":$rated""" else ""},$people""")
        "bare" -> item("bare", "series", "Nothing Yet", 2024, ""","overview":"It hasn't started.",$people""")
        else -> Regex("s(\\d)e(\\d+)").matchEntire(id)?.let { part(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
    }

    private fun answer(x: Asked): Answer {
        asked += x
        hold(x)
        val path = x.path.removePrefix("/api/v2")
        if (path.startsWith("/catalog") || path.startsWith("/recommend")) { Thread.sleep(slow); if (silent) return Answer(500, "") }
        return when {
            path == "/profiles" -> Answer(200, """{"items":[{"id":"dad","name":"Dad","has_pin":false},{"id":"nell","name":"Nell","has_pin":false,"is_child":true}]}""")
            path == "/home/sections" -> Answer(200, """{"sections":[{"id":"c","section_type":"continue_watching","title":"Continue","items":[${if (at > 0) "$lantern," else ""}${part(2, next).dropLast(1)},"item_source":"in_progress","progress_updated_at":"2026-12-27T20:0$next:00Z"}]},{"id":"n","section_type":"recently_added","title":"New","items":[${item("snow", "movie", "Snowbound", 2019)},${item("harbour", "series", "Harbour Lights", 2023, ""","play_content_id":"s2e$next"""")},
                ${item("hs3", "season", "Season 3", 2024, ""","series_id":"harbour","series_title":"Harbour Lights","season_number":3,"play_content_id":"s3e4"""")},${part(3, 2)},${item("bare", "series", "Nothing Yet", 2024)}]}]}""")
            path.startsWith("/art/") -> Answer(200, file = art(path.hashCode() and 7, if ("face" in path) 320 else 640, if ("face" in path) 400 else 360))
            newer && path == "/catalog/items/lantern/box-set" -> Answer(200, """{"box_set":{"id":"b","title":"The Lantern Collection","library_id":"1","movie_count":4,"played_count":1,"items":[$lantern,${item("lantern2", "movie", "The Lantern Returns", 2023, ""","user_state":{"played":true}""")},${item("lantern3", "movie", "The Last Lantern", 2025)}]}}""")
            path.endsWith("/unavailable-episodes") -> Answer(200, """{"items":[${if ("hs2" in path) listOf(9 to 2L, 10 to 9L, 11 to 40L).joinToString(",") { (n, d) -> """{"content_id":"u$n","season_number":2,"episode_number":$n,"title":"${if (n == 11) "Episode 11" else "Part $n"}","overview":"Nobody knows yet what happens in this one.","air_date":"${day(d)}","runtime":45,"still_url":"/api/v2/art/u$n.jpg?sig=1"}""" } else ""}]}""")
            path == "/catalog/items/batch" -> Answer(200, """{"items":[$lantern],"missing_ids":[]}""")
            path.startsWith("/catalog/items/") -> about(path.substringAfterLast('/'))?.let { Answer(200, it) } ?: Answer(404, "")
            path == "/catalog/series/harbour/seasons" -> Answer(200.also { Thread.sleep(counting) }, """{"items":[${(if (forgotten) listOf(0, 0, 0) else listOf(8, when (ticks) { null -> 6; true -> 8; false -> 0 }, 0)).mapIndexed { i, n -> """{"content_id":"hs${i + 1}","season_number":${i + 1},"title":"${if (newer && i > 0) listOf("The Long Winter", "Season 3: Thaw")[i - 1] else "Season ${i + 1}"}","episode_count":9,"user_data":{"watched_count":$n,"unplayed_count":${8 - n},"played":${n == 8}}}""" }.joinToString(",")}]}""")
            path.startsWith("/favorites/") || path.startsWith("/ratings/") || path.startsWith("/not-interested/") -> Answer(if (refuses) 500 else 204, "")
            path.startsWith("/playback/remote/") -> { if (path.endsWith("/responses")) { JSONObject(x.body).let { o -> told += o.getString("command_id") + " " + o.getString("result"); orders.removeIf { "\"id\":\"${o.getString("command_id")}\"" in it } } } else if (JSONObject(x.body).getInt("wait_ms") > 0) Thread.sleep(100)
                Answer(200, """{"self_id":"tv","revision":${++revision},"server_ms":1000000,"devices":[],"groups":[],"operations":[],"commands":[${orders.joinToString(",")}]}""") }
            path == "/settings/values/effective" -> Answer(200, """{"items":[${likes.joinToString(",") { """{"key":"$it","value":true,"source":"profile"}""" }}]}""")
            path == "/shuffles" -> if (refuses) Answer(500, "") else Answer(201, """{"id":"mix-1","current":${part(3, 5)},"next":${part(1, 2)}}""")
            path == "/catalog/series/bare/seasons" -> Answer(200, """{"items":[]}""")
            path.startsWith("/catalog/series/harbour/seasons/") -> path.split('/')[5].toInt().let { n -> Answer(200, """{"items":[${(1..8).joinToString(",") { part(n, it) }}]}""") }
            path.startsWith("/recommendations/similar/") -> if (more) Answer(200, """{"items":[$lantern,${item("snow", "movie", "Snowbound", 2019)},${item("harbour", "series", "Harbour Lights", 2023)}]}""") else Answer(200, """{"items":[]}""")
            path.startsWith("/catalog/people/") -> Answer(200, """{"id":"1","name":"Ada Vale","tmdb_id":"501"}""")
            path == "/catalog" -> Answer(200, """{"items":[$lantern,${item("snow", "movie", "Snowbound", 2019)}]}""")
            path == "/history/remove" -> Answer(if (refuses) 500 else 204, "").also { if (!refuses) forgotten = true }
            path.startsWith("/watchlist/") || path.startsWith("/watched/") -> { Thread.sleep(slow); Answer(if (refuses) 500 else 204, "") }
            path.startsWith("/watch/") -> path.substringAfterLast('/').let { id -> Answer(200, """{"content_id":"$id","type":"movie","title":"T",$versions}""") }
            path == "/playback/capabilities" -> Answer(200, """{"installation_id":"home-1"}""")
            path == "/playback/start" -> Answer(201, """{"outcome":"playable","session_id":"s1","stream":{"url":"/x","protocol":"http_progressive"}}""")
            path.startsWith("/3/person/") -> Answer(200, """{"birthday":"1980-01-01","combined_credits":{"cast":[{"media_type":"movie","id":31,"title":"The Quiet Shore","release_date":"2012-05-01","character":"Alice","vote_count":9000,"order":0,"poster_path":"/31.jpg","backdrop_path":"/31.jpg","overview":"A quiet one."}]}}""")
            path.startsWith("/t/p/") -> Answer(200, file = art(3, 342, 513))
            else -> Answer(404, "")
        }
    }

    @Before fun open() {
        Later.start(looper)
        dev.sysmoon.harbour.ui.Glass.behind(null)
        silo = StandIn(on = ::answer)
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", silo.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.profile", "dad").commit()
        // The last test's would do for the rows this one waits for, here or as Silo's link remembers them.
        kept.clear()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        Hub.silo.loadProfiles()
        until("signed in") { Hub.silo.profiles.size == 2 }
        c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("rows") { "dad" in kept && beyond().isNotEmpty() && onward().isNotEmpty() }
        looper.idleFor(Duration.ofSeconds(1))
        started()
    }

    /** What Silo has said is on each person's home screen. */
    private val kept get() = Hub.silo.javaClass.getDeclaredField("kept").apply { isAccessible = true }.get(Hub.silo) as MutableMap<*, *>

    @After fun close() {
        c.pause().stop().destroy()
        Hub.silo.player.left()
        Fame.API = api; Wanted.PICTURES = pictures
        Hub.prefs.edit().clear().commit()
        looper.idleFor(Duration.ofSeconds(61))
        silo.close()
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        for (d in listOf("page", "people", "fame")) File(Hub.app.cacheDir, d).deleteRecursively()
        started()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what\n${page.now?.run { "${buttons.map { it.label }} told=$told focus=${page.pick}" }}\n" + asked.joinToString("\n") { "${it.method} ${it.path}?${it.query}" } + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n", "\n") { it.msg })
    }
    private fun rest(ms: Long = 600) = looper.idleFor(Duration.ofMillis(ms))
    private fun started() = generateSequence { app.nextStartedActivity }.toList()
    private fun films() = started().filter { it.component?.className == PlayerActivity::class.java.name }
    private fun nothing(why: String) = assertEquals(why, emptyList<String?>(), films().map { it.getStringExtra("film") })
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        a.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
        rest(60)
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK; private val play = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE

    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
    private fun <T : View> find(type: Class<T>): T = seek(a.window.decorView, type)!!
    private val page get() = find(DetailsPage::class.java)
    private val bill get() = find(Bill::class.java)
    private val chooser get() = find(Chooser::class.java)
    private val names get() = page.now!!.buttons.map { it.label.ifEmpty { it.id } }
    private val on get() = (page.pick as? Pick.Do)?.id

    private fun shot(name: String) {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(6) { view.draw(Canvas(b)); Thread.sleep(120); looper.idleFor(Duration.ofMillis(400)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Onto the first row, and [steps] along it. */
    /** So many along [row] of Films & shows, from the top. */
    private fun onto(row: Int, steps: Int = 0) { key(back, back); repeat(row) { key(down) }; repeat(steps) { key(right) } }
    private fun told() = until("told all about it") { page.now?.about != null && page.now!!.buttons.size > 2 }
    private fun filmPage() { onto(ONWARD); key(ok); told(); until("and what's like it") { page.now!!.alike.isNotEmpty() || !more } }
    private fun showPage() { onto(ONWARD, 1); key(ok); told(); until("episodes") { page.now!!.episodes?.size == 8 && page.now!!.play != null } }
    private fun row(kind: Kind) { repeat(12) { if (page.now!!.focus == kind) return; key(down) }; assertEquals(kind, page.now!!.focus) }

    @Test fun `a film says what it is before it plays, and OK again carries on`() {
        slow = 700
        onto(ONWARD); key(ok)
        assertTrue(page.open); nothing("OK is only to look")
        assertEquals("up at once, with what the card knows", listOf("Resume", "From the start"), names)
        assertFalse(page.now!!.told)
        slow = 0; told()
        assertEquals(listOf("Resume", "From the start", "Trailer", "Watchlist", "Mark as watched"), names)
        assertEquals("the highlight is where it was", "play", on)
        until("what's like it") { page.now!!.alike.size == 2 }
        assertFalse("not itself", page.now!!.alike.any { it.title == "The Lantern" })
        shot("details-film")
        key(ok)
        val i = films().single()
        assertEquals("lantern", i.getStringExtra("film")); assertEquals("dad", i.getStringExtra("person"))
        until("from where they were") { asked.any { it.path.endsWith("/playback/start") } }
        // Back from it, the page is still there, and has kept up.
        c.pause().stop(); at = 4000; Hub.askWho = false; Hub.errand = true; c.start().resume()
        until("less of it left") { page.now!!.about!!.at == 4000.0 }
        assertTrue(page.open); assertTrue(page.now!!.about!!.facts().contains("37 min left"))
        key(back); rest(); assertFalse(page.open); assertFalse(a.isFinishing)
    }

    /** They've changed how they like things on their phone, and home has found out. */
    private fun liking(vararg keys: String) {
        likes = keys.toList(); looper.idleFor(Duration.ofSeconds(61)); Hub.silo.freshen(); val before = asked.count { it.path.endsWith("/home/sections") }
        until("home knows") { Hub.silo.tastes().let { it.veils == ("catalog.hide_unwatched_episode_images" in likes) && it.ages == ("catalog.show_advisory_age" in likes) } }
        if (Hub.silo.tastes().veils) until("and has the rows again") { asked.count { it.path.endsWith("/home/sections") } > before && Hub.shelves[Hub.LIBRARY].isNotEmpty() }
        rest()
    }

    @Test fun `nothing's given away about an episode to those who'd rather it wasn't`() {
        val had = Hub.shelves[Hub.LIBRARY].flatMap { it.cards }.first { it.id == "silo:s3e2" }.art; assertTrue(had, "s3e2.jpg" in had)
        liking("catalog.hide_unwatched_episode_images", "catalog.hide_unwatched_episode_overviews")
        until("the show's own picture") { "harbour.jpg" in Hub.shelves[Hub.LIBRARY].flatMap { it.cards }.first { it.id == "silo:s3e2" }.art }
        showPage(); row(Kind.EPISODES); until("the episodes") { page.now!!.episodes?.size == 8 }
        val s = page.now!!; assertTrue(s.tastes.veils && s.tastes.hushes); val e = s.episodes!!.first { !it.seen && it.at <= 0 }
        assertTrue(e.picture(s.tastes).startsWith("veil:")); assertEquals("What happens is hidden until you start it", e.about(s.tastes)); shot("details-veiled")
    }

    @Test fun `what age it's suggested for, once they've asked to be told`() {
        filmPage(); assertFalse("Suggested" in page.now!!.about!!.facts()); key(back); rest()
        liking("catalog.show_advisory_age"); filmPage(); assertTrue(page.now!!.about!!.facts(), "PG \u00b7 Suggested for 8+" in page.now!!.about!!.facts()); shot("details-advice")
    }

    @Test fun `Play before Silo has said which episode is next waits for that in the player`() {
        val shut = java.util.concurrent.CountDownLatch(1)
        try {
            filmPage(); row(Kind.ALIKE); key(right); assertEquals("Harbour Lights", (page.pick as Pick.Title).card.title)
            hold = { if ("harbour" in it.path) shut.await() }
            key(ok); assertTrue(page.now!!.show); assertNull("nobody has said", page.now!!.play); assertEquals("Play", names.first()); nothing("it's only a look")
            key(ok); val i = films().single(); assertEquals("the show itself", "harbour", i.getStringExtra("film")); assertEquals("Harbour Lights", i.getStringExtra("title"))
            rest(2_000); assertTrue("it's never guessed", asked.none { "/watch/" in it.path })
            shut.countDown()
            until("the one that's next") { asked.any { it.path.endsWith("/playback/start") } }
            assertEquals(listOf("s2e7"), asked.filter { "/watch/" in it.path }.map { it.path.substringAfterLast('/') })
            // From here on the page knows as well.
            c.pause().resume(); until("the page has caught up") { names.first() == "Resume episode 7" }
            key(ok); assertEquals("s2e7", films().single().getStringExtra("film")); c.pause().resume(); rest()
            // The remote's own button does the same, from the row it's in.
            key(back); rest(); assertEquals("lantern", page.now!!.about!!.id); row(Kind.ALIKE); assertEquals("Harbour Lights", (page.pick as Pick.Title).card.title)
            key(play); assertEquals("harbour", films().single().getStringExtra("film"))
        } finally { shut.countDown() }
    }

    @Test fun `a series they chose is the one that plays, whichever answer comes first`() {
        val pages = a.javaClass.getDeclaredField("details").apply { isAccessible = true }.get(a) as Details
        // What the show is up to, or what's in the series, is still on its way when the other has come.
        for (late in listOf("/api/v2/catalog/series/harbour/seasons/1/", "/api/v2/catalog/items/")) {
            val shut = java.util.concurrent.CountDownLatch(1)
            try {
                hold = { if (it.path.startsWith(late)) shut.await() }
                pages.open(Card("silo:hs1", CardKind.TITLE, "Harbour Lights: Season 1", "Silo", silo = SiloFacts("hs1", "season", "harbour", season = 1)))
                until("the other one") { if ("items" in late) page.now!!.episodes?.size == 8 else page.now!!.told }; rest(2_000); Thread.sleep(100); rest()
                assertEquals("$late is late", 1, page.now!!.season!!.number)
                shut.countDown()
                until("both") { page.now!!.told && page.now!!.episodes?.size == 8 && page.now!!.play != null }; rest(2_000); Thread.sleep(100); rest()
                assertEquals("$late was late", "s1e1", page.now!!.play!!.target); assertEquals(1, page.now!!.season!!.number)
                key(back); rest()
            } finally { shut.countDown() }
        }
    }

    @Test fun `with nothing next, or a series they chose, it doesn't play something else instead`() {
        val shut = java.util.concurrent.CountDownLatch(1)
        val pages = a.javaClass.getDeclaredField("details").apply { isAccessible = true }.get(a) as Details
        try {
            hold = { if (it.path.startsWith("/api/v2/catalog/")) shut.await() }
            pages.open(Card("silo:bare", CardKind.TITLE, "Nothing Yet", "Silo", silo = SiloFacts("bare", "series", "bare"))); rest()
            key(ok); val i = films().single(); assertEquals("bare", i.getStringExtra("film")); c.pause().resume(); rest(); key(back); rest()
            pages.open(Card("silo:hs1", CardKind.TITLE, "Harbour Lights: Season 1", "Silo", silo = SiloFacts("hs1", "season", "harbour", season = 1))); rest()
            assertNull(page.now!!.play); key(ok); nothing("what's next in the show is in another series")
            assertEquals("Silo is still finding the episode. Try again in a moment.", find(dev.sysmoon.harbour.ui.Toast::class.java).let { v -> v.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(v) })
            shut.countDown()
            assertEquals("Silo hasn't said which episode is next, so choose one", Hub.silo.player.answer(i.getStringExtra("asked")!!)!!.getString("failed"))
            assertTrue(asked.none { "/watch/" in it.path })
            until("the series they chose") { page.now!!.play != null }; assertEquals("s1e1", page.now!!.play!!.target)
        } finally { shut.countDown() }
    }

    @Test fun `from the start, the trailer, and the remote's own play button`() {
        filmPage()
        key(right); assertEquals("start", on); key(ok); assertEquals("lantern", films().single().getStringExtra("film"))
        until("from the beginning") { asked.any { it.path.endsWith("/playback/start") && JSONObject(it.body).optDouble("start_position", -1.0) == 0.0 } }
        c.pause().resume(); rest()
        key(right); assertEquals("trailer", on); key(ok)
        assertEquals("the trailer that's here, not YouTube's", "x2", films().single().getStringExtra("film"))
        c.pause().resume(); rest()
        key(right, right); key(play); assertEquals("whatever the highlight is on up here, play means the film", "lantern", films().single().getStringExtra("film"))
        c.pause().resume(); rest()
        row(Kind.EXTRAS); key(right); assertEquals("behind the scenes", "Building the lighthouse", (page.pick as Pick.Look).extra.title)
        key(play); assertEquals("x1", films().single().getStringExtra("film"))
        c.pause().resume(); rest()
        key(back, back); rest(); assertFalse(page.open)
        key(play); assertEquals("from home it still plays at once", "lantern", films().single().getStringExtra("film")); assertFalse(page.open)
    }

    @Test fun `down the page and back to the top`() {
        filmPage()
        key(down); assertEquals(Kind.PEOPLE, page.now!!.focus); assertEquals("Ada Vale", (page.pick as Pick.Person).who.name)
        shot("details-people")
        repeat(20) { key(right) }; assertEquals("the crew come after the cast", "Jo Reed", (page.pick as Pick.Person).who.name)
        key(left); assertEquals("Kit Lowe", (page.pick as Pick.Person).who.name); assertEquals("once, whatever they did", "Director, Writer", (page.pick as Pick.Person).who.part)
        shot("details-crew")
        key(down); assertEquals(Kind.EXTRAS, page.now!!.focus); shot("details-extras")
        key(down); assertEquals(Kind.ALIKE, page.now!!.focus); shot("details-alike")
        key(down); assertEquals("which copy", Kind.DETAILS, page.now!!.focus); shot("details-details")
        key(down, down); assertEquals("nothing further", Kind.DETAILS, page.now!!.focus)
        key(up, up); assertEquals("up through the copies first", Kind.ALIKE, page.now!!.focus)
        key(up); assertEquals(Kind.EXTRAS, page.now!!.focus)
        key(up); assertEquals("each row keeps its place", "Kit Lowe", (page.pick as Pick.Person).who.name)
        key(down); key(back); assertNull("back goes to the top first", page.now!!.focus); assertEquals("play", on); assertTrue(page.open)
        key(up, left); assertEquals("nowhere to go from here", "play", on)
        key(back); rest(); assertFalse(page.open)
    }

    @Test fun `the copy that's chosen is the one that plays`() {
        filmPage()
        row(Kind.DETAILS); key(down)
        assertEquals("10", (page.pick as Pick.Take).file); key(ok); nothing("choosing isn't playing")
        assertEquals("10", page.now!!.file); shot("details-copy")
        key(back, ok); films().single()
        until("that very file") { asked.any { it.path.endsWith("/playback/start") && "\"10\"" in it.body || it.path.endsWith("/playback/start") && ":10" in it.body } }
    }

    @Test fun `with one copy, and Silo to play it, there's nothing to choose`() {
        copies = 1; more = false
        filmPage()
        row(Kind.EXTRAS); key(down); assertEquals("the details are in sight already", Kind.EXTRAS, page.now!!.focus)
        shot("details-shared")
    }

    @Test fun `marks show at once, and go back if Silo won't have it`() {
        filmPage()
        key(right, right, right); assertEquals("want", on)
        key(ok); assertTrue(page.now!!.about!!.listed); assertEquals("want", on); assertEquals("tick", page.now!!.buttons.single { it.id == "want" }.icon)
        until("told Silo") { asked.any { it.method == "PUT" && it.path == "/api/v2/watchlist/lantern" && it.headers["x-profile-id"] == "dad" } }
        // An answer that was on its way already doesn't know about it.
        listed = true; slow = 300; c.pause().resume(); key(ok); assertFalse(page.now!!.about!!.listed); rest(200); Thread.sleep(700); rest(1_000)
        assertFalse(page.now!!.about!!.listed); slow = 0; key(ok); assertTrue(page.now!!.about!!.listed)
        until("told Silo again") { asked.count { it.method == "PUT" && it.path == "/api/v2/watchlist/lantern" } == 2 }; Thread.sleep(200); rest()
        refuses = true; slow = 300
        key(right, ok); assertEquals("Watched", page.now!!.buttons.single { it.id == "seen" }.label)
        until("it wouldn't") { page.now!!.buttons.single { it.id == "seen" }.label == "Mark as watched" }
        assertTrue("the other is as it was", page.now!!.about!!.listed); slow = 0
    }

    @Test fun `what's seldom wanted is behind the dots`() {
        filmPage(); assertFalse("there's nothing to put there", "more" in names); key(back); rest()
        showPage()
        repeat(6) { key(right) }; assertEquals("more", on); key(ok)
        assertTrue(chooser.open); assertEquals("title", chooser.kind); shot("details-more")
        val all = ArrayList<String>(); repeat(6) { chooser.picked!!.id.let { if (it !in all) all += it }; key(down) }
        assertEquals("nothing that's on the page already", listOf("seen s2e7", "seen hs2", "seen harbour", "unseen harbour", "forget harbour", "drop"), all)
        assertEquals(listOf("Mark episode 7 as watched", "Mark series 2 as watched", "Mark the whole show as watched", "Mark the whole show as not watched", "Remove from Watched", "Remove from Carry on"), offered)
        key(back); assertFalse(chooser.open); assertTrue("back to the page", page.open); assertEquals("more", on)
    }

    @Test fun `what they've watched can be forgotten, once they're sure`() {
        showPage(); along("more"); key(ok); onto("forget harbour"); key(ok)
        assertEquals("forget", chooser.kind); assertEquals(listOf("Remove from Watched", "Leave it"), offered); assertEquals("it can't be undone", "no", chooser.picked!!.id); shot("details-forget")
        key(ok); assertFalse(chooser.open); rest(1_000); assertTrue(asked.none { "/history" in it.path })
        key(ok); onto("forget harbour"); key(ok, up, ok); assertFalse(chooser.open)
        until("told Silo") { asked.any { it.method == "POST" && it.path == "/api/v2/history/remove" && it.headers["x-profile-id"] == "dad" } }
        assertEquals("every episode of it", "harbour item", JSONObject(asked.single { "/history" in it.path }.body).getJSONArray("targets").let { t -> assertEquals(1, t.length()); t.getJSONObject(0).let { it.getString("content_id") + " " + it.getString("scope") } })
        until("as Silo has it") { page.now!!.seasons.isNotEmpty() && page.now!!.seasons.none { it.seen > 0 } }; rest(1_000); assertTrue(page.open)
        along("more"); key(ok); assertFalse("and there's nothing left to forget", "Remove from Watched" in offered)
    }

    @Test fun `a show starts at the episode they're on`() {
        onto(ONWARD, 1); key(ok); told()
        until("episodes") { page.now!!.episodes?.size == 8 }
        assertEquals("Resume episode 7", names.first()); assertEquals(listOf("From the start", "Shuffle", "Watchlist", "more"), names.drop(1))
        assertEquals("Harbour Lights", page.now!!.about!!.title)
        shot("details-show")
        key(down); assertEquals("s2e7", (page.pick as Pick.Watch).episode.id); shot("details-episodes")
        key(right); key(ok); assertEquals("whichever it's on", "s2e8", films().single().getStringExtra("film"))
        c.pause().resume(); rest()
        key(up); assertEquals(Pick.Seasons, page.pick); shot("details-season"); key(ok)
        assertEquals(Details.SEASONS, chooser.kind); assertEquals("2", chooser.picked!!.id); shot("details-seasons"); key(up, ok)
        assertFalse(chooser.open)
        until("the first series") { page.now!!.season!!.number == 1 && page.now!!.episodes?.firstOrNull()?.id == "s1e1" }
        assertEquals("the button doesn't change its mind, but says which series now", "Resume series 2, episode 7", names.first())
        key(down); assertTrue((page.pick as Pick.Watch).episode.id.startsWith("s1")); key(up, up); assertNull(page.now!!.focus)
        key(ok); assertEquals("s2e7", films().single().getStringExtra("film"))
        // They watched it to the end.
        c.pause().stop(); next = 8; Hub.askWho = false; Hub.errand = true; c.start().resume()
        until("on to the next") { names.first() == "Resume episode 8" }
    }

    @Test fun `a show from the library, and one from another title's page`() {
        onto(NEW, 1); key(ok); told()
        until("which episode") { names.first() == "Resume episode 7" }
        until("its series") { page.now!!.season?.number == 2 && page.now!!.episodes?.size == 8 }
        key(down); assertEquals("s2e7", (page.pick as Pick.Watch).episode.id)
        row(Kind.ALIKE); assertEquals("The Lantern", (page.pick as Pick.Title).card.title); key(ok); told()
        assertEquals("lantern", page.now!!.about!!.id); nothing("another page, not the film")
        until("its row") { page.now!!.alike.isNotEmpty() }
        row(Kind.ALIKE); key(ok); told(); assertEquals("snow", page.now!!.about!!.id); assertEquals("Play", names.first())
        key(back); rest(); assertEquals("back the way they came", "lantern", page.now!!.about!!.id); assertEquals("where they were", Kind.ALIKE, page.now!!.focus)
        key(back); assertNull(page.now!!.focus); key(back); rest(); assertEquals("harbour", page.now!!.about!!.id)
        key(back, back); rest(); assertFalse(page.open)
    }

    @Test fun `one series, or one episode, plays what it says it is`() {
        onto(NEW, 2); key(ok); told()
        until("its own episodes") { page.now!!.episodes?.size == 8 }; rest(2_000)
        assertEquals("not where the rest of the show has got to", "Play episode 4", names.first()); assertEquals(3, page.now!!.season!!.number)
        key(ok); assertEquals("s3e4", films().single().getStringExtra("film"))
        c.pause().resume(); rest(2_000); assertEquals("Play episode 4", names.first()); assertEquals(3, page.now!!.season!!.number)
        // The row can be on another series, so then it's said.
        key(down, up, ok, up, ok); until("the second series") { page.now!!.season!!.number == 2 && page.now!!.episodes?.size == 8 }; rest()
        key(up); assertEquals("Play series 3, episode 4", names.first()); shot("details-other-series")
        key(back); rest(1_000); assertFalse(page.open)

        key(right, ok); told(); until("episodes") { page.now!!.episodes?.size == 8 }; rest(2_000)
        assertEquals("Play episode 2", names.first()); assertEquals(3, page.now!!.season!!.number)
        c.pause().resume(); rest(2_000); assertEquals("only looking at it again changes nothing", "Play episode 2", names.first())
        c.pause(); watched = 2; c.resume(); until("the one after it") { names.first() == "Play episode 3" }; rest(1_000)
        assertEquals(3, page.now!!.season!!.number); key(ok); assertEquals("s3e3", films().single().getStringExtra("film"))
    }

    @Test fun `asked twice at once, an answer that comes late doesn't put back the one they've watched`() {
        onto(NEW, 3); key(ok); told(); until("episodes") { page.now!!.episodes?.size == 8 }; rest(2_000)
        assertEquals("Play episode 2", names.first())
        fun of(id: String) = asked.count { it.path.endsWith("/catalog/items/$id") }
        fun wait(ms: Int, ok: () -> Boolean) { var n = 0; while (!ok() && n < ms) { Thread.sleep(10); n += 10 } }
        val two = of("s3e2"); val three = of("s3e3")
        // The first time finds they've watched it, and asks for the next. The second had already asked about this one, and hears last.
        val order = java.util.concurrent.atomic.AtomicInteger()
        hold = { x ->
            if (x.path.endsWith("/catalog/items/s3e2") && order.incrementAndGet() == 2) { wait(1_500) { of("s3e3") > three }; Thread.sleep(500) }
            if (x.path.endsWith("/catalog/items/s3e3")) wait(1_500) { order.get() >= 2 }
        }
        c.pause(); watched = 2; c.resume(); until("asked about it") { of("s3e2") > two }
        c.pause().resume(); until("the one after it") { names.first() == "Play episode 3" }
        repeat(100) { looper.idleFor(Duration.ofMillis(50)); Thread.sleep(20) }
        assertEquals("Play episode 3", names.first()); assertTrue(page.now!!.episodes!!.first { it.number == 2 }.seen)
        key(ok); assertEquals("s3e3", films().single().getStringExtra("film"))
    }

    @Test fun `a show with nothing in it says so`() {
        onto(NEW, 4); key(ok); until("nothing there") { page.now!!.episodes?.isEmpty() == true && page.now!!.told }; rest()
        assertEquals("nothing to play", listOf("Watchlist"), names); assertTrue(page.now!!.note.isNotEmpty()); shot("details-bare")
    }

    @Test fun `a note about something new opens its page over the football`() {
        c.newIntent(Intent().putExtra(HomeActivity.MATCH, "")); rest()
        val football = find(dev.sysmoon.harbour.ui.FootballPage::class.java); assertTrue(football.open)
        c.newIntent(Intent().putExtra(HomeActivity.ABOUT, "lantern:The Lantern")); until("its page") { page.open }; told()
        assertFalse(football.open); assertEquals("play", on); key(right); assertEquals("the buttons are for the page", "start", on)
        key(back); rest(); assertFalse(page.open)
    }

    @Test fun `one that's on YouTube plays here, and coming back is still them`() {
        filmPage(); row(Kind.EXTRAS); key(right, right); assertEquals("abc-DEF_123", (page.pick as Pick.Look).extra.tube); shot("details-extras"); key(ok)
        val i = started().single(); assertEquals("no other app", TrailerActivity::class.java.name, i.component!!.className); assertNull(i.data)
        assertEquals(listOf("abc-DEF_123"), i.getStringArrayExtra("names")!!.toList()); assertEquals("Meet the keeper", i.getStringExtra("title")); assertEquals("The Lantern \u00b7 Featurette", i.getStringExtra("line"))
        c.pause().stop(); c.start().resume(); rest(); assertTrue(page.open); assertFalse(chooser.open); assertEquals("and nothing is left over the page", 1f, page.alpha)
        rest(2_000); key(ok); c.pause().stop(); c.start().resume(); c.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); rest()
        assertFalse("Home is the home screen, as it is from a film", page.open || chooser.open)
    }

    @Test fun `with no trailer of its own there may be several to try`() {
        tubes = true; filmPage(); assertTrue("Trailer" in names); key(right, right); assertEquals("trailer", on); key(ok)
        val i = started().single(); assertEquals(TrailerActivity::class.java.name, i.component!!.className)
        assertEquals("and nothing that isn't a trailer", listOf("first-1", "second_2"), i.getStringArrayExtra("names")!!.toList()); assertEquals("Official Trailer", i.getStringExtra("title"))
    }

    @Test fun `taking a show off Carry on goes by where it is now`() {
        showPage(); c.pause(); next = 8; c.resume(); until("on to the next") { names.first() == "Resume episode 8" }
        Hub.silo.javaClass.getDeclaredField("at").apply { isAccessible = true }.set(Hub.silo, 0L); Hub.silo.refresh()
        until("the row too") { onward().any { it.silo?.id == "s2e8" } }; rest(1_000)
        key(up); along("more"); key(ok); assertTrue(chooser.open); repeat(6) { key(down) }; assertEquals("drop", chooser.picked!!.id); key(ok)
        until("told Silo") { asked.any { "s2e8" in it.path + it.query + it.body && it.method != "GET" } }
        assertFalse(asked.any { "s2e7" in it.path + it.query + it.body && it.method != "GET" })
    }

    @Test fun `someone in it, and what else they've been in`() {
        filmPage(); key(down, ok)
        assertTrue(bill.open)
        until("what's here") { bill.film != null }
        assertEquals("not the one they came from", "Snowbound", bill.film!!.title); shot("details-person")
        key(up); assertFalse("back to the faces", bill.open); assertEquals("Ada Vale", (page.pick as Pick.Person).who.name)
        key(ok); until("again") { bill.film != null }; key(ok); told()
        assertEquals("its own page", "snow", page.now!!.about!!.id); assertFalse(bill.open); nothing("and it hasn't played")
        key(back); rest(); assertEquals("lantern", page.now!!.about!!.id); assertEquals(Kind.PEOPLE, page.now!!.focus)
        silent = true; key(right, ok); until("says so") { bill.film == null && bill.open }; rest(); shot("details-person-none")
        key(back); assertFalse(bill.open); assertTrue(page.open)
    }

    @Test fun `something that isn't here can be asked for from there`() {
        Fame.API = silo.url + "/3"; Wanted.PICTURES = silo.url + "/t/p"
        Hub.prefs.edit().putString("tmdb.key", "k").commit()
        filmPage(); key(down, ok)
        until("what they're known for") { bill.role?.title == "The Quiet Shore" }; shot("details-known")
        key(ok); val wish = find(WishPage::class.java); assertTrue(wish.open); rest(); shot("details-wish")
        key(back); rest(); assertFalse(wish.open); assertTrue("one thing at a time", bill.open && page.open)
        key(back, back, back); rest(); assertFalse(page.open)
    }

    /** Along the buttons, or down a list, to one of them. */
    private fun along(id: String) { repeat(40) { if (on == id) return; key(right) }; throw AssertionError("$id isn't one of the buttons") }
    private fun onto(id: String) { repeat(40) { if (chooser.picked!!.id == id) return; key(down) }; throw AssertionError("$id isn't on the list") }

    /** Signing in asks Silo what it can do, and an answer that came after this would undo it. */
    private fun able(vararg what: String) { until("Silo has said what it can do") { Hub.prefs.contains("silo.can.${Hub.silo.profile?.id}.at") }; newer = true; for (who in listOf("dad", "nell")) Hub.prefs.edit().putStringSet("silo.can.$who", what.toSet()).putLong("silo.can.$who.at", System.currentTimeMillis()).commit() }

    @Test fun `a favourite, and so many stars`() {
        able("ratings", "not-interested"); filmPage()
        assertEquals(listOf("Resume", "From the start", "Trailer", "Watchlist", "Mark as watched", "Favourite", "Rate it"), names); shot("details-quiet")
        along("love"); shot("details-favourite"); key(ok); assertTrue(page.now!!.about!!.loved!!); assertTrue(page.now!!.buttons.single { it.id == "love" }.on)
        until("told Silo") { asked.any { it.method == "PUT" && it.path == "/api/v2/favorites/lantern" && it.headers["x-profile-id"] == "dad" } }; loved = true; rest(1_000)
        key(right); assertEquals("rate", on); key(ok); assertEquals(6, page.now!!.stars); key(down, up); assertEquals("nowhere else to go until it's settled", "rate", on)
        key(right, right, right); assertEquals(9, page.now!!.stars); shot("details-stars"); key(ok); assertNull(page.now!!.stars); assertEquals(9, page.now!!.about!!.rated); assertEquals("4\u00bd stars", page.now!!.buttons.last { it.id == "rate" }.label)
        until("told Silo that") { asked.any { it.method == "PUT" && it.path == "/api/v2/ratings/lantern" && JSONObject(it.body).getInt("rating") == 9 } }; rated = 9; rest(1_000); shot("details-rated")
        key(ok, right); key(back); assertTrue(page.open); assertNull("thought better of it", page.now!!.stars); assertEquals(9, page.now!!.about!!.rated)
        refuses = true; key(ok, left, ok); assertEquals(8, page.now!!.about!!.rated); until("put back") { page.now!!.about!!.rated == 9 }; refuses = false
        key(ok); repeat(12) { key(left) }; assertEquals(0, page.now!!.stars); key(ok); until("taken off") { asked.any { it.method == "DELETE" && it.path == "/api/v2/ratings/lantern" } }; assertEquals("Rate it", page.now!!.buttons.last { it.id == "rate" }.label)
    }

    @Test fun `a phone sends a film here, while the home screen is up`() {
        Thread.sleep(300); rest(); assertTrue("this Silo has no phones", asked.none { "/remote/" in it.path })
        able("remote"); Hub.changed(); until("here it is") { asked.any { it.path.endsWith("/remote/sync") } }
        asked.first { it.path.endsWith("/remote/sync") }.let { assertEquals("dad", it.headers["x-profile-id"]); assertFalse("nothing is on", JSONObject(it.body).has("session_id")); assertEquals("android_tv", JSONObject(it.body).getString("platform")) }
        showPage(); fun order(id: String, action: String, attempt: String = "0b9f1c52-7f0e-4d53-9f5c-0a7a6b1f2c3d") { orders += """{"id":"$id","action":"$action","operation_action":"move","content_id":"lantern","file_id":"10","playback_attempt_id":"$attempt","position":1200.0,"paused":false,"expires_at_ms":1090000}""" }
        order("a", "offer"); until("yes") { "a ready" in told }; order("b", "start", attempt = "nonsense"); until("no") { "b failed" in told }; nothing("not that")
        order("c", "start"); var film: Intent? = null; until("it opens") { film = film ?: films().firstOrNull(); film != null }
        assertEquals("lantern" to "The Lantern", film!!.getStringExtra("film") to film!!.getStringExtra("title")); assertFalse("the player says how that goes", told.any { it.startsWith("c ") })
        until("just that") { asked.any { it.path.endsWith("/playback/start") } }; JSONObject(asked.last { it.path.endsWith("/playback/start") }.body).let { assertEquals("10", it.getString("file_id")); assertEquals(1200.0, it.getDouble("start_position"), 0.0); assertEquals("0b9f1c52-7f0e-4d53-9f5c-0a7a6b1f2c3d", it.getString("playback_attempt_id")) }
        orders.clear(); c.pause().stop(); Thread.sleep(400); val n = asked.count { it.path.endsWith("/remote/sync") }; rest(3_000); Thread.sleep(400); assertEquals("only while it's on the screen", n, asked.count { it.path.endsWith("/remote/sync") }); c.start().resume()
    }

    @Test fun `a child has favourites, and no ratings`() {
        able("ratings", "not-interested"); nell(); onto(ONWARD); key(ok); told(); assertTrue("Favourite" in names); assertFalse("Rate it" in names); shot("child-favourite")
    }

    @Test fun `not interested, from holding OK`() {
        able("not-interested"); onto(NEW); key(ok, holdMs = 700); assertEquals(listOf("Play", "Mark as watched", "Add to your watchlist", "Add to your favourites", "Not interested"), offered); shot("hold-not-interested")
        onto("spurn"); key(ok); until("told Silo") { asked.any { it.method == "PUT" && it.path == "/api/v2/not-interested/snow" } }
    }

    @Test fun `the rest of a box set is on its page`() {
        able(); filmPage(); until("what goes with it") { page.now!!.box.isNotEmpty() }
        assertEquals("not itself", listOf("The Lantern Returns", "The Last Lantern"), page.now!!.box.map { it.title }); row(Kind.BOX); shot("details-box"); key(right, ok); rest(); assertEquals("lantern3", page.now!!.card.silo!!.id)
    }

    @Test fun `episodes still to come are there to be seen, but not to be played`() {
        able("unavailable-episodes"); showPage(); until("what's to come") { page.now!!.coming.size == 3 }
        row(Kind.EPISODES); assertEquals("where they are is as it was", "s2e7", (page.pick as Pick.Watch).episode.id); key(right, right); assertEquals("u9", (page.pick as Pick.Watch).episode.id); shot("details-coming")
        key(ok); nothing("it isn't here"); assertTrue(page.open); key(ok, holdMs = 700); assertFalse(chooser.open); key(play); nothing("nor from the remote")
        key(right, right, right); assertEquals("the last of them, which is only called by its number", "u11" to "Episode 11", (page.pick as Pick.Watch).episode.let { it.id to it.name })
        key(up, ok, up, ok); until("the first series") { page.now!!.season!!.number == 1 && page.now!!.episodes?.size == 8 }; rest(1_000); assertEquals("they were the second's", 0, page.now!!.coming.size)
    }

    @Test fun `series go by their names`() {
        // The episodes come first, before anybody knows what their series is called.
        newer = true; counting = 700; showPage(); until("its name") { page.now!!.season!!.name == "The Long Winter" }; row(Kind.EPISODES); shot("details-named")
        key(ok, holdMs = 700); assertEquals(listOf("Resume", "From the start", "Mark as watched", "Mark The Long Winter as watched", "Shuffle The Long Winter"), offered); key(back)
        key(up, ok); assertEquals(listOf("Series 1", "The Long Winter", "Thaw"), offered); shot("details-seasons-named"); key(down, ok); until("the third") { page.now!!.season!!.number == 3 && page.now!!.episodes?.size == 8 }; rest()
        key(up, up); assertEquals("Resume The Long Winter, episode 7", names.first()); shot("details-named-other")
        key(ok); films().single().getStringExtra("line")!!.let { assertTrue(it, it.startsWith("The Long Winter, episode 7")) }
        c.pause().resume(); rest(); key(back, back); rest(1_000)
        until("and on Carry on, once it's known") { Hub.silo.freshen(); onward().any { it.meta.startsWith("The Long Winter, episode 7") } }
    }

    @Test fun `when Silo doesn't answer, it can still be played`() {
        silent = true
        onto(ONWARD); key(ok); until("given up") { page.now!!.told }; rest()
        assertEquals(listOf("Resume", "From the start"), names); shot("details-silent")
        key(down); assertNull("nothing down there", page.now!!.focus)
        key(ok); assertEquals("lantern", films().single().getStringExtra("film"))
        c.pause().resume(); rest(); key(back); rest()
        key(right, ok); until("given up on the show") { page.now!!.told && page.now!!.note.isNotEmpty() || page.now!!.told && page.now!!.episodes != null }; rest(); shot("details-show-silent")
        assertEquals("Resume episode 7", names.first()); key(ok); assertEquals("s2e7", films().single().getStringExtra("film"))
    }

    @Test fun `holding OK on a film or a show has what's wanted most`() {
        onto(ONWARD); shot("hold-home"); key(ok, holdMs = 700); assertFalse(page.open); assertEquals("title", chooser.kind)
        assertEquals("a film", listOf("Resume", "From the start", "Mark as watched", "Add to your watchlist", "Add to your favourites"), offered); shot("hold-film")
        key(down, ok); films().single().let { assertEquals("lantern", it.getStringExtra("film")) }; until("from the start") { asked.any { it.path.endsWith("/playback/start") } }
        assertEquals(0.0, JSONObject(asked.last { it.path.endsWith("/playback/start") }.body).getDouble("start_position"), 0.0)
        c.pause().resume(); rest(); key(right); key(ok, holdMs = 700)
        assertEquals("an episode, which stands for its show", listOf("Resume", "From the start", "Shuffle", "Mark episode 7 as watched", "Remove from Carry on"), offered); shot("hold-show")
        key(down, down, down, ok); until("told Silo") { asked.any { it.method == "POST" && it.path == "/api/v2/watched/s2e7" } }
        // From the library it's the show itself.
        onto(NEW, 1); key(ok, holdMs = 700); assertEquals(listOf("Play the next episode", "Shuffle", "Mark as watched", "Add to your watchlist", "Add to your favourites"), offered)
        // All of it, which it asks about first.
        key(down, down, ok); assertEquals(listOf("Leave it as it is", "Mark every episode as watched"), offered); key(ok); assertFalse(chooser.open); rest(500); assertTrue(asked.none { it.path == "/api/v2/watched/harbour" })
        key(ok, holdMs = 700); key(down, down, ok, down, ok); assertFalse(chooser.open); until("told Silo that") { asked.any { it.method == "POST" && it.path == "/api/v2/watched/harbour" } }; rest(1_000)
        // And one series of it is only that.
        key(right); key(ok, holdMs = 700); key(down); assertEquals("mix", chooser.picked!!.id); key(ok)
        until("only that series") { asked.any { it.path == "/api/v2/shuffles" && JSONObject(it.body).getJSONObject("scope").let { s -> s.getString("kind") == "season" && s.getString("id") == "hs3" } } }
    }

    @Test fun `shuffle plays any of them, from the start`() {
        showPage(); key(right, right); assertEquals("mix", on); shot("details-shuffle"); key(ok)
        films().single().let { assertEquals("harbour", it.getStringExtra("film")); assertEquals("dad", it.getStringExtra("person")); assertEquals("Harbour Lights", it.getStringExtra("title")); assertEquals("not which it might have been", "", it.getStringExtra("line")) }
        until("Silo has picked") { asked.any { it.path == "/api/v2/watch/s3e5" } && asked.any { it.path.endsWith("/playback/start") } }
        JSONObject(asked.single { it.path == "/api/v2/shuffles" }.body).getJSONObject("scope").let { assertEquals("series", it.getString("kind")); assertEquals("harbour", it.getString("id")) }
        assertEquals("however far they'd got", 0.0, JSONObject(asked.last { it.path.endsWith("/playback/start") }.body).getDouble("start_position"), 0.0)
        assertTrue("it goes on", asked.none { it.method == "DELETE" && "/shuffles" in it.path })
    }

    @Test fun `any episode, a whole series and the whole show can be marked`() {
        showPage(); key(down, left, left); assertEquals("s2e5", (page.pick as Pick.Watch).episode.id); shot("details-hold-prompt")
        key(ok, holdMs = 700); nothing("it's only held"); assertEquals(Details.PART, chooser.kind)
        assertEquals(listOf("Play", "Mark as not watched", "Mark series 2 as watched", "Shuffle series 2"), offered); assertEquals("unseen s2e5", chooser.picked!!.id); shot("details-hold-episode")
        slow = 300; key(ok); assertFalse(chooser.open); assertFalse("at once", page.now!!.episodes!![4].seen); assertEquals(5, page.now!!.season!!.seen); assertEquals("nor has it moved", "s2e5", (page.pick as Pick.Watch).episode.id)
        until("told Silo") { asked.any { it.method == "DELETE" && it.path == "/api/v2/watched/s2e5" && it.headers["x-profile-id"] == "dad" } }; rest(1_000)

        // One they're part way through can be started again from here too.
        key(right, right); key(ok, holdMs = 700); assertEquals(listOf("Resume", "From the start", "Mark as watched", "Mark series 2 as watched", "Shuffle series 2"), offered)
        // The whole series, and Silo won't have it.
        refuses = true; key(down); assertEquals("seen hs2", chooser.picked!!.id); key(ok); assertTrue(page.now!!.episodes!!.all { it.seen }); assertTrue(page.now!!.season!!.done)
        until("put back") { page.now!!.episodes!!.any { !it.seen } }; assertFalse(page.now!!.season!!.done); refuses = false; slow = 0
        until("as Silo has it") { page.now!!.season!!.seen == 6 }; rest(1_000)

        // From the list of them, any of them.
        key(up); assertEquals(Pick.Seasons, page.pick); key(ok); assertEquals(Details.SEASONS, chooser.kind)
        assertEquals(listOf("Series 1", "Series 2", "Series 3"), offered); assertEquals("6 of 8 watched", chooser.picked!!.note); shot("details-seasons-far")
        key(up); assertEquals("Watched", chooser.picked!!.note); key(ok, holdMs = 700); assertEquals(Details.PART, chooser.kind); assertEquals(listOf("Shuffle series 1", "Mark as not watched"), offered); key(back)
        assertTrue(page.open); assertFalse(chooser.open)
        key(ok, holdMs = 700); assertEquals("held where it stands, it's the one that's there", listOf("Shuffle series 2", "Mark as watched", "Mark as not watched"), offered); shot("details-hold-series")
        ticks = true; key(down, ok); until("told Silo") { asked.count { it.method == "POST" && it.path == "/api/v2/watched/hs2" } == 2 }; until("and it agrees") { page.now!!.season!!.done }; rest(1_000)

        // And all of it, from the dots.
        key(up); along("more"); key(ok); assertTrue("$offered", "Mark series 2 as not watched" in offered)
        // That would lose which episodes they've seen, so a slip of the thumb isn't enough.
        fun told(how: String) = asked.count { it.method == how && it.path == "/api/v2/watched/harbour" }
        onto("seen harbour"); shot("details-dots"); key(ok); assertTrue(chooser.open); assertEquals(listOf("Leave it as it is", "Mark every episode as watched"), offered); shot("details-sure")
        key(ok); assertFalse(chooser.open); assertTrue(page.open); rest(500); assertFalse(page.now!!.about!!.seen); assertFalse(page.now!!.seasons.all { it.done }); assertEquals(0, told("POST"))
        key(ok); onto("seen harbour"); key(ok, down, ok); assertFalse(chooser.open); assertTrue(page.now!!.about!!.seen); assertTrue(page.now!!.seasons.all { it.done })
        until("told Silo that") { told("POST") == 1 }; rest(1_000)
        // Nor to have seen none of it.
        key(ok); onto("unseen harbour"); key(ok); assertEquals(listOf("Leave it as it is", "Mark every episode as not watched"), offered); key(back); assertFalse(chooser.open); rest(500); assertEquals(0, told("DELETE"))
        key(ok); onto("unseen harbour"); key(ok, down, ok); assertTrue(page.now!!.seasons.all { it.seen == 0 }); until("told Silo that too") { told("DELETE") == 1 }
    }

    private fun nell() { Hub.silo.choose("nell"); until("theirs") { Hub.silo.young && onward().isNotEmpty() }; rest(); started() }
    private val offered get() = Chooser::class.java.getDeclaredField("choices").apply { isAccessible = true }.get(chooser).let { l -> (l as List<*>).map { (it as dev.sysmoon.harbour.ui.Choice).label } }

    @Test fun `a child looks at a film first too, and nothing on its page leads out of here`() {
        nell()
        onto(ONWARD); key(ok); assertTrue(page.open); nothing("OK is only to look")
        told(); until("and what's like it") { page.now!!.alike.isNotEmpty() }
        assertEquals(listOf("Resume", "From the start", "Trailer", "Watchlist"), names)
        shot("child-film")
        key(right, right); assertEquals("trailer", on); key(ok); films().single().let { assertEquals("Silo's own, as YouTube is another app", "x2", it.getStringExtra("film")); assertEquals("nell", it.getStringExtra("person")) }
        c.pause().resume(); rest()
        assertTrue("nor is there one further down", page.now!!.about!!.extras.all { it.tube.isEmpty() })
        // The file and its sizes are for whoever looks after the TV.
        repeat(14) { key(down) }; assertTrue(Kind.DETAILS !in seen()); shot("child-film-down")
        key(back, back); rest(); assertFalse(page.open)
        onto(ONWARD); key(ok, holdMs = 700); assertTrue("holding OK on a film is the same page", page.open); assertFalse(chooser.open); told()
        key(ok); films().single().let { assertEquals("lantern", it.getStringExtra("film")); assertEquals("nell", it.getStringExtra("person")) }
    }

    @Test fun `a child picks an episode`() {
        nell(); showPage(); shot("child-show")
        assertTrue("$names", names.none { "watched" in it })
        repeat(6) { if (on != "more") key(right) }; key(ok); assertTrue(chooser.open)
        assertEquals("only what's done here", listOf("Remove from Carry on"), offered); shot("child-show-more"); key(back)
        row(Kind.EPISODES); key(ok, holdMs = 700); assertEquals("no marking", listOf("Resume", "From the start", "Shuffle series 2"), offered); assertEquals("Resume", chooser.picked!!.label); shot("child-hold"); key(back)
        key(right); key(ok); val i = films().single()
        assertEquals("nell", i.getStringExtra("person")); assertTrue(i.getStringExtra("film")!!.startsWith("s2e")); assertNotEquals("s2e$next", i.getStringExtra("film"))
        c.pause().resume(); rest()
        // One with nothing in it yet says so here, and doesn't go and look in Silo.
        key(back, back); rest(); onto(NEW); val bare = beyond()[0].cards.indexOfFirst { it.title == "Nothing Yet" }; repeat(bare) { key(right) }
        key(ok); until("its page") { page.open && page.now!!.card.title == "Nothing Yet" && page.now!!.told }; rest()
        key(ok); assertTrue(page.open); assertTrue("$names", started().isEmpty())
    }

    /** Which bands there are, going by where the highlight can be. */
    private fun seen(): Set<Kind?> { val all = HashSet<Kind?>(); repeat(12) { all += page.now!!.focus; key(up) }; return all }

    @Test fun `the Menu and Search buttons work from here too`() {
        filmPage(); key(right, right); val was = on
        key(KeyEvent.KEYCODE_MENU); assertTrue("the settings come up over it", chooser.open); assertEquals("settings", chooser.kind); shot("details-settings")
        key(back); assertFalse(chooser.open); assertTrue("and it's still here after", page.open); assertEquals(was, on)
        key(down, ok); assertTrue(bill.open); key(KeyEvent.KEYCODE_MENU, back); assertTrue("so is what they'd got to", bill.open)
        key(KeyEvent.KEYCODE_SEARCH); rest(1_000); val browse = find(dev.sysmoon.harbour.ui.Browse::class.java)
        assertFalse(page.open); assertFalse(bill.open); assertTrue(browse.open); assertTrue("ready to type", browse.typing); assertEquals(dev.sysmoon.harbour.ui.Browse.Kind.SEARCH, browse.kind); shot("details-search")
        key(back); assertFalse(browse.open); assertFalse(page.open)
        // A page they found by searching: it's a new search, and not that one's results.
        key(KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_A); until("some results") { browse.cards.isNotEmpty() }
        repeat(8) { if (browse.typing) key(right) }; key(ok); assertTrue(page.open); key(KeyEvent.KEYCODE_SEARCH); rest(500); assertFalse(page.open); assertTrue(browse.open); assertEquals("", browse.text)
        nothing("none of that played anything")
    }

    @Test fun `Home, someone else and an odd press all leave it tidy`() {
        filmPage(); key(KeyEvent.KEYCODE_A); assertTrue(page.open); assertFalse(chooser.open)
        key(down, ok); assertTrue(bill.open)
        c.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); rest()
        assertFalse(page.open); assertFalse(bill.open); rest(2_000)
        filmPage(); assertNull("a new page, from the top", page.now!!.focus); assertFalse(page.aside)
        // Gone before the answers come.
        slow = 500; key(back); rest(); onto(ONWARD, 1); key(ok); key(back); rest(3_000); assertFalse(page.open); slow = 0
        nothing("none of that played anything")
    }

    /** The rows on Films & shows. */
    private companion object { const val ONWARD = 0; const val NEW = 1 }
}
