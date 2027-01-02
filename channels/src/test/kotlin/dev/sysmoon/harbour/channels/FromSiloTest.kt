package dev.sysmoon.harbour.channels

import android.content.Context
import dev.sysmoon.harbour.PretendSilo
import dev.sysmoon.harbour.tv.Lists
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.repository
import dev.sysmoon.harbour.tv.silo
import dev.sysmoon.harbour.tv.categories
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.SportsGuides
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.feeds
import dev.sysmoon.harbour.tv.follow
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.keptMatches
import dev.sysmoon.harbour.tv.lastListing
import dev.sysmoon.harbour.tv.lists
import dev.sysmoon.harbour.tv.shelves
import dev.sysmoon.harbour.tv.listings
import dev.sysmoon.harbour.tv.matches
import dev.sysmoon.harbour.tv.mayHave
import dev.sysmoon.harbour.tv.net.Asks
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import dev.sysmoon.harbour.tv.order
import dev.sysmoon.harbour.tv.pick
import dev.sysmoon.harbour.tv.save
import dev.sysmoon.harbour.tv.star
import dev.sysmoon.harbour.tv.theirs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A TV's live TV when its channels are Silo's, with the real Harbour channels behind it and a Silo that only pretends. */
class FromSiloTest {
    @get:Rule val folder = TemporaryFolder()
    private val provider = Provider().start()
    private val pia = PretendPia().start()
    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private lateinit var far: Channels
    private lateinit var silo: PretendSilo
    private lateinit var home: File
    private var link: FarTv.Link? = null
    private var whose: String? = "ann"
    private var children = listOf("kid")
    private val open = ArrayList<Tv>()
    private val outside = FootballData.api to SportsGuides.site

    @Before fun first() {
        FootballData.api = provider.scores; SportsGuides.site = "${provider.url}/nothing/"
        provider.streams = provider.streams.map { s -> if (s.id == 12) Provider.Stream(12, s.name, s.guide, s.category, days = 7) else s }
        provider.back = 6 * 24
        val dir = folder.newFolder().also(::sky)
        far = Channels(dir, 0, "2468") { Vpn(it, pia.pia(), "${PretendPia.TUNNEL}/tunnel") }.also { it.start() }
        link = FarTv.Link("http://127.0.0.1:${far.web.port}", page("/welcome", """{"name":"Lounge","channels":true}""").text("pass")!!)
        settle("/source", """{"name":"Mine","type":"XTREAM","url":"${provider.url}","username":"${Provider.USER}","password":"${Provider.PASS}","hours":12}""")
        settle("/sky", """{"on":true,"region":45}""")
        silo = PretendSilo().also { it.channels = told() }
        home = folder.newFolder().also(::sky)
    }
    @After fun last() { open.forEach { it.close() }; silo.close(); far.stop(); provider.stop(); pia.stop(); outside.let { (scores, guides) -> FootballData.api = scores; SportsGuides.site = guides } }

    private fun sky(dir: File) = dir.resolve("sky_lineup_v3_45.json").writeText("""[{"number":101,"title":"BBC One HD","genre":3,"sid":"1"},{"number":102,"title":"BBC Two HD","genre":3,"sid":"2"},{"number":401,"title":"SkySpMainEvHD","genre":7,"sid":"3"}]""")
    private fun page(path: String, body: String = "{}") = http.newCall(Request.Builder().url("http://127.0.0.1:${far.web.port}/api$path").header("X-Key", far.kept.now.key).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { assertEquals(path, 200, it.code); Json.parseToJsonElement(it.body!!.string()).jsonObject }
    private fun until(what: String, so: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!so()) { if (System.currentTimeMillis() > end) error(what); Thread.sleep(50) } }
    private fun settle(path: String, body: String) { page(path, body); until("Still busy") { !page("").yes("busy") } }
    /** The channels just as Silo reads them out of Harbour channels' list, and one that somebody has made in Silo. */
    private fun told() = http.newCall(Request.Builder().url("http://127.0.0.1:${far.web.port}/silo/${far.kept.now.token}/list.m3u").build()).execute().use { it.body!!.string() }.lines().filter { it.startsWith("#EXTINF") }.mapIndexed { i, l ->
        fun of(key: String) = Regex("$key=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
        PretendSilo.Channel("90$i", of("tvg-name")!!, of("tvg-chno"), of("group-title"))
    } + PretendSilo.Channel("999", "Garden camera", null, "Entertainment")

    /** What's said to somebody who asks for a path, if it isn't for Silo to answer. */
    private var instead: (path: String) -> String? = { null }
    private val asks = object : Asks {
        override fun ask(path: String, who: String, body: String?, method: String?): String {
            instead(path)?.let { return it }
            val r = Request.Builder().url("${silo.url}/api/v2$path").header("X-Profile-Id", who).method(method ?: if (body != null) "POST" else "GET", body?.toRequestBody() ?: if (method == "PUT") "".toRequestBody() else null).build()
            return http.newCall(r).execute().use { a -> val said = a.body!!.string(); if (a.isSuccessful) said else throw No.of(a.code, said) }
        }
        override val whose get() = this@FromSiloTest.whose
        override val children get() = this@FromSiloTest.children
        override fun address(path: String) = silo.url + path
    }
    private fun tv(silo: Boolean = true) = (if (silo) Tv(Context(home), busy = flowOf(false), from = Tv.From(asks) { link }) else Tv(Context(home), busy = flowOf(false))).also { open += it }
    /** One that has its channels. */
    private fun ready() = tv().also { it.start(); settled(it) }
    private fun settled(tv: Tv) = until("Never got its channels") { runBlocking { tv.ready() && tv.guide.underway().none } }
    /** With Harbour channels somewhere else for the moment. */
    private suspend fun <T> was(far: FarTv.Link?, what: suspend () -> T): T { val now = link; link = far; try { return what() } finally { link = now } }
    private fun again(tv: Tv) { asked(tv); settled(tv) }
    private fun asked(tv: Tv) = runBlocking { tv.turned().join(); until("Never done") { tv.guide.underway().none } }
    private suspend fun Tv.airs(id: String, at: Long = System.currentTimeMillis()) = window(listOf(channel(id)!!), at, at + 1).single()
    private fun Tv.on(name: String) = runBlocking { inList(Lists.ALL).firstOrNull { it.displayName == name } ?: db.channels().visible().first { it.displayName == name } }

    @Test fun silosChannelsWithAllThereIsToSayOfThem() = runBlocking {
        val tv = ready()
        val all = tv.inList(Lists.ALL)
        assertEquals(listOf("UK: BBC ONE", "UK: BBC TWO", "UK: Sky Sports Main Event"), all.map { it.displayName })
        assertEquals(listOf(101, 102, 401), all.map { it.skyNumber })
        assertEquals("How sharp it is, which Silo doesn't say", listOf("UK: BBC ONE FHD", "UK: BBC TWO FHD", "UK: Sky Sports Main Event UHD"), all.map { it.name })
        assertEquals(listOf("bbcone.uk", "bbctwo.uk", "skysportsmainevent.uk"), all.map { it.tvgId })
        assertEquals(listOf(7, 0, 0), all.map { it.rowCatchupDays })
        assertEquals("Its own one, without a number, has a list to itself", listOf("All channels" to 3, "Entertainment" to 2, "Sports" to 1, "Entertainment (more)" to 1), tv.lists().map { it.name to it.count })
        val lone = tv.on("Garden camera")
        assertTrue(lone.logo, lone.logo!!.startsWith(silo.url + "/api/v2/tv/channel-logos/999/"))
        // What's on is Silo's to say, and as far back as there are recordings it's Harbour channels'.
        val now = System.currentTimeMillis()
        val on = tv.later(all[0].id)
        assertTrue(on.size > 5); assertTrue(on.all { it.title == "On Silo" })
        val current = tv.airs(all[0].id)
        assertTrue(current.picture, current.picture!!.startsWith(silo.url + "/api/v2/tv/program-images/900-"))
        assertEquals("What it's about is asked for by itself", listOf(null, "Silo on 900"), listOf(current.description, tv.about(all[0].id, current.start)))
        silo.asked.clear(); tv.about(all[0].id, current.start); assertTrue("Once", silo.asked.isEmpty())
        val hour = now / 3_600_000 * 3_600_000
        val was = tv.airs(all[0].id, hour - 5 * 86_400_000L + 60_000)
        assertNotEquals("On Silo", was.title); assertEquals("On bbcone.uk", tv.about(all[0].id, was.start))
        assertEquals("There's no watching this one again", emptyList<Any>(), tv.window(listOf(all[1]), hour - 5 * 86_400_000L, hour - 4 * 86_400_000L))
        assertTrue("As far ahead as Silo goes", tv.lastListing() > now + 13 * 86_400_000L)
        assertEquals("What only Silo knows is on", "On Silo", tv.later(lone.id).first().title)
        assertTrue(tv.later(lone.id).size >= 12)
        // Nothing here ever went to the provider: the container does that.
        assertFalse(provider.visitors.any { it.second.contains("/live/") })
    }

    @Test fun whatSilosGuideLeavesOut() = runBlocking {
        silo.bare = setOf("901"); silo.clips = setOf("902"); silo.about = { null }
        val tv = ready()
        val one = tv.on("UK: BBC ONE"); val two = tv.on("UK: BBC TWO"); val main = tv.on("UK: Sky Sports Main Event")
        assertEquals("On Silo", tv.airs(one.id).title)
        assertEquals("Where Silo has nothing to say about it", "On bbcone.uk", tv.about(one.id, tv.airs(one.id).start))
        assertEquals("One it has no guide for", "On bbctwo.uk", tv.airs(two.id).description); assertTrue(tv.later(two.id).size > 5)
        assertEquals("What each of the short ones is", "On skysportsmainevent.uk", tv.about(main.id, tv.airs(main.id).start)); assertNotEquals("Short programmes", tv.airs(main.id).title)
        // Silo has one now.
        silo.bare = emptySet(); again(tv)
        assertEquals("On Silo", tv.airs(two.id).title); assertTrue(tv.later(two.id).all { it.title == "On Silo" })
        // Nobody to ask what they are.
        link = null; again(tv)
        assertEquals("Short programmes", tv.airs(main.id).title); assertNull(tv.about(main.id, tv.airs(main.id).start))
        // It's called something else now, and there's less of it.
        silo.title = "Changed"; again(tv)
        assertEquals("Changed", tv.airs(one.id).title)
    }

    @Test fun onlyWhatIsNewIsReadOrWritten() = runBlocking {
        val tv = ready()
        val one = tv.on("UK: BBC ONE").id
        silo.asked.clear(); again(tv)
        assertTrue("Two days of it, and not all of it again", silo.asked.count { "/tv/guide" in it } in 1..80)
        assertFalse(silo.asked.any { it.contains("start=" + java.time.Instant.ofEpochMilli(System.currentTimeMillis() + 5 * 86_400_000L).toString().take(10)) })
        val picture = tv.airs(one).picture
        assertNotNull(picture)
        again(tv); assertEquals("Its address is a different one each time, and there's no need for that", picture, tv.airs(one).picture)
        assertTrue("What's further off is still there", tv.lastListing() > System.currentTimeMillis() + 13 * 86_400_000L)
        assertNull("Nor is there a picture that will be no good by then", tv.airs(one, System.currentTimeMillis() + 5 * 86_400_000L).picture)
        // One that hasn't long to go.
        tv.db.programmes().illustrate("bbcone.uk", tv.airs(one).start, picture!!.replace(Regex("exp=\\d+"), "exp=${System.currentTimeMillis() / 1000 + 3_600}"))
        again(tv); assertNotEquals(picture, tv.airs(one).picture); assertFalse(tv.airs(one).picture!!.contains("exp=${System.currentTimeMillis() / 1000 + 3_600}"))
    }

    @Test fun oneFromSiloAndTheRestFromHarbourChannels() = runBlocking {
        val tv = ready()
        val main = tv.on("UK: Sky Sports Main Event")
        suspend fun play(tried: Set<String> = emptySet(), max: Int? = null, polite: Boolean = false) = tv.choose(main.id, tried, max, polite).stream
        val first = play()!!
        assertTrue(Tv.seat(first.url)); assertTrue("Nobody goes by the VPN to a server at home", first.straight)
        val second = play(setOf(first.id))!!
        assertTrue(second.url, second.url.endsWith("/22.ts"))
        val third = play(setOf(first.id, second.id))!!
        assertTrue(third.url, third.url.endsWith("/21.ts"))
        val last = play(setOf(first.id, second.id, third.id))!!
        assertTrue("Then Silo's own making of it", Tv.seat(last.url) && last.url != first.url)
        assertNull(play(setOf(first.id, second.id, third.id, last.id)))
        // Silo only has the sharpest of them, which is more than belongs behind the menus.
        assertTrue(play(max = 1080)!!.url.endsWith("/21.ts"))
        provider.inUse.set(2)
        assertTrue("Somebody else would lose what they're watching", tv.choose(main.id, emptySet(), 1080, polite = true).let { it.stream == null && it.full })
        val bbc = tv.on("UK: BBC ONE").id
        assertTrue("By way of Silo too", tv.choose(bbc, emptySet(), 1080, polite = true).let { it.stream == null && it.full })
        assertTrue("But not for somebody who's waiting: they may be on the same one", Tv.seat(tv.choose(bbc, emptySet(), 1080).stream!!.url))
        provider.inUse.set(0)
        assertTrue(Tv.seat(tv.choose(bbc, emptySet(), 1080, polite = true).stream!!.url))
        provider.inUse.set(2)

        // A TV that only ever goes by the VPN still does while Harbour channels hasn't one on, and then there's nothing to watch rather than that.
        assertTrue("There's no VPN here to go by", second.straight)
        link = link!!.copy(round = true)
        assertFalse(play(setOf(first.id))!!.straight); assertTrue("Silo is still at home", play()!!.straight)

        // Without Harbour channels there's only Silo, but there is Silo.
        link = null
        assertTrue(Tv.seat(play()!!.url)); assertTrue(Tv.seat(play(max = 1080)!!.url))
        assertTrue(Tv.seat(play(setOf(first.id))!!.url))
        assertNull(play(setOf(first.id, last.id)))
    }

    @Test fun aSeatIsTakenKeptAndLetGo() = runBlocking {
        val tv = ready()
        val url = tv.choose(tv.on("UK: BBC ONE").id).stream!!.url
        val able = SiloTv.Able(hevc = true)
        silo.slow = 2
        val seat = tv.silo.sit(url, "ann", "player-1", able) { true }!!
        assertFalse(seat.hls); assertTrue(seat.url, seat.url.startsWith(silo.url + "/api/v2/tv/live/s/")); assertTrue(seat.url.endsWith("stream.ts"))
        assertTrue(tv.silo.stay(seat)); assertEquals(1, silo.taken.single().beats)
        silo.slow = 0
        val next = tv.silo.sit(tv.choose(tv.on("UK: BBC TWO").id).stream!!.url, "ann", "player-1", able) { true }!!
        assertEquals("The last one is over with by itself", listOf(next.id), silo.taken.map { it.id })
        assertFalse(tv.silo.stay(seat))
        tv.silo.leave(next); assertTrue(silo.taken.isEmpty()); assertTrue(silo.asked.last(), silo.asked.last().startsWith("DELETE /tv/sessions/${next.id}?release=true"))
        // Somebody has gone past it before it was ready.
        silo.slow = 100
        var asked = 0
        assertNull(tv.silo.sit(url, "ann", "player-1", able) { asked++ < 2 }); assertTrue(silo.taken.isEmpty())
        silo.slow = 0
        silo.home = "home-2"
        assertNotNull("It has been set up afresh since", tv.silo.sit(url, "ann", "player-1", able) { true })
        assertTrue("What it makes itself", tv.silo.sit("$url/plain", "ann", "player-1", able) { true }!!.hls)
    }

    @Test fun comingBackToAChannelIsntTheFaultOfItsStream() = runBlocking {
        val tv = ready()
        val address = http.newCall(Request.Builder().url("http://127.0.0.1:${far.web.port}/silo/${far.kept.now.token}/list.m3u").build()).execute().use { it.body!!.string() }.lines().let { all -> all[all.indexOfFirst { "UK: BBC ONE" in it } + 1] }
        /** What Silo is sent to when it goes for it. */
        fun silo() = http.newBuilder().followRedirects(false).build().newCall(Request.Builder().url(address).build()).execute().use { it.header("Location").orEmpty().substringAfterLast('/') }
        val best = silo()
        repeat(3) { tv.silo.well(tv.choose(tv.on("UK: BBC ONE").id).stream!!.url); assertEquals(best, silo()) }
        // One that doesn't come up is Silo coming back for another.
        assertNotEquals(best, silo())
    }

    @Test fun whenSiloSaysNo() = runBlocking {
        val tv = ready()
        val one = tv.on("UK: BBC ONE"); val two = tv.on("UK: BBC TWO")
        suspend fun sit(id: String): Exception? { val s = tv.choose(id).stream!!; return try { tv.silo.sit(s.url, "ann", "p", SiloTv.Able(hevc = false)) { true }; null } catch (e: Exception) { e } }
        silo.no[Lineup.silo(one)!!] = Triple(503, "dependency_unavailable", null)
        assertEquals("dependency_unavailable", (sit(one.id) as No).kind)
        assertNull("Silo can't get it, whichever way it's asked", was(null) { tv.choose(one.id, setOf(tv.choose(one.id).stream!!.id)).stream })
        assertTrue("There may be another way", tv.choose(one.id, setOf(tv.choose(one.id).stream!!.id)).stream!!.url.endsWith(".ts"))
        silo.no[Lineup.silo(one)!!] = Triple(409, "tv_stream_limit_reached", "source")
        assertEquals("source", (sit(one.id) as No).why)
        // It isn't theirs to watch, and there's no way round that.
        silo.no[Lineup.silo(one)!!] = Triple(403, "permission_denied", null)
        assertEquals("permission_denied", (sit(one.id) as No).kind)
        assertNull(tv.choose(one.id).stream); assertNull(tv.choose(one.id, setOf("silo:900")).stream)
        assertNotNull(tv.choose(two.id).stream)
        // Silo has gone. Harbour channels hasn't, and there's no need to wait for the other each time.
        silo.close()
        assertTrue(sit(two.id) is java.io.IOException)
        assertTrue(tv.choose(two.id).stream!!.url.endsWith("/13.ts"))
    }

    @Test fun whatWasTheTvsOwnIsStillThereAndSoAreItsFavourites() = runBlocking {
        // As it is before: the same provider, with everything of its own.
        val own = tv(silo = false)
        own.save(SourceEntity(name = "Mine", type = SourceType.XTREAM, url = provider.url, username = Provider.USER, password = Provider.PASS))
        until("No channels") { runBlocking { own.ready() && own.guide.underway().none } }
        own.settings.setSky(true, 45, emptySet()); own.repository.applySky()
        val before = own.inList(Lists.ALL).associate { it.displayName to it.id }
        assertEquals(3, before.size)
        own.star(before.getValue("UK: BBC TWO"), true); own.star(before.getValue("UK: Sky Sports Main Event"), true)
        own.order(listOf(before.getValue("UK: Sky Sports Main Event"), before.getValue("UK: BBC TWO")))
        own.settings.pushRecent(before.getValue("UK: BBC ONE"))
        assertTrue(own.remind(before.getValue("UK: BBC ONE"), own.later(before.getValue("UK: BBC ONE"))[2].start, on = true))
        own.close()

        silo.favourites["ann"] = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply { add("900") }
        val tv = ready()
        assertEquals("What's known of a channel goes by its id", before, tv.inList(Lists.ALL).associate { it.displayName to it.id })
        assertEquals("Hers from Silo as well as those from here, in the order they were in", listOf("UK: Sky Sports Main Event", "UK: BBC TWO", "UK: BBC ONE"), tv.favourites().map { it.displayName })
        assertEquals(setOf("900", "901", "902"), silo.favourites.getValue("ann").toSet())
        assertEquals(listOf("UK: BBC ONE"), tv.inList(Lists.RECENT).map { it.displayName })
        assertTrue("Its reminder", tv.later(before.getValue("UK: BBC ONE")).any { it.reminder })

        // From here on it's Silo's say, and only once.
        tv.star(before.getValue("UK: BBC TWO"), false)
        until("Silo was never told") { "901" !in silo.favourites.getValue("ann") }
        silo.favourites.getValue("ann") -= "900"
        again(tv)
        assertEquals(listOf("UK: Sky Sports Main Event"), tv.favourites().map { it.displayName })
        tv.close()

        // And back again, as if nothing had happened.
        val back = tv(silo = false)
        assertEquals(listOf("UK: Sky Sports Main Event", "UK: BBC TWO"), back.favourites().map { it.displayName })
        assertEquals("Mine", back.db.sources().all().single().name)
        assertTrue(back.settings.skyLayout())
        assertTrue(back.choose(before.getValue("UK: BBC ONE")).stream!!.url.endsWith("/12.ts"))
    }

    @Test fun aFavouriteWaitsForSiloToComeBack() = runBlocking {
        val tv = ready()
        val two = tv.on("UK: BBC TWO")
        val port = silo
        silo.close()
        tv.star(two.id, true)
        assertEquals("It's a favourite here all the same", listOf(two.id), tv.favourites().map { it.id })
        silo = PretendSilo().also { it.channels = port.channels }
        again(tv)
        assertEquals(listOf(two.id), tv.favourites().map { it.id }); assertEquals(setOf("901"), silo.favourites["ann"]?.toSet())
        // Somebody else, who has favourites of their own. The first time, the TV's are theirs too, and here it had none.
        silo.favourites["bob"] = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply { add("902") }
        whose = "bob"; again(tv)
        assertEquals(listOf("UK: Sky Sports Main Event"), tv.favourites().map { it.displayName })
        whose = "ann"; again(tv)
        assertEquals(listOf("UK: BBC TWO"), tv.favourites().map { it.displayName })
    }

    @Test fun oneFavouriteThatSiloWontHaveDoesntHoldUpTheRest() = runBlocking {
        val tv = ready()
        val ids = listOf("UK: BBC ONE", "UK: BBC TWO", "UK: Sky Sports Main Event").map { tv.on(it).id }
        silo.favourites["ann"] = java.util.concurrent.ConcurrentHashMap.newKeySet()
        again(tv)
        var code = 503
        var tries = 0
        instead = { if (it == "/tv/favorites/900") { tries++; throw No.of(code, "") } else null }
        tv.star(ids[0], true); until("Never tried") { tries > 0 }
        for (id in ids.drop(1)) tv.star(id, true)
        again(tv)
        assertEquals("Silo isn't well, so they all wait", emptySet<String>(), silo.favourites["ann"].orEmpty().toSet())
        code = 422; again(tv)
        assertEquals(setOf("901", "902"), silo.favourites["ann"]?.toSet())
        assertTrue("It's one here all the same", ids[0] in tv.favourites().map { it.id })
        instead = { null }; again(tv)
        assertEquals(setOf("900", "901", "902"), silo.favourites["ann"]?.toSet())
    }

    @Test fun whenSiloNeverAnswersNobodyWaitsLongForWhatItsAbout() = runBlocking {
        val tv = ready()
        link = null
        val one = tv.on("UK: BBC ONE").id; val start = tv.airs(one).start
        silo.asleep = true
        val from = System.nanoTime()
        assertNull(tv.about(one, start))
        val took = (System.nanoTime() - from) / 1_000_000
        assertTrue("$took ms", took in 4_500..7_500)
        silo.asleep = false
        assertEquals("That wasn't an answer", "Silo on 900", tv.about(one, start))
    }

    @Test fun nonsenseIsNoReasonToStopSayingWhatsOn() = runBlocking {
        val tv = ready()
        val one = tv.on("UK: BBC ONE")
        var said = 0
        instead = { if ("program" in it) { said++; "{ nonsense" } else null }
        val on = launch(Dispatchers.Default) { tv.follow(dev.sysmoon.harbour.tv.OnScreen(one.id, null, dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING)) }
        try {
            until("Never asked") { said > 0 }; delay(500)
            assertEquals("On Silo", tv.playing.value.now?.title); assertTrue(on.isActive)
        } finally { on.cancel() }
    }

    @Test fun aPreviewDoesntAskHarbourChannelsAgainSoSoonAfterNoAnswer() = runBlocking {
        val tv = ready()
        val bbc = tv.on("UK: BBC ONE").id; val sharp = tv.on("UK: Sky Sports Main Event").id
        val real = link
        java.net.ServerSocket(0).use { shut ->
            var calls = 0
            kotlin.concurrent.thread(isDaemon = true) { try { while (true) { shut.accept().close(); calls++ } } catch (e: java.io.IOException) { } }
            link = real!!.copy(url = "http://127.0.0.1:${shut.localPort}")
            suspend fun preview(id: String) = tv.choose(id, emptySet(), 1080, polite = true).stream
            assertTrue(Tv.seat(preview(bbc)!!.url)); val once = calls; assertTrue(once > 0)
            assertTrue(Tv.seat(preview(bbc)!!.url)); val before = preview(sharp)
            assertEquals("It was away only just now", once, calls)
            // Somebody who's waiting for a picture is worth asking for, and as soon as it's back it's asked again.
            tv.choose(sharp, emptySet(), 1080); assertTrue(calls > once)
            link = real
            assertTrue(before == null || Tv.seat(before.url)); assertTrue(preview(sharp)!!.url.endsWith("/21.ts"))
        }
    }

    @Test fun aChildHasWhatSiloGivesThemAndNoMore() = runBlocking {
        silo.only["kid"] = setOf("901")
        val tv = ready()
        val kid = tv.theirs("kid")
        assertEquals(listOf("UK: BBC TWO"), kid.inList(Lists.ALL).map { it.displayName })
        assertEquals(listOf("All channels" to 1, "Entertainment" to 1), kid.lists().map { it.name to it.count })
        assertNull(kid.channel(tv.on("UK: BBC ONE").id)); assertNull(kid.numbered(101)); assertNotNull(kid.numbered(102))
        // Saying so here can't give them more, though it can give them less.
        kid.allow(tv.on("UK: BBC ONE").id, true)
        assertNull(kid.channel(tv.on("UK: BBC ONE").id))
        kid.allow(tv.on("UK: BBC TWO").id, false)
        assertTrue(kid.inList(Lists.ALL).isEmpty()); assertEquals(listOf("UK: BBC TWO"), kid.byHand().map { it.displayName })
        kid.allow(tv.on("UK: BBC TWO").id, null)
        // One that nobody has asked about yet has nothing.
        assertTrue(tv.theirs("new").inList(Lists.ALL).isEmpty())
        silo.only["kid"] = setOf("901", "900")
        again(tv)
        assertEquals("And what was said before holds again", listOf("UK: BBC ONE", "UK: BBC TWO"), kid.inList(Lists.ALL).map { it.displayName })
    }

    @Test fun whatHasBeenPutTogetherInSiloIsAList() = runBlocking {
        fun Tv.named() = runBlocking { lists().map { it.name to it.count } }
        silo.bunches = { who -> if (who == "kid") listOf(PretendSilo.Bunch("k", "Bedtime", listOf("901", "900"))) else listOf(PretendSilo.Bunch("f", "Film Night", listOf("999", "901")), PretendSilo.Bunch("s", "Long", listOf("902", "900"), long = true), PretendSilo.Bunch("g", "Sports", listOf("902"))) }
        silo.only["kid"] = setOf("901")
        val tv = ready()
        assertEquals("One that's a group again isn't there twice", listOf("All channels" to 3, "Film Night" to 2, "Long" to 2, "Entertainment" to 2, "Sports" to 1, "Entertainment (more)" to 1), tv.named())
        assertEquals("In the order they were put", listOf("Garden camera", "UK: BBC TWO"), tv.inList(Lists.collection("f")).map { it.displayName })
        assertEquals("One that has to be asked for", listOf("UK: Sky Sports Main Event", "UK: BBC ONE"), tv.inList(Lists.collection("s")).map { it.displayName })
        assertEquals("On the home screen too", listOf("Film Night", "Long"), tv.shelves(2, 8).map { it.first.name })
        val kid = tv.theirs("kid")
        assertEquals("Only theirs, and only what they may have of it", listOf("All channels" to 1, "Bedtime" to 1, "Entertainment" to 1), kid.lists().map { it.name to it.count })
        assertEquals(listOf("UK: BBC TWO"), kid.inList(Lists.collection("k")).map { it.displayName })
        assertTrue(kid.inList(Lists.collection("f")).isEmpty())
        assertEquals("Silo gave them it, so nobody else has to say so", listOf("Bedtime"), kid.shelves(4, 8) { false }.map { it.first.name })
        silo.bunches = { emptyList() }; again(tv)
        assertEquals(listOf("All channels", "Entertainment", "Sports", "Entertainment (more)"), tv.named().map { it.first })
    }

    @Test fun carryingOnWithoutOneOrTheOther() = runBlocking {
        // Harbour channels isn't there at all, and never was.
        val was = link; link = null
        val tv = ready()
        assertEquals(listOf("UK: BBC ONE", "UK: BBC TWO", "UK: Sky Sports Main Event"), tv.inList(Lists.ALL).map { it.displayName })
        val ids = tv.inList(Lists.ALL).map { it.id }
        assertEquals("On Silo", tv.later(ids[0]).first().title)
        assertTrue(tv.categories().isEmpty()); assertTrue(tv.feeds(ids[0]).isEmpty()); assertNull(tv.replay(ids[0], 0, 1))
        // Now it is, and it's the same channels.
        link = was; again(tv)
        assertEquals(ids, tv.inList(Lists.ALL).map { it.id })
        val hour = System.currentTimeMillis() / 3_600_000 * 3_600_000
        fun recorded() = runBlocking { tv.window(listOf(tv.channel(ids[0])!!), hour - 5 * 86_400_000L, hour - 4 * 86_400_000L).size }
        assertTrue(recorded() > 5); assertEquals("On Silo", tv.airs(ids[0]).title)
        // It has gone away for a while. What it said about them hasn't.
        link = FarTv.Link("http://127.0.0.1:1", was!!.pass); again(tv)
        assertEquals(listOf(7, 0, 0), tv.inList(Lists.ALL).map { it.rowCatchupDays })
        assertTrue(recorded() > 5); assertEquals("Silo on 900", tv.about(ids[0], tv.airs(ids[0]).start))
        assertTrue(Tv.seat(tv.choose(ids[0]).stream!!.url))
        // The other way about.
        link = was; silo.close(); again(tv)
        assertEquals(ids, tv.inList(Lists.ALL).map { it.id })
        assertNotNull("And it says so", tv.db.sources().all().single().lastError)
    }

    @Test fun whenThereIsNoLiveTvInSilo() = runBlocking {
        silo.live = false
        val tv = tv().also { it.start() }
        fun said() = runBlocking { tv.db.sources().all().singleOrNull()?.lastError }
        until("Never said") { said() != null }
        assertNotNull(said()); assertFalse(tv.ready())
        silo.live = true; silo.only["ann"] = emptySet()
        asked(tv)
        assertEquals("Silo hasn\u2019t given you any channels", said())
        silo.only.clear(); again(tv)
        assertNull(said()); assertTrue(tv.ready())
        // Nobody has said who they are yet, so what was here stays.
        whose = null; again(tv)
        assertEquals(3, tv.inList(Lists.ALL).size); assertNull(said())
    }

    @Test fun whatElseHarbourChannelsHas() = runBlocking {
        val tv = ready()
        val one = tv.on("UK: BBC ONE")
        // Its streams, and which it starts from.
        assertEquals(listOf("UK: BBC ONE FHD", "UK: BBC ONE HD"), tv.feeds(one.id).map { it.name })
        tv.pick(one.id, tv.feeds(one.id).last().id)
        assertTrue(tv.feeds(one.id).first().picked)
        assertTrue("Straight away, as Silo may still have the other one open", tv.choose(one.id).stream!!.url.endsWith("/11.ts"))
        tv.pick(one.id, null)
        // A recording.
        val hour = System.currentTimeMillis() / 3_600_000 * 3_600_000
        assertTrue(tv.replay(one.id, hour - 7_200_000, hour - 3_600_000)!!.url.contains("/timeshift/"))
        assertNull(tv.replay(tv.on("UK: BBC TWO").id, hour - 7_200_000, hour - 3_600_000))
        // Everything the provider has.
        val french = tv.categories().first { "Général" in it.name }
        val une = tv.inList(french.id).single()
        assertEquals("FR: Chaîne Une", une.name)
        assertTrue(tv.choose(Tv.EXACTLY + une.id).stream!!.url.endsWith("/41.ts"))
        assertTrue(tv.nowOn(listOf(une)).single().toString(), tv.nowOn(listOf(une)).single().title.isNotEmpty())
        assertTrue(tv.later(Tv.EXACTLY + une.id).size > 3)
        assertEquals("And after this TV has been off", une.name, tv().channel(Tv.EXACTLY + une.id)?.name)
        tv.star(Tv.EXACTLY + une.id, true)
        assertTrue("Silo hasn't got it, so it can't be one of its favourites", tv.favourites().isEmpty())
        // Taken out of the lists here, and nowhere else.
        tv.hide(one.id, true); again(tv)
        assertEquals(listOf("UK: BBC TWO", "UK: Sky Sports Main Event"), tv.inList(Lists.ALL).map { it.displayName })
    }

    @Test fun findingTheFootball() = runBlocking {
        provider.matches = listOf(Provider.Match("Arsenal", "Chelsea", 1))
        // It has only just asked for the scores, and there weren't any.
        far.tv.context.cacheDir.listFiles { f -> f.name.startsWith("football_") }!!.forEach { it.delete() }
        provider.shows = listOf(Provider.Show("skysportsmainevent.uk", 1, 2, "Live: Arsenal v Chelsea", "Premier League"), Provider.Show("une.fr", 1, 2, "Football: Arsenal - Chelsea", "Premier League"))
        settle("/source/refresh", "{}")
        val kickoff = System.currentTimeMillis() / 3_600_000 * 3_600_000 + 3_600_000
        silo.on = { channel, start -> if (channel == "902" && start == kickoff) "Live: Arsenal v Chelsea" else null }
        val tv = ready()
        tv.matches(listOf(Competition.entries.first())) { _, _ -> }
        val f = tv.keptMatches(listOf(Competition.entries.first())).values.flatten().first()
        val found = tv.mayHave(f, 1).toList().last()
        assertEquals("As it is in the lists here", tv.on("UK: Sky Sports Main Event").id, found.first().channel.id)
        val une = found.first { it.channel.name.contains("Une") }.channel
        assertTrue(tv.choose(une.id).stream!!.url.endsWith("/41.ts"))
        link = FarTv.Link("http://127.0.0.1:1", "no")
        assertEquals(listOf(tv.on("UK: Sky Sports Main Event").id), tv.mayHave(f, 1).toList().last().map { it.channel.id }.take(1))
    }

    @Test fun aChannelMadeFromTheLibrary() = runBlocking {
        silo.channels += PretendSilo.Channel("films", "Film Night", "900", "Ours", made = true)
        silo.on = { channel, _ -> if (channel == "films") "The Long Voyage" else null }
        val tv = ready()
        val films = tv.on("Film Night")
        assertTrue(dev.sysmoon.harbour.tv.data.Lineup.made(films))
        assertNull("Nobody else has it", dev.sysmoon.harbour.tv.data.Lineup.far(films))
        assertEquals("It's in the guide with the rest", "The Long Voyage", tv.nowOn(listOf(films)).single().title)
        val stream = tv.choose(films.id).stream!!
        assertEquals("films", dev.sysmoon.harbour.tv.FromSilo.made(stream.url))
        assertNull("There's only the one way to have it", tv.choose(films.id, setOf(stream.id)).stream)
        silo.plan = { Triple("4217", 2045, 600) }
        val slot = tv.silo.silo.tune("ann", "films")
        assertEquals(Triple("4217", 2045.0, 600L), Triple(slot.file, slot.at, (slot.left + 500) / 1000))
        silo.plan = { null }
        assertEquals("no_program", runCatching { tv.silo.silo.tune("ann", "films") }.exceptionOrNull().let { (it as dev.sysmoon.harbour.tv.net.No).kind })
        // It's still known for what it is while Harbour channels is away.
        link = FarTv.Link("http://127.0.0.1:1", "no")
        again(tv)
        assertTrue(dev.sysmoon.harbour.tv.data.Lineup.made(tv.on("Film Night")))
        // And a favourite like any other.
        assertTrue(tv.supply.star(films, true))
    }

    @Test fun whatSiloMakesOfWhatsOn() = runBlocking {
        // Whatever time it is here, everything is half way through, which is too late to start on the film.
        silo.past = Math.floorMod(System.currentTimeMillis() - 30 * 60_000, 3_600_000L)
        val tv = ready()
        silo.kinds = { c -> if (c == "902") "\"kind\":\"movie\",\"star_rating\":\"8.1/10\"" else null }
        val on = tv.silo.silo.onNow(silo.channels.first().let { "ann" }).associateBy { it.channel }
        assertEquals("movie" to 8.1, on.getValue("902").let { it.kind to it.stars })
        assertTrue("The big channels fill it up", tv.supply.popular().any { it.why == "Widely watched" })
    }
}
