package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

class LeavingTest {
    private val zone = ZoneId.of("Europe/London")
    private val today = LocalDate.of(2026, 12, 27)
    private fun at(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun leaver(id: String, due: String, vararg ids: String, kept: Boolean = false, title: String = id) = Leaver(id, title, ids.toList(), at(due), kept)

    private fun candidate(id: String, name: String, due: Any?, kind: String = "title", heads: List<String>? = listOf("DELETE_FILES")) =
        JSONObject().put("titleId", id).put("titleName", name).put("subjectKind", kind).put("dueAt", due ?: JSONObject.NULL).put("actions", heads?.let { JSONObject().put("heads", JSONArray(it)) } ?: JSONObject.NULL)
    private fun said(vararg all: JSONObject, enabled: Boolean = true, paused: Boolean = false) =
        JSONObject().put("lifecycleInstanceGates", JSONObject().put("enabled", enabled).put("actionsPaused", paused)).put("lifecycleCandidates", JSONArray(all.toList()))

    @Test fun `only what will really be deleted is leaving`() {
        val w = Leaving.waiting(said(
            candidate("later", "Later", "2027-01-07T10:00:00Z"),
            candidate("first", "First", "2027-01-04T17:57:00Z"),
            candidate("tagged", "Tagged by a rule", "2027-01-01T10:00:00Z", heads = listOf("ADD_TAGS")),
            candidate("season", "Just one season", "2027-01-01T10:00:00Z", kind = "season"),
            candidate("whole", "Title and all", "2027-01-05T17:57:00+01:00", heads = listOf("NOTIFY", "DELETE_TITLE")),
            candidate("never", "No date yet", null),
            candidate("first", "First, by another rule", "2027-01-06T17:57:00Z"),
            candidate("not\"an id", "Odd", "2027-01-01T10:00:00Z")))
        assertEquals("soonest first, and each once", listOf("first", "whole", "later"), w.all.map { it.id })
        assertEquals("First", w.all[0].title); assertEquals(at("2027-01-04T17:57:00Z"), w.all[0].at); assertEquals("", w.idle)
    }

    @Test fun `nothing is leaving while Scryer isn't deleting`() {
        val one = candidate("a", "A", "2027-01-04T17:57:00Z")
        Leaving.waiting(said(one, paused = true)).let { assertTrue(it.all.isEmpty()); assertTrue("paused" in it.idle) }
        Leaving.waiting(said(one, enabled = false)).let { assertTrue(it.all.isEmpty()); assertTrue("switched off" in it.idle) }
    }

    @Test fun `titles are called what Silo calls them`() {
        fun ext(vararg p: Pair<String, String>) = JSONArray(p.map { JSONObject().put("source", it.first).put("value", it.second) })
        val due = listOf("film", "show", "anime", "gone", "bare").map { Leaving.Due(it, it, 5) }
        val got = Leaving.leavers(due, JSONObject()
            .put("t0", JSONObject().put("id", "film").put("facet", "MOVIE").put("tags", JSONArray(listOf("Keep"))).put("imdbId", "TT0109830").put("externalIds", ext("tvdb" to "77", "tmdb" to "13", "imdb" to "tt0109830")))
            .put("t1", JSONObject().put("id", "show").put("facet", "SERIES").put("tags", JSONArray(listOf("kids", "keepsake"))).put("imdbId", JSONObject.NULL).put("externalIds", ext("tmdb" to "1396", "tvdb" to "81189")))
            .put("t2", JSONObject().put("id", "anime").put("facet", "ANIME").put("tags", JSONArray()).put("externalIds", ext("anidb" to "5", "tvdb" to "9", "tmdb" to "x1")))
            .put("t3", JSONObject.NULL)
            .put("t4", JSONObject().put("id", "bare").put("facet", "MOVIE")))
        assertEquals(listOf("film", "show", "anime", "bare"), got.map { it.id })
        assertEquals(listOf("movie-tmdb-13", "movie-imdb-tt0109830", "movie-tvdb-77"), got[0].ids)
        assertEquals("a show goes by its TVDB number first", listOf("series-tvdb-81189", "series-tmdb-1396"), got[1].ids)
        assertEquals(listOf("series-tvdb-9"), got[2].ids); assertEquals(emptyList<String>(), got[3].ids)
        assertEquals("only the tag itself keeps one", listOf(true, false, false, false), got.map { it.kept })
        assertEquals("it comes back as it was saved", got, got.map { Leaver.of(JSONObject(it.toJson().toString())) })
    }

    @Test fun `what is asked of Scryer`() {
        val ask = Leaving.ask().getString("query")
        assertTrue(ask, "ruleStates: [ENABLED]" in ask && "actionsPaused" in ask); assertFalse("titleTagDefinitions" in ask)
        assertTrue("titleTagDefinitions" in Leaving.ask(tags = true).getString("query"))
        val names = Leaving.names(listOf(Leaving.Due("a-1", "A", 0), Leaving.Due("b_2", "B", 0))).getString("query")
        assertTrue(names, "t0: title(id: \"a-1\")" in names && "t1: title(id: \"b_2\")" in names)
        val on = Leaving.keep("a-1", true); assertEquals("""{"titleIds":["a-1"],"add":["keep"]}""".let { JSONObject(it).toString() }, on.getJSONObject("variables").getJSONObject("input").toString())
        val off = Leaving.keep("a-1", false).getJSONObject("variables").getJSONObject("input"); assertEquals("keep", off.getJSONArray("remove").getString(0)); assertFalse(off.has("add"))
        val done = JSONObject("""{"updateTitleTags":[{"id":"a-1","tags":["keep"]}]}""")
        assertTrue(Leaving.kept("a-1", done, true)); assertFalse(Leaving.kept("a-1", done, false)); assertFalse("somebody else's", Leaving.kept("b", done, true))
        assertTrue(Leaving.tagged(JSONObject("""{"titleTagDefinitions":[{"label":"kids"},{"label":"keep"}]}"""))); assertFalse(Leaving.tagged(JSONObject("{}")))
    }

    @Test fun `Scryer says no inside an answer`() {
        assertEquals(1, Leaving.answer(JSONObject("""{"data":{"a":1}}""")).getInt("a"))
        try { Leaving.answer(JSONObject("""{"data":null,"errors":[{"message":"no","extensions":{"code":"UNAUTHORIZED"}}]}""")); fail() } catch (e: Leaving.Refused) { assertEquals("UNAUTHORIZED", e.code) }
        val half = JSONObject("""{"data":{"t0":null,"t1":{"id":"a"}},"errors":[{"message":"gone","extensions":{"code":"NOT_FOUND"}}]}""")
        assertEquals("one title that has gone doesn't hide the rest", "a", Leaving.answer(half, some = true).getJSONObject("t1").getString("id"))
        try { Leaving.answer(JSONObject("""{"data":{"t0":null},"errors":[{"message":"no"}]}"""), some = true); fail() } catch (e: Leaving.Refused) { assertEquals("no", e.message) }
        try { Leaving.answer(JSONObject("{}")); fail() } catch (e: Leaving.Refused) { assertEquals("", e.code) }
    }

    @Test fun `an address however it was pasted`() {
        for (s in listOf("10.0.0.2:8085", "http://10.0.0.2:8085/", "http://10.0.0.2:8085/graphql", "http://10.0.0.2:8085/settings/profile?tab=keys#x", " http://10.0.0.2:8085/movies/abc ")) assertEquals(s, "http://10.0.0.2:8085", Leaving.address(s))
        assertEquals("https://home.example/scryer", Leaving.address("https://home.example/scryer/settings/users"))
        assertEquals("a name isn't a page", "https://settings.example", Leaving.address("https://settings.example/"))
    }

    @Test fun `days are the calendar's, here`() {
        fun on(due: String, kept: Boolean = false) = leaver("a", due, kept = kept).leaves(today, zone)
        on("2027-01-04T17:57:00Z").let { assertEquals("8 days", it.pill); assertEquals("Leaves in 8 days, on Monday 4 January. Hold OK to keep it.", it.hint); assertEquals("leaves Monday 4 January", it.fate); assertEquals("Leaves Mon 4 Jan", it.note) }
        on("2026-12-28T00:10:00Z").let { assertEquals("Tomorrow", it.pill); assertEquals("Leaves tomorrow.", it.line); assertEquals("leaves tomorrow", it.fate) }
        on("2026-12-27T23:59:00Z").let { assertEquals("Today", it.pill); assertEquals("Leaves today.", it.line) }
        on("2026-12-26T09:00:00Z").let { assertEquals("Today", it.pill); assertEquals("Leaves any time now.", it.line) }
        on("2027-01-04T17:57:00Z", kept = true).let { assertEquals("Kept, so it won't be deleted. Hold OK to change your mind.", it.hint); assertEquals("is staying", it.fate); assertEquals("Would leave Mon 4 Jan", it.note) }
        assertEquals("the summer's clock counts", LocalDate.of(2027, 7, 2), leaver("a", "2027-07-01T23:30:00Z").leaves(today, zone).day)
    }

    @Test fun `how many, and when`() {
        fun some(vararg days: Pair<String, Boolean>) = days.map { (d, k) -> leaver("a", "${d}T12:00:00Z", kept = k).leaves(today, zone) }
        assertEquals("3 titles leave between Monday 4 and Thursday 7 January", Leaving.summary(some("2027-01-07" to false, "2027-01-04" to false, "2027-01-04" to false, "2027-01-01" to true)))
        assertEquals("2 titles leave between Thursday 31 December and Friday 1 January", Leaving.summary(some("2026-12-31" to false, "2027-01-01" to false)))
        assertEquals("1 title leaves on Monday 4 January", Leaving.summary(some("2027-01-04" to false)))
        assertEquals("2 titles leave tomorrow", Leaving.summary(some("2026-12-28" to false, "2026-12-28" to false)))
        assertEquals("You've kept them all", Leaving.summary(some("2027-01-04" to true)))
        assertEquals("OK keeps one, and OK again lets it go. 1 kept, 2 leaving.", Leaving.tally(some("2027-01-04" to true, "2027-01-04" to false, "2027-01-05" to false)))
    }

    @Test fun `it says so once, three days before`() {
        val all = listOf(leaver("a", "2027-01-04T17:57:00Z"), leaver("b", "2027-01-04T18:54:00Z"), leaver("c", "2027-01-04T18:54:00Z", kept = true), leaver("d", "2027-01-07T10:00:00Z", title = "Karen Read"))
        fun say(on: String, told: String = "") = Leaving.notice(all, LocalDate.parse(on), zone, told)
        assertNull("too soon", say("2026-12-31"))
        val (n, day) = say("2027-01-01")!!
        assertEquals("2 titles go on Monday", n.title); assertEquals("Nobody has kept them", n.message); assertEquals("clock", n.icon); assertEquals("Monday", n.short); assertEquals("choose", n.does); assertEquals(Leaving.OPENS, n.opens)
        assertNull("not twice", say("2027-01-02", day)); assertEquals("2 titles go tomorrow", say("2027-01-03")!!.first.title); assertEquals("Tomorrow", say("2027-01-03")!!.first.short)
        assertEquals("the next day's still get a word", "Karen Read goes on Thursday", say("2027-01-04", day)!!.first.title)
        assertEquals("Nobody has kept it", say("2027-01-05", day)!!.first.message)
        assertNull("once they're kept there's nothing to say", Leaving.notice(all.map { it.copy(kept = true) }, LocalDate.parse("2027-01-03"), zone, ""))
    }

    private fun card(id: String, show: String = "", on: Float = -1f) = Card("silo:$id", CardKind.TITLE, id, "Silo", hint = "OK tells you more.", target = id, progress = on, position = if (on > 0) 60.0 else 0.0, silo = SiloFacts(id, if (id.startsWith("movie")) "movie" else "episode", show))

    @Test fun `cards say when they go, wherever they are`() {
        val by = Leaving.by(listOf(leaver("a", "2027-01-04T17:57:00Z", "movie-tmdb-1", "movie-imdb-tt1"), leaver("b", "2027-01-05T17:57:00Z", "series-tvdb-9", kept = true)))
        val cards = listOf(card("movie-tmdb-1"), card("movie-tmdb-2"), card("episode-1", "series-tvdb-9"), Card("live:1", CardKind.CHANNEL, "One", "Live TV"))
        val marked = Leaving.mark(cards, by, today, zone)
        assertEquals(listOf("8 days", null, "9 days", null), marked.map { it.leaves?.pill }); assertTrue(marked[2].leaves!!.kept)
        assertEquals(listOf("Leaves in 8 days, on Monday 4 January. Hold OK to keep it.", "OK tells you more."), marked.take(2).map { it.does })
        assertEquals("what it says otherwise is left alone", cards.map { it.hint }, marked.map { it.hint })
        assertEquals("twice is the same as once", marked, Leaving.mark(marked, by, today, zone))
        assertSame(cards[1], marked[1]); assertEquals("and it comes off again", cards, Leaving.mark(marked, emptyMap(), today, zone))
        assertEquals("it isn't saved with the card", cards[0], Card.of(JSONObject(marked[0].toJson().toString())))
    }

    @Test fun `their own row comes second and starts on the first title`() {
        val by = Leaving.by(listOf(leaver("a", "2027-01-04T17:57:00Z", "movie-tmdb-1"), leaver("b", "2027-01-05T17:57:00Z", "series-tvdb-9")))
        val show = Card("silo:series-tvdb-9", CardKind.TITLE, "Show", "Silo", target = "episode-1", silo = SiloFacts("series-tvdb-9", "series", "series-tvdb-9"))
        val going = listOf(card("episode-4", "series-tvdb-9", .4f))
        val all = by.values.distinct().map { it.leaves(today, zone) }
        val row = Leaving.row(all + leaver("c", "2027-01-08T12:00:00Z").leaves(today, zone), Leaving.mark(listOf(card("movie-tmdb-1", on = .9f), show, card("movie-tmdb-5")), by, today, zone), going)!!
        assertEquals(listOf(Leaving.ALL, "silo:movie-tmdb-1", "silo:series-tvdb-9"), row.cards.map { it.id })
        assertEquals("even one that Silo hasn't got", "3 titles", row.cards[0].now); assertEquals("3 titles leave between Monday 4 and Friday 8 January", row.cards[0].meta)
        assertEquals("a show carries on at the episode they're on", "episode-4", row.cards[2].target); assertEquals(.4f, row.cards[2].progress)
        assertEquals("something finished since has no bar", -1f, row.cards[1].progress)
        assertNull(Leaving.row(emptyList(), emptyList(), going)); assertEquals(1, Leaving.row(all, emptyList(), going)!!.cards.size)

        val rows = listOf(Row("silo:new", "New", listOf(card("movie-tmdb-8"))), Row("silo:top", "Top", listOf(card("movie-tmdb-7"))))
        val laid = Leaving.among(rows, row, near = true)
        assertEquals(listOf("silo:new", Leaving.ROW, "silo:top"), laid.map { it.id }); assertEquals(laid, Leaving.among(laid, row, near = true)); assertEquals(rows, Leaving.among(laid, null, near = true)); assertEquals(listOf(Leaving.ROW), Leaving.among(emptyList(), row, near = false).map { it.id })
        assertEquals("last while there's time", listOf("silo:new", "silo:top", Leaving.ROW), Leaving.among(laid, row, near = false).map { it.id })

        val nav = HomeNav(3, 1)
        nav.setRows(0, listOf(Row("x", "", listOf(card("movie-tmdb-8"))))); nav.setRows(2, laid)
        nav.move(Dir.UP); nav.move(Dir.RIGHT); nav.move(Dir.RIGHT); nav.move(Dir.DOWN); nav.move(Dir.DOWN)
        assertEquals(1, nav.shelf); assertEquals("on the first title, not the list of them all", 1, nav.card)
        nav.move(Dir.LEFT); assertEquals(0, nav.card)
    }

    @Test fun `near is the last three days, with nobody keeping it`() {
        fun near(due: String, kept: Boolean = false) = Leaving.near(listOf(leaver("far", "2027-01-09T12:00:00Z"), leaver("a", due, kept = kept)).map { it.leaves(today, zone) })
        assertFalse(near("2026-12-31T12:00:00Z")); assertTrue(near("2026-12-30T23:30:00Z")); assertTrue(near("2026-12-27T12:00:00Z"))
        assertTrue("due, and Scryer hasn't got round to it", near("2026-12-26T12:00:00Z")); assertFalse(near("2026-12-28T12:00:00Z", kept = true)); assertFalse(Leaving.near(emptyList()))
    }
}
