package dev.sysmoon.harbour.link

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.tv.net.Detour
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.net.Shut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URI

/**
 * How live TV leaves the house, if that isn't straight from this TV: through the VPN in Harbour channels, the container in ../channels.
 * Only what's between this TV and its provider goes that way. If it isn't there, live TV isn't either, rather than going without it.
 *
 * A TV that has its channels from Silo gets the rest of what there is to know about them from the same place, whether or not there's a VPN in it.
 */
object Way {
    /** Where Harbour channels is, or empty. */
    val url: String get() = Hub.prefs.getString(URL, "").orEmpty()
    /** Live TV goes by its VPN. Otherwise it's only there to be asked things. */
    val on get() = url.isNotEmpty() && !Hub.prefs.getBoolean(ONLY, false)
    private val pass get() = Hub.prefs.getString(PASS, "").orEmpty()

    private val detour = Detour { val u = url.ifEmpty { throw Shut("No VPN is set up here") }; Detour.Door(URI(u).host, URI(u).port, pass) }
    /** What to ask a provider with. Null is as ever. */
    val round: OkHttpClient? get() = if (on) detour.http else null
    /** For a TV with Silo's channels, to ask about them. */
    val link: FarTv.Link? get() = if (url.isEmpty()) null else FarTv.Link(url, pass, on)
    /** Harbour channels has said that a stream is only to be gone to by its VPN. It has been turned on since this TV first heard of it, and from now on nothing goes without. */
    fun needed() { if (url.isNotEmpty() && !on) Hub.prefs.edit().putBoolean(ONLY, false).commit() }

    /** What somebody typed, as it's asked. */
    fun address(typed: String): String {
        val u = typed.trim().substringBefore('#').let { if ("://" in it) it else "http://$it" }
        val uri = runCatching { URI(u) }.getOrNull()?.takeIf { !it.host.isNullOrEmpty() }
        requireNotNull(uri) { "that isn\u2019t an address" }
        // It isn't a page that's wanted from it, and what stands in front of pages would only be in the way.
        require(uri.scheme == "http") { "use the server\u2019s own address on your network, starting with http" }
        return "http://${uri.host}:${if (uri.port > 0) uri.port else PORT}"
    }

    /** Has Harbour channels at [typed] let this TV in, which needs the [pin] of its page, and goes that way from then on. With [only], it's to ask about channels, whether or not it has a VPN. */
    suspend fun begin(typed: String, pin: String, only: Boolean = false) = withContext(Dispatchers.IO) {
        val base = address(typed)
        val key = try { Net.json("$base/api/unlock", body = JSONObject().put("pin", pin.trim())).getString("key") } catch (e: Exception) {
            throw IllegalArgumentException(when ((e as? HttpFailure)?.code) {
                401 -> "That isn\u2019t the PIN for Harbour channels. It\u2019s the one its own page asks for."
                429 -> "It has had too many wrong PINs. Wait a minute, then try again."
                else -> "Harbour channels didn\u2019t answer there"
            })
        }
        val given = try { JSONObject(Net.text("$base/api/welcome", mapOf("X-Key" to key), JSONObject().put("name", ThisTv.name).put("channels", only), why = true)).getString("pass") } catch (e: HttpFailure) {
            val said = runCatching { JSONObject(e.said).getString("error") }.getOrDefault("")
            throw IllegalArgumentException(if (said.isEmpty() || "nknown" in said) "Update the Harbour channels container first" else said)
        } catch (e: Exception) { throw IllegalArgumentException("Update the Harbour channels container first") }
        val was = Hub.prefs.edit().putString(PASS, given).putString(URL, base)
        val how = if (only) asked(base, given) else null
        if (how?.tells == false) { runCatching { Net.json("$base/api/way/leave", mapOf("X-Tv" to given), JSONObject()) }; throw IllegalArgumentException("Update the Harbour channels container first") }
        leave()
        was.putBoolean(ONLY, how != null && !how.on).commit()
        changed()
    }

    /** Back to going straight there. */
    suspend fun stop() = withContext(Dispatchers.IO) { leave(); Hub.prefs.edit().remove(URL).remove(PASS).remove(ONLY).commit(); changed() }

    /** So that it isn't still listed there. If nobody answers it can be removed there by hand. */
    private fun leave() { if (url.isNotEmpty()) runCatching { Net.json("$url/api/way/leave", mapOf("X-Tv" to pass), JSONObject()) } }

    private fun changed() { detour.http.connectionPool.evictAll(); Hub.main.post { Hub.live.asked?.invoke(LiveLink.AGAIN, "") } }

    /** How it's going: whether it's [up], where it comes out, and what's wrong if anything is. On a worker. */
    class Standing(val up: Boolean, val place: String, val trouble: String, /** It has a VPN, and that's turned on. */ val on: Boolean = false, /** It can say what Silo can't. An older one can't. */ val tells: Boolean = true)
    fun look(): Standing = try { asked(url, pass) } catch (e: Exception) { Standing(false, "", if ((e as? HttpFailure)?.code == 401) "Harbour channels has removed this TV. Stop using it here, then enter its PIN again" else "Harbour channels isn\u2019t answering") }

    private fun asked(url: String, pass: String): Standing {
        val o = Net.json("$url/api/way", mapOf("X-Tv" to pass))
        val said = if (o.isNull("trouble")) "" else o.optString("trouble")
        val on = o.optBoolean("on")
        val tells = o.optBoolean("tv")
        return if (o.optBoolean("up")) Standing(true, o.optString("place"), "", on, tells)
            else Standing(false, "", if (on) said.ifEmpty { "The VPN is connecting" } else if (Way.on) "The VPN is turned off in Harbour channels" else "", on, tells)
    }

    /** Fetches [url] into [to]. False if it's bigger than [most]. */
    fun download(url: String, to: File, most: Long): Boolean = detour.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw HttpFailure(r.code, "${r.request.url.host} answered ${r.code}")
        val from = checkNotNull(r.body).source()
        if (from.request(most + 1)) return false
        val part = File.createTempFile("part", null, to.parentFile)
        try { part.writeBytes(from.readByteArray()); part.renameTo(to) } finally { part.delete() }
    }

    private const val PORT = 8771
    private const val URL = "way.url"
    private const val PASS = "way.pass"
    /** There was no VPN in it to go by. */
    private const val ONLY = "way.only"
}
