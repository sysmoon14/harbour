package dev.sysmoon.harbour.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * What this TV shows a gaming PC to be let in: a key only it has, and a certificate it signed itself. The PC remembers the
 * certificate when the two are paired, so it has to last, and to be kept.
 */
class Passport(val key: PrivateKey, val cert: X509Certificate) {
    /** How it's sent, and how it's written down. */
    val pem: String get() = pem(cert)

    fun sign(what: ByteArray): ByteArray = Signature.getInstance("SHA256withRSA").run { initSign(key); update(what); sign() }

    fun save(): String = Base64.getEncoder().encodeToString(key.encoded) + "\n" + Base64.getEncoder().encodeToString(cert.encoded)

    /**
     * Shows this to a gaming PC, and takes no other certificate than [only] from it, or with [anyone] whatever it has. New each
     * time: one that remembers the last visit tries to pick up from it, and Sunshine won't have that.
     */
    internal fun tls(only: X509Certificate?, anyone: Boolean = false): SSLContext {
        val ours = object : X509ExtendedKeyManager() {
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, s: Socket?) = "tv"
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf("tv")
            override fun getCertificateChain(alias: String?) = arrayOf(cert)
            override fun getPrivateKey(alias: String?): PrivateKey = key
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, s: Socket?): String? = null
        }
        val them = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) {
                if (!anyone && (only == null || chain?.firstOrNull() != only)) throw CertificateException("A different certificate")
            }
        }
        // One it doesn't know is worse than none: before the two are paired there's nothing to show.
        return SSLContext.getInstance("TLS").apply { init(if (anyone) null else arrayOf(ours), arrayOf(them), SecureRandom()) }
    }

    companion object {
        fun load(saved: String): Passport? = runCatching {
            val (k, c) = saved.trim().lines().map(Base64.getDecoder()::decode)
            Passport(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(k)), cert(c))
        }.getOrNull()

        fun cert(der: ByteArray) = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        fun pem(cert: X509Certificate) = "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(cert.encoded) + "\n-----END CERTIFICATE-----\n"

        /** Takes a second or so on a TV. */
        fun make(now: Date = Date()): Passport {
            val pair = KeyPairGenerator.getInstance("RSA").run { initialize(2048, SecureRandom()); generateKeyPair() }
            // SHA-256 with RSA
            val how = seq(tlv(6, 0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x0B), tlv(5))
            // The name Moonlight gives its own. It's the certificate the PC goes by, not this.
            val who = seq(tlv(0x31, seq(tlv(6, 0x55, 0x04, 0x03), tlv(12, "NVIDIA GameStream Client".toByteArray()))))
            val from = Date(now.time - 24 * HOUR)
            val body = seq(
                tlv(0xA0, tlv(2, 2)),
                tlv(2, BigInteger(63, SecureRandom()).setBit(62).toByteArray()),
                how, who, seq(time(from), time(Date(from.time + 20 * 365 * 24 * HOUR))), who,
                pair.public.encoded,
            )
            val signed = Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(body); sign() }
            return Passport(pair.private, cert(seq(body, how, tlv(3, byteArrayOf(0) + signed))))
        }

        private const val HOUR = 3_600_000L

        private fun time(at: Date) = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(at).let {
            // Written the short way until 2050, which is the rule.
            if (it < "2050") tlv(0x17, it.drop(2).toByteArray()) else tlv(0x18, it.toByteArray())
        }

        private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0), ByteArray::plus))
        private fun tlv(tag: Int, vararg bytes: Int) = tlv(tag, ByteArray(bytes.size) { bytes[it].toByte() })
        private fun tlv(tag: Int, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
            write(tag)
            when {
                body.size < 0x80 -> write(body.size)
                body.size < 0x100 -> { write(0x81); write(body.size) }
                else -> { write(0x82); write(body.size shr 8); write(body.size and 0xFF) }
            }
            write(body)
        }.toByteArray()
    }
}
