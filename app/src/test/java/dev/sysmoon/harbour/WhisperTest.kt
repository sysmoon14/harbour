package dev.sysmoon.harbour

import dev.sysmoon.harbour.link.Whisper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

/** The line to Silo's app, with somebody else's idea of it at the far end. Anywhere else here both ends are the same library, which would agree with itself about anything. */
class WhisperTest {
    private val newer = arrayOf("-tls1_3", "-ciphersuites", "TLS_AES_128_GCM_SHA256")
    private val older = arrayOf("-tls1_2", "-cipher", "PSK-AES128-GCM-SHA256")

    /** What each end heard from the other. Null if they never agreed how to talk. */
    private fun talk(how: Array<String>, key: ByteArray = Whisper.key()): Pair<String, String>? {
        val here = runCatching { ProcessBuilder("openssl", "version").start().inputStream.reader().readText() }.getOrDefault("")
        assumeTrue("OpenSSL isn't on this machine", Regex("OpenSSL (1\\.1\\.1|[3-9]).*").matches(here.trim()))
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { door ->
            door.soTimeout = 20_000
            val far = ProcessBuilder("openssl", "s_client", "-quiet", "-connect", "127.0.0.1:${door.localPort}", "-psk_identity", Whisper.NAME, "-psk", key.joinToString("") { "%02x".format(it) }, *how)
                .redirectError(File("/dev/null")).start()
            try {
                val line = runCatching { Whisper(door.accept()) }.getOrNull() ?: return null
                val out = "from the phone, and long enough to need more than one go at it. ".repeat(600)
                val back = "and from the TV. ".repeat(2_000)
                far.outputStream.write(out.toByteArray()); far.outputStream.flush()
                val said = line.input.first(out.length)
                line.write(back.toByteArray())
                val heard = far.inputStream.first(back.length)
                line.close()
                assertEquals(out, said); assertEquals(back, heard)
                return said.take(14) to heard.take(15)
            } finally { far.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
        }
    }

    private fun InputStream.first(n: Int): String { val b = ByteArray(n); var had = 0; while (had < n) { val more = read(b, had, n - had); check(more > 0) { "only $had of $n" }; had += more }; return String(b) }

    @Test fun `it can be talked to the newer way`() = assertEquals("from the phone" to "and from the TV", talk(newer))
    @Test fun `and the older one, as an iPhone does`() = assertEquals("from the phone" to "and from the TV", talk(older))
    @Test fun `but not with another key`() { for (how in listOf(newer, older)) assertTrue(talk(how, "somebody else's".toByteArray()) == null) }
}
