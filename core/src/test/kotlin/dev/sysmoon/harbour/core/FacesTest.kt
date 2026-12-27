package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FacesTest {
    /** Somebody, and as much of somebody else as [blur]. */
    private fun like(n: Int, blur: Float = 0f, other: Int = 500) = FloatArray(Faces.SIZE).also { it[n] = 3f; it[other] += 3f * blur }
    private fun face(wide: Int, v: FloatArray) = JSONObject().put("boundingBox", JSONObject().put("x1", 10.0).put("y1", 5.0).put("x2", 10.0 + wide).put("y2", 90.0)).put("embedding", v.joinToString(",", "[", "]")).put("score", .8)
    private fun answer(vararg f: JSONObject) = JSONObject().put("facial-recognition", JSONArray(f.toList())).put("imageHeight", 540).put("imageWidth", 960)
    private val known = Faces.of(answer(face(1, like(1)), face(1, like(2)), face(1, like(3)))).map { it.like }.let { mapOf("ada" to it[0], "bo" to it[1], "cleo" to it[2]) }

    @Test fun `whoever is nearest first, and nobody who isn't in it`() {
        val now = Faces.of(answer(face(40, like(2)), face(200, like(3, blur = 2f)), face(90, like(77)), face(60, like(1, blur = 8f))))
        assertEquals("the largest first", listOf(200f, 90f, 60f, 40f), now.map { it.wide })
        assertEquals("not a stranger, nor someone who's only a little like her", listOf("cleo", "bo"), Faces.who(now, known))
        val before = Faces.of(answer(face(300, like(1)), face(50, like(3))))
        assertEquals("those from a moment ago come after, and nobody twice", listOf("cleo", "bo", "ada"), Faces.scene(listOf(now, before), known))
        assertEquals(emptyList<String>(), Faces.scene(listOf(now), emptyMap())); assertEquals(emptyList<String>(), Faces.scene(emptyList(), known))
        assertEquals("nobody at all in it", emptyList<Faces.Face>(), Faces.of(answer())); assertEquals(emptyList<Faces.Face>(), Faces.of(JSONObject("{}")))
        assertEquals("another kind of matcher's numbers mean nothing here", emptyList<Faces.Face>(), Faces.of(answer(face(9, FloatArray(4) { 1f }))))
    }

    @Test fun `asked the way Immich asks`() {
        val picture = ByteArray(300) { it.toByte() }
        val all = Faces.ask(picture); val s = String(all, Charsets.ISO_8859_1)
        val edge = Faces.TYPE.substringAfter("boundary="); val parts = s.split("--$edge")
        assertEquals(4, parts.size); assertEquals("--\r\n", parts[3])
        assertEquals("""{"facial-recognition":{"detection":{"modelName":"buffalo_l","options":{"minScore":0.5}},"recognition":{"modelName":"buffalo_l"}}}""".let { JSONObject(it).toString() }, JSONObject(parts[1].substringAfter("\r\n\r\n").trim()).toString())
        assertTrue("name=\"entries\"" in parts[1] && "name=\"image\"; filename=" in parts[2])
        assertEquals("the picture, byte for byte", picture.toList(), parts[2].substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1).toList())
    }

    @Test fun `an address however it's typed`() {
        for (t in listOf("192.168.1.10", "192.168.1.10:3003", " http://192.168.1.10:3003/ ", "http://192.168.1.10:3003/ping", "http://192.168.1.10/predict")) assertEquals("http://192.168.1.10:3003", Faces.address(t))
        assertEquals("http://box:3100", Faces.address("box:3100")); assertEquals("https://faces.home", Faces.address("https://faces.home/")); assertEquals("", Faces.address("  "))
    }

    @Test fun `only those who might be seen`() {
        assertTrue(Faces.seen(Actor("1", "Ada", "The Keeper", "p"))); assertTrue(Faces.seen(Actor("1", "Ada", "", "p"))); assertFalse("nothing to go by", Faces.seen(Actor("1", "Ada", "The Keeper", "")))
        assertFalse(Faces.seen(Actor("1", "Ada", "The Bear (voice)", "p"))); assertFalse(Faces.seen(Actor("1", "Ada", "Owl (voice), Hen (voice) (uncredited)", "p"))); assertTrue("and as herself", Faces.seen(Actor("1", "Ada", "Owl (voice), The Keeper", "p")))
    }
}
