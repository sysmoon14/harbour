package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Lead
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.Scores
import dev.sysmoon.harbour.link.Ferry
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.follow
import dev.sysmoon.harbour.tv.play.PlaybackState
import dev.sysmoon.harbour.link.OnNow
import dev.sysmoon.harbour.tv.home.setHome
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList

/** Moving in from Ferry, all the way from its export to the cards, against a provider with a playlist and a guide. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnTvTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var ferry: StandIn
    private lateinit var provider: StandIn
    @Volatile private var gone = false
    private val own = ArrayList<OwnTv>()

    private val hour = 3_600_000L
    private val began = System.currentTimeMillis().let { it - it % 60_000 } - hour / 2
    private fun xml(t: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(t))
    private val playlist = """#EXTM3U
#EXTINF:-1 tvg-id="bbc1.uk" group-title="UK",BBC One
http://tv/live/a/b/1.ts
#EXTINF:-1 tvg-id="itv1.uk" group-title="UK",ITV1
http://tv/live/a/b/2.ts
#EXTINF:-1 tvg-id="c4.uk" group-title="UK",Channel 4
http://tv/live/a/b/3.ts
"""
    @Volatile private var title = "Coronation Street"
    private val guide get() = """<tv><channel id="bbc1.uk"><display-name>BBC One</display-name></channel><channel id="itv1.uk"><display-name>ITV1</display-name></channel>
<programme start="${xml(began)}" stop="${xml(began + hour)}" channel="bbc1.uk"><title>The Repair Shop</title></programme>
<programme start="${xml(began + hour)}" stop="${xml(began + 2 * hour)}" channel="bbc1.uk"><title>The News</title></programme>
<programme start="${xml(began)}" stop="${xml(began + 2 * hour)}" channel="itv1.uk"><title>$title</title></programme>
${daily.joinToString("") { """<programme start="${xml(began + it * hour)}" stop="${xml(began + (it + 1) * hour)}" channel="bbc1.uk"><title>The Archers</title></programme>""" }}</tv>"""
    /** How many hours on from the start this is on again. */
    private var daily = emptyList<Int>()
    /** Leeds are playing Everton on ITV1, and Arsenal play Chelsea on Channel 4 tomorrow. */
    @Volatile private var goals = 1
    private fun club(home: Boolean, id: String, name: String, score: Int) = """{"homeAway":"${if (home) "home" else "away"}","score":"$score","team":{"id":"$id","displayName":"$name","shortDisplayName":"${name.substringBefore(' ')}","logo":"http://x/$id.png"}}"""
    private fun event(id: String, at: Long, state: String, detail: String, vararg clubs: String) = """{"id":"$id","date":"${Instant.ofEpochMilli(at)}","status":{"type":{"state":"$state","shortDetail":"$detail"}},"competitions":[{"competitors":[${clubs.joinToString()}]}]}"""
    private fun scores(path: String, day: String?): String {
        val today = FootballData.today()
        return """{"events":[""" + when {
            "eng.1" !in path -> ""
            day == today.format(DateTimeFormatter.BASIC_ISO_DATE) -> event("m1", began, "in", "30'", club(true, "357", "Leeds United", goals), club(false, "368", "Everton", 0))
            day == today.plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE) -> event("m2", began + 24 * hour, "pre", "Scheduled", club(true, "359", "Arsenal", 0), club(false, "363", "Chelsea", 0))
            else -> ""
        } + "]}"
    }
    private val clubs = """{"sports":[{"leagues":[{"teams":[${listOf("357" to "Leeds United", "368" to "Everton", "359" to "Arsenal", "363" to "Chelsea").joinToString { (id, n) -> """{"team":{"id":"$id","displayName":"$n","shortDisplayName":"${n.substringBefore(' ')}"}}""" }}]}]}]}"""
    private val export get() = """{"ferryExport":1,"includesPasswords":true,"from":"Snug","sources":[{"ref":7,"name":"Mine","type":"M3U","url":"${provider.url}/list.m3u","epgUrl":"${provider.url}/guide.xml"}],
"settings":{${if (home.isEmpty()) "" else "\"mqtt\":$home,"}"mergeDuplicates":true,"idleStopHours":3,"competitions":[]},"channels":[
{"source":7,"name":"ITV1","tvgId":"itv1.uk","streamUrl":"http://tv/live/a/b/2.ts","favourite":true,"sortOrder":0},
{"source":7,"name":"BBC One","tvgId":"bbc1.uk","streamUrl":"http://tv/live/a/b/1.ts","favourite":true,"sortOrder":1}]}"""

    @Before fun start() {
        Later.start(looper)
        provider = StandIn { r -> asked += "provider ${r.path}"; Answer(200, if (r.path == "/list.m3u") playlist else if (r.path == "/guide.xml") guide else "") }
        ferry = StandIn { r ->
            asked += "${r.path}${if (r.query.isEmpty()) "" else "?" + r.query}"
            if (gone) Answer(503) else when (r.path) {
                "/api/export" -> Answer(200, export)
                "/api/reminders" -> Answer(200, """[{"channelId":"x","channel":"BBC One","title":"The News","start":${began + hour},"stop":${began + 2 * hour}}]""")
                "/api/mqtt" -> { if (r.method == "PUT") asked += "PUT ${JSONObject(r.body).getBoolean("enabled")}"; Answer(200, home) }
                "/api/sync" -> Answer(200, """{"following":true,"name":"Kitchen"}""")
                "/api/reminders/take" -> Answer(200, """[{"channelId":"x","channel":"BBC One","title":"The News","start":${began + hour},"stop":${began + 2 * hour}},{"channelId":"y","channel":"ITV1","title":"Set since","start":${began + 3 * hour},"stop":${began + 4 * hour}}]""")
                else -> Answer(200, "[]")
            }
        }
        Ferry.BASE = ferry.url
        Hub.app.deleteDatabase("tv.db")
        OwnTv.asleep = false
        Hub.prefs.edit().clear().putString("ferry.token", "t").commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
    }

    @After fun stop() {
        own.forEach { it.stop() }
        Hub.live.own.stop()
        ferry.close(); provider.close()
        Ferry.BASE = "http://127.0.0.1:8765"
        OwnTv.asleep = true
        Hub.prefs.edit().clear().commit()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idle(); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Asked: $asked. Note: ${Hub.live.own.note}\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(20).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }

    @Test fun `it takes Ferry's place in Home Assistant, as the same TV`() {
        val broker = dev.sysmoon.harbour.tv.home.Broker("sesame")
        home = """{"enabled":true,"host":"127.0.0.1","port":${broker.port},"username":"tv","password":"sesame","baseTopic":"ferry"}"""
        org.robolectric.Shadows.shadowOf(Hub.app.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = "dev.sysmoon.ferry" })
        broker.kept["homeassistant/sensor/ferry_aaaa1111/state/config"] = """{"unique_id":"ferry_aaaa1111_state","device":{"name":"Snug"}}"""
        broker.kept["homeassistant/sensor/ferry_bbbb2222/state/config"] = """{"unique_id":"ferry_bbbb2222_state","device":{"name":"Kitchen"}}"""
        broker.kept["ferry/bbbb2222/availability"] = "online"
        try {
            Hub.live.own.start()
            until("Home Assistant has it") { broker.kept["ferry/aaaa1111/availability"] == "online" && "BBC One" in broker.kept["homeassistant/select/ferry_aaaa1111/channel/config"].orEmpty() }
            assertEquals("Ferry has left it", listOf("PUT false"), asked.filter { it.startsWith("PUT") })
            assertEquals("and nobody else", listOf("ferry-aaaa1111"), broker.clients)
            until("its reminders") { "count" in broker.kept["ferry/aaaa1111/reminders"].orEmpty() }
            // Asked for by name, with Harbour nowhere to be seen.
            val app = org.robolectric.Shadows.shadowOf(Hub.app as android.app.Application); while (app.nextStartedActivity != null) Unit
            fun opened(payload: String, command: String = "play"): String? { broker.tell("house", "ferry/aaaa1111/cmd/$command", payload, false); var i: android.content.Intent? = null; until("it opens on $payload") { i = app.nextStartedActivity; i != null }; return i!!.getStringExtra(HomeActivity.CHANNEL) }
            val bbc = Hub.live.own.favourites().first { it.title == "BBC One" }.let(LiveCards::channel); val itv = Hub.live.own.favourites().first { it.title == "ITV1" }.let(LiveCards::channel)
            assertEquals(bbc, opened("BBC One", "channel")); assertEquals(itv, opened("tvg:itv1.uk")); assertEquals(bbc, opened("id:$bbc")); assertEquals(itv, opened("itv1"))
            assertEquals("that stream and no other", "live:=$itv", Hub.live.own.wanted(listOf("id:=$itv"))?.id); assertEquals("live:$bbc", Hub.live.own.wanted(listOf("id:gone", "name:bbc one"))?.id)
            Hub.live.onScreen(bbc, null, dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING, null)
            until("what's on") { JSONObject(broker.kept.getValue("ferry/aaaa1111/state")).let { it.optString("channel") == "BBC One" && it.optString("programme") == "The Repair Shop" && it.optString("state") == "playing" } }
            Hub.live.onScreen(null, null, dev.sysmoon.harbour.tv.play.PlaybackState.IDLE, null)
            until("nothing on") { JSONObject(broker.kept.getValue("ferry/aaaa1111/state")).optString("state") == "idle" }
            // What's kept outlasts a test, so it's put back as it was.
            until("Ferry's reminder came too") { Hub.live.own.bells().singleOrNull()?.let(Hub.live.own::brought) == true }
            Hub.live.own.bells().forEach { Hub.live.own.remind(it.id, it.start, false) }
            Hub.live.own.ask { setHome(dev.sysmoon.harbour.tv.data.MqttConfig()) }
            until("and says so when it goes") { broker.kept["ferry/aaaa1111/availability"] == "offline" }
        } finally { broker.close(); org.robolectric.Shadows.shadowOf(Hub.app.packageManager).removePackage("dev.sysmoon.ferry") }
    }

    @Test fun `Android knows what's on`() {
        val tv = Hub.live.own
        tv.start()
        until("the guide") { Hub.live.here && tv.listings(listOf("bbc1.uk"), began, began + hour)["bbc1.uk"].orEmpty().isNotEmpty() }
        val bbc = tv.stations("all").first { it.name == "BBC One" }.id
        Hub.live.onScreen(bbc, null, dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING, null)
        until("it's said") { tv.onNow.said == OnNow.Shown("BBC One", "The Repair Shop", dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING) }
        Hub.live.onScreen(bbc, null, dev.sysmoon.harbour.tv.play.PlaybackState.PAUSED, null)
        until("that it's paused") { tv.onNow.said?.state == dev.sysmoon.harbour.tv.play.PlaybackState.PAUSED }
        Hub.live.onScreen(null, null, dev.sysmoon.harbour.tv.play.PlaybackState.IDLE, null)
        until("and that it's over") { tv.onNow.said == null }
    }

    @Test fun `every episode, or just the one, and none that have been`() {
        daily = listOf(3, 5, 27)
        val tv = Hub.live.own
        tv.start()
        until("the guide") { Hub.live.here && tv.listings(listOf("bbc1.uk"), began, began + 48 * hour)["bbc1.uk"].orEmpty().size == 5 }
        val bbc = tv.stations("all").first { it.name == "BBC One" }
        assertEquals("by itself it's as it is in a list", bbc, tv.station(bbc.id))
        assertEquals("=" + bbc.id, tv.station("=" + bbc.id)?.id)
        assertEquals(null, tv.station("gone"))
        until("what came from Ferry") { tv.bells().size == 1 }; tv.remind(bbc.id, began + hour, false); until("nothing set") { tv.bells().isEmpty() }
        fun set() = tv.bells().filter { it.title == "The Archers" }.map { ((it.start - began) / hour).toInt() to it.every }.sortedBy { it.first }
        val first = began + 3 * hour
        tv.remind(bbc.id, first, true); until("one") { set() == listOf(3 to false) }
        tv.every(bbc.id, first, true); until("all of them") { set() == listOf(3 to true, 5 to true, 27 to true) }
        assertTrue("and the guide says so", tv.later(bbc.id).filter { it.title == "The Archers" }.all { it.bell })
        assertEquals("which is one thing to take off", 1, tv.ask { rules.rules.value }.size)
        tv.remind(bbc.id, began + 5 * hour, false); until("not that one") { set() == listOf(3 to true, 27 to true) }
        tv.every(bbc.id, first, false); until("none") { set().isEmpty() && tv.ask { rules.rules.value }.isEmpty() }
        assertEquals("what's on after it", "The News", tv.follows(bbc.id, began + hour)?.title)
    }

    /** Where Ferry was told Home Assistant is. */
    private var home = ""

    @Test fun `everything set up in Ferry is here, and stays when Ferry has gone`() {
        val link = Hub.live
        assertFalse(link.here)
        link.own.start()
        until("the channels arrive") { link.here }
        assertEquals("the best of what there is, in the order they had them", listOf("ITV1", "BBC One"), link.own.favourites().map { it.title })
        assertEquals(3, link.patience)
        until("the guide arrives") { link.own.showing().size == 2 }
        val bbc = link.own.favourites()[1]
        assertEquals("The Repair Shop", link.own.showing().getValue(bbc.id).title)
        assertEquals("The News", link.own.later(LiveCards.channel(bbc)).last().title)
        assertEquals("BBC One", link.own.find("repair").single().channel.title)

        val (stream, snag) = link.own.stream(LiveCards.channel(bbc), emptyList(), chosen = true)
        assertEquals("http://tv/live/a/b/1.ts", stream?.url)
        assertEquals(null, snag)
        assertEquals("tried", dev.sysmoon.harbour.core.Snag.NONE, link.own.stream(LiveCards.channel(bbc), listOf(stream!!.id), chosen = true).second)

        // And so do the cards on the screen.
        until("the cards change") { Hub.cards(Hub.LIVE).filter { it.kind == CardKind.CHANNEL }.map { it.title } == listOf("ITV1", "BBC One") || Hub.cards(Hub.LIVE).any { it.big == "ITV1" } }

        // Another start, with no Ferry at all.
        link.own.stop()
        gone = true
        val again = OwnTv(Hub.app).also { own += it }
        val before = asked.count { it == "provider /list.m3u" }
        again.start()
        until("it's ready at once") { again.ready }
        assertEquals(listOf("ITV1", "BBC One"), again.favourites().map { it.title })
        assertEquals("nothing is downloaded twice", before, asked.count { it == "provider /list.m3u" })
    }

    @Test fun `a reminder set in Ferry comes too, once`() {
        val link = Hub.live
        link.own.start()
        until("the reminder is here") { link.here && link.own.bells().any { it.title == "The News" && it.channel == "BBC One" } }
        val b = link.own.bells().single()
        assertNotNull(link.own.channel(b.id))
        until("it's noted as brought") { link.own.brought(b) }
        assertEquals("Ferry still says it when it's due, and only one set there since is news", listOf("Set since"), Ferry.due().filterNot(link.own::brought).map { it.title })
        assertEquals("Kitchen", Hub.prefs.getString(OwnTv.WITH, ""))
        link.own.remind(b.id, b.start, false)
        assertTrue(link.own.bells().isEmpty())
        // The next start leaves it alone: this is where it's changed now.
        link.own.stop()
        val again = OwnTv(Hub.app).also { own += it }
        val before = asked.count { "export" in it }
        again.start()
        until("it's ready") { again.ready }
        repeat(10) { looper.idle(); Thread.sleep(20) }
        assertTrue(again.bells().isEmpty())
        assertEquals(before, asked.count { "export" in it })
    }

    @Test fun `football, all the way from the scores to who's showing it`() {
        val espn = StandIn { r -> asked += "scores ${r.path}"; if ("eng.1" !in r.path) Answer(503) else Answer(200, if (r.path.endsWith("/teams")) clubs else scores(r.path, r.query.substringAfter("dates=", ""))) }
        val was = FootballData.api
        FootballData.api = espn.url
        Hub.app.cacheDir.listFiles { f -> f.name.startsWith("football_") }?.forEach { it.delete() }
        title = "Live: Leeds v Everton"
        try {
            val own = Hub.live.own
            own.start()
            until("the guide") { Hub.live.here && own.showing().size == 2 }
            own.ask { follow(listOf("PREMIER_LEAGUE")) }
            assertEquals(listOf("Premier League"), own.fans().cups.map { it.name }); assertTrue(own.fans().clubs.isEmpty())
            val cups = own.fans().cups
            assertEquals(setOf("Leeds United", "Everton", "Arsenal", "Chelsea"), own.clubs().map { it.name }.toSet())
            own.support("359", true); assertEquals(setOf("359"), own.fans().clubs)

            val got = CopyOnWriteArrayList<Scores>()
            own.scores(cups) { _, s -> got += s }
            until("the scores") { got.size == 1 }
            val on = got[0].matches.first { it.id == "m1" }; val next = got[0].matches.first { it.id == "m2" }
            assertEquals(listOf("Leeds", "Everton", "1", "0"), listOf(on.home.short, on.away.short, on.homeScore, on.awayScore)); assertEquals(Match.State.ON, on.state); assertEquals(Match.State.COMING, next.state)
            assertTrue(got[0].known); assertFalse(got[0].stale); assertTrue("${got[0].again}", got[0].again in 30_000..120_000)
            assertEquals("and kept", setOf("m1", "m2"), own.kept(cups).getValue("PREMIER_LEAGUE").map { it.id }.toSet())

            // Where it's on.
            own.looking(true)
            val leads = CopyOnWriteArrayList<List<Lead>>(); var over = false
            own.leads(on, 1) { l, all -> leads += l; over = all }
            until("they've all been looked at") { over }
            assertEquals("$leads", "ITV1", leads.last().first().name); assertEquals("Best match", leads.last().first().strength)
            own.chose(on, listOf(leads.last().first().id)); own.looking(false)

            // A reminder for one, and then for all that Arsenal play.
            own.remind(next, true, every = false)
            until("its bell") { own.bells().any { it.match == "m2" } }
            assertEquals("five minutes before", next.kickoff - 5 * 60_000, own.ask { reminders.reminders.value.single { it.fixtureId == "m2" }.let { it.start - it.lead } })
            own.remind(next, false, every = false); until("no bell") { own.bells().none { it.match.isNotEmpty() } }
            own.remind(next, true, every = true)
            until("a bell for each") { own.bells().any { it.match == "m2" && it.every } }; assertTrue(own.fans().every)
            own.remind(next, false, every = true); until("none again") { own.bells().none { it.match.isNotEmpty() } }; assertFalse(own.fans().every)

            // What's on is known to whoever asks, by its programme.
            val itv = own.favourites().first { it.title == "ITV1" }
            own.onScreen(LiveCards.channel(itv), null, PlaybackState.PLAYING, null)
            until("it says so") { own.ask { playing.value.now?.title } == title }
            own.onScreen(null, null, PlaybackState.IDLE, null)
            until("nothing's on") { own.ask { playing.value.channel } == null }
        } finally { FootballData.api = was; espn.close() }
    }

    @Test fun `with nothing set up anywhere, there's one card, for setting it up`() {
        Hub.prefs.edit().remove("ferry.token").commit()
        Hub.live.own.start()
        until("it says so") { Hub.live.own.stage == Stage.EMPTY && Hub.cards(Hub.LIVE).map { it.id } == listOf(LiveCards.SETUP) }
        assertFalse(Hub.live.here)
        assertTrue(asked.isEmpty())
    }

    @Test fun `a Ferry that's slow to wake is waited for`() {
        gone = true
        Hub.live.own.start()
        until("it says why") { "answering" in Hub.live.why }
        assertTrue("and tries again", !Hub.prefs.getBoolean("live.moved", false))
    }
}
