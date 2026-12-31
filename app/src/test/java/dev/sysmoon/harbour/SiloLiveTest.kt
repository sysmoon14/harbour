package dev.sysmoon.harbour

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.link.Way
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.setup.SetupServer
import dev.sysmoon.harbour.tv.Lists
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.Stars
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList
import java.lang.reflect.Proxy
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Live TV that comes from Silo, all the way from a press on the phone's page to a picture. What Harbour channels adds to it is tested with the real one, next to that. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiloLiveTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var provider: StandIn
    private lateinit var silo: PretendSilo
    private var door: PretendDoor? = null
    private var key = ""
    private var fetched = 0
    private val people = """{"items":[{"id":"dad","name":"Dad","is_primary":true},{"id":"mum","name":"Mum","has_pin":true},{"id":"nelly","name":"Nell","is_child":true}]}"""

    @Before fun start() {
        Later.start(looper)
        provider = StandIn { r -> if (r.path == "/get.php") { fetched++; Answer(200, "#EXTM3U\n" + listOf("BBC One", "ITV1", "Film One").mapIndexed { i, n -> "#EXTINF:-1 tvg-id=\"c$i\" group-title=\"UK\",$n\nhttp://tv/live/ann/sesame/${i + 1}.ts" }.joinToString("\n")) } else Answer(404) }
        silo = PretendSilo { _, path, body ->
            when {
                path == "/api/v2/profiles" -> 200 to people
                path == "/api/v2/profiles/mum/verify-pin" -> 200 to """{"valid":${"1234" in body},"profile_token":"proof"}"""
                else -> null
            }
        }
        silo.channels = listOf(PretendSilo.Channel("900", "BBC One", "101", "Entertainment"), PretendSilo.Channel("901", "ITV1", "103", "Entertainment"), PretendSilo.Channel("902", "Sky News", "501", "News"))
        silo.only["nelly"] = emptySet()
        silo.favourites["dad"] = mutableSetOf("902")
        for (db in listOf("tv.db", "silo.db")) Hub.app.deleteDatabase(db)
        Hub.prefs.edit().clear().putString("silo.url", silo.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.profile", "dad").commit()
        bare()
        OwnTv.asleep = false
        Hub.live.own.start()
        // What each person's favourites were is remembered from one test to the next.
        Hub.live.own.ask { settings.editStars { Stars() } }
        SetupPage.show(true)
        until("the page") { runCatching { ask("/api/unlock", JSONObject().put("pin", SetupPage.pin)).second.optString("key") }.getOrDefault("").isNotEmpty() }
        key = ask("/api/unlock", JSONObject().put("pin", SetupPage.pin)).second.getString("key")
        Hub.silo.choose("dad")
        until("who there is") { Hub.silo.profiles.size == 3 && Hub.silo.profile?.id == "dad" }
    }

    @After fun stop() {
        player?.let { p -> val done = java.util.concurrent.CountDownLatch(1); p.release { done.countDown() }; until("let go") { done.count == 0L } }
        Hub.live.own.stop()
        Hub.prefs.edit().clear().commit()
        fun set(name: String, v: Any?) = Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
        set("profiles", emptyList<Any>()); set("profile", null)
        SetupPage.show(false)
        OwnTv.asleep = true
        provider.close(); silo.close(); door?.close()
        ShadowMediaCodecList.reset(); ShadowMediaCodec.clearCodecs(); MediaCodecUtil.clearDecoderInfoCache()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(20)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Stage: ${Hub.live.own.stage}, ${Hub.live.why}. Cards: ${cards()}\n${silo.asked.takeLast(12).joinToString("\n")}\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(12).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }
    private fun ask(path: String, body: JSONObject? = null): Pair<Int, JSONObject> {
        val c = URL("http://127.0.0.1:${SetupServer.PORT}$path").openConnection() as HttpURLConnection
        c.setRequestProperty("X-Key", key)
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
        val code = c.responseCode
        return code to JSONObject((if (code < 400) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) })
    }
    private fun tv(path: String = "", body: JSONObject? = null): JSONObject = ask("/api/tv$path", body).let { (code, o) -> if (code != 200) throw AssertionError("$path: $o"); o }
    private fun wrong(path: String, body: JSONObject) = ask("/api/tv$path", body).let { (code, o) -> assertEquals("$path: $o", 400, code); o.getString("error") }
    private fun of(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }
    private fun JSONObject.list(key: String) = getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }
    private fun cards() = Hub.live.mine.filter { it.kind == CardKind.CHANNEL }.map { it.title }
    private fun <T> asked(what: (dev.sysmoon.harbour.link.Telly) -> T): T { var got: T? = null; var done = false; Hub.live.ask("a test", what) { got = it; done = true }; until("answered") { done }; @Suppress("UNCHECKED_CAST") return got as T }
    private fun added() {
        tv("/source", of("name" to "Mine", "type" to "M3U", "url" to "${provider.url}/get.php?username=ann&password=sesame", "hours" to 24))
        until("the channels") { Hub.live.here && tv().list("sources").single().run { getInt("count") == 3 && !getBoolean("busy") } }
    }
    private fun switched() { tv("/silo", of("on" to true)); until("Silo's channels") { Hub.live.own.fromSilo && Hub.live.here && cards().isNotEmpty() } }

    @Test fun `from Silo and back again, with nothing lost`() {
        added()
        val itv = tv("/channels", of("q" to "itv1", "group" to "")).list("channels").single().getString("id")
        tv("/channel", of("id" to itv, "star" to true))
        until("the TV's own") { cards() == listOf("ITV1") }

        // First what it would be like, which changes nothing.
        val would = tv("/silo", of())
        assertEquals(3, would.getInt("channels")); assertFalse(would.getBoolean("far"))
        assertEquals(listOf("Nell" to 0), would.list("children").map { it.getString("name") to it.getInt("channels") })
        assertFalse(tv().getJSONObject("silo").getBoolean("on")); assertEquals(listOf("ITV1"), cards())

        switched()
        until("his favourites, there and here") { cards().toSet() == setOf("ITV1", "Sky News") }
        until("and Silo knows") { silo.favourites["dad"].orEmpty().toSet() == setOf("901", "902") }
        val now = tv()
        assertTrue(now.getJSONObject("silo").getBoolean("on")); assertEquals("SILO", now.list("sources").single().getString("type"))
        assertEquals(listOf("Nell"), now.getJSONObject("silo").getJSONArray("none").let { a -> List(a.length()) { a.getString(it) } })
        assertFalse("sesame" in now.toString())
        java.io.File("build/screens").mkdirs()
        java.io.File("build/screens/tv-silo.json").writeText(JSONObject().put("tv", now).put("groups", JSONObject()).put("channels", tv("/channels", of("q" to "", "group" to ""))).put("lists", tv("/lists")).toString(1))
        assertEquals("the same one has the same name, so what was recorded, reminded and watched still means it", itv, tv("/channels", of("q" to "itv1", "group" to "")).list("channels").single().getString("id"))
        assertEquals(listOf(101, 103, 501), asked { t -> t.stations(Lists.ALL) }.map { it.number })

        // What's Silo's to say isn't for here.
        val no = "This TV\u2019s channels come from Silo, so that\u2019s done there or in Harbour channels"
        assertEquals(no, wrong("/source", of("name" to "More", "type" to "M3U", "url" to "http://x/y", "hours" to 24)))
        assertEquals(no, wrong("/sky", of("on" to true, "region" to 45)))
        assertEquals(no, wrong("/groups", of("use" to JSONArray(listOf("UK")), "own" to JSONArray())))
        assertEquals(no, wrong("/backup", of("logins" to true)))
        val had = fetched
        tv("/source/refresh", of()); until("asked again") { !tv().list("sources").single().getBoolean("busy") }
        assertEquals("the provider has nothing to do with it", had, fetched)

        // And the way back, to just how it was.
        tv("/silo", of("on" to false))
        until("the TV's own again") { !Hub.live.own.fromSilo && cards() == listOf("ITV1") }
        assertEquals(listOf("BBC One", "Film One", "ITV1"), tv("/channels", of("q" to "", "group" to "")).list("channels").map { it.getString("name") }.sorted())
        assertEquals("nothing had to be downloaded for that", had, fetched)
    }

    @Test fun `nobody is switched to something that isn't there`() {
        added()
        silo.live = false
        assertEquals("Live TV is turned off in Silo", wrong("/silo", of("on" to true)))
        silo.live = true
        silo.channels = emptyList()
        assertTrue(wrong("/silo", of("on" to true)), "Silo" in wrong("/silo", of("on" to true)))
        assertFalse(OwnTv.chosen); assertFalse(Hub.live.own.fromSilo); assertTrue(Hub.live.here)
    }

    @Test fun `everybody has what Silo gives them`() {
        switched()
        until("his") { cards() == listOf("Sky News") }
        // Mum has a PIN. Until it's in, this is still what the last one here had.
        silo.only["mum"] = setOf("900", "901"); silo.favourites["mum"] = mutableSetOf("900")
        Hub.silo.unlock(Hub.silo.profiles.first { it.id == "mum" }, "1234", { true }) { }
        until("hers") { cards() == listOf("BBC One") }
        assertEquals(listOf("BBC One", "ITV1"), asked { t -> t.stations(Lists.ALL) }.map { it.name })
        assertTrue(silo.asked.any { it.endsWith(" as mum") })
        // A child has nothing that Silo hasn't given them, whoever was here before.
        Hub.silo.choose("nelly")
        until("nothing") { cards().isEmpty() }
        val his = asked { Hub.live.own.stations(Lists.ALL) }.first().id
        assertEquals(Snag.NONE, asked { t -> t.stream(his, emptyList(), true, null) }.second)
        silo.only["nelly"] = setOf("901")
        tv("/source/refresh", of())
        until("one") { asked { t -> t.lists().filter { it.id != "recent" }.flatMap { t.stations(it.id) } }.map { it.name }.distinct() == listOf("ITV1") }
        assertEquals(emptyList<String>(), asked { t -> t.named("bbc") }.map { it.title })
    }

    @Test fun `what a programme is about is asked for when somebody comes to it`() {
        switched()
        val guide = Hub.live.guide
        val one = asked { t -> t.stations(Lists.ALL) }.first { it.name == "BBC One" }
        val now = System.currentTimeMillis()
        var shows = emptyList<dev.sysmoon.harbour.core.Show>()
        until("the guide") { shows = asked { t -> t.listings(listOf(one.key), now, now + 6 * 3_600_000L) }[one.key].orEmpty(); shows.size > 4 }
        assertTrue(shows.toString(), shows.all { it.title == "On Silo" && it.about.isEmpty() && it.picture.startsWith(silo.url) })
        fun askedAfter() = silo.asked.count { "/tv/programs/" in it }
        assertEquals("nobody has yet", 0, askedAfter())
        // Going past some on the way to the last.
        for (s in shows.take(4)) assertEquals("", guide.about(one, s))
        until("what it says") { guide.about(one, shows[3]) == "Silo on 900" }
        assertEquals("only the one that was stopped at", 1, askedAfter())
        // It isn't a child's to ask about if the channel isn't theirs.
        Hub.silo.choose("nelly"); until("nothing") { cards().isEmpty() }
        assertEquals("", asked { t -> t.about(one.id, shows[2].start) })
    }

    @Test fun `it says so when Silo has gone, and still has its channels`() {
        switched()
        silo.live = false
        tv("/source/refresh", of())
        until("why") { tv().getJSONObject("silo").getString("trouble").isNotEmpty() }
        assertTrue(Hub.live.here); assertEquals(listOf("Sky News"), cards())
        silo.live = true
        tv("/source/refresh", of())
        until("all's well") { tv().getJSONObject("silo").getString("trouble").isEmpty() }
    }

    /** Harbour channels, as far as joining it goes. */
    private fun channels(tells: Boolean = true, on: () -> Boolean = { false }) = PretendDoor { path, body ->
        when (path) {
            "/api/unlock" -> if (JSONObject(body).getString("pin") == "2468") 200 to """{"key":"k"}""" else 401 to """{"error":"no"}"""
            "/api/welcome" -> if (on() || JSONObject(body).optBoolean("channels")) 200 to """{"pass":"sesame"}""" else 400 to """{"error":"Turn on the VPN on the page of Harbour channels first"}"""
            "/api/way as sesame" -> 200 to """{"on":${on()},"up":${on()},"place":"UK London","trouble":null${if (tells) ""","tv":true""" else ""}}"""
            "/api/way/leave as sesame" -> 200 to "{}"
            else -> null
        }
    }.also { door = it }

    @Test fun `Harbour channels is only for asking, until its VPN is wanted`() {
        switched()
        var on = false
        val at = "127.0.0.1:${channels { on }.port}"
        assertEquals("That isn\u2019t the PIN for Harbour channels. It\u2019s the one its own page asks for.", wrong("/silo", of("on" to true, "url" to at, "pin" to "1111")))
        val now = tv("/silo", of("on" to true, "url" to at, "pin" to "2468")).getJSONObject("silo")
        assertEquals("http://$at", now.getString("far"))
        assertFalse("sesame" in tv().toString())
        assertFalse(Way.on); assertNull(Way.round); assertEquals("", tv().getString("vpn"))
        assertEquals(false, Way.link!!.round)
        // It has been turned on since.
        on = true
        Way.needed()
        assertTrue(Way.on); assertTrue(Way.link!!.round); assertTrue("that way or not at all", Way.round != null)
        // It stays that way when the VPN is off again.
        on = false
        assertTrue(Way.on)
        assertEquals("The VPN is turned off in Harbour channels", tv("/vpn", of()).getJSONObject("way").getString("trouble"))
        tv("/silo", of("on" to true, "stop" to true))
        assertNull(Way.link); assertFalse(Way.on); assertTrue("Silo's are still here", Hub.live.own.fromSilo)
    }

    @Test fun `an old Harbour channels is no use for this, and is left alone`() {
        val at = "127.0.0.1:${channels(tells = false).port}"
        assertEquals("Update the Harbour channels container first", wrong("/silo", of("on" to true, "url" to at, "pin" to "2468")))
        assertNull(Way.link); assertFalse(Hub.live.own.fromSilo)
    }

    // ---- What's on

    private var player: LivePlayer? = null
    private val ends = CopyOnWriteArrayList<Snag>()
    private fun play(id: String, loud: Boolean = true): LivePlayer {
        val surface = Surface(SurfaceTexture(0))
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, _ -> if (m.name == "getSurface") surface else null } as SurfaceHolder
        val (stream, snag) = asked { t -> t.stream(id, emptyList(), true, null) }
        assertNull(snag)
        assertTrue(Tv.seat(stream!!.url)); assertTrue("Silo is on this network", stream.straight)
        return LivePlayer(RuntimeEnvironment.getApplication(), holder, stream, {}, {}, { ends += it }).also { player = it; it.loud(loud); it.open() }
    }
    private fun id(name: String) = tv("/channels", of("q" to name, "group" to "")).list("channels").single().getString("id")
    private fun gone(p: LivePlayer) { val done = java.util.concurrent.CountDownLatch(1); p.release { done.countDown() }; until("let go") { done.count == 0L }; player = null }

    @Test fun `a channel plays from a seat that's given up when they go`() {
        decoders()
        silo.slow = 2
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        switched()
        val one = play(id("bbc one"))
        until("a picture") { one.showing }
        assertEquals(listOf("900"), silo.taken.map { it.channel }); assertTrue(silo.taken.single().direct); assertEquals("dad", silo.taken.single().who)
        // On to another: the one before it is over with at once, and there's never more than the one.
        gone(one)
        val two = play(id("itv1"))
        until("the other") { two.showing }
        assertEquals(listOf("901"), silo.taken.map { it.channel })
        assertEquals("the same TV as far as Silo knows", 1, silo.seats.map { it.player }.distinct().size)
        gone(two)
        until("nobody is watching") { silo.taken.isEmpty() }
        assertEquals(emptyList<Snag>(), ends)
    }

    @Test fun `no picture yet is no reason to give up`() {
        decoders()
        silo.early.set(3)
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        switched()
        val one = play(id("bbc one"))
        until("a picture in the end") { one.showing }
        assertEquals(0, silo.early.get()); assertEquals(emptyList<Snag>(), ends); assertEquals("the one seat all along", 1, silo.seats.size)
        gone(one)
    }

    @Test fun `somebody else's seat is given up before theirs is taken`() {
        decoders()
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        switched()
        silo.only["nelly"] = setOf("901")
        tv("/source/refresh", of()); until("known") { !tv().list("sources").single().getBoolean("busy") }
        val one = play(id("bbc one")); until("his") { one.showing }
        val itv = id("itv1")
        Hub.silo.choose("nelly")
        until("may watch it") { asked { t -> t.channel(itv) } != null }
        gone(one)
        val two = play(itv); until("hers") { two.showing }
        assertEquals(listOf("nelly" to "901"), silo.taken.map { it.who to it.channel })
    }

    @Test fun `what Silo says no with is what's said, or tried another way`() {
        switched()
        val bbc = id("bbc one")
        for ((said, snag) in listOf(
            Triple(409, "tv_stream_limit_reached", "source") to Snag.FULL, Triple(409, "tv_stream_limit_reached", "conversion_limit") to Snag.BROKEN,
            Triple(503, "dependency_unavailable", null) to Snag.GONE, Triple(422, "tv_unsupported_source", null) to Snag.BROKEN,
        )) {
            ends.clear()
            silo.no["900"] = said
            val p = play(bbc)
            until("$said") { ends.isNotEmpty() }
            assertEquals("$said", listOf(snag), ends)
            gone(p)
        }
        assertEquals(emptyList<Any>(), silo.taken)
    }

    @Test fun `one that never starts is late, and nobody is left waiting for it`() {
        switched()
        // With Harbour channels there may be another way, so it isn't waited for as long as Silo would go on trying.
        tv("/silo", of("on" to true, "url" to "127.0.0.1:${channels().port}", "pin" to "2468"))
        silo.slow = 1_000
        val p = play(id("bbc one"))
        until("given up on") { ends.isNotEmpty() }
        assertEquals(listOf(Snag.LATE), ends)
        gone(p)
        until("no seat is kept for nobody") { silo.taken.isEmpty() }
        // Going past quickly takes no seats that aren't let go of.
        silo.slow = 5
        repeat(4) { gone(play(id(if (it % 2 == 0) "itv1" else "bbc one"))) }
        until("none of those either") { silo.taken.isEmpty() }
    }
}
