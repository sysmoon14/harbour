package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FameTest {
    private val today = LocalDate.of(2026, 12, 27)
    private val base = "http://silo.test:8096"

    private fun film(id: Int, title: String, year: Int, part: String, votes: Int, order: Int, vararg kinds: Int) = JSONObject().put("media_type", "movie").put("id", id).put("title", title).put("release_date", "$year-06-01").put("character", part)
        .put("vote_count", votes).put("order", order).put("poster_path", "/p$id.jpg").put("overview", "About $title").put("genre_ids", JSONArray(kinds.toList()))
    private fun show(id: Int, title: String, year: Int, part: String, votes: Int, episodes: Int, vararg kinds: Int) = JSONObject().put("media_type", "tv").put("id", id).put("name", title).put("first_air_date", "$year-06-01").put("character", part)
        .put("vote_count", votes).put("episode_count", episodes).put("poster_path", JSONObject.NULL).put("genre_ids", JSONArray(kinds.toList()))
    private fun fame(vararg all: JSONObject, born: String = "1989-07-23", died: Any = JSONObject.NULL) = Fame.of(JSONObject().put("birthday", born).put("deathday", died).put("combined_credits", JSONObject().put("cast", JSONArray(all.toList())).put("crew", JSONArray())), today)
        .let { Fame.saved(JSONObject(it.toJson().toString())) }
    private fun Fame.names() = known.map { if (it.all.isEmpty()) it.title else "${it.title} x${it.all.size}" }

    private val potter = listOf("Philosopher's Stone" to 2001, "Chamber of Secrets" to 2002, "Prisoner of Azkaban" to 2004, "Goblet of Fire" to 2005, "Order of the Phoenix" to 2007, "Half-Blood Prince" to 2009, "Deathly Hallows: Part 1" to 2010, "Deathly Hallows: Part 2" to 2011)
        .mapIndexed { i, (t, y) -> film(671 + i, "Harry Potter and the $t", y, "Harry Potter", 28_000 - i * 900, 0) }.toTypedArray()
    private val wizard = arrayOf(*potter, film(291805, "Now You See Me 2", 2016, "Walter Mabry", 10_000, 4), film(65086, "The Woman in Black", 2012, "Arthur Kipps", 3_600, 0), film(9999, "Harry Potter 20th Anniversary", 2022, "Self", 900, 0, 99),
        show(456, "The Simpsons", 1989, "Edmund / Diggs (voice)", 10_400, 2, 16), show(59941, "The Tonight Show", 2014, "Self - Guest", 300, 9, 35, 10767), film(752623, "The Lost City", 2022, "Abigail Fairfax", 3_400, 2), film(7777, "Something Next Year", 2027, "Someone", 0, 0),
        film(8888, "Escape", 2020, "Tim (archive footage)", 5_000, 0))

    @Test fun `what comes to mind first comes first`() {
        val f = fame(*wizard)
        assertEquals("one place for a series, and nothing that's himself, not out, or only old film of him", listOf("Harry Potter x8", "The Woman in Black", "Now You See Me 2", "The Lost City", "The Simpsons"), f.names())
        val h = f.known[0]
        assertEquals("2001 to 2011", h.years); assertEquals("8 films", h.line); assertEquals("https://image.tmdb.org/t/p/w342/p671.jpg", h.poster)
        assertEquals(listOf("Philosopher's Stone", "Chamber of Secrets"), h.all.take(2).map { Fame.short(it, h.title) })
        f.known[1].let { assertEquals("Arthur Kipps", it.line); assertEquals("2012", it.years); assertEquals("About The Woman in Black", it.about); assertFalse(it.here) }
        assertEquals("Age 37", f.age(today)); assertEquals("Edmund / Diggs", f.known[4].part); assertEquals("", f.known[4].poster)
    }

    @Test fun `a show they were in for years beats a film more people saw`() {
        assertEquals(listOf("Modern Family", "Finding Dory", "The Incredible Hulk", "Black Hawk Down"), fame(film(1, "Finding Dory", 2016, "Bailey (voice)", 12_300, 3), film(2, "The Incredible Hulk", 2008, "Leonard", 11_700, 5), film(3, "Black Hawk Down", 2001, "Wilkinson", 6_800, 25), show(1421, "Modern Family", 2009, "Phil Dunphy", 2_700, 250)).names())
        // The same show can be there once for each of their parts.
        val f = fame(show(5, "Some Sketches", 1999, "Nurse", 100, 20), show(5, "Some Sketches", 1999, "Vicar", 100, 40), film(1, "Tides", 2003, "Al", 150, 0)); assertEquals(listOf("Some Sketches", "Tides"), f.names()); assertEquals("Vicar, Nurse", f.known[0].line)
    }

    @Test fun `films that belong together`() {
        fun named(vararg all: JSONObject) = fame(*all).names()
        assertEquals("by who they were, when the titles don't say", listOf("Iron Man x5", "Sherlock Holmes x2"), named(film(1, "The Avengers", 2012, "Tony Stark / Iron Man", 31_000, 0), film(2, "Iron Man", 2008, "Tony Stark / Iron Man", 26_000, 0), film(3, "Avengers: Endgame", 2019, "Tony Stark / Iron Man", 25_000, 0),
            film(4, "Captain America: Civil War", 2016, "Tony Stark / Iron Man", 22_000, 1), film(5, "Spider-Man: Homecoming", 2017, "Tony Stark / Iron Man", 21_000, 2), film(6, "Sherlock Holmes", 2009, "Sherlock Holmes", 13_000, 0), film(7, "Sherlock Holmes: A Game of Shadows", 2011, "Sherlock Holmes", 10_000, 0)))
        assertEquals(listOf("James Bond x3"), named(film(1, "Casino Royale", 2006, "James Bond", 10_000, 0), film(2, "Skyfall", 2012, "James Bond", 14_000, 0), film(3, "Spectre", 2015, "James Bond", 9_900, 0)))
        assertEquals("a first name's enough if the titles agree, and a short doesn't count", listOf("Toy Story x2", "Cast Away"), named(film(1, "Toy Story", 1995, "Woody (voice)", 18_000, 0), film(2, "Toy Story 2", 1999, "Woody (voice)", 13_000, 0), film(3, "Cast Away", 2000, "Chuck", 11_000, 0), film(4, "Toy Story Toons: Small Fry", 2011, "Woody (voice)", 400, 0)))
        assertEquals(listOf("Batman x3"), named(film(1, "Batman Begins", 2005, "Bruce Wayne / Batman", 20_000, 0), film(2, "The Dark Knight", 2008, "Bruce Wayne", 32_000, 0), film(3, "The Dark Knight Rises", 2012, "Bruce Wayne / Batman", 22_000, 0)))
        assertEquals(listOf("Twilight x2"), named(film(1, "Twilight", 2008, "Bella Swan", 12_000, 0), film(2, "The Twilight Saga: New Moon", 2009, "Bella Swan", 8_000, 0)))
        assertEquals(listOf("The Godfather x2", "Die Hard x2"), named(film(1, "The Godfather", 1972, "Michael", 20_000, 1), film(2, "The Godfather Part II", 1974, "Don Michael", 12_000, 0), film(3, "Die Hard", 1988, "John McClane", 11_000, 0), film(4, "Die Hard 2", 1990, "Officer John McClane", 5_000, 0)))
        // Who they were isn't always what it's called.
        assertEquals(listOf("Bridget Jones x2"), named(film(1, "Bridget Jones's Diary", 2001, "Daniel Cleaver", 6_000, 2), film(2, "Bridget Jones: The Edge of Reason", 2004, "Daniel Cleaver", 3_900, 2)))
        assertEquals(listOf("Coming to America x2", "48 Hrs. x2"), named(film(1, "Coming to America", 1988, "Prince Akeem", 5_000, 0), film(2, "Coming 2 America", 2021, "Prince Akeem", 2_700, 0), film(3, "48 Hrs.", 1982, "Reggie Hammond", 1_500, 1), film(4, "Another 48 Hrs.", 1990, "Reggie Hammond", 1_100, 1)))
        assertEquals(listOf("Bill & Ted x2"), named(film(1, "Bill & Ted's Excellent Adventure", 1989, "Ted", 2_500, 0), film(2, "Bill & Ted Face the Music", 2020, "Ted / Good Robot Ted", 900, 0)))
        assertEquals("only looked in on the first", listOf("Nick Fury x3"), named(film(1, "Iron Man", 2008, "Nick Fury (uncredited)", 26_000, 9), film(2, "The Avengers", 2012, "Nick Fury", 31_000, 6), film(3, "Captain Marvel", 2019, "Nick Fury", 15_000, 6)))
        assertEquals("one was in both titles, and the others end alike", listOf("Zorro x2", "Clash of the Titans x2"), named(film(1, "The Mask of Zorro", 1998, "Alejandro Murrieta / Zorro", 9_000, 0), film(2, "The Legend of Zorro", 2005, "Don Alejandro de la Vega / Zorro", 6_000, 0), film(3, "Clash of the Titans", 2010, "Zeus", 6_500, 1), film(4, "Wrath of the Titans", 2012, "Zeus", 5_600, 1)))
        assertEquals("a title goes without saying, if the films agree", listOf("Shrek x3"), named(film(1, "Shrek", 2001, "Fiona (voice)", 17_000, 2, 16), film(2, "Shrek the Third", 2007, "Princess Fiona (voice)", 9_000, 2, 16), film(3, "Shrek 2", 2004, "Princess Fiona (voice)", 12_000, 2, 16), film(4, "Shrekless", 2010, "Fiona (voice)", 200, 2, 16)).take(1))
        assertEquals("a cartoon with them in it for a minute", listOf("National Lampoon's Vacation x2", "Cartoon Stars"), named(film(1, "National Lampoon's Vacation", 1983, "Clark Griswold", 1_800, 0), film(2, "Vegas Vacation", 1997, "Clark Griswold", 900, 0), film(3, "Cartoon Stars", 2007, "Clark Griswold (voice)", 800, 9, 16)))
        assertEquals("nothing to do with each other", 6, named(film(1, "Up", 2009, "Jack", 100, 0), film(2, "Up in the Air", 2009, "Ryan", 90, 0), film(3, "Hill Street", 1981, "Police Officer", 80, 0), film(4, "The Long Night", 1990, "Police Officer", 70, 0), film(5, "Snow", 1991, "Jack", 60, 0), show(6, "Up", 2009, "Jack", 5, 1)).size)
    }

    @Test fun `who it's about, and who's in it for a minute`() {
        // The whole of a series counts for more than the best of it.
        assertEquals(listOf("Harry Potter x4", "Die Hard", "Love Actually", "A Small Thing"), fame(*potter.take(4).mapIndexed { i, o -> JSONObject(o.toString()).put("character", "Severus Snape").put("order", 5 + i) }.map { it.put("vote_count", 40_000) }.toTypedArray(),
            film(1, "Die Hard", 1988, "Hans Gruber", 11_000, 1), film(2, "Love Actually", 2003, "Harry", 7_000, 1), film(3, "A Small Thing", 2009, "Bartender", 30_000, 9)).names())
        // A guest in a cartoon, even as half a dozen people, isn't who's in it every week.
        fame(show(1, "Family Guy", 1999, "Reporter (voice)", 5_300, 1, 16), show(1, "Family Guy", 1999, "Carl (voice)", 5_300, 17, 16), show(1, "Family Guy", 1999, "Bob (voice)", 5_300, 4, 16), show(1, "Family Guy", 1999, "Al (voice)", 5_300, 2, 16), show(2, "Archer", 2009, "Sterling Archer (voice)", 1_500, 140, 16)).known
            .let { assertEquals(listOf("Archer", "Family Guy"), it.map { r -> r.title }); assertEquals("Carl, Bob, Al", it[1].part) }
    }

    @Test fun `what each of a series is called`() {
        fun short(title: String, of: String) = Fame.short(Role(title, 2000, "", ""), of)
        for ((title, of, says) in listOf(Triple("Harry Potter and the Goblet of Fire", "Harry Potter", "Goblet of Fire"), Triple("Star Wars: Episode I - The Phantom Menace", "Star Wars", "The Phantom Menace"), Triple("Spy Kids 3-D: Game Over", "Spy Kids", "Game Over"), Triple("The Princess Diaries 2: Royal Engagement", "The Princess Diaries", "Royal Engagement"),
            Triple("Mission: Impossible - Fallout", "Mission: Impossible", "Fallout"))) assertEquals(says, short(title, of))
        for ((title, of) in listOf("Shrek the Third" to "Shrek", "Shrek 2" to "Shrek", "Bridget Jones's Diary" to "Bridget Jones", "Paddington in Peru" to "Paddington", "Iron Man" to "Iron Man", "The Avengers" to "Iron Man", "Rocky III" to "Rocky", "Dune: II" to "Dune")) assertEquals("the whole of it, if less would sound odd", title, short(title, of))
    }

    @Test fun `someone who's only ever themselves`() { assertEquals(listOf("The Living Sea", "Good Evening"), fame(show(1, "The Living Sea", 2001, "Self - Narrator", 900, 8, 99), show(2, "Good Evening", 1990, "Self - Host", 80, 60, 10767)).names()) }

    private fun item(id: String, title: String, year: Int, tmdb: Int = 0, more: String = "", type: String = "movie") = """{"content_id":"$id","type":"$type","title":"$title","year":$year,"tmdb_id":"${if (tmdb > 0) "$tmdb" else ""}","poster_url":"/api/v2/art/$id.jpg?sig=1"$more}"""
    private fun library(vararg items: String) = Fame.library(JSONArray("[${items.joinToString(",")}]"), base)

    @Test fun `what's here, and then the rest of what's here`() {
        val f = fame(*wizard)
        val shown = f.with(library(item("a", "The Lost City", 2022, 752623, ""","user_state":{"played":true}"""), item("movie-tmdb-673", "Harry Potter and the Prisoner of Azkaban", 2004), item("b", "The Simpsons", 1989, 0, type = "series"), item("c", "Extras", 2005, 77, type = "series"), item("d", "Old Thing", 1999, 88, ""","user_state":{"played":true}""")), "elsewhere", "", true, today)
            .let { Fame.Shown.of(JSONObject(it.toJson().toString())) }
        assertEquals("the same order as ever", f.known.map { it.title }, shown.known.map { it.title }); assertEquals("8 films, 1 here", shown.known[0].line)
        assertEquals(listOf(true, false, false, true, true), shown.known.map { it.here }); assertEquals(listOf(false, false, false, true, false), shown.known.map { it.seen })
        assertEquals("Silo's own poster", "$base/api/v2/art/a.jpg?sig=1", shown.known[3].poster); assertEquals("silo:a", shown.known[3].card!!.id)
        assertEquals("seen first", listOf("Old Thing", "Extras"), shown.more.map { it.title }); assertTrue(shown.asks); assertEquals("1999", shown.more[0].line)
        assertEquals("$base/api/v2/art/d.jpg?sig=1", shown.more[0].poster)
    }

    @Test fun `not what's on`() {
        val f = fame(*wizard)
        assertEquals(7, f.with(emptyList(), "movie-tmdb-671", "", false, today).known[0].all.size)
        assertFalse("The Woman in Black" in f.with(library(item("w", "The Woman in Black", 2012, 65086)), "w", "", false, today).let { s -> (s.known + s.more).map { it.title } })
        assertFalse("known only by its name", "The Simpsons" in f.with(library(item("s", "The Simpsons", 1989, type = "series")), "e4", "s", false, today).let { s -> (s.known + s.more).map { it.title } })
        // One left of two is only a film.
        fame(film(1, "Tides", 2001, "Al", 90, 0), film(2, "Tides 2", 2003, "Al", 80, 0)).with(emptyList(), "movie-tmdb-1", "", false, today).known.single().let { assertEquals("Tides 2", it.title); assertTrue(it.all.isEmpty()) }
        // TMDB said nothing, so it's only what's here.
        fame().with(library(item("w", "Tides", 2012, 5)), "x", "", false, today).let { assertTrue(it.known.isEmpty()); assertEquals("Tides", it.more.single().title) }
    }

    @Test fun `twenty at most, then the library`() {
        val f = fame(*Array(40) { film(it + 1, "Film number ${'a' + it % 26}${it}x", 1980 + it, "P$it", 5_000 - it, 0) }); val s = f.with(library(item("z", "Film number z", 1980 + 30, 31)), "movie-tmdb-3", "", false, today)
        assertEquals(20, s.known.size); assertFalse(s.known.any { it.tmdb == 3 }); assertEquals("who they were is still known", "P30", s.more.single().part)
    }

    @Test fun `ages and lives`() {
        assertEquals("Age 37", Fame.age("1989-07-23", "", today)); assertEquals("Age 36", Fame.age("1989-12-28", "", today)); assertEquals("1961 to 2013", Fame.age("1961-09-18T00:00:00Z", "2013-06-19", today)); assertEquals("", Fame.age("", "", today)); assertEquals("", Fame.age("unknown", "", today))
    }

    @Test fun `either sort of key`() {
        val short = "0123456789abcdef0123456789abcdef"; val long = "eyJhbGciOiJIUzI1NiJ9." + "a_b-c".repeat(12) + ".xyz"
        assertEquals(short, Fame.key(" $short\n")); assertEquals(long, Fame.key("Bearer $long")); assertNull(Fame.key("my key")); assertNull(Fame.key(""))
        assertEquals("https://api.themoviedb.org/3/person/5?append_to_response=combined_credits&api_key=$short", Fame.address(Fame.ask(5), short)); assertTrue(Fame.headers(short).isEmpty())
        assertEquals("https://api.themoviedb.org/3/configuration", Fame.address("/configuration", long)); assertEquals("Bearer $long", Fame.headers(long)["Authorization"])
        assertEquals("https://api.themoviedb.org/3/configuration?api_key=$short", Fame.address("/configuration", short))
        assertEquals(10980, Fame.found(JSONObject("""{"person_results":[{"id":10980}]}"""))); assertEquals(0, Fame.found(JSONObject("""{"person_results":[]}""")))
    }
}
