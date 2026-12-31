package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What has happened so far, what was just said and what Silo says to a question: what's asked for and when, and how it's put. */
class StoryTest {
    private val here = Here("Slack Tide", 2, 4, 1_267.0)
    private fun bullet(n: Int, text: String, title: String = "Moorings", series: Int = 2) = """{"text":"$text","episode":{"id":"s${series}e$n","season":$series,"number":$n,"title":"$title"},"line":{"text":"A line.","start_seconds":12.5}}"""
    private fun event(text: String) = """{"text":"$text","line":{"text":"A line.","start_seconds":600}}"""
    private fun section(state: String, more: String = "") = """{"state":"$state","language":"en"$more}"""
    private val none = section("empty", ""","reason":"not_a_premiere"""")
    private fun read(previously: String = none, last: String = none, soFar: String? = null, target: String = """{"content_id":"s2e4","file_id":"48213","resume_seconds":1267.0,"catch_up_suggested":true}""") =
        Recaps.of(JSONObject("""{"target":$target,"chip_hidden":false,"earlier_available":false,"previously":$previously,"last_season":$last${soFar?.let { ""","so_far":$it""" }.orEmpty()}}"""))
    private val told = section("ready", ""","bullets":[${bullet(1, "The Constance comes in empty.", "The Pilot Boat")},${bullet(3, "Isla finds the page.", "Episode 3")},${bullet(2, "Tom owns up.")},${bullet(1, "The log is torn.", "The Pilot Boat")}]""")
    private val far = section("ready", ""","up_to_seconds":1260,"exact":true,"events":[${event("Isla shows Mara the page.")},${event("Tom signs.")}]""")
    private fun part(n: Int, series: Int = 2) = Episode("s${series}e$n", series, n, if (n == 1) "The Pilot Boat" else "Episode $n")

    @Test fun `what this Silo does`() {
        fun can(json: String) = Story.can(JSONObject(json))
        assertEquals(setOf("just-said", "recaps", "ask"), can("""{"state":"available","allowed":true,"just_said":true,"recaps":true,"ask":true,"text_provider":"set"}"""))
        assertEquals("an older one hasn't heard of questions", setOf("just-said", "recaps"), can("""{"state":"available","allowed":true,"just_said":true,"recaps":true}"""))
        assertEquals("nobody's told it which AI to use", setOf("just-said"), can("""{"state":"available","allowed":true,"just_said":true,"recaps":false,"ask":false,"text_provider":"none"}"""))
        assertEquals("nobody's turned it on", emptySet<String>(), can("""{"state":"disabled","allowed":true,"just_said":false,"recaps":false}"""))
        assertEquals("not for this person", emptySet<String>(), can("""{"state":"available","allowed":false,"just_said":true,"recaps":true,"ask":true}"""))
    }

    @Test fun `how it's asked`() {
        assertEquals("/watch/episode%3As02e04/companion?open=last_season&app_language=en-GB", Story.recaps("episode:s02e04"))
        assertEquals("/watch/e4/companion?open=last_season&app_language=en-GB&file_id=42&at=1267", Story.recaps("e4", "42", 1_267.8))
        assertEquals("too soon for there to be any", "/watch/e4/companion?open=last_season&app_language=en-GB&file_id=42", Story.recaps("e4", "42", 119.9))
        // Silo turns down one that says where they are in something that isn't on.
        assertEquals(setOf("kind", "app_language"), Story.write(Recap.Kind.SO_FAR, at = 1_267.0).keySet())
        Story.write(Recap.Kind.SO_FAR, "42", "a1", 1_267.8).let { assertEquals("so_far", it.getString("kind")); assertEquals("42", it.getString("file_id")); assertEquals("a1", it.getString("playback_attempt_id")); assertEquals(1_267, it.getInt("at_seconds")) }
        assertFalse("only that one is up to anywhere", Story.write(Recap.Kind.BEFORE, "42", "a1", 1_267.8).has("at_seconds"))
        assertEquals("/watch/e4/companion/earlier?file_id=42&recapped=true&app_language=en-GB", Story.covered("e4", "42"))
        assertEquals("a moment later, for what they were in the middle of", "/watch/e4/dialogue/lines?file_id=42&at=1269", JustSaid.path("e4", "42", 1_267.8))
        assertEquals("/watch/e4/dialogue/lines?file_id=42&at=2", JustSaid.path("e4", "42", -1.0))
    }

    @Test fun `a stop for each episode, and this one up to where they are`() {
        val c = Catching().apply { saw(read(told, soFar = far)) }
        assertTrue(c.recaps!!.away); assertEquals("s2e4", c.recaps!!.id); assertEquals("48213", c.recaps!!.file)
        assertEquals("there's nothing to ask for", emptyList<Recap>(), c.due()); assertFalse(c.waiting); assertEquals(Story.CARE, c.note); assertEquals("", c.why)
        val s = c.stops(here)
        assertEquals("the oldest first", listOf("Episode 1", "Episode 2", "Episode 3", "So far in this episode"), s.map { it.name })
        assertEquals("some are only called by their number", listOf("The Pilot Boat", "Moorings", "", "Slack Tide"), s.map { it.title })
        assertEquals(listOf("The Constance comes in empty. The log is torn."), s[0].said)
        assertEquals("each thing in this one is by itself", listOf("Isla shows Mara the page.", "Tom signs."), s[3].said); assertTrue(s[3].now); assertFalse(s.any { it.writing }); assertEquals("", s[3].upTo)
        assertEquals(listOf(false, false, false, true), s.map { it.dots })
        assertEquals("Series 2, episode 4" to "Slack Tide \u00b7 21 minutes in", c.about(here))
        assertEquals("a series with a name", "The Long Winter, episode 4" to "Slack Tide", c.about(here.copy(at = 0.0, called = mapOf(2 to "The Long Winter"))))
    }

    @Test fun `one a recap goes by and doesn't mention still has something said of it`() {
        val c = Catching().apply { saw(read(told)) }
        val more = Catching.covered(JSONObject("""{"items":[{"episode":{"id":"s2e0","season":2,"number":0,"title":"Before"},"synopsis":"One thing happens. ${"Then another does, and it goes on. ".repeat(12)}"},
            {"episode":{"id":"s2e2","season":2,"number":2,"title":"Moorings"},"events":[{"text":"Not this."}]},{"episode":{"id":"s2e9","season":2,"number":9},"events":[]},
            {"episode":{"id":"s2e5","season":2,"number":5,"title":"Neaps"},"events":[{"text":"First."},{"text":" "},{"text":"Second."},{"text":"Third."}]}]}"""))
        assertEquals("nothing to say is nothing to show", listOf("s2e0", "s2e2", "s2e5"), more.map { it.id })
        val s = c.stops(here, more)
        assertEquals(listOf("s2e0", "s2e1", "s2e2", "s2e3", "s2e5"), s.map { it.id })
        assertEquals("what the recap says comes first", listOf("Tom owns up."), s[2].said); assertEquals(listOf("First. Second."), s[4].said)
        assertTrue(s[0].said.single().let { it.length <= 220 && it.startsWith("One thing happens. Then") && it.endsWith("goes on.") })
    }

    @Test fun `a lot about one episode is set out one thing at a time`() {
        val c = Catching().apply { saw(read(section("ready", ""","bullets":[${(1..5).joinToString(",") { bullet(1, "Thing $it.") }}]"""))) }
        c.stops(Here.of(part(2), 0.0)).single().let { assertEquals((1..5).map { n -> "Thing $n." }, it.said); assertTrue(it.dots); assertFalse(it.now) }
        assertEquals("one that's only called by its number has no name", Here("", 2, 2, 5.0), Here.of(part(2), 5.0)); assertEquals("The Pilot Boat", Here.of(part(1), 0.0).title)
    }

    @Test fun `each is asked for once, and looked at until it's there`() {
        val c = Catching()
        c.saw(read(section("not_started"), soFar = section("not_started")))
        val due = c.due(); assertEquals(listOf(Recap.Kind.BEFORE, Recap.Kind.SO_FAR), due.map { it.kind }); assertEquals("and no more than that", emptyList<Recap>(), c.due())
        assertTrue(c.waiting); assertEquals(Story.WRITING, c.note)
        val known = { n: Int -> if (n == 2) (1..8).map { part(it) } else emptyList() }
        c.stops(here, known = known).let { s -> assertEquals("what there will be", listOf("Episode 1", "Episode 2", "Episode 3", "So far in this episode"), s.map { it.name }); assertTrue(s.all { it.writing && it.said.isEmpty() }); assertEquals(listOf("s2e1", "s2e2", "s2e3", ""), s.map { it.id }) }
        assertEquals("nobody knows yet", listOf("Earlier episodes", "So far in this episode"), c.stops(here).map { it.name })
        assertEquals("as many as it goes back", (3..8).map { "s2e$it" }, c.stops(here.copy(number = 9), known = known).dropLast(1).map { it.id })
        due.forEach(c::begun)
        c.saw(read(section("preparing"), soFar = section("preparing"))); assertTrue(c.waiting); assertEquals(emptyList<Recap>(), c.due())
        c.saw(read(told, soFar = section("preparing"))); assertTrue(c.waiting); assertEquals(listOf(false, false, false, true), c.stops(here).map { it.writing })
        c.saw(read(told, soFar = far)); assertFalse(c.waiting); assertEquals(Story.CARE, c.note)
    }

    @Test fun `one that won't be written isn't asked for again`() {
        val c = Catching(); c.saw(read(section("not_started"), soFar = section("not_started")))
        val (before, now) = c.due()
        c.refused(before); assertTrue("the other might be", c.waiting); c.begun(now)
        c.saw(read(section("not_started"), soFar = far)); assertFalse(c.waiting); assertEquals(emptyList<Recap>(), c.due())
        assertEquals(Story.SOME, c.note); assertEquals(listOf("So far in this episode"), c.stops(here).map { it.name }); assertEquals("", c.why)
        // Silo said it would, and then had never heard of it.
        val d = Catching(); d.saw(read(section("not_started"))); d.due().forEach(d::begun); d.saw(read(section("not_started")))
        assertFalse(d.waiting); assertEquals(emptyList<Recap>(), d.due()); assertEquals(Story.NONE, d.note); assertEquals(Story.NONE, d.why); assertEquals(emptyList<Stop>(), d.stops(here))
        // Silo tried, and couldn't.
        val e = Catching(); e.saw(read(section("failed", ""","retry_after_seconds":840"""))); assertEquals("it says when it will try again", emptyList<Recap>(), e.due()); assertEquals(Story.NONE, e.why)
        // It had said one was on its way, and then that it had no such thing.
        val g = Catching(); g.saw(read(section("preparing"))); assertTrue(g.waiting); g.over(); assertFalse(g.waiting); assertEquals(Story.NONE, g.why); assertEquals(emptyList<Stop>(), g.stops(here))
        assertTrue("turned on" in Catching().apply { over() }.why)
        // It turned out to have to go by the French.
        val f = Catching(); f.saw(read(section("not_started"))); f.due().forEach(f::begun); f.saw(read("""{"state":"not_started","language":"fr"}""")); assertTrue(f.waiting); assertEquals(1, f.due().size)
    }

    @Test fun `one in another language is put into theirs`() {
        fun french(state: String, text: String) = """{"state":"ready","language":"fr","translation":{"state":"$state","language":"en-GB"},"bullets":[${bullet(1, text)}]}"""
        val c = Catching(); c.saw(read(french("not_started", "Le bateau arrive vide.")))
        assertTrue("it isn't shown in French meanwhile", c.stops(here).single().writing)
        c.due().single().let { assertEquals(Recap.Kind.BEFORE, it.kind); c.begun(it) }; assertEquals(emptyList<Recap>(), c.due())
        c.saw(read(french("preparing", "Le bateau arrive vide."))); assertTrue(c.waiting)
        c.saw(read(french("ready", "The boat comes in empty."))); assertFalse(c.waiting); assertEquals(listOf("The boat comes in empty."), c.stops(here).single().said)
        c.saw(read(french("failed", "Le bateau arrive vide."))); assertEquals("better than nothing", listOf("Le bateau arrive vide."), c.stops(here).single().said)
    }

    @Test fun `an earlier one does until the one they asked for is written`() {
        val c = Catching(); c.saw(read(soFar = """{"state":"not_started","language":"en","up_to_seconds":900,"exact":false,"events":[${event("Isla shows Mara the page.")}]}"""))
        assertEquals(1, c.due().size); assertTrue(c.waiting); assertEquals(Story.WRITING, c.note)
        c.stops(here).single().let { assertEquals("Slack Tide", it.title); assertEquals("up to 15:00", it.upTo); assertFalse(it.writing); assertEquals(1, it.said.size) }
    }

    @Test fun `before a new series, how the last one ended`() {
        val range = ""","range":{"season":1,"first_episode":6,"last_episode":8}"""
        val c = Catching(); val first = Here("The Pilot Boat", 2, 1)
        c.saw(read(section("empty", ""","reason":"nothing_earlier""""), section("not_started", range)))
        assertEquals("How series 1 ended" to "Before series 2, episode 1", c.about(first))
        assertEquals(listOf("s1e6", "s1e7", "s1e8"), c.stops(first) { n -> (1..8).map { part(it, n) } }.map { it.id })
        assertEquals("How series 1 ended", c.stops(first).single().name)
        c.saw(read(section("empty"), section("ready", """$range,"bullets":[${bullet(8, "She gets her licence.", "Landfall", 1)},${bullet(6, "The light goes out.", "Fog", 1)}]""")))
        assertEquals(listOf("Fog", "Landfall"), c.stops(first).map { it.title })
        assertEquals("they're in it by now", "Series 2, episode 1" to "The Pilot Boat \u00b7 9 minutes in", c.about(first.copy(at = 540.0)))
        assertEquals("both have names", "How The Storm ended" to "Before The Calm, episode 1", c.about(first.copy(called = mapOf(1 to "The Storm", 2 to "The Calm"))))
    }

    @Test fun `a film is only ever itself`() {
        val film = Here("North by the Marsh", at = 4_324.0)
        val c = Catching(); c.saw(read(section("empty", ""","reason":"not_an_episode""""), section("empty", ""","reason":"not_an_episode""""), """{"state":"ready","up_to_seconds":4320,"exact":true,"events":[${event("Edie comes back.")}]}"""))
        c.stops(film).single().let { assertEquals("So far", it.name); assertEquals("", it.title); assertEquals("up to 1:12:00", it.upTo); assertTrue(it.now) }
        assertEquals("2018 \u00b7 Drama" to "1 hour 12 minutes in", c.about(film, "2018 \u00b7 Drama"))
        assertEquals(listOf("1 minute in", "1 hour in", "2 hours 1 minute in"), listOf(65.0, 3_600.0, 7_299.0).map(Story::into))
    }

    @Test fun `beside the film, what's on comes first`() {
        val c = Catching().apply { saw(read(told, soFar = far)) }
        val other = Stop("s2e2x", "Episode 5", "Undertow", listOf("They search the bay."), series = 2, number = 5)
        assertEquals(listOf("So far in this episode", "Episode 5", "Episode 3", "Episode 2", "Episode 1"), c.beside(here, listOf(other)).map { it.name })
        c.beside(here)[0].let { assertTrue(it.now); assertEquals("they can see what it's called", "", it.title); assertEquals("up to 21:00", it.upTo); assertEquals(listOf("Isla shows Mara the page.", "Tom signs."), it.said) }
        assertEquals("the rest is as it is on its own page", c.stops(here).dropLast(1).asReversed(), c.beside(here).drop(1))
        val d = Catching().apply { saw(read(told, soFar = section("not_started", ""","up_to_seconds":1260"""))) }
        d.beside(here)[0].let { assertTrue(it.writing); assertEquals("nothing's written, so it's as far as they are", "up to 21:07", it.upTo) }
        assertEquals("too soon to say", listOf("Episode 3", "Episode 2", "Episode 1"), Catching().apply { saw(read(told)) }.beside(here.copy(at = 60.0)).map { it.name })
    }

    @Test fun `why there's nothing to go over`() {
        fun why(vararg r: String) = Catching().apply { saw(read(r[0], r.getOrElse(1) { none }, r.getOrNull(2))) }.why
        assertEquals("There\u2019s nothing to catch up on yet.", why(none)); assertFalse(read().worth)
        assertTrue("subtitles" in why(none, none, section("empty", ""","reason":"no_subtitles"""")))
        assertTrue("turned on" in why(section("off"), section("off"))); assertFalse(read(section("off"), section("off")).worth)
        assertEquals("something newer than this isn't waited for", emptyList<Recap>(), Catching().apply { saw(read(section("pondering"))) }.due())
        assertEquals("nobody's asked", "", Catching().why); assertNull(read()[Recap.Kind.SO_FAR])
    }

    @Test fun `what was just said`() {
        fun said(vararg lines: String) = JustSaid.of(JSONObject().put("state", "ready").put("lines", org.json.JSONArray(lines.map { JSONObject().put("text", it).put("start_seconds", 1).put("end_seconds", 2) })), 5.0)
        assertEquals(listOf("He told me he'd be here.", "When did you last see him?"), said("He told me\nhe'd be here.", "When did you  last see him?").lines)
        assertEquals("two of them in one", listOf("Did you?", "No. And I won't."), said("- Did you?\n\u2013 No. And\nI won't.").lines)
        assertEquals("nobody said that", listOf("[sighs] I know."), said("[door creaks]", "\u266a \u266a", "(SIREN)", "[sighs] I know.").lines)
        assertEquals("the last of it", listOf("2", "3", "4", "5"), said("1", "- 2\n- 3", "- 4\n- 5").lines)
        JustSaid.of(JSONObject("""{"state":"preparing","lines":[],"language":null}"""), 5.0).let { assertTrue(it.waits); assertEquals(emptyList<String>(), it.lines) }
        assertFalse(JustSaid.of(JSONObject("""{"state":"no_subtitles","lines":[]}"""), 5.0).waits)
        // It asks for a moment later than they stopped.
        fun by(at: Double) = JustSaid.of(JSONObject("""{"state":"ready","lines":[{"text":"The boat came in at four.","start_seconds":60.2,"end_seconds":62.1},{"text":"There was nobody aboard.","start_seconds":63.4,"end_seconds":65.0}]}"""), at).lines
        assertEquals("they were in the middle of it", listOf("The boat came in at four.", "There was nobody aboard."), by(64.0))
        assertEquals("nobody has said that yet", listOf("The boat came in at four."), by(63.1))
    }

    private fun reply(more: String, here: Here = this.here) = Reply.of(JSONObject("""{"state":"ready","retry_after_seconds":null,$more}"""), "42", here)

    @Test fun `an answer, and the lines it goes by`() {
        val r = reply(""""answer":"It hasn't said who yet[1][2]. Mara thinks it was the watchman [3].","sources":[
            {"n":1,"file_id":"42","content_id":"s2e4","season":2,"episode":4,"start_seconds":522.8,"text":"Slack tide, off\nthe old jetty."},{"n":2,"file_id":"40","content_id":"s2e3","season":2,"episode":3,"start_seconds":2467,"text":"- It's the page.\n- It was in his coat."},
            {"n":3,"file_id":"9","content_id":"s1e8","season":1,"episode":8,"start_seconds":61,"text":"He had a lamp."}],"coverage":{"episodes_total":11,"episodes_read":11,"partial":false,"playing_subtitles":"ready"}""")
        assertTrue(r.found); assertEquals("It hasn't said who yet. Mara thinks it was the watchman.", r.text); assertEquals(0, r.waits); assertEquals("", r.note)
        assertEquals(listOf(Quote("This episode, 8:42", "Slack tide, off the old jetty."), Quote("Episode 3, 41:07", "It's the page. It was in his coat."), Quote("Series 1, episode 8, 1:01", "He had a lamp.")), r.from)
        val film = Here("North by the Marsh")
        fun where(more: String) = reply(""""answer":"Yes.","sources":[{"n":1,"file_id":"42",$more"start_seconds":61,"text":"He had a lamp."}]""", film).from.single().where
        assertEquals("This film, 1:01", where("")); assertEquals("Part 1, 1:01", where(""""part":1,"""))
    }

    @Test fun `no answer to be had`() {
        fun none(cover: String, here: Here = this.here) = reply(""""answer":null,"sources":[],"coverage":{$cover}""", here)
        none(""""episodes_total":11,"episodes_read":9,"partial":true,"playing_subtitles":"ready"""").let { assertFalse(it.found); assertEquals(Reply.NOWHERE, it.text); assertEquals("This goes by 9 of the 11 episodes before it.", it.note) }
        none(""""episodes_total":0,"episodes_read":0,"partial":false,"playing_subtitles":"none"""", Here("A film")).let { assertEquals("Silo can\u2019t read any subtitles for this film.", it.text); assertEquals("", it.note) }
        assertTrue("subtitles for this episode" in none(""""episodes_total":3,"episodes_read":3,"partial":false,"playing_subtitles":"failed"""").note)
        assertEquals("ask again", 3, Reply.of(JSONObject("""{"state":"preparing","retry_after_seconds":3,"answer":null,"sources":[],"coverage":{}}"""), "42", here).waits)
        for (code in listOf(-1, 403, 404, 409, 422, 429, 500, 503)) assertTrue(Ask.trouble(code).isNotEmpty())
        assertTrue("20 seconds" in Ask.trouble(429, 20)); assertEquals(Story.SILENT, Ask.trouble(-1))
        assertEquals("asking again won't turn it on", listOf(true, false, false, false, true, true, true, true), listOf(-1, 403, 404, 409, 422, 429, 500, 503).map(Ask::worth))
    }

    @Test fun `a question, however it was put`() {
        assertEquals("Who was the ship meant to meet?", Ask.tidy(" who was the ship  meant to meet"))
        assertEquals("Didn't I see him before?", Ask.tidy("didn't i see him before")); assertEquals("What's in the box?", Ask.tidy("what's in the box"))
        assertEquals("Tell me about Tom.", Ask.tidy("tell me about Tom")); assertEquals("Why?!", Ask.tidy("Why?!")); assertEquals("", Ask.tidy("  "))
        assertTrue(Ask.tidy("why " + "and why ".repeat(60)).length <= 300)
        assertFalse(Ask.enough(Ask.tidy("uh"))); assertTrue(Ask.enough("Why?"))
        assertEquals(listOf(Finding.SPACE, Finding.BACK, Finding.CLEAR, Ask.SEND), Ask.keys(false).drop(Finding.WIDE)); assertEquals(listOf(Finding.SPACE, Finding.BACK, Finding.SPEAK, Ask.SEND), Ask.keys(true).drop(Finding.WIDE))
        for (speech in listOf(true, false)) for (from in 0..5) Finder(Ask.keys(speech), 6, 1, Finding.WIDE).let { f -> repeat(from) { f.move(Dir.RIGHT) }; while (f.move(Dir.DOWN)) Unit; assertEquals("down as far as it goes, from anywhere", Ask.SEND, f.keys[f.key]) }
        assertEquals("ab ", listOf("a", "b", "c", Finding.BACK, Finding.SPACE, Finding.SPACE).fold("", Ask::typed)); assertEquals("b", listOf("a", Finding.CLEAR, "b").fold("", Ask::typed)); assertEquals(Ask.MOST, "x".repeat(200).fold("") { t, k -> Ask.typed(t, "$k") }.length)
        Ask.body("Why?", "42", "a1", 1_267.9).let { assertEquals("never past what Silo was told", 1_266, it.getInt("at_seconds")); assertEquals("42", it.getString("file_id")); assertEquals("a1", it.getString("playback_attempt_id")); assertEquals("Why?", it.getString("question")) }
        assertEquals("/watch/e4/companion/ask", Ask.path("e4"))
    }
}
