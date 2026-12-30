package dev.sysmoon.harbour

import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Messenger
import android.os.PowerManager
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.core.Tag
import dev.sysmoon.harbour.game.Line
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.DetailsPage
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Cards held to the reader by the TV: which taps count, whose they are, and what they play. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class CardsTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val app get() = shadowOf(Hub.app as android.app.Application)
    private val asked = CopyOnWriteArrayList<Asked>()
    private val house = PretendHouse()
    private lateinit var silo: StandIn
    private lateinit var home: StandIn
    private val notes = CopyOnWriteArrayList<String>()
    private val said = CopyOnWriteArrayList<String>()
    @Volatile private var draws = 0
    private val picture = ByteArrayOutputStream().also { Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()

    private fun item(id: String, type: String, title: String, more: String = "") = """{"content_id":"$id","type":"$type","title":"$title","year":2021,"logo_url":"/api/v2/art/$id.png?sig=1","backdrop_url":"/api/v2/art/$id.jpg?sig=1"$more}"""
    private val items = mapOf(
        "movie-1" to item("movie-1", "movie", "The Lantern"), "movie-2" to item("movie-2", "movie", "Snowbound"),
        "series-1" to item("series-1", "series", "Pip and Fern", ""","play_content_id":"ep-1""""),
        "ep-1" to item("ep-1", "episode", "The Kite", ""","series_title":"Pip and Fern","series_id":"series-1","season_number":1,"episode_number":3"""))

    private fun answer(x: Asked): Answer {
        asked += x
        val path = x.path.removePrefix("/api/v2")
        return when {
            path == "/profiles" -> Answer(200, """{"items":[{"id":"dad","name":"Dad","has_pin":false},{"id":"mum","name":"Mum","has_pin":true},{"id":"nell","name":"Nell","has_pin":false,"is_child":true}]}""")
            path == "/home/sections" -> Answer(200, """{"sections":[{"id":"c","section_type":"continue_watching","title":"Continue","items":[${items["movie-1"]}]},{"id":"n","section_type":"recently_added","title":"New","items":[${items["movie-2"]},${items["ep-1"]}]}]}""")
            path.startsWith("/art/") -> Answer(200, file = picture)
            path.startsWith("/catalog/items/") -> items[path.substringAfterLast('/')]?.let { Answer(200, it) } ?: Answer(404, "")
            path == "/shuffles" -> Answer(201, """{"id":"s${++draws}","current":${item("ep-${draws + 6}", "episode", "Any")}}""")
            path.startsWith("/shuffles/") -> Answer(204, "")
            path.startsWith("/watch/") -> path.substringAfterLast('/').let { id -> Answer(200, """{"content_id":"$id","type":"${if (id.startsWith("ep")) "episode" else "movie"}","title":"T","series_id":"${if (id.startsWith("ep")) "series-1" else ""}","versions":[{"file_id":"9","resolution":"1080p"}]}""") }
            path == "/playback/capabilities" -> Answer(200, """{"installation_id":"home-1"}""")
            path == "/playback/start" -> Answer(201, """{"outcome":"playable","session_id":"s1","stream":{"url":"/x","protocol":"http_progressive"}}""")
            else -> Answer(404, "")
        }
    }

    @Before fun open() {
        Later.start(looper)
        silo = StandIn(on = ::answer)
        home = StandIn(on = house::answer)
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", silo.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.profile", "dad")
            .putString("ha.url", home.url).putString("ha.token", "ha-token").commit()
        Hub.silo.loadProfiles()
        until("signed in") { Hub.silo.profiles.size == 3 }
        Hub.overlay = { p -> if (p is Post.Say) { notes += p.notice.title; said += p.notice.message } }
        awake(true)
        set("""{"cards":[{"id":"04-AA","plays":"movie-1"},{"id":"04-BB","plays":"movie-2"},{"id":"04-CC","plays":"series-1"},{"id":"04-DD","plays":"series-1","next":true}],"reader":"reader-1","on":true}""")
        Hub.house.watch()
    }

    @After fun close() {
        Hub.overlay = null
        Hub.silo.player.left()
        Hub.tags.waiting = null
        Hub.onHome = null
        awake(true)
        set("""{"cards":[],"reader":"","unless":"","on":false}""")
        Hub.house.unwatch()
        Hub.prefs.edit().clear().commit()
        Hub.house.restart()
        looper.idleFor(Duration.ofSeconds(61))
        home.close(); silo.close()
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        File(Hub.app.filesDir, "cards").deleteRecursively()
        started()
    }

    private fun set(body: String) = SetupActions { true }.route("/api/cards", JSONObject(body)).getJSONObject("cards")
    private fun awake(on: Boolean) = shadowOf(Hub.app.getSystemService(PowerManager::class.java)).turnScreenOn(on)
    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what\n" + asked.joinToString("\n") { "${it.method} ${it.path}?${it.query}" } + house.asked + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").joinToString("\n", "\n") { it.msg })
    }
    /** Everything that has been sent off to play, as film and person. */
    private fun started() = generateSequence { app.nextStartedActivity }.filter { it.component?.className == PlayerActivity::class.java.name }.toList()
    private fun Intent.film() = getStringExtra("film") to getStringExtra("person")
    private fun next(what: String): Intent { var i: Intent? = null; until(what) { i = started().lastOrNull(); i != null }; return i!! }
    /** [change] has Harbour hang up and ring Home Assistant again. A card read before it has could be one that turned the TV on. */
    private fun afresh(change: () -> Unit) { val was = house.begun; change(); until("connected again") { house.begun > was && house.waiting == 1 && house.listening == 1 } }
    private fun listening() = until("hearing about cards") { house.waiting == 1 && Hub.tags.able }
    private fun <T> Any.its(name: String): T { @Suppress("UNCHECKED_CAST") return javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T }
    /** Every card read so far has reached Harbour, however slow the machine. */
    private fun heard() {
        val known = Hub.tags.its<Any>("rule").its<Map<String, Long>>("last")
        until("every card was heard") { house.reads.all { (card, at) -> (known[card] ?: 0) >= at } }
        looper.idleFor(Duration.ofMillis(50))
    }
    /** Long enough for something to have come of it, if it was going to. */
    private fun quiet(why: String) { if (house.waiting > 0) heard(); repeat(25) { looper.idleFor(Duration.ofMillis(30)); Thread.sleep(12) }; assertEquals(why, emptyList<Any>(), started().map { it.film() }) }
    /** The player, up and in front, as Android would say. */
    private fun inFront(on: Boolean) = shadowOf(Hub.app.getSystemService(android.app.ActivityManager::class.java)).setProcesses(if (!on) emptyList() else
        listOf(android.app.ActivityManager.RunningAppProcessInfo("dev.sysmoon.harbour:player", 9, emptyArray()).apply { importance = android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND }))

    @Test fun `a tap plays the film as the child, with its name and picture ready, and lying there is still one tap`() {
        house.scan("04-ZZ", ago = 90_000_000)
        listening()
        until("the titles are known") { Hub.tags.all.all { it.card != null } && File(Hub.app.filesDir, "cards").list().orEmpty().size == 3 }
        house.scan("04-AA")
        val i = next("the film")
        assertEquals("never whoever was last on the home screen", "movie-1" to "nell", i.film())
        assertEquals("The Lantern", i.getStringExtra("title"))
        assertTrue(i.getStringExtra("logo")!!.startsWith("${silo.url}/api/v2/art/movie-1.png"))
        assertTrue("a picture to open with", File(i.getStringArrayExtra("behind")!!.single()).exists())
        assertTrue(i.getBooleanExtra("child", false))
        assertTrue("whoever comes back to the home screen is asked", Hub.askWho)
        until("Silo asked for it") { asked.any { it.path.endsWith("/watch/movie-1") && it.headers["x-profile-id"] == "nell" } }
        repeat(8) { house.again("04-AA") }
        quiet("it's lying on the reader")
        house.scan("04-BB")
        assertEquals("a different one wins", "movie-2" to "nell", next("the other film").film())
        // Both on the reader now, taking turns.
        repeat(6) { house.again("04-AA"); house.again("04-BB") }
        quiet("two left there together")
    }

    @Test fun `a show is any episode, or the next, and a tap for what's on changes nothing`() {
        house.scan("04-ZZ", ago = 90_000_000)
        listening()
        house.scan("04-CC")
        assertEquals("series-1" to "nell", next("the show").film())
        until("one was picked and is on its way") { asked.any { it.path.endsWith("/watch/ep-7") } && Hub.silo.player.has("ep-7") }
        val pick = asked.first { it.path.endsWith("/shuffles") }
        assertEquals("nell", pick.headers["x-profile-id"])
        assertEquals("""{"kind":"series","id":"series-1"}""", JSONObject(pick.body).getJSONObject("scope").toString())
        until("and Silo needn't go on") { asked.any { it.method == "DELETE" && it.path.endsWith("/shuffles/s1") } }
        inFront(true)
        house.scan("04-DD")
        quiet("the same show is on already")
        inFront(false)
        // The player has gone without a word: it fell over.
        house.scan("04-AA")
        assertEquals("movie-1", next("something else").film().first)
        Hub.silo.player.left()
        afresh { set("""{"cards":[{"id":"04-EE","plays":"series-1","next":true}]}""") }
        house.scan("04-EE")
        next("the show again")
        until("where they had got to in it") { asked.any { it.path.endsWith("/watch/ep-1") } }
        assertEquals("nothing picked for that", 1, draws)
    }

    @Test fun `the tap that turned the TV on plays, and a card lying there all day doesn't`() {
        // Nobody listening: the TV is off.
        Hub.house.unwatch(); looper.idleFor(Duration.ofSeconds(61))
        until("not listening") { house.waiting == 0 }
        for (n in 40 downTo 0) house.scan("04-BB", ago = n * 1_400L)
        house.scan("04-CC", ago = 3_600_000)
        Hub.tags.woke(); Hub.house.watch()
        listening()
        quiet("it was there before the TV came on")
        assertTrue(house.asked.any { it.startsWith("history") })
        house.again("04-BB")
        quiet("and still is")
        Hub.house.unwatch(); looper.idleFor(Duration.ofSeconds(61))
        until("off again") { house.waiting == 0 }
        house.scan("04-AA", ago = 4_000); house.scan("04-AA", ago = 3_000); house.scan("04-BB", ago = 2_000)
        Hub.tags.woke(); Hub.house.watch()
        val i = next("the film that woke it")
        assertEquals("a tap is why it's on", "movie-1", i.film().first)
        val on = android.os.SystemClock.elapsedRealtime()
        assertTrue("it waits for the screen", i.getLongExtra(PlayerActivity.LIT, 0) in on + 1..on + 8_000)
        assertTrue("and nobody was watching anything before it", i.getBooleanExtra(PlayerActivity.ALONE, false))
        quiet("once")
        afresh { assertEquals("only what there is to choose from", 8, set("""{"wait":3}""").getInt("wait")) }
        afresh { assertEquals(0, set("""{"wait":0}""").getInt("wait")) }
        house.scan("04-CC")
        next("another, now that it's on").let { assertFalse(it.hasExtra(PlayerActivity.LIT)); assertFalse(it.getBooleanExtra(PlayerActivity.ALONE, true)) }
    }

    @Test fun `cards Home Assistant gets round to as it starts were tapped long ago`() {
        // The power has been off. The TV is up first, and there are no cards yet.
        listening()
        house.scan("04-AA", ago = 9 * 86_400_000L); house.scan("04-CC", ago = 5 * 86_400_000L); house.scan("04-BB", ago = 90_000)
        quiet("nobody has touched a card")
        house.scan("04-AA")
        assertEquals("somebody has now", "movie-1", next("the film").film().first)
        // And whatever this TV's own clock says, a card that has never been seen before is a tap.
        house.scan("04-DD", ago = 1_000)
        assertEquals("series-1", next("the show").film().first)
    }

    @Test fun `without any history a recent read is taken for a tap`() {
        Hub.house.unwatch(); looper.idleFor(Duration.ofSeconds(61))
        until("not listening") { house.waiting == 0 }
        house.forgetful = true
        house.scan("04-AA", ago = 5_000)
        Hub.tags.woke(); Hub.house.watch()
        assertEquals("movie-1", next("the film").film().first)
    }

    @Test fun `a tap as the TV goes off waits for it to come back`() {
        house.scan("04-ZZ", ago = 90_000_000)
        listening()
        awake(false)
        house.scan("04-AA")
        quiet("a TV that's off stays off")
        awake(true)
        Hub.tags.woke()
        next("the film").let { assertEquals("movie-1", it.film().first); assertTrue(it.hasExtra(PlayerActivity.LIT) && it.getBooleanExtra(PlayerActivity.ALONE, false)) }
        awake(false)
        house.scan("04-BB")
        quiet("off")
        looper.idleFor(Duration.ofSeconds(40))
        awake(true)
        Hub.tags.woke()
        quiet("too long ago to still be wanted")
    }

    @Test fun `cards wait while the TV is busy, but not for a TV that was off`() {
        house.put("input_boolean.games", "on", """{"friendly_name":"Games"}""")
        house.scan("04-ZZ", ago = 90_000_000)
        afresh { assertEquals("input_boolean.games", set("""{"unless":"input_boolean.games"}""").getString("unless")) }
        looper.idleFor(Duration.ofSeconds(1))
        house.scan("04-AA")
        quiet("someone is playing games")
        assertEquals("and it says so", listOf("That card didn't play" to "Home Assistant says Games is on. Open Harbour, then tap it again."), notes.zip(said))
        house.put("input_boolean.games", "off", """{"friendly_name":"Games"}""")
        house.scan("04-BB")
        assertEquals("movie-2", next("done with that").film().first)
        house.put("input_boolean.games", "on", """{"friendly_name":"Games"}""")
        Hub.house.unwatch(); looper.idleFor(Duration.ofSeconds(61))
        until("off") { house.waiting == 0 }
        house.scan("04-CC", ago = 3_000)
        Hub.tags.woke(); Hub.house.watch()
        assertEquals("the console was left on, but the TV wasn't", "series-1", next("the show").film().first)
        assertEquals("only what could be such a thing", "input_boolean.games", set("""{"unless":"not an entity"}""").getString("unless"))
    }

    @Test fun `nor do they play over a game from the PC`() {
        house.scan("04-ZZ", ago = 90_000_000)
        listening()
        val game = Messenger(Handler(Looper.getMainLooper()))
        Line.on(Hub.app, game)
        house.scan("04-AA")
        quiet("somebody is in the middle of it")
        assertEquals(listOf("That card didn't play" to "Somebody is in a game. Open Harbour, then tap it again."), notes.zip(said))
        Line.off(Hub.app, game)
        house.scan("04-BB")
        assertEquals("movie-2", next("done with that").film().first)
    }

    @Test fun `over Harbour itself a card always plays, whatever has been left running`() {
        house.put("input_boolean.games", "on", """{"friendly_name":"Games"}""")
        house.scan("04-ZZ", ago = 90_000_000)
        afresh { set("""{"unless":"input_boolean.games"}""") }
        looper.idleFor(Duration.ofSeconds(1))
        // Something else is on the TV. The card is held back, and says so once however long it lies there.
        house.scan("04-AA")
        quiet("they could be playing")
        repeat(3) { house.again("04-AA") }
        house.again("04-AA", after = 4_000)
        quiet("they still could")
        assertEquals(listOf("That card didn't play"), notes)
        house.scan("04-BB")
        quiet("nor any other")
        assertEquals("told about that one too", 2, notes.size)
        // They open Harbour and try again, without counting to ten.
        Hub.onHome = {}
        house.again("04-AA", after = 4_000)
        assertEquals("movie-1" to "nell", next("the film").film())
        Hub.onHome = null
        // One after another, over what the last one started.
        inFront(true)
        house.scan("04-CC")
        assertEquals("series-1", next("the show").film().first)
        house.again("04-BB", after = 15_000)
        assertEquals("movie-2", next("the other film").film().first)
        Hub.silo.player.left()
        house.again("04-BB", after = 4_000)
        quiet("one that has played needs its ten seconds")
        assertEquals("nothing more to say", 2, notes.size)
        // They leave the film for the game.
        inFront(false)
        house.again("04-AA", after = 15_000)
        quiet("back in the game")
        assertEquals(3, notes.size)
    }

    @Test fun `another room's reader, an empty card and cards turned off`() {
        house.scan("04-ZZ", ago = 90_000_000)
        listening()
        house.scan("04-AA", reader = "reader-2")
        house.scan("04-YY", reader = "a phone at the front door")
        quiet("not this TV's")
        assertTrue(notes.isEmpty())
        house.scan("04-YY")
        until("told") { notes.isNotEmpty() }
        assertEquals("Nothing on this card yet", notes.single())
        quiet("nothing to play")
        set("""{"on":false}""")
        assertTrue(Hub.house.guarding.not())
        until("not kept open for them") { house.waiting == 0 }
        val s = set("""{"on":true,"who":"mum"}""")
        assertEquals("nobody would be there to enter the PIN", "nell", s.getString("who"))
        assertEquals("dad", set("""{"who":"dad"}""").getString("who"))
        listening()
        house.scan("04-BB")
        assertEquals("movie-2" to "dad", next("as him").film())
    }

    private fun <T : View> find(v: View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), type) } }
    private fun shot(view: View, name: String) {
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 1080)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        repeat(4) { view.draw(android.graphics.Canvas(b)); Thread.sleep(60); looper.idleFor(Duration.ofMillis(400)) }
        b.eraseColor(0)
        view.draw(android.graphics.Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun HomeActivity.key(code: Int, holdMs: Long = 40) {
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        if (holdMs >= 500) dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_DOWN, code, 1))
        dispatchKeyEvent(KeyEvent(t, t + holdMs, KeyEvent.ACTION_UP, code, 0))
        looper.idleFor(Duration.ofMillis(300))
    }

    @Test fun `putting something on a card`() {
        house.scan("04-ZZ", ago = 90_000_000)
        listening()
        until("rows") { Hub.shelves[Hub.LIBRARY].isNotEmpty() }
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup(); val a = c.get()
        looper.idleFor(Duration.ofSeconds(1))
        val chooser = find(a.window.decorView, Chooser::class.java)!!
        val ok = KeyEvent.KEYCODE_DPAD_CENTER; val down = KeyEvent.KEYCODE_DPAD_DOWN
        val page = find(a.window.decorView, DetailsPage::class.java)!!
        fun more(steps: Int) {
            if (page.open) a.key(KeyEvent.KEYCODE_BACK)
            assertFalse(page.open)
            repeat(steps) { a.key(KeyEvent.KEYCODE_DPAD_RIGHT) }
            a.key(ok)
            until("its page") { page.now?.buttons?.lastOrNull()?.id == "more" }
            repeat(8) { a.key(KeyEvent.KEYCODE_DPAD_RIGHT) }
            a.key(ok)
            assertEquals("title", chooser.kind); assertTrue(chooser.open)
        }
        fun menu(steps: Int) {
            more(steps)
            while (chooser.picked!!.id != "tag") { val at = chooser.picked!!.id; a.key(down); assertTrue("it's on the menu", chooser.picked!!.id != at) }
            a.key(ok)
            assertEquals("tag", chooser.kind); assertTrue(chooser.open)
        }
        a.key(KeyEvent.KEYCODE_DPAD_UP); a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(KeyEvent.KEYCODE_DPAD_RIGHT); a.key(down)
        Hub.prefs.edit().putBoolean("cards.on", false).commit()
        a.key(ok); until("its page") { page.now?.told == true }
        assertFalse("nothing about cards where there's no reader, and so nothing behind the dots", page.now!!.buttons.any { it.id == "more" })
        Hub.prefs.edit().putBoolean("cards.on", true).commit()
        house.scan("04-CC", reader = "a new one", ago = 5_000); heard()
        menu(0)
        assertEquals("a film is only ever itself", "stop", chooser.picked!!.id)
        // One left there from before isn't the one they're about to tap, until they lift it.
        repeat(4) { house.again("04-CC", reader = "a new one") }
        heard()
        assertTrue("still waiting", chooser.open)
        house.scan("04-NEW", reader = "a new one")
        until("it's on") { !chooser.open }
        assertEquals("movie-2", Hub.tags.all.last().let { assertEquals("04-NEW", it.id); it.plays })
        quiet("that tap was for putting it on, not for playing it")
        assertEquals("so that's this TV's reader now", "a new one", Hub.tags.reader)
        house.again("04-NEW", reader = "a new one")
        quiet("it hasn't been lifted yet")
        house.again("04-NEW", reader = "a new one", after = 4_000)
        assertEquals("trying it out straight away", "movie-2", next("the film").film().first)
        Hub.silo.player.left()
        // An episode, which most likely means its show, on a card with something on it already.
        menu(1)
        assertEquals("stop", chooser.picked!!.id)
        a.key(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("Any episode", chooser.picked!!.note)
        a.key(ok); assertEquals("The next episode", chooser.picked!!.note)
        shot(a.window.decorView, "k1-card")
        house.scan("04-AA")
        until("it's on") { !chooser.open }
        val put = Hub.tags.all.single { it.id == "04-AA" }
        assertEquals(Triple("series-1", "series", true), Triple(put.plays, put.type, put.next))
        assertEquals(5, Hub.tags.all.size)
        until("the show's own name, not the episode's") { Hub.tags.all.single { it.id == "04-AA" }.card?.silo?.id == "series-1" }
        assertEquals("it's still there after a restart", Hub.tags.all.map { it.id to it.plays }, Tag.list(Hub.prefs.getString("cards", "")!!).map { it.id to it.plays })
        // Not now.
        menu(0)
        a.key(KeyEvent.KEYCODE_BACK)
        assertFalse(chooser.open)
        Hub.silo.player.left()
        house.scan("04-BB")
        assertEquals("and a tap is a tap again", "movie-2", next("the film").film().first)
        c.pause().stop().destroy()
        assertNull(Hub.tags.waiting)
        val left = set("""{"remove":"04-NEW"}""").getJSONArray("all").let { l: JSONArray -> List(l.length()) { l.getJSONObject(it) } }
        assertEquals(4, left.size)
        assertEquals("Pip and Fern, The next episode", left.first { it.getString("id") == "04-AA" }.let { "${it.getString("title")}, ${it.getString("how")}" })
    }
}
