package dev.sysmoon.harbour.channels

import android.content.Context
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.ReminderManager
import dev.sysmoon.harbour.tv.data.ReminderRules
import dev.sysmoon.harbour.tv.data.Settings
import dev.sysmoon.harbour.tv.data.SkyLineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.TvDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Playlists and guides as providers really send them, down to what's kept of them. The TVs do just the same with theirs. */
class PlaylistsTest {
    @get:Rule val folder = TemporaryFolder()
    private val hour = 3_600_000L
    private val began = System.currentTimeMillis().let { it - it % hour }
    private val london = ZoneId.of("Europe/London")
    /** What each address has, and what has been asked for. Nothing goes any further than this. */
    private val web = HashMap<String, String>()
    private val asked = ArrayList<String>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        synchronized(asked) { asked += url }
        val body = web[url]
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("X").body((body ?: "").toResponseBody()).build()
    }.build()
    private lateinit var settings: Settings
    private lateinit var db: TvDatabase
    private lateinit var all: ChannelRepository

    @Before fun start() = runBlocking {
        val here = Context(folder.root)
        settings = Settings(here)
        db = TvDatabase.create(here) { emptySet() }
        all = ChannelRepository(db, http, settings, BbcIplayer(http), SkyLineup(http, folder.root), here.cacheDir)
        settings.setSportsGuides(false)
        Unit
    }
    @After fun stop() = db.close()

    private fun at(t: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(t))
    private fun on(channel: String, title: String, from: Int = 0, hours: Int = 1) = """<programme start="${at(began + from * hour)}" stop="${at(began + (from + hours) * hour)}" channel="$channel"><title>$title</title></programme>"""
    private fun guide(vararg on: String) = "<tv>${on.joinToString("")}</tv>"
    /** By what each is called and the name its guide has for it. */
    private fun list(vararg channels: Pair<String, String>, top: String = "") = "#EXTM3U$top\n" + channels.withIndex().joinToString("\n") { (i, c) -> "#EXTINF:-1 tvg-id=\"${c.second}\" group-title=\"UK\",${c.first}\nhttp://tv.example/live/me/x/${i + 1}.ts" }
    private suspend fun add(name: String, guide: String? = null) = all.addSource(SourceEntity(name = name, type = SourceType.M3U, url = "http://tv.example/$name.m3u", epgUrl = guide))
    private suspend fun titles(key: String) = db.programmes().upcoming(key, System.currentTimeMillis(), 100).map { it.title }

    @Test fun aListThatIsSuddenlyShortIsBelievedAfterADay() = runBlocking {
        fun some(n: Int) = list(*Array(n) { "Channel $it" to "c$it" })
        web["http://tv.example/big.m3u"] = some(400)
        val id = add("big")
        all.refreshAll(setOf(id))
        assertEquals(400, db.channels().countForSource(id))

        web["http://tv.example/big.m3u"] = some(100)
        repeat(3) { all.refreshAll(setOf(id)) }
        assertEquals("the ones there were", 400, db.channels().countForSource(id))
        db.sources().get(id)!!.lastError!!.let { assertTrue(it, "only 100 channels instead of 400" in it) }

        // Nearly a day of that, and then there's a different number of them, so it's a day from there.
        suspend fun earlier(hours: Int) = settings.learn(id) { it.copy(shortSince = it.shortSince - hours * hour) }
        earlier(23); web["http://tv.example/big.m3u"] = some(150)
        all.refreshAll(setOf(id)); earlier(2); all.refreshAll(setOf(id))
        assertEquals(400, db.channels().countForSource(id))
        earlier(22); all.refreshAll(setOf(id))
        assertEquals("a day of about that many", 150, db.channels().countForSource(id))
        assertNull(db.sources().get(id)!!.lastError)
    }

    @Test fun aPlaylistsOwnGuideIsUsedUnlessThereIsAnother() = runBlocking {
        web["http://tv.example/own.m3u"] = list("BBC One" to "bbc1", "ITV1" to "itv1", top = " x-tvg-url=\"http://epg.example/a.xml,http://epg.example/b.xml\"")
        web["http://epg.example/a.xml"] = guide(on("bbc1", "Ant & Dec"), on("bbc1", "The News", 1), on("bbc1", "Late", 2))
        web["http://epg.example/b.xml"] = guide(on("itv1", "Lewis"))
        web["http://epg.example/c.xml"] = guide(on("bbc1", "Ours"))
        val id = add("own")
        all.refreshAll(setOf(id))
        assertEquals(listOf("Ant & Dec", "The News", "Late"), titles("bbc1")); assertEquals(listOf("Lewis"), titles("itv1"))

        // One of them has gone, and the other stops half way through. What there was stays, and it says something went wrong.
        web -= "http://epg.example/b.xml"; web["http://epg.example/a.xml"] = "<tv>" + on("bbc1", "Ant & Dec") + on("bbc1", "The Early News", 1)
        all.refreshAll(emptySet(), setOf(id))
        assertEquals(listOf("Ant & Dec", "The Early News", "Late"), titles("bbc1")); assertEquals(listOf("Lewis"), titles("itv1"))
        db.sources().get(id)!!.let { assertTrue(it.lastError!!, it.lastError!!.startsWith("Guide: ")); assertTrue(it.guideRetryAt > System.currentTimeMillis()) }

        // Somebody types another in, and then that's the one.
        db.sources().update(db.sources().get(id)!!.copy(epgUrl = "http://epg.example/c.xml"))
        synchronized(asked) { asked.clear() }
        all.refreshAll(setOf(id))
        assertEquals("Ours", titles("bbc1").first())
        assertEquals(listOf("http://tv.example/own.m3u", "http://epg.example/c.xml"), asked)
    }

    @Test fun oneOfTwoPlaylistsWithTheSameGuideGoesAndTheOtherKeepsIt() = runBlocking {
        web["http://tv.example/one.m3u"] = list("BBC One" to "bbc1", "Film" to "film"); web["http://tv.example/two.m3u"] = list("BBC 1" to "bbc1", "Sport" to "sport")
        web["http://epg.example/a.xml"] = guide(on("bbc1", "The News"), on("film", "Jaws"), on("sport", "Darts"))
        val one = add("one", "http://epg.example/a.xml"); val two = add("two", "http://epg.example/a.xml")
        all.refreshAll(setOf(one)); all.refreshAll(setOf(two))
        assertEquals(listOf("The News"), titles("bbc1"))
        all.deleteSource(one)
        assertEquals("before anything is downloaded again", listOf("The News"), titles("bbc1"))
        assertEquals(emptyList<String>(), titles("film")); assertEquals(listOf("Darts"), titles("sport"))
        assertTrue("which it soon is", db.sources().get(two)!!.guideRetryAt > 0)
        // It's all the second one's now, so what its guide no longer has goes.
        web["http://epg.example/a.xml"] = guide(on("bbc1", "The Late News"), on("sport", "Darts"))
        all.refreshAll(emptySet(), setOf(two))
        assertEquals(listOf("The Late News"), titles("bbc1"))
    }

    @Test fun aReminderFollowsItsProgrammeWhenTheGuideMovesIt() = runBlocking {
        val mine = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            web["http://tv.example/one.m3u"] = list("Film" to "film")
            web["http://epg.example/a.xml"] = guide(on("film", "Shorts", 1, 4), on("film", "Jaws", 5, 2), on("film", "Alien", 7, 2))
            val id = add("one", "http://epg.example/a.xml")
            all.refreshAll(setOf(id))
            val bells = ReminderManager(settings, mine)
            ReminderRules(settings, db, FootballData(http, folder.root), mine, quietMs = 100)
            val film = db.channels().visible().single()
            suspend fun remind(title: String) = bells.set(film, db.programmes().upcoming("film", began, 10).first { it.title == title }, true)
            remind("Jaws"); remind("Alien")
            // The film's an hour later, and what was to follow has gone.
            web["http://epg.example/a.xml"] = guide(on("film", "Shorts", 1, 5), on("film", "Jaws", 6, 2), on("film", "Snooker", 8, 2))
            all.refreshAll(emptySet(), setOf(id))
            withTimeout(10_000) { while (bells.all().none { it.start == began + 6 * hour }) delay(20) }
            assertEquals(listOf(Triple("Jaws", began + 6 * hour, began + 8 * hour), Triple("Alien", began + 7 * hour, began + 9 * hour)), bells.all().map { Triple(it.title, it.start, it.stop) })
        } finally { mine.cancel() }
    }

    @Test fun skyFillsThreeDaysAndOnlyTheEmptyChannelsCountAsEmpty() = runBlocking {
        web["http://tv.example/sky.m3u"] = list("BBC One HD" to "bbcone.uk", "Dave" to "dave.uk", "Nowhere TV" to "nowhere", "Has One" to "has")
        web["http://epg.example/a.xml"] = guide(on("has", "Its own"))
        web["https://awk.epgsky.com/hawk/linear/services/4096/45"] = """{"services":[{"c":"101","sg":"3","t":"BBC One HD","sid":"2002"},{"c":"111","sg":"3","t":"Dave HD","sid":"2306"}]}"""
        val today = LocalDate.now(london)
        for (d in 0L..6L) {
            val day = today.plusDays(d); val noon = day.atTime(12, 0).atZone(london).toEpochSecond()
            fun its(sid: String, title: String) = """{"sid":"$sid","events":[{"st":$noon,"d":43200,"t":"$title $d"}]}"""
            web["https://awk.epgsky.com/hawk/linear/schedule/${day.format(DateTimeFormatter.BASIC_ISO_DATE)}/2002,2306"] = """{"schedule":[${its("2002", "One")},${its("2306", "Two")}]}"""
        }
        settings.setSky(true, 45, emptySet())
        val id = add("sky", "http://epg.example/a.xml")
        all.refreshAll(setOf(id))
        assertEquals(listOf(101, 111), db.channels().skyAll().map { it.skyNumber })
        assertEquals(listOf("One 1", "One 2"), titles("bbcone.uk").takeLast(2)); assertEquals("Two 2", titles("dave.uk").last())
        assertEquals("Nowhere TV has nothing, and the other three have", 2 to 1, all.gapReport!!.let { it.fromSky to it.missing })
        assertTrue("so that it's known when it's next due", System.currentTimeMillis() - settings.gapsFilled() in 0..60_000)

        // The last of them is in another guide, and then nothing is without.
        web["http://epg.example/more.xml"] = """<tv><channel id="x"><display-name>Nowhere TV</display-name></channel>${on("x", "Something")}</tv>"""
        settings.setBackupEpgUrls(listOf("http://epg.example/more.xml"))
        all.fillGuideGaps()
        assertEquals(listOf("Something"), titles("nowhere")); assertEquals(1 to 0, all.gapReport!!.let { it.fromBackup to it.missing })
    }
}
