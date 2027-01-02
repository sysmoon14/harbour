package dev.sysmoon.harbour

import android.graphics.Bitmap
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
import dev.sysmoon.harbour.core.Aisle
import dev.sysmoon.harbour.core.Aisle.Part
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.HomeNav
import dev.sysmoon.harbour.core.Library
import dev.sysmoon.harbour.core.Order
import dev.sysmoon.harbour.core.Sieve
import dev.sysmoon.harbour.core.Wing
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.ui.Browse
import dev.sysmoon.harbour.ui.DetailsPage
import dev.sysmoon.harbour.ui.LibraryPage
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Going through everything in Silo, on the real home screen, against a Silo that is as strict as its own rules say. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class LibraryScreensTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<Asked>()
    private val wrong = CopyOnWriteArrayList<String>()
    private lateinit var web: StandIn
    @Volatile private var gone = false
    /** A newer Silo, and one with two libraries of films. */
    @Volatile private var able = false
    @Volatile private var two = false
    private fun newer() { able = true; for (k in listOf("ana", "kit")) Hub.prefs.edit().remove("silo.can.$k.at").commit(); Hub.silo.freshen(); until("what it can do") { Hub.silo.can("shuffle library") } }

    private val genres = listOf("Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "Horror", "Mystery", "Romance", "Science Fiction", "Thriller")
    private val names = listOf("Paddington", "Quiet Hours", "River Road", "The Lighthouse Keeper", "Small Hours", "Harbour Lights", "North", "Winter Garden", "A Long Way Down", "Open Water", "The Third Bell", "Marlow", "Evening Class", "Kite", "Under Glass", "Bright Side", "Zero Hour", "Foxglove", "The Understudy", "Lantern Street", "Iron Coast", "Jubilee", "Yellow Room", "Copper Beech", "Tall Ships")
    private fun work(kind: String, i: Int): JSONObject = names[i % names.size].let { n -> n + if (i < names.size) "" else " ${i / names.size + 1}" }.let { t ->
        JSONObject().put("content_id", "$kind:$i").put("type", kind).put("title", t).put("sort", t.removePrefix("The ").removePrefix("A ")).put("year", 1961 + i * 17 % 65).put("runtime", 82 + i * 13 % 80).put("rating", i * 7 % 83).put("content_rating", listOf("U", "PG", "12", "15", "18")[i % 5])
            .put("genres", JSONArray(listOf(genres[i % 14], genres[(i * 5 + 3) % 14]).distinct())).put("poster_url", "/poster/$i.png?w=1").put("backdrop_url", "/wide/${i % 6}.png").put("status", "matched").put("play_content_id", if (kind == "series") "ep:$i" else "")
            .put("user_state", JSONObject().put("played", i % 6 == 1)).put("overlay_summary", JSONObject().put("resolution", if (i % 4 == 0) "2160p" else "1080p"))
    }
    private val films = List(62) { work("movie", it) }
    private val shows = List(17) { work("series", it) }
    /** Everybody there is, and which films they're in: Ada is in one that's named after her as well as others that aren't. */
    /** How long Silo takes to say who goes by a name. */
    @Volatile private var late = 0L
    private val cast = listOf(Triple("7", "Ada Vale", films.filterIndexed { i, _ -> i % 9 == 4 }), Triple("8", "Adam Stone", films.drop(11).take(2)), Triple("9", "Norah North", films.drop(40).take(3)))
    private var watched = films.take(20)
    private val boxes = mapOf("c1" to films.take(8), "c2" to films.drop(20).take(3), "u1" to films.drop(5).take(14))

    private fun paint(n: Int, w: Int, h: Int): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val hue = n * 47f % 360
        Canvas(b).apply {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.HSVToColor(floatArrayOf(hue, .55f, .6f)), Color.HSVToColor(floatArrayOf((hue + 50) % 360, .7f, .22f)), Shader.TileMode.CLAMP) })
            drawCircle(w * .5f, h * .36f, w * .27f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((hue + 180) % 360, .35f, .92f)) })
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun JSONArray.words() = List(length()) { getString(it) }
    private fun JSONArray.each() = List(length()) { getJSONObject(it) }
    private fun so(f: JSONObject, r: JSONObject): Boolean = when (r.getString("field") + " " + r.getString("op")) {
        "genre contains" -> r.getString("value") in f.getJSONArray("genres").words()
        "year between" -> f.getInt("year") in r.getJSONArray("value").let { it.getInt(0)..it.getInt(1) }
        "year gte" -> f.getInt("year") >= r.getInt("value")
        "content_rating is" -> f.getString("content_rating") == r.getString("value")
        "watched is" -> f.getJSONObject("user_state").getBoolean("played") == r.getBoolean("value")
        "resolution is" -> f.getJSONObject("overlay_summary").getString("resolution") == r.getString("value")
        else -> error("no such rule: $r")
    }
    private fun some(o: JSONObject): List<JSONObject> {
        val all = when (o.optString("source", "query")) {
            "library_collection", "user_collection" -> boxes.getValue(o.getString("collection_id"))
            "favorites" -> films.drop(10).take(7); "watchlist" -> films.drop(30).take(3) + shows.take(1); "history" -> watched
            "person" -> { check(o.getString("type") == "video") { "not only what can be watched" }; cast.first { it.first == o.getString("person_id") }.third }
            "section" -> { check(o.getString("scope") == "home" && !o.has("groups") && !o.has("sort") && !o.has("type")) { "a row takes nothing but which it is" }; films }
            else -> if (o.getString("type") == "movie") films else shows
        }
        val left = all.filter { f -> o.optJSONArray("groups")?.each().orEmpty().all { g -> g.getJSONArray("rules").each().let { rs -> if (g.getString("match") == "all") rs.all { so(f, it) } else rs.any { so(f, it) } } } }
        val by = when (o.optString("sort")) { "" -> null; "title" -> compareBy<JSONObject> { it.getString("sort") }; "added_at" -> compareBy { it.getString("content_id").substringAfter(':').toInt() }; "release_date", "year" -> compareBy { it.getInt("year") }; "rating_imdb" -> compareBy { it.getInt("rating") }; "runtime" -> compareBy { it.getInt("runtime") }; else -> error("no such order: ${o.getString("sort")}") }
        return if (by == null) left else left.sortedWith(if (o.getString("order") == "desc") by.reversed() else by)
    }
    /** Whatever Silo would refuse is refused, and noted. */
    private fun strict(a: Asked, fields: Set<String>, params: Set<String>, answer: (JSONObject) -> JSONObject): Answer = runCatching {
        val o = JSONObject(a.body)
        check(o.keys().asSequence().all { it in fields }) { "no such field in ${o.names()}" }
        check(a.query.split('&').filter { it.isNotEmpty() }.all { it.substringBefore('=') in params }) { "no such parameter in ${a.query}" }
        check(!o.has("limit") || o.getInt("limit") in 1..100) { "limit ${o.getInt("limit")}" }
        Answer(200, answer(o).toString())
    }.getOrElse { wrong += "${a.path}: ${it.message}"; Answer(422, "{}") }

    /** Silo's own rows, and whether each has been left out. */
    @Volatile private var laid = listOf("cw" to false, "new" to false, "crime" to false)
    @Volatile private var deaf = false

    private fun silo(a: Asked): Answer {
        val path = a.path.removePrefix("/api/v2")
        val q = a.query.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val group = { id: String, title: String -> JSONObject().put("id", id).put("title", title).put("item_count", boxes.getValue(id).size).put("poster_url", "/poster/${boxes.getValue(id)[0].getString("content_id").substringAfter(':')}.png") }
        return when {
            gone -> Answer(503)
            path.startsWith("/poster/") -> Answer(200, file = paint(path.filter(Char::isDigit).toInt(), 240, 360))
            path.startsWith("/wide/") -> Answer(200, file = paint(path.filter(Char::isDigit).toInt(), 640, 360))
            path == "/profiles" -> Answer(200, """{"items":[{"id":"ana","name":"Ana","has_pin":false},{"id":"kit","name":"Kit","has_pin":false,"is_child":true}]}""")
            path == "/profile/sections/settings" -> if (deaf) Answer(503) else Answer(200, JSONObject().put("items", JSONArray(laid.map { (id, hidden) -> JSONObject().put("id", id).put("hidden", hidden).put("is_custom", false).put("section_type", if (id == "cw") "continue_watching" else "recently_added").put("title", mapOf("cw" to "Continue Watching", "new" to "New films", "crime" to "Crime")[id]) })).toString())
            path == "/profile/sections" && a.method == "GET" -> Answer(200, """{"items":[{"id":"o1","section_id":"crime","position":null,"hidden":false,"title":"Crime","featured":null,"item_limit":12}]}""")
            path == "/profile/sections" && a.method == "PUT" -> if (deaf) Answer(503) else strict(a, setOf("overrides", "listed_ids"), setOf("scope")) { o ->
                val said = o.getJSONArray("overrides").each().associateBy { it.getString("section_id") }
                laid = laid.map { (id, _) -> id to (said[id]?.getBoolean("hidden") ?: false) }.let { l -> if (said.values.any { it.has("position") }) l.sortedBy { said.getValue(it.first).getInt("position") } else l }
                JSONObject()
            }
            path == "/home/sections" -> Answer(200, JSONObject().put("sections", JSONArray(listOf(
                JSONObject().put("id", "cw").put("section_type", "continue_watching").put("title", "Continue Watching").put("total_count", 1).put("items", JSONArray(listOf(JSONObject(films[3].toString()).put("position_seconds", 600).put("duration_seconds", 5400)))),
                JSONObject().put("id", "new").put("section_type", "recently_added").put("title", "New films").put("total_count", 62).put("items", JSONArray(films.takeLast(9).reversed())),
                JSONObject().put("id", "crime").put("section_type", "custom_filter").put("title", "Crime").put("total_count", 3).put("items", JSONArray(films.filter { "Crime" in it.getJSONArray("genres").words() }.take(3)))).filter { o -> laid.any { it.first == o.getString("id") && !it.second } }.sortedBy { o -> laid.indexOfFirst { it.first == o.getString("id") } })).toString())
            path == "/user/libraries" -> Answer(200, """{"items":[{"id":"1","name":"Films","type":"movies"},{"id":"2","name":"Books","type":"ebooks"}${if (two) """,{"id":"3","name":"Documentaries","type":"movies"}""" else ""}]}""")
            path == "/ratings" -> Answer(200, if ("cursor" in q) """{"items":[{"item_id":"movie:9","rating":3,"rated_at":"x"}],"page":{"has_more":false}}""" else """{"items":[{"item_id":"movie:4","rating":9,"rated_at":"x"},{"item_id":"gone","rating":2,"rated_at":"x"},{"item_id":"series:2","rating":10,"rated_at":"x"}],"page":{"has_more":true,"next_cursor":"n"}}""")
            path == "/catalog/items/batch" -> Answer(200, JSONObject().put("items", JSONArray(JSONObject(a.body).getJSONArray("ids").words().mapNotNull { id -> (films + shows).firstOrNull { it.getString("content_id") == id } })).put("missing_ids", JSONArray()).toString())
            path == "/capabilities/ratings" && able || path == "/capabilities/not-interested" && able -> Answer(200, """{"allowed":true,"state":"available","revision":"1"}""")
            // It says nothing of who may, as it's the same for everybody.
            path == "/catalog/search/capabilities" && able -> Answer(200, """{"state":"available","revision":"1","people_media_scope":true}""")
            path == "/catalog/people" -> Answer(200, JSONObject().also { Thread.sleep(late) }.put("items", JSONArray(cast.filter { (_, name) -> q.getValue("q").lowercase().split(' ').all { w -> name.lowercase().split(' ').any { it.startsWith(w) } } }.map { (id, name) -> JSONObject().put("id", id).put("name", name).also { if (id != "8") it.put("photo_url", "/poster/${id}7.png?sig=${asked.size}") } })).toString())
                .also { if (q.keys != setOf("q", "media_scope", "limit") || q["media_scope"] != "video") wrong += "people: ${a.query}" }
            path == "/history/remove" && a.method == "POST" -> strict(a, setOf("targets"), emptySet()) { o -> o.getJSONArray("targets").each().forEach { t -> check(t.getString("scope") in setOf("item", "show")) { "no such scope" }; watched = watched.filter { it.getString("content_id") != t.getString("content_id") } }; JSONObject() }.let { if (it.code == 200) Answer(204, "") else it }
            path == "/shuffles/capabilities" && able -> Answer(200, """{"allowed":true,"state":"available","revision":"1","scope_kinds":["library","series","season","library_collection","user_collection"]}""")
            path == "/shuffles" -> Answer(201, """{"id":"mix-1","current":{"content_id":"movie:3","type":"movie","title":"A"},"next":{"content_id":"movie:4","type":"movie","title":"B"}}""")
            path.startsWith("/favorites/") -> Answer(204, "")
            path == "/collections" -> Answer(200, """{"groups":[],"items":[{"id":"u1","name":"Rainy days","item_count":14,"poster_url":"/poster/5.png"}]}""")
            path == "/library/1/collections" -> Answer(200, JSONObject().put("library_id", "1").put("collections", JSONArray(listOf(group("c1", "Heists").put("backdrop_url", "/wide/2.png"), group("c2", "Short ones")))).put("groups", JSONArray(listOf(JSONObject().put("id", "g").put("name", "Seasonal").put("kind", "admin").put("collections", JSONArray(listOf(group("c1", "Heists")))))))
                .put("ungrouped", JSONObject().put("collections", JSONArray(listOf(group("c2", "Short ones"))))).toString())
            path == "/catalog/filters" -> Answer(200, JSONObject().put("genres", JSONArray(genres.shuffled())).put("content_ratings", JSONArray(listOf("18", "U", "PG", "15", "12"))).toString()).also { if (q.keys.any { it !in setOf("source", "type", "collection_id", "library_id", "person_id", "skip_technical") }) wrong += "filters: ${a.query}" }
            path == "/catalog/query" -> strict(a, setOf("source", "type", "scope", "section_id", "library_id", "collection_id", "person_id", "match", "groups", "sort", "order", "limit", "seek", "skip_total"), setOf("poster_width", "backdrop_width", "logo_width")) { o ->
                val all = some(o)
                JSONObject().put("items", JSONArray(all.drop(o.optInt("seek")).take(o.getInt("limit")))).put("total", if (o.optBoolean("skip_total")) 0 else all.size).put("total_exact", !o.optBoolean("skip_total"))
            }
            path == "/catalog/letters" -> strict(a, setOf("type", "library_id", "match", "groups", "order"), emptySet()) { o ->
                val all = some(JSONObject(o.toString()).put("sort", "title")).map { it.getString("sort").take(1) }
                JSONObject().put("total", all.size).put("letters", JSONArray(all.distinct().map { l -> JSONObject().put("letter", l).put("count", all.count { it == l }).put("position", all.indexOf(l)) }))
            }
            // Whatever is called that, and then whatever they're in.
            // Seventy of them, thirty at a time.
            path == "/catalog" && q["q"] == "many" -> (q["cursor"]?.removePrefix("from/")?.toInt() ?: 0).let { from ->
                Answer(200, JSONObject().put("items", JSONArray((from until minOf(70, from + 30)).map { JSONObject(films[0].toString()).put("content_id", "movie:many$it").put("title", "Many $it") }))
                    .put("page", JSONObject().put("has_more", from + 30 < 70).put("next_cursor", if (from + 30 < 70) "from/${from + 30}" else JSONObject.NULL)).toString())
            }
            path == "/catalog" && "q" in q -> q.getValue("q").lowercase().let { t -> Answer(200, JSONObject().put("items", JSONArray((films.filter { t in it.getString("title").lowercase() }.take(4) + cast.filter { it.second.lowercase().startsWith(t) }.flatMap { it.third }).distinct())).toString()) }
            // Ten at a time.
            path == "/catalog" -> boxes.getValue(q.getValue("collection_id")).let { all ->
                val from = q["cursor"]?.toInt() ?: 0
                Answer(200, JSONObject().put("items", JSONArray(all.drop(from).take(10))).put("page", JSONObject().put("has_more", from + 10 < all.size).put("next_cursor", "${from + 10}")).toString())
            }
            path.startsWith("/catalog/items/") -> Answer(200, films.first { it.getString("content_id") == URLDecoder.decode(path.substringAfterLast('/'), "UTF-8") }.toString())
            else -> Answer(404)
        }
    }

    @Before fun open() {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(Hub.app.cacheDir, "warm.png").apply { writeBytes(paint(1, 2, 2)) })).recycle()
        Later.start(looper)
        web = StandIn { a -> asked += a; silo(a) }
        bare()
        Hub.prefs.edit().putString("bg.mode", "PLAIN").putString("silo.url", web.url).putString("silo.refresh", "r").putString("silo.access", "a").putString("silo.profile", "ana").commit()
        Hub.silo.loadProfiles()
        until("the ways in") { beyond().size == 3 }
        Hub.askWho = false
        dev.sysmoon.harbour.ui.Glass.behind(null)
    }

    @After fun close() {
        web.close()
        Hub.prefs.edit().clear().commit()
        looper.idleFor(Duration.ofSeconds(61))
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        for (name in listOf("kept", "all")) (Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(Hub.silo) as MutableMap<*, *>).clear()
        Hub.art.retryFailed()
        assertEquals("nothing Silo wouldn't have understood", emptyList<String>(), wrong)
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. $wrong\n" + asked.takeLast(12).joinToString("\n") { "${it.method} ${it.path}?${it.query} ${it.body}" } + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").takeLast(6).joinToString("\n", "\n") { it.msg })
    }
    private fun <T : View> seek(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }

    private lateinit var home: HomeActivity
    private val page get() = seek(home.window.decorView, LibraryPage::class.java)!!
    private val aisle get() = (LibraryPage::class.java.getDeclaredField("library").apply { isAccessible = true }.get(page) as Library).aisle!!
    private val nav get() = HomeActivity::class.java.getDeclaredField("nav").apply { isAccessible = true }.get(home) as HomeNav
    private fun key(vararg codes: Int, holdMs: Long = 40) = codes.forEach { code ->
        val t = android.os.SystemClock.uptimeMillis()
        home.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) home.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        home.dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK

    private fun shot(name: String) {
        val view = home.window.decorView
        System.getenv("HARBOUR_SCENE")?.let { f -> val b = android.graphics.BitmapFactory.decodeFile(f); seek(view, dev.sysmoon.harbour.bg.Backdrop::class.java)!!.show(b, dev.sysmoon.harbour.link.Art.frosted(b, dev.sysmoon.harbour.ui.Shade.DARK)) }
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(6) { view.draw(Canvas(b)); Thread.sleep(150); looper.idleFor(Duration.ofMillis(400)) }
        b.eraseColor(0)
        view.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** On the first row under Carry on, on the card the highlight starts on. */
    private fun start(then: (ActivityController<HomeActivity>) -> Unit) {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); home = c.get()
        // Closed even if it goes wrong, or it's still there, listening, for whatever is tested next.
        try {
            looper.idleFor(Duration.ofSeconds(1))
            key(down)
            then(c)
        } finally { c.pause().stop().destroy() }
    }
    private fun go(vararg codes: Int) { key(*codes); looper.idleFor(Duration.ofMillis(300)) }
    /** Presses [code] until [there], and not for ever. */
    private fun press(code: Int, there: () -> Boolean) { repeat(40) { if (there()) return; go(code) }; throw AssertionError("never got there: ${nav.focus} on tab ${nav.tab}" + if (page.open) ", ${aisle.spot}" else "") }
    private fun at(part: Part, at: Int) = assertEquals(Aisle.Spot(part, at), aisle.spot)

    @Test fun `the rows go where they're put, and Silo is told about its own`() = start {
        val list = seek(home.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!
        fun rows() = Hub.shelves[Hub.LIBRARY].map { it.id }
        fun to(id: String) = repeat(30) { if (list.picked?.id != id) go(down) }.also { assertEquals(id, list.picked?.id) }
        fun top(id: String) { repeat(12) { go(up) }; to(id) }
        fun open() { key(KeyEvent.KEYCODE_MENU); to("rows"); go(ok); assertEquals("rows", list.kind); if (list.picked?.id != "0") top("0"); go(ok) }
        assertEquals(listOf("silo:carry", "silo:new", "silo:collections", "silo:crime"), rows())
        open(); until("Silo says what it has") { list.kind == "rows.one" }
        assertEquals(4, list.count); shot("rows-library")
        // Crime goes up past the collections, which are Harbour's, and then past one of Silo's.
        to("silo:crime"); go(left); go(left); assertEquals("silo:crime", list.picked?.id)
        top("silo:new"); go(ok); assertEquals("Hidden", list.picked?.note); shot("rows-hidden")
        assertTrue("nothing yet", asked.none { it.method == "PUT" })
        go(back); assertEquals("rows", list.kind)
        assertEquals("straight away", listOf("silo:carry", "silo:crime", "silo:collections"), rows())
        until("Silo has it") { laid == listOf("cw" to false, "crime" to false, "new" to true) }
        assertEquals("only the once", 1, asked.count { it.method == "PUT" })
        val had = JSONObject(asked.last { it.method == "PUT" }.body).getJSONArray("overrides").each().single { it.getString("section_id") == "crime" }
        assertEquals("what was changed elsewhere is still so", "o1 12", had.getString("id") + " " + had.getInt("item_limit"))
        looper.idleFor(Duration.ofSeconds(3)); assertEquals("and it's the same once Silo has been asked again", listOf("silo:carry", "silo:crime", "silo:collections"), rows())
        go(back); assertEquals("settings", list.kind); go(back)
        // One of Harbour's is nothing to do with Silo.
        open(); until("and again") { list.kind == "rows.one" }
        to("silo:collections"); go(ok); go(back); assertEquals(listOf("silo:carry", "silo:crime"), rows()); looper.idleFor(Duration.ofSeconds(1))
        assertEquals(1, asked.count { it.method == "PUT" })
        // And one that was hidden can come back.
        go(back); go(back); open(); until("once more") { list.kind == "rows.one" }
        top("silo:new"); go(ok); go(back); until("it's back") { "silo:new" in rows() && !laid.single { it.first == "new" }.second }
        deaf = true; go(back); go(back); open(); looper.idleFor(Duration.ofSeconds(1)); assertEquals("Silo has gone, so there's nothing to change", "rows", list.kind)
    }

    @Test fun `a film gets the room the posters had, and they're there again after it`() = start { c ->
        val drawn = LibraryPage::class.java.getDeclaredField("posters").apply { isAccessible = true }.get(page).let { p -> p.javaClass.getDeclaredField("faces").apply { isAccessible = true }.get(p) as Map<*, *> }
        fun held() = drawn.values.count { f -> f!!.javaClass.getDeclaredField("bitmap").apply { isAccessible = true }.get(f) != null }
        go(left, ok); until("films") { aisle.total == 62 }
        shot("lib-before-a-film"); val all = held(); assertTrue("$all", all >= 16)
        val title = seek(home.window.decorView, DetailsPage::class.java)!!
        go(ok); until("its page") { title.open && title.now?.told == true }; go(ok)
        assertEquals("it plays", dev.sysmoon.harbour.play.PlayerActivity::class.java.name, shadowOf(home).nextStartedActivity.component!!.className)
        c.pause().stop(); looper.idleFor(Duration.ofSeconds(5)); assertEquals("not for a moment away", all, held())
        looper.idleFor(Duration.ofSeconds(6)); assertEquals(0, held())
        c.restart().start().resume(); looper.idleFor(Duration.ofSeconds(1)); assertTrue(title.open); go(back); assertTrue("just where they were", page.open)
        shot("lib-after-a-film"); assertEquals(all, held())
    }

    @Test fun `from the home screen, through the films, and back`() = start {
        assertEquals("what they're part way through is first", listOf("Carry on", "New films", "Collections", "Crime"), Hub.shelves[Hub.LIBRARY].map { it.title })
        val row = beyond()
        assertEquals("62 films, 17 shows and 3 collections", row[0].cards[0].meta); assertEquals("62 titles" to "See all", row[0].cards.last().let { it.meta to it.title })
        assertEquals("Rainy days", row[1].cards[0].title); assertEquals("nothing more to see", CardKind.TITLE, row[2].cards.last().kind)
        assertEquals("the first title, not the card before it", 1, nav.card); shot("lib-home-row")
        go(left); shot("lib-home-door"); go(ok); assertTrue(page.open)
        until("films") { aisle.total == 62 }; at(Part.CARD, 0); shot("lib-films")
        assertEquals("the newest first, as Silo has them", "movie:61", page.picked!!.silo!!.id)
        go(right, right, down); at(Part.CARD, 10); shot("lib-films-second")
        go(ok); until("its page") { seek(home.window.decorView, DetailsPage::class.java)!!.open }; go(back); assertTrue("and back where they were", page.open); at(Part.CARD, 10)
        go(back); at(Part.CHIP, 0); go(back); assertFalse(page.open); looper.idleFor(Duration.ofSeconds(1)); shot("lib-back-home")
        assertEquals("on the card they came in by", 0, nav.card)
    }

    @Test fun `choosing by genre, year and age`() = start {
        go(left, ok); until("what there is to choose from") { aisle.total == 62 }
        go(up); at(Part.CHIP, 0); shot("lib-chips"); go(ok); until("genres") { aisle.options != null }
        assertEquals(genres, aisle.options); go(right, right, right); go(ok); until("comedies") { aisle.total in 1..61 }; val some = aisle.total
        go(right, ok); until("more") { aisle.total > some }; shot("lib-genres")
        go(down, down, down, right); assertEquals(Part.JOIN, aisle.spot.part); go(ok); until("both at once") { aisle.total < some }; shot("lib-genres-all")
        go(back); at(Part.CHIP, Sieve.GENRE.ordinal); go(right, ok); assertEquals(listOf("2020s", "1960s"), aisle.options!!.let { listOf(it.first(), it.last()) }); go(back)
        go(right, ok); assertEquals(listOf("U", "PG", "12", "15", "18"), aisle.options); go(back)
        go(right, right, ok); until("nothing, or not much") { aisle.count.startsWith("${aisle.total} of 62") }
        go(right); assertEquals(Sieve.CLEAR.ordinal, aisle.spot.at); go(ok); until("all of them again") { aisle.total == 62 }; at(Part.CHIP, 0)
    }

    @Test fun `nothing left, and a way back from that`() = start {
        go(left, ok); until("genres") { aisle.total == 62 }
        go(up, ok); until("genres") { aisle.spot.part == Part.OPTION }
        for (n in 0 until 3) go(ok, right); go(down, down, down, right, ok); until("nothing") { aisle.total == 0 }
        go(back, down); at(Part.WIPE, 0); shot("lib-nothing"); go(ok); until("everything") { aisle.total == 62 }; at(Part.CHIP, 0)
    }

    @Test fun `in order of the alphabet there are letters to go by`() = start {
        go(left, ok); until("films") { aisle.total == 62 }
        go(up); press(right) { aisle.spot.at == Sieve.SORT.ordinal }; go(ok); shot("lib-sorts"); assertEquals(Order.TITLE.label, aisle.options!![1])
        go(right, ok); assertEquals(Order.TITLE, aisle.sift.order); until("letters") { aisle.strip.isNotEmpty() }
        go(down); press(right) { aisle.spot.part == Part.LETTER }; press(down) { aisle.strip[aisle.spot.at].name == "P" }; shot("lib-letters")
        go(ok); until("it's fetched") { page.picked != null }; assertTrue(page.picked!!.title, page.picked!!.title.startsWith("Paddington")); shot("lib-letters-there")
        go(back); at(Part.CHIP, 0)
    }

    @Test fun `along to shows and collections, and into one`() = start {
        go(left, ok, up, up); at(Part.HEAD, 0); go(right); until("shows") { aisle.source.wing == Wing.SHOWS && aisle.total == 17 }; shot("lib-shows")
        go(right); until("collections") { aisle.total == 3 }; assertEquals(listOf("Yours", "Seasonal", "Films"), aisle.names); shot("lib-collections-head")
        go(down); assertEquals(Part.CARD, aisle.spot.part); shot("lib-collections")
        go(ok); until("inside") { aisle.total == 14 }; assertEquals("Rainy days", aisle.source.title); assertEquals("in its own order", "movie:5", page.picked!!.silo!!.id); shot("lib-inside")
        assertTrue(aisle.chips.isNotEmpty()); assertEquals("14 titles \u00b7 2 seen", aisle.count); go(back); assertEquals(Wing.COLLECTIONS, aisle.source.wing)
        go(down, down, ok); until("the short one") { aisle.total == 3 }; assertTrue(aisle.chips.isEmpty()); shot("lib-inside-short"); go(back, back, back); assertFalse(page.open)
    }

    @Test fun `straight into a collection, or all of a row, from the home screen`() = start {
        go(down); shot("lib-home-collections"); go(ok); assertTrue(page.open); until("inside") { aisle.total == 14 }; go(back); assertFalse(page.open); assertEquals(2, nav.shelf)
        go(right, right, right); go(ok); until("all of them") { aisle.source.wing == Wing.COLLECTIONS && aisle.total == 3 }; go(back); assertFalse(page.open)
        go(up); repeat(12) { go(right) }; go(ok); until("the whole row") { aisle.total == 62 }; assertEquals("New films", aisle.source.title); assertTrue(aisle.chips.isEmpty())
        repeat(7) { go(down) }; until("further down, too") { page.picked != null }; shot("lib-row"); go(back, back); assertFalse(page.open)
    }

    @Test fun `their own lists, some of each and all of one`() {
        newer(); start {
            go(left, ok, up, up, right, right, right); until("their lists") { aisle.source.wing == Wing.LISTS && aisle.total > 0 }
            assertEquals(listOf("Watchlist", "Favourites", "Rated", "Watched"), aisle.names); assertEquals(listOf(4, 5, 3, 5), aisle.racks.groups); shot("lib-lists")
            go(down); assertEquals("in line with the heading", 0, aisle.racks.group(aisle.spot.at)); go(down); press(right) { page.picked?.title == "See all" }; go(ok); until("all their favourites") { aisle.total == 7 && aisle.source.title == "Favourites" }; shot("lib-favourites"); assertTrue(Sieve.GENRE in aisle.chips)
            go(back); at(Part.CARD, 8)
            press(down) { aisle.racks.group(aisle.spot.at) == 2 }; press(left) { aisle.racks.column(aisle.spot.at) == 0 }; assertTrue(page.picked!!.meta, page.picked!!.meta.startsWith("4\u00bd stars")); shot("lib-rated")
            press(down) { aisle.racks.group(aisle.spot.at) == 3 }; press(right) { page.picked?.title == "See all" }; go(ok); until("all they've watched") { aisle.total == 20 }; shot("lib-watched")
        }
    }

    private val search get() = seek(home.window.decorView, Browse::class.java)!!
    private fun type(text: String) = text.forEach { c -> key(if (c == ' ') KeyEvent.KEYCODE_SPACE else KeyEvent.KEYCODE_A + (c - 'a')) }
    /** What it found, by the names of the groups. */
    private val found get() = (Browse::class.java.getDeclaredField("groups").apply { isAccessible = true }.get(search) as List<*>).map { (it as Pair<*, *>).let { (name, l) -> name as String to (l as List<*>).map { c -> (c as dev.sysmoon.harbour.core.Card).title } } }.filter { it.second.isNotEmpty() }

    @Test fun `looking for somebody, and back to the search from what they're in`() {
        // It says so after the films, and they still come first for whoever is on the letters.
        newer(); late = 500; start {
            key(KeyEvent.KEYCODE_SEARCH); assertEquals("Films and shows on Silo, who\u2019s in them, your channels and your apps", search.start)
            type("ad"); looper.idleFor(Duration.ofMillis(400)); type("a"); until("the films") { found.size == 1 }; until("both of them") { found.firstOrNull()?.second?.size == 2 && found.size == 2 }
            assertTrue("not for two letters", asked.none { it.path.endsWith("/catalog/people") && "q=ad&" in it.query })
            assertEquals("they come before the films they're in", listOf("People" to listOf("Ada Vale", "Adam Stone"), "Also in your library" to cast.take(2).flatMap { it.third }.distinct().map { it.getString("title") }), found)
            press(right) { search.picked?.title == "Ada Vale" }; shot("search-people")
            go(ok); assertFalse(search.open); assertTrue(page.open); until("what she's in") { aisle.total == cast[0].third.size }; assertEquals("Ada Vale", aisle.source.title); assertEquals(Order.NEWEST, aisle.sift.order)
            assertEquals("the newest first", cast[0].third.maxOf { it.getInt("year") }.toString(), page.picked!!.meta.take(4)); assertTrue(Sieve.GENRE in aisle.chips); shot("search-person")
            // Something about one of them changes, and it's no different in what was found.
            val film = page.picked!!; go(ok); until("its page") { seek(home.window.decorView, DetailsPage::class.java)!!.open }; go(back); assertTrue(page.open)
            search.swap(film.copy(silo = film.silo!!.copy(listed = true))); assertTrue(search.cards.first { it.id == film.id }.silo!!.listed)
            go(back); assertFalse(page.open); assertTrue(search.open); assertEquals("ada", search.text); assertEquals("just where they were", "Ada Vale", search.picked!!.title); looper.idleFor(Duration.ofSeconds(1)); shot("search-people-back")
            go(right); key(ok, holdMs = 700); looper.idleFor(Duration.ofMillis(300)); assertEquals("held is the same, as there's nothing else to do", "Adam Stone", aisle.source.title)
            until("his") { aisle.total == 2 }; go(back); assertTrue(search.open); go(back, back); assertFalse(search.open); looper.idleFor(Duration.ofSeconds(1)); assertFalse("and nothing behind it", page.open)
            // From the home screen, Back is home again and not to a search that's over.
            go(ok); assertTrue(page.open || seek(home.window.decorView, DetailsPage::class.java)!!.open)
        }
    }

    private val recent get() = found.firstOrNull { it.first == "Recent searches" }?.second.orEmpty()
    private fun lookFor(text: String) { key(KeyEvent.KEYCODE_SEARCH); type(text); until("films") { found.any { it.first == "Films and shows" } } }

    @Test fun `there's more as they go along the films, until there isn't`() = start {
        lookFor("many"); until("the first of them") { search.cards.size == 30 }; assertTrue("nobody has gone that far", asked.none { "cursor=" in it.query }); shot("search-films")
        repeat(6) { if (search.typing) key(right) }; repeat(20) { key(right) }; assertEquals("Many 20", search.picked!!.title); assertTrue(asked.none { "cursor=" in it.query })
        repeat(6) { key(right) }; assertEquals("Many 26", search.picked!!.title); until("the next of them") { search.cards.size == 60 }; assertEquals("nothing has moved", "Many 26", search.picked!!.title); shot("search-films-along")
        repeat(80) { key(right); if (search.cards.size < 70) until("any there are") { search.cards.last() != search.picked } }
        assertEquals("Many 69", search.picked!!.title); assertEquals(70, search.cards.map { it.id }.distinct().size); assertEquals(listOf("from%2F30", "from%2F60"), asked.filter { "cursor=" in it.query }.map { it.query.substringAfter("cursor=").substringBefore('&') })
        // Back along it, and a letter more starts again.
        repeat(69) { key(left) }; assertEquals("Many 0", search.picked!!.title); key(left); assertTrue(search.typing)
    }

    @Test fun `what they've found something by is there the next time, and can be taken off`() = start {
        lookFor("north"); key(back, back); key(KeyEvent.KEYCODE_SEARCH); assertEquals("only looking isn't finding", emptyList<String>(), recent); key(back)
        for (w in listOf("north", "many")) { lookFor(w); repeat(6) { if (search.typing) key(right) }; key(ok); until("its page") { seek(home.window.decorView, DetailsPage::class.java)!!.open }; key(back); while (search.open) key(back) }
        key(KeyEvent.KEYCODE_SEARCH); assertEquals("the latest first", listOf("many", "north"), recent); shot("search-recent")
        repeat(6) { if (search.typing) key(right) }; key(right); shot("search-recent-on"); key(ok); assertTrue(search.typing); assertEquals("north", search.text); until("it's looked for") { found.any { it.first == "Films and shows" } }
        // Nobody else sees them.
        while (search.open) key(back)
        assertEquals(listOf("many", "north"), dev.sysmoon.harbour.core.Recent.read(Hub.prefs.getString("search.recent.ana", null)))
        key(KeyEvent.KEYCODE_SEARCH); repeat(6) { if (search.typing) key(right) }; key(ok, holdMs = 700); val list = seek(home.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!; assertTrue(list.open); shot("search-recent-hold")
        key(ok); assertFalse(list.open); assertEquals(listOf("north"), recent); key(ok, holdMs = 700); key(down, ok); assertEquals(emptyList<String>(), recent); assertTrue(search.open); assertTrue(search.typing); assertNull(Hub.prefs.getString("search.recent.ana", null))
    }

    @Test fun `the home screen says what holding is for, until somebody knows`() = start {
        fun said() = seek(home.window.decorView, dev.sysmoon.harbour.ui.Headline::class.java)!!.let { h -> h.javaClass.getDeclaredField("now").apply { isAccessible = true }.get(h)!!.let { it.javaClass.getDeclaredField("does").apply { isAccessible = true }.get(it) as String } }
        assertTrue(said(), "Hold [OK]" in said()); assertFalse("and nothing else about buttons", said().trim().startsWith("[OK]")); shot("home-hold")
        val menu = seek(home.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!
        repeat(3) { key(ok, holdMs = 700); assertTrue(menu.open); key(back); assertFalse(menu.open) }
        key(right); key(left); looper.idleFor(Duration.ofSeconds(1)); assertFalse(said(), "[OK]" in said())
    }

    @Test fun `what's really called that comes before anybody of the name`() {
        newer(); start {
            key(KeyEvent.KEYCODE_SEARCH); type("north"); until("all of it") { found.size == 2 }
            val north = films.map { it.getString("title") }.filter { it.startsWith("North") }.take(4); assertTrue(north.isNotEmpty())
            assertEquals(listOf("Films and shows" to north, "People" to listOf("Norah North")), found); assertEquals("nobody else was", 1, asked.count { it.path.endsWith("/catalog/people") }); shot("search-called")
            go(KeyEvent.KEYCODE_DEL); type("x"); until("nothing") { found.isEmpty() }
        }
    }

    @Test fun `nobody is looked for on an older Silo`() = start {
        key(KeyEvent.KEYCODE_SEARCH); assertFalse("who" in search.start); type("ada"); until("films") { found.isNotEmpty() }; looper.idleFor(Duration.ofSeconds(1))
        assertEquals(listOf("Films and shows"), found.map { it.first }); assertTrue(asked.none { it.path.endsWith("/catalog/people") })
    }

    @Test fun `nor is anybody by a child`() {
        newer(); Hub.silo.choose("kit"); until("theirs") { Hub.silo.young && beyond().size == 2 && Hub.silo.can("people") }
        start {
            key(KeyEvent.KEYCODE_SEARCH); assertTrue(search.open); assertFalse("who" in search.start); type("ada"); until("films") { found.isNotEmpty() }; looper.idleFor(Duration.ofSeconds(1))
            assertEquals(listOf("Films and shows"), found.map { it.first }); assertTrue(asked.none { it.path.endsWith("/catalog/people") })
        }
        Hub.silo.choose("ana")
    }

    @Test fun `taking something out of what they've watched`() {
        newer(); start {
            val chooser = seek(home.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!
            fun offered() = (dev.sysmoon.harbour.ui.Chooser::class.java.getDeclaredField("choices").apply { isAccessible = true }.get(chooser) as List<*>).map { (it as dev.sysmoon.harbour.ui.Choice).id }
            fun hold() { key(ok, holdMs = 700); looper.idleFor(Duration.ofMillis(300)); assertEquals("title", chooser.kind) }
            fun gone() = asked.filter { it.path == "/api/v2/history/remove" }.map { JSONObject(it.body).getJSONArray("targets").each().single().getString("content_id") }
            go(left, ok, up, up, right, right, right); until("their lists") { aisle.source.wing == Wing.LISTS && aisle.total > 0 }; go(down)
            assertFalse(page.picked!!.silo!!.seen); hold(); assertFalse("nothing to forget", "forget" in offered()); go(back)
            press(down) { page.among == dev.sysmoon.harbour.core.Lists.WATCHED }; press(left) { aisle.racks.column(aisle.spot.at) == 0 }
            assertEquals("movie:0", page.picked!!.silo!!.id); assertFalse("since marked as not watched, and still on it", page.picked!!.silo!!.seen)
            hold(); press(down) { chooser.picked!!.id == "forget" }; shot("lib-hold-watched"); go(ok); assertEquals("forget", chooser.kind); assertEquals("no", chooser.picked!!.id); shot("lib-forget")
            go(ok); assertFalse(chooser.open); assertEquals(emptyList<String>(), gone())
            hold(); press(down) { chooser.picked!!.id == "forget" }; go(ok, up, ok); until("told Silo") { gone() == listOf("movie:0") }; until("it's off the list") { page.picked?.silo?.id == "movie:1" }; assertEquals(dev.sysmoon.harbour.core.Lists.WATCHED, page.among)
            // And from the whole of it, where it stays as far down as it was.
            press(right) { page.picked?.title == "See all" }; go(ok); until("all they've watched") { aisle.total == 19 }; go(down, right, right); assertEquals("movie:11", page.picked!!.silo!!.id)
            hold(); press(down) { chooser.picked!!.id == "forget" }; go(ok, up, ok); until("one fewer") { aisle.total == 18 && page.picked != null }; at(Part.CARD, 10); assertEquals("movie:12", page.picked!!.silo!!.id); assertEquals(listOf("movie:0", "movie:11"), gone()); shot("lib-forgotten")
        }
    }

    @Test fun `shuffling a whole library, and a collection`() {
        newer(); start { c ->
            fun mixed() = asked.filter { it.path == "/api/v2/shuffles" && it.method == "POST" }.map { JSONObject(it.body).getJSONObject("scope").let { s -> s.getString("kind") + " " + s.getString("id") } }
            fun played() = generateSequence { shadowOf(home).nextStartedActivity }.any { it.component!!.className == dev.sysmoon.harbour.play.PlayerActivity::class.java.name }
            go(left, ok); until("films") { aisle.total == 62 }; go(up); press(right) { aisle.spot.at == Sieve.SHUFFLE.ordinal }; shot("lib-shuffle"); go(ok); until("the one library") { played() }; until("asked for") { mixed() == listOf("library 1") }
            c.pause().resume(); looper.idleFor(Duration.ofSeconds(1)); two = true; go(ok); val chooser = seek(home.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!; until("which") { chooser.open }; assertEquals("Films", chooser.picked!!.label); shot("lib-shuffle-which"); go(down, ok); until("that one") { played() }; until("asked for that") { mixed().last() == "library 3" }
            c.pause().resume(); looper.idleFor(Duration.ofSeconds(1)); go(up); press(right) { aisle.source.wing == Wing.COLLECTIONS }; until("collections") { aisle.total == 3 }; go(down); key(ok, holdMs = 700); looper.idleFor(Duration.ofMillis(300)); assertEquals("collection", chooser.kind); assertEquals("mix", chooser.picked!!.id); shot("lib-hold-collection"); go(ok); until("a collection") { played() }; until("asked for it") { mixed().last() == "user_collection u1" }
        }
    }

    @Test fun `a child can shuffle a collection by holding OK`() {
        newer(); Hub.silo.choose("kit"); until("theirs") { Hub.silo.young && beyond().size == 2 && Hub.silo.can("shuffle user_collection") }
        val card = dev.sysmoon.harbour.core.Card("silo:collection:u1", CardKind.COLLECTION, "Rainy days", "Silo", "14 titles", target = "source=user_collection&collection_id=u1")
        start { HomeActivity::class.java.getDeclaredMethod("aboutCollection", card.javaClass).apply { isAccessible = true }.invoke(home, card); val chooser = seek(home.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!; assertTrue(chooser.open); shot("child-hold-collection"); go(ok); until("asked for") { asked.any { it.path == "/api/v2/shuffles" } } }
        Hub.silo.choose("ana")
    }

    @Test fun `a child's collection goes on past the first lot of it`() {
        newer(); Hub.silo.choose("kit"); until("theirs") { Hub.silo.young && beyond().size == 2 }
        val card = dev.sysmoon.harbour.core.Card("silo:collection:u1", CardKind.COLLECTION, "Rainy days", "Silo", "14 titles", target = "source=user_collection&collection_id=u1")
        start {
            HomeActivity::class.java.getDeclaredMethod("lookInside", card.javaClass).apply { isAccessible = true }.invoke(home, card); until("the first of it") { search.cards.size == 10 }; val first = search.cards.map { it.id }
            key(right); val on = search.picked!!; until("the rest, as they go") { search.cards.size == 14 }; assertEquals(on.id, search.picked!!.id); assertEquals(first, search.cards.take(10).map { it.id }); shot("child-collection")
            repeat(14) { key(right, down) }; assertEquals("asked for once", 1, asked.count { "cursor=" in it.query && "collection_id=u1" in it.query })
        }
        Hub.silo.choose("ana")
    }

    @Test fun `Silo not answering says so, and can be asked again`() = start {
        gone = true; go(left, ok); until("it says so") { aisle.failed }; at(Part.WIPE, 0); shot("lib-silent")
        gone = false; go(ok); until("films") { aisle.total == 62 }; at(Part.CARD, 0)
    }

    @Test fun `a child's screen has no way into all of it, and its collections open as they did`() {
        Hub.silo.choose("kit"); until("theirs") { Hub.silo.young && beyond().size == 2 }
        assertTrue(Hub.cards(Hub.LIBRARY).none { it.id.startsWith("library:") })
        start { assertNull(seek(home.window.decorView, Browse::class.java)!!.picked); assertFalse(page.open) }
        Hub.silo.choose("ana")
    }

    @Test fun `marked as watched from its page, it's ticked in the library`() = start {
        go(left, ok); until("films") { aisle.total == 62 }
        go(right); val card = page.picked!!; assertFalse(card.silo!!.seen)
        page.swap(card.copy(silo = card.silo!!.copy(seen = true))); assertTrue(page.picked!!.silo!!.seen); assertTrue("and still has its poster", page.picked!!.tall.isNotEmpty()); shot("lib-ticked")
    }

    @Test fun `leaving it, or the screensaver, forgets what was chosen`() = start {
        go(left, ok); until("films") { aisle.total == 62 }; go(up); press(right) { aisle.spot.at == Sieve.UHD.ordinal }; go(ok); until("only 4K") { aisle.total == 16 }; shot("lib-4k")
        go(KeyEvent.KEYCODE_MENU); assertTrue(page.open); go(back); looper.idleFor(Duration.ofMinutes(30)); assertFalse(page.open)
        key(ok); Hub.askWho = false; key(back); key(back)
    }
}
