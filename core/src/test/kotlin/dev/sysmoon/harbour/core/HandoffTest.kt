package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Handing a film to a stand-in for Silo's TV app, which checks what the real one checks. */
class HandoffTest {
    private val tvAddress = "http://192.168.1.10:8090"
    private val ours = "https://silo.example.com"
    private val approved = ArrayList<String>()

    /** What Silo was asked to play, or the reason it wasn't. */
    private fun handOver(identity: String?, versions: List<Int> = listOf(2), url: String = ours): Pair<JSONObject?, String?> = ServerSocket(0).use { door ->
        var asked: JSONObject? = null
        val silo = thread {
            runCatching {
                door.accept().use { s ->
                    val link = CastLink(s.getInputStream(), s.getOutputStream())
                    link.send("hello", JSONObject().put("role", "tv").put("deviceName", "TV").put("deviceId", "tv").put("serverId", SiloHandoff.serverId(tvAddress))
                        .put("supportedVersions", JSONArray(versions)).apply { if (identity != null) put("serverIdentity", identity) })
                    val hello = link.read().getJSONObject("hello")
                    val offer = link.read().getJSONObject("handoffOffer")
                    val id = offer.getString("serverId")
                    if (SiloHandoff.serverId(offer.getString("serverURL").trimEnd('/')) != id) {
                        link.send("error", JSONObject().put("message", "The phone's server identity does not match its URL."))
                        return@use
                    }
                    link.send("ping")
                    link.send("handoff_challenge", JSONObject().put("requestId", offer.getString("requestId")).put("userCode", "ABCD"))
                    var m = link.read(); while (m.getString("type") == "pong") m = link.read()
                    assertEquals("handoff_approved", m.getString("type"))
                    link.send("handoff_ready", JSONObject().put("requestId", offer.getString("requestId")))
                    val launch = link.read().getJSONObject("launch")
                    if (launch.getString("serverId") != id || hello.getString("serverId") != id) { link.send("error", JSONObject().put("message", "Another server")); return@use }
                    asked = launch.getJSONObject("playback").put("profile", offer.getString("profileId"))
                    link.send("state", JSONObject().put("contentId", launch.getJSONObject("playback").getString("contentId")))
                    runCatching { link.read() }
                }
            }
        }
        val why = Socket("127.0.0.1", door.localPort).use { s ->
            s.soTimeout = 5_000
            runCatching { SiloHandoff(CastLink(s.getInputStream(), s.getOutputStream()), CastSender("me", "Harbour", url, "server-1")) { approved += it }.play(CastFilm("episode-1", "Pilot", 61.5, "p1", "Ana"), 5_000) }.exceptionOrNull()?.message
        }
        silo.join(5_000)
        asked to why
    }

    @Test fun playsWhenTheTvKnowsTheServerByAnotherAddress() {
        val (asked, why) = handOver("server-1")
        assertEquals(null, why)
        assertEquals(listOf("ABCD"), approved)
        assertEquals("episode-1", asked!!.getString("contentId"))
        assertEquals("p1", asked.getString("profile"))
        assertEquals(61.5, asked.getDouble("resumePosition"), 0.0)
    }

    @Test fun aSlashOnTheAddressMakesNoDifference() = assertEquals(null, handOver("server-1", url = "$ours/").second)

    @Test fun saysWhatIsWrong() {
        assertEquals("Silo on this TV is signed in to a different server", handOver("server-2").second)
        assertEquals("Silo on this TV needs an update", handOver(null).second)
        assertEquals("Silo on this TV needs an update", handOver("server-1", listOf(1)).second)
        assertTrue(approved.isEmpty())
    }

    /** From Silo's own notice on the network. */
    @Test fun namesServersAsSiloDoes() = assertEquals("aHR0cDovLzE5Mi4xNjguMS4xMDo4MDkw", SiloHandoff.serverId("http://192.168.1.10:8090/"))
}
