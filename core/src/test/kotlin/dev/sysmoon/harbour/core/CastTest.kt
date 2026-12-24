package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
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

    @Test fun `what they've seen comes first, and what's on now not at all`() {
        fun card(id: String, seen: Boolean = false, at: Double = 0.0) = Card("silo:$id", CardKind.TITLE, id, "Silo", target = id, position = at, silo = SiloFacts(id, "movie", seen = seen))
        val all = listOf(card("new"), card("this"), card("show"), card("seen", seen = true), card("old"), card("some", at = 60.0), card("new"))
        assertEquals(listOf("seen", "some", "new", "show", "old"), Cast.others(all, "this", "").map { it.title })
        assertEquals("an episode's own show", listOf("seen", "some", "new", "this", "old"), Cast.others(all, "e4", "show").map { it.title })
    }
}
