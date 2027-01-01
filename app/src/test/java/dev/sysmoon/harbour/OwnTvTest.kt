package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Lead
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.Scores
import dev.sysmoon.harbour.link.LiveLink
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.tv.again
import dev.sysmoon.harbour.tv.follow
import dev.sysmoon.harbour.tv.play.PlaybackState
import dev.sysmoon.harbour.link.OnNow
import dev.sysmoon.harbour.tv.home.Known
import dev.sysmoon.harbour.tv.home.keep
import dev.sysmoon.harbour.tv.home.setHome
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Live TV, all the way from being set up to the cards, against a pretend Silo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnTvTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var silo: PretendSilo
    private var door: PretendDoor? = null
    private val own = ArrayList<OwnTv>()

    private val hour = 3_600_000L
    private val began = (System.currentTimeMillis() - hour / 2).let { it - it % 60_000 }
    /** What BBC One and the rest have on, by how many hours from now. */
    @Volatile private var plan: Map<Pair<String, Int>, String> = mapOf(("bbc" to 0) to "The Repair Shop", ("bbc" to 1) to "The News", ("itv" to 0) to "Coronation Street")
    @Before fun start() {
        Later.start(looper)
        silo = PretendSilo { _, path, _ -> if (path == "/api/v2/profiles") 200 to """{"items":[{"id":"dad","name":"Dad","is_primary":true}]}""" else null }
        silo.channels = listOf(PretendSilo.Channel("bbc", "BBC One", "101", "UK"), PretendSilo.Channel("itv", "ITV1", "103", "UK"), PretendSilo.Channel("c4", "Channel 4", "104", "UK"))
        silo.favourites["dad"] = mutableSetOf("itv", "bbc")
        silo.past = began.mod(hour)
        silo.on = { c, start -> plan[c to Math.floorDiv(start - began, hour).toInt()] }
        OwnTv.asleep = false
        signedOut()
        bare()
    }

    @After fun stop() {
        own.forEach { it.stop() }
        Hub.live.own.stop()
        Hub.onHome = null
        silo.close(); door?.close()
        OwnTv.asleep = true
        signedOut()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idle(); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Asked: ${silo.asked.takeLast(12)}.\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(20).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }

    /** Switches it on, signed in. */
    private fun begin(known: Known? = null): OwnTv {
        signedIn(silo.url)
        val tv = Hub.live.own
        tv.start()
        // Not before it's signed in, as that begins with no database, and it would have had its own taken from under it.
        known?.let { tv.ask { keep(it) } }
        fresh()
        Hub.silo.choose("dad")
        until("the channels") { Hub.live.here && tv.favourites().size == 2 }
        return tv
    }
    private fun OwnTv.key(name: String) = stations("all").first { it.name == name }.key

    @Test fun `it's in Home Assistant, as the same TV each time`() {
        val broker = dev.sysmoon.harbour.tv.home.Broker("sesame")
        try {
            val tv = begin(Known("aaaa1111", "Snug"))
            tv.ask { setHome(dev.sysmoon.harbour.tv.data.MqttConfig(true, "127.0.0.1", broker.port, "tv", "sesame")) }
            until("Home Assistant has it") { broker.kept["harbour/aaaa1111/availability"] == "online" && "BBC One" in broker.kept["homeassistant/select/harbour_aaaa1111/channel/config"].orEmpty() }
            assertEquals("under the name it had", listOf("harbour-aaaa1111"), broker.clients)
            // Asked for by name, with Harbour nowhere to be seen.
            val app = org.robolectric.Shadows.shadowOf(Hub.app as android.app.Application); while (app.nextStartedActivity != null) Unit
            fun opened(payload: String, command: String = "play"): String? { broker.tell("house", "harbour/aaaa1111/cmd/$command", payload, false); var i: android.content.Intent? = null; until("it opens on $payload") { i = app.nextStartedActivity; i != null }; return i!!.getStringExtra(HomeActivity.CHANNEL) }
            val bbc = Hub.live.own.favourites().first { it.title == "BBC One" }.let(LiveCards::channel); val itv = Hub.live.own.favourites().first { it.title == "ITV1" }.let(LiveCards::channel)
            assertEquals(bbc, opened("BBC One", "channel")); assertEquals(itv, opened("number:103")); assertEquals(bbc, opened("id:$bbc")); assertEquals(itv, opened("itv1"))
            assertEquals("that stream and no other", "live:=$itv", Hub.live.own.wanted(listOf("id:=$itv"))?.id); assertEquals("live:$bbc", Hub.live.own.wanted(listOf("id:gone", "name:bbc one"))?.id)
            Hub.live.onScreen(bbc, null, dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING, null)
            until("what's on") { JSONObject(broker.kept.getValue("harbour/aaaa1111/state")).let { it.optString("channel") == "BBC One" && it.optString("programme") == "The Repair Shop" && it.optString("state") == "playing" } }
            Hub.live.onScreen(null, null, dev.sysmoon.harbour.tv.play.PlaybackState.IDLE, null)
            until("nothing on") { JSONObject(broker.kept.getValue("harbour/aaaa1111/state")).optString("state") == "idle" }
            tv.remind(bbc, began + hour, true)
            until("its reminder") { "The News" in broker.kept["harbour/aaaa1111/reminders"].orEmpty() }
            // What's kept outlasts a test, so it's put back as it was.
            tv.bells().forEach { tv.remind(it.id, it.start, false) }
            tv.ask { setHome(dev.sysmoon.harbour.tv.data.MqttConfig()) }
            until("and says so when it goes") { broker.kept["harbour/aaaa1111/availability"] == "offline" }
        } finally { broker.close() }
    }

    @Test fun `Android knows what's on`() {
        val tv = begin()
        until("the guide") { Hub.live.here && tv.listings(listOf(tv.key("BBC One")), began, began + hour).values.singleOrNull().orEmpty().isNotEmpty() }
        val bbc = tv.stations("all").first { it.name == "BBC One" }.id
        Hub.live.onScreen(bbc, null, dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING, null)
        until("it's said") { tv.onNow.said == OnNow.Shown("BBC One", "The Repair Shop", dev.sysmoon.harbour.tv.play.PlaybackState.PLAYING) }
        Hub.live.onScreen(bbc, null, dev.sysmoon.harbour.tv.play.PlaybackState.PAUSED, null)
        until("that it's paused") { tv.onNow.said?.state == dev.sysmoon.harbour.tv.play.PlaybackState.PAUSED }
        Hub.live.onScreen(null, null, dev.sysmoon.harbour.tv.play.PlaybackState.IDLE, null)
        until("and that it's over") { tv.onNow.said == null }
    }

    @Test fun `every episode, or just the one, and none that have been`() {
        plan = plan + listOf(3, 5, 27).map { ("bbc" to it) to "The Archers" }
        val tv = begin()
        until("the guide") { Hub.live.here && tv.listings(listOf(tv.key("BBC One")), began, began + 48 * hour).values.singleOrNull().orEmpty().count { it.title == "The Archers" } == 3 }
        val bbc = tv.stations("all").first { it.name == "BBC One" }
        assertEquals("by itself it's as it is in a list", bbc, tv.station(bbc.id))
        assertEquals("=" + bbc.id, tv.station("=" + bbc.id)?.id)
        assertEquals(null, tv.station("gone"))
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

    @Test fun `everything set up is on the cards, and still there after a restart`() {
        val link = Hub.live
        assertFalse(link.here)
        begin()
        assertEquals(setOf("ITV1", "BBC One"), link.own.favourites().map { it.title }.toSet())
        until("the guide arrives") { link.own.showing().size == 2 }
        val bbc = link.own.favourites().first { it.title == "BBC One" }
        assertEquals("The Repair Shop", link.own.showing().getValue(bbc.id).title)
        assertEquals("The News", link.own.later(LiveCards.channel(bbc))[1].title)
        assertEquals("BBC One", link.own.find("repair").single().channel.title)

        val (stream, snag) = link.own.stream(LiveCards.channel(bbc), emptyList(), chosen = true)
        assertTrue("a seat at Silo's: $stream", dev.sysmoon.harbour.tv.Tv.seat(stream!!.url))
        assertEquals(null, snag)
        val plain = link.own.stream(LiveCards.channel(bbc), listOf(stream.id), chosen = true).first!!
        assertTrue("Silo may have some other way of sending it", plain.id != stream.id && dev.sysmoon.harbour.tv.Tv.seat(plain.url))
        assertEquals("and that's all of them", dev.sysmoon.harbour.core.Snag.NONE, link.own.stream(LiveCards.channel(bbc), listOf(stream.id, plain.id), chosen = true).second)

        // And so do the cards on the screen.
        until("the cards change") { Hub.live.mine.filter { it.kind == CardKind.CHANNEL }.map { it.title }.toSet() == setOf("ITV1", "BBC One") }

        // Another start.
        link.own.stop()
        val again = OwnTv(Hub.app).also { own += it }
        silo.live = false
        again.start()
        until("it's ready at once") { again.ready }
        assertEquals("without anybody to ask", setOf("ITV1", "BBC One"), again.favourites().map { it.title }.toSet())
        assertEquals("The Repair Shop", again.showing().getValue(bbc.id).title)
    }

    @Test fun `one that comes due while Harbour is starting is still shown`() {
        val link = Hub.live
        // Nobody could see it yet, and it isn't quite time.
        val soon = System.currentTimeMillis() + 2 * 60_000 + 5_000
        silo.past = (soon / 1_000 * 1_000).mod(hour); val at = Math.floorDiv(soon / 1_000 * 1_000 - began, hour).toInt()
        plan = mapOf(("c4" to at) to "Gogglebox")
        val first = begin()
        fun OwnTv.gogglebox() = stations("all").firstOrNull { it.name == "Channel 4" }?.let { c -> listings(listOf(c.key), soon, soon + hour).values.flatten().firstOrNull { it.title == "Gogglebox" }?.let { c.id to it.start } }
        until("the guide") { first.gogglebox() != null }
        val (c4, start) = first.gogglebox()!!
        first.remind(c4, start, true); until("it's set") { first.bells().size == 1 }
        // It has no channels when it starts again, so there's nothing to show a reminder with until they come.
        first.stop(); for (db in listOf("tv.db", "silo.db")) Hub.app.deleteDatabase(db); silo.live = false
        val said = CopyOnWriteArrayList<dev.sysmoon.harbour.core.Post>()
        Hub.onHome = { said += it }
        Thread.sleep((soon - 2 * 60_000 - System.currentTimeMillis()).coerceAtLeast(0) + 100)

        val again = LiveLink(); Hub::class.java.getDeclaredField("live").apply { isAccessible = true }.set(Hub, again)
        again.own.start(); again.take()
        until("it comes due") { again.own.ask { reminders.due.value } != null && again.own.stage == Stage.LOADING }
        repeat(5) { looper.idle(); Thread.sleep(20) }
        assertTrue("$said", said.isEmpty())
        silo.live = true; again.own.ask { again() }
        until("it's said") { said.isNotEmpty() }
        assertEquals("Gogglebox", (said.single() as dev.sysmoon.harbour.core.Post.Say).notice.title)
        assertTrue("and that's that", again.own.bells().isEmpty())
    }

    /** Leeds are playing Everton, and Arsenal play Chelsea tomorrow. */
    private fun side(id: String, name: String) = """{"id":"$id","name":"$name","short":"${name.substringBefore(' ')}","abbr":"${name.take(3).uppercase()}","logo":"http://x/$id.png"}"""
    private val leeds = side("357", "Leeds United"); private val everton = side("368", "Everton"); private val arsenal = side("359", "Arsenal"); private val chelsea = side("363", "Chelsea")
    private fun channels(path: String): Pair<Int, String>? = when (path.substringBefore('?').substringBefore(" as")) {
        "/api/unlock" -> 200 to """{"key":"k"}"""
        "/api/welcome" -> 200 to """{"pass":"sesame"}"""
        "/api/way" -> 200 to """{"on":false,"up":false,"trouble":null,"tv":true}"""
        "/tv/scores" -> 200 to if ("of=PREMIER_LEAGUE" !in path) """{"games":[]}""" else """{"games":[{"id":"m1","kickoff":$began,"home":$leeds,"away":$everton,"state":"LIVE","detail":"30'","homeScore":"1","awayScore":"0"},
            {"id":"m2","kickoff":${began + 24 * hour},"home":$arsenal,"away":$chelsea,"state":"UPCOMING"}]}"""
        "/tv/teams" -> 200 to """{"teams":[$leeds,$everton,$arsenal,$chelsea]}"""
        "/tv/ideas" -> 200 to """{"usual":["c4"],"titles":[],"big":[]}"""
        else -> null
    }

    @Test fun `football, all the way from the scores to who's showing it`() {
        val title = "Live: Leeds v Everton"
        plan = plan + (("itv" to 0) to title)
        Hub.app.cacheDir.listFiles { f -> f.name.startsWith("scores_") }?.forEach { it.delete() }
        val far = PretendDoor { path, _ -> channels(path) }.also { door = it }
        val own = begin()
        assertTrue("without Harbour channels there's nobody to say", own.clubs().isEmpty())
        kotlinx.coroutines.runBlocking { dev.sysmoon.harbour.link.Way.begin("127.0.0.1:${far.port}", "2468", only = true) }
        try {
            until("the guide") { own.showing().size == 2 }
            until("what somebody tends to watch, and why") { own.popular().cards.any { it.title == "Channel 4" && it.source == "Your usual about now" } }
            // The settings outlive a test, so another may have left teams in them.
            own.fans().clubs.forEach { own.support(it, false) }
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
        } finally { kotlinx.coroutines.runBlocking { dev.sysmoon.harbour.link.Way.stop() } }
    }

    @Test fun `with nothing set up anywhere, there's one card, for setting it up`() {
        Hub.live.own.start()
        until("it says so") { Hub.live.own.stage == Stage.EMPTY && Hub.cards(Hub.LIVE).map { it.id } == listOf(LiveCards.SETUP) }
        assertFalse(Hub.live.here)
        assertTrue(silo.asked.isEmpty())
    }
}
