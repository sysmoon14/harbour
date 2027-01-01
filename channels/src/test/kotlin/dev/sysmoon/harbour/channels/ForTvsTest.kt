package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.SportsGuides
import dev.sysmoon.harbour.tv.net.Far
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What a TV that has its channels from Silo gets from here: all that Silo can't tell it, or do. */
class ForTvsTest {
    @get:Rule val folder = TemporaryFolder()
    private val provider = Provider().start()
    private val pia = PretendPia().start().also { it.reach(provider.port) }
    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private lateinit var it: Channels
    private lateinit var pass: String
    private val outside = FootballData.api to SportsGuides.site

    @Before fun first() {
        FootballData.api = provider.scores; SportsGuides.site = "${provider.url}/nothing/"
        provider.streams = provider.streams.map { s -> if (s.id == 12) Provider.Stream(12, s.name, s.guide, s.category, days = 7) else s }
        val dir = folder.newFolder()
        dir.resolve("sky_lineup_v3_45.json").writeText("""[{"number":101,"title":"BBC One HD","genre":3,"sid":"1"},{"number":102,"title":"BBC Two HD","genre":3,"sid":"2"},{"number":401,"title":"SkySpMainEvHD","genre":7,"sid":"3"}]""")
        it = Channels(dir, 0, "2468") { Vpn(it, pia.pia(), "${PretendPia.TUNNEL}/tunnel") }.also { it.start() }
        // The VPN has never been turned on, and a TV can come for its channels all the same.
        assertEquals("One that means to go through it can't", 400, page("/welcome", """{"name":"Lounge"}""").first)
        pass = page("/welcome", """{"name":"Lounge","channels":true}""").second.text("pass")!!
    }
    @After fun last() { it.stop(); provider.stop(); pia.stop(); outside.let { (scores, guides) -> FootballData.api = scores; SportsGuides.site = guides } }

    private val home get() = "http://127.0.0.1:${it.web.port}"
    private fun page(path: String, body: String = "{}") = http.newCall(Request.Builder().url("$home/api$path").header("X-Key", it.kept.now.key).post(body.toRequestBody("application/json".toMediaType())).build()).execute()
        .use { it.code to Json.parseToJsonElement(it.body!!.string()).jsonObject }
    private fun until(what: String, so: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!so()) { if (System.currentTimeMillis() > end) error(what); Thread.sleep(50) } }
    private fun settle(path: String, body: String) { assertEquals(200, page(path, body).first); until("Still busy") { !page("").second.yes("busy") } }
    private fun add(url: String = provider.url) {
        settle("/source", """{"name":"Mine","type":"XTREAM","url":"$url","username":"${Provider.USER}","password":"${Provider.PASS}","hours":12}""")
        settle("/sky", """{"on":true,"region":45}""")
    }

    private fun ask(what: String, body: String? = null, pass: String = this.pass) = http.newCall(Request.Builder().url("$home/tv/$what").header("X-Tv", pass).apply { if (body != null) post(body.toRequestBody()) }.build()).execute()
    private fun <T> get(what: String, kind: KSerializer<T>, body: String? = null): T = ask(what, body).use { r -> val said = r.body!!.string(); assertEquals(said, 200, r.code); Far.json.decodeFromString(kind, said) }
    private fun channels() = get("channels", Far.Channels.serializer())
    private fun play(id: String, more: String = "") = get("play?id=${java.net.URLEncoder.encode(id, "UTF-8")}$more", Far.Play.serializer())
    private fun Far.Play.end() = url?.substringAfterLast('/')
    private fun row(name: String) = channels().channels.first { it.name == name }.row
    private fun shows() = System.currentTimeMillis().let { now -> get("listings", Far.Listings.serializer(), """{"keys":["bbcone.uk","bbctwo.uk","skysportsmainevent.uk"],"from":${now - 7 * 86_400_000L},"until":${now + 86_400_000}}""").on }

    @Test fun whatSiloWasToldAndAllItWasnt() {
        assertEquals("Nothing to tell yet", 503, ask("channels").use { it.code })
        add()
        val told = channels()
        assertEquals(listOf("UK: BBC ONE", "UK: BBC TWO", "UK: Sky Sports Main Event"), told.channels.map { it.name })
        assertEquals(listOf(101, 102, 401), told.channels.map { it.number })
        assertEquals(listOf("Entertainment", "Entertainment", "Sports"), told.channels.map { it.group })
        assertEquals(listOf(1080, 1080, 2160), told.channels.map { it.lines })
        assertEquals(listOf(2, 1, 2), told.channels.map { it.streams })
        assertEquals(listOf(7, 0, 0), told.channels.map { it.days })
        assertEquals("bbcone.uk", told.channels.first().key)
        assertFalse(told.channels.any { it.bbc })
        // Silo calls them just the same, which is how a TV tells which is which.
        val list = http.newCall(Request.Builder().url("$home/silo/${it.kept.now.token}/list.m3u").build()).execute().use { it.body!!.string() }
        for (c in told.channels) assertTrue(c.name, """tvg-chno="${c.number}" group-title="${c.group}",${c.name}""" in list || """tvg-name="${c.name}"""" in list)

        val shows = shows()
        assertEquals(setOf("bbcone.uk", "bbctwo.uk", "skysportsmainevent.uk"), shows.keys)
        assertTrue(shows.all { (key, all) -> all.size > 5 && all.all { it.about == "On $key" } })
        assertEquals("It's known by the same", told.guide, channels().guide)
        provider.guideTitle = "News at Ten"
        settle("/source/refresh", "{}")
        assertTrue("There may be others now", channels().guide > told.guide)
        assertTrue(shows().values.flatten().all { it.title.startsWith("News at Ten") })
    }

    @Test fun onlyATvThatHasBeenLetIn() {
        add()
        for (what in listOf("channels", "play?id=1", "groups")) for (p in listOf("", "guess")) assertEquals(what, 401, ask(what, pass = p).use { it.code })
        assertEquals(404, ask("something").use { it.code })
        assertEquals("It says so, for a TV that has one from before", true, http.newCall(Request.Builder().url("$home/api/way").header("X-Tv", pass).build()).execute().use { Json.parseToJsonElement(it.body!!.string()).jsonObject }.yes("tv"))
        for (what in listOf("play", "replay?id=1", "group", "streams", "well")) assertEquals(what, 400, ask(what).use { it.code })
        for (what in listOf("pick", "listings", "match", "showed")) for (body in listOf("", "{}", "[]", "nonsense")) assertEquals("$what $body", 400, ask(what, body).use { it.code })
    }

    @Test fun playingOneStraightFromHere() {
        add()
        val main = row("UK: Sky Sports Main Event")
        assertEquals("22.ts", play(main).end())
        assertEquals("21.ts", play(main, "&tried=${play(main).id}").end())
        assertEquals("21.ts", play(main, "&most=1080").end())
        assertNull(play(main, "&tried=${play(main).id},${play(main, "&tried=${play(main).id}").id}").url)
        assertFalse("There's no VPN to go by", play(main).round)
        provider.inUse.set(2)
        assertEquals("Nobody is waiting for it, and others are watching", true to null, play(main, "&polite=true").let { it.full to it.url })
        assertEquals("22.ts", play(main).end())
        assertNull(play("nothing").url)
    }

    /** iPlayer, as far as anybody here can tell. [says] is what it has for each of its services. */
    private fun iplayer(says: (String) -> String?, then: () -> Unit) {
        val real = BbcIplayer.selector to BbcIplayer.listings
        BbcIplayer.selector = provider.url; BbcIplayer.listings = "${provider.url}/nothing"
        provider.videos["/asn/1/"] = { x ->
            val service = x.requestURI.path.substringAfter("/vpid/").substringBefore('/')
            val body = (says(service)?.let { """{"media":[{"kind":"video","bitrate":"5000","connection":[{"transferFormat":"hls","priority":"1","href":"$it"}]}]}""" } ?: """{"result":"geolocation"}""").toByteArray()
            x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        try {
            add(); settle("/source", """{"name":"BBC iPlayer","type":"BBC","url":"bbc_one_north_west","hours":12}"""); then()
        } finally { real.let { (selector, listings) -> BbcIplayer.selector = selector; BbcIplayer.listings = listings } }
    }

    @Test fun theBbcsOwnComeFromIplayer() = iplayer({ "https://bbc.example/$it.m3u8" }) {
        val told = channels().channels
        assertEquals("They're where they were", listOf("UK: BBC ONE" to 101, "UK: BBC TWO" to 102, "UK: Sky Sports Main Event" to 401), told.map { it.name to it.number })
        assertEquals("And a TV knows to come here for them", listOf(true, true, false), told.map { it.bbc })
        assertEquals(listOf(3, 2, 2), told.map { it.streams })
        val (one, two) = told
        provider.inUse.set(2)
        val p = play(one.row, "&polite=true")
        assertEquals("None of the provider's are used for it", "https://bbc.example/bbc_one_north_west.m3u8", p.url)
        assertTrue(p.straight && !p.round)
        provider.inUse.set(0)
        assertEquals("bbc_two_hd.m3u8", play(two.row).end())
        assertEquals("The provider's are there if it won't play", "12.ts", play(one.row, "&tried=${p.id}").end())
        assertEquals(listOf("BBC iPlayer", "1080p", "720p"), get("streams?id=${one.row}", Far.Streams.serializer()).streams.map { it.quality })

        // Silo may not be able to play it.
        val list = http.newCall(Request.Builder().url("$home/silo/${it.kept.now.token}/list.m3u").build()).execute().use { it.body!!.string() }
        val silo = Regex("""channel-id="([^"]+)".* tvg-name="UK: BBC TWO"""").find(list)!!.groupValues[1]
        fun silo() = http.newCall(Request.Builder().url("$home/silo/${it.kept.now.token}/play/$silo").build()).execute().use { it.header("Location")!!.substringAfterLast('/') }
        assertEquals("13.ts", silo())
        assertEquals("But it's better than nothing", "bbc_two_hd.m3u8", silo())

        // Somebody would sooner have the provider's, and that's by way of Silo like any other.
        val hd = get("streams?id=${one.row}", Far.Streams.serializer()).streams.last()
        get("pick", Far.Streams.serializer(), """{"id":"${one.row}","stream":"${hd.id}"}""")
        assertEquals("11.ts", play(one.row).end())
        assertFalse(channels().channels.first().bbc)
    }

    @Test fun withoutIplayerItIsTheProviders() = iplayer({ null }) {
        val one = channels().channels.first()
        fun asked() = provider.visitors.count { "/mediaselector/" in it.second }
        assertEquals("12.ts", play(one.row).end())
        val so = asked()
        assertTrue(so > 0)
        assertEquals("12.ts", play(one.row).end())
        assertEquals("Nobody waits for it to say no again", so, asked())
    }

    @Test fun aRecording() {
        add()
        val hour = System.currentTimeMillis() / 3_600_000 * 3_600_000
        val got = get("replay?id=${row("UK: BBC ONE")}&start=${hour - 7_200_000}&stop=${hour - 3_600_000}&at=${hour - 5_400_000}", Far.Play.serializer())
        assertTrue(got.url, Regex(".*/timeshift/.*/30/\\d{4}-\\d\\d-\\d\\d:\\d\\d-\\d\\d/12\\.ts").matches(got.url!!))
        assertNull("There are none of this one", get("replay?id=${row("UK: BBC TWO")}&start=${hour - 7_200_000}&stop=${hour - 3_600_000}&at=${hour - 7_200_000}", Far.Play.serializer()).url)
    }

    @Test fun aRecordingFromAProviderThatWantsAskingTheOtherWay() {
        provider.videos["/timeshift.php"] = { x -> x.sendResponseHeaders(200, 4); x.responseBody.use { it.write("film".toByteArray()) } }
        add()
        val hour = System.currentTimeMillis() / 3_600_000 * 3_600_000
        fun url() = get("replay?id=${row("UK: BBC ONE")}&start=${hour - 7_200_000}&stop=${hour - 3_600_000}&at=${hour - 5_400_000}", Far.Play.serializer()).url!!
        assertTrue(url(), Regex(".*/streaming/timeshift\\.php\\?username=.*&stream=12&start=.*&duration=30").matches(url()))
        val so = provider.visitors.count { "timeshift" in it.second }
        url(); assertEquals("It only has to be found out once", so, provider.visitors.count { "timeshift" in it.second })
    }

    @Test fun choosingWhichStreamItStartsFrom() {
        add()
        val one = row("UK: BBC ONE")
        val silo = Regex("""channel-id="([^"]+)".* tvg-name="UK: BBC ONE"""").find(http.newCall(Request.Builder().url("$home/silo/${it.kept.now.token}/list.m3u").build()).execute().use { it.body!!.string() })!!.groupValues[1]
        fun silo() = http.newCall(Request.Builder().url("$home/silo/${it.kept.now.token}/play/$silo").build()).execute().use { it.header("Location")!!.substringAfterLast('/') }
        assertEquals("12.ts", silo())
        val all = get("streams?id=$one", Far.Streams.serializer()).streams
        assertEquals(listOf("UK: BBC ONE FHD", "UK: BBC ONE HD"), all.map { it.name })
        val hd = all.last()
        // It's back within seconds, and not because the other one didn't work.
        assertTrue(get("pick", Far.Streams.serializer(), """{"id":"$one","stream":"${hd.id}"}""").streams.first { it.id == hd.id }.picked)
        assertEquals("11.ts", silo())
        assertFalse(get("pick", Far.Streams.serializer(), """{"id":"$one"}""").streams.any { it.picked })
        assertEquals("12.ts", silo())
        // Nor when a TV had it up and has come back to it. If nobody says so, it's taken to be the stream.
        get("well?id=$one", Far.Play.serializer())
        assertEquals("12.ts", silo())
        assertEquals("11.ts", silo())
    }

    @Test fun everythingElseTheProviderHas() {
        add()
        val groups = get("groups", Far.Groups.serializer()).groups
        val french = groups.first { it.name.contains("Général") }
        assertEquals(1, french.count)
        val une = get("group?id=${java.net.URLEncoder.encode(french.id, "UTF-8")}", Far.Channels.serializer()).channels.single()
        assertEquals("FR: Chaîne Une", une.name)
        assertEquals("41.ts", play("=" + une.row).end())
        assertEquals(une.row, get("channel?id=${une.row}", Far.Channels.serializer()).channels.single().row)
        val hour = System.currentTimeMillis() / 3_600_000 * 3_600_000
        val on = get("listings", Far.Listings.serializer(), """{"keys":["une.fr","nobody"],"from":${hour + 60_000},"until":${hour + 120_000}}""").on
        assertEquals("On une.fr", on.getValue("une.fr").single().about)
        assertFalse("nobody" in on)
    }

    @Test fun whatsShowingAMatch() {
        provider.shows = listOf(Provider.Show("skysportsmainevent.uk", 19, 3, "Live Premier League", "Arsenal take on Everton at the Emirates."))
        provider.streams += Provider.Stream(61, "EPL 04: Arsenal v Everton", null, 6)
        add()
        val kickoff = System.currentTimeMillis() / 3_600_000 * 3_600_000 + 20 * 3_600_000
        fun side(id: Int, name: String) = """{"id":"$id","name":"$name","short":"$name","abbr":"${name.take(3).uppercase()}"}"""
        fun match(competition: String) = """{"id":"m","competition":"$competition","kickoff":$kickoff,"home":${side(1, "Arsenal")},"away":${side(2, "Everton")}}"""
        val lines = ask("match", match("PREMIER_LEAGUE")).use { it.body!!.string() }.lines().filter { it.isNotEmpty() }.map { Far.json.decodeFromString(Far.Leads.serializer(), it).leads }
        assertTrue(lines.last().toString(), lines.last().map { it.name }.containsAll(listOf("EPL 04: Arsenal v Everton", "UK: Sky Sports Main Event")))
        assertEquals("61.ts", play("=" + lines.last().first { "EPL 04" in it.name }.channel.row).end())
        assertEquals("One that's newer than this", "", ask("match", match("SPACE_LEAGUE")).use { it.body!!.string() })
        ask("showed", """{"competition":"PREMIER_LEAGUE","rows":["${lines.last().first { "EPL 04" in it.name }.channel.row}"]}""").use { assertEquals(200, it.code) }
        assertEquals(1, runBlocking { it.tv.settings.footballPicks() }.getValue(Competition.PREMIER_LEAGUE.name).size)
    }

    @Test fun withTheVpnNothingGoesStraightThere() {
        provider.pictures = "http://pictures.example"
        settle("/vpn", """{"on":true,"username":"${PretendPia.USER}","password":"${PretendPia.PASSWORD}","region":"uk"}""")
        until("It should be up") { page("").second.getValue("vpn").jsonObject.text("stage") == "UP" }
        add("http://tv.example:${provider.port}")
        val told = channels().channels
        assertTrue(told.first().logo, told.all { it.logo!!.startsWith("$home/through/") })
        assertTrue(shows().values.flatten().all { it.picture!!.startsWith("$home/through/") })
        assertTrue(play(told.first().row).let { it.round && it.url!!.startsWith("http://tv.example") })
        assertTrue("Somebody went straight there", provider.visitors.none { (from, what) -> from != PretendPia.FROM && !what.startsWith("/scores") && !what.startsWith("/nothing") })
        pia.stop()
        until("It should be down") { page("").second.getValue("vpn").jsonObject.text("stage") != "UP" }
        assertEquals(true to null, play(told.first().row).let { it.shut to it.url })
    }

    @Test fun theScoresAndWhatToSuggest() {
        // One that has begun, on a channel that says so, and one for later.
        provider.matches = listOf(Provider.Match("Arsenal", "Chelsea", 0), Provider.Match("Leeds United", "Everton", 5))
        provider.shows = listOf(Provider.Show("skysportsmainevent.uk", 0, 2, "Live: Arsenal v Chelsea", "Premier League"))
        add()
        val league = Competition.entries.first().name
        val today = java.time.LocalDate.now().toEpochDay()
        val games = get("scores?of=$league&from=${today - 1}&days=3&age=60000", Far.Games.serializer())
        assertEquals(setOf("Arsenal", "Leeds United"), games.games.map { it.home.name }.toSet())
        assertEquals(null to true, games.error to games.known)
        assertEquals(400, ask("scores?of=TIDDLYWINKS&from=$today&days=1&age=60000").use { it.code })
        val main = row("UK: Sky Sports Main Event")
        val ideas = get("ideas", Far.Ideas.serializer(), """{"who":"p1","follow":["$league"]}""")
        assertEquals(listOf("BBC ONE", "BBC TWO"), ideas.big.map { id -> channels().channels.first { it.row == id }.name.removePrefix("UK: ") })
        // The first quarter of an hour of the hour is when it's still about to begin, as far as the scores have said.
        if (System.currentTimeMillis() % 3_600_000 < 14 * 60_000) assertEquals(listOf(main to true), ideas.sport.map { it.row to it.sure })
        assertTrue(ideas.usual.isEmpty() && ideas.failing.isEmpty())
        assertTrue("Nothing followed", get("ideas", Far.Ideas.serializer(), """{"who":"p1"}""").sport.isEmpty())
        val two = row("UK: BBC TWO")
        assertEquals("Once can happen to anybody", emptyList<String>(), get("failed", Far.Play.serializer(), """{"id":"$two","stream":"${play(two).id}"}""").let { get("ideas", Far.Ideas.serializer(), """{"who":"p1"}""").failing })
        runBlocking { val now = System.currentTimeMillis(); it.tv.settings.setStreamFailures(play(two).id, listOf(now - 7_200_000, now - 3_600_000), keepAfter = 0) }
        assertEquals(listOf(two), get("ideas", Far.Ideas.serializer(), """{"who":"p1"}""").failing)
    }
}
