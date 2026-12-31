package dev.sysmoon.harbour

import android.Manifest
import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.core.Ask
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Finding
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Story
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.play.Beside
import dev.sysmoon.harbour.play.Controls
import dev.sysmoon.harbour.play.Lines
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Skin
import java.io.File
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSpeechRecognizer

/** What Silo can tell of a story while a film waits: the last things anybody said, what has happened so far, and the answer to a question. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TellingTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val app get() = RuntimeEnvironment.getApplication()
    private val calls = CopyOnWriteArrayList<Asked>()
    private val players = ArrayList<PretendPlayer>()
    private val real = PlayerActivity.make
    private val p get() = players.last()
    private var silo: StandIn? = null
    private lateinit var c: ActivityController<PlayerActivity>
    private val a get() = c.get()

    // What Silo has to say.
    @Volatile private var able = """{"state":"available","allowed":true,"just_said":true,"recaps":true,"ask":true}"""
    @Volatile private var at = 1267
    @Volatile private var series = 2
    @Volatile private var episode = 4
    @Volatile private var hold: (Asked) -> Unit = {}
    /** What was said by then, and what it says to a question. */
    @Volatile private var lines: (Asked) -> Answer = { spoken("He told me he\u2019d be here.", "When did you last see him?", "The night the Constance came in. He had the lamp out at the end of the jetty.") }
    @Volatile private var reply: (Asked) -> Answer = { Answer(200, answered) }
    /** How each recap stands. One that isn't here isn't said anything about. */
    private val stands = ConcurrentHashMap<String, String>()

    private fun q(s: String): String = JSONObject.quote(s)
    private fun spoken(vararg all: String) = Answer(200, """{"state":"ready","language":"en","lines":[${all.mapIndexed { i, s -> """{"text":${q(s)},"start_seconds":${at - 20 + i * 5},"end_seconds":${at - 17 + i * 5}}""" }.joinToString(",")}]}""")
    private val answered get() = """{"state":"ready","answer":${q("It hasn\u2019t said who yet. [2] The torn page shows the Constance was to be met off the jetty at slack tide, and Mara thinks it was the night watchman. [1] He was there with a lamp that night, and now he\u2019s missing. [1][2]")},
        "sources":[{"n":1,"file_id":"42","content_id":"s2e4","season":2,"episode":4,"start_seconds":522,"text":"Slack tide, off the old jetty.\nSomebody was going to meet her."},{"n":2,"file_id":"41","content_id":"s2e3","season":2,"episode":3,"start_seconds":2467,"text":"It\u2019s the page. It was in his coat all along."}],
        "coverage":{"episodes_total":11,"episodes_read":11,"partial":false,"playing_subtitles":"ready"}}"""
    private val names = listOf("The Pilot Boat", "Moorings", "A Fair Wind", "Slack Tide")
    private val told = listOf("Mara brings the Constance in through a storm and finds nobody aboard. The last page of the ship\u2019s log has been torn out.",
        "Tom admits he let the ship past the bar without a pilot. Mara agrees to keep it quiet until the inquiry.",
        "Isla finds the missing page in her father\u2019s coat. The harbour master offers Tom his job back if he signs a false statement.")
    private val sofar = listOf("Isla shows Mara the page. The ship was meant to be met that night.", "Tom signs the statement, then goes looking for the night watchman.", "The watchman\u2019s cottage is empty and his boat has gone.")
    private fun section(state: String, and: String = "") = """{"state":"$state","language":"en"$and}"""
    private fun before(n: Int = 3) = section("ready", ""","bullets":[${(1..n).joinToString(",") { i -> """{"text":${q(told[(i - 1) % 3])},"episode":{"id":"s2e$i","season":2,"number":$i,"title":${q(names[(i - 1) % 3])}}}""" }}]""")
    private val now get() = section("ready", ""","up_to_seconds":${at - 7},"exact":true,"events":[${sofar.joinToString(",") { """{"text":${q(it)}}""" }}]""")

    @Volatile private var plans = 0
    private val decision get() = """{"outcome":"playable","session_id":"s1","playback_plan":{"plan_id":"plan-${++plans}","plan_attempt_key":"v3:$plans","session_id":"s1","delivery":"original_http","stream":{"url":"/api/v2/stream/s1?n=$plans","protocol":"http_progressive","container":"mkv"},
        "timeline":{"player_start_seconds":$at.0,"timeline_offset_seconds":0,"can_seek_anywhere":true},"selected_tracks":{"audio":{"id":"","index":0}},"effective_recipe":{"video_codec":"hevc","audio_codec":"eac3","audio_channels":6,"height":2160,"frame_rate":23.976},"claims":{"video":{}},
        "subtitle":{"mode":"off","track_id":"","inventory":[{"track_id":"file:42:subtitle:0","combined_index":0,"source":"embedded","codec":"subrip","language":"en","forced":false,"hearing_impaired":false,"label":"","delivery":"sidecar","url":"/api/v2/stream/s1/subtitles/0.vtt"}]},"decision_reason":"ok","source":{"duration_seconds":2820}}}"""

    private fun answer(x: Asked): Answer {
        calls += x
        hold(x)
        val path = x.path.removePrefix("/api/v2")
        return when {
            path == "/profiles" -> Answer(200, """{"items":[{"id":"dad","name":"Dad","has_pin":false},{"id":"nell","name":"Nell","has_pin":false,"is_child":true}]}""")
            path == Story.CAN -> Answer(200, able)
            path == "/home/sections" -> Answer(200, """{"sections":[]}""")
            path == "/playback/capabilities" -> Answer(200, """{"installation_id":"home-1"}""")
            path.endsWith("/dialogue/lines") -> lines(x)
            path.endsWith("/companion/ask") -> reply(x)
            path.endsWith("/companion/recaps") -> { stands[JSONObject(x.body).getString("kind")] = section("preparing"); Answer(202, """{"state":"preparing","retry_after_seconds":3}""", again = 3) }
            path.endsWith("/companion/earlier") -> Answer(200, """{"items":[]}""")
            path.endsWith("/companion") -> Answer(200, """{"target":{"content_id":"s2e4","file_id":"42","resume_seconds":$at},"chip_hidden":false${stands.entries.joinToString("") { ""","${it.key}":${it.value}""" }}}""")
            path.startsWith("/watch/") -> Answer(200, """{"content_id":"${path.substringAfterLast('/')}",${if (path.endsWith("marsh")) """"type":"movie","title":"North by the Marsh"""" else """"type":"episode","title":"Slack Tide","series_title":"Low Water","series_id":"water","season_number":$series,"episode_number":${if (path.endsWith("e1")) 1 else episode}"""},
                "effective_subtitle_mode":"off","effective_subtitle_language":"en","playback_variants":[{"default_file_id":"42","part_count":1}],"versions":[{"file_id":"42","resolution":"2160p","audio_tracks":[{"codec":"eac3","channels":6,"language":"en","title":""}]}]}""")
            path == "/playback/start" -> Answer(201, decision)
            path.endsWith("/replan") -> Answer(200, decision)
            path.endsWith("/progress") || path == "/playback/s1" -> Answer(200, "{}")
            path.endsWith(".vtt") -> Answer(200, "WEBVTT\n\n00:00.000 --> 40:00.000\nHe told me he\u2019d be here.\n")
            else -> Answer(404, "")
        }
    }

    private fun begin(who: String = "dad", film: String = "s2e4", skin: Skin = Skin.HARBOUR, plays: Boolean = true) {
        Later.start(looper)
        val s = StandIn(on = ::answer).also { silo = it }
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", s.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.home", "home-1").putString("silo.profile", who).putInt("silo.lead", 0).putInt("silo.rewind", 0).putString(Skin.KEY, skin.id).commit()
        Hub.silo.loadProfiles()
        until("signed in") { Hub.silo.profile?.id == who && Hub.prefs.contains("silo.can.$who.at") }
        PlayerActivity.make = { _, picker, overture -> PretendPlayer(picker as PlayerActivity.Picker, overture).also { players += it }.player }
        if (plays) open(film)
    }
    private fun open(film: String = "s2e4") {
        val card = Card("m", CardKind.TITLE, if (film == "marsh") "North by the Marsh" else "Low Water", "Silo", target = film, position = at.toDouble(), silo = SiloFacts(film, if (film == "marsh") "movie" else "episode", if (film == "marsh") "" else "water", "in_progress"))
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }
        p.position = at * 1_000L; p.picture(); rest()
    }

    @After fun close() {
        if (::c.isInitialized) {
            if (!a.isDestroyed) c.pause().stop().destroy()
            // It tells Silo it has stopped in its own time. If that came late, the next test would hear it.
            val tells = PlayerActivity::class.java.getDeclaredField("tells").apply { isAccessible = true }.get(a) as ExecutorService
            until("everything's been said") { tells.isTerminated && Thread.getAllStackTraces().keys.none { it.name == "silo stop" } }
        }
        rest()
        PlayerActivity.make = real
        silo?.close()
        Hub.prefs.edit().clear().commit()
        Kit.dress(false)
        for ((name, v) in listOf("profiles" to emptyList<Profile>(), "profile" to null, "at" to 0L)) Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        File(app.cacheDir, "film").deleteRecursively()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what\n" + calls.joinToString("\n") { "${it.method} ${it.path}?${it.query} ${it.body.take(300)}" } + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").takeLast(20).joinToString("\n", "\n") { it.msg })
    }
    /** Long enough for something to have gone wrong, if it was going to. */
    private fun rest(ms: Long = 400) = repeat(5) { looper.idleFor(Duration.ofMillis(ms / 5)); Thread.sleep(10) }

    private fun key(code: Int, times: Int = 1) = repeat(times) {
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK
    private fun <T : View> find(type: Class<T>, v: View = a.window.decorView): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(type, g.getChildAt(it)) } }
    private val controls get() = find(Controls::class.java)!!
    private val panel get() = find(Panel::class.java)!!
    private val side get() = find(Beside::class.java)!!
    /** OK while watching: once for the controls and once to pause. */
    private fun stopIt() { if (!controls.up) key(ok); key(ok); assertFalse(p.going) }
    private fun <T> own(name: String): T = Beside::class.java.getDeclaredField(name).apply { isAccessible = true }.get(side).let { @Suppress("UNCHECKED_CAST") (it as T) }
    /** What's in the panel: the question as it stands, whatever is said with it, and an answer. */
    private val heard get() = own<String>("heard")
    private val says get() = own<String>("says")
    private val text get() = own<Any>("answer").let { it.javaClass.getDeclaredMethod("getText").apply { isAccessible = true }.invoke(it) as String }
    private val choices get() = own<Any>("answer").let { @Suppress("UNCHECKED_CAST") (it.javaClass.getDeclaredMethod("getChoices").apply { isAccessible = true }.invoke(it) as List<dev.sysmoon.harbour.ui.Choice>) }.map { it.id }
    private val stops get() = own<List<dev.sysmoon.harbour.core.Stop>>("stops")

    /** All of them, from the top. */
    private fun list(): List<String> { if (panel.open) key(back, 2); key(down); assertEquals("menu", panel.kind); key(up, 14); val all = ArrayList<String>(); while (panel.picked!!.id !in all) { all += panel.picked!!.id; key(down) }; return all }
    private fun pick(id: String) { if (!panel.open) key(down); repeat(14) { if (panel.picked?.id == id) return key(ok); key(down) }; throw AssertionError("no $id in the list") }

    private fun asks(end: String) = calls.filter { it.path.endsWith(end) }
    private val reads get() = asks("/dialogue/lines")
    private fun JSONObject.told() = "${getString("file_id")} ${getString("playback_attempt_id")} ${getInt("at_seconds")}"
    private val attempt get() = JSONObject(asks("/playback/start").last().body).getString("playback_attempt_id")

    /** As it would be over a film, which is somewhere by the sea unless there's a better one to be had. */
    private fun shot(name: String) {
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val stage = controls.parent as ViewGroup
        repeat(4) {
            looper.idleFor(Duration.ofMillis(300))
            val canvas = Canvas(b); film(canvas)
            (0 until stage.childCount).map(stage::getChildAt).filter { it is dev.sysmoon.harbour.ui.Layer && it.visibility == View.VISIBLE }.forEach { canvas.saveLayerAlpha(0f, 0f, 1920f, 1080f, (it.alpha * 255).toInt()); it.draw(canvas); canvas.restore() }
        }
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun film(c: Canvas) {
        val own = System.getenv("HARBOUR_SHOW")?.let { File(it, "film.png") }?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        if (own != null) return c.drawBitmap(own, null, RectF(0f, 0f, 1920f, 1080f), Paint(Paint.FILTER_BITMAP_FLAG))
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 1080f, intArrayOf(0xFF2E5A6B.toInt(), 0xFF9DB7B0.toInt(), 0xFF24434C.toInt()), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP) })
        c.drawCircle(560f, 300f, 80f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF6E7C1.toInt() })
        c.drawRect(0f, 640f, 1920f, 1080f, Paint().apply { color = 0xFF1C3A44.toInt() })
    }

    // Speaking.

    private val ear get() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    private fun words(s: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(s)) }
    /** This TV has something to listen with. */
    private fun microphone(allowed: Boolean = true) {
        val by = ComponentName("some.voice", "some.voice.Ear")
        shadowOf(app.packageManager).run { addServiceIfNotPresent(by); addIntentFilterForService(by, IntentFilter(RecognitionService.SERVICE_INTERFACE)) }
        if (allowed) shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }
    /** Android takes a moment to begin, and then has it in pieces. */
    private fun ready() { looper.idle(); ear.triggerOnReadyForSpeech(Bundle()); looper.idle() }
    private fun hears(s: String) { ear.triggerOnPartialResults(words(s)); looper.idle() }
    private fun say(s: String) { ready(); hears(s); ear.triggerOnResults(words(s)); looper.idle() }
    /** Android has asked whether Harbour may listen, and this is what they said. Nothing at all is Back. */
    private fun answers(vararg granted: Int) {
        val asked = shadowOf(a).lastRequestedPermission
        android.app.Activity::class.java.getDeclaredField("mHasCurrentPermissionsRequest").apply { isAccessible = true }.set(a, false)
        if (PackageManager.PERMISSION_GRANTED in granted) shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        a.onRequestPermissionsResult(asked.requestCode, if (granted.isEmpty()) emptyArray() else asked.requestedPermissions, granted); looper.idle()
    }

    // What was just said.

    @Test fun `stopping it says what was just said, for as long as it's stopped`() {
        begin(); rest(); assertTrue("nobody has asked", reads.isEmpty())
        stopIt(); until("the last of it") { controls.said.size == 3 }
        reads.single().let { assertEquals("/api/v2/watch/s2e4/dialogue/lines", it.path); assertEquals("file_id=42&at=${at + 2}", it.query); assertEquals("dad", it.headers["x-profile-id"]) }
        assertEquals("When did you last see him?", controls.said[1]); assertTrue(controls.up)
        key(ok); assertTrue(p.going); assertTrue("on again", controls.said.isEmpty())
        // Every time, and by whatever stopped it.
        p.position += 30_000; key(KeyEvent.KEYCODE_MEDIA_PAUSE); until("again") { controls.said.isNotEmpty() }; assertEquals("file_id=42&at=${at + 32}", reads.last().query)
        key(KeyEvent.KEYCODE_MEDIA_PLAY); p.listeners.toList().forEach { it.onPlayWhenReadyChanged(false, 2) }; until("another app took the sound") { reads.size == 3 && controls.said.isNotEmpty() }
    }

    @Test fun `going back while it's stopped says what was said there`() {
        begin(); stopIt(); until("the last of it") { controls.said.isNotEmpty() }
        key(left); assertEquals("nothing is asked while they choose", 1, reads.size); rest(600); rest(800)
        until("and then it is") { reads.size == 2 && controls.said.isNotEmpty() }; assertEquals("file_id=42&at=${at - 10 + 2}", reads.last().query)
    }

    @Test fun `not while there are subtitles to read, or Next episode is there`() {
        begin(); pick("words"); key(down); assertTrue(panel.picked!!.label, panel.picked!!.label.startsWith("English")); key(ok); rest(); key(back, 2); rest()
        stopIt(); rest(); assertTrue("they had it in front of them", reads.isEmpty()); assertTrue(controls.said.isEmpty())
        // Turned off again while it's stopped, that's when they'd want it.
        pick("words"); key(up, 5); assertEquals("Off", panel.picked!!.label); key(ok); until("it's said") { controls.said.isNotEmpty() }
    }

    @Test fun `while Silo is reading the subtitles it comes when it can`() {
        lines = { if (reads.size < 3) Answer(200, """{"state":"preparing","lines":[]}""") else if (reads.size == 3) Answer(503, "", again = 1) else spoken("There.") }
        begin(); stopIt(); rest(); assertEquals(1, reads.size); assertTrue(controls.said.isEmpty())
        until("it was worth waiting for") { controls.said == listOf("There.") }; assertEquals(4, reads.size)
        // Nobody waits for it once they've gone on.
        lines = { Answer(200, """{"state":"preparing","lines":[]}""") }; key(ok); stopIt(); until("asked") { reads.size == 5 }; key(ok); rest(8_000); assertEquals(5, reads.size); assertTrue(controls.said.isEmpty())
        // And it isn't waited for for ever.
        stopIt(); repeat(100) { rest(1_000) }; val n = reads.size; assertTrue("$n", n in 20..30); rest(10_000); assertEquals(n, reads.size)
    }

    @Test fun `with nothing to go by there's nothing there, and nothing said about it`() {
        for (a in listOf(Answer(200, """{"state":"no_subtitles","lines":[]}"""), Answer(200, """{"state":"failed","lines":[]}"""), Answer(409, ""), Answer(500, ""))) {
            lines = { a }; if (!::c.isInitialized) begin(); val n = reads.size; stopIt(); until("asked") { reads.size == n + 1 }; rest(5_000); assertTrue(controls.said.isEmpty()); assertEquals("once is enough", n + 1, reads.size); key(ok)
        }
    }

    @Test fun `it can be turned off on this TV, here or from a phone`() {
        begin(plays = false); val phone = dev.sysmoon.harbour.setup.SetupActions { true }
        fun shown() = phone.route("/api/state", JSONObject()).getJSONObject("silo").opt("said")
        assertEquals("it's on to begin with", true, shown()); phone.route("/api/direct", JSONObject("""{"said":false}""")); assertEquals(false, shown()); assertFalse(Hub.silo.player.said); phone.route("/api/direct", JSONObject("""{"rewind":5}""")); assertEquals("that was about something else", false, shown())
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup(); looper.idleFor(Duration.ofSeconds(3))
        fun press(code: Int) { val t = android.os.SystemClock.uptimeMillis(); home.get().dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); home.get().dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0)); looper.idleFor(Duration.ofMillis(300)) }
        press(KeyEvent.KEYCODE_MENU); val list = find(dev.sysmoon.harbour.ui.Chooser::class.java, home.get().window.decorView)!!; repeat(14) { if (list.picked?.id != "said") press(down) }
        assertEquals("Just said on the pause screen", list.picked!!.label); assertEquals("Off", list.picked!!.note); press(right); assertEquals("On", list.picked!!.note); assertTrue(Hub.silo.player.said); press(ok); assertEquals("Off", list.picked!!.note); home.pause().stop().destroy()
        open(); stopIt(); rest(); assertTrue(reads.isEmpty()); assertEquals("the rest is still there", listOf("ask", "recap"), list().filter { it in Story.ALL + "recap" })
    }

    @Test fun `with all of it off in Silo, everything is as it was`() {
        able = """{"state":"disabled","allowed":false,"just_said":true,"recaps":true,"ask":true}"""
        begin(); assertEquals("Subtitles, sound and more", controls.below); stopIt(); rest(); assertTrue(reads.isEmpty()); assertTrue(list().none { it == "ask" || it == "recap" }); assertTrue(asks("/companion").isEmpty())
        assertFalse("nothing to turn off either", dev.sysmoon.harbour.setup.SetupActions { true }.route("/api/state", JSONObject()).getJSONObject("silo").has("said"))
    }

    // What there is in the list.

    @Test fun `it's all in the list, but no questions on a child's`() {
        begin(); assertEquals("Ask, subtitles and more", controls.below); val all = list(); assertEquals(all.toString(), listOf("ask", "recap", "words"), all.dropWhile { it != "ask" }.take(3)); key(back); c.pause().stop().destroy()
        begin("nell"); assertTrue(Kit.young); assertEquals("Subtitles, sound and more", controls.below); val hers = list(); assertTrue("ask" !in hers); assertTrue("recap" in hers); key(back)
        stopIt(); until("what was said is for her too") { controls.said.isNotEmpty() }
    }

    @Test fun `there's nothing to catch up on at the very beginning`() {
        at = 30; series = 1; begin(film = "s1e1"); list().let { assertTrue("recap" !in it); assertTrue("they can still ask", "ask" in it) }; key(back)
        p.position = 121_000; assertTrue("now there is", "recap" in list()); key(back); c.pause().stop().destroy()
        begin(film = "marsh"); assertTrue("recap" !in list()); key(back); c.pause().stop().destroy()
        series = 2; begin(); assertTrue("there's everything before it", "recap" in list())
    }

    // What has happened so far.

    @Test fun `what's on comes first, and it reads on from there`() {
        // More than there's room for.
        stands["previously"] = before(9); stands["so_far"] = section("not_started"); episode = 10
        begin(); key(down); pick("recap"); assertTrue(side.open); assertFalse(panel.open); assertFalse("the film waits", p.going); assertFalse("and nothing is over it", controls.up); assertEquals(View.INVISIBLE, find(Lines::class.java)!!.visibility)
        assertEquals(listOf("So far in this episode" to true), stops.map { it.name to it.writing }); assertEquals("up to 21:07", stops[0].upTo)
        until("what Silo has already") { stops.size == 10 }; assertEquals(listOf("So far in this episode", "Episode 9", "Episode 8"), stops.map { it.name }.take(3)); assertTrue(stops[0].writing); assertFalse(stops[1].writing)
        // It's asked for once, as somebody pays for it, and says just where they are.
        until("asked for") { asks("/companion/recaps").isNotEmpty() }; val o = JSONObject(asks("/companion/recaps").single().body); assertEquals("so_far", o.getString("kind")); assertEquals("42 $attempt $at", o.told())
        val said = calls.indexOfFirst { it.path.endsWith("/progress") && JSONObject(it.body).getDouble("position") == at.toDouble() }; assertTrue("Silo knew that first", said in 0 until calls.indexOf(asks("/companion/recaps").single()))
        assertEquals("file_id=42", asks("/companion").first().query.split('&').first { it.startsWith("file_id") }); assertTrue("at=$at" in asks("/companion").first().query.split('&'))
        // Reading what's there already, it stays under their eyes when the rest arrives.
        key(down); val place = own<dev.sysmoon.harbour.ui.Glide>("along").target; assertTrue("$place", place > 0f)
        stands["so_far"] = now; until("written") { !stops[0].writing }; assertEquals(sofar, stops[0].said); assertEquals("up to 21:00", stops[0].upTo); assertEquals(1, asks("/companion/recaps").size)
        assertTrue("further down by what's above it", own<dev.sysmoon.harbour.ui.Glide>("along").target > place)
        val n = asks("/companion").size; rest(8_000); assertEquals("there's no more to come", n, asks("/companion").size)
        key(down, 14); assertFalse(side.more); key(ok); assertFalse(side.open); assertTrue("carry on watching", p.going); assertEquals(View.VISIBLE, find(Lines::class.java)!!.visibility)
    }

    @Test fun `Back leaves everything as it was`() {
        stands["so_far"] = now; begin(); pick("recap"); assertFalse(p.going); key(back); assertFalse(side.open); assertTrue("it was playing", p.going)
        stopIt(); until("the last of it") { controls.said.isNotEmpty() }; pick("recap"); assertTrue(side.open); assertFalse(controls.up); key(back); assertFalse("it was stopped", p.going); assertTrue("with everything up", controls.up); assertTrue(controls.said.isNotEmpty()); assertFalse(a.isFinishing)
    }

    @Test fun `it goes when the film goes on, however that comes about`() {
        stands["so_far"] = now; begin()
        fun on(then: () -> Unit) { pick("recap"); assertTrue(side.open); then(); assertFalse(side.open) }
        on { key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }; assertTrue(p.going)
        on { key(KeyEvent.KEYCODE_MEDIA_REWIND) }; assertTrue("they're choosing where", controls.target != null); rest(900)
        on { p.listeners.toList().forEach { it.onPlayWhenReadyChanged(true, 1) } }
        on { key(KeyEvent.KEYCODE_CAPTIONS) }; assertEquals("words", panel.kind); key(back, 2)
        on { key(KeyEvent.KEYCODE_MENU) }
        pick("recap"); key(left); key(right); assertTrue("not the arrows, that would lose their place", side.open); assertEquals(null, controls.target)
    }

    @Test fun `a film is only itself, and with nothing to say it says why`() {
        stands["so_far"] = now; begin(film = "marsh"); pick("recap"); assertEquals("So far", stops.single().name); until("it's there") { !stops[0].writing }; key(ok); c.pause().stop().destroy()
        stands.clear(); stands["so_far"] = section("empty", ""","reason":"no_subtitles""""); begin(film = "marsh"); pick("recap"); until("it says") { own<String>("why").isNotEmpty() }; assertTrue(own<String>("why").contains("no subtitles")); shot("beside-nothing"); key(ok); assertTrue(p.going)
    }

    // Questions.

    @Test fun `a question out loud is answered from the story so far`() {
        microphone(); val go = CountDownLatch(1); hold = { if (it.path.endsWith("/ask")) go.await() }
        begin(); pick("ask"); assertEquals(Beside.Kind.LISTENING, side.kind); assertFalse("the film waits", p.going); assertFalse(controls.up); assertEquals("One moment", says)
        ready(); assertEquals("Say your question", says); hears("who was the ship"); assertEquals("who was the ship", heard)
        ear.triggerOnResults(words("who was the ship meant to meet")); looper.idle(); assertEquals(Beside.Kind.FINDING, side.kind); assertEquals("Who was the ship meant to meet?", heard)
        until("asked") { asks("/ask").isNotEmpty() }; rest(3_000); assertEquals(Beside.Kind.FINDING, side.kind); go.countDown(); until("answered") { side.kind == Beside.Kind.ANSWER }
        val x = asks("/ask").single(); assertEquals("/api/v2/watch/s2e4/companion/ask", x.path); JSONObject(x.body).let { assertEquals("Who was the ship meant to meet?", it.getString("question")); assertEquals("42 $attempt ${at - 1}", it.told()) }
        assertTrue("Silo knew where they were first", calls.take(calls.indexOf(x)).any { it.path.endsWith("/progress") && JSONObject(it.body).getDouble("position") == at.toDouble() })
        assertTrue(text, text.startsWith("It hasn\u2019t said who yet. The torn page")); assertFalse("[" in text); assertEquals(listOf("play", "ask"), choices); assertEquals("play", side.picked!!.id)
        // Something else, and then back to the film.
        while (side.picked!!.id != "ask") key(down); key(ok); assertEquals(Beside.Kind.LISTENING, side.kind); say("where is Tom"); until("answered") { side.kind == Beside.Kind.ANSWER }; assertEquals("Where is Tom?", JSONObject(asks("/ask").last().body).getString("question"))
        key(ok); assertFalse(side.open); assertTrue(p.going); assertEquals(2, asks("/ask").size)
    }

    @Test fun `it can be typed instead, from what was heard`() {
        microphone(); begin(); pick("ask"); ready(); hears("where is Tim"); val e = ear
        key(ok); assertEquals(Beside.Kind.TYPING, side.kind); assertEquals("where is Tim", heard); assertTrue("it has stopped listening", e.isDestroyed); assertEquals("a", side.key)
        // As far down as it goes is always what sends it, and the microphone is on the line above.
        key(down, 12); assertEquals(Ask.SEND, side.key); key(up); key(right, 2); assertEquals(Finding.SPEAK, side.key); key(ok); assertEquals(Beside.Kind.LISTENING, side.kind); assertNotSame(e, ear); assertEquals("", heard)
        say("where is Tim"); until("answered") { side.kind == Beside.Kind.ANSWER }
    }

    @Test fun `with nothing to listen with it's spelt out`() {
        begin(); stopIt(); pick("ask"); assertEquals(Beside.Kind.TYPING, side.kind); assertEquals("", says); key(ok); assertEquals("a", heard); assertFalse("there's nothing to listen with", Finding.SPEAK in own<dev.sysmoon.harbour.core.Finder>("keys").keys); key(down, 12); assertEquals(Ask.SEND, side.key); key(ok); assertEquals("not enough to go by", Beside.Kind.TYPING, side.kind); assertTrue(says.isNotEmpty()); rest(); assertTrue(asks("/ask").isEmpty())
        // The microphone is how to begin again where there is one. Here there's a key for it.
        key(up); repeat(9) { if (side.key != Finding.CLEAR) key(right) }; assertEquals(Finding.CLEAR, side.key); shot("beside-clear"); key(ok); assertEquals("", heard)
        // From a keyboard, which needn't go near the keys on the screen.
        key(KeyEvent.KEYCODE_DEL); for (k in listOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_A)) key(k)
        assertEquals("who is isla", heard); key(KeyEvent.KEYCODE_ENTER); until("answered") { side.kind == Beside.Kind.ANSWER }; assertEquals("Who is isla?", JSONObject(asks("/ask").single().body).getString("question"))
        // Something else is typed too, as that's what they did last.
        while (side.picked!!.id != "ask") key(down); key(ok); assertEquals(Beside.Kind.TYPING, side.kind); assertEquals("", heard); key(back); assertFalse(side.open); assertFalse("it was stopped", p.going); assertTrue(controls.up)
    }

    @Test fun `nothing heard leaves it to be typed, and says why`() {
        microphone(); begin(); pick("ask"); ready(); ear.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT); looper.idle()
        assertEquals(Beside.Kind.TYPING, side.kind); assertEquals("I didn\u2019t catch that. You can type it instead.", says); key(ok); assertEquals("said once", "", says); key(back); assertTrue(p.going)
    }

    @Test fun `Android asks about the microphone first, and no is an answer`() {
        microphone(allowed = false); begin(); val none = ShadowSpeechRecognizer.getLatestSpeechRecognizer(); pick("ask"); assertEquals(Beside.Kind.LISTENING, side.kind); assertTrue("not before it may", none === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), shadowOf(a).lastRequestedPermission.requestedPermissions.toList())
        answers(PackageManager.PERMISSION_DENIED); assertEquals(Beside.Kind.TYPING, side.kind); assertTrue(says, "microphone is off" in says); key(back); assertTrue(p.going)
        // Some TVs give the question the whole screen, and the film is put away meanwhile.
        fun away(vararg granted: Int) { val n = players.size; pick("ask"); c.pause().stop(); assertFalse(side.open); c.start(); answers(*granted); c.resume(); until("it's back") { players.size > n && p.played.isNotEmpty() }; p.position = at * 1_000L; p.picture() }
        away(); rest(); assertFalse("nobody answered it", side.open); key(KeyEvent.KEYCODE_MEDIA_PLAY)
        away(PackageManager.PERMISSION_DENIED); until("they can type it") { side.kind == Beside.Kind.TYPING }; assertTrue(says, "microphone is off" in says); key(back); assertTrue(p.going)
        away(PackageManager.PERMISSION_GRANTED); until("the question is still to come") { side.kind == Beside.Kind.LISTENING }; assertFalse(p.going); say("where is Tom"); until("answered") { side.kind == Beside.Kind.ANSWER }
        key(back); assertTrue("it was playing when they asked", p.going)
    }

    @Test fun `while Silo reads the subtitles it's asked again, and that costs nothing`() {
        reply = { if (asks("/ask").size < 4) Answer(200, """{"state":"preparing","retry_after_seconds":3}""") else Answer(200, answered) }
        begin(); pick("ask"); type("who"); key(ok); until("said") { "reading the subtitles" in says }; until("answered") { side.kind == Beside.Kind.ANSWER }; assertEquals(4, asks("/ask").size)
        // Not for ever, though.
        reply = { Answer(200, """{"state":"preparing","retry_after_seconds":3}""") }; while (side.picked!!.id != "ask") key(down); key(ok); type("why"); key(ok); repeat(60) { if (side.kind != Beside.Kind.ANSWER) rest(3_000) }; assertEquals(4 + Ask.TIMES, asks("/ask").size); assertEquals("${Ask.STILL}.", text); assertEquals(listOf("again", "play"), choices)
    }
    /** Typed on a keyboard, and ready to send. */
    private fun type(s: String) = s.forEach { key(KeyEvent.keyCodeFromString("KEYCODE_" + it.uppercase())) }

    @Test fun `when it can't be answered it says so, and only tries again if they do`() {
        reply = { Answer(503, "", again = 5) }; begin(); pick("ask"); type("who"); key(ok); until("it says") { side.kind == Beside.Kind.ANSWER }; assertEquals("Silo is busy. Try again in a moment.", text); assertEquals("Who?", own<Any>("answer").let { it.javaClass.getDeclaredMethod("getQuestion").apply { isAccessible = true }.invoke(it) })
        rest(20_000); assertEquals("somebody pays for these", 1, asks("/ask").size); shot("beside-trouble")
        reply = { Answer(200, """{"state":"ready","answer":null,"sources":[],"coverage":{"episodes_total":11,"episodes_read":11}}""") }; assertEquals("again", side.picked!!.id); key(ok); until("tried again") { "doesn\u2019t say" in text }; assertEquals(listOf("play", "ask"), choices)
        reply = { Answer(409, "") }; while (side.picked!!.id != "ask") key(down); key(ok); type("why"); key(ok); until("it's off") { "aren\u2019t turned on" in text }; assertEquals("there's no use trying again", listOf("play"), choices)
    }

    @Test fun `an answer nobody is waiting for any more is dropped`() {
        val go = CountDownLatch(1); hold = { if (it.path.endsWith("/ask")) go.await() }; begin(); pick("ask"); type("who"); key(ok); until("asked") { asks("/ask").isNotEmpty() }
        key(back); assertTrue(p.going); go.countDown(); rest(1_000); assertFalse(side.open); assertTrue(p.going)
        // Nor is it any use to whatever is put on next.
        val again = CountDownLatch(1); hold = { if (it.path.endsWith("/ask")) again.await() }; pick("ask"); type("why"); key(ok); until("asked") { asks("/ask").size == 2 }
        c.newIntent(Hub.silo.player.open(Card("n", CardKind.TITLE, "North by the Marsh", "Silo", target = "marsh", silo = SiloFacts("marsh", "movie", "", "")), Hub.silo.profile!!, true)); assertFalse(side.open); again.countDown(); until("something else is on") { players.size == 2 && p.played.isNotEmpty() }; p.picture(); rest(1_000); assertFalse(side.open)
    }

    @Test fun `a child's film after a grown-up's looks like a child's, and the other way round`() {
        begin(skin = Skin.GALLERY); val nell = Hub.silo.profiles.first { it.child }
        fun next(who: Profile) { c.newIntent(Hub.silo.player.open(Card("n", CardKind.TITLE, "North by the Marsh", "Silo", target = "marsh", silo = SiloFacts("marsh", "movie", "", "")), who, true)); rest() }
        fun colour(type: Class<out View>) = type.getDeclaredField("gold").apply { isAccessible = true }.get(find(type)!!).let { (it as Paint).color }
        val all = listOf(Beside::class.java, Panel::class.java, dev.sysmoon.harbour.play.Bill::class.java, dev.sysmoon.harbour.ui.Curtain::class.java)
        val hers = all.map(::colour); assertEquals(1, hers.toSet().size); next(nell); assertTrue(Kit.young); assertEquals(all.map { Kit.SUN }, all.map(::colour)); assertEquals("Subtitles, sound and more", controls.below)
        next(Hub.silo.profiles.first { !it.child }); assertFalse(Kit.young); assertEquals(hers, all.map(::colour)); until("theirs again") { controls.below == "Ask, subtitles and more" }
    }

    // How it all looks.

    private fun looks(name: String, skin: Skin, who: String = "dad") {
        microphone(); stands["previously"] = before(); stands["so_far"] = now
        begin(who, skin = skin); stopIt(); until("the last of it") { controls.said.isNotEmpty() }; controls.wall = { java.time.ZonedDateTime.of(2026, 12, 30, 20, 46, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }; shot("beside-$name-said")
        key(down); shot("beside-$name-list"); pick("recap"); until("all of it") { stops.size == 4 && stops.none { it.writing } }; shot("beside-$name-recap"); key(down, 9); shot("beside-$name-recap-end"); key(back)
        stands["so_far"] = section("not_started"); pick("recap"); until("some of it") { stops.size == 4 }; shot("beside-$name-recap-writing"); key(back)
        if (who == "nell") return
        pick("ask"); ready(); shot("beside-$name-ready"); ear.triggerOnRmsChanged(7f); hears("Who was the ship meant to meet?"); shot("beside-$name-listening")
        val go = CountDownLatch(1); hold = { if (it.path.endsWith("/ask")) go.await() }; ear.triggerOnResults(words("Who was the ship meant to meet?")); looper.idle(); shot("beside-$name-finding"); go.countDown(); until("answered") { side.kind == Beside.Kind.ANSWER }; shot("beside-$name-answer")
        while (side.picked!!.id != "ask") key(down); key(ok); ready(); hears("What did Tom see at the end of the jetty on the night that the Constance came in"); shot("beside-$name-long"); key(ok); key(down, 2); shot("beside-$name-typing"); key(back)
    }
    @Test fun `in Harbour`() = looks("harbour", Skin.HARBOUR)
    @Test fun `in Focus`() = looks("focus", Skin.FOCUS)
    @Test fun `in Gallery`() = looks("gallery", Skin.GALLERY)
    @Test fun `for a child`() = looks("child", Skin.GALLERY, "nell")
}
