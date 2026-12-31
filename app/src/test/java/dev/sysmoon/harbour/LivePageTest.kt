package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.tv.playlists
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

/** Setting up live TV from a phone, all the way to the cards. Where the channels come from, and what plays, is [SiloLiveTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivePageTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var silo: PretendSilo
    private val phone = Phone { what, ok -> until(what, ok) }
    private val names = listOf("BBC One" to "UK", "ITV1" to "UK", "Channel 4" to "UK", "Film One" to "Films", "Film Two" to "Films", "Sport One" to "Sport")

    @Before fun start() {
        Later.start(looper)
        silo = PretendSilo { _, path, _ -> if (path == "/api/v2/profiles") 200 to """{"items":[{"id":"dad","name":"Dad","is_primary":true},{"id":"nell","name":"Nell","is_child":true},{"id":"sam","name":"Sam","is_child":true}]}""" else null }
        silo.channels = names.mapIndexed { i, (n, g) -> PretendSilo.Channel("${900 + i}", n, "${i + 1}", g) }
        signedIn(silo.url)
        bare()
        OwnTv.asleep = false
        Hub.live.own.start()
        fresh()
        phone.open()
        person("dad")
        until("the channels") { Hub.live.here && tv().getInt("count") == names.size }
    }

    @After fun stop() {
        Hub.live.own.stop()
        signedOut()
        SetupPage.show(false)
        OwnTv.asleep = true
        silo.close()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idle(); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Stage: ${Hub.live.own.stage}. Rows: ${Hub.shelves[Hub.LIVE].map { r -> r.title to r.cards.map { it.title } }}\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(20).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }
    private fun tv(path: String = "", body: JSONObject? = null) = phone.tv(path, body)
    private fun names(channels: List<JSONObject>) = channels.map { it.getString("name") }
    private fun cards() = Hub.live.mine.map { it.title }

    @Test fun `it takes the PIN, and with nobody signed in there's one card, for doing that`() {
        assertEquals(401, phone.ask("/api/tv", with = "").first)
        signedOut(); Hub.live.changed()
        until("one card") { Hub.live.own.stage == Stage.EMPTY && Hub.cards(Hub.LIVE).map { it.id } == listOf(dev.sysmoon.harbour.core.LiveCards.SETUP) }
        assertFalse(Hub.live.here); assertEquals("EMPTY", tv().getString("stage")); assertFalse(tv().getJSONObject("silo").getBoolean("ready"))
    }

    @Test fun `channels are found, starred, ordered and hidden`() {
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
        assertEquals(listOf("UK" to 3, "Films" to 2, "Sport" to 1), tv("/groups").list("groups").map { it.getString("name") to it.getInt("count") }.sortedBy { (n, _) -> listOf("UK", "Films", "Sport").indexOf(n) })
        // Under your own channels, a row for each group there is.
        until("their rows") { Hub.shelves[Hub.LIVE].map { it.title }.let { all -> all.first() == "Your channels" && all.drop(1).toSet() == setOf("UK", "Films") } }
        assertEquals(listOf("BBC One", "ITV1", "Channel 4"), Hub.shelves[Hub.LIVE].first { it.title == "UK" }.cards.map { it.title })
    }

    private fun person(id: String) { Hub.silo.choose(id); until(id) { Hub.silo.profiles.size == 3 && Hub.silo.profile?.id == id } }

    private fun kid(vararg p: Pair<String, Any?>) = tv("/child", of("id" to "nell", *p))
    /** What's on the home screen, by row. */
    private fun rows() = Hub.shelves[Hub.LIVE].associate { r -> r.title to r.cards.filter { it.kind == dev.sysmoon.harbour.core.CardKind.CHANNEL }.map { it.title } }

    @Test fun `a child has the channels a grown-up ticked, and their own favourites among them`() {
            val all = tv("/channels", of("q" to "", "group" to "")).list("channels").associate { it.getString("name") to it.getString("id") }
            for (n in listOf("ITV1", "Film One")) tv("/channel", of("id" to all.getValue(n), "star" to true))
            until("his") { cards().sorted() == listOf("Film One", "ITV1") }
            assertEquals("only the children", listOf("Nell", "Sam"), tv().list("children").map { it.getString("name") })
            assertEquals("that isn\u2019t a child\u2019s profile in Silo any more", phone.ask("/api/tv/child", of("id" to "dad")).let { (code, o) -> assertEquals(400, code); o.getString("error").replaceFirstChar(Char::lowercase) })

            // Everything, until somebody says otherwise, and the same favourites.
            kid().let { k -> assertFalse(k.getBoolean("some")); assertTrue(k.list("lists").all { it.getBoolean("on") }); assertEquals(setOf("ITV1", "Film One"), names(k.list("stars")).toSet()) }
            person("nell"); until("theirs to begin with") { cards().sorted() == listOf("Film One", "ITV1") }
            assertFalse(Hub.live.limited)

            // Only the one list. What isn't in it is nowhere at all.
            val lists = kid().list("lists").associate { it.getString("name") to it.getString("id") }
            assertEquals(setOf("UK", "Films", "Sport"), lists.keys)
            val k = kid("lists" to JSONArray(listOf(lists.getValue("UK"))))
            assertTrue(k.getBoolean("some")); assertEquals(listOf("UK"), k.list("lists").filter { it.getBoolean("on") }.map { it.getString("name") })
            until("the film has gone") { rows() == mapOf("Your channels" to listOf("ITV1"), "UK" to listOf("BBC One", "ITV1", "Channel 4")) }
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
            until("both") { rows()["UK"] == listOf("BBC One", "ITV1") && rows()["Films"] == listOf("Film Two") }
            // A favourite of theirs is nobody else's.
            kid("channel" to all.getValue("Film Two"), "star" to true)
            until("theirs") { rows()["Your channels"]!!.sorted() == listOf("Film Two", "ITV1") }
            kid("order" to JSONArray(listOf("Film Two", "ITV1").map(all::getValue))); until("in that order") { rows()["Your channels"] == listOf("Film Two", "ITV1") }
            asked { t -> t.watched(all.getValue("BBC One")) }; assertEquals(listOf("BBC One"), asked { t -> t.stations("recent") }.map { it.name })
            File("build/screens/tv-child.json").writeText(JSONObject().put("tv", tv()).put("child", kid("q" to "o")).toString(1))

            person("sam"); until("the other has everything still, though no row for a list that isn't for children") { rows().size == 1 && cards().sorted() == listOf("Film One", "ITV1") }
            assertEquals(emptyList<String>(), asked { t -> t.lists().filter { it.id == "recent" }.flatMap { t.stations(it.id) } }.map { it.name })
            person("dad"); until("and so does he") { rows()["Your channels"]?.sorted() == listOf("Film One", "ITV1") && rows()["UK"] == listOf("BBC One", "ITV1", "Channel 4") }
            assertEquals(emptyList<String>(), asked { t -> t.lists().filter { it.id == "recent" }.flatMap { t.stations(it.id) } }.map { it.name })

    }

    @Test fun `what's followed, and how long before it asks`() {
        assertTrue(tv().getJSONObject("football").getBoolean("row"))
        val now = tv("/options", of("idle" to 6, "teams" to JSONArray(listOf("359")), "competitions" to JSONArray(listOf("PREMIER_LEAGUE", "FORMULA_1")), "goals" to true, "matches" to false))
        assertFalse("known at once", now.getJSONObject("football").getBoolean("row"))
        assertEquals(6, now.getJSONObject("options").getInt("idle")); assertEquals("359", now.getJSONObject("football").getJSONArray("teams").getString(0))
        assertEquals(setOf("PREMIER_LEAGUE", "FORMULA_1"), now.getJSONObject("football").list("competitions").filter { it.getBoolean("on") }.map { it.getString("id") }.toSet())
        tv("/options", of("idle" to 4, "matches" to true))
    }

    @Test fun `the TV's own settings say how it is, and change what needs no typing`() {
        Hub.askWho = false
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
            val id = "list:${Hub.live.own.ask { playlists() }.single().id}"
            until("nothing on its way") { !tv().getBoolean("busy") }; key(android.view.KeyEvent.KEYCODE_BACK); ok("live-tv")
            until("how Silo is") { runCatching { note(id).startsWith("6 channels") }.getOrDefault(false) }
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
            // Asking again asks Silo again.
            fun asked() = silo.asked.count { "/tv/channels" in it }
            val before = asked()
            ok("again"); until("asked again") { asked() > before }
            until("and here again") { tv().let { !it.getBoolean("busy") && it.getInt("count") == 6 } }
        } finally { c.pause().stop().destroy() }
    }
}
