package dev.sysmoon.harbour

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import dev.sysmoon.harbour.play.Overture
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * Somewhere for sound to go that keeps the rules the real one does: only so much fits, a piece it hasn't finished with has to
 * be given again, and it counts from the time of the first piece. [clock] is in microseconds.
 */
@UnstableApi
internal class Bar(context: Context, private val room: Int, private val clock: () -> Long) : ForwardingAudioSink(DefaultAudioSink.Builder(context).build()) {
    class Heard(val at: Long, val data: ByteArray) { val silent get() = data.all { it == 0.toByte() } || data.size in listOf(256, 384, 768) && data[0] == 0x0B.toByte() }
    /** Since it was last emptied, and before that. */
    val given = ArrayList<Heard>()
    val before = ArrayList<List<Heard>>()
    var each = 20_000L
    /** Takes only half of a piece the first time, as a full one does. */
    var halves = false
    private var half: ByteBuffer? = null
    private var held: ByteBuffer? = null
    private var played = 0L
    private var since = -1L
    var ended = false

    private fun gone() = minOf(played + if (since >= 0) clock() - since else 0, given.size * each)
    override fun getFormatSupport(f: Format) = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    override fun supportsFormat(f: Format) = true
    override fun configure(f: Format, size: Int, map: IntArray?) { each = if (f.sampleMimeType == MimeTypes.AUDIO_RAW) 20_000L else 32_000L }
    override fun play() { if (since < 0) since = clock() }
    override fun pause() { played = gone(); since = -1 }
    override fun getCurrentPositionUs(ended: Boolean) = if (given.isEmpty()) AudioSink.CURRENT_POSITION_NOT_SET else given[0].at + gone()
    override fun handleBuffer(b: ByteBuffer, at: Long, units: Int): Boolean {
        check(b.order() == ByteOrder.LITTLE_ENDIAN)
        check(held == null || held === b) { "that's a different one" }
        held = b
        if (given.size * each - gone() >= room * each) return false
        if (halves && half !== b) { half = b; b.position(b.position() + b.remaining() / 2); return false }
        val all = ByteArray(b.limit()).also { b.duplicate().apply { position(0) }.get(it) }
        // Each has to be when the last one said it would be, or the real one would lose its place.
        if (given.isNotEmpty()) assertEquals("no gaps", (given.last().at + each).toDouble(), at.toDouble(), 2_000.0)
        given += Heard(at, all)
        b.position(b.limit()); held = null; half = null
        return true
    }
    override fun flush() { if (given.isNotEmpty()) before += given.toList(); given.clear(); held = null; half = null; if (since >= 0) since = clock(); played = 0; ended = false }
    override fun reset() { flush(); since = -1 }
    override fun playToEndOfStream() { ended = true }
    override fun isEnded() = given.isEmpty() || ended && gone() >= given.size * each
    override fun hasPendingData() = given.isNotEmpty() && gone() < given.size * each
    override fun release() = Unit
    /** What has come out of it so far. */
    fun out() = given.take((gone() / each).toInt())
}

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class OvertureTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private var now = 0L
    private var told = AtomicInteger()
    private val overture = Overture(app) { told.incrementAndGet() }
    private val bar = Bar(app, 10) { now }
    private val sink = overture.before(bar)
    private val plain = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).setSampleRate(48_000).setChannelCount(2).build()
    private var player: ExoPlayer? = null
    private var silo: StandIn? = null

    @After fun stop() { player?.release(); silo?.close() }

    /** The film's sound: each piece is [n], as many times as it takes. */
    private class Reel(val from: Long) { var n = 0; var piece: ByteBuffer? = null }
    private val reel = Reel(1_000_000_000_000L)
    private fun at(n: Int) = reel.from + n * 20_000L
    /** As the player does: gives what it has until there's no more room. */
    private fun feed(reel: Reel = this.reel, most: Int = 1_000) {
        repeat(most) {
            val p = reel.piece ?: ByteBuffer.wrap(ByteArray(3_840) { reel.n.toByte().let { b -> if (b == 0.toByte()) 99 else b } }).order(ByteOrder.LITTLE_ENDIAN).also { reel.piece = it }
            if (!sink.handleBuffer(p, reel.from + reel.n * 20_000L, 1)) return
            reel.piece = null; reel.n++
        }
    }
    /** Time goes by, and the player keeps up with it. */
    private fun run(ms: Int) = repeat(ms / 10) { now += 10_000; sink.getCurrentPositionUs(false); feed() }
    private fun Bar.Heard.number() = data[0].toInt().let { if (it == 99) 0 else it }

    private fun begin(ms: Int = 1_000) { overture.lasting(ms); overture.ask(); sink.configure(plain, 0, null); feed(); sink.play() }

    @Test fun `silence comes first, and the film doesn't move until it's over`() {
        begin()
        assertTrue(overture.able); assertTrue(overture.owing)
        run(790)
        assertEquals("the film hasn't begun", AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false)); assertTrue(bar.out().all { it.silent }); assertEquals(0, told.get())
        run(20); assertEquals("time to show it", 1, told.get()); assertFalse(overture.owing); assertEquals(AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false))
        run(190); assertEquals("from its very beginning", at(0), sink.getCurrentPositionUs(false))
        run(400); assertEquals(at(20), sink.getCurrentPositionUs(false)); assertEquals("once", 1, told.get())
        assertEquals("all of it", (0 until 20).toList(), bar.out().filter { !it.silent }.map { it.number() })
        assertEquals(50, bar.given.count { it.silent })
    }

    @Test fun `after a pause it carries on from where it stopped, with nothing lost or said twice`() {
        for (halves in listOf(false, true)) {
            bar.halves = halves
            begin(); run(1_500)
            val stopped = sink.getCurrentPositionUs(false)
            sink.pause(); now += 60_000_000; feed()
            assertEquals(stopped, sink.getCurrentPositionUs(false))
            val heard = bar.out().filter { !it.silent }.map { it.number() }
            overture.ask(); sink.play(); assertTrue("or the player would stop to wait", sink.hasPendingData()); feed()
            assertEquals("a new way out for it", 1, bar.before.size)
            run(990); assertTrue(bar.out().all { it.silent }); assertEquals(AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false))
            run(20); assertEquals("to within a piece", stopped.toDouble(), sink.getCurrentPositionUs(false).toDouble(), 20_000.0)
            run(1_000)
            val after = bar.out().filter { !it.silent }.map { it.number() }
            assertEquals("straight on", (after.first() until after.first() + after.size).toList(), after); assertTrue(after.size >= 49)
            assertTrue("$heard then $after", after.first() in heard.last()..heard.last() + 1)
            assertTrue("whole ones", bar.given.filter { !it.silent }.all { h -> h.data.size == 3_840 && h.data.all { it == h.data[0] } })
            sink.flush(); bar.before.clear(); reel.n = 0; reel.piece = null; told.set(0)
        }
    }

    @Test fun `paused again before it's over`() {
        begin(); run(1_500); sink.pause(); overture.ask(); sink.play(); feed(); run(400)
        sink.pause(); now += 5_000_000; feed(); overture.ask(); sink.play(); feed()
        run(790); assertTrue("all of it again", overture.owing); run(220); assertFalse(overture.owing)
        run(1_000); val after = bar.out().filter { !it.silent }.map { it.number() }
        assertEquals((after.first() until after.first() + after.size).toList(), after); assertTrue(after.first() in 24..25)
    }

    @Test fun `running dry isn't a pause`() {
        begin(); run(1_500); val were = bar.given.size
        sink.pause(); now += 3_000_000; sink.play(); run(200)
        assertTrue(bar.before.isEmpty()); assertTrue(bar.given.drop(were).none { it.silent })
    }

    @Test fun `going somewhere else has silence only if it was still wanted`() {
        begin(); run(300); sink.flush(); assertTrue("it hadn't finished", overture.owing)
        val there = Reel(2_000_000_000_000L); feed(there); assertEquals(there.from - 1_000_000, bar.given[0].at); assertTrue(bar.given[0].silent)
        repeat(130) { now += 10_000; sink.getCurrentPositionUs(false); feed(there) }; assertFalse(overture.owing)
        sink.flush(); val on = Reel(3_000_000_000_000L); feed(on); assertFalse("the sound system is awake", bar.given[0].silent); assertEquals(on.from, bar.given[0].at)
    }

    @Test fun `paused with the last of it handed over`() {
        begin(); run(1_500); while (reel.piece != null) { now += 10_000; sink.getCurrentPositionUs(false); feed(most = 1) }; sink.playToEndOfStream(); sink.pause(); assertFalse(sink.isEnded)
        overture.ask(); sink.play(); assertFalse("there's more to hear", sink.isEnded)
        repeat(400) { now += 10_000; sink.getCurrentPositionUs(false); sink.playToEndOfStream() }
        assertTrue(sink.isEnded); val after = bar.given.filter { !it.silent }.map { it.number() }; assertEquals(reel.n - 1, after.last())
    }

    @Test fun `off, it's as if it weren't there`() {
        sink.configure(plain, 0, null); overture.lasting(0); overture.ask(); assertFalse(overture.owing); feed(); sink.play(); run(300)
        assertEquals(at(15), sink.getCurrentPositionUs(false)); assertTrue(bar.given.none { it.silent })
        sink.pause(); overture.ask(); sink.play(); run(300); assertTrue(bar.before.isEmpty())
    }

    @Test fun `sound there's no silence for goes straight on, and says so`() {
        overture.lasting(1_000); overture.ask()
        sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_DTS).setSampleRate(48_000).setChannelCount(6).build(), 0, null)
        val b = ByteBuffer.wrap(ByteArray(2_012) { 7 }).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(sink.handleBuffer(b, 0, 1)); assertFalse(overture.able); assertFalse(overture.owing); assertEquals(1, told.get()); assertEquals(1, bar.given.size)
        // Dolby sound in shorter pieces than usual: the player would count them wrongly.
        sink.flush(); overture.ask()
        sink.configure(dolby(6), 0, null)
        val short = asset("6.eac3").also { it[4] = (it[4].toInt() and 0xCF or 0x10).toByte() }
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(short).order(ByteOrder.LITTLE_ENDIAN), 0, 1)); assertFalse(overture.able)
    }

    private fun asset(name: String) = app.assets.open("hush/$name").use { it.readBytes() }
    private fun dolby(channels: Int, mime: String = MimeTypes.AUDIO_E_AC3) = Format.Builder().setSampleMimeType(mime).setSampleRate(48_000).setChannelCount(channels).build()

    @Test fun `Dolby sound has silence of its own shape`() {
        for ((mime, kind) in listOf(MimeTypes.AUDIO_AC3 to "ac3", MimeTypes.AUDIO_E_AC3 to "eac3", MimeTypes.AUDIO_E_AC3_JOC to "eac3")) for ((channels, name) in listOf(1 to 1, 2 to 2, 6 to 6, 8 to 6)) {
            sink.reset(); overture.lasting(1_500); overture.ask()
            sink.configure(dolby(channels, mime), 0, null)
            val first = ByteBuffer.wrap(asset("6.$kind")).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 1..100) { if (sink.handleBuffer(first, 5_000_000, 1)) break; now += 32_000; sink.play() }
            assertTrue("$mime $channels", overture.able); assertArrayEquals(asset("$name.$kind"), bar.given[0].data)
            assertEquals("no less than was asked for", 5_000_000L - 47 * 32_000, bar.given[0].at)
        }
        sink.reset(); overture.ask(); sink.configure(dolby(3), 0, null); sink.handleBuffer(ByteBuffer.wrap(asset("6.eac3")).order(ByteOrder.LITTLE_ENDIAN), 0, 1); assertFalse("no silence like that", overture.able)
    }

    /** The real player, with real Dolby sound off the network, and a sound system that takes its time from the same clock. */
    @Test fun `the real player waits for it, before the film and after a pause`() {
        shadowOf(app.getSystemService(UiModeManager::class.java)).currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
        val piece = asset("6.eac3")
        val film = java.io.ByteArrayOutputStream().apply { repeat(1_000) { write(piece) } }.toByteArray()
        silo = StandIn { Answer(200, file = film) }
        lateinit var out: Bar
        val o = Overture(app) { told.incrementAndGet() }.apply { lasting(2_000); ask() }
        val p = ExoPlayer.Builder(app, object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(context: Context, float: Boolean, params: Boolean): AudioSink = o.before(Bar(app, 20) { SystemClock.elapsedRealtime() * 1_000 }.also { out = it })
        }).build().also { player = it }
        p.setMediaItem(MediaItem.fromUri(silo!!.url + "/film")); p.playWhenReady = true; p.prepare()
        fun step() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(2) }
        repeat(500) { if (p.playbackState != Player.STATE_READY) step() }
        assertEquals("${p.playerError}", Player.STATE_READY, p.playbackState)
        var stops = 0
        p.addListener(object : Player.Listener { override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_BUFFERING) stops++ } })
        /** How long it stays where it is. */
        fun still(): Long { val from = SystemClock.elapsedRealtime(); val place = p.currentPosition; while (p.currentPosition <= place + 40 && SystemClock.elapsedRealtime() - from < 6_000) step(); return SystemClock.elapsedRealtime() - from }
        val first = still(); assertTrue("$first", first in 1_700..2_400); assertTrue(p.currentPosition >= 0); assertEquals(1, told.get())
        repeat(200) { step() }
        val at = p.currentPosition; assertTrue("$at", at in 1_500..2_600)
        p.playWhenReady = false; repeat(300) { step() }; val stopped = p.currentPosition
        o.ask(); p.playWhenReady = true
        val again = still(); assertTrue("$again", again in 1_900..2_500)
        assertEquals("and on from there", stopped.toDouble(), p.currentPosition.toDouble(), 120.0)
        repeat(100) { step() }; assertTrue(p.currentPosition > stopped + 700)
        assertEquals("it never ran dry", 0, stops); assertEquals(null, p.playerError); assertEquals(1, out.before.size)
    }
}
