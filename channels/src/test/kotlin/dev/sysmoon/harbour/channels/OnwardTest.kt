package dev.sysmoon.harbour.channels

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class OnwardTest {
    private var now = 1_000_000_000L
    private val asked = ArrayList<String>()
    private val agents = HashSet<String?>()
    /** Where each address leads, or itself when there's a stream there. */
    private val leads = HashMap<String, String>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        asked += url
        agents += chain.request().header("User-Agent")
        val to = leads[url] ?: throw IOException("Nothing there")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").body("".toResponseBody())
            .apply { if (to == url) code(200) else code(302).header("Location", to) }.build()
    }.build()
    private val onward = Onward(http) { now }
    private fun from(url: String) = runBlocking { onward.from(url, "Silo/1") }

    @Test fun siloIsGivenThePlainAddressASecureOneLeadsTo() {
        leads["https://tv.example/live/u/p/1.ts"] = "http://edge.example/live/u/p/1.ts?token=abc%2Fd"
        assertEquals("http://edge.example/live/u/p/1.ts?token=abc%2Fd", from("https://tv.example/live/u/p/1.ts"))
        assertEquals("The stream itself is left for Silo to open", listOf("https://tv.example/live/u/p/1.ts"), asked)
        assertEquals("A provider may only let whoever asked open it", setOf<String?>("Silo/1"), agents)
    }

    @Test fun howeverManySecureOnesComeFirst() {
        leads["https://tv.example/1.ts"] = "/other/1.ts"
        leads["https://tv.example/other/1.ts"] = "https://edge.example/1.ts"
        leads["https://edge.example/1.ts"] = "http://edge.example/1.ts"
        assertEquals("http://edge.example/1.ts", from("https://tv.example/1.ts"))
    }

    @Test fun aPlainAddressIsLeftAlone() {
        assertEquals("http://tv.example/1.ts", from("http://tv.example/1.ts"))
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun secureAllTheWayIsLeftAloneAndNotLookedAtEachTime() {
        leads["https://tv.example/1.ts"] = "https://edge.example/1.ts?token=1"
        leads["https://edge.example/1.ts?token=1"] = "https://edge.example/1.ts?token=1"
        repeat(3) { assertEquals("https://tv.example/1.ts", from("https://tv.example/1.ts")) }
        assertEquals(2, asked.size)
        now += 2 * 3_600_000
        from("https://tv.example/1.ts")
        assertEquals(4, asked.size)
    }

    @Test fun whatCantBeFoundOutIsLeftToSilo() {
        assertEquals("https://gone.example/1.ts", from("https://gone.example/1.ts"))
        leads["https://round.example/1.ts"] = "https://round.example/2.ts"
        leads["https://round.example/2.ts"] = "https://round.example/1.ts"
        assertEquals("https://round.example/1.ts", from("https://round.example/1.ts"))
        leads["https://odd.example/1.ts"] = "rtmp://odd.example/1"
        assertEquals("https://odd.example/1.ts", from("https://odd.example/1.ts"))
    }

    /** One that takes the call and then says nothing. Waiting on a socket can't be interrupted, so the limit has to hang up on it. */
    @Test fun oneThatNeverAnswersIsOnlyWaitedForSoLong() {
        java.net.ServerSocket(0).use { quiet ->
            val onward = Onward(OkHttpClient()) { now }
            val from = System.nanoTime()
            val url = "https://127.0.0.1:${quiet.localPort}/1.ts"
            assertEquals(url, runBlocking { onward.from(url, "Silo/1") })
            val took = (System.nanoTime() - from) / 1_000_000
            assertTrue("$took ms", took in 3_500..6_000)
        }
    }
}
