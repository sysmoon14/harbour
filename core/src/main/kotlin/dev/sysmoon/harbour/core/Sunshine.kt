package dev.sysmoon.harbour.core

import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** A gaming PC, as Harbour remembers it. [cert] is empty until the two are paired. */
data class GamingPc(val id: String, val name: String, val address: String, val mac: String = "", val cert: String = "", val port: Int = 47989, val secure: Int = 47984) {
    val paired get() = cert.isNotEmpty()

    fun save(): String = JSONObject().put("id", id).put("name", name).put("address", address).put("mac", mac).put("cert", cert).put("port", port).put("secure", secure).toString()

    companion object {
        fun load(saved: String): GamingPc? = runCatching {
            JSONObject(saved).run { GamingPc(getString("id"), getString("name"), getString("address"), optString("mac"), optString("cert"), optInt("port", 47989), optInt("secure", 47984)) }
        }.getOrNull()
    }
}

/** What the PC says of itself. [game] is the one it has running, or nought. [knows] is whether it can say more about its games than their names, as Rubylight can, and [plain] whether it can be asked for [HowToPlay.plain]. */
data class PcInfo(val id: String, val name: String, val mac: String, val paired: Boolean, val game: Int, val version: String, val gfe: String, val codecs: Int, val secure: Int, val knows: Boolean = false, val plain: Boolean = false)

/**
 * A game the PC can stream. From [uuid] on, only Rubylight says: its own id for it, where it's from and what it is there
 * ("steam:570"), a mark that changes when its box does (null when it has none), when it was last played, in seconds, and for
 * how many minutes in all. [here] is false for one that has been taken off the PC.
 */
data class PcGame(val id: Int, val name: String, val hdr: Boolean = false, val uuid: String = "", val from: String = "", val box: String? = "", val played: Long = 0, val minutes: Int = 0, val here: Boolean = true) {
    /** What it's remembered by. Rubylight gives a game another [id] along with another box. */
    val key get() = uuid.ifEmpty { "$id" }
}

/**
 * How a game is to look and sound here. [sound] is Moonlight's: which speakers, and how many. [pads] is how many controllers
 * there are to begin with. [plain] is HDR without what's said of each picture on top, for a TV that has no use for it: some
 * chips act on it all the same, and get it wrong.
 */
data class HowToPlay(val width: Int, val height: Int, val fps: Int, val hdr: Boolean, val sound: Int, val pads: Int, val plain: Boolean = false)

/** What the stream needs that was agreed when the game began. */
class Agreed(val key: ByteArray, val keyId: Int, val url: String) {
    val iv: ByteArray get() = ByteBuffer.allocate(16).putInt(keyId).array()
}

/** The PC answered, and said no. */
class PcSaysNo(val code: Int, message: String) : IOException(message)

/** It doesn't know this TV, or isn't the PC it was: they need pairing again. */
class NotPaired : IOException("Not paired")

class WrongPin : IOException("Wrong PIN")

/** What came back over the line: [tag] is the mark it was given, so that it can be asked whether it's still that. */
internal class Answer(val code: Int, val body: ByteArray, val tag: String, val stays: Boolean) {
    companion object {
        /** Without a length it's over when they hang up. */
        fun hear(from: InputStream, most: Int): Answer {
            val code = line(from).split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("No answer")
            var size = -1; var tag = ""; var stays = true
            while (true) {
                val l = line(from)
                if (l.isEmpty()) break
                val said = l.substringAfter(':').trim()
                when (l.substringBefore(':').lowercase()) { "content-length" -> size = said.toIntOrNull() ?: -1; "etag" -> tag = said.trim('"'); "connection" -> stays = !said.equals("close", true) }
            }
            if (size > most) throw IOException("Too much")
            return Answer(code, if (code == 304) ByteArray(0) else if (size < 0) from.readBytes() else ByteArray(size).also { DataInputStream(from).readFully(it) }, tag, stays && (size >= 0 || code == 304))
        }

        private fun line(from: InputStream): String {
            val b = StringBuilder()
            while (true) when (val c = from.read()) { -1 -> throw IOException("Hung up"); 10 -> return b.trimEnd().toString(); else -> if (b.length < 8000) b.append(c.toChar()) }
        }
    }
}

/** What can be asked of a gaming PC once it knows this TV. [Sunshine] is what does it, and in a test something can stand in for it. */
interface GameHost {
    fun info(wait: Int = 3000): PcInfo
    /** [knows] is what it said of itself. */
    fun games(knows: Boolean = false): List<PcGame>
    fun poster(id: Int): ByteArray?
    fun start(game: PcGame, running: Boolean, wish: HowToPlay, extra: String = ""): Agreed
    fun quit()
    fun pair(pin: String, name: String): GamingPc
    fun hangUp()
}

/**
 * A gaming PC with Sunshine on it, or Rubylight, which speak the language NVIDIA's own streaming did. This is all of that but the stream:
 * what's there to play, starting and stopping it, and being let in to begin with. Everything here waits for the PC, so not on
 * the main thread.
 */
class Sunshine(private val me: Passport, val pc: GamingPc) : GameHost {
    private val theirs = if (pc.paired) runCatching { Passport.cert(Base64.getDecoder().decode(pc.cert)) }.getOrNull() else null
    @Volatile private var open: Socket? = null

    override fun info(wait: Int): PcInfo {
        if (theirs != null) try {
            return read(ask("serverinfo", wait = wait))
        } catch (e: PcSaysNo) {
            if (e.code != 401) throw e
            throw NotPaired()
        }
        return read(ask("serverinfo", secure = false, wait = wait))
    }

    override fun games(knows: Boolean): List<PcGame> = (if (knows) runCatching { PcGames.read(String(bytes("api/native/v1/library"))) }.onFailure { if (it is NotPaired) throw it }.getOrNull() else null) ?: listed()

    private fun listed() = tags(ask("applist"), "App").mapNotNull { app ->
        PcGame(tag(app, "ID")?.toIntOrNull() ?: return@mapNotNull null, tag(app, "AppTitle") ?: return@mapNotNull null, tag(app, "IsHdrSupported") == "1")
    }

    /** Its box, tall as they are in a shop. */
    override fun poster(id: Int): ByteArray? = runCatching { bytes("appasset", listOf("appid" to "$id", "AssetType" to "2", "AssetIdx" to "0")) }.getOrNull()?.takeIf { it.size > 8 }

    /** Starts [game], or goes back to it if [running]. [extra] is what the streaming half wants to add. */
    override fun start(game: PcGame, running: Boolean, wish: HowToPlay, extra: String): Agreed {
        val key = random(16); val keyId = SecureRandom().nextInt()
        val pads = "${(1 shl wish.pads.coerceIn(0, 16)) - 1}"
        val answer = ask(if (running) "resume" else "launch", listOf(
            "appid" to "${game.id}", "mode" to "${wish.width}x${wish.height}x${wish.fps}", "additionalStates" to "1", "sops" to "0", "rikey" to hex(key), "rikeyid" to "$keyId",
        ) + (if (game.uuid.isEmpty()) emptyList() else listOf("appuuid" to game.uuid)) + light(wish)
            + listOf("localAudioPlayMode" to "0", "surroundAudioInfo" to "${wish.sound}", "remoteControllersBitmap" to pads, "gcmap" to pads, "gcpersist" to "0"), extra, wait = SLOW)
        if ((tag(answer, if (running) "resume" else "gamesession") ?: "0") == "0") throw PcSaysNo(0, "")
        return Agreed(key, keyId, tag(answer, "sessionUrl0").orEmpty())
    }

    /** Closes whatever is running. It isn't always allowed to, and says it has all the same, so it's asked again. */
    override fun quit() {
        if (tag(ask("cancel", wait = SLOW), "cancel") == "0" || info().game != 0) throw PcSaysNo(599, "")
    }

    /**
     * Pairs with it. The PC asks whoever is sitting there for [pin], and until they've typed it this waits. Both ends then prove
     * they know it without saying it, so nothing between them can pretend to be either.
     */
    override fun pair(pin: String, name: String): GamingPc {
        val salt = random(16)
        val key = sha(salt + pin.toByteArray()).copyOf(16)
        fun step(vararg more: Pair<String, String>, wait: Int = SLOW): String {
            val answer = ask("pair", listOf("devicename" to name, "updateState" to "1") + more, secure = false, wait = wait)
            if (tag(answer, "paired") != "1") throw PcSaysNo(0, "")
            return answer
        }
        val first = step("phrase" to "getservercert", "salt" to hex(salt), "clientcert" to hex(me.pem.toByteArray()), wait = A_WHILE)
        val sent = tag(first, "plaincert") ?: throw PcSaysNo(0, "It's already pairing with something")
        val cert = runCatching { Passport.cert(unhex(sent)) }.getOrElse { throw IOException("That isn't a certificate", it) }

        val ours = random(16)
        val answer = aes(Cipher.DECRYPT_MODE, key, unhex(tag(step("clientchallenge" to hex(aes(Cipher.ENCRYPT_MODE, key, ours))), "challengeresponse").orEmpty()))
        if (answer.size < 48) throw WrongPin()
        val claimed = answer.copyOf(32); val challenge = answer.copyOfRange(32, 48)

        val secret = random(16)
        val reply = step("serverchallengeresp" to hex(aes(Cipher.ENCRYPT_MODE, key, sha(challenge + me.cert.signature + secret))))
        val proof = unhex(tag(reply, "pairingsecret").orEmpty())
        if (proof.size <= 16) throw PcSaysNo(0, "")
        val theirSecret = proof.copyOf(16)
        if (!Signature.getInstance("SHA256withRSA").run { initVerify(cert.publicKey); update(theirSecret); verify(proof.copyOfRange(16, proof.size)) }) throw NotPaired()
        val last = "clientpairingsecret" to hex(secret + me.sign(secret))
        if (!sha(ours + cert.signature + theirSecret).contentEquals(claimed)) {
            // It won't agree to this, but until it has been asked it's still in the middle of this go, and wouldn't start another.
            runCatching { step(last) }
            throw WrongPin()
        }
        step(last)
        val now = pc.copy(cert = Base64.getEncoder().encodeToString(cert.encoded))
        val safe = Sunshine(me, now)
        if (tag(safe.ask("pair", listOf("devicename" to name, "updateState" to "1", "phrase" to "pairchallenge")), "paired") != "1") throw NotPaired()
        // Only now does it say what wakes it.
        val i = safe.info(SLOW)
        return now.copy(id = i.id, name = i.name, mac = i.mac, secure = i.secure)
    }

    /** Stops waiting for whatever it's waiting for. */
    override fun hangUp() { runCatching { open?.close() } }

    private fun read(x: String) = PcInfo(tag(x, "uniqueid").orEmpty(), tag(x, "hostname").orEmpty().ifEmpty { "PC" }, tag(x, "mac")?.takeIf { it.any { c -> c in "123456789abcdefABCDEF" } }.orEmpty(),
        tag(x, "PairStatus") == "1", tag(x, "currentgame")?.toIntOrNull()?.takeIf { tag(x, "state")?.endsWith("_SERVER_BUSY") == true } ?: 0,
        tag(x, "appversion").orEmpty(), tag(x, "GfeVersion").orEmpty(), tag(x, "ServerCodecModeSupport")?.toLongOrNull()?.toInt() ?: 0, tag(x, "HttpsPort")?.toIntOrNull() ?: 47984, (tag(x, "NativeApiVersion")?.toIntOrNull() ?: 0) > 0, tag(x, "HdrDynamicControl") == "1")

    private fun ask(what: String, with: List<Pair<String, String>> = emptyList(), extra: String = "", secure: Boolean = true, wait: Int = USUAL): String {
        val x = String(bytes(what, with, extra, secure, wait))
        val code = Regex("<root[^>]*status_code=\"(-?\\d+)\"").find(x)?.groupValues?.get(1)?.toIntOrNull() ?: throw IOException("That isn't a gaming PC")
        if (code != 200) {
            if (code == 401) throw NotPaired()
            throw PcSaysNo(code, plain(Regex("status_message=\"([^\"]*)\"").find(x)?.groupValues?.get(1).orEmpty()))
        }
        return x
    }

    private fun bytes(what: String, with: List<Pair<String, String>> = emptyList(), extra: String = "", secure: Boolean = true, wait: Int = USUAL): ByteArray {
        val query = (listOf("uniqueid" to "0123456789ABCDEF", "uuid" to "${UUID.randomUUID()}") + with).joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") } + extra
        val plain = Socket(Proxy.NO_PROXY)
        open = plain
        try {
            plain.soTimeout = wait
            plain.connect(InetSocketAddress(pc.address, if (secure) pc.secure else pc.port), minOf(wait, 5000))
            val s = if (!secure) plain else (me.tls(theirs).socketFactory.createSocket(plain, pc.address, pc.secure, true) as SSLSocket).apply { startHandshake() }
            // Its own few lines rather than Android's, which asks again by itself when it isn't answered. Some of these can only be asked once.
            s.getOutputStream().run { write("GET /$what?$query HTTP/1.1\r\nHost: ${if (':' in pc.address) "[${pc.address}]" else pc.address}\r\nAccept: */*\r\n\r\n".toByteArray()); flush() }
            val a = Answer.hear(s.getInputStream().buffered(), MOST)
            if (a.code == 401) throw NotPaired()
            if (a.code != 200) throw PcSaysNo(a.code, "")
            return a.body
        } catch (e: SSLException) {
            throw if (stranger(e)) NotPaired() else e
        } finally {
            open = null
            runCatching { plain.close() }
        }
    }

    companion object {
        /** Where they usually are, and where Rubylight's guide puts one that has something else beside it. */
        val PORTS = listOf(47989, 48123)
        private const val QUICK = 3000
        private const val USUAL = 8000
        /** Bigger than any picture of a box. */
        private const val MOST = 32 shl 20
        /** Starting a game can mean starting a good deal else first. */
        private const val SLOW = 60_000
        /** Finding the PC's screen, and somewhere to type. */
        private const val A_WHILE = 180_000

        /** Its certificate isn't the one it had, or ours isn't one it knows. Android and Java don't put that the same way. */
        internal fun stranger(e: SSLException) = generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException || it.message.orEmpty().let { m -> m.contains("certificate", true) || m.contains("unknown_ca", true) } }

        /** What's asked for when it's to be HDR. Only Rubylight knows the last of them, and only some of those, so it has to have said so first. */
        internal fun light(wish: HowToPlay) = if (!wish.hdr) emptyList() else listOf("hdrMode" to "1", "clientHdrCapVersion" to "0", "clientHdrCapSupportedFlagsInUint32" to "0", "clientHdrCapMetaDataId" to "NV_STATIC_METADATA_TYPE_1", "clientHdrCapDisplayData" to "0x0x0x0x0x0x0x0x0x0x0") +
            if (wish.plain) listOf("rlHdrDynamic" to "0") else emptyList()

        fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
        internal fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
        internal fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        internal fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        internal fun aes(mode: Int, key: ByteArray, b: ByteArray): ByteArray = Cipher.getInstance("AES/ECB/NoPadding").run { init(mode, SecretKeySpec(key, "AES")); doFinal(b.copyOf((b.size + 15) / 16 * 16)) }
        internal fun tag(x: String, name: String) = tags(x, name).firstOrNull()?.let(::plain)?.trim()?.ifEmpty { null }
        internal fun tags(x: String, name: String) = Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).findAll(x).map { it.groupValues[1] }.toList()
        private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-z]+);")
        internal fun plain(s: String) = ENTITY.replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") -> String(Character.toChars(e.drop(2).toInt(16)))
                e.startsWith("#") -> String(Character.toChars(e.drop(1).toInt()))
                else -> mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")[e] ?: m.value
            }
        }

        /** Whether anything at [address] has the door open that a gaming PC would. */
        fun knock(address: String, port: Int, wait: Int = 400) = runCatching { Socket(Proxy.NO_PROXY).use { it.connect(InetSocketAddress(address, port), wait) } }.isSuccess
    }
}
