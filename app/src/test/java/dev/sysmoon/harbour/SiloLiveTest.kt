package dev.sysmoon.harbour

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.Way
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.tv.Lists
import dev.sysmoon.harbour.tv.FromSilo
import dev.sysmoon.harbour.tv.Tv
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Live TV that comes from Silo, all the way from a press on the phone's page to a picture. What Harbour channels adds to it is tested with the real one, next to that. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiloLiveTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var silo: PretendSilo
    private var door: PretendDoor? = null
    private val phone = Phone { what, ok -> until(what, ok) }
    /** What a channel made from the library plays. */
    private lateinit var library: StandIn
    private val told = CopyOnWriteArrayList<Pair<String, String>>()
    private val people = """{"items":[{"id":"dad","name":"Dad","is_primary":true},{"id":"mum","name":"Mum","has_pin":true},{"id":"nelly","name":"Nell","is_child":true}]}"""

    @Before fun start() {
        Later.start(looper)
        // What there is of it, and then nothing worth having, but the line isn't dead.
        library = StandIn { r -> if (r.path == "/logo.png") Answer(200, file = drawn()) else Answer(200, stream = { out -> out.write(channel); repeat(120) { out.write(NOTHING); out.flush(); Thread.sleep(500) } }) }
        silo = PretendSilo { method, path, body ->
            when {
                path == "/api/v2/profiles" -> 200 to people
                path == "/api/v2/profiles/mum/verify-pin" -> 200 to """{"valid":${"1234" in body},"profile_token":"proof"}"""
                path.startsWith("/api/v2/markers/files/") -> { told += "$method marks" to path.substringAfterLast('/'); marks }
                path.startsWith("/api/v2/playback/") -> { told += "$method ${path.removePrefix("/api/v2/playback/")}" to body; if (path.endsWith("/start")) starting(body) else 200 to "{}" }
                else -> null
            }
        }
        silo.channels = listOf(PretendSilo.Channel("900", "BBC One", "101", "Entertainment"), PretendSilo.Channel("901", "ITV1", "103", "Entertainment"), PretendSilo.Channel("902", "Sky News", "501", "News"))
        silo.only["nelly"] = emptySet()
        silo.favourites["dad"] = mutableSetOf("902")
        signedIn(silo.url)
        bare()
        OwnTv.asleep = false
        Hub.live.own.start()
        // What each person's favourites were is remembered from one test to the next.
        fresh()
        phone.open()
        Hub.silo.choose("dad")
        until("who there is") { Hub.silo.profiles.size == 3 && Hub.silo.profile?.id == "dad" }
    }

    @After fun stop() {
        player?.let { p -> val done = java.util.concurrent.CountDownLatch(1); p.release { done.countDown() }; until("let go") { done.count == 0L } }
        Hub.live.own.stop()
        signedOut()
        SetupPage.show(false)
        OwnTv.asleep = true
        library.close(); silo.close(); door?.close()
        ShadowMediaCodecList.reset(); ShadowMediaCodec.clearCodecs(); MediaCodecUtil.clearDecoderInfoCache()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(20)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Stage: ${Hub.live.own.stage}, ${Hub.live.why}. Cards: ${cards()}\n${silo.asked.takeLast(12).joinToString("\n")}\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(12).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }
    private fun tv(path: String = "", body: JSONObject? = null) = phone.tv(path, body)
    private fun wrong(path: String, body: JSONObject) = phone.wrong(path, body)
    private fun cards() = Hub.live.mine.filter { it.kind == CardKind.CHANNEL }.map { it.title }
    private fun <T> asked(what: (dev.sysmoon.harbour.link.Telly) -> T): T { var got: T? = null; var done = false; Hub.live.ask("a test", what) { got = it; done = true }; until("answered") { done }; @Suppress("UNCHECKED_CAST") return got as T }
    private fun switched() = until("Silo's channels") { Hub.live.here && cards().isNotEmpty() }
    /** The channels have been asked for again, and that's over with. */
    private fun again() { val before = tv().optLong("at"); tv("/refresh", of()); until("asked again") { tv().let { !it.getBoolean("busy") && (it.optLong("at") != before || it.getJSONObject("silo").getString("trouble").isNotEmpty()) } } }

    @Test fun `they come from Silo, and so do the favourites`() {
        switched()
        until("his favourites") { cards() == listOf("Sky News") }
        val itv = id("itv1")
        tv("/channel", of("id" to itv, "star" to true))
        until("another") { cards().toSet() == setOf("ITV1", "Sky News") }
        until("and Silo knows") { silo.favourites["dad"].orEmpty().toSet() == setOf("901", "902") }
        val now = tv()
        assertEquals("READY", now.getString("stage")); assertEquals(3, now.getInt("count")); assertTrue(now.getLong("at") > 0)
        assertEquals("nothing for her to watch yet", listOf("Nell"), now.getJSONObject("silo").getJSONArray("none").let { a -> List(a.length()) { a.getString(it) } })
        java.io.File("build/screens").mkdirs()
        // What the page is drawn from when it's looked at: see the scratch copy of it.
        java.io.File("build/screens/tv.json").writeText(JSONObject().put("tv", now).put("channels", tv("/channels", of("q" to "", "group" to ""))).put("lists", tv("/lists")).toString(1))
        assertEquals(listOf(101, 103, 501), asked { t -> t.stations(Lists.ALL) }.map { it.number })
        // It keeps its name, so what was recorded, reminded and watched still means it.
        again(); assertEquals(itv, id("itv1"))
        // What used to be asked of it isn't any more.
        for (old in listOf("/source", "/sky", "/backup", "/restore", "/follow", "/vpn")) assertEquals(old, "Unknown request", wrong(old, of()))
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
        again()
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
        again()
        until("why") { tv().getJSONObject("silo").getString("trouble").isNotEmpty() }
        assertTrue(Hub.live.here); assertEquals(listOf("Sky News"), cards())
        silo.live = true
        again()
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
        assertEquals("That isn\u2019t the PIN for Harbour channels. It\u2019s the one its own page asks for.", wrong("/silo", of("url" to at, "pin" to "1111")))
        assertEquals("Harbour channels didn\u2019t answer there", wrong("/silo", of("url" to "127.0.0.1:9", "pin" to "2468")))
        val now = tv("/silo", of("url" to at, "pin" to "2468")).getJSONObject("silo")
        assertEquals("http://$at", now.getString("far")); assertFalse(now.getBoolean("vpn"))
        assertFalse("sesame" in tv().toString())
        assertFalse(Way.on); assertNull(Way.round)
        assertEquals(false, Way.link!!.round)
        // It has been turned on since.
        on = true
        Way.needed()
        assertTrue(Way.on); assertTrue(Way.link!!.round); assertTrue("that way or not at all", Way.round != null)
        // It stays that way when the VPN is off again.
        on = false
        assertTrue(Way.on)
        assertEquals("The VPN is turned off in Harbour channels", tv("/way", of()).getJSONObject("way").getString("trouble"))
        tv("/silo", of("stop" to true))
        assertNull(Way.link); assertFalse(Way.on); assertTrue("Silo's are still here", Hub.live.here)
    }

    /** Pictures are the only thing that goes round by way of the VPN, and not all of those. */
    @Test fun `what a provider says a programme looks like goes through the VPN too`() {
        switched()
        val door = channels { true }
        tv("/silo", of("url" to "127.0.0.1:${door.port}", "pin" to "2468")); Way.needed()
        fun seen(scene: String) = Hub.main.post { Hub.art.shot(dev.sysmoon.harbour.core.Card("live:scene", CardKind.CHANNEL, "ITV1", "", scene = scene), dev.sysmoon.harbour.ui.Cut.SMALL) }
        seen(library.url.replace("127.0.0.1", "pictures.example") + "/on.jpg")
        until("its picture is asked for") { door.asked.any { it.startsWith("pictures.example:") } }
        assertEquals("The BBC's and Sky's own go straight there", listOf(true, true, false, false), listOf("https://ichef.bbci.co.uk/images/ic/640x360/p0.jpg", "https://images.metadata.sky.com/pd-image/1/16-9/640", "http://sky.com.example/1.jpg", "http://notsky.com/1.jpg").map { dev.sysmoon.harbour.link.Art.theirs(it) })
        tv("/silo", of("stop" to true))
    }

    @Test fun `an old Harbour channels is no use for this, and is left alone`() {
        val at = "127.0.0.1:${channels(tells = false).port}"
        assertEquals("Update the Harbour channels container first", wrong("/silo", of("url" to at, "pin" to "2468")))
        assertNull(Way.link)
    }

    // ---- What's on

    private var player: LivePlayer? = null
    private val ends = CopyOnWriteArrayList<Snag>()
    private fun play(id: String, loud: Boolean = true, url: String? = null, first: (LivePlayer) -> Unit = {}): LivePlayer {
        val surface = Surface(SurfaceTexture(0))
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, _ -> if (m.name == "getSurface") surface else null } as SurfaceHolder
        val (stream, snag) = asked { t -> t.stream(id, emptyList(), true, null) }
        assertNull(snag)
        assertTrue(Tv.seat(stream!!.url)); assertTrue("Silo is on this network", stream.straight)
        return LivePlayer(RuntimeEnvironment.getApplication(), holder, if (url == null) stream else stream.copy(url = url), {}, {}, { ends += it }).also { player = it; it.loud(loud); first(it); it.open(); if (!surface.isValid) it.surfaceCreated(holder) }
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

    /** A 4K channel that nobody else has on comes faster than a TV can read it, and then Silo hangs up. */
    @Test fun `when Silo hangs up as soon as it has begun, it's asked again before anybody sees it stop`() {
        decoders()
        val times = java.util.concurrent.atomic.AtomicInteger()
        val asked = CopyOnWriteArrayList<Boolean>()
        var watched: LivePlayer? = null
        silo.plays = { _, out -> asked += watched?.showing == true; out.write(channel); out.flush(); if (times.incrementAndGet() > 1) Thread.sleep(60_000) }
        switched()
        val one = play(id("bbc one")) { watched = it }
        until("asked again") { times.get() == 2 }
        assertEquals("nobody had seen the first go", listOf(false, false), asked)
        until("a picture") { one.showing }
        // For longer than there was to play, the first time.
        repeat(400) { looper.idleFor(Duration.ofMillis(20)); Thread.sleep(5) }
        assertEquals("once was enough", 2, times.get())
        assertEquals("the one seat all along", 1, silo.seats.size)
        assertEquals(emptyList<Snag>(), ends); assertTrue(one.showing)
        gone(one)
    }

    @Test fun `one that Silo always hangs up on is played as far as it goes, and isn't asked for for ever`() {
        decoders()
        val times = java.util.concurrent.atomic.AtomicInteger()
        silo.plays = { _, out -> times.incrementAndGet(); out.write(channel); out.flush() }
        switched()
        val one = play(id("bbc one"))
        until("stopped") { ends.isNotEmpty() }
        assertEquals(3, times.get()); assertEquals(listOf(Snag.DROPPED), ends)
        gone(one)
    }

    @Test fun `somebody else's seat is given up before theirs is taken`() {
        decoders()
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        switched()
        silo.only["nelly"] = setOf("901")
        again()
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
        tv("/silo", of("url" to "127.0.0.1:${channels().port}", "pin" to "2468"))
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

    // ---- What Silo keeps

    @Test fun `what Silo keeps is there to go back in, from a seat of its own`() {
        decoders()
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        silo.piece = { channel }
        val began = System.currentTimeMillis() - 600_000; silo.keptSince = began
        switched()
        val seats = Hub.live.own.seats
        val one = play(id("bbc one")); until("a picture") { one.showing }
        seats.keep("silo:900"); until("it's being kept") { seats.since("silo:900") == began }
        assertEquals(listOf(true, false), silo.taken.map { it.direct }); assertEquals("a player each, or one would be the end of the other", 2, silo.taken.map { it.player }.distinct().size)
        assertNull("not for another", seats.since("silo:901"))
        gone(one); until("only what's kept is left") { silo.taken.map { it.direct } == listOf(false) }
        val at = began + 300_000
        val back = play(id("bbc one"), url = FromSilo.kept("silo:900", at)); until("a picture from then") { back.showing }
        until("it knows when that was") { back.moment > 0 }
        assertTrue("${back.moment - at} out", back.moment - at in -5_000..15_000)
        assertTrue("from the right place", silo.asked.first { "piece" in it }.let { Regex("\\d+").find(it)!!.value.toInt() } in 295..305)
        back.goTo(at + 200_000); until("and on to later") { silo.asked.any { it == "GET piece500.ts" } }
        gone(back); assertEquals("it's still kept once that's over", 1, silo.taken.size)
        // Another channel has it let go of first, as there may only be the one stream to give.
        val two = play(id("itv1")); until("the other") { two.showing }; assertEquals(listOf("901"), silo.taken.map { it.channel }); assertNull(seats.since("silo:900"))
        gone(two); until("nobody is watching") { silo.taken.isEmpty() }; assertEquals(emptyList<Snag>(), ends)
    }

    @Test fun `Silo may not keep any, and then what's on is none the worse for it`() {
        decoders()
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        silo.keptSince = System.currentTimeMillis() - 60_000
        switched()
        val seats = Hub.live.own.seats
        val one = play(id("bbc one")); until("a picture") { one.showing }
        silo.noPieces = Triple(409, "limit_reached", "limit_account")
        fun asks() = silo.asked.count { it.startsWith("POST /tv/channels/900/session") }
        seats.keep("silo:900"); until("it has said no") { asks() == 2 }; Thread.sleep(300); assertNull(seats.since("silo:900")); assertTrue(one.showing); assertEquals("asked the once", 2, asks())
        seats.keep(null); silo.noPieces = null; silo.keeps = 0
        seats.keep("silo:900"); until("nothing for them, so it isn't held on to") { silo.seats.size == 2 && silo.taken.size == 1 }
        seats.keep(null); seats.keep("silo:900"); Thread.sleep(300); assertEquals("and that's known from then on", 2, silo.seats.size)
        assertTrue(one.showing); gone(one); assertEquals(emptyList<Snag>(), ends)
    }

    // ---- A channel made from the library

    private var plans = 0
    @Volatile private var marks = 404 to "{}"
    @Volatile private var refuse = 0
    private fun starting(body: String): Pair<Int, String> {
        if (refuse > 0) { refuse--; return 409 to """{"type":"x/playback_installation_changed","title":"No","status":409}""" }
        val at = JSONObject(body).optDouble("start_position", 0.0)
        return 200 to """{"protocol_version":3,"outcome":"playable","session_id":"p${++plans}","playback_plan":{"plan_id":"plan:$plans","plan_attempt_key":"v3:$plans","session_id":"p$plans","delivery":"original_http",
            "stream":{"url":"${library.url}/film/$plans","protocol":"http_progressive","container":"mpegts","headers":{}},"timeline":{"player_start_seconds":$at,"timeline_offset_seconds":0,"can_seek_anywhere":true},
            "selected_tracks":{"audio":{"id":"a","index":1}},"effective_recipe":{"video_codec":"h264","audio_codec":"aac"},"claims":{},"subtitle":{"mode":"off","inventory":[]},"decision_reason":"x","source":{"duration_seconds":7200}}}"""
    }
    private fun starts() = told.filter { it.first == "POST start" }.map { JSONObject(it.second) }
    private fun stopped() = told.count { it.first.startsWith("DELETE") }
    private fun ours() { silo.channels += PretendSilo.Channel("950", "Film Night", "60", "Ours", made = true); switched(); again() }

    @Test fun `a channel made from the library plays from where it has got to, and moves on by itself`() {
        decoders()
        // Long enough for a slow machine to have its picture up, and over before what little there is to play has run dry.
        var on = Triple("71", 2, 12)
        silo.plan = { on }
        ours()
        assertEquals("in the guide with the rest", listOf("BBC One", "Film Night", "ITV1", "Sky News"), asked { t -> t.stations(Lists.ALL) }.map { it.name }.sorted())
        val p = play(id("film night"))
        until("a picture") { p.showing }
        assertEquals("71", starts().single().getString("file_id"))
        val at = starts().single().getDouble("start_position"); assertTrue("$at", at in 2.0..4.0)
        assertEquals("a channel being watched, rather than a film to carry on with", listOf("tv", "client"), starts().single().let { listOf(it.getString("origin"), it.getString("progress_persistence")) })
        assertEquals("it has no seat", emptyList<Any>(), silo.taken)
        on = Triple("72", 0, 3_600)
        until("what's on after it") { starts().size == 2 }
        assertEquals("72", starts()[1].getString("file_id")); until("the first is over with") { stopped() == 1 }
        until("its picture") { p.showing }
        gone(p); until("and the other") { stopped() == 2 }
        assertEquals(emptyList<Snag>(), ends)
        // On to one of the others and back, with never more than one of anything.
        silo.plays = { _, out -> out.write(channel); out.flush(); Thread.sleep(60_000) }
        val bbc = play(id("bbc one")); until("the other") { bbc.showing }; assertEquals(1, silo.taken.size); gone(bbc)
        val back = play(id("film night")); until("back") { back.showing }; until("nobody in the seat") { silo.taken.isEmpty() }
        gone(back); until("over with") { stopped() == 3 }
    }

    private fun logo(every: Int = 0) = """{"enabled":true,"corner":"top_left","anchor":"picture","style":"color","width_percent":16,"margin_x_percent":4,"margin_y_percent":4,"opacity_percent":75,"every_seconds":$every,"show_seconds":20,"avoid_credits":true,"show_on_tune":false}"""
    private fun drawn() = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(500, 120, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    // The logo is a real picture, which takes real graphics to read.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun `a channel's own logo goes over its picture, but not its titles`() {
        decoders()
        silo.plan = { Triple("71", 300, 3_600) }
        ours()
        silo.logos["950"] = logo() to library.url + "/logo.png?exp=1&sig=a"
        val seen = CopyOnWriteArrayList<dev.sysmoon.harbour.link.Wears?>()
        val p = play(id("film night")) { it.wears = { w -> seen += w } }
        until("its logo") { seen.lastOrNull() != null }
        assertTrue(p.showing); assertEquals(500, seen.last()!!.logo.width); assertTrue(seen.last()!!.ident.top)
        assertEquals("the very file that's on", listOf("71"), told.filter { it.first == "GET marks" }.map { it.second })
        assertEquals("said once, and not every second", 1, seen.size)
        // Only for somebody watching.
        p.loud(false); p.loud(true); gone(p)
        // In the middle of the titles there's none.
        marks = 200 to """{"file_id":"71","marker_segments":[{"kind":"intro","start_seconds":200,"end_seconds":900}]}"""
        seen.clear(); told.clear()
        val again = play(id("film night")) { it.wears = { w -> seen += w } }
        until("a picture") { again.showing }; until("asked") { told.any { it.first == "GET marks" } }
        repeat(30) { looper.idle(); Thread.sleep(100) }
        assertEquals(emptyList<Any?>(), seen.filterNotNull()); gone(again)
        assertEquals(emptyList<Snag>(), ends)
    }

    @Test fun `a channel without one is none the worse for it`() {
        decoders()
        silo.plan = { Triple("71", 0, 3_600) }
        ours()
        silo.logos["950"] = logo() to silo.url + "/nothing.png"
        val seen = CopyOnWriteArrayList<dev.sysmoon.harbour.link.Wears?>()
        val p = play(id("film night")) { it.wears = { w -> seen += w } }
        until("a picture") { p.showing }; until("asked") { silo.asked.any { it.startsWith("GET /tv/channels/950 ") } }
        repeat(20) { looper.idle(); Thread.sleep(100) }
        assertTrue(p.showing); assertEquals(emptyList<Any?>(), seen.toList()); gone(p); assertEquals(emptyList<Snag>(), ends)
    }

    @Test fun `it asks again when Silo has been set up afresh, and says when there's nothing on`() {
        decoders()
        silo.plan = { Triple("71", 0, 3_600) }
        ours()
        refuse = 1
        val p = play(id("film night"))
        until("a picture") { p.showing }
        assertEquals(2, starts().size); gone(p)
        silo.plan = { null }
        val none = play(id("film night"))
        until("nothing on") { ends.isNotEmpty() }
        assertEquals("$ends", 1, ends.size); gone(none)
    }

    private companion object {
        /** A packet with nothing in it. */
        val NOTHING = ByteArray(188) { i -> when (i) { 0 -> 0x47; 1 -> 0x1F; 2 -> 0xFF; 3 -> 0x10; else -> 0xFF }.toByte() }
    }
}
