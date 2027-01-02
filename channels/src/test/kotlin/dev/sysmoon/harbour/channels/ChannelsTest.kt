package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.SportsGuides
import androidx.room.useWriterConnection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.StringReader
import java.util.zip.GZIPInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** The whole of it, from a provider at one end to what Silo gets at the other. */
class ChannelsTest {
    @get:Rule val folder = TemporaryFolder()
    private val provider = Provider().start()
    private val running = ArrayList<Channels>()
    private val http = OkHttpClient.Builder().followRedirects(false).build()

    /** Sky's line-up as it's kept for a day, so nothing here goes out to Sky. */
    private fun begin(name: String = "one"): Channels {
        val dir = folder.root.resolve(name).apply { mkdirs() }
        dir.resolve("sky_lineup_v3_45.json").writeText("""[{"number":101,"title":"BBC One HD","genre":3,"sid":"1"},{"number":102,"title":"BBC Two HD","genre":3,"sid":"2"},{"number":401,"title":"SkySpMainEvHD","genre":7,"sid":"3"}]""")
        return Channels(dir, 0, PIN).also { it.start(); running += it }
    }
    private lateinit var it: Channels
    /** Nothing here goes out for scores or other countries' guides either. */
    private val outside = FootballData.api to SportsGuides.site
    @Before fun first() { FootballData.api = provider.scores; SportsGuides.site = "${provider.url}/nothing/"; it = begin() }
    @After fun last() { running.forEach { it.stop() }; provider.stop(); outside.let { (scores, guides) -> FootballData.api = scores; SportsGuides.site = guides } }

    private fun Channels.get(path: String, vararg headers: Pair<String, String>) = http.newCall(Request.Builder().url("http://127.0.0.1:${web.port}$path").apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute()
    private fun Channels.silo(what: String) = get("/silo/${kept.now.token}/$what")
    private fun Channels.ask(path: String, body: String = "{}", key: String = kept.now.key): Pair<Int, JsonObject> =
        http.newCall(Request.Builder().url("http://127.0.0.1:${web.port}/api$path").header("X-Key", key).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code to Json.parseToJsonElement(it.body!!.string()).jsonObject }
    private fun Channels.state() = ask("").second

    /** Asks for something, then waits until all that came of it is done. */
    private fun Channels.settle(path: String, body: String): JsonObject {
        val (status, said) = ask(path, body)
        assertEquals(said.toString(), 200, status)
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) { Thread.sleep(100); state().let { s -> if (!s.getValue("busy").jsonPrimitive.boolean) return s } }
        error("Still busy: ${state()}")
    }
    private fun Channels.add() = settle("/source", """{"name":"Mine","type":"XTREAM","url":"${provider.url}","username":"${Provider.USER}","password":"${Provider.PASS}","hours":12}""")
    private fun Channels.sky() = settle("/sky", """{"on":true,"region":45}""")
    private fun Channels.list() = silo("list.m3u").use { assertEquals(200, it.code); it.body!!.string() }
    private fun ids(list: String) = Regex("""channel-id="([^"]+)".* tvg-name="([^"]*)"""").findAll(list).associate { it.groupValues[2] to it.groupValues[1] }

    @Test fun fromAProviderToSilo() {
        assertEquals("There's no list until there are channels", 503, it.silo("list.m3u").use { it.code })
        it.add(); it.sky()
        val list = it.list()
        // Sky's channels and nothing else, in Sky's order, with every copy of a channel in the one row.
        assertEquals(listOf("BBC ONE", "BBC TWO", "Sky Sports Main Event"), ids(list).keys.map { it.removePrefix("UK: ") })
        assertTrue(list, """tvg-chno="101" group-title="Entertainment"""" in list && """tvg-chno="401" group-title="Sports"""" in list)
        assertFalse("A login has got into the list", Provider.PASS in list || Provider.USER in list)
        assertTrue(list, "http://127.0.0.1:${it.web.port}/silo/${it.kept.now.token}/play/" in list)

        val guide = it.get("/silo/${it.kept.now.token}/guide.xml", "Accept-Encoding" to "gzip").use { r -> assertEquals("gzip", r.header("Content-Encoding")); GZIPInputStream(r.body!!.byteStream()).reader().readText() }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(org.xml.sax.InputSource(StringReader(guide)))
        val told = doc.getElementsByTagName("channel").let { l -> List(l.length) { i -> l.item(i).attributes.getNamedItem("id").nodeValue } }
        assertEquals("The guide and the list call channels the same", ids(list).values.toList(), told)
        val shows = doc.getElementsByTagName("programme")
        assertTrue("${shows.length} programmes", shows.length in 90..96)
        assertTrue(shows.item(0).textContent, shows.item(0).textContent.startsWith("News at Six & more"))
    }

    @Test fun halfAGuideDoesntPassForAllOfIt() {
        it.add(); it.sky(); it.silo("list.m3u").close()
        kotlinx.coroutines.runBlocking { it.tv.db.useWriterConnection { c -> c.usePrepared("DROP TABLE programmes") { s -> s.step() } } }
        for (how in listOf("identity", "gzip")) it.get("/silo/${it.kept.now.token}/guide.xml", "Accept-Encoding" to how).use { r ->
            assertEquals(how, 200, r.code)
            assertThrows(how, java.io.IOException::class.java) { r.body!!.bytes() }
        }
    }

    /** A TV that has its channels from here reads this guide as it would a provider's. */
    @Test fun programmesHaveTheirPictures() {
        provider.pictures = "http://pictures.example"
        it.add(); it.sky()
        val told = ArrayList<dev.sysmoon.harbour.tv.parse.XmltvProgramme>()
        it.silo("guide.xml").use { r -> kotlinx.coroutines.runBlocking { dev.sysmoon.harbour.tv.parse.XmltvParser.parse(r.body!!.byteStream()) { told += it } } }
        assertTrue("${told.size} programmes", told.size in 90..96)
        for (p in told) assertTrue("${p.title}: ${p.picture}", Regex("http://pictures\\.example/[a-z]+\\.uk/${p.title.substringAfterLast(' ')}\\.jpg\\?w=1&h=2").matches(p.picture.orEmpty()))
    }

    @Test fun aGroupWithAListOfItsOwnComesAfterSkys() {
        it.add(); it.sky()
        it.settle("/groups", """{"use":["UK | General","UK | Sports","UK | Odds and ends"],"own":["UK | Odds and ends"]}""")
        val list = it.list()
        assertEquals("UK: Fish & Chips 'TV'", ids(list).keys.last())
        assertTrue(list, """group-title="UK | Odds and ends"""" in list)
    }

    @Test fun withoutSkyEverythingThatIsUsedIsThere() {
        it.add()
        assertEquals(5, ids(it.list()).size)
        it.settle("/groups", """{"use":["FR | Général"],"own":[]}""")
        assertEquals(listOf("FR: Chaîne Une"), ids(it.list()).keys.toList())
    }

    @Test fun siloIsSentToTheProvider() {
        it.add(); it.sky()
        val main = ids(it.list()).getValue("UK: Sky Sports Main Event")
        fun play() = it.silo("play/$main").use { r -> r.code to r.header("Location") }
        val live = "${provider.url}/live/${Provider.USER}/${Provider.PASS}"
        assertEquals(302 to "$live/22.ts", play())
        assertEquals("Back at once, so on to the other copy", 302 to "$live/21.ts", play())
        val next = it.ask("/channel", """{"id":"${row(main)}"}""").second.getValue("streams").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertEquals("What failed isn't first any more", "UK: Sky Sports Main Event FHD", next.first())
        assertEquals(404, it.silo("play/nothing").use { it.code })
    }

    @Test fun nobodyLosesTheirStream() {
        it.add(); it.sky()
        val one = ids(it.list()).values.first()
        provider.inUse.set(2)
        assertEquals("Silo counts its own", 302, it.silo("play/$one").use { it.code })
        it.ask("/options", """{"ask":true}""")
        assertEquals(509, it.silo("play/$one").use { it.code })
        assertTrue("2 of 2" in Logs.dump())
    }

    @Test fun aChannelIsStillItselfWhenTheProviderRenamesIt() {
        it.add(); it.sky()
        val before = ids(it.list())
        provider.streams = provider.streams.map { s -> if (s.id == 13) Provider.Stream(13, "UK | BBC TWO (FHD)", "bbc2.uk", 1) else s }
        it.settle("/source/refresh", "{}")
        val after = it.list()
        assertTrue(after, before.getValue("UK: BBC TWO") in after)
    }

    @Test fun aPickedStreamAndAHiddenChannel() {
        it.add(); it.sky()
        val names = ids(it.list())
        val (one, two) = names.getValue("UK: BBC ONE") to names.getValue("UK: BBC TWO")
        val hd = it.ask("/channel", """{"id":"${row(one)}"}""").second.getValue("streams").jsonArray.map { it.jsonObject }.first { it.getValue("name").jsonPrimitive.content == "UK: BBC ONE HD" }.getValue("id").jsonPrimitive.content
        it.ask("/channel", """{"id":"${row(one)}","stream":"$hd"}""")
        assertTrue(it.silo("play/$one").use { it.header("Location")!! }.endsWith("/11.ts"))
        it.ask("/channel", """{"id":"${row(two)}","hide":true}""")
        assertFalse(two in it.list())
        assertEquals(404, it.silo("play/$two").use { it.code })
    }
    private fun row(name: String) = it.kept.now.names.first { it.id == name }.row

    @Test fun aBackupGoesFromOneToAnother() {
        it.add(); it.sky()
        it.settle("/groups", """{"use":["UK | General","UK | Sports"],"own":[]}""")
        val hidden = ids(it.list()).getValue("UK: BBC TWO")
        it.ask("/channel", """{"id":"${row(hidden)}","hide":true}""")
        val backup = it.ask("/backup", """{"logins":true}""").second
        assertTrue(Provider.PASS in backup.toString())
        assertFalse(Provider.PASS in it.ask("/backup", """{"logins":false}""").second.toString())

        val other = begin("two")
        val s = other.settle("/restore", """{"setup":$backup}""")
        assertEquals(7, s.getValue("sources").jsonArray.single().jsonObject.getValue("count").jsonPrimitive.int + 2)
        assertEquals(listOf("BBC ONE", "Sky Sports Main Event"), ids(other.list()).keys.map { it.removePrefix("UK: ") })
        assertEquals(400, other.ask("/restore", """{"setup":{"something":"else"}}""").first)
    }

    // ---- Football: a match tomorrow, on a French channel, a club's own and one that's just for it

    private fun match() {
        provider.matches = listOf(Provider.Match("Arsenal", "Everton", 20))
        provider.shows = listOf(Provider.Show("bein1.fr", 20, 2, "Premier League", "Arsenal - Everton, en direct."), Provider.Show("bein2.fr", 20, 2, "Tennis", "Le tournoi."),
            Provider.Show("skysportsmainevent.uk", 19, 3, "Live Premier League", "Arsenal take on Everton at the Emirates."))
        provider.streams += listOf(Provider.Stream(51, "beIN Sports 1 FHD", "bein1.fr", 5), Provider.Stream(52, "beIN Sports 2 FHD", "bein2.fr", 5),
            Provider.Stream(61, "EPL 04: Arsenal v Everton", null, 6), Provider.Stream(62, "EPL 05", null, 6), Provider.Stream(71, "UK: Everton TV", null, 7))
        val since = System.currentTimeMillis()
        it.add(); it.sky(); it.settle("/groups", """{"use":["UK | General","UK | Sports"],"own":[]}""")
        looked(since)
    }
    private fun football() = it.state().getValue("football").jsonObject
    /** Waits until it has looked for the matches since [since], and has nothing more to do. */
    private fun looked(since: Long): JsonObject {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) { it.state().let { s -> val f = s.getValue("football").jsonObject; if (!s.getValue("busy").jsonPrimitive.boolean && !f.getValue("looking").jsonPrimitive.boolean && (f.getValue("at").jsonPrimitive.longOrNull ?: 0) > since) return f }; Thread.sleep(100) }
        error("It hasn't looked: ${football()}")
    }
    private fun counts() = football().getValue("parts").jsonArray.map { it.jsonObject.getValue("count").jsonPrimitive.int }

    @Test fun footballIsOnlyGivenToSiloWhenItsAskedFor() {
        match()
        assertEquals("A channel, a club and an event have been found", listOf(1, 1, 1), counts())
        val before = it.list()
        assertEquals(listOf("UK: BBC ONE", "UK: BBC TWO", "UK: Sky Sports Main Event"), ids(before).keys.toList())

        it.ask("/options", """{"football":true}""")
        val list = it.list()
        assertEquals("After the others", before.trim(), list.lines().take(before.trim().lines().size).joinToString("\n"))
        assertEquals(listOf("FR | beIN Sports 1", "UK: Everton TV", "EPL 04: Arsenal v Everton"), ids(list).keys.toList().drop(3))
        for ((name, group) in listOf("FR | beIN Sports 1" to "Football", "UK: Everton TV" to "Football clubs", "EPL 04: Arsenal v Everton" to "Football events")) assertTrue(list, """tvg-name="$name" group-title="$group"""" in list)
        assertEquals(listOf(1, 1, 1), counts())

        val guide = it.silo("guide.xml").use { it.body!!.string() }
        assertTrue("The teams are in the titles", "<title>Premier League: Arsenal v Everton</title>" in guide && "<title>Live Premier League: Arsenal v Everton</title>" in guide)
        // Its group is hidden everywhere else, and it still plays.
        assertTrue(it.silo("play/${ids(list).getValue("EPL 04: Arsenal v Everton")}").use { it.header("Location")!! }.endsWith("/61.ts"))

        it.ask("/options", """{"football":false}""")
        assertEquals(before, it.list())
    }

    @Test fun aChannelThatsAlreadyThereIsntAddedAgain() {
        match()
        provider.shows += Provider.Show("another.uk", 19, 3, "Live Premier League", "Arsenal take on Everton at the Emirates.")
        provider.shows += Provider.Show("another.fr", 20, 2, "Premier League", "Arsenal - Everton, en direct.")
        // "EPL 01" could well be it, and is one of those set up for a match even while it doesn't say which.
        provider.streams += listOf(Provider.Stream(55, "UK: Sky Sports Main Event SD", "another.uk", 2), Provider.Stream(56, "FR: beIN Sports 1 SD", "another.fr", 5), Provider.Stream(63, "EPL 01", null, 6))
        val since = System.currentTimeMillis()
        it.settle("/source/refresh", "{}"); looked(since)
        assertEquals(listOf(1, 1, 2), counts())
    }

    @Test fun aFootballChannelStaysHiddenIfItWasHiddenByHand() {
        match(); it.ask("/options", """{"football":true}""")
        val events = ids(it.list()).getValue("EPL 04: Arsenal v Everton")
        it.ask("/channel", """{"id":"${row(events)}","hide":true}""")
        assertFalse(events in it.list())
        assertEquals(listOf(1, 1, 0), counts())
    }

    @Test fun anEventIsGoneWhenItIsSomethingElse() {
        match(); it.ask("/options", """{"football":true}""")
        val before = ids(it.list())
        provider.streams = provider.streams.map { s -> when (s.id) { 61 -> Provider.Stream(61, "EPL 04", null, 6); 62 -> Provider.Stream(62, "EPL 05: Everton v Arsenal", null, 6); else -> s } }
        val since = System.currentTimeMillis()
        it.settle("/source/refresh", "{}"); looked(since)
        val after = ids(it.list())
        assertEquals(listOf("FR | beIN Sports 1", "UK: Everton TV", "EPL 05: Everton v Arsenal"), after.keys.toList().drop(3))
        assertEquals("The others are who they were", before.values.toList().dropLast(1), after.values.toList().dropLast(1))
    }

    @Test fun footballIsStillThereWithoutTheScores() {
        match(); it.ask("/options", """{"football":true}""")
        val before = it.list().replace(":${it.web.port}/", "/")
        it.stop(); running.clear()
        FootballData.api = "${provider.url}/nothing"
        val since = System.currentTimeMillis()
        it = Channels(folder.root.resolve("one"), 0).also { it.start(); running += it }
        assertEquals(before, it.list().replace(":${it.web.port}/", "/"))
        looked(since)
        assertEquals(before, it.list().replace(":${it.web.port}/", "/"))
    }

    @Test fun onlyTheCompetitionsThatAreFollowed() {
        match()
        assertTrue(football().getValue("competitions").jsonArray.map { it.jsonObject }.first { it.getValue("id").jsonPrimitive.content == "PREMIER_LEAGUE" }.getValue("on").jsonPrimitive.boolean)
        val since = System.currentTimeMillis()
        it.ask("/options", """{"competitions":["LA_LIGA"]}""")
        assertEquals(0, looked(since).getValue("matches").jsonPrimitive.int)
    }

    @Test fun loginsStayIn() {
        it.add()
        assertFalse(Provider.PASS in it.state().toString())
        val s = it.state().getValue("sources").jsonArray.single().jsonObject
        assertTrue(s.getValue("password").jsonPrimitive.boolean)
        // Saved again without the password, it's the one that was there.
        it.settle("/source", """{"id":${s.getValue("id")},"name":"Yours","type":"XTREAM","url":"${provider.url}","username":"${Provider.USER}","hours":12}""")
        assertEquals("null", it.settle("/source/refresh", "{}").getValue("sources").jsonArray.single().jsonObject.getValue("error").toString())
    }

    @Test fun onlyThoseWhoMayComeIn() {
        assertEquals(401, it.ask("", key = "").first)
        assertEquals(401, it.ask("/backup", """{"logins":true}""", key = "guess").first)
        assertEquals(404, it.get("/silo/guess/list.m3u").use { it.code })
        assertEquals(200, it.get("/").use { it.code })
        assertEquals(it.kept.now.key, it.ask("/unlock", """{"pin":"$PIN"}""", key = "").second.getValue("key").jsonPrimitive.content)
        repeat(5) { _ -> assertEquals(401, it.ask("/unlock", """{"pin":"000000"}""", key = "").first) }
        assertEquals("Even the right one has to wait now", 429, it.ask("/unlock", """{"pin":"$PIN"}""", key = "").first)
    }

    private fun hello(c: Channels) = c.ask("/hello", key = "").second

    @Test fun whoeverOpensANewOneChoosesItsPin() {
        val c = Channels(folder.root.resolve("new"), 0).also { it.start(); running += it }
        assertEquals("""{"new":true,"logged":true}""", hello(c).toString())
        assertEquals(401, c.ask("", key = "").first)
        assertEquals("No PIN isn\u2019t a PIN", 401, c.ask("/unlock", """{"pin":""}""", key = "").first)
        for (bad in listOf("", "12345", "abcdef", "1234567890123")) assertEquals(bad, 400, c.ask("/claim", """{"pin":"$bad"}""", key = "").first)
        assertEquals(c.kept.now.key, c.ask("/claim", """{"pin":"135790"}""", key = "").second.getValue("key").jsonPrimitive.content)
        assertEquals("Only the first can", 401, c.ask("/claim", """{"pin":"246802"}""", key = "").first)
        assertEquals("""{"new":false,"logged":false}""", hello(c).toString())
        assertEquals(200, c.ask("/unlock", """{"pin":"135790"}""", key = "").first)
    }

    @Test fun aPinCanBeChangedByThoseWhoAreIn() {
        val c = Channels(folder.root.resolve("mine").apply { mkdirs(); resolve("something").writeText("") }, 0).also { it.start(); running += it }
        val first = c.kept.now.pin
        assertEquals("There was something there already, so it isn\u2019t for whoever comes first", 6, first.length)
        assertEquals("""{"new":false,"logged":true}""", hello(c).toString())
        assertEquals(401, c.ask("/claim", """{"pin":"135790"}""", key = "").first)
        assertEquals(401, c.ask("/pin", """{"pin":"135790"}""", key = "").first)
        val key = c.kept.now.key
        assertEquals(200, c.ask("/pin", """{"pin":"135790"}""").first)
        assertEquals("Whoever is in stays in", key, c.kept.now.key)
        assertEquals(200, c.ask("/unlock", """{"pin":"135790"}""", key = "").first)
        assertEquals(401, c.ask("/unlock", """{"pin":"$first"}""", key = "").first)
        c.stop(); running -= c
        assertEquals("135790", Kept(folder.root.resolve("mine/channels.json")).now.pin)
    }

    @Test fun aPinInTheSettingsIsChangedThere() {
        assertEquals("""{"new":false,"logged":false}""", hello(it).toString())
        assertEquals(400, it.ask("/pin", """{"pin":"135790"}""").first)
        assertEquals(PIN, it.kept.now.pin)
    }

    @Test fun itIsAllStillThereAfterARestart() {
        it.add(); it.sky()
        val before = it.list().replace(":${it.web.port}/", "/")
        it.stop(); running.clear()
        it = Channels(folder.root.resolve("one"), 0).also { it.start(); running += it }
        assertEquals(before, it.list().replace(":${it.web.port}/", "/"))
    }

    private companion object { const val PIN = "482913" }
}
