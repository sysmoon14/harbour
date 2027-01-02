package dev.sysmoon.harbour.core

import dev.sysmoon.harbour.core.Aisle.Part
import dev.sysmoon.harbour.core.Aisle.Spot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LibraryTest {
    /** A Silo with [films] in it that does what it's asked. Nothing comes back until it's told to [answer], unless it's [quick]. */
    private class Pretend(private val films: List<JSONObject>, var quick: Boolean = true) : Stock {
        val asks = arrayListOf<JSONObject>()
        val waiting = ArrayDeque<() -> Unit>()
        var down = false
        var shelves: List<Row> = emptyList()
        fun answer() { while (waiting.isNotEmpty()) waiting.removeFirst()() }
        private fun later(what: () -> Unit) { if (quick) what() else waiting += what }

        private fun JSONArray.each() = List(length()) { getJSONObject(it) }
        private fun so(f: JSONObject, r: JSONObject): Boolean = when (r.getString("field") + " " + r.getString("op")) {
            "genre contains" -> r.getString("value") in f.getJSONArray("genres").toList()
            "year between" -> f.getInt("year") in r.getJSONArray("value").let { it.getInt(0)..it.getInt(1) }
            "content_rating is" -> f.getString("content_rating") == r.getString("value")
            "watched is" -> f.getJSONObject("user_state").getBoolean("played") == r.getBoolean("value")
            "resolution is" -> f.getJSONObject("overlay_summary").getString("resolution") == r.getString("value")
            else -> error("Silo doesn't know $r")
        }
        private fun some(o: JSONObject): List<JSONObject> {
            val some = films.filter { f -> o.optJSONArray("groups")?.each().orEmpty().all { g -> g.getJSONArray("rules").each().let { rs -> if (g.getString("match") == "all") rs.all { so(f, it) } else rs.any { so(f, it) } } } }
            val sorted = when (o.optString("sort")) {
                "" -> some
                "title" -> some.sortedBy { it.getString("title") }
                "runtime" -> some.sortedBy { it.getInt("runtime") }
                "added_at", "release_date", "rating_imdb" -> some.sortedBy { it.getInt("year") }
                else -> error("Silo refuses to sort by ${o.getString("sort")}")
            }
            return if (o.optString("order") == "desc") sorted.reversed() else sorted
        }
        override fun titles(ask: JSONObject, got: (Titles?) -> Unit) {
            asks += ask
            check(ask.getInt("limit") in 1..100)
            later {
                val all = some(ask)
                got(if (down) null else SiloLibrary.titles(JSONObject().put("items", JSONArray(all.drop(ask.optInt("seek")).take(ask.getInt("limit")))).also { if (!ask.optBoolean("skip_total")) it.put("total", all.size) }, "http://silo"))
            }
        }
        override fun letters(ask: JSONObject, got: (List<Letter>?) -> Unit) = later {
            val all = some(JSONObject(ask.toString()).put("sort", "title")).map { it.getString("title").take(1) }
            got(if (down) null else SiloLibrary.letters(JSONObject().put("letters", JSONArray(all.distinct().map { JSONObject().put("letter", it).put("count", 1).put("position", all.indexOf(it)) }))))
        }
        override fun choices(query: Map<String, String>, got: (Choices?) -> Unit) = later { got(if (down) null else Choices(listOf("Comedy", "Crime", "Drama", "Family", "Horror", "Musical", "War"), listOf("U", "PG", "15"), 1972)) }
        override fun collections(got: (List<Row>?) -> Unit) = later { got(shelves.takeIf { !down }) }
        var own: List<Row> = emptyList()
        override fun lists(got: (List<Row>?) -> Unit) = later { got(own.takeIf { !down }) }
        override var mixes = emptySet<String>()
    }

    private val genres = listOf("Comedy", "Crime", "Drama", "Family", "Horror", "Musical", "War")
    private fun films(n: Int) = List(n) { i ->
        JSONObject().put("content_id", "movie:$i").put("type", "movie").put("title", "${'A' + i * 7 % 26}. Film $i").put("year", 1972 + i * 11 % 54).put("runtime", 80 + i * 13 % 90).put("content_rating", listOf("U", "PG", "15")[i % 3])
            .put("genres", JSONArray(listOf(genres[i % 7], genres[(i / 7 + i + 1) % 7]).distinct())).put("poster_url", "/p/$i.jpg?s=1").put("user_state", JSONObject().put("played", i % 4 == 0)).put("overlay_summary", JSONObject().put("resolution", if (i % 5 == 0) "2160p" else "1080p"))
    }
    private fun aisle(stock: Stock, source: Source = Source.of(Wing.FILMS)) = Aisle(source, stock, { 2026 }, { 7L }) {}.also { it.start() }
    private fun Aisle.press(vararg keys: Dir) = keys.forEach { move(it) }
    private fun Aisle.at(part: Part, at: Int) = assertEquals(Spot(part, at), spot)
    private fun Aisle.all() = (0 until racks.count).map { look(it..it); card(it)!!.silo!!.id }
    private fun Aisle.chip(by: Sieve) { back(); while (back()) Unit; while (spot.part != Part.CHIP) move(Dir.UP); while (spot.at != by.ordinal) if (!move(if (spot.at < by.ordinal) Dir.RIGHT else Dir.LEFT)) error("no $by") }

    @Test fun `filters say what Silo understands`() {
        val sift = Sift(Order.NEWEST, mapOf(Sieve.GENRE to listOf("Crime", "Drama"), Sieve.YEAR to listOf("1990s", "2010s"), Sieve.AGE to listOf("PG")), every = true, unseen = true, uhd = true)
        val ask = Source.of(Wing.FILMS).ask(sift, 96, 48, total = false)
        assertEquals(setOf("source", "type", "match", "groups", "sort", "order", "limit", "seek", "skip_total"), ask.keySet())
        assertEquals(listOf("query", "movie", "all", "release_date", "desc", 48, 96), listOf("source", "type", "match", "sort", "order", "limit", "seek").map(ask::get))
        assertTrue(JSONArray("""[
            {"match":"all","rules":[{"field":"genre","op":"contains","value":"Crime"},{"field":"genre","op":"contains","value":"Drama"}]},
            {"match":"any","rules":[{"field":"year","op":"between","value":[1990,1999]},{"field":"year","op":"between","value":[2010,2019]}]},
            {"match":"any","rules":[{"field":"content_rating","op":"is","value":"PG"}]},
            {"match":"any","rules":[{"field":"watched","op":"is","value":false}]},
            {"match":"any","rules":[{"field":"resolution","op":"is","value":"2160p"}]}]""").similar(ask.getJSONArray("groups")))
        assertEquals(setOf("source", "type", "sort", "order", "limit"), Source.of(Wing.SHOWS).ask(Sift(Order.ADDED), 0, 48, total = true).keySet())
        assertEquals("letters are always in order, and take no source", setOf("type", "match", "groups", "order"), Source.of(Wing.FILMS).letters(sift).keySet())
    }

    @Test fun `a collection is asked for as its card says, in its own order`() {
        val card = Card("silo:collection:12", CardKind.COLLECTION, "Christmas", "Silo", "1,024 titles", target = "source=library_collection&collection_id=a%26b&library_id=3")
        val source = Source.inside(card)
        assertTrue(source.sifts); assertFalse(source.lettered); assertEquals(Order.OWN, source.orders.first())
        assertTrue(JSONObject("""{"source":"library_collection","collection_id":"a&b","library_id":"3","type":"video","limit":48}""").similar(source.ask(Sift(Order.OWN), 0, 48, total = true)))
        assertFalse("five can be seen at once", Source.inside(card.copy(meta = "5 titles")).sifts); assertTrue(Source.inside(card.copy(meta = "Collection")).sifts)
        assertTrue(JSONObject("""{"source":"section","scope":"home","section_id":"9","limit":48,"seek":48,"skip_total":true}""").similar(Source.row("9", "New films").ask(Sift(Order.OWN), 48, 48, total = false)))
    }

    @Test fun `buttons say what's chosen`() {
        val none = Sift(Order.ADDED)
        assertEquals(listOf("Genre", "Year", "Just added"), listOf(Sieve.GENRE, Sieve.YEAR, Sieve.SORT).map(none::words)); assertFalse(none.on)
        val two = none.toggle(Sieve.GENRE, "Comedy").toggle(Sieve.GENRE, "Crime")
        assertEquals("Comedy, Crime", two.words(Sieve.GENRE)); assertEquals("Comedy and Crime", two.copy(every = true).words(Sieve.GENRE))
        assertEquals("Comedy and 2 more", two.toggle(Sieve.GENRE, "War").words(Sieve.GENRE))
        val off = two.toggle(Sieve.GENRE, "Comedy").toggle(Sieve.GENRE, "Crime")
        assertFalse(off.on); assertEquals("Genre", off.words(Sieve.GENRE)); assertEquals(0, off.groups().length())
        assertEquals("the order stays", Sift(Order.TITLE), two.copy(order = Order.TITLE, unseen = true).off())
    }

    @Test fun `ages go up, and decades come down`() {
        assertEquals(listOf("U", "PG", "12", "12A", "15", "R", "18", "M/PG", "Not Rated"), Choices.aged(listOf("18", "Not Rated", "12A", "PG", "R", "15", "", "U", "M/PG", "12", "U")))
        assertEquals(listOf("2020s", "2010s", "2000s", "1990s", "1980s"), Choices(emptyList(), emptyList(), 1987).decades(2026))
        assertEquals(emptyList<String>(), Choices(emptyList(), emptyList(), 0).decades(2026))
    }

    @Test fun `every title is dealt once, without many trips`() {
        for (total in listOf(0, 1, 7, 48, 49, 100, 101, 397, 2000)) for (seed in listOf(null, 1L, 2L)) {
            val deal = Deal(total, seed)
            val places = (0 until (total + deal.page - 1) / deal.page).flatMap { n ->
                val runs = deal.runs(n)
                assertTrue("$total: ${runs.size} trips", runs.size <= if (seed == null || total <= 100) 1 else 8)
                val here = runs.flatten().map(deal::place)
                assertTrue("only what's on the page", here.all { it / deal.page == n })
                here
            }
            assertEquals((0 until total).toList(), places.sorted())
            if (total > 40 && seed != null) assertNotEquals((0 until total).toList(), (0 until total).map(deal::place))
        }
        assertNotEquals("another time, another order", (0 until 300).map(Deal(300, 1)::place), (0 until 300).map(Deal(300, 2)::place))
    }

    @Test fun `rows of cards, in groups`() {
        val r = Racks(5, listOf(7, 2, 5))
        assertEquals(listOf(14, 4), listOf(r.count, r.rows))
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 3, 3), listOf(0, 4, 5, 6, 7, 8, 9, 13).map(r::row)); assertEquals(listOf(0, 1, 0, 4), listOf(5, 8, 9, 13).map(r::column))
        assertEquals("the last on a short row", listOf(3, 6, 8, 12), (0..3).map { r.at(it, 3) }); assertEquals(listOf(0, 2, 3), (0..2).map(r::top))
    }

    @Test fun `they come as they're looked at, and only once`() {
        val silo = Pretend(films(200))
        val a = aisle(silo)
        assertEquals("200 films", a.count); assertEquals(200 to 1, a.total to silo.asks.size); assertNull(a.card(48))
        a.look(0..31); assertEquals("those came with the first", 1, silo.asks.size)
        a.look(40..71); a.look(40..71); assertEquals(2, silo.asks.size)
        assertTrue(a.card(48)!!.tall.startsWith("http://silo/p/")); assertEquals(200, a.all().distinct().size); assertEquals(5, silo.asks.size)
        silo.down = true
        val b = aisle(silo); assertTrue(b.failed)
    }

    @Test fun `a page that didn't come is asked for again`() {
        var now = 0L; var told = 0
        val silo = Pretend(films(200)); val a = Aisle(Source.of(Wing.FILMS), silo, { 2026 }, { 7L }, { now }) { told++ }.also { it.start() }
        assertNull(a.wait); silo.down = true; val asked = silo.asks.size
        a.look(60..70); assertNull(a.card(60)); assertEquals("200 films \u00b7 Silo isn\u2019t answering", a.count)
        // Whoever draws it looks again each time it changes, which used to be as fast as Silo could say no.
        repeat(50) { a.look(60..70) }; assertEquals(asked + 1, silo.asks.size); assertEquals(Aisle.AGAIN_MS, a.wait)
        now += Aisle.AGAIN_MS; a.look(60..70); assertEquals(asked + 2, silo.asks.size); assertEquals("and longer each time", Aisle.AGAIN_MS * 2, a.wait)
        repeat(8) { now += a.wait!!; a.look(60..70) }; assertEquals("up to a minute", Aisle.MOST_MS, a.wait)
        silo.down = false; a.look(60..70); assertNull(a.card(60))
        now += a.wait!!; a.look(60..70); assertTrue(a.card(60) != null); assertNull(a.wait); assertEquals("200 films", a.count)
    }

    @Test fun `what fails at once doesn't go round in circles`() {
        val silo = Pretend(films(200)); lateinit var a: Aisle
        // The page on the screen asks for what's missing as soon as it's told of anything.
        a = Aisle(Source.of(Wing.FILMS), silo, { 2026 }, { 7L }, { 0L }) { if (silo.down) a.look(60..70) }; a.start()
        silo.down = true; val asked = silo.asks.size
        a.look(60..70); assertEquals(asked + 1, silo.asks.size)
    }

    @Test fun `choosing genres narrows it as they're chosen`() {
        val silo = Pretend(films(62)); val a = aisle(silo)
        a.at(Part.CARD, 0); a.press(Dir.UP); a.at(Part.CHIP, 0)
        a.act(); assertEquals(Sieve.GENRE, a.panel); a.at(Part.OPTION, 0)
        a.act(); val comedies = a.total
        assertTrue(comedies in 1..61); assertEquals("$comedies of 62 films", a.count); a.at(Part.OPTION, 0)
        a.press(Dir.RIGHT, Dir.RIGHT); a.act(); assertTrue("either", a.total > comedies); assertEquals("Comedy, Drama", a.sift.words(Sieve.GENRE))
        a.press(Dir.DOWN); a.at(Part.OPTION, 6); a.press(Dir.DOWN); assertEquals(Part.JOIN, a.spot.part)
        a.press(Dir.RIGHT); a.act(); assertTrue(a.sift.every); assertTrue("both", a.total < comedies)
        assertTrue(a.back()); assertNull(a.panel); a.at(Part.CHIP, 0); assertEquals("Comedy and Drama", a.sift.words(Sieve.GENRE))
        a.act(); a.at(Part.OPTION, 0); a.act(); assertEquals("Drama", a.sift.words(Sieve.GENRE)); a.back()
        assertEquals(listOf(Sieve.CLEAR, Sieve.SORT), a.chips.takeLast(2))
        a.chip(Sieve.CLEAR); a.act(); a.at(Part.CHIP, 0); assertEquals("62 films", a.count); assertFalse(Sieve.CLEAR in a.chips)
    }

    @Test fun `it opens on what's chosen already, and choosing what comes first is all there is to that`() {
        val a = aisle(Pretend(films(62)))
        a.chip(Sieve.SORT); a.act(); a.at(Part.OPTION, 0); a.press(Dir.DOWN); a.at(Part.OPTION, 5)
        assertEquals("Random order", a.options!![5]); a.press(Dir.UP, Dir.RIGHT); a.act()
        assertNull(a.panel); a.at(Part.CHIP, Sieve.SORT.ordinal); assertEquals(Order.TITLE, a.sift.order)
        a.act(); a.at(Part.OPTION, 1); a.act(); assertEquals("the same again changes nothing", Order.TITLE, a.sift.order)
        a.act(); a.act(); a.chip(Sieve.GENRE); a.act(); a.press(Dir.UP); a.at(Part.CHIP, 0); a.act(); assertNull("its own button shuts it", a.panel)
    }

    @Test fun `shuffled is everything, once`() {
        for (n in listOf(62, 230)) {
            val silo = Pretend(films(n)); val a = aisle(silo); val before = a.all()
            a.chip(Sieve.SORT); a.act(); a.press(Dir.DOWN); a.act()
            assertEquals(Order.MIXED, a.sift.order); assertEquals(n, a.total)
            assertEquals(before.sorted(), a.all().sorted()); assertNotEquals(before, a.all()); assertTrue(silo.asks.none { it.optString("sort") == "random" })
        }
    }

    @Test fun `letters down the side when it's A to Z`() {
        val a = aisle(Pretend(films(62)))
        assertTrue(a.strip.isEmpty())
        a.chip(Sieve.SORT); a.act(); a.press(Dir.RIGHT); a.act(); assertEquals(26, a.strip.size)
        a.press(Dir.DOWN); assertEquals(Part.CARD, a.spot.part); val row = a.racks.row(a.spot.at)
        while (a.spot.part == Part.CARD) a.press(Dir.RIGHT)
        assertEquals("from the end of a row, to the letter it had got to", a.letter(a.racks.at(row, 7)), a.spot.at)
        a.press(Dir.DOWN); val to = a.strip[a.spot.at]; a.act(); a.at(Part.CARD, to.at); assertTrue(a.picked == null || a.picked!!.title.startsWith(to.name))
        while (a.spot.part == Part.CARD) a.press(Dir.RIGHT); while (a.spot.at > 0) a.press(Dir.UP); a.press(Dir.UP); a.at(Part.CHIP, Sieve.SORT.ordinal)
        a.chip(Sieve.GENRE); a.act(); assertTrue("not under an open list", a.strip.isEmpty())
    }

    @Test fun `nothing is left, and there's a way back from it`() {
        val a = aisle(Pretend(films(12)))
        a.chip(Sieve.GENRE); a.act(); a.act(); a.press(Dir.RIGHT); a.act(); a.press(Dir.RIGHT); a.act(); a.press(Dir.DOWN, Dir.DOWN, Dir.RIGHT, Dir.RIGHT); a.act()
        assertEquals(0, a.total); assertTrue(a.wipes); assertEquals("0 of 12 films", a.count)
        a.press(Dir.DOWN); a.at(Part.WIPE, 0); a.press(Dir.UP); assertEquals(Part.JOIN, a.spot.part); a.press(Dir.DOWN); a.act()
        assertEquals("12 films", a.count); a.at(Part.CHIP, 0); assertNull(a.panel)
    }

    @Test fun `when Silo doesn't answer, it can be asked again`() {
        val silo = Pretend(films(62)); silo.down = true
        val a = aisle(silo); assertTrue(a.failed && a.wipes); a.at(Part.WIPE, 0); assertEquals("", a.count)
        a.press(Dir.UP); a.act(); assertTrue(a.lost); assertEquals(Sieve.GENRE, a.panel); a.back(); a.press(Dir.DOWN)
        silo.down = false; a.act(); a.at(Part.CARD, 0); assertEquals("62 films", a.count); a.press(Dir.UP); a.act(); a.at(Part.OPTION, 0)
    }

    @Test fun `what's there stays until the rest has come, and only the last thing asked for counts`() {
        val silo = Pretend(films(62), quick = false); val a = aisle(silo)
        assertEquals("", a.count); a.at(Part.CARD, 0); a.press(Dir.DOWN, Dir.UP); a.act()
        assertEquals("the list opens when it's known", Sieve.GENRE, a.panel); assertNull(a.options); a.at(Part.CHIP, 0)
        silo.answer(); a.at(Part.OPTION, 0); val lot = a.lot
        a.act(); a.press(Dir.RIGHT); a.act(); assertEquals(62 to lot, a.racks.count to a.lot); assertTrue(a.card(3) != null)
        silo.answer(); assertEquals("one change, not two", lot + 1, a.lot); assertEquals("Comedy, Crime", a.sift.words(Sieve.GENRE)); assertTrue(a.total < 62)
    }

    @Test fun `something watched or listed shows it, wherever it is`() {
        val a = aisle(Pretend(films(62))); val it = a.card(5)!!
        a.swap(it.copy(tall = "", silo = it.silo!!.copy(seen = true, listed = true))); assertTrue(a.card(5)!!.silo!!.listed); assertEquals("and keeps its poster", it.tall, a.card(5)!!.tall)
        a.mark { all -> all.map { c -> c.copy(progress = .5f) } }; assertEquals(.5f, a.card(47)!!.progress)
    }

    @Test fun `along the headings, into a collection and out again`() {
        val silo = Pretend(films(62)); val box = Card("silo:collection:1", CardKind.COLLECTION, "Heists", "Silo", "62 titles", target = "source=user_collection&collection_id=1")
        silo.shelves = listOf(Row("a", "Yours", List(7) { box.copy(id = "silo:collection:$it") }), Row("b", "Seasonal", listOf(box.copy(id = "silo:collection:9", meta = "4 titles"))))
        val l = Library(silo) {}
        l.open(Wing.FILMS); l.move(Dir.UP); l.act(); l.act(); l.back(); assertEquals("Comedy", l.aisle!!.sift.words(Sieve.GENRE))
        l.move(Dir.UP); assertEquals(Spot(Part.HEAD, 0), l.aisle!!.spot); assertFalse(l.move(Dir.LEFT))
        assertTrue(l.move(Dir.RIGHT)); assertEquals(Wing.SHOWS, l.aisle!!.source.wing); assertFalse(Order.SHORT.label in l.aisle!!.source.orders.map { it.label })
        l.move(Dir.RIGHT); assertEquals("8 collections", l.aisle!!.count); assertEquals(listOf("Yours", "Seasonal"), l.aisle!!.names); assertTrue(l.move(Dir.RIGHT)); assertEquals(Wing.LISTS, l.aisle!!.source.wing); assertFalse(l.move(Dir.RIGHT)); l.move(Dir.LEFT)
        l.move(Dir.DOWN); assertEquals("whichever is in line", Spot(Part.CARD, 2), l.aisle!!.spot); l.move(Dir.DOWN); assertEquals("the last on a short row", 6, l.aisle!!.spot.at)
        assertNull("it opens here", l.act()); assertEquals("Heists", l.aisle!!.source.title); assertEquals("62 titles \u00b7 16 seen".substringBefore(" \u00b7"), l.aisle!!.count.substringBefore(" \u00b7"))
        l.aisle!!.look(0..61); assertEquals("62 titles \u00b7 16 seen", l.aisle!!.count)
        assertEquals("silo:movie:0", l.act()!!.id); assertTrue(l.back()); assertEquals("back on its card", Spot(Part.CARD, 6), l.aisle!!.spot)
        l.move(Dir.DOWN); l.act(); assertTrue(l.aisle!!.chips.isEmpty()); l.back(); assertTrue(l.back()); assertFalse(l.back())
        l.move(Dir.UP); l.move(Dir.LEFT); l.move(Dir.LEFT); assertEquals("still as it was", "Comedy", l.aisle!!.sift.words(Sieve.GENRE)); assertFalse(l.back())
        l.close(); assertNull(l.aisle); l.open(Wing.FILMS); assertFalse(l.aisle!!.sift.on)
        l.open(Source.inside(box)); assertFalse("straight from the home screen, and straight back", l.back())
    }

    private fun cards(n: Int, from: Int = 0) = SiloLibrary.titles(JSONObject().put("items", JSONArray(films(from + n).drop(from))), "http://silo").cards.filterNotNull()

    @Test fun `their own lists, and all of one`() {
        val silo = Pretend(films(62)); silo.own = listOf(Lists.row(Lists.WATCHLIST, cards(5), 23), Lists.row(Lists.FAVOURITES, cards(3), 3))
        assertEquals("the way to the rest is the last", listOf(5, 3), silo.own.map { it.cards.size }); assertEquals("23 titles" to "See all", silo.own[0].cards.last().let { it.meta to it.title })
        val l = Library(silo) {}; l.open(Wing.LISTS); assertEquals(Lists.WATCHLIST, l.aisle!!.among); assertEquals(listOf("Watchlist", "Favourites"), l.aisle!!.names); assertEquals("", l.aisle!!.count); assertTrue(l.aisle!!.chips.isEmpty())
        assertEquals("silo:movie:0", l.act()!!.id); repeat(4) { l.move(Dir.RIGHT) }; assertNull("all of it opens here", l.act())
        val a = l.aisle!!; assertEquals("Watchlist", a.source.title); assertEquals(Lists.WATCHLIST, a.among); assertNull(aisle(Pretend(films(2))).among); assertEquals("watchlist", silo.asks.last { it.optInt("seek") == 0 }.getString("source")); assertEquals(Order.OWN, a.sift.order); assertFalse(Order.ADDED in a.source.orders); assertTrue(Sieve.GENRE in a.chips)
        // One comes off it from its page.
        a.press(Dir.RIGHT, Dir.RIGHT); val asks = silo.asks.size; l.listed(); assertEquals(asks + 1, silo.asks.size); a.at(Part.CARD, 2)
        assertTrue(l.back()); assertEquals("where they were", Spot(Part.CARD, 4), l.aisle!!.spot)
        silo.own = silo.own.drop(1); l.listed(); assertEquals(listOf("Favourites"), l.aisle!!.names); l.aisle!!.at(Part.CARD, 2); assertEquals(Lists.FAVOURITES, l.aisle!!.among)
        assertEquals("only what can be done with it", listOf(Sieve.SORT), Source.list(Lists.RATED).sieves); assertEquals("ratings", Source.list(Lists.RATED).fields["source"]); assertEquals("4\u00bd stars \u00b7 1972", Ratings.say(cards(1)[0].copy(meta = "1972"), 9).meta)
        val page = JSONObject("""{"items":[{"item_id":"a","rating":9},{"item_id":"b","rating":2}],"page":{"has_more":true,"next_cursor":"n"}}"""); assertEquals(listOf("a" to 9, "b" to 2), Ratings.read(page)); assertEquals("n", Ratings.next(page)); assertEquals("", Ratings.next(JSONObject("""{"items":[],"page":{"has_more":false,"next_cursor":null}}""")))
    }

    @Test fun `shuffling all there is`() {
        val silo = Pretend(films(62)); val a = aisle(silo); assertFalse("this Silo can't", Sieve.SHUFFLE in a.chips); silo.mixes = setOf("library", "user_collection")
        assertEquals("just before the order", listOf(Sieve.SHUFFLE, Sieve.SORT), a.chips.takeLast(2))
        a.chip(Sieve.SHUFFLE); assertEquals("library:FILMS", a.act()!!.let { assertEquals(Library.MIX, it.id); it.target })
        a.chip(Sieve.UHD); a.act(); assertFalse("that would leave nothing out", Sieve.SHUFFLE in a.chips); a.act(); assertTrue(Sieve.SHUFFLE in a.chips)
        val box = Card("silo:collection:1", CardKind.COLLECTION, "Heists", "Silo", "4 titles", target = "source=user_collection&collection_id=c%2F1")
        aisle(silo, Source.inside(box)).let { b -> assertEquals("it's the only button", listOf(Sieve.SHUFFLE), b.chips); b.press(Dir.UP); b.at(Part.CHIP, Sieve.SHUFFLE.ordinal); assertEquals("user_collection:c/1", b.act()!!.target); b.press(Dir.DOWN); assertEquals(Part.CARD, b.spot.part) }
        assertTrue("not one Silo made", aisle(silo, Source.inside(box.copy(target = "source=library_collection&collection_id=1"))).chips.isEmpty()); assertTrue(aisle(silo, Source.row("n", "New")).chips.isEmpty())
        assertEquals(JSONObject("""{"scope":{"kind":"library","id":"4"}}""").toString(), Mix("library", "4").ask().toString()); assertFalse(Mix("library", "4").show)
    }

    @Test fun `no press ever loses the highlight`() {
        for (seed in 0 until 40) {
            val by = Random(seed)
            val silo = Pretend(films(listOf(0, 3, 12, 62, 230)[seed % 5]), quick = seed % 3 != 0)
            silo.shelves = listOf(Row("a", "Yours", List(seed % 9) { Card("silo:collection:$it", CardKind.COLLECTION, "C$it", "Silo", "${3 + it * 9} titles", target = "source=user_collection&collection_id=$it") })).filter { it.cards.isNotEmpty() }
            silo.own = listOf(Lists.row(Lists.WATCHLIST, cards(5), 9), Lists.row(Lists.RATED, cards(2), 2)).drop(seed % 3)
            if (seed % 2 == 0) silo.mixes = setOf("library", "user_collection")
            val l = Library(silo) {}
            l.open(Wing.FILMS)
            repeat(1500) { n ->
                val a = l.aisle!!
                when (by.nextInt(12)) { in 0..8 -> l.move(Dir.entries[by.nextInt(4)]); 9, 10 -> l.act(); else -> if (by.nextInt(4) == 0) l.back() }
                if (by.nextInt(5) == 0) silo.answer()
                if (by.nextInt(50) == 0) silo.down = !silo.down
                val b = l.aisle!!; b.look(b.spot.at..b.spot.at + 20)
                val (part, at) = b.spot
                val there = when (part) {
                    Part.HEAD -> b.source.wing?.ordinal == at
                    Part.CHIP -> Sieve.entries[at] in b.chips
                    Part.OPTION -> at in b.options.orEmpty().indices
                    Part.JOIN -> b.joins && at in 0..1
                    Part.CARD -> if (b.empty) b.source.wing == null && !b.wipes else at == 0 || at < b.racks.count
                    Part.LETTER -> at in b.strip.indices
                    Part.WIPE -> b.wipes
                }
                assertTrue("seed $seed, press $n: ${b.spot} of ${b.source.title}, ${b.total}, from ${a.source.title}", there)
            }
        }
    }

    @Test fun `the ways in from the home screen`() {
        fun film(i: Int) = Card("silo:$i", CardKind.TITLE, "F$i", "Silo")
        fun box(i: Int) = Card("silo:collection:$i", CardKind.COLLECTION, "C$i", "Silo")
        val rows = listOf(Row("new", "New films", List(3, ::film)), Row("drama", "Dramas", List(3, ::film)))
        assertEquals("62 films, 1 show and 12 collections", Library.about(62, 1, 12)); assertEquals("1,204 films", Library.about(1204, 0, 0)); assertEquals("", Library.about(0, 0, 0))
        val plain = Library.onto(rows, "", emptyList())
        assertEquals(listOf(Library.DOOR, "silo:0"), plain[0].cards.take(2).map { it.id }); assertEquals("Films, TV shows and collections", plain[0].cards[0].meta); assertEquals(rows[1], plain[1])
        val with = Library.onto(rows, "62 films", List(30, ::box))
        assertEquals(listOf("New films", "Collections", "Dramas"), with.map { it.title }); assertEquals(25 to Library.SHELVES, with[1].cards.size to with[1].cards.last().id); assertEquals("30 collections", with[1].cards.last().meta)
        val own = Library.onto(rows + Row("own", "Seasonal", List(2, ::box)), "", List(30, ::box))
        assertEquals("Silo's own row is the one", listOf("New films", "Dramas", "Seasonal"), own.map { it.title }); assertEquals(Library.SHELVES, own[2].cards.last().id)
        assertEquals(emptyList<Row>(), Library.onto(emptyList(), "", List(3, ::box)))
        val nav = HomeNav(1, 1); nav.setRows(0, plain); assertEquals("there to be stepped back to", Focus(Zone.RAIL, 1), nav.focus)
        nav.move(Dir.DOWN); assertEquals(0, nav.focus.index)
    }

    @Test fun `collections come from everywhere, once each`() {
        val own = JSONObject("""{"items":[{"id":"u1","name":"Rainy days","item_count":4,"poster_url":"/u1.jpg"}]}""")
        val films = JSONObject("""{"library_id":"1","collections":[{"id":"c1","title":"Oscar Winners","backdrop_url":"/c1.jpg","poster_url":"/p1.jpg","item_count":12},{"id":"c2","title":"Heists","item_count":3}],
            "groups":[{"id":"g0","name":"Mine","kind":"user_collections","collections":[{"id":"u1","title":"Rainy days","item_count":4},{"id":"u2","title":"Sam's","item_count":1}]},{"id":"g1","name":"Awards","kind":"admin","collections":[{"id":"c1","title":"Oscar Winners","poster_url":"/p1.jpg","item_count":12}]}],
            "ungrouped":{"collections":[{"id":"c2","title":"Heists","item_count":3}]}}""")
        val shows = JSONObject("""{"library_id":"2","collections":[{"id":"c2","title":"Heists","item_count":3},{"id":"c3","title":"Box sets","item_count":9}],"groups":[]}""")
        val rows = SiloLibrary.collections(own, listOf("Films" to films, "TV" to shows), "http://silo")
        assertEquals(listOf("Yours" to listOf("Rainy days", "Sam's"), "Awards" to listOf("Oscar Winners"), "Films" to listOf("Heists"), "TV" to listOf("Box sets")), rows.map { r -> r.title to r.cards.map { it.title } })
        val (oscar, heists) = rows[1].cards[0] to rows[2].cards[0]
        assertEquals("http://silo/c1.jpg" to "source=library_collection&collection_id=c1&library_id=1", oscar.art to oscar.target); assertEquals("3 titles", heists.meta)
        assertEquals("source=user_collection&collection_id=u2", rows[0].cards[1].target)
        assertEquals("no name when there's only one lot", listOf(""), SiloLibrary.collections(JSONObject(), listOf("TV" to shows), "http://silo").map { it.title })
        assertEquals(listOf("1" to "Films", "3" to "Both"), SiloLibrary.libraries(JSONObject("""{"items":[{"id":"1","name":"Films","type":"movies"},{"id":"2","name":"Books","type":"ebooks"},{"id":"3","name":"Both","type":"mixed"}]}""")))
    }

    @Test fun `silo's answers`() {
        val t = SiloLibrary.titles(JSONObject("""{"items":[{"content_id":"a","type":"movie","title":"A","poster_url":"/a.jpg?s=1","backdrop_url":"/b.jpg"},{"content_id":"b","type":"ebook","title":"B"},{"content_id":"c","type":"series","title":"C"}],"total":3}"""), "http://silo")
        assertEquals(listOf("A", null, "C"), t.cards.map { it?.title }); assertEquals("http://silo/a.jpg?s=1" to "http://silo/b.jpg", t.cards[0]!!.tall to t.cards[0]!!.art); assertEquals(3, t.total)
        assertEquals("kept, as some skins draw it at home", "http://silo/a.jpg?s=1", Card.of(t.cards[0]!!.toJson()).tall)
        assertEquals(listOf(Letter("#", 0), Letter("H", 1)), SiloLibrary.letters(JSONObject("""{"total":5,"letters":[{"letter":"#","count":2,"position":0},{"letter":"H","count":3,"position":1}],"runs":[]}""")))
        val c = SiloLibrary.choices(JSONObject("""{"genres":["War","Action"],"content_ratings":["15","U"]}"""), JSONObject("""{"items":[{"year":1931}]}"""))
        assertEquals(listOf("Action", "War") to listOf("U", "15"), c.genres to c.ages); assertEquals(1931, c.oldest)
        assertTrue(JSONObject("""{"source":"query","type":"movie","match":"all","groups":[{"match":"all","rules":[{"field":"year","op":"gte","value":1870}]}],"sort":"year","order":"asc","limit":1,"skip_total":true}""").similar(SiloLibrary.oldest(mapOf("source" to "query", "type" to "movie"))))
    }
}
