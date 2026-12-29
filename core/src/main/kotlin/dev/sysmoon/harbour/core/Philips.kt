package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** How a Philips TV looks when there's no game on. It keeps one for HDR and one for everything else, and these are its numbers for them. */
enum class TvLook(val label: String, val plain: Int, val hdr: Int) {
    AI("AI", 23, 24), NATURAL("Natural", 3, 10), CINEMA("Cinema", 5, 11), VIVID("Vivid", 2, 9), PERSONAL("Personal", 1, 13);
    fun of(bright: Boolean) = if (bright) hdr else plain
}

/** What a Philips TV knows Harbour by, and which of its settings are the picture's style and its motion. */
data class TvPass(val id: String, val key: String, val style: Int, val motion: Int) {
    fun save(): String = JSONObject().put("id", id).put("key", key).put("style", style).put("motion", motion).toString()
    companion object {
        fun load(saved: String): TvPass? = runCatching { JSONObject(saved).run { TvPass(getString("id"), getString("key"), getInt("style"), getInt("motion")) } }.getOrNull()
    }
}

/** The TV has been asked to let Harbour in, and is showing a code. */
class Asking(val id: String, val key: String, val at: String)

/** A TV that can be told how to look. None of it is for the main thread. */
interface TvPicture {
    /** This is one of those. */
    fun here(): Boolean
    fun begin(): Asking
    /** They've typed in what it showed. */
    fun grant(a: Asking, code: String): TvPass
    /** One of its styles, for whichever of HDR or not is on the screen now. */
    fun look(style: Int)
    /** Whether the picture that's on now is a game's. */
    fun gaming(): Boolean
}

/**
 * The service a Philips TV has for its phone app, on the TV itself. The TV has a picture for games, and this can put it on and
 * take it off, which nothing in Android does there. Keeps its line open, as a game is waiting.
 */
class Philips(private val base: String = "https://127.0.0.1:1926", private var pass: TvPass? = null) : TvPicture {
    class Refused(why: String) : IOException(why)

    override fun here(): Boolean = runCatching { ask("GET", "/6/system", null).has("name") }.getOrDefault(false)

    override fun begin(): Asking {
        val id = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val may = JSONArray(listOf("read", "write", "control"))
        val o = ask("POST", "/6/pair/request", JSONObject().put("scope", may).put("access", JSONObject().put("scope", may)).put("device", device(id)))
        agreed(o)
        return Asking(id, o.getString("auth_key"), o.get("timestamp").toString())
    }

    override fun grant(a: Asking, code: String): TvPass {
        val sign = Mac.getInstance("HmacSHA1").run { init(SecretKeySpec(Base64.getDecoder().decode(SHARED), "HmacSHA1")); Base64.getEncoder().encodeToString(doFinal((a.at + code).toByteArray())) }
        val auth = JSONObject().put("auth_appId", "1").put("auth_AppId", "1").put("auth_timestamp", a.at.toLongOrNull() ?: a.at).put("auth_signature", sign).put("pin", code)
        pass = TvPass(a.id, a.key, 0, 0)
        val had = runCatching { agreed(ask("POST", "/6/pair/grant", JSONObject().put("auth", auth).put("device", device(a.id)))); ask("GET", "/6/menuitems/settings/structure", null) }.onFailure { pass = null }.getOrThrow()
        val style = node(had, "picture_style")
        val motion = node(had, "motion_style")
        if (style == null || motion == null) { pass = null; throw Refused("This TV's picture can't be changed from here") }
        return TvPass(a.id, a.key, style, motion).also { pass = it }
    }

    override fun look(style: Int) {
        val p = checkNotNull(pass)
        ask("POST", "/6/menuitems/settings/update", JSONObject().put("values", JSONArray().put(JSONObject().put("value", JSONObject().put("Nodeid", p.style).put("data", JSONObject().put("selected_item", style))))))
    }

    /** It doesn't say which style it has, but only a game's leaves its motion settings alone. */
    override fun gaming(): Boolean {
        val p = checkNotNull(pass)
        val o = ask("POST", "/6/menuitems/settings/current", JSONObject().put("nodes", JSONArray().put(JSONObject().put("nodeid", p.motion))))
        return !o.getJSONArray("values").getJSONObject(0).getJSONObject("value").optBoolean("Controllable", true)
    }

    private fun device(id: String) = JSONObject().put("device_name", "Harbour").put("device_os", "Android").put("type", "native").put("id", id).put("app_id", "dev.sysmoon.harbour").put("app_name", "Harbour")
    private fun agreed(o: JSONObject) { val said = o.optString("error_id"); if (said != "SUCCESS") throw Refused(if (said == "CONCURRENT_PAIRING") "The TV is still showing another code. Try again in a minute" else if ("PIN" in said) "That isn't the code" else "The TV said no") }

    private fun node(o: Any?, called: String): Int? = when (o) {
        is JSONObject -> if (o.optString("context") == called && o.has("node_id")) o.getInt("node_id") else o.keys().asSequence().firstNotNullOfOrNull { node(o.get(it), called) }
        is JSONArray -> (0 until o.length()).firstNotNullOfOrNull { node(o.get(it), called) }
        else -> null
    }

    // Digest, as it's called. What the TV challenged last is good for a while, which saves being turned away first each time.
    private var realm = ""
    private var nonce = ""
    private var opaque = ""
    private var count = 0

    @Synchronized private fun ask(method: String, path: String, body: JSONObject?): JSONObject {
        repeat(2) { go ->
            val c = open(method, path)
            pass?.takeIf { nonce.isNotEmpty() }?.let { c.setRequestProperty("Authorization", answer(it, method, path)) }
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val code = c.responseCode
            if (code == 401 && pass != null && go == 0) {
                val said = c.getHeaderField("WWW-Authenticate").orEmpty()
                fun part(k: String) = Regex("\\b$k=\"?([^\",]+)").find(said)?.groupValues?.get(1).orEmpty()
                realm = part("realm"); nonce = part("nonce"); opaque = part("opaque"); count = 0
                c.errorStream?.use { it.readBytes() }
                return@repeat
            }
            if (code >= 400) { c.errorStream?.use { it.readBytes() }; throw Refused("The TV answered $code") }
            // All of it, or the line isn't kept.
            val said = c.inputStream.use { it.readBytes() }.decodeToString()
            return if (said.trimStart().startsWith("{")) JSONObject(said) else JSONObject()
        }
        throw Refused("The TV doesn't know Harbour any more")
    }

    private fun answer(p: TvPass, method: String, path: String): String {
        val n = "%08x".format(++count)
        val ours = "%016x".format(SecureRandom().nextLong())
        val said = md5(md5("${p.id}:$realm:${p.key}") + ":$nonce:$n:$ours:auth:" + md5("$method:$path"))
        return "Digest username=\"${p.id}\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$path\", response=\"$said\", qop=auth, nc=$n, cnonce=\"$ours\"" + if (opaque.isEmpty()) "" else ", opaque=\"$opaque\""
    }

    private fun open(method: String, path: String): HttpURLConnection {
        val c = URL(base + path).openConnection() as HttpURLConnection
        // It's this TV and nowhere else, and it signs for itself.
        if (c is HttpsURLConnection) { c.sslSocketFactory = OWN; c.setHostnameVerifier { name, _ -> name == "127.0.0.1" } }
        c.requestMethod = method
        c.connectTimeout = 1_000
        c.readTimeout = 4_000
        return c
    }

    companion object {
        /** A game's, without HDR and with. */
        fun game(bright: Boolean) = if (bright) 12 else 6
        /** Every app for these TVs signs with the same one, and Home Assistant's own library for them has it for all to read. */
        private const val SHARED = "ZmVay1EQVFOaZhwQ4Kv81ypLAZNczV9sG4KkseXWn1NEk6cXmPKO/MCa9sryslvLCFMnNe4Z4CPXzToowvhHvA=="
        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        private val OWN by lazy {
            val any = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            }
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(any), SecureRandom()) }.socketFactory
        }
    }
}
