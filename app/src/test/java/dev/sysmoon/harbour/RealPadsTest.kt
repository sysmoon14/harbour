package dev.sysmoon.harbour

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import com.limelight.binding.input.ControllerHandler
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.NvConnectionListener
import com.limelight.nvstream.av.audio.AudioRenderer
import com.limelight.nvstream.av.video.VideoDecoderRenderer
import com.limelight.nvstream.jni.MoonBridge
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.HowToPlay
import dev.sysmoon.harbour.core.Passport
import dev.sysmoon.harbour.core.Seats
import dev.sysmoon.harbour.core.Sunshine
import dev.sysmoon.harbour.core.Waking
import dev.sysmoon.harbour.game.Streaming
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Several controllers, all the way to Sunshine itself, over a real stream: the controllers and the TV's decoder are pretend, and
 * nothing else is. testing/moonlight-here.sh says how to run it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], shadows = [ShadowPad::class, ShadowPads::class, ShadowShake::class])
class RealPadsTest {
    private val address = System.getenv("SUNSHINE").orEmpty()
    private val frames = AtomicInteger()
    private val heard = AtomicInteger()

    @Before fun there() { assumeTrue(address.isNotEmpty() && System.getenv("MOONLIGHT") != null); Pads.clear() }
    @After fun tidy() = Pads.clear()

    @Test fun `every controller gets to the PC as a player of its own`() {
        val me = Passport.make()
        val found = Waking.look(me, near = listOf(address)).single()
        thread { Thread.sleep(1500); sunshine("pin", """{"pin":"1234","name":"Test TV"}""") }
        val s = Sunshine(me, Sunshine(me, found).pair("1234", "Test TV"))
        val info = s.info()
        if (info.game != 0) s.quit()
        val game = s.games().first { it.name.startsWith("It Takes Two") }

        for (i in 11..13) Pads.plug(i)
        val look = GameLook(tall = 720)
        val prefs = Streaming.preferences(look, 720)
        val wish = HowToPlay(prefs.width, prefs.height, prefs.fps, false, Streaming.sound(2).surroundAudioInfo, ControllerHandler.count())
        val agreed = s.start(game.id, false, wish, MoonBridge.getLaunchUrlQueryParameters())
        val conn = NvConnection(Streaming.plan(s.pc, info, agreed, prefs, 2, MoonBridge.VIDEO_FORMAT_H264, 60f))
        val before = sunshine("logs").length
        val host = object : ControllerHandler.Host {
            override fun openMenu() = Unit
            override fun playerChanged(who: ControllerHandler.Player, here: Boolean) = Unit
            override fun menuIsOpen() = false
            override fun menuKey(keyCode: Int) = Unit
        }
        try {
            assertTrue(conn.start(sound, picture, news))
            val pads = ControllerHandler(Robolectric.buildActivity(Activity::class.java).get(), conn, host, Seats(), prefs)
            // The third is whoever chose the game, so they're player one.
            pads.joinAll(13)
            pads.handleButtonDown(Pads.key(13, KeyEvent.KEYCODE_BUTTON_A, true))
            pads.handleButtonDown(Pads.key(11, KeyEvent.KEYCODE_BUTTON_X, true))
            pads.handleMotionEvent(Pads.sticks(12, MotionEvent.AXIS_X to 1f))
            // One more turns up in the middle of it.
            Pads.plug(14)
            pads.handleButtonDown(Pads.key(14, KeyEvent.KEYCODE_BUTTON_START, true))
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(3_000)
            pads.destroy()
        } finally { conn.stop(); s.quit() }

        val log = sunshine("logs").drop(before)
        val states = log.split("--begin controller packet--").drop(1).map { it.substringBefore("--end controller packet--") }.map { p ->
            fun of(name: String) = Regex("$name *\\[([^]]*)]").find(p)?.groupValues?.get(1).orEmpty()
            Triple(of("controllerNumber").toInt(), of("buttonFlags").toLong(16), of("leftStickX"))
        }
        val arrived = Regex("--begin controller arrival packet--(.*?)--end", RegexOption.DOT_MATCHES_ALL).findAll(log).map { Regex("controllerNumber *\\[([^]]*)]").find(it.value)!!.groupValues[1].toInt() }.toList()
        println("arrived: $arrived")
        println(states.joinToString("\n") { (n, b, x) -> "player ${n + 1}: buttons ${b.toString(16)}, left stick $x" })
        // There's sound only if the machine has something for Sunshine to listen to, and one made for testing usually hasn't.
        println("$frames frames of the picture, $heard of the sound")
        assertEquals(listOf(0, 1, 2, 3), arrived)
        assertTrue("player one pressed A", states.any { (n, b) -> n == 0 && b == 0x1000L })
        assertTrue("player two pressed X", states.any { (n, b) -> n == 1 && b == 0x4000L })
        assertTrue("player three moved", states.any { (n, _, x) -> n == 2 && x.toInt() > 30_000 })
        assertTrue("player four pressed Start", states.any { (n, b) -> n == 3 && b == 0x10L })
        assertTrue("and nobody pressed anybody else's", states.none { (n, b) -> b != 0L && b != listOf(0x1000L, 0x4000L, 0L, 0x10L)[n] })
        assertTrue("$frames frames", frames.get() > 60)
    }

    private val picture = object : VideoDecoderRenderer() {
        override fun setup(format: Int, width: Int, height: Int, redrawRate: Int) = 0
        override fun start() = Unit
        override fun stop() = Unit
        override fun submitDecodeUnit(data: ByteArray, length: Int, type: Int, number: Int, kind: Int, latency: Char, receivedUs: Long, queuedUs: Long): Int { if (type == MoonBridge.BUFFER_TYPE_PICDATA) frames.incrementAndGet(); return MoonBridge.DR_OK }
        override fun cleanup() = Unit
        override fun getCapabilities() = 0
        override fun setHdrMode(on: Boolean, metadata: ByteArray?) = Unit
    }
    private val sound = object : AudioRenderer {
        override fun setup(how: MoonBridge.AudioConfiguration, rate: Int, samples: Int) = 0
        override fun start() = Unit
        override fun stop() = Unit
        override fun playDecodedAudio(data: ShortArray) { heard.incrementAndGet() }
        override fun cleanup() = Unit
    }
    private val news = object : NvConnectionListener {
        override fun stageStarting(stage: String) = println("stage: $stage")
        override fun stageComplete(stage: String) = Unit
        override fun stageFailed(stage: String, ports: Int, error: Int) = println("failed: $stage $error")
        override fun connectionStarted() = Unit
        override fun connectionTerminated(error: Int) = println("ended: $error")
        override fun connectionStatusUpdate(status: Int) = Unit
        override fun displayMessage(message: String) = println(message)
        override fun displayTransientMessage(message: String) = println(message)
        override fun rumble(player: Short, low: Short, high: Short) = Unit
        override fun rumbleTriggers(player: Short, l: Short, r: Short) = Unit
        override fun setHdrMode(on: Boolean, metadata: ByteArray?) = Unit
        override fun setMotionEventState(player: Short, type: Byte, hz: Short) = Unit
        override fun setControllerLED(player: Short, r: Byte, g: Byte, b: Byte) = Unit
    }

    /** Sunshine's own page, as whoever looks after it would use it. */
    private fun sunshine(what: String, say: String? = null): String {
        val easy = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            }), SecureRandom())
        }
        val c = URL("https://$address:47990/api/$what").openConnection() as HttpsURLConnection
        c.sslSocketFactory = easy.socketFactory
        c.setHostnameVerifier { _, _ -> true }
        c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("harbour:harbour".toByteArray()))
        if (say != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(say.toByteArray()) } }
        return (c.errorStream ?: c.inputStream).use { String(it.readBytes()) }
    }
}
