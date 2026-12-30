package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiloTvTest {
    private fun able(vararg modes: String, allowed: Boolean = true) = SiloTv.Able(JSONObject().put("state", "available").put("allowed", allowed).put("supported_modes", modes.toList()))
    /** Word for word what a Silo of this kind answers. */
    private val new = SiloTv.Able(JSONObject("""{"state":"available","allowed":true,"supported_modes":["scheduled","live"],"timeshift_window_seconds":1800,"home_rows":false,"live_stall_reports":true,"live_buffer_default_seconds":0,"live_hevc":true,"live_direct":true}"""))
    private val tv = Skills(listOf(Decoder("hevc", depths = listOf(8, 10), width = 3840, height = 2160), Decoder("h264", depths = listOf(8), width = 3840, height = 2160), Decoder("mpeg2video", width = 1920, height = 1080)),
        setOf("aac", "mp3"), mapOf("ac3" to 6), Light(hdr10 = true, hlg = true))

    @Test fun onlyWhatItSaysItCanDo() {
        assertTrue(able("scheduled", "live").live)
        assertFalse(able("scheduled").live)
        assertFalse("not for them", able("live", allowed = false).live)
        assertFalse(SiloTv.Able(JSONObject("""{"state":"unavailable","allowed":true,"supported_modes":["live"]}""")).live)
        assertFalse(able("live").run { direct || hevc })
        assertTrue(new.run { live && direct && hevc })
        assertFalse("they aren't kinds of channel", able("live", "live_hevc", "live_direct").run { direct || hevc })
    }

    @Test fun whatThisTvCanBeSent() {
        val o = SiloTv.skills(tv, new, mp2 = true, direct = true)
        assertEquals("""["hevc"]""", o.getJSONArray("video_codecs").toString())
        assertEquals("""["hdr10","hlg"]""", o.getJSONArray("dynamic_ranges").toString())
        assertEquals(3840 to 2160, o.getInt("max_width") to o.getInt("max_height"))
        val d = o.getJSONObject("direct")
        assertEquals("""["h264","hevc","mpeg2video"]""", d.getJSONArray("video_codecs").toString())
        assertEquals("what it hears, or hands on", """["aac","aac_latm","ac3","mp2"]""", d.getJSONArray("audio_codecs").toString())
        assertTrue(d.getBoolean("interlaced"))
    }

    @Test fun anOlderSiloIsntToldWhatItDoesntKnow() {
        val o = SiloTv.skills(tv, able("live"), mp2 = true, direct = true)
        assertEquals(setOf("max_width", "max_height"), o.keySet())
        assertFalse(SiloTv.skills(tv, new, mp2 = true, direct = false).has("direct"))
    }

    /** Main 10 is what Silo means by HEVC, so a decoder for only the other isn't one. */
    @Test fun halfADecoderIsntOne() {
        val o = SiloTv.skills(Skills(listOf(Decoder("hevc", depths = listOf(8), width = 1920, height = 1080), Decoder("h264", width = 1280, height = 720)), setOf("aac")), new, mp2 = false, direct = true)
        assertFalse(o.has("video_codecs"))
        assertEquals(1280, o.getInt("max_width"))
        assertEquals("""["h264"]""", o.getJSONObject("direct").getJSONArray("video_codecs").toString())
        assertEquals("""["aac","aac_latm"]""", o.getJSONObject("direct").getJSONArray("audio_codecs").toString())
        assertEquals("the screen didn't say", 0, o.getJSONObject("direct").getJSONArray("dynamic_ranges").length())
    }

    @Test fun whyItWouldntStart() {
        fun why(code: Int, said: String) = SiloTv.problem(said).let { (type, more) -> SiloTv.refused(code, type, more) }
        fun said(type: String, more: String? = null) = """{"type":"https://siloserver.org/docs/api/v2/problems/$type","status":1,"errors":[${more?.let { """{"code":"$it","detail":"x"}""" }.orEmpty()}]}"""
        assertEquals(Snag.FULL, why(409, said("tv_stream_limit_reached", "source")))
        assertEquals(Snag.FULL, why(409, said("tv_stream_limit_reached", "something new")))
        assertEquals(Snag.STOPPED, why(409, said("tv_stream_limit_reached", "conversion_off")))
        assertEquals(Snag.STOPPED, why(503, said("dependency_unavailable", "repeating_clip")))
        assertEquals(Snag.LATE, why(503, said("dependency_unavailable")))
        assertEquals(Snag.LATE, why(502, "<html>Bad gateway</html>"))
        assertEquals(Snag.GONE, why(404, said("not_found")))
        assertEquals(Snag.STOPPED, why(422, said("tv_unsupported_source")))
    }

    @Test fun whyItEnded() {
        assertEquals(Snag.DROPPED, SiloTv.snag(JSONObject("""{"state":"ended","end_reason":"upstream_lost"}""")))
        assertEquals(Snag.STOPPED, SiloTv.snag(JSONObject("""{"state":"ended","end_reason":"stopped_by_admin"}""")))
        assertEquals(Snag.FULL, SiloTv.snag(JSONObject("""{"state":"ended","end_reason":"ingest_ended","refusal":{"type":"tv_stream_limit_reached","code":"source"}}""")))
        assertNull("nothing goes on trying by itself", Keeping().after(Snag.STOPPED))
        assertNull(LiveRules { 0 }.after(Snag.STOPPED, "c"))
        assertNull("it has had half a minute at it already", Keeping().after(Snag.SPENT))
        assertNull(LiveRules { 0 }.after(Snag.SPENT, "c"))
    }

    @Test fun oneOfSilosIsKnownByItsAddress() {
        assertEquals("ch-1", SiloTv.channel("silo:ch-1"))
        assertNull(SiloTv.channel("http://tv/live/a/b/1.ts"))
    }
}
