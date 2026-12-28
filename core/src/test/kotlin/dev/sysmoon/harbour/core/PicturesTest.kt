package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class PicturesTest {
    @Test fun `titles carry their lettering, and a new signature is not a new picture`() {
        fun card(sig: String) = SiloCards.cards(SiloCards.sections(JSONObject("""{"sections":[{"id":"1","section_type":"continue_watching","title":"C","items":[
            {"content_id":"ep:1","type":"episode","title":"Whale Watching","series_title":"Bluey","logo_url":"/art/logo.webp?sig=$sig","backdrop_url":"https://cdn/b.webp?sig=$sig"}]}]}""")).single(), "http://silo:8096/base").single()
        assertEquals("http://silo:8096/art/logo.webp?sig=1", card("1").logo)
        assertEquals(card("1").picture, card("2").picture)
        assertFalse(card("1").picture == card("1").copy(logo = "").picture)
        assertEquals("", SiloCards.address("http://silo", "null"))
        assertEquals(listOf(card("1")), Card.list(Card.json(listOf(card("1")))))
    }

    @Test fun `rows saved by the first version still open`() {
        val old = JSONObject(Card("a", CardKind.TITLE, "T", "Silo").toJson().toString()).apply { remove("l") }
        assertEquals("", Card.of(old).logo)
    }

    @Test fun `channels bring their badge, but only from the web`() {
        val cards = listOf("https://x/bbc.png", "file:///etc", null).map { LiveCards.channel(0, "1", "One", it) }
        assertEquals(listOf("https://x/bbc.png", "", ""), cards.map { it.logo })
    }

    @Test fun `a logo is trimmed to its ink and judged by it`() {
        val black = 0xFF101010.toInt(); val gold = 0xFFF2C14E.toInt()
        fun art(ink: Int) = IntArray(100).also { for (y in 3..5) for (x in 2..7) it[y * 10 + x] = ink }
        val m = Marks.of(art(black), 10, 10)!!
        assertEquals(listOf(2, 3, 8, 6), listOf(m.left, m.top, m.right, m.bottom))
        assertTrue("a filled block is a badge", m.dark && m.solid)
        assertFalse(Marks.of(art(gold), 10, 10)!!.dark)
        val letters = art(black).also { it[42] = 0; it[43] = 0; it[45] = 0; it[46] = 0 }
        assertTrue("lettering has gaps", Marks.of(letters, 10, 10)!!.let { it.dark && !it.solid })
        assertNull(Marks.of(IntArray(100), 10, 10))
        assertEquals(600f to 100f, Marks.fit(1200, 200, 600f, 190f))
    }

    @Test fun `a logo goes on the card its outline can be seen against`() {
        val navy = 0xFF0A1E64.toInt(); val white = -1; val red = 0xFFE01020.toInt(); val gold = 0xFFF5C04C.toInt()
        val card = 0xFF192B40.toInt(); val paper = 0xFFE2E8EF.toInt()
        /** Upright strokes, four across with four between them, and a box to their right if there's one. */
        fun art(strokes: Int, box: Int = 0, inside: Int = 0) = IntArray(80 * 20) { i ->
            val x = i % 80; val y = i / 80
            if (x < 40) (if (x % 8 < 4) strokes else 0) else if (box == 0 || x < 44 || y < 4 || y >= 16) 0 else if (x % 8 in 2..5 && y in 7..12) inside else box
        }
        fun lost(p: IntArray) = Marks.lost(p, 80, 20, card, paper)
        assertTrue("dark lettering", lost(art(navy)))
        assertTrue("beside a red box with white in it", lost(art(navy, red, white)))
        assertTrue("which on the whole isn't dark", !Marks.of(art(navy, red, white), 80, 20)!!.dark)
        assertTrue("or a white one", lost(art(navy, white, navy)))
        assertFalse(lost(art(white))); assertFalse(lost(art(gold))); assertFalse(lost(art(red)))
        assertFalse("white lettering beside a box", lost(art(white, red, white))); assertFalse("dark only where it has its own background", lost(art(white, white, navy)))
        assertFalse("nothing to see", lost(IntArray(80 * 20)))
    }

    // Apps.

    private val apps = listOf("Netflix", "Silo", "YouTube", "Plex").map { Card("app:$it", CardKind.APP, it, "App", target = it) }
    private fun AppRow.names(found: List<Card> = apps) = shown(found) { if (it == "app:Silo") 9 else 0 }.map { it.title }

    @Test fun `most used first until you choose, then your order`() {
        assertEquals(listOf("Silo", "Netflix", "Plex", "YouTube"), AppRow().names())
        val mine = AppRow().arranged(listOf("app:YouTube", "app:Silo", "app:Netflix", "app:Plex"))
        assertEquals(listOf("YouTube", "Silo", "Netflix", "Plex"), mine.names())
        assertEquals("a new app joins the end", listOf("YouTube", "Silo", "Netflix", "Plex", "ZDF"), mine.names(apps + Card("app:ZDF", CardKind.APP, "ZDF", "App")))
    }

    @Test fun `taking an app off keeps the rest still, and bringing it back puts it last`() {
        val now = listOf("app:Silo", "app:Netflix", "app:Plex", "app:YouTube")
        val without = AppRow().with("app:Netflix", false, now)
        assertEquals(listOf("Silo", "Plex", "YouTube"), without.names())
        assertEquals("still offered, after the ones shown", listOf("Silo", "Plex", "YouTube", "Netflix"), without.all(apps) { 0 }.map { it.title })
        assertEquals(listOf("Silo", "Plex", "YouTube", "Netflix"), without.with("app:Netflix", true, now - "app:Netflix").names())
    }

    @Test fun `what's installed later isn't on a child's own row until somebody puts it there`() {
        val now = listOf("app:Silo", "app:Netflix", "app:Plex", "app:YouTube"); val more = apps + Card("app:ZDF", CardKind.APP, "ZDF", "App")
        val theirs = AppRow(closed = true).with("app:YouTube", false, now)
        assertEquals(listOf("Silo", "Netflix", "Plex"), theirs.names(more)); assertFalse(theirs.shows("app:ZDF"))
        assertEquals("but it's offered", setOf("YouTube", "ZDF"), theirs.all(more) { 0 }.drop(3).map { it.title }.toSet())
        assertEquals("taking another off doesn't let it in", listOf("Silo", "Plex"), theirs.with("app:Netflix", false, now - "app:YouTube").names(more))
        assertEquals(listOf("Silo", "Netflix", "Plex", "ZDF"), theirs.with("app:ZDF", true, now - "app:YouTube").names(more))
        assertEquals("nor does moving one", listOf("Plex", "Silo", "Netflix"), theirs.arranged(listOf("app:Plex", "app:Silo", "app:Netflix")).names(more))
    }

    @Test fun `the highlight stays inside the grid`() {
        val g = Grid(7, 5, start = 3)
        assertTrue(g.move(Dir.DOWN)); assertEquals("a short last row", 6, g.at)
        assertFalse(g.move(Dir.DOWN)); assertFalse(g.move(Dir.RIGHT))
        assertTrue(g.move(Dir.LEFT)); assertFalse(g.move(Dir.LEFT))
        assertTrue(g.move(Dir.UP)); assertEquals(0, g.at); assertFalse(g.move(Dir.UP))
        assertFalse(Grid(0, 5).move(Dir.RIGHT))
    }

    // Between TVs.

    @Test fun `only the other end with the same key can read it, once and in order`() {
        val key = "0123456789abcdef0123456789abcdef"
        val wire = ByteArrayOutputStream()
        fun end(input: ByteArray, k: String, caller: Boolean) = Sealed(ByteArrayInputStream(input), wire, k, caller)
        end(ByteArray(0), key, true).run { send("one"); send("two") }
        val sent = wire.toByteArray()
        assertFalse("nothing readable on the wire", "one" in String(sent, Charsets.ISO_8859_1))
        end(sent, key, false).run { assertEquals("one", receive()); assertEquals("two", receive()) }
        assertThrows("wrong key", IOException::class.java) { end(sent, key.reversed(), false).receive() }
        assertThrows("sent back to its sender", IOException::class.java) { end(sent, key, true).receive() }
        val first = sent.copyOf(sent.size / 2)
        assertThrows("played twice", IOException::class.java) { end(first + first, key, false).run { receive(); receive() } }
        assertThrows("changed on the way", IOException::class.java) { end(sent.also { it[20] = (it[20] + 1).toByte() }, key, false).receive() }
        assertThrows(IllegalArgumentException::class.java) { end(sent, "short", false) }
    }
}
