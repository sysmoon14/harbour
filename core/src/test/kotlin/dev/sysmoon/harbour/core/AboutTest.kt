package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutTest {
    private val base = "http://silo.test:8096"
    private fun about(json: String) = About.of(JSONObject(json), base)

    private val film = about("""{"content_id":"f1","type":"movie","title":"Sintel","year":2010,"runtime":14,"content_rating":"PG","genres":["Animation","Fantasy","Adventure","Drama"],
        "overview":" A girl looks for her dragon. ","rating_tmdb":7.34,"rating_imdb":null,"rating_rt_critic":null,"studios":["Blender Foundation","Another"],"countries":["NL","Belgium"],"release_date":"2010-09-30T00:00:00Z",
        "backdrop_url":"/api/v2/art/back?sig=1","logo_url":null,"overlay_summary":{"resolution":"2160p","audio_channels":"5.1"},
        "cast":[{"person_id":"7","name":"Halina Reijn","character":"Sintel"},{"person_id":"8","name":"Thom Hoffman","character":"Shaman"}],
        "crew":[{"person_id":"9","name":"Jan Morgenstern","job":"Original Music Composer"},{"person_id":"3","name":"Sam Gaffer","job":"Gaffer"},{"person_id":"2","name":"Colin Levy","job":"Writer"},{"person_id":"2","name":"Colin Levy","job":"Director","photo_url":"/p/2"},{"person_id":"","name":"Nobody","job":"Director"}],
        "extras":[{"content_id":"x2","kind":"behind_the_scenes","title":"Making it","duration_seconds":1920,"still_url":"/s/x2"},{"content_id":"x1","kind":"trailer","title":null,"duration_seconds":52}],
        "videos":[{"kind":"trailer","site":"YouTube","site_key":"abc-1","name":"Official trailer"},{"kind":"clip","site":"YouTube","site_key":"clip_2","name":"The gate"},{"kind":"clip","site":"Vimeo","site_key":"9","name":"No"},{"kind":"clip","site":"YouTube","site_key":"a b&c","name":"Odd"}],
        "user_state":{"in_watchlist":true,"played":false},"user_data":{"position_seconds":300,"duration_seconds":888,"played":false},
        "playback_variants":[{"default_file_id":12}],
        "versions":[{"file_id":11,"resolution":"2160p","file_size":3800000000,"audio_tracks":[{"codec":"ac3","channels":6,"language":"eng"},{"codec":"aac","channels":2,"language":"eng"},{"codec":"aac","channels":2,"language":"eng","title":"Director's commentary"}],
              "subtitle_tracks":[{"language":"fre"},{"language":"eng"},{"language":"dut"},{"language":"eng","hearing_impaired":true},{"language":"deu","forced":true}]},
            {"file_id":12,"resolution":"1080p","file_size":905000000,"audio_tracks":[{"codec":"aac","channels":2,"language":"und"}]}],
        "subtitles":[{"language":"es","source":"downloaded"}]}""")

    @Test fun `a name with nothing in it isn't anybody`() {
        val a = about("""{"content_id":"f2","type":"movie","title":"T","cast":[{"person_id":"1","name":" "},{"person_id":"2","name":" Ada  Vale "}],"crew":[{"person_id":"3","name":"  ","job":"Writer"},{"person_id":"4","name":"Cher","job":"Music"}]}""")
        assertEquals(listOf("Ada  Vale"), a.cast.map { it.name }); assertEquals(listOf("Cher"), a.crew.map { it.name })
        assertEquals(listOf("AV", "C"), (a.cast + a.crew).map { it.initials }); assertEquals("", Actor("5", " ", "", "").initials)
    }

    @Test fun `a film, in the words that go on the screen`() {
        assertEquals("2010 \u00b7 10 min left \u00b7 PG \u00b7 Animation, Fantasy, Adventure", film.facts())
        assertEquals("2010 \u00b7 10 min left \u00b7 PG", film.facts(brief = true))
        assertEquals("A girl looks for her dragon.", film.overview)
        assertEquals("7.3", film.score)
        assertEquals(listOf("4K", "5.1"), film.quality)
        assertEquals("$base/api/v2/art/back?sig=1", film.backdrop)
        assertEquals(listOf("Came out 30 September 2010", "Made by Blender Foundation", "Netherlands, Belgium", "Scored 7.3 out of 10 on TMDB"), film.lines)
        assertTrue(film.listed); assertFalse(film.seen); assertFalse(film.show)
        assertEquals("nothing known is nothing said", "", about("""{"content_id":"f2","type":"movie","title":"Bare"}""").run { facts() + score + lines.joinToString() + file })
    }

    @Test fun `who made it, the ones people look for first`() {
        assertEquals(listOf("Halina Reijn", "Thom Hoffman"), film.cast.map { it.name })
        assertEquals(listOf("Colin Levy" to "Writer, Director", "Jan Morgenstern" to "Music", "Sam Gaffer" to "Gaffer"), film.crew.map { it.name to it.part })
    }

    @Test fun `extras that are here, and only what they lack from YouTube`() {
        assertEquals(listOf("Trailer" to "1 min", "Making it" to "Behind the scenes \u00b7 32 min", "The gate" to "Clip \u00b7 From YouTube"), film.extras.map { it.title to it.line })
        assertEquals("$base/s/x2", film.extras[1].still)
        val tube = about("""{"content_id":"f3","type":"movie","title":"T","videos":[{"kind":"trailer","site":"YouTube","site_key":"abc-1","name":"Official trailer"}]}""").extras.single()
        assertEquals("abc-1", tube.tube); assertTrue(tube.trailer)
        val plays = film.extras[1].card(film)
        assertEquals(listOf("x2", "Making it", "Sintel \u00b7 Behind the scenes", "extra", "f1"), listOf(plays.target, plays.title, plays.meta, plays.silo?.type, plays.silo?.series))
    }

    @Test fun `the copies there are, and what's in each`() {
        assertEquals(listOf("4K" to "3.8 GB", "1080p" to "0.9 GB"), film.copies.map { it.name to it.size })
        assertEquals("the one Silo would choose", "12", film.file)
        assertEquals(listOf("English, 5.1", "English, stereo", "Director's commentary"), film.copies[0].sounds)
        assertEquals("ours first, one for each language, and not those for foreign parts alone", listOf("English", "Dutch", "French", "Spanish"), film.copies[0].words)
        assertEquals(listOf("Track 1, stereo"), film.copies[1].sounds)
        assertEquals(listOf("a", "b", "and 3 more"), About.few(listOf("a", "b", "c", "d", "e"), 3))
        assertEquals(listOf("a", "b", "c"), About.few(listOf("a", "b", "c"), 3))
    }

    @Test fun `its card carries on, and remembers why it was on Carry on`() {
        val had = Card("silo:f1", CardKind.TITLE, "Sintel", "Silo", art = "small", target = "f1", silo = SiloFacts("f1", "movie", from = "in_progress", stamp = "then"))
        val c = film.card(had)
        assertEquals(300.0, c.position, 0.0)
        assertEquals("small", c.art)
        assertEquals(SiloFacts("f1", "movie", "", "in_progress", "then", listed = true), c.silo)
        assertEquals("not somebody else's reason", "", film.card(had.copy(silo = SiloFacts("e9", "episode", from = "next_up"))).silo?.from)
    }

    private val show = about("""{"content_id":"s1","type":"series","title":"The Brook","year":2024,"season_count":2,"content_rating":"U","genres":["Animation"],"first_air_date":"2024-04-03","networks":["Channel 9"],"studios":["Reed"],"play_content_id":"e4","backdrop_url":"/b","logo_url":"/l"}""")

    @Test fun `a show`() {
        assertEquals("2024 \u00b7 2 series \u00b7 U \u00b7 Animation", show.facts())
        val two = Series.list(JSONObject("""{"items":[{"season_number":0,"is_specials":true},{"season_number":3}]}"""))
        assertEquals("specials aren't a series", "2024 \u00b7 1 series \u00b7 U \u00b7 Animation", show.counted(two).facts())
        assertEquals("nobody knows yet", show, show.counted(emptyList()))
        assertEquals("only specials", "2024 \u00b7 Series \u00b7 U \u00b7 Animation", show.counted(two.filter { it.specials }).facts())
        assertEquals(listOf("First shown 3 April 2024", "Shown on Channel 9"), show.lines)
        assertEquals("e4" to "s1", show.card().let { it.target to it.silo?.series })
        assertEquals(listOf("Series 1", "Series 2", "Specials"), Series.list(JSONObject("""{"items":[{"season_number":0},{"season_number":2},{"season_number":1}]}""")).map { it.name })
        val far = Series.list(JSONObject("""{"items":[
            {"content_id":"a","season_number":1,"episode_count":8,"user_data":{"watched_count":8,"unplayed_count":0,"played":true}},
            {"content_id":"b","season_number":2,"episode_count":10,"user_data":{"watched_count":3,"unplayed_count":5}},
            {"content_id":"c","season_number":3,"episode_count":6},{"content_id":"d","season_number":0,"episode_count":1,"user_data":{"watched_count":0,"unplayed_count":1}},{"season_number":4}]}"""))
        assertEquals("only those that are here count", listOf("Watched", "3 of 8 watched", "6 episodes", "", "1 episode"), far.map { it.far })
        assertEquals(listOf("a", "b", "c", "", "d"), far.map { it.id }); assertEquals(listOf(true, false, false, false, false), far.map { it.done })
        assertEquals("series 1" to "the specials", far.first().inside to far.last().inside)
    }

    @Test fun `a series with a name goes by that`() {
        fun called(title: String, n: Int, show: String = "The Brook") = Seasons.called(title, n, show)
        for (plain in listOf("", "Season 2", "Series 2", "season 02", "2", "The Brook", "The Brook: Season 2", "Season 2 - The Brook".removeSuffix(" - The Brook"), "Staffel 2")) assertEquals(plain, "", called(plain, 2))
        assertEquals("", called("Specials", 0)); assertEquals("", called("Season 0", 0)); assertEquals("Holiday specials", called("Holiday specials", 0))
        assertEquals("The Long Winter", called("The Long Winter", 2)); assertEquals("The Long Winter", called("Season 2: The Long Winter", 2)); assertEquals("The Long Winter", called("The Brook: The Long Winter", 2)); assertEquals("Coven", called("Season 3 \u2013 Coven", 3)); assertEquals("Coven", called("Season 3 (Coven)", 3))
        assertEquals("somebody else's number is part of the name", "Season 4", called("Season 4", 2)); assertEquals("2049", called("2049", 2)); assertEquals("Brookside", called("Brookside", 1, "Brook")); assertEquals("1984", called("1984", 1))
        val s = Series.list(JSONObject("""{"items":[{"content_id":"a","season_number":1,"title":"Season 1"},{"content_id":"b","season_number":2,"title":"Season 2: The Long Winter"},{"season_number":0,"title":"Specials"}]}"""), "The Brook")
        assertEquals(listOf("Series 1", "The Long Winter", "Specials"), s.map { it.name }); assertEquals(listOf("series 1", "The Long Winter", "the specials"), s.map { it.inside })
        // And its episodes, on cards from anywhere.
        val names = SeasonNames(); assertTrue(names.wants("s1", 1_000)); assertTrue(names.learn("s1", s, 1_000)); assertFalse("nothing new", names.learn("s1", s, 2_000)); assertFalse(names.wants("s1", 3_000)); assertTrue("there may be another by now", names.wants("s1", 3_000 + 8 * 24 * 60 * 60_000L)); assertFalse(names.wants("", 0))
        val card = Card("silo:e", CardKind.TITLE, "The Brook", "Silo", "Series 2, episode 3 \u00b7 Ice", silo = SiloFacts("e", "episode", "s1", season = 2, episode = 3))
        val kept = SeasonNames(JSONObject(names.toJson().toString()))
        assertEquals("The Long Winter, episode 3 \u00b7 Ice", kept.put(card).meta); assertEquals("said already", kept.put(card), kept.put(kept.put(card)))
        assertEquals("only a number", "Series 1, episode 3", kept.put(card.copy(meta = "Series 1, episode 3", silo = card.silo!!.copy(season = 1))).meta); assertEquals("another show", card, kept.put(card).let { kept.put(card.copy(silo = card.silo!!.copy(series = "s2"))).copy(silo = card.silo) })
        assertEquals(emptyMap<Int, String>(), SeasonNames(JSONObject("""{"s1":5}""")).of("s1"))
    }

    @Test fun `episodes that aren't here yet`() {
        val today = java.time.LocalDate.of(2026, 12, 29)
        fun e(n: Int, on: String?) = """{"content_id":"e$n","season_number":1,"episode_number":$n,"title":"Part $n","runtime":50${if (on == null) "" else ""","air_date":"$on""""}}"""
        val all = Episode.coming(JSONObject("""{"items":[${listOf(e(9, "2027-02-14"), e(1, "2026-12-20"), e(3, "2026-12-27"), e(4, "2026-12-29T00:00:00Z"), e(5, "2026-12-30"), e(6, "2027-01-03"), e(7, null), e(8, "2027-01-10"), e(2, "2026-11-01")).joinToString(",")}]}"""), base, today, after = 1)
        assertEquals(listOf("3. Part 3" to "Not here yet", "4. Part 4" to "Today", "5. Part 5" to "Tomorrow", "6. Part 6" to "Sunday", "8. Part 8" to "10 January 2027", "9. Part 9" to "14 February 2027"), all.map { it.name to it.line })
        assertEquals(listOf("Aired Sunday 27 December", "Airs today", "Airs tomorrow", "Airs Sunday 3 January 2027"), all.take(4).map { it.came }); assertTrue(all.none { it.here })
        assertEquals("nothing else is waited for", listOf(4, 5, 6, 8, 9), Episode.coming(JSONObject("""{"items":[${listOf(e(3, "2026-12-27"), e(4, "2026-12-29"), e(5, "2026-12-30"), e(6, "2027-01-03"), e(8, "2027-01-10"), e(9, "2027-02-14")).joinToString(",")}]}"""), base, today, after = 3).map { it.number })
    }

    @Test fun `what they think of it`() {
        fun of(more: String) = about("""{"content_id":"f","type":"movie","title":"T"$more}""")
        assertEquals(null, of("").loved); assertEquals(null, of(""","user_state":{"in_watchlist":true}""").loved); assertEquals(true, of(""","user_state":{"is_favorite":true}""").loved); assertEquals(0 to 9, of("").rated to of(""","user_rating":9""").rated)
        assertEquals(listOf("\u00bd star", "1 star", "1\u00bd stars", "2 stars", "4\u00bd stars", "5 stars"), listOf(1, 2, 3, 4, 9, 10).map(About::stars))
        val c = of(""","user_state":{"is_favorite":true}""").card(); assertTrue(c.silo!!.loved); assertEquals("there and back", c, Card.of(JSONObject(c.toJson().toString())))
    }

    @Test fun `its episodes`() {
        val all = Episode.list(JSONObject("""{"items":[
            {"content_id":"e5","season_number":1,"episode_number":5,"title":"Midsummer","overview":"The longest day.","air_date":"2024-06-18","runtime":24,"still_url":"/s5","files":[{"file_id":1}]},
            {"content_id":"e4","season_number":1,"episode_number":4,"title":"The burrow","runtime":25,"files":[{"file_id":1}],"user_data":{"position_seconds":780,"duration_seconds":1500}},
            {"content_id":"e3","season_number":1,"episode_number":3,"title":"Episode 3","files":[{"file_id":1}],"user_data":{"played":true}},
            {"content_id":"e6","season_number":1,"episode_number":6,"episode_number_end":7,"title":"Lily pads","files":[{"file_id":1}]},
            {"content_id":"e8","season_number":1,"episode_number":8,"title":"Not here","files":[]}]}"""), base)
        assertEquals(listOf("Episode 3", "4. The burrow", "5. Midsummer", "6\u20137. Lily pads"), all.map { it.name })
        assertEquals(listOf("", "12 min left", "24 min", ""), all.map { it.line })
        assertEquals("18 June 2024", all[2].came)
        assertTrue(all[0].seen)
        val c = all[1].card(show.card())
        assertEquals(listOf("The Brook", "Series 1, episode 4 \u00b7 12 min left", "e4", "$base/l"), listOf(c.title, c.meta, c.target, c.logo))
        assertEquals(780.0, c.position, 0.0)
        assertEquals("s1", c.silo?.series)
        assertEquals("Series 1, episode 5 \u00b7 Midsummer", all[2].card(show.card()).meta)
        assertEquals("there and back", c, Card.of(JSONObject(c.toJson().toString())))
    }
}
