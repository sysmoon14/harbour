package dev.sysmoon.harbour.core

import org.json.JSONObject
import java.time.LocalDate
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class WantedTest {
    private val now = 1_800_000_000_000L
    private fun iso(ago: Long) = java.time.Instant.ofEpochMilli(now - ago).toString()

    private val search = JSONObject("""{"results":[
        {"media_type":"movie","tmdb_id":11,"title":"Faraway Hill","year":2024,"overview":"A mapmaker.","poster_path":"/p.jpg","backdrop_path":"/b.jpg","availability":"missing","request":{"requestable":true}},
        {"media_type":"movie","tmdb_id":12,"title":"Far From Home","availability":"available","library_content_id":"x"},
        {"media_type":"series","tmdb_id":13,"title":"The Farrier","year":2021,"poster_path":"/f.jpg","backdrop_path":null,"availability":"missing","request":{"requestable":false,"reason":"already_requested","state":"approved","request_id":"r1","requested_by_viewer":true}},
        {"media_type":"person","tmdb_id":14,"title":"Somebody","availability":"missing"},
        {"media_type":"movie","tmdb_id":0,"title":"No number","availability":"missing"}]}""")

    @Test fun `only what isn't here is offered`() {
        val all = Wanted.found(search)
        assertEquals(listOf("Faraway Hill", "The Farrier"), all.map { it.title })
        val (film, show) = all
        assertTrue(film.can && !film.coming); assertEquals("", film.refusal)
        assertTrue(show.coming && show.withdrawable && show.series)
        val (a, b) = all.map { it.card(now) }
        assertEquals(CardKind.WISH, a.kind); assertEquals(Sign.WANT, a.mark); assertEquals("2024 \u00b7 Film", a.meta)
        assertEquals("https://image.tmdb.org/t/p/w780/b.jpg", a.art)
        assertEquals(Sign.ASKED, b.mark); assertEquals("2021 \u00b7 Waiting its turn", b.meta)
        assertEquals("a poster will do", "https://image.tmdb.org/t/p/w780/f.jpg", b.art)
        assertEquals("", Wanted.picture("//elsewhere/x.jpg", "w780"))
        assertEquals("", Wanted.picture("https://elsewhere/x.jpg", "w780"))
    }

    @Test fun `a show knows which of its series can be asked for`() {
        val w = Wanted.detail(JSONObject("""{"media_type":"series","tmdb_id":13,"title":"The Farrier","year":2021,"availability":"missing","runtime":0,"genres":["Drama","Mystery","Crime"],"content_rating":"15","request":{"requestable":true},
            "seasons":[{"season_number":0,"episode_count":3,"availability":"missing"},{"season_number":1,"episode_count":8,"air_date":"2021-01-01","availability":"available"},{"season_number":2,"episode_count":8,"air_date":"2022-01-01","availability":"partial"},
            {"season_number":3,"episode_count":8,"air_date":"2023-01-01","availability":"missing","requested":true},{"season_number":4,"episode_count":8,"availability":"missing"},{"season_number":5,"episode_count":8,"air_date":"2030-01-01","availability":"missing"}]}"""), LocalDate.of(2026, 12, 24))!!
        assertEquals("15 \u00b7 Drama, Mystery", w.facts)
        assertEquals("specials aren't a series", listOf(1, 2, 3, 4, 5), w.parts.map { it.number })
        assertEquals("not what's here, asked for, or hasn't begun", listOf(2, 4), w.left.map { it.number })
        val body = w.ask(listOf(2))
        assertEquals("series", body.getString("media_type")); assertEquals(13, body.getInt("tmdb_id")); assertEquals("[2]", body.getJSONArray("seasons").toString())
        assertFalse(w.ask().has("seasons"))
        assertFalse("a film has none", Wanted.found(search)[0].ask(listOf(1)).has("seasons"))
        assertEquals("1 h 52 min \u00b7 12", Wanted.detail(JSONObject("""{"media_type":"movie","tmdb_id":1,"title":"X","runtime":112,"content_rating":"12"}"""), LocalDate.now())!!.facts)
        assertNull(Wanted.detail(JSONObject("{}"), LocalDate.now()))
    }

    @Test fun `how it's going is said in a few plain words`() {
        fun going(state: String, load: String? = null) = Wanted.mine(JSONObject("""{"items":[{"id":"r","media_type":"movie","tmdb_id":1,"title":"X","state":"$state"${load?.let { ""","download":$it""" }.orEmpty()}}]}""")).single().let { it.going(now) to it.card(now, way = true) }
        assertEquals("Waiting for a yes", going("pending").first)
        assertEquals("Waiting its turn", going("approved").first)
        assertEquals("On its way", going("processing").first)
        going("processing", """{"phase":"downloading","percent":43,"updated_at":"${iso(60_000)}"}""").let { (said, card) -> assertEquals("Downloading, 43%", said); assertEquals(said, card.now); assertEquals(.43f, card.progress, .001f); assertEquals(Sign.NONE, card.mark) }
        assertEquals("Downloading", going("processing", """{"phase":"something new","percent":null,"updated_at":"${iso(0)}"}""").first)
        assertEquals("Nearly here", going("processing", """{"phase":"importing","updated_at":"${iso(0)}"}""").first)
        going("processing", """{"phase":"downloading","percent":43,"updated_at":"${iso(Wanted.STALE_MS + 1)}"}""").let { (said, card) -> assertEquals("old figures aren't shown as if they were new", "On its way", said); assertEquals(-1f, card.progress, 0f) }
        for (over in listOf("available", "declined", "cancelled", "failed")) assertFalse(over, Wanted(false, 1, "X", state = over).coming)
        val some = Wanted(true, 1, "X", state = "approved", asked = listOf(3, 1), request = "r", mine = true)
        assertEquals("Series 1, 3 \u00b7 Waiting its turn", some.card(now, way = true).now)
        assertTrue(some.withdrawable); assertFalse(some.copy(state = "processing").withdrawable); assertFalse(some.copy(mine = false).withdrawable)
    }

    @Test fun `why not, when it can't be`() {
        fun why(reason: String) = Wanted(false, 1, "X", reason = reason).refusal
        assertEquals("You've asked for as many as you can for now", why("quota_exceeded"))
        assertEquals("Asking is switched off in Silo", why("requests_disabled"))
        assertEquals("This one can't be asked for now", why("something new"))
    }

    @Test fun `what is on its way survives a restart`() {
        val all = Wanted.mine(JSONObject("""{"items":[{"id":"r","media_type":"series","tmdb_id":1,"title":"X","year":2020,"state":"approved","poster_path":"/p.jpg","seasons":[2]}]}"""))
        val back = Wanted.list(Wanted.json(all))
        assertEquals(all, back)
        assertEquals("r", back.single().request); assertTrue(back.single().withdrawable)
    }

    @Test fun `what isn't here starts on a line of its own, and the arrows cross between them`() {
        val f = Finder(emptyList(), 1, 3)
        // Four that are here, and five that aren't.
        f.results(4, 5)
        assertEquals(listOf(0, 0, 0, 1, 2, 2, 2, 3, 3), (0 until 9).map(f::row)); assertEquals(listOf(0, 1, 2, 0, 0, 1, 2, 0, 1), (0 until 9).map(f::column))
        assertEquals(4, f.rows); assertEquals(2, f.line(1))
        f.move(Dir.RIGHT); f.move(Dir.RIGHT); assertFalse(f.move(Dir.RIGHT)); assertEquals(2, f.at)
        f.move(Dir.DOWN); assertEquals("the last on a shorter line", 3, f.at)
        assertFalse("the next one is on another line", f.move(Dir.RIGHT))
        f.move(Dir.DOWN); assertEquals(4, f.at); f.move(Dir.RIGHT); f.move(Dir.RIGHT); f.move(Dir.DOWN); assertEquals(8, f.at)
        assertFalse(f.move(Dir.DOWN)); f.move(Dir.UP); assertEquals(5, f.at); f.move(Dir.UP); assertEquals(3, f.at)
        // More arriving underneath moves nothing.
        f.results(2); f.move(Dir.RIGHT); f.results(2, 4, to = f.at); assertEquals(1, f.at); f.move(Dir.DOWN); assertEquals(3, f.at)
        // Nothing here at all: the others start at the top.
        f.results(0, 3); assertEquals(0, f.row(0)); assertEquals(1, f.rows)
    }

    @Test fun `three groups, and an empty one takes no room`() {
        val f = Finder(emptyList(), 1, 3)
        f.results(2, 4, 1)
        assertEquals(listOf(0, 0, 1, 1, 1, 2, 3), (0 until 7).map(f::row)); assertEquals(listOf(0, 0, 1, 1, 1, 1, 2), (0 until 7).map(f::group))
        repeat(3) { f.move(Dir.DOWN) }; assertEquals(6, f.at)
        f.results(2, 0, 1); assertEquals(listOf(0, 0, 1), (0 until 3).map(f::row)); assertEquals(2, f.group(2))
        f.results(0, 0, 2); assertEquals(0, f.row(0)); assertEquals(2, f.group(0)); assertEquals(1, f.rows)
    }

    // On TV.

    private val zone = java.time.ZoneId.of("Europe/London")
    private fun at(day: Int, hour: Int, minute: Int = 0) = java.time.ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun `a programme says where and when`() {
        val t = at(24, 20, 30)
        val found = listOf(LiveCards.Found(LiveCards.channel(0, "a/b", "Dave", "https://l/d.png"), "Top Gear", at(24, 20), at(24, 21)), LiveCards.Found(LiveCards.channel(1, "two", "BBC Two", null), "Top Gear", at(24, 23), at(25, 0), bell = true))
        val (on, later) = found.map { it.card(t, zone) }
        assertEquals("Dave \u00b7 until 21:00", on.meta); assertEquals(.5f, on.progress); assertEquals("Top Gear", on.now); assertEquals("Dave", on.big)
        assertEquals("a/b", LiveCards.channel(on)); assertEquals("https://l/d.png", on.logo)
        assertEquals("BBC Two \u00b7 today at 23:00", later.meta); assertEquals("without a badge, what was searched for is what's large", "Top Gear" to "23:00 \u00b7 BBC Two", later.big to later.now); assertEquals(Sign.BELL, later.mark); assertEquals(-1f, later.progress)
        assertTrue(on.id != later.id)
        fun said(start: Long) = found[1].copy(start = start, stop = start + 3_600_000).card(t, zone).let { it.meta.substringAfter("\u00b7 ") to it.now }
        assertEquals("tomorrow at 00:30" to "Fri 00:30 \u00b7 BBC Two", said(at(25, 0, 30)))
        assertEquals("Tuesday at 21:00" to "Tue 21:00 \u00b7 BBC Two", said(at(29, 21)))
        assertEquals("yesterday at 21:00" to "Wed 21:00 \u00b7 BBC Two", said(at(23, 21)))
        assertEquals("Monday at 21:00" to "Mon 21:00 \u00b7 BBC Two", said(at(21, 21)))
        found[1].copy(start = at(24, 18), stop = at(24, 19)).card(t, zone).let { assertEquals("OK plays it from the start", it.hint); assertEquals(Sign.NONE, it.mark); assertEquals(-1f, it.progress); assertEquals("BBC Two \u00b7 today at 18:00", it.meta) }
        assertEquals("Thursday 31 December at 21:00" to "31 Dec \u00b7 BBC Two", said(at(31, 21)))
        found[1].copy(start = at(24, 20), stop = at(24, 21)).card(t, zone).let { assertEquals("on now", "Top Gear" to "BBC Two", it.big to it.now) }
        found[0].copy(start = at(29, 21), stop = at(29, 22)).card(t, zone).let { assertEquals("the badge says which channel", "Dave" to "Tue 21:00 Top Gear", it.big to it.now) }
    }

    @Test fun `a channel's own card is known by the same name`() = assertEquals("x:1", LiveCards.channel(Card("live:x:1", CardKind.CHANNEL, "X", LiveCards.SOURCE)))

    // Reminders.

    @Test fun `a channel says when there's a reminder for it`() {
        val clock = { t: Long -> "T${(t - now) / 60_000}" }
        val card = Card("live:1", CardKind.CHANNEL, "Sport One", LiveCards.SOURCE, meta = "The Build-up", hint = "OK tunes in")
        val link = LiveCards.links[0]
        val bells = listOf(LiveCards.Bell("1", "Sport One", "Later still", now + 7_200_000, now + 9_000_000), LiveCards.Bell("1", "Sport One", "City v Rovers", now + 3_600_000, now + 7_200_000),
            LiveCards.Bell("", "Premier League", "A match", now + 60_000, now + 9_000_000, match = "77"))
        val (a, b, c) = LiveCards.ring(listOf(card, card.copy(id = "live:2"), link), bells, now, clock)
        assertEquals(Sign.BELL, a.mark); assertEquals("The Build-up \u00b7 City v Rovers at T60", a.meta); assertTrue("Hold OK" in a.hint)
        assertEquals(Sign.NONE, b.mark); assertEquals("The Build-up", b.meta)
        assertEquals(link, c)
    }

    @Test fun `a reminder says how long there is, and opens the right thing`() {
        val clock = { _: Long -> "21:00" }
        fun said(ms: Long, match: String = "") = LiveCards.Bell("a b", "Sport One", "City v Rovers", now + ms, now + 7_200_000, match).notice(now, clock)
        assertEquals("In 2 minutes on Sport One", said(120_000).message); assertEquals("In 2 minutes on Sport One", said(108_000).message)
        assertEquals("In 1 minute on Sport One", said(45_000).message); assertEquals("Starting now on Sport One", said(5_000).message); assertEquals("Starting now on Sport One", said(-60_000).message)
        assertEquals("the TV was off", "Started at 21:00 on Sport One", said(-600_000).message)
        assertEquals(LiveCards.CHANNEL + "a%20b", said(0).opens); assertTrue(said(0).bell)
        said(300_000, "77").let { assertEquals("In 5 minutes, Sport One", it.message); assertEquals(LiveCards.MATCH + "77", it.opens) }
    }

    @Test fun `what's already known about a channel is there at once`() {
        val s = LiveCards.Showing("The Build-up", now - 60_000, now + 60_000, "City v Rovers", now + 600_000)
        assertEquals(listOf("The Build-up", "City v Rovers"), LiveCards.known(s, now).map { it.title })
        assertEquals(listOf("City v Rovers"), LiveCards.known(s, now + 120_000).map { it.title })
        assertTrue(LiveCards.known(null, now).isEmpty())
    }
}
