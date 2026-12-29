package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTest {
    private val go = "0b9f1c52-7f0e-4d53-9f5c-0a7a6b1f2c3d"
    private fun command(action: String, more: String = "") = Command(JSONObject("""{"id":"c1","operation_id":"o1","operation_action":"move","action":"$action","expires_at_ms":90000,"position":61.5,"paused":false$more}"""))
    private fun snapshot(revision: Long, at: Long, more: String = "") = JSONObject("""{"self_id":"me","revision":$revision,"server_ms":$at,"devices":[],"groups":[],"commands":[],"operations":[]$more}""")

    @Test fun `something to play`() {
        val c = command("start", ""","content_id":"f1","file_id":"42","playback_attempt_id":"$go","audio_track_id":"file:42:audio:1","subtitle_track_id":"file:42:subtitle:3"""")
        val cue = c.cue!!
        assertEquals(Cue("c1", go, "f1", "42", 61.5, false, 1, 3), cue); assertEquals(61.5, cue.from, 0.0); assertEquals("there and back", cue, Cue.of(JSONObject(cue.toJson().toString())))
        assertFalse(c.over(89_999)); assertTrue(c.over(90_000))
        val plain = command("restore", ""","content_id":"f1","file_id":"42","playback_attempt_id":"$go","subtitles_off":true""").cue!!
        assertEquals(null to -1, plain.sound to plain.words); assertEquals(plain, Cue.of(JSONObject(plain.toJson().toString())))
        assertNull("nobody said", command("start", ""","content_id":"f1","file_id":"42","playback_attempt_id":"$go"""").cue!!.words)
        assertNull("another file's sound", command("start", ""","content_id":"f1","file_id":"42","playback_attempt_id":"$go","audio_track_id":"file:9:audio:1"""").cue)
        assertNull(command("start", ""","content_id":"f1","file_id":"42","playback_attempt_id":"nonsense"""").cue); assertNull("only when it's to play", command("pause", ""","content_id":"f1","file_id":"42","playback_attempt_id":"$go"""").cue)
        assertEquals("the others don't wait for it", 64.0, command("start", ""","operation_action":"add","content_id":"f1","file_id":"42","playback_attempt_id":"$go"""".replace(",\"operation_action\":\"add\"", "")).cue!!.copy(joins = true).from, 0.0)
    }

    @Test fun `what this TV says about itself`() {
        val h = Handset("  The Den  ")
        val idle = h.sync(null, 1_000, 0)
        assertEquals("The Den" to "android_tv", idle.getString("name") to idle.getString("platform")); assertFalse("nothing is on", idle.has("session_id") || idle.has("position") || idle.has("paused"))
        assertFalse("nobody knows the time there yet", h.sync(Playing("s1", "f1", 60.0, false, 1_000), 1_000, 0).has("sampled_at_ms"))
        h.heard(snapshot(4, 500_050), sent = 1_000, got = 1_100, wait = 0); assertEquals("half way there and back", 500_050L, h.server(1_050))
        h.heard(snapshot(5, 900_000), sent = 1_100, got = 3_100, wait = 0); assertEquals("a slow answer says less about it", 500_050L, h.server(1_050))
        val on = h.sync(Playing("s1", "f1", 60.0, false, 1_000, "file:42:audio:0", "file:42:subtitle:3"), 3_000, 10_000)
        assertEquals(62.0, on.getDouble("position"), 0.001); assertEquals(502_000L, on.getLong("sampled_at_ms")); assertEquals(5L to 10_000, on.getLong("revision") to on.getInt("wait_ms")); assertEquals("file:42:subtitle:3", on.getString("subtitle_track_id")); assertFalse(on.has("subtitles_off"))
        val still = h.sync(Playing("s1", "f1", 60.0, true, 1_000), 9_000, 0); assertEquals("paused", 60.0, still.getDouble("position"), 0.0); assertTrue(still.getBoolean("subtitles_off") && still.getBoolean("paused"))
        h.answer("c1", "applied", Playing("s1", "f1", 60.0, true, 1_000), 1_000).let { assertEquals(listOf("c1", "applied", "s1"), listOf("command_id", "result", "session_id").map(it::getString)); assertFalse(it.has("content_id")) }
        assertEquals(setOf("command_id", "result"), h.answer("c1", "ready").keySet())
    }

    @Test fun `an older Silo is told no more than it understands`() {
        val h = Handset("Den"); h.heard(snapshot(1, 500_000), 0, 10, 0); val on = Playing("s1", "f1", 60.0, false, 1_000)
        assertTrue(h.sync(on, 1_000, 0).let { it.has("features") && it.has("sampled_at_ms") }); assertFalse("that's something else", h.simpler(409)); assertTrue(h.simpler(422)); assertFalse("once is enough", h.simpler(422))
        assertFalse(h.sync(on, 1_000, 0).let { it.has("features") || it.has("sampled_at_ms") }); assertFalse(h.answer("c", "applied", on, 1_000).has("sampled_at_ms"))
    }

    @Test fun `an old answer is let go, and so is one with nobody in it`() {
        val h = Handset("Den"); assertEquals(7L, h.heard(snapshot(7, 1_000), 0, 10, 0)!!.revision); assertNull(h.heard(snapshot(6, 1_000), 0, 10, 0)); assertNull(h.heard(JSONObject(), 0, 10, 0)); assertEquals(7L, h.revision)
        h.forget(); assertEquals(6L, h.heard(snapshot(6, 1_000), 0, 10, 0)!!.revision)
        assertEquals("the wait isn't the way there", 990L, Handset("Den").also { it.heard(snapshot(1, 1_000), 0, 10_010, 10_000) }.server(10_000))
    }

    @Test fun `joining in with another screen`() {
        fun roster(devices: String) = Roster(JSONObject("""{"self_id":"me","revision":1,"server_ms":10000,"devices":[$devices]}"""))
        val phone = """{"id":"phone","group_id":"g","leader":true,"position":100.0,"paused":false}"""
        assertEquals(102.0 to false, roster("""$phone,{"id":"me","group_id":"g","leader":false}""").leader(12_000))
        assertEquals(100.0 to true, roster("""${phone.replace("\"paused\":false", "\"paused\":true")},{"id":"me","group_id":"g","leader":false}""").leader(12_000))
        assertNull("this goes first", roster("""{"id":"me","group_id":"g","leader":true},{"id":"phone","group_id":"g"}""").leader(12_000)); assertNull("alone", roster("""$phone,{"id":"me"}""").leader(12_000)); assertNull(roster("").leader(0))
        assertTrue(Handset.adrift(100.0, 102.0)); assertFalse(Handset.adrift(100.0, 101.0))
    }
}
