package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OthersTest {
    private fun image(name: String, type: String = "backdrop", language: String = "xx", width: Int = 3840, at: String = "https://image.tmdb.org/t/p/w300/") =
        """{"type":"$type","url":"$at$name.jpg","language":"$language","width":$width,"height":${width * 9 / 16},"rating":5}"""

    @Test fun `only wide pictures without words, the full-sized ones first`() {
        val all = Others.choices(JSONArray(listOf(image("small", width = 1280), image("words", language = "en"), image("poster", type = "poster"), image("tiny", width = 780),
            image("best"), image("best"), image("plain", language = ""), image("inline", at = "data:image/jpeg;base64,"), image("other", at = "https://pictures.example/")).joinToString(",", "[", "]")))
        assertEquals(listOf("https://image.tmdb.org/t/p/original/best.jpg", "https://image.tmdb.org/t/p/original/plain.jpg", "https://pictures.example/other.jpg", "https://image.tmdb.org/t/p/original/small.jpg"), all.map { it.big })
        assertEquals("the preview stays small", "https://image.tmdb.org/t/p/w300/best.jpg", all[0].small)
        assertTrue(Others.choices(JSONArray()).isEmpty())
    }

    private val w = 240
    private val h = 135
    private fun picture(of: (Float, Float) -> Int) = Look(IntArray(w * h) { of(it % w / w.toFloat(), it / w / h.toFloat()) }, w, h)
    /** Blobs of light and dark, the same ones wherever they are looked at from. */
    private fun scene(seed: Int, x: Float, y: Float): Int {
        val r = java.util.Random(seed.toLong())
        var v = 60.0
        repeat(60) { val a = r.nextFloat(); val b = r.nextFloat(); val s = .02 + r.nextFloat() * .04; val up = r.nextInt(190) - 50; v += up * Math.exp(-((x - a) * (x - a) + (y - b) * (y - b)) / (s * s)) }
        return v.toInt().coerceIn(0, 255)
    }
    private fun grey(v: Int) = v shl 16 or (v shl 8) or v
    private val card = picture { x, y -> grey(scene(1, x, y)) }

    @Test fun `the same picture is the same however it has been changed about`() {
        for ((how, other) in listOf(
            "as it is" to picture { x, y -> grey(scene(1, x, y)) },
            "darker" to picture { x, y -> grey(scene(1, x, y) / 2 + 20) },
            "moved along" to picture { x, y -> grey(scene(1, x - .22f, y)) },
            "turned round" to picture { x, y -> grey(scene(1, 1 - x, y)) },
            "further away, and to one side" to picture { x, y -> grey(scene(1, (x - .4f) / .6f, (y - .2f) / .6f)) },
            "closer" to picture { x, y -> grey(scene(1, .15f + x / 1.4f, y / 1.4f)) },
        )) assertTrue("$how: ${Others.alike(card, other)}", Others.alike(card, other) >= Others.SAME)
    }

    @Test fun `another picture isn't, unless it shares its colours`() {
        val like = (2..9).map { n -> Others.alike(card, picture { x, y -> scene(n, x, y).let { v -> v shl 16 or (v / 3 shl 8) } }) }
        assertTrue("$like", like.all { it < Others.SAME })
        val plain = Others.alike(card, picture { _, _ -> 0x2040A0 })
        assertTrue("one flat colour has nothing to compare: $plain", plain < Others.DIFFERENT)
        val red = picture { x, y -> scene(3, x, y).let { v -> v shl 16 or (v / 3 shl 8) } }
        val same = picture { x, y -> grey(scene(3, x, y)) }
        assertTrue(Others.alike(card, same) > Others.alike(card, red))
    }
}
