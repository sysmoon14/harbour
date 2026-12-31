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
    private var door: PretendDoor? = null

    /** It has to have finished before the clock starts again for the next test: a player still closing would then wait for hours, and hold up the next one. */
    @After fun stop() {
        val done = java.util.concurrent.CountDownLatch(1)
        player?.release { done.countDown() } ?: done.countDown()
        repeat(PATIENCE) { if (done.count > 0) { looper.idleFor(Duration.ofMillis(50)); done.await(20, java.util.concurrent.TimeUnit.MILLISECONDS) } }
        server?.close()
        door?.close()
        Hub.prefs.edit().clear().commit()
        ShadowMediaCodecList.reset()
        ShadowMediaCodec.clearCodecs()
        MediaCodecUtil.clearDecoderInfoCache()
    }

    private val ends = CopyOnWriteArrayList<Snag>()

    private fun player(began: () -> Unit, straight: Boolean = false, answer: (Asked) -> Answer): LivePlayer {
        if (server == null) Later.start(looper)
        server?.close()
        val s = StandIn { asked += it; answer(it) }.also { server = it }
        val surface = Surface(SurfaceTexture(0))
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, _ -> if (m.name == "getSurface") surface else null } as SurfaceHolder
        return LivePlayer(RuntimeEnvironment.getApplication(), holder, Stream("1", (if (door != null) s.url.replace("127.0.0.1", "tv.example") else s.url) + "/live/1.ts", "Harbour/0.1 (Android TV)", straight), {}, began, { ends += it }).also { player = it }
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

    /** Live TV goes by way of Harbour channels, to a provider that nobody here could find for themselves. */
    private fun through() = PretendDoor().also { door = it; Hub.prefs.edit().putString("way.url", "http://127.0.0.1:${it.port}").putString("way.pass", it.pass).commit() }

    @Test fun `it plays by way of the VPN`() {
        val d = through()
        decoders()
        val p = player({}) { Answer(200, stream = { out -> out.write(channel); out.flush(); Thread.sleep(60_000) }) }
        p.open()
        until(p, "a picture") { p.showing }
        assertEquals("tv.example", d.asked.single().substringBefore(':'))
        assertEquals("Harbour/0.1 (Android TV)", asked.single().headers["user-agent"])
        // What was playing stops when the way there does, just as when any line breaks.
        d.close()
        until(p, "stopped or gone back") { ends.isNotEmpty() || asked.size > 1 || !p.showing || p.signal.ahead < 100 }
    }

    @Test fun `without the VPN it doesn't play, and that isn't the stream's fault`() {
        through().says = "503 No VPN"
        assertEquals(Snag.SHUT, play(Answer(200)))
        assertEquals(0, asked.size)
    }

    @Test fun `nor when Harbour channels has gone`() {
        through().close()
        assertEquals(Snag.AWAY, play(Answer(200)))
        assertEquals(0, asked.size)
    }

    @Test fun `what the provider says is still what it said`() {
        through()
        assertEquals(Snag.GONE, play(Answer(404)))
        ends.clear()
        assertEquals(Snag.FULL, play(Answer(458)))
        ends.clear()
        assertEquals(Snag.REFUSED, play(Answer(407)))
    }

    @Test fun `iPlayer is never gone to that way`() {
        val d = through()
        val p = player({}, straight = true) { Answer(200) }
        p.open()
        until(p, "an answer") { ends.isNotEmpty() }
        assertEquals("nobody can find it without", 0, asked.size)
        assertEquals(emptyList<String>(), d.asked)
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

    @Test fun `it finds out how many pictures a second there are, and waits when it's told to`() {
        // The older one's pretend speaker has played everything the moment it's handed over, so every picture is too late to be shown.
        org.junit.Assume.assumeTrue(Build.VERSION.SDK_INT > 30)
        decoders()
        val p = player({}) { Answer(200, stream = { out -> out.write(channel); out.flush(); Thread.sleep(60_000) }) }
        p.loud(true); p.open()
        until(p, "how fast it goes") { p.signal.frames > 0f }
        assertEquals(25f, p.signal.frames); assertTrue("${p.signal.said()}", p.signal.said().first().second.endsWith(", 25 a second"))
        val inside = LivePlayer::class.java.getDeclaredField("player").apply { isAccessible = true }.get(p) as Player
        /** It only answers on its own thread. */
        fun plays(): Boolean { val said = java.util.concurrent.CompletableFuture<Boolean>(); android.os.Handler(inside.applicationLooper).post { said.complete(inside.playWhenReady) }; until(p, "an answer") { said.isDone }; return said.get() }
        assertTrue(plays()); p.blink(true); assertFalse("the screen has gone dark", plays()); p.blink(false); assertTrue(plays())
        p.blink(true); p.hold(true); p.blink(false); assertFalse("they've paused it as well", plays()); p.nudge(); assertFalse(plays()); p.hold(false); assertTrue(plays())
    }

    @Test fun `one with nothing more to show is still given up on after the screen has been dark, or they've paused it`() {
        decoders()
        // There's only padding after it, so it isn't the line going quiet that gives it away.
        val none = ByteArray(188) { -1 }.also { it[0] = 0x47; it[1] = 0x1F; it[3] = 0x10 }
        for (wait in listOf(LivePlayer::blink, LivePlayer::hold)) {
            ends.clear()
            val p = player({}) { Answer(200, stream = { out -> out.write(channel); out.flush(); repeat(600) { out.write(none); out.flush(); Thread.sleep(100) } }) }
            val dry = CopyOnWriteArrayList<Boolean>()
            p.dry = { dry += it }
            p.loud(true); p.open()
            until(p, "run dry") { dry.isNotEmpty() }
            wait(p, true); repeat(20) { looper.idleFor(Duration.ofMillis(20)); Thread.sleep(5) }; assertTrue(p.showing); wait(p, false)
            until(p, "given up on") { ends.isNotEmpty() }
            assertEquals(listOf(Snag.DROPPED), ends)
            val done = java.util.concurrent.CountDownLatch(1); p.release { done.countDown() }; until(p, "let go") { done.count == 0L }
        }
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
