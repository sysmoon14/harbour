package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.net.Shut
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream

/** What becomes of the VPN when PIA, or everything, lets it down. They chose UK Streaming, which has two servers and shares its building with London. */
class DropTest {
    @get:Rule val folder = TemporaryFolder()
    private val provider = Provider().start().also { p -> p.videos[".ts"] = { x -> x.sendResponseHeaders(200, 0); try { while (true) { x.responseBody.write(ByteArray(20_000)); x.responseBody.flush(); Thread.sleep(20) } } catch (e: IOException) { } } }
    private val pia = PretendPia(ip = "127.0.5.1", others = listOf(Triple("uk_2", "127.0.5.2", "a1"), Triple("uk_2", "127.0.5.3", "a2"), Triple("uk_m", "127.1.5.1", "m1"), Triple("fr", "127.2.5.1", "f1"))).start().also { it.reach(provider.port) }
    private val building = listOf("a1", "a2", PretendPia.NAME)
    private val kept by lazy { Kept(folder.root.resolve("channels.json")) }
    private var vpn: Vpn? = null
    @After fun last() { vpn?.stop(); provider.stop(); pia.stop() }

    private fun begin(backMs: Long = 600_000) = Vpn(kept, pia.pia(), "${PretendPia.TUNNEL}/tunnel", backMs).also { vpn?.stop(); vpn = it; it.start() }
    private fun Vpn.choose(region: String = "uk_2") = apply { choose(true, PretendPia.USER, PretendPia.PASSWORD, region) }
    private fun Vpn.until(what: String, within: Long = 15_000, so: Vpn.() -> Boolean) { val end = System.currentTimeMillis() + within; while (!so()) { if (System.currentTimeMillis() > end) error("$what: ${standing.stage} ${standing.place} ${standing.trouble} ${lately.map { it.what }}"); Thread.sleep(20) } }
    private fun Vpn.at(place: String, within: Long = 15_000) = until("It should be at $place", within) { standing.stage == Vpn.Stage.UP && standing.place == place }
    private fun Vpn.watch(): InputStream = round!!.newCall(Request.Builder().url("http://tv.example:${provider.port}/live/13.ts").build()).execute().body!!.byteStream().also { assertTrue(it.read() >= 0) }
    private fun on() = pia.servers.maxByOrNull { it.registered }!!

    @Test fun theServerItsOnDies() {
        val v = begin().choose(); v.at("UK Streaming")
        val began = System.currentTimeMillis()
        val was = on()
        v.watch().use { w ->
            was.unplug()
            assertThrows("Whoever is watching is told, and not left waiting", IOException::class.java) { val b = ByteArray(65_536); while (w.read(b) >= 0) { } }
        }
        v.watch().close()
        assertTrue("That took ${System.currentTimeMillis() - began} ms", System.currentTimeMillis() - began < 12_000)
        assertEquals("the other one in the same place", "UK Streaming", v.standing.place)
        assertEquals(listOf("Connected to UK Streaming", "PIA\u2019s server ${was.name} stopped answering", "Connected to UK Streaming"), v.lately.map { it.what })
    }

    @Test fun theWholeBuildingGoesAndComesBack() {
        val v = begin(backMs = 1_500).choose(); v.at("UK Streaming")
        building.forEach { pia[it].unplug() }
        // Signing in and the list have gone as well, and neither is missed.
        pia.answering = false
        assertThrows(Shut::class.java) { while (true) v.watch().use { w -> try { while (w.read(ByteArray(65_536)) >= 0) { } } catch (e: IOException) { if (v.standing.place == "UK Manchester") throw Shut("") } } }
        v.at("UK Manchester")
        assertEquals("UK Streaming", v.standing.instead)
        assertEquals("Not London, which is in the same building", 0, pia[PretendPia.NAME].registered)
        v.watch().use { w ->
            building.forEach { pia[it].plugIn() }; pia.answering = true
            val end = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < end) assertTrue(w.read(ByteArray(65_536)) > 0)
            assertEquals("Somebody is watching, so it stays", "UK Manchester", v.standing.place)
        }
        v.at("UK Streaming")
        assertEquals(null, v.standing.instead)
        v.watch().close()
        assertEquals("Never abroad", 0, pia["f1"].registered)
    }

    @Test fun everythingGoesAndComesBack() {
        val v = begin().choose(); v.at("UK Streaming")
        v.watch().close()
        pia.unplug()
        assertThrows(IOException::class.java) { repeat(3) { v.watch().close() } }
        v.until("It should have given up on them all", 40_000) { standing.trouble == "None of PIA\u2019s servers there is answering" }
        assertEquals("Nothing goes without it", listOf(PretendPia.FROM), provider.visitors.map { it.first }.distinct())
        pia.plugIn()
        v.at("UK Streaming", 20_000)
        v.watch().close()
    }

    @Test fun aPlaceThatIsWithdrawn() {
        begin().choose().at("UK Streaming")
        assertEquals("GB", kept.now.vpn.country)
        pia.missing += "uk_2"
        folder.root.resolve("places.json").delete()
        val v = begin()
        v.until("It should be somewhere else") { standing.stage == Vpn.Stage.UP }
        assertTrue(v.standing.place, v.standing.place in listOf("UK London", "UK Manchester"))
        assertEquals("the place you chose", v.standing.instead)
    }

    @Test fun startingAgainNeedsNothingButAServer() {
        begin().choose().at("UK Streaming")
        val logins = pia.logins.size
        pia.answering = false
        val v = begin(); v.at("UK Streaming", 5_000)
        assertEquals(logins, pia.logins.size)
        // Somebody else's login isn't let in with what the last one got.
        v.choose(true, "p7654321", "another", "uk_2")
        assertEquals(null, kept.now.signed)
        v.until("It can't be signed in") { standing.trouble == "PIA can\u2019t be reached to sign in" }
        assertThrows(Shut::class.java) { v.watch() }
    }

    @Test fun oneThatIsTurnedOffStaysOff() {
        val v = begin(backMs = 500).choose(); v.at("UK Streaming")
        pia["a1"].unplug(); pia["a2"].unplug()
        v.choose(false, PretendPia.USER, "", "uk_2")
        Thread.sleep(2_500)
        assertEquals(Vpn.Stage.OFF, v.standing.stage)
        assertFalse(v.up())
    }
}
