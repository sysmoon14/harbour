package dev.sysmoon.harbour.channels

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList

/** What everybody watches, going by what Silo has written down. */
class ViewingTest {
    @get:Rule val folder = TemporaryFolder()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var code = 200
    private val silo = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/api/v2/admin/tv/live/history") { x ->
            asked += "${x.requestHeaders.getFirst("Authorization")} ${x.requestURI.query}"
            val second = "cursor=two" in x.requestURI.query
            val body = """{"items":[{"session_id":"s","user_id":"1","profile_id":"${if (second) "p2" else "p1"}","channel_id":"c1","programs":[{"title":"The Quiz","from":"2027-01-04T20:00:00Z","seconds":1800}],"started_at":"2027-01-04T20:00:00Z","watched_seconds":1800,"outcome":"watched"}],"page":{"has_more":${!second}${if (second) "" else ",\"next_cursor\":\"two\""}}}""".toByteArray()
            x.sendResponseHeaders(code, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        start()
    }
    private val url = "http://127.0.0.1:${silo.address.port}"
    @After fun last() = silo.stop(0)
    private fun refused(what: suspend () -> Unit): String = try { runBlocking { what() }; fail("It should have said no"); "" } catch (e: Said) { e.message.orEmpty() }

    @Test fun aKeyIsTriedBeforeItsKept() = runBlocking {
        val file = folder.newFolder().resolve("channels.json")
        val kept = Kept(file)
        val it = Viewing(kept)
        assertTrue("Nothing to ask with", it.recent().isEmpty() && asked.isEmpty())
        code = 401; assertTrue("know that key" in refused { it.use(url, "sa_wrong") })
        code = 403; assertTrue("admin:monitor:read" in refused { it.use(url, "sa_other") })
        assertTrue("answering" in refused { it.use("http://127.0.0.1:1", "sa_other") })
        assertNull(kept.now.viewing)
        code = 200
        it.use("127.0.0.1:${silo.address.port}/", "sa_right")
        assertEquals(Viewing.Key(url, "sa_right"), kept.now.viewing)
        assertEquals("Page after page", listOf("p1", "p2"), it.recent().map { s -> s.who })
        assertTrue(asked.last().startsWith("Bearer sa_right "))
        val so = asked.size
        it.recent(); assertEquals("It was only just asked", so, asked.size)
        it.use(url, ""); assertEquals("The one it has will do", "sa_right", kept.now.viewing!!.key)
        assertTrue("It doesn't go to anybody else", "key as well" in refused { it.use("http://127.0.0.1:1", "") })
        it.use("", ""); assertNull(kept.now.viewing)
        assertTrue(it.recent().isEmpty())
    }

    private val now = ZonedDateTime.parse("2027-01-13T20:30:00Z[Europe/London]")
    private fun on(channel: String, start: String, minutes: Int = 40, title: String = "", who: String = "me") =
        Viewing.Sitting(who, channel, start, minutes * 60.0, if (title.isEmpty()) emptyList() else listOf(Viewing.Seen(title, start, minutes * 60.0)))

    @Test fun whatSomebodyTendsToHaveOnAboutNow() {
        val all = listOf(
            on("one", "2027-01-11T20:00:00Z", title = "The Quiz"), on("one", "2027-01-12T20:10:00Z", title = "The Quiz"),
            on("two", "2027-01-05T19:30:00Z"), on("two", "2027-01-06T19:30:00Z"),
            on("morning", "2027-01-11T08:00:00Z"), on("morning", "2027-01-12T08:00:00Z"),
            on("once", "2027-01-12T20:00:00Z", title = "A Film"), on("once", "2027-01-12T21:00:00Z", title = "A Film"),
            on("passing", "2027-01-11T20:00:00Z", 2), on("passing", "2027-01-12T20:00:00Z", 2),
            on("long", "2027-01-11T17:00:00Z", 240), on("long", "2027-01-12T17:00:00Z", 240),
            on("theirs", "2027-01-11T20:00:00Z", who = "them"), on("theirs", "2027-01-12T20:00:00Z", who = "them"),
        )
        val (channels, titles) = Viewing.habits(all, "me", now)
        assertEquals("The latest first, and one that was still on counts", setOf("one", "long", "two"), channels.toSet())
        assertEquals("two", channels.last())
        assertEquals("Twice in one evening isn't coming back to it", listOf("The Quiz"), titles)
        assertEquals(emptyList<String>() to emptyList<String>(), Viewing.habits(all, "nobody", now))
    }
}
