package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartsTest {
    private fun chapters(n: Int, each: Double, name: (Int) -> String = { "" }) = List(n) { Part(name(it), it * each, 0.0, "p$it") }

    @Test fun `a disc's own chapters, when they are any good`() {
        val named = Parts.of(chapters(12, 500.0) { "Part $it of the tale" }, 6000.0, 5700.0, true)
        assertEquals(12, named.size)
        assertEquals("p3", named[3].picture)
        assertEquals("each runs up to the next", 2000.0, named[3].end, 0.0)
        assertEquals("and the last to the end", 6000.0, named.last().end, 0.0)
        assertEquals(16, Parts.of(chapters(16, 337.0), 5400.0, 0.0, true).size)
    }

    @Test fun `none, or none worth having, and it's cut into even lengths`() {
        // An hour and forty, with nothing but where the credits start.
        for (few in listOf(emptyList(), chapters(2, 5600.0), chapters(4, 40.0), chapters(7, 850.0))) {
            val l = Parts.of(few, 6000.0, 5700.0, true)
            assertEquals(19, l.size)
            assertEquals(listOf(0.0, 300.0, 600.0), l.take(3).map { it.start })
            assertTrue("pictures come from the previews", l.all { it.picture.isEmpty() && it.name.isEmpty() })
            assertTrue("none of them is the credits", l.last().start < 5700)
            assertEquals(6000.0, l.last().end, 0.0)
        }
        assertEquals("a short episode is cut finer", 7, Parts.of(emptyList(), 420.0, 0.0, true).size)
        assertEquals(11, Parts.of(emptyList(), 1320.0, 0.0, true).size)
        assertEquals("without pictures there's nothing to tell them apart", 0, Parts.of(emptyList(), 6000.0, 0.0, false).size)
        assertEquals("so what little the file has is better", 3, Parts.of(chapters(3, 1900.0), 6000.0, 0.0, false).size)
        assertEquals(0, Parts.of(emptyList(), 0.0, 0.0, true).size)
    }

    @Test fun `one a minute is too many`() {
        val l = Parts.of(chapters(88, 67.5), 5940.0, 0.0, true)
        assertTrue("${l.size}", l.size in 25..40)
        assertTrue(l.zipWithNext().all { (a, b) -> b.start - a.start >= 150 && a.end == b.start })
        assertEquals("but not if they have names", 88, Parts.of(chapters(88, 67.5) { "The one about $it" }, 5940.0, 0.0, true).size)
    }

    @Test fun `names a computer gave them aren't names`() {
        for (s in listOf("Chapter 03", "Chapter 3", "Scene 4", "00:11:00.660", "", "12", "3.", "chapter_7", "Part 2")) assertEquals(s, "", Parts.name(s))
        assertEquals("A Special Elf", Parts.name("en:A Special Elf"))
        assertEquals("Hen Wen's Vision", Parts.name("3. Hen Wen's Vision"))
        assertEquals("57 Years", Parts.name("57 Years"))
        assertEquals("\"What's This?\"", Parts.name("\"What's This?\""))
        assertEquals("Party Crashers", Parts.name(" Party Crashers "))
    }

    @Test fun `where they are now`() {
        val l = Parts.of(emptyList(), 6000.0, 0.0, true)
        assertEquals(0, Parts.at(l, 0.0))
        assertEquals(0, Parts.at(l, 298.0))
        assertEquals("a skip lands a moment early", 1, Parts.at(l, 299.5))
        assertEquals(19, Parts.at(l, 9000.0))
        assertEquals(0, Parts.at(emptyList(), 50.0))
    }

    @Test fun `little pictures are cut from the right sheet`() {
        val o = JSONObject("""{"file_id":"42","interval_ms":10000,"thumbnail_width":300,"thumbnail_height":126,"tile_columns":10,"tile_rows":10,"thumbnail_count":130,"sheets":[{"index":1,"url":"/api/v2/b.jpg?s=1"},{"index":0,"url":"/api/v2/a.jpg?s=1"}]}""")
        val p = Previews.of(o, "http://silo/api/v2")!!
        assertEquals("http://silo/api/v2/a.jpg?s=1", p.sheets[0])
        assertEquals(Previews.Spot(0, 0, 0, 0), p.at(9.9))
        assertEquals(Previews.Spot(23, 0, 900, 252), p.at(234.0))
        assertEquals(Previews.Spot(100, 1, 0, 0), p.at(1000.0))
        assertEquals("nothing after the last", 129, p.at(5000.0)!!.n)
        assertEquals(0, p.at(-3.0)!!.n)
        assertNull(Previews.of(JSONObject("""{"interval_ms":0,"sheets":[]}"""), "x"))
    }

    @Test fun `a film knows its own, and only the ones for the file being played`() {
        fun version(id: String, name: String) = """{"file_id":"$id","trickplay_available":true,"chapters":[{"index":0,"title":"$name","start_seconds":0,"end_seconds":60,"thumbnail_url":"/api/v2/images/$id.webp?x=1"}],"intro":{"start_seconds":30,"end_seconds":90},"credits":{"start_seconds":5000,"end_seconds":5400},"audio_tracks":[]}"""
        val o = JSONObject("""{"content_id":"m","type":"movie","title":"T","playback_variants":[{"default_file_id":"2"}],"versions":[${version("1", "Other cut")},${version("2", "Opening")}]}""")
        val slim = Film.slim(o)
        assertTrue(!slim.getJSONArray("versions").getJSONObject(0).has("chapters"))
        val f = Film.of(slim, "http://silo/api/v2")!!
        assertEquals(listOf(Part("Opening", 0.0, 60.0, "http://silo/api/v2/images/2.webp?x=1")), f.chapters)
        assertEquals(listOf(Mark(Mark.Kind.INTRO, 30.0, 90.0), Mark(Mark.Kind.CREDITS, 5000.0, 5400.0)), f.marks)
        assertTrue(f.previews)
    }
}
