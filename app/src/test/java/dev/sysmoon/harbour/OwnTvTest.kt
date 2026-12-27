package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.link.FerryLink
import dev.sysmoon.harbour.link.OwnTv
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
    private val guide get() = """<tv><channel id="bbc1.uk"><display-name>BBC One</display-name></channel><channel id="itv1.uk"><display-name>ITV1</display-name></channel>
<programme start="${xml(began)}" stop="${xml(began + hour)}" channel="bbc1.uk"><title>The Repair Shop</title></programme>
<programme start="${xml(began + hour)}" stop="${xml(began + 2 * hour)}" channel="bbc1.uk"><title>The News</title></programme>
<programme start="${xml(began)}" stop="${xml(began + 2 * hour)}" channel="itv1.uk"><title>Coronation Street</title></programme></tv>"""
    private val export get() = """{"ferryExport":1,"includesPasswords":true,"from":"Snug","sources":[{"ref":7,"name":"Mine","type":"M3U","url":"${provider.url}/list.m3u","epgUrl":"${provider.url}/guide.xml"}],
"settings":{"mergeDuplicates":true,"idleStopHours":3,"competitions":[]},"channels":[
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
                "/api/favourites" -> Answer(200, """[{"id":"old","name":"From Ferry"}]""")
                else -> Answer(200, "[]")
            }
        }
        FerryLink.BASE = ferry.url
        Hub.app.deleteDatabase("tv.db")
        Hub.prefs.edit().clear().putString("ferry.token", "t").putBoolean("live.own", true).commit()
        Hub.shelves.indices.forEach { Hub.put(it, emptyList(), save = false) }
    }

    @After fun stop() {
        own.forEach { it.on = false }
        Hub.ferry.own.on = false
        ferry.close(); provider.close()
        FerryLink.BASE = "http://127.0.0.1:8765"
        Hub.prefs.edit().clear().commit()
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idle(); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what. Asked: $asked. Note: ${Hub.ferry.own.note}\n" + org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= 5 }.takeLast(20).joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" })
    }

    @Test fun `everything set up in Ferry is here, and stays when Ferry has gone`() {
        val link = Hub.ferry
        assertFalse(link.here)
        link.own.start()
        until("the channels arrive") { link.here }
        assertEquals("the best of what there is, in the order they had them", listOf("ITV1", "BBC One"), link.own.favourites().map { it.title })
        assertEquals(3, link.patience)
        until("the guide arrives") { link.own.showing().size == 2 }
        val bbc = link.own.favourites()[1]
        assertEquals("The Repair Shop", link.own.showing().getValue(bbc.id).title)
        assertEquals("The News", link.own.later(FerryCards.channel(bbc)).last().title)
        assertEquals("BBC One", link.own.find("repair").single().channel.title)

        val (stream, snag) = link.own.stream(FerryCards.channel(bbc), emptyList(), chosen = true)
        assertEquals("http://tv/live/a/b/1.ts", stream?.url)
        assertEquals(null, snag)
        assertEquals("tried", dev.sysmoon.harbour.core.Snag.NONE, link.own.stream(FerryCards.channel(bbc), listOf(stream!!.id), chosen = true).second)

        // The cards on the screen are these ones, not Ferry's.
        link.changed()
        until("the cards change") { Hub.cards(Hub.LIVE).filter { it.kind == CardKind.CHANNEL }.map { it.title } == listOf("ITV1", "BBC One") || Hub.cards(Hub.LIVE).any { it.big == "ITV1" } }
        assertTrue(Hub.cards(Hub.LIVE).none { it.big == "From Ferry" })

        // Another start, with no Ferry at all.
        gone = true
        val again = OwnTv(Hub.app).also { own += it }
        val before = asked.count { it == "provider /list.m3u" }
        again.start()
        until("it's ready at once") { again.ready }
        assertEquals(listOf("ITV1", "BBC One"), again.favourites().map { it.title })
        assertEquals("nothing is downloaded twice", before, asked.count { it == "provider /list.m3u" })
    }

    @Test fun `a reminder set in Ferry comes too, once`() {
        val link = Hub.ferry
        link.own.start()
        until("the channels and guide arrive") { link.here && link.own.showing().size == 2 }
        // The second time round, now that there's a guide to find it in.
        val again = OwnTv(Hub.app).also { own += it }
        again.start()
        until("it's set") { again.ready && again.bells().any { it.title == "The News" && it.channel == "BBC One" } }
        val b = again.bells().single()
        assertNotNull(again.channel(b.id))
        again.remind(b.id, b.start, false)
        until("it's off") { again.bells().isEmpty() }
    }

    @Test fun `off, nothing is asked and Ferry goes on as it was`() {
        Hub.prefs.edit().putBoolean("live.own", false).commit()
        Hub.ferry.own.start()
        repeat(10) { looper.idle(); Thread.sleep(20) }
        assertFalse(Hub.ferry.here)
        assertTrue(asked.none { "export" in it })
    }
}
