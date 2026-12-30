package dev.sysmoon.harbour.core

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A lasting pair of keys. The open half is also the name a music server knows this TV by, so it has to be kept. */
class Keys(val secret: ByteArray) {
    init { require(secret.size == 32) { "Not a key" } }
    val open = ByteArray(32).also { X25519.generatePublicKey(secret, 0, it, 0) }
    val name: String get() = text(open)

    companion object {
        fun make() = Keys(ByteArray(32).also { X25519.generatePrivateKey(SecureRandom(), it) })
        fun text(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        fun bytes(text: String): ByteArray = try { Base64.getUrlDecoder().decode(text) } catch (e: IllegalArgumentException) { throw IOException("Not a key") }
    }
}

/**
 * The answering end of a private conversation with a music server: the Noise protocol, in the one shape Sendspin uses,
 * KKpsk2 with X25519, ChaCha20-Poly1305 and SHA-256. Both ends know each other's open key before a word is said.
 * One message is read, one is written, and everything after is sealed.
 */
class Noise(private val me: Keys, private val them: ByteArray, prologue: ByteArray) {
    private var chain = sha(SHAPE.toByteArray())
    /** What was said so far, boiled down. A later handshake on the same line starts from it. */
    var hash = chain
        private set
    private var key = ByteArray(0)
    private var turn = 0L
    private lateinit var theirs: ByteArray

    private class Way(val key: ByteArray) { var turn = 0L }
    private var inward: Way? = null
    private var outward: Way? = null

    init {
        if (them.size != 32) throw IOException("Not a key")
        mix(prologue); mix(them); mix(me.open)
    }

    /** What the server's opening message holds. */
    fun read(message: ByteArray): ByteArray {
        if (message.size < 32 + 16) throw IOException("Too short a greeting")
        theirs = message.copyOf(32)
        mix(theirs); stir(theirs)
        stir(agree(me.secret, theirs)); stir(agree(me.secret, them))
        val sealed = message.copyOfRange(32, message.size)
        return crypt(false, key, turn++, hash, sealed, 0, sealed.size).also { mix(sealed) }
    }

    /** The answer to it, with [shared] stirred in. The line is private from here. */
    fun write(shared: ByteArray, body: ByteArray, mine: Keys = Keys.make()): ByteArray {
        mix(mine.open); stir(mine.open)
        stir(agree(mine.secret, theirs)); stir(agree(mine.secret, them))
        val (next, said, k) = spread(chain, shared, 3)
        chain = next; mix(said); key = k; turn = 0
        val sealed = crypt(true, key, turn++, hash, body, 0, body.size).also(::mix)
        spread(chain, ByteArray(0), 2).let { (first, second) -> inward = Way(first); outward = Way(second) }
        return mine.open + sealed
    }

    fun seal(plain: ByteArray): ByteArray = checkNotNull(outward).let { crypt(true, it.key, it.turn++, NOTHING, plain, 0, plain.size) }
    fun unseal(sealed: ByteArray): ByteArray = checkNotNull(inward).let { crypt(false, it.key, it.turn++, NOTHING, sealed, 0, sealed.size) }

    private fun mix(more: ByteArray) { hash = sha(hash, more) }
    private fun stir(more: ByteArray) { spread(chain, more, 2).let { (next, k) -> chain = next; key = k; turn = 0 } }

    companion object {
        private const val SHAPE = "Noise_KKpsk2_25519_ChaChaPoly_SHA256"
        private val NOTHING = ByteArray(0)

        fun sha(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }

        private fun agree(secret: ByteArray, open: ByteArray) = ByteArray(32).also { if (!X25519.calculateAgreement(secret, 0, open, 0, it, 0)) throw IOException("Not a key") }

        private fun spread(chain: ByteArray, more: ByteArray, count: Int): List<ByteArray> {
            fun mac(key: ByteArray, what: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(what) }
            val seed = mac(chain, more)
            val all = ArrayList<ByteArray>()
            for (i in 1..count) all += mac(seed, (all.lastOrNull() ?: NOTHING) + i.toByte())
            return all
        }

        private fun crypt(seal: Boolean, key: ByteArray, turn: Long, tied: ByteArray, what: ByteArray, from: Int, size: Int): ByteArray {
            val nonce = ByteArray(12); for (i in 0..7) nonce[4 + i] = (turn ushr (8 * i)).toByte()
            val c = ChaCha20Poly1305().apply { init(seal, ParametersWithIV(KeyParameter(key), nonce)); if (tied.isNotEmpty()) processAADBytes(tied, 0, tied.size) }
            try {
                val out = ByteArray(c.getOutputSize(size))
                val n = c.processBytes(what, from, size, out, 0)
                c.doFinal(out, n)
                return out
            } catch (e: InvalidCipherTextException) { throw IOException("That wasn't meant for this TV") } catch (e: IllegalStateException) { throw IOException("Too short a message") }
        }
    }
}
