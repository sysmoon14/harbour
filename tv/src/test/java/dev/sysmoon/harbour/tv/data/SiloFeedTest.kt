package dev.sysmoon.harbour.tv.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** What Silo's answers mean, going by how its own notes on them say they look. */
class SiloFeedTest {
    private val asked = ArrayList<String>()
    private fun feed(answer: (String) -> String) = SiloFeed(object : SiloDoor {
        override val ready = true
        override fun ask(path: String): String { asked += path; return answer(path) }
        override fun address(path: String) = "http://silo$path"
    })
    private val noon = Instant.parse("2026-01-02T12:00:00Z").toEpochMilli()
    private val hour = 3_600_000L

    @Test fun everyPageOfTheChannels() {
        val all = feed { p ->
            if ("cursor=" !in p) """{"items":[{"id":"ch-1","number":"101","name":"BBC One","mode":"live","tags":[],"group":"Entertainment","logo_url":"/api/v2/x?exp=1","favorite":false,"listed":true}],"page":{"has_more":true,"next_cursor":"a/b="},"lineup_revision":"r"}"""
            else """{"items":[{"id":"ch-2","name":"beIN 1","mode":"live","tags":[],"favorite":false,"listed":true}],"page":{"has_more":false,"next_cursor":null},"lineup_revision":"r"}"""
        }.channels()
        assertEquals(listOf(SiloChannel("ch-1", "BBC One", "101", "Entertainment", "/api/v2/x?exp=1"), SiloChannel("ch-2", "beIN 1")), all)
        assertEquals(listOf("/tv/channels?mode=live&limit=500", "/tv/channels?mode=live&limit=500&cursor=a%2Fb%3D"), asked)
    }

    @Test fun whenTheChannelsChangeHalfWayItStartsAgain() {
        var lost = true
        val all = feed { p ->
            if ("cursor=" !in p) """{"items":[{"id":"ch-1","name":"One"}],"page":{"has_more":true,"next_cursor":"a"}}"""
            else if (lost) { lost = false; throw IOException("answered 400") } else """{"items":[{"id":"ch-2","name":"Two"}],"page":{"has_more":false}}"""
        }.channels()
        assertEquals(listOf("ch-1", "ch-2"), all.map { it.id })
    }

    private fun page(end: String, cells: String) = """{"items":[{"channel":{"id":"ch-1","name":"One"},"cells":[$cells]}],"page":{"has_more":false},"end":"$end","start":"x","server_time":"x","timezone":"UTC"}"""
    private fun program(from: String, to: String, title: String, more: String = "") = """{"start_at":"$from","end_at":"$to","status":"program","program":{"id":"p","channel_id":"ch-1","start_at":"$from","end_at":"$to","title":"$title"$more}}"""

    @Test fun theGuideIsReadSixHoursAtATime() = runBlocking {
        val got = ArrayList<String>()
        val reached = feed { p ->
            when {
                "start=2026-01-02T12:00:00Z&end=2026-01-02T18:00:00Z" in p -> page("2026-01-02T15:00:00.000Z", program("2026-01-02T11:30:00.000Z", "2026-01-02T15:00:00.000Z", "The film"))
                "start=2026-01-02T15:00:00Z&end=2026-01-02T21:00:00Z" in p -> page("2026-01-02T21:00:00Z", program("2026-01-02T15:00:00Z", "2026-01-02T16:00:00Z", "One", ""","listing":"none"""") + "," +
                    """{"start_at":"2026-01-02T16:00:00Z","end_at":"2026-01-02T17:00:00Z","status":"block","block":{"start_at":"2026-01-02T16:00:00Z","end_at":"2026-01-02T17:00:00Z","program_count":12}},""" +
                    """{"start_at":"2026-01-02T17:00:00Z","end_at":"2026-01-02T20:00:00Z","status":"unavailable","reason":"no_program"},""" + program("2026-01-02T20:00:00Z", "2026-01-02T22:00:00Z", "The match", ""","subtitle":"Live""""))
                "start=2026-01-02T21:00:00Z&end=2026-01-02T22:00:00Z" in p -> page("2026-01-02T22:00:00Z", program("2026-01-02T20:00:00Z", "2026-01-02T22:00:00Z", "The match"))
                else -> error(p)
            }
        }.guide(noon, noon + 10 * hour) { got += "${(it.start - noon) / 60_000}-${(it.stop - noon) / 60_000} ${it.title} ${it.more}" }
        assertEquals("a page that was cut short is carried on from there", noon + 10 * hour, reached)
        assertEquals(listOf("-30-180 The film null", "240-300 null null", "480-600 The match Live", "480-600 The match null"), got)
    }

    @Test fun whereThereIsNothingMoreItStops() = runBlocking {
        val until = feed { p -> page(p.substringAfter("&end="), "") }.guide(noon, noon + 1000 * hour, enough = 24 * hour) { }
        assertEquals(noon + 24 * hour, until)
        assertEquals(4, asked.size)
    }

    @Test fun whatAProgrammeIsAbout() {
        fun about(cell: String, program: String) = feed { p -> if (p.startsWith("/tv/programs/")) program else page("2026-01-02T12:01:00Z", cell) }.about("ch 1", noon)
        assertEquals("Two teams play.", about(program("2026-01-02T12:00:00Z", "2026-01-02T14:00:00Z", "The match"), """{"id":"p","start_at":"2026-01-02T12:00:00Z","end_at":"2026-01-02T14:00:00Z","title":"The match","description":"Two teams play.","credits":[]}"""))
        assertEquals(listOf("/tv/guide?channel_id=ch+1&start=2026-01-02T12:00:00Z&end=2026-01-02T12:01:00Z", "/tv/programs/p"), asked)
        assertNull(about("""{"start_at":"2026-01-02T12:00:00Z","end_at":"2026-01-02T12:01:00Z","status":"unavailable"}""", ""))
    }
}
