package dev.sysmoon.harbour.channels

import android.content.Context
import dev.sysmoon.harbour.tv.GuideJobs
import dev.sysmoon.harbour.tv.Lists
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.about
import dev.sysmoon.harbour.tv.adopt
import dev.sysmoon.harbour.tv.again
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.SiloDoor
import dev.sysmoon.harbour.tv.data.SiloLineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.SportsGuides
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.shownNumber
import dev.sysmoon.harbour.tv.export
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.laySky
import dev.sysmoon.harbour.tv.listings
import dev.sysmoon.harbour.tv.lists
import dev.sysmoon.harbour.tv.mayHave
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.save
import dev.sysmoon.harbour.tv.star
import dev.sysmoon.harbour.tv.throughSilo
import dev.sysmoon.harbour.tv.useGroups
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory

/** A TV that had its channels from a provider, and then has them from Silo, which has them from the container, which has them from the same provider. */
class ThroughSiloTest {
    @get:Rule val folder = TemporaryFolder()
    private val provider = Provider().start()
    private val http = OkHttpClient()
    private lateinit var container: Channels
    private lateinit var silo: PretendSilo
    private lateinit var tv: Tv
    private val outside = FootballData.api to SportsGuides.site

    private fun room(name: String) = folder.root.resolve(name).apply {
        mkdirs()
        resolve("sky_lineup_v3_45.json").writeText("""[{"number":101,"title":"BBC One HD","genre":3,"sid":""},{"number":102,"title":"BBC Two HD","genre":3,"sid":""},{"number":401,"title":"SkySpMainEvHD","genre":7,"sid":""}]""")
    }
    private fun tv(name: String) = Tv(Context(room(name)), flowOf(false), silo = silo)

    @Before fun first() {
        FootballData.api = provider.scores; SportsGuides.site = "${provider.url}/nothing/"
        provider.matches = listOf(Provider.Match("Arsenal", "Everton", 20))
        provider.shows = listOf(Provider.Show("bein1.fr", 20, 2, "Premier League", "Arsenal - Everton, en direct."), Provider.Show("skysportsmainevent.uk", 19, 3, "Live Premier League", "Arsenal take on Everton at the Emirates."))
        provider.streams += listOf(Provider.Stream(51, "beIN Sports 1 FHD", "bein1.fr", 5), Provider.Stream(61, "EPL 04: Arsenal v Everton", null, 6), Provider.Stream(62, "EPL 05", null, 6))
        container = Channels(room("container"), 0, "1234").also { it.start() }
        ask("/source", """{"name":"Mine","type":"XTREAM","url":"${provider.url}","username":"${Provider.USER}","password":"${Provider.PASS}","hours":12}""")
        ask("/sky", """{"on":true,"region":45}""")
        ask("/groups", """{"use":["UK | General","UK | Sports","UK | Odds and ends"],"own":["UK | Odds and ends"]}""")
        silo = PretendSilo { what -> http.newCall(Request.Builder().url("http://127.0.0.1:${container.web.port}/silo/${container.kept.now.token}/$what").build()).execute().use { it.body!!.string() } }
        tv = tv("tv")
        runBlocking {
            tv.save(SourceEntity(name = "Mine", type = SourceType.XTREAM, url = provider.url, username = Provider.USER, password = Provider.PASS)); quiet()
            tv.useGroups(setOf("UK | General", "UK | Sports", "UK | Odds and ends"), setOf("UK | Odds and ends"))
            tv.laySky(true, 45); quiet()
        }
        silo.read()
    }
    @After fun last() { tv.close(); container.stop(); provider.stop(); outside.let { (scores, guides) -> FootballData.api = scores; SportsGuides.site = guides } }

    private fun ask(path: String, body: String) {
        http.newCall(Request.Builder().url("http://127.0.0.1:${container.web.port}/api$path").header("X-Key", container.kept.now.key).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { assertEquals(it.body!!.string(), 200, it.code) }
        runBlocking { quiet(container.tv) }
    }
    private suspend fun quiet(of: Tv = tv) { delay(100); repeat(300) { if (of.guide.underway().none && of.guide.waiting().none) return; delay(100) }; error("still busy") }
    /** With the football, which needs the container to have looked for it. */
    private suspend fun football() {
        ask("/options", """{"football":true}""")
        repeat(300) { silo.read(); if (silo.channels.any { it.group == "Football events" } && silo.channels.any { it.group == "Football" }) return; container.football.again(); delay(100) }
        error("no football: ${silo.channels.map { it.name }}")
    }
    private suspend fun through(on: Boolean) { tv.throughSilo(on); quiet(); assertNull(tv.through.trouble) }
    private suspend fun row(name: String) = tv.db.channels().allPrimaries().single { it.displayName == name }
    private suspend fun shown() = tv.lists().map { l -> l.name to tv.inList(l.id).map { "${it.shownNumber} ${it.displayName}" } }

    @Test fun aTvThatChangesOverHasTheSameChannelsAndPlaysThemFromSilo() = runBlocking {
        val two = row("UK: BBC TWO")
        tv.star(two.id, true)
        tv.hide(row("UK: BBC ONE").id, true)
        val before = shown()
        val choices = tv.db.channels().allChoices()
        assertTrue(tv.choose(two.id).stream!!.url.startsWith(provider.url))

        football()
        through(true)
        assertEquals("The lists are as they were", before.map { it.first to it.second.map { s -> s.substringAfter(' ') } }, shown().map { it.first to it.second.map { s -> s.substringAfter(' ') } })
        assertEquals("A favourite still is", listOf(two.id), tv.favourites().map { it.id })
        assertEquals(choices, tv.db.channels().allChoices())
        val p = tv.choose(two.id).stream!!
        assertEquals(two.id to "silo:${silo.channels.first { it.name == "UK: BBC TWO" }.id}", p.id to p.url)
        assertNull("There's only the one to try", tv.choose(two.id, tried = setOf(two.id)).stream)
        assertEquals(1, tv.streams(tv.channel(two.id)!!).size)
        assertEquals(emptyList<Any>(), tv.lists().filter { "Football" in it.name })
        assertTrue(tv.ready())

        through(false)
        assertEquals(before, shown())
        assertEquals(choices, tv.db.channels().allChoices())
        assertTrue(tv.choose(two.id).stream!!.url.startsWith(provider.url))
        assertFalse("Nothing of Silo's is left in the guide", tv.db.programmes().keysOf(-4).isNotEmpty())
        assertTrue(tv.playlists().single().run { lastError == null && channelCount > 0 })
    }

    @Test fun theGuideIsSilos() = runBlocking {
        val key = row("UK: BBC TWO").epgKey
        val now = System.currentTimeMillis()
        val before = tv.listings(listOf(key), now, now + 14 * 86_400_000L).getValue(key)
        through(true)
        val after = tv.listings(listOf(key), now, now + 14 * 86_400_000L).getValue(key)
        assertEquals(before.map { Triple(it.start, it.stop, it.title) }, after.map { Triple(it.start, it.stop, it.title) })
        assertTrue(after.all { it.description == null && it.sourceId == -4L })
        val second = after[1]
        assertEquals("On bbctwo.uk", tv.about(row("UK: BBC TWO").id, second.start))
        val asked = silo.asked.size
        assertEquals("On bbctwo.uk", tv.about(row("UK: BBC TWO").id, second.start))
        assertEquals("It's only asked for once", asked, silo.asked.size)

        // One that has changed since, and one that has gone.
        provider.guideTitle = "Something else"
        ask("/source/refresh", "{}"); silo.read()
        tv.again(); quiet()
        assertTrue(tv.listings(listOf(key), now, now + 14 * 86_400_000L).getValue(key).all { it.title.startsWith("Something else") })
    }

    @Test fun nothingIsReadTwiceThatHasntChanged() = runBlocking {
        through(true)
        silo.asked.clear()
        tv.guide.start(GuideJobs(sources = setOf(0L))); quiet()
        assertEquals(listOf("/tv/channels"), silo.asked.map { it.substringBefore('?') })
    }

    @Test fun theFootballIsFoundAndNotListed() = runBlocking {
        football()
        through(true)
        assertEquals(setOf("FR | beIN Sports 1", "EPL 04: Arsenal v Everton"), tv.db.channels().allPrimaries().filter { it.hidden }.map { silo.channels.first { s -> s.id == tv.through.id(it) }.name }.toSet())
        val f = listOf(0, 1).flatMap { tv.football.fixtures(Competition.PREMIER_LEAGUE, FootballData.today().plusDays(it.toLong()), 0) }.first()
        val found = tv.mayHave(f, 1).toList().last()
        assertEquals(setOf("EPL 04: Arsenal v Everton", "FR | beIN Sports 1", "UK: Sky Sports Main Event"), found.map { it.name }.toSet())
        for (c in found) assertTrue(tv.choose(c.channel.id).stream!!.url.startsWith("silo:"))
    }

    @Test fun whenSiloIsAwayEverythingStays() = runBlocking {
        through(true)
        val before = shown()
        silo.away = true
        tv.again(); quiet()
        assertNotNull(tv.through.trouble)
        assertEquals(before, shown())
        silo.away = false
        tv.again(); quiet()
        assertNull(tv.through.trouble)
    }

    @Test fun itIsOnlyTurnedOnIfSiloHasSomethingToGive() = runBlocking {
        silo.away = true
        assertTrue(runCatching { tv.throughSilo(true) }.exceptionOrNull()!!.message!!.startsWith("Silo didn"))
        silo.away = false; silo.channels = emptyList()
        assertTrue(runCatching { tv.throughSilo(true) }.exceptionOrNull()!!.message!!.startsWith("Silo has no live channels"))
        assertFalse(tv.through.on())
        assertTrue(tv.choose(row("UK: BBC TWO").id).stream!!.url.startsWith(provider.url))
    }

    /** As when it follows another TV, which has the same playlists and other favourites. */
    @Test fun aSetUpFromAnotherTvIsTakenOn() = runBlocking {
        val export = tv.export("Lounge", logins = true)
        through(true)
        val one = row("UK: BBC ONE")
        tv.star(one.id, true)
        val theirs = tv.export("Snug", logins = true)
        assertEquals("Its own way of getting them is its own business", export.sources, theirs.sources)
        tv.adopt(export, pressed = false); quiet()
        assertEquals(emptyList<Any>(), tv.favourites())
        tv.adopt(theirs, pressed = false); quiet()
        assertEquals(listOf(one.id), tv.favourites().map { it.id })
        assertTrue(tv.choose(one.id).stream!!.url.startsWith("silo:"))
    }

    @Test fun aTvWithNoPlaylistsHasSilosChannels() = runBlocking {
        tv.close()
        tv = tv("new")
        through(true)
        assertEquals(listOf("101 UK: BBC ONE", "102 UK: BBC TWO", "401 UK: Sky Sports Main Event"), tv.inList(Lists.ALL).map { "${it.shownNumber} ${it.displayName}" })
        assertEquals(listOf("All channels", "Entertainment", "Sports", "UK | Odds and ends"), tv.lists().map { it.name })
        assertEquals("http://silo/api/v2/logo/11", tv.inList(Lists.ALL).first().logo!!.replace(Regex("\\d+$"), "11"))
        assertEquals(emptyList<Any>(), tv.export("New", logins = true).sources)
        val c = tv.inList(Lists.ALL).first()
        assertEquals("silo:${silo.channels.first { it.name == "UK: BBC ONE" }.id}", tv.choose(c.id).stream!!.url)
        assertTrue(tv.nowOn(listOf(c)).single().title.startsWith("News at Six"))
        tv.throughSilo(false); quiet()
        assertEquals(emptyList<Any>(), tv.playlists())
        assertEquals(emptyList<Any>(), tv.db.channels().allPrimaries())
    }

    /** Whoever sends the football calls it what this TV knows it by. */
    @Test fun theFootballGroupsHaveTheSameNames() = assertEquals(Football.Part.entries.map { it.group }.toSet(), SiloLineup.FOOTBALL)
}

/** As much of Silo as live TV needs: it reads a list and a guide, and tells of them the way its own notes say it does. */
private class PretendSilo(private val from: (String) -> String) : SiloDoor {
    class Channel(val id: String, val name: String, val number: String?, val group: String?, val told: String)
    class Show(val id: String, val channel: String, val start: Long, val stop: Long, val title: String, val about: String)
    @Volatile var channels = emptyList<Channel>()
    @Volatile var shows = emptyList<Show>()
    @Volatile var away = false
    val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    override val ready = true
    override fun address(path: String) = "http://silo$path"

    /** Its own refresh. A channel goes by what the list calls it, and by an id of Silo's own that never changes. */
    fun read() {
        val lines = from("list.m3u").lines()
        fun said(line: String, key: String) = Regex(" $key=\"([^\"]*)\"").find(line)?.groupValues?.get(1)
        channels = lines.filter { it.startsWith("#EXTINF") }.map { l -> said(l, "channel-id")!!.let { Channel("ch-" + Integer.toHexString(it.hashCode()), said(l, "tvg-name")!!, said(l, "tvg-chno"), said(l, "group-title"), it) } }
            .sortedWith(compareBy({ it.number?.toInt() ?: Int.MAX_VALUE }, { it.name }))
        val by = channels.associate { it.told to it.id }
        val stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
        fun time(s: String) = OffsetDateTime.parse(s, stamp).toInstant().toEpochMilli()
        shows = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(org.xml.sax.InputSource(from("guide.xml").reader())).getElementsByTagName("programme").let { l -> List(l.length) { l.item(it) as Element } }.mapNotNull { e ->
            fun text(tag: String) = e.getElementsByTagName(tag).item(0)?.textContent.orEmpty()
            val c = by[e.getAttribute("channel")] ?: return@mapNotNull null
            Show("p-$c-${e.getAttribute("start").take(12)}", c, time(e.getAttribute("start")), time(e.getAttribute("stop")), text("title"), text("desc"))
        }
    }

    override fun ask(path: String): String {
        asked += path
        if (away) throw IOException("silo answered 503")
        val q = path.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        // Shorter pages than it's asked for, which it may do.
        val at = q["cursor"]?.toInt() ?: 0
        fun page(all: Int, size: Int) = buildJsonObject { put("has_more", at + size < all); put("next_cursor", if (at + size < all) "${at + size}" else null) }
        return when {
            path.startsWith("/tv/channels?") -> buildJsonObject {
                putJsonArray("items") { channels.drop(at).take(4).forEach { c -> add(buildJsonObject { put("id", c.id); put("name", c.name); c.number?.let { put("number", it) }; c.group?.let { put("group", it) }; put("mode", "live"); put("logo_url", "/api/v2/logo/${asked.size}") }) } }
                put("page", page(channels.size, 4)); put("lineup_revision", "r")
            }
            path.startsWith("/tv/guide?") -> {
                val from = Instant.parse(q.getValue("start")).toEpochMilli()
                val until = Instant.parse(q.getValue("end")).toEpochMilli()
                check(until > from && until - from <= 6 * 3_600_000L) { "422" }
                val rows = q["channel_id"]?.let { id -> channels.filter { it.id == id } } ?: channels
                buildJsonObject {
                    putJsonArray("items") { rows.drop(at).take(3).forEach { c -> add(buildJsonObject { putJsonObject("channel") { put("id", c.id); put("name", c.name) }; put("cells", cells(c, from, until)) }) } }
                    put("page", page(rows.size, 3)); put("start", q["start"]); put("end", q["end"])
                }
            }
            path.startsWith("/tv/programs/") -> shows.first { it.id == path.substringAfterLast('/') }.let { s -> program(s).let { p -> JsonObject(p + ("description" to Json.parseToJsonElement("\"${s.about}\""))) } }
            else -> throw IOException("silo answered 404")
        }.toString()
    }
    private fun time(at: Long) = Instant.ofEpochMilli(at).toString()
    private fun program(s: Show) = buildJsonObject { put("id", s.id); put("channel_id", s.channel); put("start_at", time(s.start)); put("end_at", time(s.stop)); put("title", s.title) }
    /** They tile the window, and time without a listing is a programme called what the channel is. */
    private fun cells(c: Channel, from: Long, until: Long) = buildJsonArray {
        var at = from
        fun none(to: Long) { if (to > at) add(buildJsonObject { put("start_at", time(at)); put("end_at", time(to)); put("status", "program"); put("program", JsonObject(program(Show("none", c.id, at, to, c.name, "")) + ("listing" to Json.parseToJsonElement("\"none\"")))) }) }
        for (s in shows.filter { it.channel == c.id && it.stop > from && it.start < until }.sortedBy { it.start }) {
            none(s.start)
            add(buildJsonObject { put("start_at", time(maxOf(at, s.start))); put("end_at", time(minOf(s.stop, until))); put("status", "program"); put("program", program(s)) })
            at = minOf(s.stop, until)
        }
        none(until)
    }
}
