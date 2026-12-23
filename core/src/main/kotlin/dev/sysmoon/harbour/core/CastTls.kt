package dev.sysmoon.harbour.core

import org.bouncycastle.tls.BasicTlsPSKExternal
import org.bouncycastle.tls.BasicTlsPSKIdentity
import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.PRFAlgorithm
import org.bouncycastle.tls.PSKTlsClient
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.TlsClientProtocol
import org.bouncycastle.tls.TlsPSKExternal
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Vector

/**
 * The encrypted socket Silo's remote control listens on. Silo uses one published
 * key for every install, so this hides the traffic but proves nothing; the proof
 * is the profile approval, which Silo's server checks.
 */
class CastSocket private constructor(private val socket: Socket, private val tls: TlsClientProtocol) : Closeable {
    val link = CastLink(tls.inputStream, tls.outputStream)

    override fun close() {
        runCatching { tls.close() }
        runCatching { socket.close() }
    }

    companion object {
        private val SUITES = intArrayOf(CipherSuite.TLS_AES_128_GCM_SHA256, CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256)
        private fun key() = "silo-cast-v1".toByteArray()
        private fun name() = "silo-cast".toByteArray()

        fun open(host: String, port: Int, readTimeoutMs: Int = 30_000): CastSocket {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), 4_000)
                socket.soTimeout = readTimeoutMs
                socket.tcpNoDelay = true
                val crypto = BcTlsCrypto(SecureRandom())
                val tls = TlsClientProtocol(socket.getInputStream(), socket.getOutputStream())
                tls.connect(object : PSKTlsClient(crypto, BasicTlsPSKIdentity(name(), key())) {
                    override fun getSupportedCipherSuites() = SUITES
                    override fun getSupportedVersions(): Array<ProtocolVersion> = arrayOf(ProtocolVersion.TLSv13, ProtocolVersion.TLSv12)
                    override fun getExternalPSKs() = Vector<TlsPSKExternal>().apply {
                        add(BasicTlsPSKExternal(name(), crypto.createSecret(key()), PRFAlgorithm.tls13_hkdf_sha256))
                    }
                })
                return CastSocket(socket, tls)
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }
    }
}
