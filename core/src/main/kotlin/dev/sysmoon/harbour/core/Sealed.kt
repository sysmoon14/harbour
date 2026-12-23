package dev.sysmoon.harbour.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Messages between two TVs that share a one-time key. Each is encrypted, and
 * tied to its sender and its place in the conversation, so none can be read,
 * changed, replayed or sent back.
 */
class Sealed(input: InputStream, output: OutputStream, key: String, private val caller: Boolean) {
    private val from = DataInputStream(input)
    private val to = DataOutputStream(output)
    private val secret = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(("harbour-copy:" + key).toByteArray()), "AES")
    private var sent = 0
    private var heard = 0

    init { require(key.length >= 32) { "The one-time key is too short" } }

    fun send(message: String) {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val body = cipher(Cipher.ENCRYPT_MODE, nonce, caller, sent++).doFinal(message.toByteArray())
        to.writeInt(body.size)
        to.write(nonce)
        to.write(body)
        to.flush()
    }

    fun receive(): String {
        val size = from.readInt()
        if (size !in 16..MOST) throw IOException("That wasn't another Harbour")
        val nonce = ByteArray(12).also(from::readFully)
        val body = ByteArray(size).also(from::readFully)
        return try {
            String(cipher(Cipher.DECRYPT_MODE, nonce, !caller, heard++).doFinal(body))
        } catch (e: java.security.GeneralSecurityException) {
            throw IOException("The keys don't match")
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray, byCaller: Boolean, place: Int) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, secret, GCMParameterSpec(128, nonce))
        updateAAD("${if (byCaller) "caller" else "answer"}:$place".toByteArray())
    }

    private companion object { const val MOST = 256 * 1024 }
}
