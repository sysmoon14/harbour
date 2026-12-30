package dev.sysmoon.harbour

import android.graphics.SurfaceTexture
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.common.Player
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.sysmoon.harbour.bg.LivePlayer
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** The real player, with a provider that's only pretending. So are the decoders, which show nothing: how it looks and sounds is for a real TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34])
class LivePlayerTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val asked = CopyOnWriteArrayList<Asked>()
    private var server: StandIn? = null
    private var player: dev.sysmoon.harbour.bg.Clip? = null

    /** It has to have finished before the clock starts again for the next test: a player still closing would then wait for hours, and hold up the next one. */
    @After fun stop() {
        val done = java.util.concurrent.CountDownLatch(1)
        player?.release { done.countDown() } ?: done.countDown()
        repeat(PATIENCE) { if (done.count > 0) { looper.idleFor(Duration.ofMillis(50)); done.await(20, java.util.concurrent.TimeUnit.MILLISECONDS) } }
        server?.close()
        ShadowMediaCodecList.reset()
        ShadowMediaCodec.clearCodecs()
        MediaCodecUtil.clearDecoderInfoCache()
        Hub.prefs.edit().clear().commit()
        nobody()
    }

    private val ends = CopyOnWriteArrayList<Snag>()

    private fun player(began: () -> Unit, stream: String? = null, answer: (Asked) -> Answer): LivePlayer {
        if (server == null) Later.start(looper)
        server?.close()
        val s = StandIn { asked += it; answer(it) }.also { server = it }
        val surface = Surface(SurfaceTexture(0))
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, _ -> if (m.name == "getSurface") surface else null } as SurfaceHolder
        return LivePlayer(RuntimeEnvironment.getApplication(), holder, Stream("1", stream ?: "${s.url}/live/1.ts", "Harbour/0.1 (Android TV)"), {}, began, { ends += it }).also { player = it }
    }

    /** What came of playing something [answer]ed like that. */
    private fun play(answer: Answer): Snag {
        val p = player({ throw AssertionError("a picture?") }) { answer }
        p.open()
        repeat(PATIENCE) {
            looper.idleFor(Duration.ofMillis(50))
            if (ends.isNotEmpty()) { assertFalse(p.showing); return ends[0] }
            Thread.sleep(20)
        }
        val busy = Thread.getAllStackTraces().filterKeys { "aerial" in it.name || "ExoPlayer" in it.name || "Loader" in it.name }.map { (t, at) -> "${t.name} ${t.state}\n" + at.take(14).joinToString("\n") { "    $it" } }
        throw AssertionError("It never said. Asked ${asked.size} times\n" + busy.joinToString("\n"))
    }

    /** Six seconds of a channel, with a picture and a sound. */
    private val channel by lazy { java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/channel.ts.gz")!!).use { it.readBytes() } }

    /** A TV with decoders. What comes out of them is only the right length. */
    private fun decoders() {
        fun add(name: String, mime: String, profile: Int, level: Int, format: MediaFormat, out: (ByteBuffer, ByteBuffer) -> Unit) {
            val able = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format)
                .setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel().also { it.profile = profile; it.level = level }))
                .also { if (mime.startsWith("video")) it.setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)) }.build()
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(name).setCapabilities(able).build())
            ShadowMediaCodec.addDecoder(name, ShadowMediaCodec.CodecConfig(50_000, 50_000) { from, to -> out(from, to) })
        }
        add("pretend.avc", "video/avc", MediaCodecInfo.CodecProfileLevel.AVCProfileHigh, MediaCodecInfo.CodecProfileLevel.AVCLevel42, MediaFormat.createVideoFormat("video/avc", 1920, 1080)) { from, to -> to.put(from) }
        add("pretend.aac", "audio/mp4a-latm", MediaCodecInfo.CodecProfileLevel.AACObjectLC, 0, MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 2)) { from, to -> from.position(from.limit()); to.put(ByteArray(1_024 * 2 * 2)) }
        MediaCodecUtil.clearDecoderInfoCache()
    }

    /** Sends [channel] and then breaks the line, once there has been a picture. After that it goes on sending it for as long as anybody's there. */
    private fun breaking(loud: Boolean): LivePlayer {
        decoders()
        val seen = java.util.concurrent.CountDownLatch(1)
        val p = player({ seen.countDown() }) {
            if (asked.size == 1) Answer(200, breaks = true, stream = { out -> out.write(channel); out.flush(); seen.await(); Thread.sleep(200) })
            else Answer(200, stream = { out -> out.write(channel); out.flush(); Thread.sleep(60_000) })
        }
        p.loud(loud)
        p.open()
        return p
    }

    /** Lets it play until [done], and says how far it had got. In steps shorter than a picture is up for, or it would be forever catching up. */
    private fun until(p: LivePlayer, what: String, done: () -> Boolean): Long {
        var at = 0L
        repeat(PATIENCE * 2) {
            looper.idleFor(Duration.ofMillis(20))
            at = maxOf(at, p.at)
            if (done()) return at
            Thread.sleep(10)
        }
        throw AssertionError("$what: it never happened. Asked ${asked.size} times, ended $ends, got to $at ms")
    }

    /** The older Android's pretend speaker has played everything the moment it's handed over, so how far it got means nothing there. */
    private fun got(at: Long, to: Long) { if (Build.VERSION.SDK_INT > 30) assertTrue("it only got to $at ms", at > to) }

    @Test fun `when the line breaks, what's in hand is played and then it wants starting again`() {
        val p = breaking(loud = true)
        val at = until(p, "stopped") { ends.isNotEmpty() || asked.size > 1 }
        assertEquals("the same player never goes back for more", 1, asked.size)
        assertEquals(listOf(Snag.DROPPED), ends)
        got(at, 3_000)
        assertFalse(p.showing)
    }

    /** Only the older Android: the later one's pretend decoder seizes up with no sound to keep time by. */
    @Config(sdk = [30])
    @Test fun `behind the menus it carries on by itself when the line breaks`() {
        val p = breaking(loud = false)
        until(p, "asked again") { asked.size > 1 }
        repeat(100) { looper.idleFor(Duration.ofMillis(20)); Thread.sleep(10) }
        assertEquals(emptyList<Snag>(), ends)
        assertTrue(p.showing)
    }

    @Test fun `a recording that breaks off is asked for again from there`() {
        decoders()
        // With padding, as real ones have. The player looks through the last hundred thousand bytes for how long it is, and that shouldn't be all of it.
        val none = ByteArray(188) { -1 }.also { it[0] = 0x47; it[1] = 0x1F; it[3] = 0x10 }
        val tape = java.io.ByteArrayOutputStream().also { out -> for (i in channel.indices step 188) { out.write(channel, i, 188); repeat(3) { out.write(none) } } }.toByteArray()
        val p = player({}) {
            val from = it.headers["range"]?.substringAfter('=')?.substringBefore('-')?.toInt()
            if (from == null) Answer(200, file = tape, breaks = true) else Answer(206, file = tape.copyOfRange(from, tape.size))
        }
        p.loud(true)
        p.open()
        val at = until(p, "played to the end") { ends.isNotEmpty() }
        val from = asked.mapNotNull { it.headers["range"]?.substringAfter('=')?.substringBefore('-')?.toInt() }
        assertTrue("from $from of ${tape.size}", from.last() in 1..tape.size / 2)
        assertEquals("there's nothing after it", listOf(Snag.DROPPED), ends)
        got(at, 4_000)
    }

    @Test fun `what they've picked to hear is still picked when it's started again`() {
        val p = breaking(loud = true)
        until(p, "its sounds") { p.showing && p.sounds.isNotEmpty() }
        assertNull("nothing until they do", p.picks)
        p.hear(p.sounds.single().id)
        until(p, "picked") { p.picks != null }
        val picks = p.picks!!
        until(p, "stopped") { ends.isNotEmpty() }
        val done = java.util.concurrent.CountDownLatch(1)
        p.release { done.countDown() }
        until(p, "let go") { done.count == 0L }
        val next = player({}) { Answer(200, stream = { out -> out.write(channel); out.flush(); Thread.sleep(60_000) }) }
        next.keep(picks)
        next.loud(true)
        next.open()
        until(next, "its sounds again") { next.showing && next.sounds.isNotEmpty() }
        assertTrue(next.sounds.single().on)
        assertEquals(picks.overrides, next.picks!!.overrides)
    }

    @Test fun `running dry is said once it's more than a blip, and again when it goes on`() {
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, _, _ -> null } as SurfaceHolder
        val p = LivePlayer(RuntimeEnvironment.getApplication(), holder, Stream("1", "http://127.0.0.1:9/1.ts", "Harbour"), {}, {}, {}).also { player = it }
        val its = shadowOf(Thread.getAllStackTraces().keys.filterIsInstance<android.os.HandlerThread>().last { it.name == "aerial" && it.isAlive }.looper)
        val said = ArrayList<Boolean>()
        p.dry = { said += it }
        fun pass(ms: Long) { its.idleFor(Duration.ofMillis(ms)); looper.idle() }
        fun now(state: Int) { p.onPlaybackStateChanged(state) }
        p.loud(true); p.onRenderedFirstFrame(); pass(10)
        now(Player.STATE_BUFFERING); pass(600); now(Player.STATE_READY); pass(20_000)
        assertEquals("a blip", emptyList<Boolean>(), said)
        now(Player.STATE_BUFFERING); pass(1_500); assertEquals(listOf(false), said)
        pass(5_000); now(Player.STATE_READY); pass(20_000); assertEquals("it came back", listOf(false), said)
        now(Player.STATE_BUFFERING); pass(9_000); assertEquals(listOf(false, false, true), said)
        now(Player.STATE_READY); p.loud(false)
        now(Player.STATE_BUFFERING); pass(3_000); assertEquals("nobody is watching", 3, said.size)
        now(Player.STATE_READY)
    }

    // Through Silo.

    private val people = """{"items":[{"id":"kid","name":"Kid","is_child":true},{"id":"p1","name":"Somebody","is_primary":true}]}"""
    /** What the session is said to be, each time it's asked about. The last goes on being said. */
    private val said = java.util.concurrent.LinkedBlockingDeque<String>()
    private fun session(state: String, more: String = "") = """{"id":"s1","state":"$state","heartbeat_interval_seconds":1$more}"""
    private val whole = session("ready", ""","delivery":"direct","stream_url":"/api/v2/tv/live/s/secret/stream","master_url":""""")
    private fun now() = if (said.size > 1) said.poll()!! else said.peek()!!

    /** A channel of Silo's, from a Silo that does what [also] says and otherwise what it should. */
    private fun through(began: () -> Unit = {}, also: (Asked) -> Answer? = { null }): LivePlayer {
        val p = player(began, "silo:ch 1") { a ->
            val path = a.path.removePrefix("/api/v2")
            also(a) ?: when {
                path == "/profiles" -> Answer(200, people)
                path == "/tv/capabilities" -> Answer(200, """{"state":"available","allowed":true,"supported_modes":["scheduled","live"],"live_hevc":true,"live_direct":true}""")
                path == "/playback/capabilities" -> Answer(200, """{"state":"available","allowed":true,"installation_id":"home"}""")
                path == "/tv/channels/ch%201/session" && a.method == "POST" -> Answer(201, now())
                path == "/tv/sessions/s1" && a.method == "DELETE" -> Answer(204)
                path.startsWith("/tv/sessions/s1") -> Answer(200, now())
                path == "/tv/live/s/secret/stream" -> Answer(200, stream = { out -> out.write(channel); out.flush(); Thread.sleep(60_000) })
                else -> Answer(404)
            }
        }
        Hub.prefs.edit().putString("silo.url", server!!.url).putString("silo.refresh", "r").putString("silo.access", "a").commit()
        Hub.silo.loadProfiles()
        asked.clear()
        return p
    }
    private fun asks(method: String, path: String) = asked.filter { it.method == method && it.path == "/api/v2$path" }

    @Test fun `a channel of Silo's is asked for, kept while it's on, and given back`() {
        decoders()
        said += listOf(session("starting"), session("starting"), whole)
        val p = through()
        p.loud(true)
        p.open()
        until(p, "a picture") { p.showing }
        until(p, "Silo hears they're still there") { asks("POST", "/tv/sessions/s1/heartbeat").isNotEmpty() }
        val start = asks("POST", "/tv/channels/ch%201/session").single()
        assertEquals("never as a child", "p1", start.headers["x-profile-id"])
        val o = org.json.JSONObject(start.body)
        assertEquals("home", o.getString("installation_id"))
        assertTrue(o.getJSONObject("client_capabilities").has("direct"))
        assertNull("the address is all it takes", asks("GET", "/tv/live/s/secret/stream").single().headers["authorization"])
        p.hold(true)
        until(p, "that it's paused") { asks("POST", "/tv/sessions/s1/heartbeat").any { org.json.JSONObject(it.body).getBoolean("is_paused") } }
        assertEquals(emptyList<Snag>(), ends)
        val done = java.util.concurrent.CountDownLatch(1)
        p.release { done.countDown() }
        until(p, "given back") { asks("DELETE", "/tv/sessions/s1").isNotEmpty() }
        assertEquals("and the provider's stream with it", "release=true", asks("DELETE", "/tv/sessions/s1").single().query)
        val beats = asks("POST", "/tv/sessions/s1/heartbeat").size
        Thread.sleep(1_500)
        assertEquals("nobody's there any more", beats, asks("POST", "/tv/sessions/s1/heartbeat").size)
    }

    @Test fun `left before it was ready, it's still given back`() {
        said += session("starting")
        val p = through()
        p.open()
        until(p, "asked for") { asks("GET", "/tv/sessions/s1").isNotEmpty() }
        p.release()
        until(p, "given back") { asks("DELETE", "/tv/sessions/s1").isNotEmpty() }
        assertEquals(emptyList<Snag>(), ends)
    }

    @Test fun `one that's no good as it comes is asked for in pieces`() {
        decoders()
        said += listOf(whole)
        val p = through { a ->
            when (a.path.removePrefix("/api/v2")) {
                "/tv/channels/ch%201/session" -> if ("direct" in a.body) null else Answer(201, session("ready", ""","delivery":"hls","master_url":"/api/v2/tv/live/s/other/master.m3u8""""))
                "/tv/live/s/secret/stream" -> Answer(200, "<html>Something else</html>".repeat(500))
                "/tv/live/s/other/master.m3u8" -> Answer(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS=\"avc1.64002a,mp4a.40.2\"\ne/1/index.m3u8\n")
                "/tv/live/s/other/e/1/index.m3u8" -> Answer(200, "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:6.0,\nseg_0.ts\n")
                "/tv/live/s/other/e/1/seg_0.ts" -> Answer(200, file = channel)
                else -> null
            }
        }
        p.loud(true)
        p.open()
        until(p, "a picture") { p.showing }
        assertEquals("nobody hears of it", emptyList<Snag>(), ends)
        assertEquals(listOf(true, false), asks("POST", "/tv/channels/ch%201/session").map { "direct" in it.body })
        assertEquals("the first is given back before the second is asked for", 1, asks("DELETE", "/tv/sessions/s1").size)
    }

    private fun refused(answer: Answer): Snag {
        val p = through { a -> if (a.method == "POST" && a.path.endsWith("/session")) answer else null }
        p.open()
        until(p, "turned down") { ends.isNotEmpty() }
        assertEquals("asked once", 1, asks("POST", "/tv/channels/ch%201/session").size)
        return ends.single()
    }
    private fun problem(code: Int, type: String, more: String) = Answer(code, """{"type":"https://siloserver.org/docs/api/v2/problems/$type","title":"x","status":$code,"errors":[{"code":"$more"}]}""")
    @Test fun `Silo has no stream to spare`() = assertEquals(Snag.FULL, refused(problem(409, "tv_stream_limit_reached", "source")))
    @Test fun `Silo won't, whoever asks`() = assertEquals(Snag.STOPPED, refused(problem(422, "tv_unsupported_source", "")))
    @Test fun `Silo couldn't just now`() = assertEquals(Snag.LATE, refused(problem(503, "dependency_unavailable", "")))

    @Test fun `Silo wants a moment before there's a picture, and gets it`() {
        decoders()
        said += listOf(whole)
        val p = through { a -> if (a.path.endsWith("/live/s/secret/stream") && asks("GET", "/tv/live/s/secret/stream").size < 5) Answer(503) else null }
        p.loud(true)
        p.open()
        until(p, "a picture") { p.showing }
        assertEquals(emptyList<Snag>(), ends)
        assertEquals("it's the same one all along", 1, asks("POST", "/tv/channels/ch%201/session").size)
    }

    @Test fun `Silo has tried and tried, and couldn't get it`() {
        said += listOf(session("starting"), session("ended", ""","end_reason":"upstream_lost","refusal":{"type":"dependency_unavailable","retry_after_seconds":5}"""))
        val p = through()
        p.loud(true)
        p.open()
        until(p, "given up on") { ends.isNotEmpty() }
        assertEquals(listOf(Snag.SPENT), ends)
    }

    @Test fun `Silo never says either way`() {
        said += session("starting")
        val p = through()
        p.open()
        until(p, "given up on") { ends.isNotEmpty() }
        assertEquals(listOf(Snag.SPENT), ends)
        p.release()
        until(p, "given back") { asks("DELETE", "/tv/sessions/s1").isNotEmpty() }
    }

    @Test fun `when Silo sends it another way, it goes on from there`() {
        decoders()
        said += listOf(session("ready", ""","delivery":"hls","master_url":"/api/v2/tv/live/s/other/master.m3u8""""))
        val lists = java.util.concurrent.atomic.AtomicInteger()
        fun list(first: Int) = Answer(200, "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:$first\n#EXTINF:6.0,\nseg_$first.ts\n")
        val p = through { a ->
            when (a.path.removePrefix("/api/v2").removePrefix("/tv/live/s/other/")) {
                "master.m3u8" -> Answer(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS=\"avc1.64002a,mp4a.40.2\"\ne/${if (lists.get() < 2) 1 else 2}/index.m3u8\n")
                "e/1/index.m3u8" -> if (lists.incrementAndGet() < 2) list(0) else problem(410, "tv_epoch_retired", "")
                "e/2/index.m3u8" -> list(7)
                "e/1/seg_0.ts", "e/2/seg_7.ts" -> Answer(200, file = channel)
                else -> null
            }
        }
        p.loud(true)
        p.open()
        until(p, "a picture") { p.showing }
        until(p, "the new way") { asked.any { it.path.endsWith("e/2/seg_7.ts") } }
        assertEquals("nobody hears of it", emptyList<Snag>(), ends)
        assertEquals("it's the same one all along", 1, asks("POST", "/tv/channels/ch%201/session").size)
    }

    @Test fun `it's over when Silo says so`() {
        decoders()
        said += listOf(whole)
        var over = false
        val p = through { a ->
            if (!over) null else if (a.path.endsWith("/heartbeat")) problem(410, "tv_session_ended", "") else if (a.method == "GET" && a.path.endsWith("/sessions/s1")) Answer(200, session("ended", ""","end_reason":"stopped_by_admin"""")) else null
        }
        p.loud(true)
        p.open()
        until(p, "a picture") { p.showing }
        over = true
        until(p, "over") { ends.isNotEmpty() }
        assertEquals(listOf(Snag.STOPPED), ends)
        assertFalse(p.showing)
    }

    @Test fun `turned down is believed the first time, and never asked twice`() {
        assertEquals(Snag.GONE, play(Answer(404)))
        assertEquals(1, asked.size)
        assertEquals("Harbour/0.1 (Android TV)", asked[0].headers["user-agent"])
    }

    @Test fun `a full account`() { assertEquals(Snag.FULL, play(Answer(458))); assertEquals(1, asked.size) }

    @Test fun `sent somewhere else for it, it goes`() {
        val away = StandIn { asked += it; Answer(410) }
        try {
            assertEquals(Snag.GONE, play(Answer(302, location = "${away.url}/there")))
            assertEquals(listOf("/live/1.ts", "/there"), asked.map { it.path })
        } finally { away.close() }
    }

    @Test fun `nothing ever comes`() = assertEquals(Snag.LATE, play(Answer(200, stream = { Thread.sleep(60_000) })))

    @Test fun `it isn't television at all`() = assertEquals(Snag.BROKEN, play(Answer(200, "<html>Your subscription has ended</html>".repeat(500))))

    @Test fun `radio has nothing to show`() {
        val radio = Base64.getMimeDecoder().decode(javaClass.getResource("/radio.ts.txt")!!.readText())
        assertEquals(Snag.NONE, play(Answer(200, stream = { out -> repeat(3) { out.write(radio) }; out.flush(); Thread.sleep(60_000) })))
    }
}
