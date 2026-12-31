package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.SportsGuides
import dev.sysmoon.harbour.tv.net.Detour
import dev.sysmoon.harbour.tv.net.Shut
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException

/** The VPN and all that goes through it, with a real tunnel to a server that only pretends to be PIA's. */
class VpnTest {
    @get:Rule val folder = TemporaryFolder()
    private val provider = Provider().start()
    private val pia = PretendPia().start().also { it.reach(provider.port) }
    /** The provider, by a name that only the VPN's own server knows. Whoever gets there has been through it. */
    private val there = "http://tv.example:${provider.port}"
    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private lateinit var it: Channels
    private val outside = FootballData.api to SportsGuides.site

    @Before fun first() { FootballData.api = provider.scores; SportsGuides.site = "${provider.url}/nothing/"; it = begin(pia.pia()) }
    @After fun last() { it.stop(); provider.stop(); pia.stop(); outside.let { (scores, guides) -> FootballData.api = scores; SportsGuides.site = guides } }

    private fun begin(with: Pia, program: String = "${PretendPia.TUNNEL}/tunnel") = Channels(folder.newFolder(), 0, "2468") { Vpn(it, with, program) }.also { it.start() }
    private fun again(with: Pia, program: String = "${PretendPia.TUNNEL}/tunnel") { it.stop(); it = begin(with, program) }

    private fun get(url: String, vararg headers: Pair<String, String>) = http.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute()
    private val home get() = "http://127.0.0.1:${it.web.port}"
    private val silo get() = "$home/silo/${it.kept.now.token}"
    private fun ask(path: String, body: String = "{}"): Pair<Int, JsonObject> =
        http.newCall(Request.Builder().url("$home/api$path").header("X-Key", it.kept.now.key).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code to Json.parseToJsonElement(it.body!!.string()).jsonObject }
    private fun said() = ask("").second.getValue("vpn").jsonObject
    private fun turnOn(password: String = PretendPia.PASSWORD) = assertEquals(200, ask("/vpn", """{"on":true,"username":"${PretendPia.USER}","password":"$password","region":"uk"}""").first)
    private fun until(what: String, within: Long = 15_000, so: () -> Boolean) { val end = System.currentTimeMillis() + within; while (!so()) { if (System.currentTimeMillis() > end) error("$what: ${said()}"); Thread.sleep(50) } }
    private fun up() { turnOn(); until("It should be up") { said().text("stage") == "UP" } }
    private fun add() {
        val (status, answer) = ask("/source", """{"name":"Mine","type":"XTREAM","url":"$there","username":"${Provider.USER}","password":"${Provider.PASS}","hours":12}""")
        assertEquals(answer.toString(), 200, status)
        until("The channels should be there", 30_000) { !ask("").second.yes("busy") }
    }
    private fun list() = get("$silo/list.m3u").use { assertEquals(200, it.code); it.body!!.string() }
    private fun ids() = Regex("""channel-id="([^"]+)".* tvg-name="([^"]*)"""").findAll(list()).associate { it.groupValues[2] to it.groupValues[1] }
    private fun play(id: String) = get("$silo/play/$id").use { it.code to it.header("Location") }
    /** Nobody has been to the provider but by the VPN. */
    private fun nobodyElse() = assertEquals("Somebody went straight there", emptyList<Any>(), provider.visitors.filter { (from, what) -> from != PretendPia.FROM && !what.startsWith("/scores") && !what.startsWith("/nothing") })

    /** What a TV does, once it has been let in. */
    private fun tv(pass: String = ask("/welcome", """{"name":"Lounge"}""").second.text("pass")!!) = Detour { Detour.Door("127.0.0.1", it.web.port, pass) }.http
    private fun OkHttpClient.fetch(url: String) = newCall(Request.Builder().url(url).build()).execute()

    @Test fun allThatSiloWatches() {
        val video = ByteArray(3_000_000) { (it * 7).toByte() }
        var agent: String? = null
        provider.videos[".ts"] = { x -> agent = x.requestHeaders.getFirst("User-Agent"); x.responseHeaders.set("Content-Type", "video/mp2t"); x.sendResponseHeaders(200, 0); x.responseBody.write(video); x.close() }
        provider.pictures = "http://pictures.example"
        up(); add()
        val list = list()
        assertFalse("The provider's own pictures would have been fetched without it", "logos.example" in list)
        assertTrue(list, "tvg-logo=\"$silo/through/" in list)
        val guide = get("$silo/guide.xml").use { it.body!!.string() }
        assertFalse("and so would those of what's on", "pictures.example" in guide)
        assertTrue(guide.take(3000), Regex("<icon src=\"${Regex.escape(silo)}/through/[^\"]+/it\\.jpg\"/>").containsMatchIn(guide))
        val (status, to) = play(ids().getValue("UK: BBC TWO"))
        assertEquals(302, status)
        assertTrue(to, to!!.startsWith("$silo/through/") && to.endsWith("/it.ts"))
        assertFalse("A login has got out", Provider.PASS in to)
        get(to, "User-Agent" to "Silo/1.0").use { r ->
            assertEquals(200, r.code)
            assertEquals("video/mp2t", r.header("Content-Type"))
            assertArrayEquals(video, r.body!!.bytes())
        }
        assertEquals("Silo/1.0", agent)
        assertTrue(provider.visitors.any { it.second.endsWith("/13.ts") })
        nobodyElse()
        assertEquals("Anybody's address would do", 404, get(to.replace("/through/", "/through/A")).use { it.code })
    }

    /** Silo gives up on a stream that comes to its end, and tries again with one that was cut off. */
    @Test fun oneThatIsCutShortDoesNotLookFinished() {
        provider.videos["/13.ts"] = { x -> x.sendResponseHeaders(200, 0); x.responseBody.write(ByteArray(500_000)); x.responseBody.flush(); throw IOException("The provider fell over") }
        up(); add()
        get(play(ids().getValue("UK: BBC TWO")).second!!).use { r -> assertThrows(IOException::class.java) { r.body!!.bytes() } }
    }

    @Test fun aPlaylistOfPieces() {
        provider.videos["/13.ts"] = { x -> val s = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:6,\npieces/1.seg?x=1&y=2\n".toByteArray(); x.sendResponseHeaders(200, s.size.toLong()); x.responseBody.write(s); x.close() }
        provider.videos["/pieces/1.seg"] = { x -> x.sendResponseHeaders(206, 4); x.responseBody.write((x.requestHeaders.getFirst("Range") ?: "none").takeLast(4).toByteArray()); x.close() }
        up(); add()
        val said = get(play(ids().getValue("UK: BBC TWO")).second!!).use { assertEquals("application/vnd.apple.mpegurl", it.header("Content-Type")); it.body!!.string() }
        assertFalse(said, "tv.example" in said || "\npieces" in said)
        assertTrue(said, "URI=\"$silo/through/" in said)
        get(said.lines().single { it.startsWith("http") }, "Range" to "bytes=0-1234").use { assertEquals(206 to "1234", it.code to it.body!!.string()) }
        nobodyElse()
    }

    @Test fun aProviderCannotHaveItFetchWhatIsOnThisNetwork() {
        val secret = "${provider.url}/router"
        provider.videos["/router"] = { x -> x.sendResponseHeaders(200, 6); x.responseBody.write("secret".toByteArray()); x.close() }
        provider.videos["/away.ts"] = { x -> x.responseHeaders.set("Location", secret); x.sendResponseHeaders(302, -1); x.close() }
        provider.videos["/13.ts"] = { x -> val s = "#EXTM3U\n#EXTINF:6,\n$secret\n#EXTINF:6,\naway.ts\n".toByteArray(); x.sendResponseHeaders(200, s.size.toLong()); x.responseBody.write(s); x.close() }
        up(); add()
        val pieces = get(play(ids().getValue("UK: BBC TWO")).second!!).use { it.body!!.string() }.lines().filter { it.startsWith("http") }
        assertEquals(2, pieces.size)
        for (p in pieces) assertEquals(502, get(p).use { it.code })
        nobodyElse()
    }

    @Test fun aTvGoesThroughIt() {
        provider.videos["/22.ts"] = { x -> x.sendResponseHeaders(200, 5); x.responseBody.write("video".toByteArray()); x.close() }
        up()
        val tv = tv()
        assertEquals("video", tv.fetch("$there/live/22.ts").use { it.body!!.string() })
        nobodyElse()
        assertThrows(UnknownHostException::class.java) { tv.fetch("http://nobody.invalid/") }
        assertThrows(ConnectException::class.java) { tv.fetch("http://tv.example:9/") }
        // What's on this network isn't the VPN's business.
        assertEquals("video", tv.fetch("${provider.url}/live/22.ts").use { it.body!!.string() })
        assertEquals("127.0.0.1", provider.visitors.last().first)
    }

    @Test fun onlyTvsThatWereLetIn() {
        assertEquals("There's nothing to come through yet", 400, ask("/welcome", """{"name":"Lounge"}""").first)
        up()
        assertThrows(Shut::class.java) { tv("a guess").fetch("$there/") }
        assertThrows(Shut::class.java) { tv("").fetch("$there/") }
        assertEquals(401, get("$home/api/way").use { it.code })
        val pass = ask("/welcome", """{"name":"Lounge"}""").second.text("pass")!!
        tv(pass).fetch("$there/").close()
        get("$home/api/way", "X-Tv" to pass).use { r -> val o = Json.parseToJsonElement(r.body!!.string()).jsonObject; assertTrue(o.toString(), o.yes("up")); assertEquals("UK London", o.text("place")) }
        val known = said().getValue("tvs").jsonArray.single().jsonObject
        assertEquals("Lounge", known.text("name"))
        assertTrue("When it was last here", known.number("at") != null)
        assertFalse("What it says is kept", pass in ask("").second.toString() || pass in it.kept.now.toString())
        ask("/tv/remove", """{"id":"${known.text("id")}"}""")
        assertThrows(Shut::class.java) { tv(pass).fetch("$there/") }
        // One that no longer wants it says so itself, and only for itself.
        val (one, two) = List(2) { n -> ask("/welcome", """{"name":"TV $n"}""").second.text("pass")!! }
        fun leave(pass: String) = http.newCall(Request.Builder().url("$home/api/way/leave").header("X-Tv", pass).post("{}".toRequestBody()).build()).execute().use { it.code }
        assertEquals(401, leave("a guess"))
        assertEquals(200, leave(one))
        assertEquals(listOf("TV 1"), said().getValue("tvs").jsonArray.map { it.jsonObject.text("name") })
        assertThrows(Shut::class.java) { tv(one).fetch("$there/") }
        tv(two).fetch("$there/").close()
        assertEquals("Nobody else could have come in with a guess", listOf(PretendPia.FROM), provider.visitors.map { it.first }.distinct())
    }

    @Test fun itComesBackWhenTheServerForgetsIt() {
        up(); add()
        val one = ids().getValue("UK: BBC TWO")
        val tv = tv()
        pia.open = false
        pia.forget()
        assertThrows(Shut::class.java) { tv.fetch("$there/") }
        until("It should have noticed") { said().text("stage") != "UP" }
        assertEquals("Without it nothing is sent anywhere, and no stream is blamed", 503 to null, play(one))
        assertThrows(Shut::class.java) { tv.fetch("$there/") }
        pia.open = true
        until("It should be back") { said().text("stage") == "UP" }
        assertEquals(302, play(one).first)
        tv.fetch("$there/").close()
        nobodyElse()
    }

    @Test fun aLoginThatIsNoGood() {
        turnOn("wrong")
        until("It should have been turned away") { said().text("stage") == "DOWN" }
        assertEquals("PIA didn\u2019t accept that username and password", said().text("trouble"))
        Thread.sleep(1_500)
        assertEquals("It's no use trying that again, and PIA would mind", 1, pia.logins.size)
        val began = System.currentTimeMillis()
        assertThrows(Shut::class.java) { it.vpn.round!!.fetch("$there/") }
        assertTrue("Nobody should wait for that", System.currentTimeMillis() - began < 1_000)
        up()
        // It's never said again, and one that's left empty is the one there was.
        assertFalse(PretendPia.PASSWORD in ask("").second.toString())
        assertTrue(said().yes("password"))
        assertEquals(200, ask("/vpn", """{"on":true,"username":"${PretendPia.USER}","password":"","region":"uk"}""").first)
        assertEquals("Somebody else's login has a password of its own", 400, ask("/vpn", """{"on":true,"username":"p7654321","password":"","region":"uk"}""").first)
        nobodyElse()
    }

    @Test fun aTokenThatHasRunOut() {
        up()
        assertEquals(1, pia.registered)
        pia.tokens.clear()
        pia.forget()
        // As it's new it isn't asked for again, so as not to have the account locked.
        assertThrows(Shut::class.java) { it.vpn.round!!.fetch("$there/") }
        until("It should say why") { said().text("stage") == "DOWN" }
        assertEquals(1, pia.logins.size)
    }

    @Test fun aServerThatIsNotPias() {
        for (with in listOf(PretendPia("somebody-else").start().let { it to it.pia() }, pia to pia.pia(HeldCertificate.Builder().certificateAuthority(0).commonName("Pretend CA").build().certificate))) {
            again(with.second)
            turnOn()
            until("It should have been found out") { said().text("stage") == "DOWN" }
            assertEquals("PIA\u2019s server london401 isn\u2019t answering", said().text("trouble"))
            assertEquals("It was told who we are", 0, with.first.registered)
            if (with.first !== pia) with.first.stop()
        }
    }

    @Test fun turnedOffAndWithoutItsProgram() {
        assertNull("Off, everything goes as it always did", it.vpn.round)
        up()
        assertEquals(200, ask("/vpn", """{"on":false,"username":"${PretendPia.USER}","password":"","region":"uk"}""").first)
        assertEquals("OFF", said().text("stage"))
        assertNull(it.vpn.round)
        again(pia.pia(), "/nowhere/tunnel")
        turnOn()
        until("It should say so") { said().text("stage") == "DOWN" }
        assertThrows(Shut::class.java) { it.vpn.round!!.fetch("$there/") }
        nobodyElse()
    }

    @Test fun whereToConnectTo() {
        assertEquals("Those that are offline are left out", listOf("UK London"), ask("/vpn/places").second.getValue("places").jsonArray.map { it.jsonObject.text("label") })
        assertEquals(400, ask("/vpn", """{"on":true,"username":"x","password":"y","region":""}""").first)
    }
}
