package dev.sysmoon.harbour.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher

/** What a TV's network debugging knows Harbour by, once somebody has said yes to it on the screen. */
class AdbKey(private val pair: KeyPair) {
    /** Signs what the TV sent, which it treats as if it had been summed up already. */
    fun sign(token: ByteArray): ByteArray = Cipher.getInstance("RSA/ECB/PKCS1Padding").run { init(Cipher.ENCRYPT_MODE, pair.private); doFinal(SUM + token) }

    /** As Android wants it: the numbers backwards, with two more that save it some arithmetic. */
    val public: String get() {
        val n = (pair.public as RSAPublicKey).modulus
        val word = BigInteger.ONE.shiftLeft(32)
        val b = ByteBuffer.allocate(12 + 2 * SIZE).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(SIZE / 4).putInt(word.subtract(n.mod(word).modInverse(word)).toInt())
        b.put(backwards(n)).put(backwards(BigInteger.ONE.shiftLeft(SIZE * 16).mod(n))).putInt((pair.public as RSAPublicKey).publicExponent.toInt())
        return Base64.getEncoder().encodeToString(b.array()) + " harbour@this-tv"
    }
    private fun backwards(n: BigInteger) = n.toByteArray().reversedArray().copyOf(SIZE)

    fun save(): String = Base64.getEncoder().encodeToString(pair.private.encoded)

    companion object {
        private const val SIZE = 256
        /** What goes before a SHA-1 sum that's signed. */
        private val SUM = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
        /** Takes a second or so on a TV. */
        fun make() = AdbKey(KeyPairGenerator.getInstance("RSA").run { initialize(SIZE * 8); generateKeyPair() })
        fun load(saved: String): AdbKey? = runCatching {
            val f = KeyFactory.getInstance("RSA")
            val k = f.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(saved.trim()))) as RSAPrivateKey
            // Android doesn't say what the public half is of one it has read back. It's always the usual.
            AdbKey(KeyPair(f.generatePublic(RSAPublicKeySpec(k.modulus, (k as? RSAPrivateCrtKey)?.publicExponent ?: RSAKeyGenParameterSpec.F4)), k))
        }.getOrNull()
    }
}

/** The TV's own command line, by way of its network debugging. Only ever this TV's. Not on the main thread. */
class Adb(private val key: AdbKey, private val port: Int = 5555) {
    /** Nobody has said yes to Harbour on this TV. */
    class NotAllowed : IOException("Nobody has said yes to it")

    /** Runs [command] and gives what it said. With [patience], in milliseconds, the TV asks whoever is there if that's all right, and without it's only done if it's been said before. */
    fun run(command: String, patience: Int = 0): String = Socket().use { s ->
        s.tcpNoDelay = true
        s.connect(InetSocketAddress("127.0.0.1", port), 1_000)
        s.soTimeout = 3_000
        val from = DataInputStream(s.getInputStream())
        val to = s.getOutputStream()
        fun send(what: Int, a: Int, b: Int, with: ByteArray) = to.run {
            write(ByteBuffer.allocate(24 + with.size).order(ByteOrder.LITTLE_ENDIAN).putInt(what).putInt(a).putInt(b).putInt(with.size).putInt(with.sumOf { it.toInt() and 255 }).putInt(what.inv()).put(with).array())
            flush()
        }
        send(CNXN, 0x01000000, 4096, "host::\u0000".toByteArray())
        val said = ByteArrayOutputStream()
        var tries = 0
        while (true) {
            val h = ByteBuffer.wrap(ByteArray(24).also(from::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val what = h.getInt()
            val a = h.getInt()
            h.getInt()
            val size = h.getInt()
            if (size !in 0..MOST) throw IOException("That isn't a TV's debugging")
            val with = ByteArray(size).also(from::readFully)
            when (what) {
                AUTH -> when (tries++) {
                    0 -> send(AUTH, SIGNED, 0, key.sign(with))
                    1 -> { if (patience == 0) throw NotAllowed(); send(AUTH, PUBLIC, 0, (key.public + "\u0000").toByteArray()); s.soTimeout = patience }
                    else -> throw NotAllowed()
                }
                CNXN -> { s.soTimeout = 3_000; send(OPEN, 1, 0, "shell:$command\u0000".toByteArray()) }
                WRTE -> { said.write(with); send(OKAY, 1, a, ByteArray(0)) }
                CLSE -> return said.toString("UTF-8").trim()
            }
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private companion object {
        const val CNXN = 0x4e584e43
        const val AUTH = 0x48545541
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val WRTE = 0x45545257
        const val CLSE = 0x45534c43
        const val SIGNED = 2
        const val PUBLIC = 3
        const val MOST = 1 shl 20
    }
}

/** The list a Shield keeps of the apps its TV should go into game mode for. */
object GameList {
    const val NAME = "allm_enable_apps"
    fun has(list: String, app: String) = app in list.split(',')
    /** The list with [app] on it, or off it. The rest is as it was. */
    fun with(list: String, app: String, on: Boolean): String = (list.split(',').filter { it.isNotEmpty() && it != app } + listOfNotNull(app.takeIf { on })).joinToString(",")
    /** Null if there's something in it that isn't an app's name: it goes on a command line. */
    fun command(list: String): String? = if (!Regex("[A-Za-z0-9._,]*").matches(list)) null else if (list.isEmpty()) "settings delete system $NAME" else "settings put system $NAME $list"
}
