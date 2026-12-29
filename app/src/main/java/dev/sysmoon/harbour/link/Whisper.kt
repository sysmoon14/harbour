package dev.sysmoon.harbour.link

import org.bouncycastle.tls.BasicTlsPSKExternal
import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.PRFAlgorithm
import org.bouncycastle.tls.PSKTlsServer
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.TlsPSKExternal
import org.bouncycastle.tls.TlsPSKIdentityManager
import org.bouncycastle.tls.TlsServerProtocol
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.security.SecureRandom
import java.util.Vector

/**
 * A line to Silo's phone app that nobody else on the network can read. Android's own TLS only does this with certificates, and the
 * app uses a key that every copy of it has. So it says nothing of who's calling: that's for Silo's server to say.
 *
 * One thread reads and another writes. The engine is only ever in one's hands at a time, and neither has it while it waits for the network.
 */
class Whisper(private val socket: Socket) {
    private val engine = TlsServerProtocol()
    private val from = socket.getInputStream()
    private val to = socket.getOutputStream()
    private val outward = Any()
    private val chunk = ByteArray(16 * 1024)

    /** Agrees how to go on. Throws if it's anything but the app. */
    init {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = PATIENCE
            engine.accept(Ends())
            send()
            while (!engine.isConnected) if (!hear()) throw IOException("hung up")
            socket.soTimeout = 0
        } catch (e: Exception) { socket.close(); throw e }
    }

    /** Waits for the network. False when they've gone. */
    private fun hear(): Boolean {
        val n = from.read(chunk)
        if (n < 0) return false
        synchronized(engine) { engine.offerInput(chunk, 0, n) }
        send()
        return true
    }

    /** Whatever the engine has to say. In order, even with two threads at it. */
    private fun send() = synchronized(outward) {
        val b = synchronized(engine) { ByteArray(engine.availableOutputBytes).also { if (it.isNotEmpty()) engine.readOutput(it, 0, it.size) } }
        if (b.isNotEmpty()) { to.write(b); to.flush() }
    }

    val input: InputStream = object : InputStream() {
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (true) {
                synchronized(engine) { if (engine.availableInputBytes > 0) return engine.readInput(b, off, len) }
                if (engine.isClosed || !hear()) return -1
            }
        }
    }

    fun write(b: ByteArray) { synchronized(engine) { engine.writeApplicationData(b, 0, b.size) }; send() }

    /** From any thread. Whichever is waiting for the network stops. */
    fun close() { runCatching { socket.close() } }

    private class Ends : PSKTlsServer(BcTlsCrypto(SecureRandom()), object : TlsPSKIdentityManager {
        override fun getHint(): ByteArray? = null
        override fun getPSK(who: ByteArray?): ByteArray = key()
    }) {
        override fun getCipherSuites() = intArrayOf(CipherSuite.TLS_AES_128_GCM_SHA256, CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256)
        override fun getSupportedVersions(): Array<ProtocolVersion> = arrayOf(ProtocolVersion.TLSv13, ProtocolVersion.TLSv12)
        override fun allowCertificateStatus() = false
        override fun getExternalPSK(all: Vector<*>?): TlsPSKExternal = BasicTlsPSKExternal(NAME.toByteArray(), crypto.createSecret(key()), PRFAlgorithm.tls13_hkdf_sha256)
    }

    companion object {
        const val NAME = "silo-cast"
        /** A new one each time: the engine wipes what it's given. */
        fun key() = "silo-cast-v1".toByteArray()
        private const val PATIENCE = 10_000
    }
}
