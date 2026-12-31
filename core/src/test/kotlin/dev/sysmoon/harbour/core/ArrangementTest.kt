package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ArrangementTest {
    private fun rows(vararg ids: String) = ids.map { Row(it, it, emptyList()) }
    private fun Arrangement.of(vararg ids: String, led: (String) -> Boolean = { false }) = on(rows(*ids), led).map { it.id }

    @Test fun `as they've been put, and a new one where it would have been`() {
        val a = Arrangement(listOf("c", "a", "b"), setOf("b"))
        assertEquals(listOf("c", "a"), a.of("a", "b", "c"))
        assertEquals(listOf("c", "a", "new"), a.of("a", "new", "b", "c"))
        assertEquals("one that's first by itself is first", listOf("top", "c", "a"), a.of("top", "a", "b", "c"))
        assertEquals("one that has gone for now keeps its place", listOf("c"), a.of("c"))
    }

    @Test fun `nothing changed is the very same rows, and there's always something left`() {
        val all = rows("a", "b")
        assertSame(all, Arrangement().on(all)); assertSame(all, Arrangement(listOf("a", "b")).on(all)); assertSame(all, Arrangement(out = setOf("a", "b")).on(all))
    }

    @Test fun `Silo's keep the order that Silo has them in`() {
        val a = Arrangement(listOf("silo:2", "sport", "silo:1"))
        assertEquals(listOf("silo:1", "sport", "silo:2"), a.of("silo:1", "silo:2", "sport", led = { it.startsWith("silo:") }))
    }

    @Test fun `it's the same when it's read back, and rubbish is nothing`() {
        val a = Arrangement(listOf("c", "a"), setOf("b"))
        assertEquals(a, Arrangement.read(a.json())); assertEquals(Arrangement(), Arrangement.read(null)); assertEquals(Arrangement(), Arrangement.read("{"))
    }

    @Test fun `moving one and leaving one out`() {
        val all = listOf(Placed("a", "A", stays = true), Placed("b", "B"), Placed("c", "C"))
        assertEquals(listOf("a", "c", "b"), all.moved("c", -1).map { it.id }); assertSame(all, all.moved("a", -1)); assertSame(all, all.moved("c", 1))
        assertEquals("one that has to be there stays", all, all.turned("a"))
        assertEquals(Arrangement(listOf("a", "b", "c"), setOf("b")), all.turned("b").arrangement())
        val one = listOf(Placed("a", "A"), Placed("b", "B", on = false))
        assertEquals("the last one stays", one, one.turned("a")); assertEquals(2, one.turned("b").count { it.on })
    }

    private val are = SiloLayout.read(JSONObject("""{"items":[{"id":"cw","section_type":"continue_watching","title":"Continue","hidden":false},{"id":"new","section_type":"recently_added","title":"New","hidden":false},{"id":"mine","section_type":"custom_filter","title":"Mine","hidden":false,"is_custom":true}]}"""))
    private val saved = JSONObject("""{"items":[{"id":"o1","section_id":"new","position":null,"hidden":false,"removed":false,"section_type":"","title":"Just in","featured":null,"item_limit":30,"is_user_added":false,"user_section_type":"","user_title":"","created_at":null,"updated_at":"x"},
        {"id":"mine","section_id":"","position":2,"hidden":false,"removed":false,"section_type":"","title":"","featured":null,"item_limit":null,"is_user_added":true,"user_section_type":"custom_filter","user_config":{"genre":"War"},"user_title":"Mine"}]}""")
    private fun JSONObject.said() = getJSONArray("overrides").let { a -> List(a.length()) { a.getJSONObject(it) } }

    @Test fun `leaving one of Silo's out says no more than that`() {
        val o = SiloLayout.changes(are, are.map { if (it.id == "cw") it.copy(hidden = true) else it }, saved) { "made" }
        assertEquals(listOf("cw", "new", "mine"), List(3) { o.getJSONArray("listed_ids").getString(it) })
        val (cw, new, mine) = o.said()
        assertEquals("""{"hidden":true,"id":"made","section_id":"cw"}""", cw.toSortedJson())
        assertEquals("what they'd changed before is still so", """{"hidden":false,"id":"o1","is_user_added":false,"item_limit":30,"removed":false,"section_id":"new","title":"Just in"}""", new.toSortedJson())
        assertEquals("War", mine.getJSONObject("user_config").getString("genre")); assertEquals(false, mine.has("section_id")); assertEquals(2, mine.getInt("position"))
        assertEquals("nothing to say of one that's as it was", 1, SiloLayout.changes(are.take(1), are.take(1).map { it.copy(hidden = true) }, JSONObject()) { "x" }.said().size)
    }

    @Test fun `moving one says where they all are`() {
        val o = SiloLayout.changes(are, listOf(are[2], are[0], are[1]), saved) { "made" }
        assertEquals(listOf("mine" to 0, "made" to 1, "o1" to 2), o.said().map { it.getString("id") to it.getInt("position") })
    }
    private fun JSONObject.toSortedJson() = keys().asSequence().sorted().joinToString(",", "{", "}") { k -> "\"$k\":" + get(k).let { if (it is String) "\"$it\"" else "$it" } }
}
