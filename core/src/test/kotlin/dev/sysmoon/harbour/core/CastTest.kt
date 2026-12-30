package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastTest {
    private val base = "http://silo.test:8096"

    @Test fun `everyone once, as they're billed`() {
        val all = Cast.of(JSONObject("""{"cast":[
            {"person_id":"7","name":"Ada Vale","character":"The Keeper","photo_url":"/api/v2/art/ada?sig=1"},
            {"person_id":"8","name":"Bo Marsh","character":null,"photo_url":null},
            {"person_id":"7","name":"Ada Vale","character":"Her Twin"},
            {"person_id":"7","name":"Ada Vale","character":"The Keeper"},
            {"person_id":"","name":"Nobody"},{"person_id":"9","name":""}]}"""), base)
        assertEquals(listOf(Actor("7", "Ada Vale", "The Keeper, Her Twin", "$base/api/v2/art/ada?sig=1"), Actor("8", "Bo Marsh", "", "")), all)
        assertEquals("there and back to the player", all, Cast.list(Cast.json(all)))
        assertEquals(emptyList<Actor>(), Cast.of(JSONObject("{}"), base))
        assertEquals(Cast.MOST, Cast.of(JSONObject().put("cast", JSONArray(List(90) { JSONObject().put("person_id", "$it").put("name", "N$it") })), base).size)
    }

    @Test fun `who's never on the screen, as it's a cartoon`() {
        fun looked(type: String, kinds: String, vararg parts: String) = Cast.of(JSONObject().put("type", type).put("genres", JSONArray(kinds.split(","))).put("cast", JSONArray(parts.mapIndexed { i, p -> JSONObject().put("person_id", "$i").put("name", "N$i").put("character", p).put("photo_url", "/p") })), base).let { Cast.list(Cast.json(it)) }.count(Faces::seen)
        assertEquals("nobody says so of a series", 0, looked("series", "Family,Animation", "Dad (voice)", "Mum", "Nana", "Lucky"))
        assertEquals("one that was forgotten", 0, looked("movie", "Animation,Family", "Cat (voice)", "Mouse (voice)", "Geese"))
        assertEquals("people and a cartoon together", 3, looked("movie", "Comedy,Animation", "The Lawyer", "The Judge", "Bird (voice)", "The Clerk"))
        assertEquals(2, looked("series", "Comedy", "The Lawyer", "The Judge")); assertEquals(2, looked("movie", "", "The Lawyer", "The Judge"))
    }

    @Test fun `people a search found, each opening onto what they're in`() {
        val all = Cast.found(JSONObject("""{"items":[
            {"id":"7","name":" Ada Vale ","photo_url":"/api/v2/art/ada?sig=1"},{"id":"a&b","name":"Bo Marsh","photo_url":null},
            {"id":"7","name":"Ada Vale"},{"id":"","name":"Nobody"},{"id":"9","name":" "}]}"""), base)
        assertEquals(listOf("Ada Vale" to "$base/api/v2/art/ada?sig=1", "Bo Marsh" to ""), all.map { it.title to it.art }); assertEquals("said on a plain card too", "Bo Marsh", all[1].big)
        assertEquals(emptyList<Card>(), Cast.found(JSONObject("{}"), base))
        val source = Source.inside(all[1])
        assertEquals("newest first, as they're in no order of their own", Order.NEWEST, source.first.order); assertFalse(Order.OWN in source.orders); assertTrue(source.sifts)
        assertTrue(JSONObject("""{"source":"person","person_id":"a&b","type":"video","sort":"release_date","order":"desc","limit":48}""").similar(source.ask(source.first, 0, 48, total = true)))
        assertEquals("nothing Silo could shuffle", "", source.mix)
    }

    @Test fun `what they've seen comes first, and what's on now not at all`() {
        fun card(id: String, seen: Boolean = false, at: Double = 0.0) = Card("silo:$id", CardKind.TITLE, id, "Silo", target = id, position = at, silo = SiloFacts(id, "movie", seen = seen))
        val all = listOf(card("new"), card("this"), card("show"), card("seen", seen = true), card("old"), card("some", at = 60.0), card("new"))
        assertEquals(listOf("seen", "some", "new", "show", "old"), Cast.others(all, "this", "").map { it.title })
        assertEquals("an episode's own show", listOf("seen", "some", "new", "this", "old"), Cast.others(all, "e4", "show").map { it.title })
    }
}
