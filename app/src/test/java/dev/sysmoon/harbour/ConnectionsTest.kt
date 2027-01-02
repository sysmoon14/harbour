package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.link.SiloLink
import dev.sysmoon.harbour.setup.SetupServer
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
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Set-up from the phone page through to rows and chips, against stand-ins for Home Assistant and Silo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class ConnectionsTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val calls = CopyOnWriteArrayList<String>()
    private val home = PretendHouse().apply {
        put("light.den_lamp", "off", """{"friendly_name":"Den Lamp","supported_color_modes":["brightness"]}""")
        put("cover.garage", "closed", """{"friendly_name":"Garage"}""")
        put("climate.den", "heat", """{"friendly_name":"Den Heating","current_temperature":19.5,"temperature":20,"min_temp":5,"max_temp":30,"target_temp_step":0.5}""")
        put("light.hall", "off", """{"friendly_name":"Hall"}""")
    }
    private var approved = false
    private var goodToken = "access-1"
    /** Silo, or something in front of it, turns everybody away. */
    @Volatile private var turning = false
    private val servers = ArrayList<StandIn>()
    private lateinit var setup: SetupServer
    private var key = ""

    private fun serve(port: Int = 0, on: (Asked) -> Answer) = StandIn(port) { a ->
        calls += "${a.method} ${a.path} ${a.headers["x-profile-id"] ?: "-"} ${a.body}"
        on(a)
    }.also { servers += it }.url

    private fun house() = serve(on = home::answer)

    private fun silo() = serve { x ->
        val auth = x.headers["authorization"]
        when (val path = x.path.removePrefix("/api/v2")) {
            "/system/identity" -> Answer(200, """{"server_id":"srv-1"}""")
            "/auth/device/start" -> Answer(200, """{"device_code":"dev","user_code":"ABCD-1234","verification_uri":"http://silo/link","interval":1,"expires_in":60}""")
            "/auth/device/poll" -> Answer(200, if (approved) """{"status":"approved","tokens":{"access_token":"access-1","refresh_token":"refresh-1","expires_in":60}}""" else """{"status":"pending","poll_after":1}""")
            "/auth/refresh" -> if (turning) Answer(401, "") else if ("refresh-1" in x.body) { goodToken = "access-2"; Answer(200, """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":60}""") } else Answer(401, "")
            else -> when {
                auth != "Bearer $goodToken" -> Answer(401, "")
                path == "/profiles" -> Answer(200, """{"items":[{"id":"p1","name":"Nell","has_pin":false},{"id":"p2","name":"Kids","has_pin":false}]}""")
                path == "/home/sections" -> Answer(200, """{"sections":[{"id":"c","section_type":"continue_watching","title":"Continue","items":[{"content_id":"m1","type":"movie","title":"For ${x.headers["x-profile-id"]}","position_seconds":60,"duration_seconds":600}]},
                    {"id":"r","section_type":"recently_added","title":"New","items":[]}]}""")
                path == "/home/sections/r/items" -> Answer(200, """{"items":[{"content_id":"m2","type":"movie","title":"New film"}]}""")
                else -> Answer(404, "")
            }
        }
    }

    private fun page(path: String, body: JSONObject? = null): Pair<Int, JSONObject> {
        val c = URL("http://127.0.0.1:${SetupServer.PORT}$path").openConnection() as HttpURLConnection
        c.setRequestProperty("X-Key", key); c.readTimeout = 8_000
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
        val code = c.responseCode
        return code to JSONObject((if (code < 400) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) })
    }

    /** Real network threads and the paused main thread, taking turns. */
    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + calls.joinToString("\n"))
    }

    @Before fun open() {
        Later.start(looper)
        // Tests never fetch real backgrounds.
        Hub.prefs.edit().putString("bg.mode", "PLAIN").commit()
        setup = SetupServer(Hub.app).also { it.start() }
        until("page up") { runCatching { page("/api/state").first == 401 }.getOrDefault(false) }
    }

    @After fun close() { setup.stop(); servers.forEach(StandIn::close) }

    private fun unlock() { key = page("/api/unlock", JSONObject().put("pin", setup.pin)).second.getString("key") }

    @Test fun `nothing works without the PIN, and guessing is shut down`() {
        assertEquals(401, page("/api/state").first)
        assertEquals(401, page("/api/house", JSONObject().put("url", "http://x").put("token", "t")).first)
        val bad = if (setup.pin == "0000") "1111" else "0000"
        repeat(5) { assertEquals(401, page("/api/unlock", JSONObject().put("pin", bad)).first) }
        fun right() = page("/api/unlock", JSONObject().put("pin", setup.pin))
        assertEquals("even the right PIN waits", 429, right().first)
        // It's longer every time.
        for ((n, wait) in listOf(1 to "a minute", 2 to "2 minutes", 4 to "4 minutes")) {
            assertEquals("Too many tries. Wait $wait, or scan the code on the TV.", right().second.getString("error"))
            looper.idleFor(Duration.ofSeconds(n * 60L + 1))
            repeat(5) { assertEquals(401, page("/api/unlock", JSONObject().put("pin", bad)).first) }
        }
        assertEquals(429, right().first); looper.idleFor(Duration.ofSeconds(8 * 60 + 1)); assertEquals(200, right().first)
        repeat(5) { page("/api/unlock", JSONObject().put("pin", bad)) }
        assertTrue("whoever got it right starts again", "a minute" in right().second.getString("error"))
    }

    @Test fun `the PIN is only good while it can be read`() {
        setup.stop()
        fun ask(pin: String) = runCatching { page("/api/unlock", JSONObject().put("pin", pin)) }.getOrNull()
        SetupPage.show(true)
        until("open") { ask(SetupPage.pin)?.first == 200 }
        val pin = SetupPage.pin; key = ask(pin)!!.second.getString("key")
        try {
            SetupPage.keep(true); SetupPage.show(false); looper.idle()
            val refused = ask(pin)!!
            assertEquals("a page that's been left on isn't there to be guessed at", 403, refused.first); assertTrue(refused.second.getString("error").startsWith("The PIN only works while it\u2019s on the TV."))
            repeat(9) { assertEquals(403, ask("0000")!!.first) }
            assertEquals("a phone that's already in stays in", 200, page("/api/state").first)
            SetupPage.show(true)
            assertEquals("and none of that counts against whoever is standing at the TV", 200, ask(SetupPage.pin)!!.first)
        } finally { SetupPage.keep(false); SetupPage.show(false); looper.idleFor(Duration.ofSeconds(1)) }
    }

    @Test fun `nothing anybody sends can bring Harbour down`() {
        val died = CopyOnWriteArrayList<Throwable>(); val was = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> died += e }
        /** As it's sent by something that isn't a browser. The first line of the answer. */
        fun send(path: String, body: String) = java.net.Socket("127.0.0.1", SetupServer.PORT).use { s ->
            s.soTimeout = 8_000
            runCatching { s.getOutputStream().run { write("POST $path HTTP/1.1\r\nX-Key: $key\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()); flush() } }
            runCatching { s.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
        }
        try {
            assertTrue(send("/api/unlock", "{\"pin\":" + "[".repeat(900)).startsWith("HTTP/1.1 400"))
            // It's hung up on without being read, so it may not hear why.
            send("/api/unlock", "{\"pin\":" + "[".repeat(60_000)).let { assertTrue(it, it.isEmpty() || it.startsWith("HTTP/1.1 413")) }
            unlock()
            assertTrue(send("/api/room", "{\"chips\":" + "[".repeat(60_000)).startsWith("HTTP/1.1 400"))
            assertTrue(send("/api/tv/restore", "{\"a\":".repeat(400_000)).startsWith("HTTP/1.1 400"))
            assertEquals("still there", 200, page("/api/state").first)
        } finally { Thread.setDefaultUncaughtExceptionHandler(was) }
        assertEquals("$died", 0, died.size)
    }

    @Test fun `the code on the TV goes straight in, and the page can be left on`() {
        setup.stop()
        val address = "http://10.0.0.9:${SetupServer.PORT}"
        fun up() = runCatching { page("/api/state").first }.getOrNull()
        SetupPage.show(true)
        val link = SetupPage.link(address)
        assertTrue("what lets you in comes after the #, which phones don't send", link.startsWith("$address/#")); key = link.substringAfter('#'); assertEquals(32, key.length)
        until("straight in") { up() == 200 }
        assertFalse("the way in is never in an answer", key in page("/api/state").second.toString())
        // Left as it is, it goes when the screen does, and the next code is a new one.
        SetupPage.show(false); until("closed") { up() == null }
        SetupPage.show(true); until("a new way in") { up() == 401 }
        key = SetupPage.link(address).substringAfter('#'); until("in") { up() == 200 }
        // Turned on from the phone, it outlasts the screen, and Harbour itself.
        fun ask(path: String, o: JSONObject): JSONObject { var a: Pair<Int, JSONObject>? = null; kotlin.concurrent.thread { a = page(path, o) }; until(path) { a != null }; assertEquals(200, a!!.first); return a!!.second }
        assertTrue(ask("/api/keep", JSONObject().put("on", true)).getBoolean("kept"))
        SetupPage.show(false); looper.idleFor(Duration.ofSeconds(5)); assertEquals(200, up())
        SetupPage.javaClass.getDeclaredField("server").apply { isAccessible = true }.let { f -> (f.get(SetupPage) as SetupServer).stop(); f.set(SetupPage, null) }
        until("Harbour has gone") { up() == null }
        SetupPage.settle(); until("the phone needn't scan again") { up() == 200 }
        // Turned off again from the phone, it answers first.
        assertFalse(ask("/api/keep", JSONObject().put("on", false)).getBoolean("kept"))
        until("closed for good") { up() == null }; assertNull(Hub.prefs.getString("setup.key", null))
    }

    @Test fun `the page comes up even if the last one is slow to let go`() {
        setup.stop()
        fun up() = runCatching { page("/api/state").first }.getOrNull()
        var last: java.net.ServerSocket? = null
        until("let go") { last = runCatching { java.net.ServerSocket(SetupServer.PORT) }.getOrNull(); last != null }
        setup = SetupServer(Hub.app).also { it.start() }
        Thread.sleep(300); last!!.close()
        until("up") { up() == 401 }
        // Opened and closed in one breath, over and over, it is never left with nobody to close it.
        repeat(20) { setup.stop(); setup = SetupServer(Hub.app).also { s -> s.start() } }
        until("up again") { up() == 401 }
        setup.stop(); until("gone") { up() == null }
    }

    @Test fun `a phone in the middle of asking is told when the page closes`() {
        val waiting = List(8) { java.net.Socket("127.0.0.1", SetupServer.PORT).apply { soTimeout = 5_000 } }
        Thread.sleep(100)
        setup.stop()
        for (s in waiting) s.use { assertEquals("closed, not left hanging", -1, runCatching { it.getInputStream().read() }.getOrElse { e -> if (e is java.net.SocketTimeoutException) 0 else -1 }) }
    }

    @Test fun `only someone already in may send something big`() {
        val big = JSONObject().put("app", "app:x").put("picture", "A".repeat(300_000))
        fun send(path: String) = runCatching { page(path, big).first }.getOrDefault(413)
        assertEquals(413, send("/api/apps/upload"))
        unlock()
        assertEquals("nowhere else", 413, send("/api/room"))
        var got = 0; kotlin.concurrent.thread { got = page("/api/apps/upload", big).first }
        until("read, and then no such app") { got == 400 }
    }

    @Test fun `home assistant from address to a lamp that answers`() {
        unlock()
        val url = house()
        assertTrue("refused" in page("/api/house", JSONObject().put("url", url).put("token", "wrong")).second.getString("error"))
        // Typed as anybody would, without the start of it.
        val found = page("/api/house", JSONObject().put("url", url.removePrefix("http://") + "/").put("token", "ha-token")).second
        assertEquals("""["light.den_lamp","cover.garage"]""", found.getJSONArray("areas").getJSONObject(0).getJSONArray("suggested").toString())
        assertEquals("every room, and things in none", listOf("Den Lamp", "Garage", "Nell's Hall Light", "Pump", "Outside"), found.getJSONArray("items").let { a -> List(a.length()) { a.getJSONArray(it).getString(1) } })
        val screen = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val state = page("/api/room", JSONObject().put("room", "Den").put("chips", JSONArray(listOf("cover.garage", "light.den_lamp", "climate.den")))).second
        assertFalse("the token never goes back to the page", "ha-token" in state.toString())
        until("chips, in the order chosen") { Hub.chips.map { it.label to it.value } == listOf("Garage" to "Closed", "Lamp" to "Off", "Heating" to "19.5\u00b0 now") }

        home.put("light.hall", "on"); home.put("cover.garage", "open", """{"friendly_name":"Garage"}""")
        until("someone else opened it") { Hub.chips[0].value == "Open" }

        Hub.house.press(Hub.chips[1]) { throw AssertionError("failed") }
        assertEquals("on at once, before any answer", "On", Hub.chips[1].value)
        until("the real state") { Hub.chips[1].value == "On, 100%" }

        repeat(3) { Hub.house.turn(Hub.chips[1], -1, {}) { throw AssertionError("failed") } }
        assertEquals("dims under your thumb", "On, 70%", Hub.chips[1].value)
        until("the lamp follows") { home.states["light.den_lamp"]!!.getJSONObject("a").optInt("brightness") == 178 }
        repeat(4) { Hub.house.turn(Hub.chips[2], 1, {}) { throw AssertionError("failed") } }
        assertEquals("22\u00b0", Hub.chips[2].big)
        until("the heating is told") { home.asked.any { it.startsWith("climate.set_temperature") } }
        assertEquals("once, with where you stopped", listOf("22"), home.asked.filter { it.startsWith("climate") }.map { JSONObject(it.substringAfter(' ')).get("temperature").toString().removeSuffix(".0") })
        until("everything settles on what the house says") { looper.idleFor(Duration.ofSeconds(1)); Hub.chips.map { it.value } == listOf("Open", "On, 70%", "19.5\u00b0 now") && Hub.chips[2].big == "22\u00b0" }

        home.broken = true
        var said = false
        Hub.house.press(Hub.chips[1]) { said = true }
        assertEquals("Off", Hub.chips[1].value)
        until("it goes back when nobody answers") { said && Hub.chips[1].value == "On, 70%" }
        screen.pause().stop().destroy()
    }

    @Test fun `a refused token is not tried over and over`() {
        val url = house()
        Hub.prefs.edit().putString("ha.url", url).putString("ha.token", "old").putString("ha.chips", "light.den_lamp").commit()
        Hub.house.restart()
        Hub.house.watch()
        until("it says so") { "Reconnect" in Hub.house.note }
        looper.idleFor(Duration.ofMinutes(5)); Thread.sleep(300)
        assertEquals(1, calls.count { "/api/websocket" in it })
        fun trouble() = SetupActions { true }.route("/api/state", JSONObject()).getJSONObject("house").getString("trouble")
        assertEquals("nor is it called connected", "Needs a new token", trouble())
        // From the phone page, and nothing more to press.
        SetupActions { true }.route("/api/house", JSONObject().put("url", url).put("token", "ha-token"))
        until("the new one works") { Hub.chips.size == 1 }
        assertEquals("", trouble())
        assertTrue("hears nothing it didn't ask for", home.listening == 1)
        Hub.house.unwatch(); looper.idleFor(Duration.ofSeconds(61))
        until("lets go when nobody's looking") { home.put("light.den_lamp", "off"); home.listening == 0 }
        Hub.prefs.edit().remove("ha.url").remove("ha.token").remove("ha.chips").commit(); Hub.house.restart()
    }

    @Test fun `a line that was given up on while connecting doesn't take the new one's place`() {
        Hub.prefs.edit().putString("ha.url", house()).putString("ha.token", "ha-token").putString("ha.chips", "light.den_lamp").putString("ha.weather", "").commit()
        home.slow = 1_500
        Hub.house.restart(); Hub.house.watch()
        until("the first is being put through") { home.slow == 0L }
        Hub.house.restart()
        until("the second is up") { home.listening == 1 }
        // The first comes through at last, and nobody wants it any more.
        repeat(100) { looper.idleFor(Duration.ofMillis(5)); Thread.sleep(20) }
        assertEquals(1, home.listening)
        Hub.house.unwatch(); looper.idleFor(Duration.ofSeconds(61))
        until("nothing is left open") { home.listening == 0 }
        Hub.prefs.edit().remove("ha.url").remove("ha.token").remove("ha.chips").remove("ha.weather").commit(); Hub.house.restart()
    }

    @Test fun `silo sign-in, rows, a new token, and changing profile`() {
        unlock()
        assertEquals("ABCD-1234", page("/api/silo", JSONObject().put("url", silo())).second.getJSONObject("silo").getString("code"))
        approved = true
        until("signed in") { Hub.silo.ready && Hub.silo.profiles.size == 2 }
        until("rows") { onward().singleOrNull()?.title == "For p1" && beyond().flatMap { it.cards }.map { it.title } == listOf("Browse everything", "New film") }
        goodToken = "expired"
        page("/api/profile", JSONObject().put("id", "p2"))
        until("the other profile's rows, after renewing") { onward().singleOrNull()?.title == "For p2" }
        assertEquals("one tab, with what they're part way through first", listOf("Carry on" to "For p2"), Hub.shelves[Hub.LIBRARY].take(1).map { it.title to it.cards.single().title })
        assertEquals("the refresh token is used once", 1, calls.count { it.startsWith("POST /api/v2/auth/refresh") })
        val shown = page("/api/state").second.toString()
        assertFalse("access-" in shown || "refresh-" in shown)
    }

    @Test fun `being turned away once doesn't sign it out, but being turned away for good does`() {
        unlock(); page("/api/silo", JSONObject().put("url", silo())); approved = true
        until("signed in") { Hub.silo.ready && Hub.silo.profiles.size == 2 }
        val asks = Executors.newSingleThreadExecutor()
        /** Everything the home screen asks for at once. */
        fun ask() { repeat(4) { asks.submit { runCatching { Hub.silo.said("/home/sections", "p1", null) } }.get() }; looper.idle() }
        turning = true; goodToken = "expired"
        ask(); assertTrue("once", Hub.silo.ready)
        looper.idleFor(Duration.ofSeconds(5)); ask(); assertTrue("the same once", Hub.silo.ready)
        looper.idleFor(Duration.ofSeconds(30)); ask(); assertTrue("twice", Hub.silo.ready)
        // It was only starting up.
        turning = false; ask(); assertTrue(Hub.silo.ready); assertEquals("access-2", goodToken)
        turning = true; goodToken = "expired"
        repeat(2) { looper.idleFor(Duration.ofSeconds(30)); ask(); assertTrue("from the beginning again", Hub.silo.ready) }
        looper.idleFor(Duration.ofSeconds(30)); ask(); assertFalse(Hub.silo.ready)
        asks.shutdown()
    }

    /** What comes of a sign-in when Silo answers the question of whether it has been approved with each of [said] in turn, and with the last of them from then on. Each takes three seconds of the code's minute. */
    private fun signIn(vararg said: Answer): Pair<String?, Int> {
        var n = 0
        val url = serve { x ->
            when (x.path.removePrefix("/api/v2")) {
                "/system/identity" -> Answer(200, """{"server_id":"srv-1"}""")
                "/auth/device/start" -> Answer(200, """{"device_code":"dev","user_code":"ABCD-1234","interval":0,"expires_in":60}""")
                "/auth/device/poll" -> { org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofSeconds(3)); said[minOf(n++, said.lastIndex)] }
                else -> Answer(503, "")
            }
        }
        val was = SiloLink.PAUSE
        SiloLink.PAUSE = 0
        return try { Hub.silo.finish(Hub.silo.begin(url)) to n } finally { SiloLink.PAUSE = was }
    }

    @Test fun `a sign-in goes on for as long as the code does, whatever Silo says meanwhile`() {
        val yet = Answer(200, """{"status":"pending"}"""); val yes = Answer(200, """{"status":"approved","tokens":{"access_token":"a1","refresh_token":"r1"}}""")
        assertEquals("nobody approved the code in time" to 20, signIn(yet))
        assertEquals("Silo stopped answering" to 20, signIn(yet, Answer(503, "")))
        assertEquals("it wasn't approved" to 2, signIn(yet, Answer(200, """{"status":"denied"}""")))
        assertEquals("Silo turned the code down" to 11, signIn(yet, Answer(404, "")))
        assertFalse(Hub.silo.ready)
        // It restarts, and the proxy in front of it has something to say about that too.
        assertEquals(null to 6, signIn(yet, Answer(502, "<html>"), Answer(404, "page not found"), Answer(200, "<html>"), yet, yes))
        assertTrue("signed in, though it couldn't say who there is yet", Hub.silo.ready); assertEquals("r1", Hub.prefs.getString("silo.refresh", null))
    }

    @Test fun `another Silo is told nothing until somebody has signed in there`() {
        unlock()
        val home = silo(); approved = true
        page("/api/silo", JSONObject().put("url", home)); until("signed in at home") { Hub.silo.ready && onward().singleOrNull()?.title == "For p1" }
        until("it knows what this one can do") { Hub.prefs.getLong("silo.can.p1.at", 0) > 0 }
        Hub.prefs.edit().putStringSet("silo.can.p1", setOf("ratings")).commit()
        var yes = false
        val heard = java.util.concurrent.CopyOnWriteArrayList<String>()
        val other = serve { x ->
            heard += "${x.path.removePrefix("/api/v2")} ${x.headers["authorization"]} ${x.body}"
            when (x.path.removePrefix("/api/v2")) {
                "/system/identity" -> Answer(200, """{"server_id":"srv-2"}""")
                "/auth/device/start" -> Answer(200, """{"device_code":"dev2","user_code":"WXYZ-9876","interval":1,"expires_in":600}""")
                "/auth/device/poll" -> Answer(200, if (yes) """{"status":"approved","tokens":{"access_token":"theirs","refresh_token":"theirs-too"}}""" else """{"status":"pending"}""")
                "/profiles" -> if (x.headers["authorization"] == "Bearer theirs") Answer(200, """{"items":[{"id":"q1","name":"Ada","has_pin":false}]}""") else Answer(401, "")
                else -> Answer(404, "")
            }
        }
        page("/api/silo", JSONObject().put("url", "$other/")).second.getJSONObject("silo").let { assertEquals("WXYZ-9876", it.getString("code")); assertEquals("the page says which it's for", other, it.getString("url")) }
        // Meanwhile it's an ordinary evening at home.
        val before = calls.count { "/home/sections p1" in it }
        Hub.silo.freshen()
        until("home asked again") { calls.count { "/home/sections p1" in it } > before }
        until("and so has the other") { heard.count { it.startsWith("/auth/device/poll") } >= 2 }
        assertEquals(home, Hub.silo.base); assertTrue(Hub.silo.ready); assertTrue(Hub.silo.can("ratings", "p1"))
        assertEquals("$heard", emptyList<String>(), heard.filter { "access-1" in it || "refresh-1" in it || "Bearer" in it })
        yes = true
        until("they've moved") { Hub.silo.profiles.map { it.name } == listOf("Ada") }
        assertEquals(listOf(other, "theirs", "theirs-too"), listOf("silo.url", "silo.access", "silo.refresh").map { Hub.prefs.getString(it, "") })
        assertFalse("it may not be able to", Hub.silo.can("ratings", "p1"))
        assertEquals("and never a word of the old one", emptyList<String>(), heard.filter { "access-1" in it || "refresh-1" in it })
    }

    @Test fun `somebody's rows from last time don't wait for Silo`() {
        unlock(); approved = true
        page("/api/silo", JSONObject().put("url", silo())); until("signed in") { Hub.silo.ready && Hub.silo.profiles.size == 2 }
        fun saved() = Hub.app.filesDir.listFiles()!!.filter { it.name.startsWith("silo-") && it.name.endsWith("-0.json") }.map { it.readText() }
        // The first of them is gone again before anything has come for them.
        val held = java.util.concurrent.CountDownLatch(1)
        repeat(2) { Hub.io.execute { held.await() } }
        Hub.silo.choose("p1"); Hub.silo.choose("p2"); held.countDown()
        until("p2's rows") { onward().singleOrNull()?.title == "For p2" }
        until("both of theirs are kept") { saved().let { all -> listOf("p1", "p2").all { who -> all.any { "For $who" in it } } } }
        Hub.silo.choose("p1"); until("p1's rows") { onward().singleOrNull()?.title == "For p1" }
        // As after a restart, with Silo keeping everyone waiting.
        (Hub.silo.javaClass.getDeclaredField("kept").apply { isAccessible = true }.get(Hub.silo) as HashMap<*, *>).clear()
        val silo = java.util.concurrent.CountDownLatch(1)
        try {
            repeat(2) { Hub.io.execute { silo.await() } }
            Hub.silo.choose("p2")
            assertTrue("nothing of anybody else's", onward().isEmpty())
            until("last time's") { onward().singleOrNull()?.title == "For p2" }
        } finally { silo.countDown() }
    }

    @Test fun `favourites come first, then what plenty of people are watching`() {
        var silent = true
        serve(8765) { x ->
            when (x.path) {
                "/api/favourites" -> Answer(200, """[{"id":"1","name":"BBC One"}]""")
                "/api/favourites/now" -> if (silent) Answer(404, "") else System.currentTimeMillis().let { Answer(200, """[{"id":"1","title":"News","start":${it - 900_000},"stop":${it + 900_000},"next":"Drama","nextStop":${it + 5_400_000}}]""") }
                "/api/popular/now" -> if (silent) Answer(404, "") else System.currentTimeMillis().let { n ->
                    fun on(id: String, title: String) = """{"id":"$id","title":"$title","start":${n - 600_000},"stop":${n + 600_000},"next":null,"nextStop":null}"""
                    Answer(200, """[{"channel":{"id":"7","name":"Sky Sports Main Event","logo":null},"now":${on("7", "Live: Premier League")},"match":"Leeds v Everton","competition":"Premier League"},
                        {"channel":{"id":"1","name":"BBC One","logo":null},"now":${on("1", "News")},"match":null,"competition":null}]""")
                }
                else -> Answer(404, "")
            }
        }
        Hub.live.pretend = Wired { "http://127.0.0.1:8765" }
        Hub.live.changed()
        until("favourites") { Hub.cards(Hub.LIVE).map { it.title } == listOf("TV guide", "BBC One", "Last channel") }
        assertEquals("a channel is worth having with nothing known about it", "" to -1f, Hub.cards(Hub.LIVE)[1].let { it.meta to it.progress })
        silent = false
        looper.idleFor(Duration.ofMinutes(11)); Hub.live.refresh()
        until("what's on") { Hub.cards(Hub.LIVE)[1].meta.startsWith("News") }
        assertEquals(.5f, Hub.cards(Hub.LIVE)[1].progress, .01f)
        assertEquals(listOf("Your channels", "On now for you"), Hub.shelves[Hub.LIVE].map { it.title })
        val (match, one) = Hub.shelves[Hub.LIVE][1].cards
        assertEquals(listOf("Leeds v Everton", "Premier League", "7"), listOf(match.title, match.source, LiveCards.channel(match)))
        assertTrue(match.meta, match.meta.startsWith("Sky Sports Main Event \u00b7 ") && match.meta.endsWith(" left")); assertEquals("Leeds v Everton", match.now)
        assertEquals(listOf("BBC One", LiveCards.SOURCE, "News"), listOf(one.title, one.source, one.now))
        // A child never sees the row, and it's back when they've gone.
        val who = Hub.silo.javaClass.getDeclaredField("profile").apply { isAccessible = true }
        val before = who.get(Hub.silo)
        who.set(Hub.silo, dev.sysmoon.harbour.link.Profile("k", "Kid", pin = false, child = true)); Hub.live.tick()
        assertEquals(listOf(""), Hub.shelves[Hub.LIVE].map { it.title })
        who.set(Hub.silo, before); Hub.live.tick()
        assertEquals(2, Hub.shelves[Hub.LIVE].size)
        Hub.live.pretend = null
    }
}
