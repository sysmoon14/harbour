package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ImmichTest {
    private fun id(n: Int) = "00000000-0000-4000-8000-%012d".format(n)
    private fun asset(n: Int, extra: String = "") = """{"id":"${id(n)}","type":"IMAGE","localDateTime":"2019-08-14T18:20:00.000Z","width":4032,"height":3024,"visibility":"timeline","isTrashed":false,"isArchived":false,"isOffline":false$extra}"""

    @Test fun `addresses as people paste them`() {
        for (typed in listOf("http://nas:2283", " http://nas:2283/ ", "http://nas:2283/api", "http://nas:2283/photos?at=1", "nas:2283")) assertEquals("http://nas:2283", Immich.base(typed))
        assertEquals("https://photos.example.org", Immich.base("https://photos.example.org/api/"))
    }

    @Test fun `only known picks are allowed`() {
        assertTrue(listOf("today", "favourites", "album:${id(1)}", "person:${id(2)}").all(Immich::allowed))
        assertFalse(listOf("", "everything", "album:", "album:../../users", "tag:${id(1)}").any(Immich::allowed))
    }

    @Test fun `each version is asked in the form it knows`() {
        fun v(major: Int, minor: Int) = Immich.newSearch(JSONObject().put("major", major).put("minor", minor))
        assertEquals(listOf(false, false, true, true), listOf(v(2, 7), v(3, 1), v(3, 2), v(4, 0)))
        val old = Immich.search("album:${id(1)}", 60, newForm = false)
        assertEquals(id(1), old.getJSONArray("albumIds").getString(0)); assertEquals("timeline", old.getString("visibility")); assertFalse(old.has("filter"))
        val new = Immich.search("album:${id(1)}", 60, newForm = true)
        assertEquals("the two forms can't be mixed", setOf("size", "withExif", "filter"), new.keySet())
        val filter = new.getJSONObject("filter")
        assertEquals(id(1), filter.getJSONObject("albumIds").getJSONArray("any").getString(0)); assertEquals("timeline", filter.getJSONObject("visibility").getString("eq"))
        assertTrue(Immich.search("favourites", 60, true).getJSONObject("filter").getJSONObject("isFavorite").getBoolean("eq"))
        assertEquals(id(2), Immich.search("person:${id(2)}", 60, true).getJSONObject("filter").getJSONObject("personIds").getJSONArray("any").getString(0))
    }

    @Test fun `photos that should not be on a TV are left out`() {
        val list = listOf(asset(1, ""","exifInfo":{"city":"Coast","country":"United Kingdom"}"""), asset(2, ""","exifInfo":{"city":null,"country":null}"""), asset(3).replace("IMAGE", "VIDEO"),
            asset(4).replace("\"isTrashed\":false", "\"isTrashed\":true"), asset(5).replace("timeline", "locked"), asset(6).replace("\"isArchived\":false", "\"isArchived\":true"),
            asset(7).replace("4032", "320").replace("3024", "240"), asset(8).replace("4032", "null").replace("3024", "null"), asset(9).replace(id(9), "../../users/me"))
        val found = Immich.photos(JSONArray(list.toString()))
        assertEquals(listOf(1, 2, 8).map { "immich:${id(it)}" }, found.map { it.url })
        assertEquals(listOf("Coast, United Kingdom", ""), found.take(2).map { it.title })
        assertEquals("survives being saved", found, Scene.list(Scene.json(found)))
        assertEquals("http://nas/api/assets/${id(1)}/thumbnail?size=preview", Immich.picture("http://nas", found[0]))
        assertTrue(found.all { it.key.endsWith(".own") })
    }

    @Test fun `memories, and a fair mix without repeats`() {
        val found = Immich.memories(JSONArray("""[{"type":"on_this_day","data":{"year":2019},"assets":[${asset(1)},${asset(2)}]},{"type":"birthday","assets":[${asset(3)}]}]"""))
        assertEquals(2, found.size)
        fun s(n: Int) = Scene("immich:$n", SceneKind.OWN, "", "")
        assertEquals(listOf(1, 10, 2, 11).map { "immich:$it" }, Immich.mix(listOf(listOf(s(1), s(2), s(3)), listOf(s(10), s(1), s(11))).let { l -> listOf(l[0], listOf(l[1][0], l[1][2])) }, 4).map { it.url })
        assertEquals("a repeat is shown once", 3, Immich.mix(listOf(listOf(s(1), s(2)), listOf(s(1), s(3))), 60).size)
    }

    @Test fun `captions`() {
        fun c(taken: String, place: String, today: String) = Immich.caption(Scene("immich:x", SceneKind.OWN, place, "", taken), LocalDate.parse(today))
        assertEquals("Coast" to "14 August 2019", c("2019-08-14", "Coast", "2026-12-22"))
        assertEquals("7 years ago today" to "Coast", c("2019-08-14", "Coast", "2026-08-14"))
        assertEquals("A year ago today" to "14 August 2025", c("2025-08-14", "", "2026-08-14"))
        assertEquals("taken today is not a memory", "14 August 2026" to "", c("2026-08-14", "", "2026-08-14"))
        assertEquals("" to "", c("", "", "2026-08-14"))
    }

    @Test fun `every shape finds its place`() {
        assertEquals(Fit(1920, 1440, 0, -108, true), Fit.of(4032, 3024, 1920, 1080))
        assertEquals(Fit(1920, 1080, 0, 0, true), Fit.of(3840, 2160, 1920, 1080))
        assertEquals("upright, whole, for a frame", Fit(690, 920, 0, 0, false, true), Fit.of(3024, 4032, 1920, 1080))
        assertEquals("sharp on a sharper screen", Fit(1380, 1840, 0, 0, false, true), Fit.of(3024, 4032, 3840, 2160))
        assertEquals("square", Fit(920, 920, 0, 0, false, true), Fit.of(2000, 2000, 1920, 1080))
        assertEquals("only just upright", Fit(920, 773, 0, 0, false, true), Fit.of(2380, 2000, 1920, 1080))
        assertEquals("panorama", Fit(1920, 480, 0, 300, false), Fit.of(8000, 2000, 1920, 1080))
    }

    @Test fun `blur spreads and dims without shifting colours`() {
        val flat = IntArray(64 * 36) { 0xFF6496C8.toInt() }
        Blur.soften(flat, 64, 36, 3, .5f)
        assertTrue(flat.all { it == 0xFF324B64.toInt() })
        val dot = IntArray(64 * 36).also { it[18 * 64 + 32] = 0xFFFFFFFF.toInt() }
        Blur.soften(dot, 64, 36, 3, 1f)
        // Glass: four times the size, its own colour in it, and smooth from end to end.
        val glass = Blur.frost(IntArray(96 * 54) { 0xFF808080.toInt() }, 96, 54, 4, 1.5f, 0xFF000000.toInt(), .5f, 0f)
        assertEquals(384 * 216, glass.size); assertTrue(glass.all { it ushr 24 == 255 && (it and 255) in 63..65 })
        val slope = Blur.frost(IntArray(96 * 54) { val v = 10 + it % 96 / 8; 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v }, 96, 54, 4, 1f, 0, 0f, 0f)
        fun column(x: Int) = (0 until 216).map { slope[it * 384 + x] and 255 }
        assertTrue("one shade gives way to the next a speck at a time", column(180).toSet().size > 1 && column(180).average() in 14.5..16.5); assertTrue(column(300).average() > column(180).average() + .8)
        fun g(x: Int, y: Int) = dot[y * 64 + x] and 0xFF
        assertEquals(g(30, 18), g(34, 18)); assertEquals(g(32, 16), g(32, 20)); assertEquals(0, g(5, 5))
    }

    @Test fun `jpeg xl is recognised`() {
        assertTrue(Immich.isJpegXl(byteArrayOf(-1, 0x0A, 0, 0)))
        assertTrue(Immich.isJpegXl(byteArrayOf(0, 0, 0, 0x0C, 0x4A, 0x58, 0x4C, 0x20)))
        assertFalse(Immich.isJpegXl(byteArrayOf(-1, 0xD8.toByte(), -1, 0xE0.toByte(), 0, 0x10, 0x4A, 0x46)))
        assertFalse(Immich.isJpegXl(byteArrayOf()))
    }

    @Test fun `a big album is gone right through, a day at a time`() {
        fun s(n: Int) = Scene("immich:$n", SceneKind.OWN, "", "")
        val album = (1..1000).map(::s); val random = java.util.Random(4)
        val rotation = Rotation(java.util.Random(2)); var here = emptyList<Scene>(); val shown = ArrayList<Scene>()
        repeat(12) { day ->
            val next = Immich.draw(listOf(album.shuffled(random)), 300, here.mapTo(HashSet()) { it.key }, rotation.seen())
            assertEquals(300, next.toSet().size)
            if (day > 0) assertEquals("only what was seen is swapped", 100, (next - here.toSet()).size)
            here = next
            repeat(100) { shown += rotation.next(here, SceneKind.OWN)!! }
        }
        assertEquals("all of it before any again", 1000, shown.take(1000).toSet().size)
        // On this day is short, and changes: all of it is always there.
        val day = (5000..5005).map(::s); assertTrue(Immich.draw(listOf(album, day), 300, here.mapTo(HashSet()) { it.key }, rotation.seen()).containsAll(day))
    }

    @Test fun `a frame keeps to its side, and goes right out of sight by its own edge`() {
        for ((w, h) in listOf(690f to 920f, 920f to 920f, 920f to 773f, 425f to 920f)) {
            val l = Frame(w, h, true); val r = Frame(w, h, false)
            assertEquals(96f, l.x); assertEquals(1824f, r.x + w)
            assertTrue("room for the clock", r.x >= 900 && l.x + w <= 1020)
            assertTrue("and for the words underneath", l.y >= 60 && l.y + h <= 980)
            assertTrue("out of sight, though tilted and with a shadow", l.x + w + l.away < -200 && r.x + r.away > 2120)
        }
    }
}
