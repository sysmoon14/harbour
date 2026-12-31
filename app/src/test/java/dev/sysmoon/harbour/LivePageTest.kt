package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.link.Follow
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.setup.SetupServer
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Setting up live TV from a phone, against a provider with a playlist, all the way to the cards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivePageTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var provider: StandIn
    private var key = ""
    @Volatile private var fetched = 0
    private val list get() = "${provider.url}/get.php?username=ann&password=sesame"
    private val names = listOf("BBC One" to "UK", "ITV1" to "UK", "Channel 4" to "UK", "Film One" to "Films", "Film Two" to "Films", "Sport One" to "Sport")

    @Before fun start() {
        Later.start(looper)
        provider = StandIn { r -> if (r.path == "/get.php") fetched++; if (r.path == "/get.php") Answer(200, "#EXTM3U\n" + names.mapIndexed { i, (n, g) -> "#EXTINF:-1 tvg-id=\"c$i\" group-title=\"$g\",$n\nhttp://tv/live/ann/sesame/${i + 1}.ts" }.joinToString("\n")) else Answer(404) }
        Hub.app.deleteDatabase("tv.db")
        Hub.prefs.edit().clear().commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
        OwnTv.asleep = false
        Hub.live.own.start()
        SetupPage.show(true)
        until("the page") { runCatching { ask("/api/unlock", JSONObject().put("pin", SetupPage.pin)).second.optString("key") }.getOrDefault("").isNotEmpty() }
        key = ask("/api/unlock", JSONObject().put("pin", SetupPage.pin)).second.getString("key")
    }

    @After fun stop() {
        Hub.live.own.stop()
        Hub.prefs.edit().clear().commit()
        SetupPage.show(false)
        OwnTv.asleep = true
        provider.close()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idle(); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Stage: ${Hub.live.own.stage}. Rows: ${Hub.shelves[Hub.LIVE].map { r -> r.title to r.cards.map { it.title } }}\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(20).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }
    private fun ask(path: String, body: JSONObject? = null, headers: Map<String, String> = mapOf("X-Key" to key)): Pair<Int, JSONObject> {
        val c = URL("http://127.0.0.1:${SetupServer.PORT}$path").openConnection() as HttpURLConnection
        headers.forEach(c::setRequestProperty)
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
        val code = c.responseCode
        return code to JSONObject((if (code < 400) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) })
    }
    private fun tv(path: String = "", body: JSONObject? = null): JSONObject = ask("/api/tv$path", body).let { (code, o) -> if (code != 200) throw AssertionError("$path: $o"); o }
    private fun wrong(path: String, body: JSONObject) = ask("/api/tv$path", body).let { (code, o) -> assertEquals(400, code); o.getString("error") }
    private fun of(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }
    private fun JSONObject.list(key: String) = getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }
    private fun names(channels: List<JSONObject>) = channels.map { it.getString("name") }
    private fun cards() = Hub.live.mine.map { it.title }
    private fun added(): JSONObject {
        tv("/source", of("name" to "Mine", "type" to "M3U", "url" to list, "hours" to 24))
        until("the channels") { Hub.live.here && tv().getJSONArray("sources").getJSONObject(0).run { getInt("count") == names.size && !getBoolean("busy") } }
        return tv().list("sources").single()
    }

    @Test fun `a playlist is added, and never says its login again`() {
        until("it has looked") { tv().getString("stage") == "EMPTY" }
        assertEquals("Its address has to start with http:// or https://", wrong("/source", of("name" to "Mine", "type" to "M3U", "url" to "ftp://x")))
        val s = added()
        assertEquals("", s.getString("url")); assertTrue(s.getBoolean("kept"))
        assertFalse("sesame" in tv().toString())
        // Changing its name, with the link left empty, leaves the link alone and downloads nothing.
        tv("/source", of("id" to s.getLong("id"), "name" to "Ours", "type" to "M3U", "url" to "", "epgUrl" to "", "hours" to 24))
        tv().list("sources").single().let { assertEquals("Ours", it.getString("name")); assertTrue(it.getBoolean("kept")); assertEquals(names.size, it.getInt("count")) }
        assertTrue("that takes the PIN", ask("/api/tv", headers = emptyMap()).first == 401)
        File("build/screens").mkdirs()
        // What the page is drawn from when it's looked at: see the scratch copy of it.
        File("build/screens/tv.json").writeText(JSONObject().put("tv", tv()).put("groups", tv("/groups")).put("channels", tv("/channels", of("q" to "", "group" to ""))).put("lists", tv("/lists")).toString(1))
        tv("/source/remove", of("id" to s.getLong("id")))
        until("one card, for setting it up") { Hub.live.own.stage == Stage.EMPTY && Hub.cards(Hub.LIVE).size == 1 }
    }

    @Test fun `channels are found, starred, ordered and hidden`() {
        added()
        assertEquals(6, tv("/channels", of("q" to "", "group" to "")).getInt("total"))
        val films = tv("/channels", of("q" to "film", "group" to "")).list("channels")
        assertEquals(listOf("Film One", "Film Two"), names(films))
        val sport = tv("/channels", of("q" to "", "group" to "Sport")).list("channels").single()
        for (c in films + sport) tv("/channel", of("id" to c.getString("id"), "star" to true))
        until("the cards") { cards().sorted() == listOf("Film One", "Film Two", "Sport One") }
        tv("/order", of("ids" to JSONArray(listOf(sport, films[1], films[0]).map { it.getString("id") })))
        until("in that order") { cards() == listOf("Sport One", "Film Two", "Film One") }
        assertTrue(tv("/channel", of("id" to sport.getString("id"), "hide" to true)).getJSONObject("channel").getBoolean("hide"))
        until("gone from the screen") { cards() == listOf("Film Two", "Film One") }
        assertEquals(listOf("Sport One"), names(tv().list("hidden")))
        // Only some groups. The others are nowhere.
        val g = tv("/groups")
        assertEquals(listOf("UK" to 3, "Films" to 2, "Sport" to 1), g.list("groups").map { it.getString("name") to it.getInt("count") })
        tv("/groups", of("use" to JSONArray(listOf("UK")), "own" to JSONArray()))
        assertEquals(listOf(true, false, false), tv("/groups").list("groups").map { it.getBoolean("use") })
        until("the films are gone too") { Hub.live.changed(); cards().isEmpty() }
        // Under your own channels, a row for each group there is.
        until("their rows") { Hub.shelves[Hub.LIVE].map { it.title } == listOf("Your channels", "UK") }
        assertEquals(listOf("BBC One", "ITV1", "Channel 4"), Hub.shelves[Hub.LIVE][1].cards.map { it.title })
        // But a provider's own lists have everything in them.
        val raw = tv("/lists").list("lists").first { it.getString("name") == "Films" }
        assertEquals(listOf("Film One", "Film Two"), names(tv("/lists", of("list" to raw.getString("id"))).list("streams")))
    }

    /** Who there is in Silo, and which of them is watching. Null is nobody signed in. */
    private fun person(id: String?) {
        val all = if (id == null) emptyList() else listOf(dev.sysmoon.harbour.link.Profile("dad", "Dad", false), dev.sysmoon.harbour.link.Profile("nell", "Nell", false, child = true), dev.sysmoon.harbour.link.Profile("sam", "Sam", false, child = true))
        Hub.prefs.edit().putString("silo.refresh", if (id == null) null else "r").putString("silo.profile", id).commit()
        fun set(name: String, v: Any?) = Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        set("profiles", all); set("profile", all.firstOrNull { it.id == id })
        Hub.live.refresh()
    }

    private fun kid(vararg p: Pair<String, Any?>) = tv("/child", of("id" to "nell", *p))
    /** What's on the home screen, by row. */
    private fun rows() = Hub.shelves[Hub.LIVE].associate { r -> r.title to r.cards.filter { it.kind == dev.sysmoon.harbour.core.CardKind.CHANNEL }.map { it.title } }

    @Test fun `a child has the channels a grown-up ticked, and their own favourites among them`() {
        added(); person("dad")
        // Which groups are used is remembered from one test to the next.
        tv("/groups", of("use" to JSONArray(listOf("UK", "Films", "Sport")), "own" to JSONArray()))
        try {
            val all = tv("/channels", of("q" to "", "group" to "")).list("channels").associate { it.getString("name") to it.getString("id") }
            for (n in listOf("ITV1", "Film One")) tv("/channel", of("id" to all.getValue(n), "star" to true))
            until("his") { cards().sorted() == listOf("Film One", "ITV1") }
            assertEquals("only the children", listOf("Nell", "Sam"), tv().list("children").map { it.getString("name") })
            assertEquals("that isn\u2019t a child\u2019s profile in Silo any more", ask("/api/tv/child", of("id" to "dad")).let { (code, o) -> assertEquals(400, code); o.getString("error").replaceFirstChar(Char::lowercase) })

            // Everything, until somebody says otherwise, and the same favourites.
            kid().let { k -> assertFalse(k.getBoolean("some")); assertTrue(k.list("lists").all { it.getBoolean("on") }); assertEquals(setOf("ITV1", "Film One"), names(k.list("stars")).toSet()) }
            person("nell"); until("theirs to begin with") { cards().sorted() == listOf("Film One", "ITV1") }
            assertFalse(Hub.live.limited)

            // Only the one list. What isn't in it is nowhere at all.
            val lists = kid().list("lists").associate { it.getString("name") to it.getString("id") }
            assertEquals(setOf("UK", "Films", "Sport"), lists.keys)
            val k = kid("lists" to JSONArray(listOf(lists.getValue("UK"))))
            assertTrue(k.getBoolean("some")); assertEquals(listOf("UK"), k.list("lists").filter { it.getBoolean("on") }.map { it.getString("name") })
            until("the film has gone") { rows() == mapOf("Your channels" to listOf("ITV1"), "UK" to listOf("ITV1", "BBC One", "Channel 4")) }
            assertTrue(Hub.live.limited)
            fun <T> asked(what: (dev.sysmoon.harbour.link.Telly) -> T): T { var got: T? = null; var done = false; Hub.live.ask("a test", what) { got = it; done = true }; until("answered") { done }; @Suppress("UNCHECKED_CAST") return got as T }
            assertEquals("nor by name", emptyList<String>(), asked { t -> t.named("film") }.map { it.title })
            assertEquals(listOf("ITV1"), asked { t -> t.named("itv") }.map { it.title })
            assertEquals("nor in the guide", listOf("BBC One", "Channel 4", "ITV1"), asked { t -> t.lists().filter { it.id != "recent" }.flatMap { t.stations(it.id) } }.map { it.name }.distinct().sorted())
            assertEquals("nor among a provider's own lists", emptyList<Any>(), asked { t -> t.sources() })
            assertNull(asked { t -> t.channel(all.getValue("Film One")) })
            assertEquals("and it won't play for anybody who knows what it's called", dev.sysmoon.harbour.core.Snag.NONE, asked { t -> t.stream(all.getValue("Film One"), emptyList(), true, null) }.second)
            assertNotNull(asked { t -> t.stream(all.getValue("ITV1"), emptyList(), true, null) }.first)

            // One from somewhere else, and one of these that isn't for them.
            assertEquals(listOf("Film One", "Film Two"), names(kid("q" to "film").list("found"))); assertTrue(kid("q" to "film").list("found").none { it.getBoolean("has") })
            kid("channel" to all.getValue("Film Two"), "allow" to true); kid("channel" to all.getValue("Channel 4"), "allow" to false)
            kid().let { assertEquals(setOf("Film Two", "Channel 4"), names(it.list("own")).toSet()) }
            until("both") { rows()["UK"] == listOf("ITV1", "BBC One") && rows()["Films"] == listOf("Film Two") }
            // A favourite of theirs is nobody else's.
            kid("channel" to all.getValue("Film Two"), "star" to true)
            until("theirs") { rows()["Your channels"]!!.sorted() == listOf("Film Two", "ITV1") }
            kid("order" to JSONArray(listOf("Film Two", "ITV1").map(all::getValue))); until("in that order") { rows()["Your channels"] == listOf("Film Two", "ITV1") }
            asked { t -> t.watched(all.getValue("BBC One")) }; assertEquals(listOf("BBC One"), asked { t -> t.stations("recent") }.map { it.name })
            File("build/screens/tv-child.json").writeText(JSONObject().put("tv", tv()).put("child", kid("q" to "o")).toString(1))

            person("sam"); until("the other has everything still, though no row for a list that isn't for children") { rows().size == 1 && cards().sorted() == listOf("Film One", "ITV1") }
            assertEquals(emptyList<String>(), asked { t -> t.lists().filter { it.id == "recent" }.flatMap { t.stations(it.id) } }.map { it.name })
            person("dad"); until("and so does he") { rows()["Your channels"]?.sorted() == listOf("Film One", "ITV1") && rows()["UK"] == listOf("ITV1", "BBC One", "Channel 4") }
            assertEquals(emptyList<String>(), asked { t -> t.lists().filter { it.id == "recent" }.flatMap { t.stations(it.id) } }.map { it.name })

            // It's all in a backup, and comes back from one.
            val file = tv("/backup", of("logins" to true))
            kid("lists" to JSONObject.NULL, "channel" to all.getValue("Film Two"), "allow" to JSONObject.NULL); assertFalse(kid().getBoolean("some"))
            tv("/restore", of("setup" to file))
            until("as it was") { kid().let { x -> x.getBoolean("some") && x.list("lists").filter { it.getBoolean("on") }.map { it.getString("name") } == listOf("UK") && names(x.list("own")).toSet() == setOf("Film Two", "Channel 4") } }
        } finally { person(null) }
    }

    @Test fun `a backup without logins asks for them, and one with them doesn't`() {
        added()
        val star = tv("/channels", of("q" to "channel 4", "group" to "")).list("channels").single().getString("id")
        tv("/channel", of("id" to star, "star" to true))
        assertTrue(tv().getJSONObject("football").getBoolean("row"))
        tv("/options", of("idle" to 6, "teams" to JSONArray(listOf("359")), "goals" to true, "matches" to false)).let { assertFalse("known at once", it.getJSONObject("football").getBoolean("row")) }
        val plain = tv("/backup", of("logins" to false)); val full = tv("/backup", of("logins" to true))
        assertFalse("sesame" in plain.toString()); assertTrue("sesame" in full.toString())
        tv("/source/remove", of("id" to tv().list("sources").single().getLong("id")))
        until("nothing") { Hub.live.own.stage == Stage.EMPTY }
        assertTrue(tv("/restore", of("setup" to plain)).getString("did"), "Enter the link or login for Mine" in tv("/restore", of("setup" to plain)).getString("did"))
        assertTrue(tv().list("sources").single().getBoolean("needs"))
        tv("/restore", of("setup" to full))
        until("back, with its star") { cards() == listOf("Channel 4") }
        tv().let { assertEquals(6, it.getJSONObject("options").getInt("idle")); assertEquals("359", it.getJSONObject("football").getJSONArray("teams").getString(0)) }
        assertTrue("one from before it said which kind it is", "One playlist is set up here" in tv("/restore", of("setup" to JSONObject(full.toString()).apply { remove("version") })).getString("did"))
        assertEquals("That isn\u2019t a backup of live TV", wrong("/restore", of("setup" to of("a" to 1))))
    }

    @Test fun `the TV's own settings say how it is, and change what needs no typing`() {
        added()
        val c = org.robolectric.Robolectric.buildActivity(HomeActivity::class.java).setup()
        try {
            val a = c.get()
            fun <T : android.view.View> seek(v: android.view.View, type: Class<T>): T? = if (type.isInstance(v)) type.cast(v) else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { seek(g.getChildAt(it), type) } }
            val list = seek(a.window.decorView, dev.sysmoon.harbour.ui.Chooser::class.java)!!
            fun key(code: Int) { val t = android.os.SystemClock.uptimeMillis(); a.dispatchKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0)); a.dispatchKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0)); looper.idle() }
            fun to(id: String) { for (way in listOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN)) repeat(12) { if (list.picked?.id != id) key(way) }; assertEquals(id, list.picked?.id) }
            fun ok(id: String) { to(id); key(android.view.KeyEvent.KEYCODE_DPAD_CENTER) }
            fun note(id: String): String { to(id); return list.picked!!.note }
            looper.idleFor(java.time.Duration.ofSeconds(1))
            val hidden = tv("/channels", of("q" to "itv1", "group" to "")).list("channels").single().getString("id")
            tv("/channel", of("id" to hidden, "hide" to true))
            key(android.view.KeyEvent.KEYCODE_MENU)
            ok("live-tv")
            val id = "list:${tv().list("sources").single().getLong("id")}"
            until("how the playlist is") { runCatching { note(id).startsWith("6 channels, ") }.getOrDefault(false) }
            // How long before it asks, saved at each press.
            assertEquals("After 4 hours", note("idle"))
            ok("idle"); assertEquals("After 6 hours", list.picked!!.note)
            until("saved") { tv().getJSONObject("options").getInt("idle") == 6 }
            key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals("Never", list.picked!!.note)
            key(android.view.KeyEvent.KEYCODE_DPAD_LEFT); assertEquals("After 8 hours", list.picked!!.note); key(android.view.KeyEvent.KEYCODE_DPAD_LEFT); assertEquals("After 6 hours", list.picked!!.note)
            until("saved again") { tv().getJSONObject("options").getInt("idle") == 6 }
            // A hidden channel comes back at the press.
            ok("hidden"); assertEquals("ITV1", list.picked!!.label)
            key(android.view.KeyEvent.KEYCODE_DPAD_CENTER); assertEquals("Nothing is hidden", list.picked!!.label)
            until("it's back") { tv().list("hidden").isEmpty() }
            key(android.view.KeyEvent.KEYCODE_BACK)
            ok("bells"); assertEquals("No reminders are set", list.picked!!.label)
            key(android.view.KeyEvent.KEYCODE_BACK); assertEquals("back where it was opened from", "bells", list.picked!!.id)
            // Downloading again asks the provider again.
            val before = fetched
            ok("again"); until("asked again") { fetched > before }
            until("and here again") { tv().list("sources").single().let { !it.getBoolean("busy") && it.getInt("count") == 6 } }
        } finally { c.pause().stop().destroy() }
    }

    @Test fun `live TV goes through the VPN in Harbour channels, or not at all`() {
        val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        var on = true
        val door = PretendDoor { path, body ->
            said += path
            when (path) {
                "/api/unlock" -> if (JSONObject(body).getString("pin") == "2468") 200 to """{"key":"k"}""" else 401 to """{"error":"That isn't the PIN"}"""
                "/api/welcome" -> if (on) 200 to """{"pass":"sesame"}""" else 400 to """{"error":"Turn on the VPN on the page of Harbour channels first"}"""
                "/api/way as sesame" -> 200 to """{"on":true,"up":$on,"place":${if (on) "\"UK London\"" else "null"},"trouble":${if (on) "null" else "\"PIA isn't answering\""}}"""
                "/api/way/leave as sesame" -> 200 to "{}"
                else -> null
            }
        }
        val at = "127.0.0.1:${door.port}"
        try {
            assertEquals("That isn\u2019t the PIN for Harbour channels. It\u2019s in the container\u2019s log, unless you set your own.", wrong("/vpn", of("url" to at, "pin" to "1111")))
            assertEquals("Harbour channels didn\u2019t answer there", wrong("/vpn", of("url" to "127.0.0.1:9", "pin" to "2468")))
            on = false
            assertEquals("Turn on the VPN on the page of Harbour channels first", wrong("/vpn", of("url" to at, "pin" to "2468")))
            assertEquals("", tv().getString("vpn"))
            on = true
            val now = tv("/vpn", of("url" to " http://$at/ ", "pin" to "2468"))
            assertEquals("http://$at", now.getString("vpn"))
            assertEquals("UK London", now.getJSONObject("way").getString("place"))
            assertFalse("What it says to be let through", "sesame" in now.toString())

            // The provider has a name that only means anything at the other end.
            tv("/source", of("name" to "Mine", "type" to "M3U", "url" to list.replace("127.0.0.1", "tv.example"), "hours" to 24))
            until("the channels") { Hub.live.here && tv().list("sources").single().getInt("count") == names.size }
            assertEquals(setOf("tv.example"), door.asked.map { it.substringBefore(':') }.toSet())
            // So may what its guide says a programme looks like.
            fun seen(scene: String) = Hub.main.post { Hub.art.shot(dev.sysmoon.harbour.core.Card("live:scene", dev.sysmoon.harbour.core.CardKind.CHANNEL, "ITV1", "", scene = scene), dev.sysmoon.harbour.ui.Cut.SMALL) }
            seen(list.substringBeforeLast('/').replace("127.0.0.1", "pictures.example") + "/on.jpg")
            until("its picture is asked for") { door.asked.any { it.startsWith("pictures.example:") } }
            assertEquals("The BBC's and Sky's own go straight there", listOf(true, true, false, false), listOf("https://ichef.bbci.co.uk/images/ic/640x360/p0.jpg", "https://images.metadata.sky.com/pd-image/1/16-9/640", "http://sky.com.example/1.jpg", "http://notsky.com/1.jpg").map { dev.sysmoon.harbour.link.Art.theirs(it) })

            on = false
            door.says = "503 No VPN"
            val had = fetched
            assertEquals("PIA isn't answering", tv("/vpn").getJSONObject("way").getString("trouble"))
            tv("/source/refresh", of())
            until("it says why") { tv().list("sources").single().optString("error").contains("VPN") }
            assertEquals("Nothing goes without it", had, fetched)

            tv("/vpn", of("stop" to true))
            assertEquals("", tv().getString("vpn"))
            assertTrue("/api/way/leave as sesame" in said)
        } finally { door.close() }
    }

    @Test fun `another TV is let in by the PIN, and gets everything by what it was given`() {
        added()
        assertEquals(401, ask("/api/tv/copy", headers = mapOf("X-Follow" to "guess")).first)
        val met = tv("/meet", of("name" to "Kitchen"))
        assertEquals(1, met.getInt("playlists"))
        val mine = mapOf("X-Follow" to met.getString("token"))
        assertTrue("sesame" in ask("/api/tv/copy", headers = mine).second.toString())
        assertEquals(listOf("Kitchen"), tv().getJSONObject("follow").list("followers").map { it.getString("name") })
        // With the page closed, that is all there is to be had.
        SetupPage.show(false)
        until("only the copy") { runCatching { ask("/api/tv").first == 401 && ask("/api/tv/copy", headers = mine).first == 200 }.getOrDefault(false) }
        assertEquals("nobody gets in with a PIN", 401, ask("/api/unlock", of("pin" to "")).first)
        val id = Follow.followers.single().id
        SetupPage.show(true)
        until("open again") { runCatching { ask("/api/unlock", of("pin" to SetupPage.pin)).first == 200 }.getOrDefault(false) }
        key = ask("/api/unlock", of("pin" to SetupPage.pin)).second.getString("key")
        tv("/followers", of("remove" to id))
        assertEquals(401, ask("/api/tv/copy", headers = mine).first)
    }

    @Test fun `it follows another TV, and does as it does`() {
        // The other TV: what it would answer.
        added()
        val star = tv("/channels", of("q" to "itv1", "group" to "")).list("channels").single().getString("id")
        tv("/channel", of("id" to star, "star" to true))
        var there = tv("/backup", of("logins" to true)).put("from", "Den")
        var alive = true
        val den = StandIn(host = "127.0.0.2") { r ->
            if (!alive) Answer(503) else when (r.path) {
                "/api/unlock" -> when (JSONObject(r.body).getString("pin")) { "1234" -> Answer(200, """{"key":"k"}"""); "42" -> Answer(429, "{}"); "43" -> Answer(403, "{}"); else -> Answer(401, "{}") }
                "/api/tv/meet" -> if (r.headers["x-key"] == "k") Answer(200, """{"token":"t","name":"Den","playlists":1}""") else Answer(401, "{}")
                "/api/tv/copy" -> if (r.headers["x-follow"] == "t") Answer(200, there.toString()) else Answer(401, "{}")
                else -> Answer(404)
            }
        }
        try {
            tv("/channel", of("id" to star, "star" to false))
            until("no star here") { tv().list("mine").isEmpty() }
            assertEquals("That\u2019s this TV. Enter the address that\u2019s on the other one.", wrong("/follow", of("url" to "127.0.0.1:1", "pin" to "1234")))
            val url = den.url
            assertEquals("That isn\u2019t the PIN on the other TV", wrong("/follow", of("url" to url, "pin" to "9")))
            assertEquals("The other TV has had too many wrong PINs. Wait a few minutes, then try again.", wrong("/follow", of("url" to url, "pin" to "42")))
            assertTrue(wrong("/follow", of("url" to url, "pin" to "43")).startsWith("The PIN only works while it\u2019s on the other TV."))
            val s = tv("/follow", of("url" to url, "pin" to "1234"))
            assertEquals("Den", s.getJSONObject("follow").getString("name")); assertEquals("", s.getJSONObject("follow").getString("trouble"))
            until("its star is here") { names(tv().list("mine")) == listOf("ITV1") }
            // Nothing has changed there, so what's changed here since stays.
            tv("/channel", of("id" to star, "star" to false)); tv("/follow", of("now" to true)); assertTrue(tv().list("mine").isEmpty())
            there = JSONObject(there.toString()).apply { getJSONObject("settings").put("idleStopHours", 8) }
            tv("/follow", of("now" to true))
            until("as it is there") { names(tv().list("mine")) == listOf("ITV1") }
            assertEquals(8, tv().getJSONObject("options").getInt("idle"))
            alive = false
            assertEquals("Den isn\u2019t answering", tv("/follow", of("now" to true)).getJSONObject("follow").getString("trouble"))
            assertEquals("and everything stays", listOf("ITV1"), names(tv().list("mine")))
            tv("/follow", of("stop" to true)); assertEquals("", tv().getJSONObject("follow").getString("name"))
            // Back to before it followed anyone.
            tv("/undo", of()); until("no star again") { tv().list("mine").isEmpty() }
        } finally { den.close() }
    }
}
