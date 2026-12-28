package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Against Sunshine itself, when there is one to try. Start it on this machine with a name and password of "harbour", then run
 * this with SUNSHINE=127.0.0.1.
 */
class RealSunshineTest {
    private val address = System.getenv("SUNSHINE").orEmpty()

    @Before fun there() = assumeTrue(address.isNotEmpty())

    @Test fun `is let in, and plays something`() {
        val me = Passport.make()
        val found = Waking.look(me, near = listOf(address)).single()
        assertFalse(found.paired)
        assertEquals(found, Waking.look(me, found.id, near = listOf(address)).single())

        // Someone who mistypes it isn't.
        typing("9999")
        assertEquals(WrongPin::class.java, runCatching { Sunshine(me, found).pair("1234", "Test TV") }.exceptionOrNull()?.javaClass)

        typing("1234")
        val pc = Sunshine(me, found).pair("1234", "Test TV")
        assertTrue(pc.paired)
        val s = Sunshine(Passport.load(me.save())!!, GamingPc.load(pc.save())!!)
        assertTrue(s.info().paired)
        println("${s.info()}")
        s.quit()

        val games = s.games()
        println(games)
        val game = games.first { it.name == "It Takes Two & More" }
        assertNotNull(s.poster(game.id))

        val how = HowToPlay(1280, 720, 60, false, 0x30002, 2)
        val one = s.start(game.id, false, how, "&corever=1")
        assertTrue(one.url, one.url.startsWith("rtsp"))
        assertEquals(game.id, s.info().game)
        assertTrue(s.start(game.id, true, how, "&corever=1").url.startsWith("rtsp"))
        assertEquals(PcSaysNo::class.java, runCatching { s.start(games.first().id, false, how) }.exceptionOrNull()?.javaClass)
        s.quit()
        assertEquals(0, s.info().game)

        // Another TV isn't let in on the strength of this one, and a PC that isn't the one it was isn't believed.
        assertEquals(NotPaired::class.java, runCatching { Sunshine(Passport.make(), pc).games() }.exceptionOrNull()?.javaClass)
        val other = pc.copy(cert = Base64.getEncoder().encodeToString(me.cert.encoded))
        assertEquals(NotPaired::class.java, runCatching { Sunshine(me, other).games() }.exceptionOrNull()?.javaClass)
    }

    /** Whoever is at the PC, typing the PIN into Sunshine's own page once it has been asked for. */
    private fun typing(pin: String) = thread {
        val easy = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            }), SecureRandom())
        }
        Thread.sleep(1500)
        val c = URL("https://$address:47990/api/pin").openConnection() as HttpsURLConnection
        c.sslSocketFactory = easy.socketFactory
        c.setHostnameVerifier { _, _ -> true }
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("harbour:harbour".toByteArray()))
        c.outputStream.use { it.write("""{"pin":"$pin","name":"Test TV"}""".toByteArray()) }
        println("PIN: ${(c as HttpURLConnection).responseCode} " + (c.errorStream ?: c.inputStream).use { String(it.readBytes()) })
    }
}
