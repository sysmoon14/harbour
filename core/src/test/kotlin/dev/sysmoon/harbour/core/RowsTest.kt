package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RowsTest {
    private fun chip(json: String, room: String = "Den") = House.chip(JSONObject(json), room)

    @Test fun `lights, heating and doors read as they should`() {
        val lamp = chip("""{"entity_id":"light.den_lamp","state":"on","attributes":{"friendly_name":"Den Lamp","brightness":102}}""")
        assertEquals(listOf("Lamp", "On, 40%", "lamp"), listOf(lamp.label, lamp.value, lamp.icon)); assertTrue(lamp.lit)
        assertEquals(HouseCall("light", "turn_off"), lamp.call)
        assertEquals("Off", House.pressed(lamp).value); assertEquals("turn_on", House.pressed(lamp).call!!.service)
        val heat = chip("""{"entity_id":"climate.kitchen","state":"heat","attributes":{"friendly_name":"Kitchen","current_temperature":20.8,"temperature":21,"hvac_action":"heating"}}""")
        assertEquals("20.8\u00b0 now \u00b7 Heating" to "21\u00b0", heat.value to heat.big); assertNull(heat.call); assertTrue(heat.lit)
        val door = chip("""{"entity_id":"cover.garage","state":"closed","attributes":{"friendly_name":"Garage"}}""")
        assertTrue(door.call!!.hold); assertEquals("open_cover", door.call!!.service); assertFalse(door.lit)
    }

    @Test fun `something not responding can't be pressed, but scenes always can`() {
        val gone = chip("""{"entity_id":"light.x","state":"unavailable","attributes":{}}""")
        assertEquals("Not responding", gone.value); assertNull(gone.call)
        assertEquals("turn_on", chip("""{"entity_id":"scene.film","state":"unknown","attributes":{"friendly_name":"Film"}}""").call!!.service)
    }

    @Test fun `a room starts with lights, then heating and doors`() {
        assertEquals(listOf("light.a", "light.b", "light.c", "climate.k", "cover.g"),
            House.defaults(listOf("sensor.t", "cover.g", "light.a", "light.b", "climate.k", "light.c", "light.d")))
    }

    @Test fun `silo cards carry the exact position and the right words`() {
        val json = JSONObject("""{"sections":[{"id":"1","section_type":"continue_watching","title":"Continue Watching","items":[
            {"content_id":"movie:grinch","type":"movie","title":"The Grinch","year":2018,"position_seconds":1199.4,"duration_seconds":5149,"backdrop_url":"/img/g?sig=1"},
            {"content_id":"ep:1","type":"episode","title":"Whale Watching","series_title":"Bluey","season_number":3,"episode_number":22},
            {"content_id":"book:1","type":"audiobook","title":"No"}]}]}""")
        val cards = SiloCards.cards(SiloCards.sections(json).single(), "http://silo")
        assertEquals(2, cards.size)
        assertEquals("2018 \u00b7 1 h 6 min left", cards[0].meta)
        assertEquals(1199.4, cards[0].position, 0.0)
        assertEquals("http://silo/img/g?sig=1", cards[0].art)
        assertEquals("Bluey" to "Series 3, episode 22 \u00b7 Whale Watching", cards[1].title to cards[1].meta)
        assertEquals(cards, Card.list(Card.json(cards)))
    }

    @Test fun `how good it is, in the words people use`() {
        fun q(s: String) = Quality.of(JSONObject(s))
        assertEquals(listOf("4K", "Dolby Vision", "Atmos"), q("""{"resolution":"2160p","hdr":"DV HDR10","audio":"Atmos","audio_channels":"7.1","video_codec":"HEVC"}"""))
        assertEquals(listOf("4K", "Dolby Vision", "7.1"), q("""{"resolution":"4K","hdr":"Dolby Vision","audio":"TrueHD","audio_channels":"7.1"}"""))
        assertEquals(listOf("4K", "HDR10+", "5.1"), q("""{"resolution":"2160p","hdr":"HDR10+","audio":"EAC3","audio_channels":"5.1"}"""))
        assertEquals("nothing about what's ordinary", listOf("1080p"), q("""{"resolution":"1080p","hdr":null,"audio":"AAC","audio_channels":"Stereo"}"""))
        assertEquals(listOf("SD"), q("""{"resolution":"576p"}""")); assertEquals(emptyList<String>(), q("{}")); assertEquals(emptyList<String>(), Quality.of(null))
        assertEquals("whatever shape it is", listOf("4K", "4K", "1080p", "1080p", "720p", "SD", ""), listOf(3840 to 1600, 2880 to 2160, 1920 to 800, 1440 to 1080, 1280 to 536, 720 to 576, 0 to 0).map { Quality.size(it.first, it.second) })
        val card = SiloCards.cards(SiloCards.section(JSONObject("""{"items":[{"content_id":"m","type":"movie","title":"M","overlay_summary":{"resolution":"2160p","hdr":"HDR10","audio":"DTS","audio_channels":"5.1"}}]}""")), "http://silo").single()
        assertEquals(listOf("4K", "HDR", "5.1"), card.quality); assertEquals(card, Card.of(card.toJson())); assertEquals(emptyList<String>(), Card.of(card.copy(quality = emptyList()).toJson()).quality)
    }

    @Test fun `silo's rows keep its order and names, and leave out what can't be watched`() {
        val json = JSONObject("""{"sections":[
            {"id":"a","section_type":"recently_added","title":"New films","items":[
                {"content_id":"movie:a","type":"movie","title":"A","year":2011,"runtime":97,"content_rating":"U","genres":["Family","Comedy","Drama"],"user_state":{"played":true,"in_watchlist":true}},
                {"content_id":"series:b","type":"series","title":"B","play_content_id":"ep:b1"},{"content_id":"series:c","type":"series","title":"C"}]},
            {"id":"b","section_type":"recent_books","title":"Books","items":[{"content_id":"x","type":"ebook","title":"No"}]},
            {"id":"c","section_type":"collection_posters","title":"Collections","items":[],"collections":[{"id":"12","source":"library","title":"Christmas","poster_url":"/p.jpg?s=1","item_count":24,"library_id":"3"},{"id":"7","source":"user","title":"Mine","item_count":1}]}]}""")
        val shelves = SiloCards.sections(json).mapNotNull { SiloCards.shelf(it, "http://silo", 20) }
        assertEquals(listOf("New films", "Collections"), shelves.map { it.title })
        val (film, show, page) = shelves[0].cards
        assertEquals("2011 \u00b7 1 h 37 min \u00b7 U \u00b7 Family, Comedy", film.meta)
        assertEquals(SiloFacts("movie:a", "movie", listed = true, seen = true), film.silo)
        assertEquals("a show plays its next episode", "ep:b1" to "series:b", show.target to show.silo!!.id)
        assertEquals("one with nothing to play opens its page", "", page.target)
        val (christmas, mine) = shelves[1].cards
        assertEquals(CardKind.COLLECTION to "source=library_collection&collection_id=12&library_id=3", christmas.kind to christmas.target)
        assertEquals("24 titles" to "1 title", christmas.meta to mine.meta)
        assertEquals("source=user_collection&collection_id=7", mine.target)
        assertEquals("kept for next time", shelves, Row.list(Row.json(shelves)))
    }

    @Test fun `channels say what's on, and move on by themselves`() {
        val cards = listOf("One", "Two", "Three").mapIndexed { i, n -> LiveCards.channel(i, "${i + 1}", n, null) } + LiveCards.links
        val on = mapOf("live:1" to LiveCards.Showing("News", 1000, 2000, "Drama", 4000), "live:2" to LiveCards.Showing("Quiz", 0, 2000, "", 0))
        fun at(now: Long) = LiveCards.on(cards, on, now) { "t$it" }.map { it.meta to it.progress }
        assertEquals(listOf("News \u00b7 t1000\u2013t2000 \u00b7 1 minute left" to .5f, "Quiz \u00b7 t0\u2013t2000 \u00b7 1 minute left" to .75f, "" to -1f), at(1500).take(3))
        assertEquals(listOf("News", "Quiz", "", "", ""), LiveCards.on(cards, on, 1500) { "" }.map { it.now })
        assertEquals("kept for next time", "News", Card.list(Card.json(LiveCards.on(cards, on, 1500) { "" }))[0].now)
        assertEquals("the links are left alone", LiveCards.links.map { it.meta }, at(1500).drop(3).map { it.first })
        assertEquals(listOf("Drama \u00b7 t2000\u2013t4000 \u00b7 1 minute left" to .5f, "" to -1f), at(3000).take(2))
        assertEquals("" to -1f, at(5000)[0])
        assertEquals("what's next is known until it's on", listOf("Next at t2000: Drama", "OK tunes in"), listOf(1500L, 3000L).map { LiveCards.on(cards, on, it) { t -> "t$t" }[0].hint })
        assertTrue(LiveCards.on(cards, mapOf("live:1" to LiveCards.Showing("News", 0, 49 * 60_000 + 1, "", 0)), 1) { "" }[0].meta.endsWith("49 minutes left"))
        assertEquals("a bell leaves that alone", "Next at t2000: Drama", LiveCards.ring(LiveCards.on(cards, on, 1500) { "t$it" }, emptyList(), 1500) { "" }[0].hint)
    }

    @Test fun `a list is a row, with the rest of it in the guide`() {
        val cards = listOf("One", "Two").mapIndexed { i, n -> LiveCards.channel(i, "${i + 1}", n, null, number = 301 + i) }
        assertEquals(cards, LiveCards.shelf(LiveCards.Shelf("sky:Movies", "Movies", 2, cards), cards).cards)
        val long = LiveCards.shelf(LiveCards.Shelf("sky:Movies", "Movies", 1200, cards), cards)
        assertEquals("Movies" to 3, long.title to long.cards.size)
        assertEquals(listOf("All Movies", "1,200 channels, in the TV guide", "sky:Movies"), long.cards.last().let { listOf(it.title, it.meta, LiveCards.list(it)) })
        assertNull(LiveCards.list(LiveCards.links[1])); assertNull(LiveCards.list(cards[0]))
        assertEquals("its number is kept", 302, Card.list(Card.json(cards))[1].number)
        assertEquals(listOf("Kids", "UK | Children's", "CBeebies"), listOf("Kids", "Movies", "UK | Children's", "Skids Racing", "CBeebies", "News").filter(LiveCards::forChildren))
    }

    @Test fun `icon arcs land where the path says`() {
        val seen = ArrayList<String>()
        Strokes.trace("M14 14V5a2 2 0 0 0 -4 0v9z", object : Pen {
            override fun move(x: Float, y: Float) { seen += "M%.1f,%.1f".format(x, y) }
            override fun line(x: Float, y: Float) { seen += "L%.1f,%.1f".format(x, y) }
            override fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) { seen += "C%.1f,%.1f".format(x, y) }
            override fun close() { seen += "Z" }
        })
        assertEquals("M14.0,14.0 L14.0,5.0 C12.0,3.0 C10.0,5.0 L10.0,14.0 Z", seen.joinToString(" "))
    }
}
