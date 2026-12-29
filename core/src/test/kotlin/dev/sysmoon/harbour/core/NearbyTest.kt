package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NearbyTest {
    @Test fun `things are said one after another`() {
        val two = Nearby.pack(Nearby.say("ping")) + Nearby.pack(Nearby.say("handoff_offer", JSONObject().put("requestId", "é1")))
        val from = two.inputStream()
        assertEquals("ping", Nearby.read(from)!!.getString("type"))
        Nearby.read(from)!!.let { assertEquals(2, it.getInt("v")); assertEquals("é1", it.getJSONObject("handoffOffer").getString("requestId")); assertEquals("é1", Nearby.of(it).getString("requestId")) }
        assertNull("that's all", Nearby.read(from))
        assertThrows(IOException::class.java) { Nearby.read(two.copyOf(9).inputStream()) }
        assertThrows("nobody has that much to say", IOException::class.java) { Nearby.read(byteArrayOf(127, 0, 0, 0).inputStream()) }
    }

    @Test fun `the same server, however it's written`() {
        val here = "https://silo.example:443/"
        assertEquals("aHR0cHM6Ly9zaWxvLmV4YW1wbGU", Nearby.id("https://silo.example/"))
        assertTrue(Nearby.same(Nearby.id("https://Silo.example"), "", here, ""))
        assertFalse(Nearby.same(Nearby.id("http://silo.example"), "", here, ""))
        assertFalse(Nearby.same("", "", here, "")); assertFalse(Nearby.same("nonsense!", "", here, ""))
        assertTrue("it says so itself", Nearby.same(Nearby.id("http://192.168.1.5:8080"), "abc", here, "abc"))
        assertFalse(Nearby.same(Nearby.id("http://192.168.1.5:8080"), "", here, ""))
    }

    @Test fun `a profile that every old account has isn't taken for ours`() {
        assertTrue(Nearby.ours("default", "7", "7")); assertFalse(Nearby.ours("default", "8", "7")); assertFalse(Nearby.ours("default", "", "7"))
        assertTrue(Nearby.ours("3f2a", "", "7")); assertFalse(Nearby.ours("3f2a", "8", "7"))
    }

    @Test fun `subtitles are counted another way`() {
        val v = JSONObject("""{"subtitle_tracks":[{"external":false},{"external":true},{"external":false},{"external":true}]}""")
        assertEquals(listOf(2, 0, 3, 1, null), (0..4).map { Nearby.words(v, it) }); assertNull(Nearby.words(JSONObject(), 0))
    }
}
