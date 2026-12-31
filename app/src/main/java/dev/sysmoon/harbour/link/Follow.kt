package dev.sysmoon.harbour.link

import android.os.Build
import android.provider.Settings
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.setup.SetupServer
import dev.sysmoon.harbour.tv.Backup
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.adopt
import dev.sysmoon.harbour.tv.export
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Two TVs with the same live TV. One of them follows the other: every quarter of an hour it asks what is set up there, and if
 * that has changed it does the same here. The other only answers, and only those it has let in.
 */
object Follow {
    /** A TV that follows this one. [id] is made from what it was given to say who it is, which isn't kept. */
    class Follower(val id: String, val name: String)

    /** What this TV calls itself: the name in its own settings. */
    val name: String get() = runCatching { Settings.Global.getString(Hub.app.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // The one that's followed.

    val followers: List<Follower> get() = runCatching { JSONArray(Hub.prefs.getString(FOLLOWERS, "[]")).let { a -> List(a.length()) { i -> a.getJSONObject(i).let { Follower(it.getString("id"), it.getString("name")) } } } }.getOrDefault(emptyList())

    /** Lets a TV in, and gives what it has to say from now on. */
    @Synchronized fun welcome(name: String): String {
        val token = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        save(followers + Follower(hash(token), name.take(60)))
        return token
    }
    @Synchronized fun dismiss(id: String) = save(followers.filter { it.id != id })
    fun knows(token: String) = token.isNotEmpty() && hash(token).let { h -> followers.any { it.id == h } }

    private fun save(all: List<Follower>) {
        Hub.prefs.edit().putString(FOLLOWERS, JSONArray(all.map { JSONObject().put("id", it.id).put("name", it.name) }).toString()).apply()
        // It has to be there to be asked. If a phone is still waiting for an answer from it, that goes first.
        Hub.main.postDelayed({ SetupPage.settle() }, 600)
    }
    private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /** All of it, for a TV that has been let in. */
    fun copy(): String = Hub.live.own.ask { Backup.write(export(name, logins = true)) }

    // The one that follows.

    val leader: String get() = Hub.prefs.getString(NAME, "").orEmpty()
    val url: String get() = Hub.prefs.getString(URL, "").orEmpty()
    /** When it last had an answer. */
    val at: Long get() = Hub.prefs.getLong(AT, 0)
    val trouble: String get() = Hub.prefs.getString(TROUBLE, "").orEmpty()
    private val one = Mutex()

    /** What somebody typed for another TV, as it's asked. */
    fun address(typed: String): String {
        var u = typed.trim().substringBefore('#').trimEnd('/')
        if ("://" !in u) u = "http://$u"
        if (Regex("""^https?://[^/:]+$""").matches(u)) u += ":${SetupServer.PORT}"
        return u
    }

    /** Follows the TV at [typed], whose set-up screen says [pin], and does as it does straight away. */
    suspend fun begin(t: Tv, typed: String, pin: String) = withContext(Dispatchers.IO) {
        val base = address(typed)
        val mine = runCatching { SetupPage.address() }.getOrNull()
        require(base != mine && !base.contains("127.0.0.1") && !base.contains("localhost")) { "That\u2019s this TV. Enter the address that\u2019s on the other one." }
        val key = try { Net.json("$base/api/unlock", body = JSONObject().put("pin", pin.trim())).getString("key") } catch (e: Exception) {
            throw IllegalArgumentException(when ((e as? HttpFailure)?.code) {
                401 -> "That isn\u2019t the PIN on the other TV"
                403 -> "The PIN only works while it\u2019s on the other TV. Open Set up from your phone there, in Settings."
                429 -> "The other TV has had too many wrong PINs. Wait a few minutes, then try again."
                else -> "Nothing answered there. Leave the other TV on Set up from your phone."
            })
        }
        val met = try { Net.json("$base/api/tv/meet", mapOf("X-Key" to key), JSONObject().put("name", name)) } catch (e: HttpFailure) { throw IllegalArgumentException("The other TV needs this version of Harbour first") }
        val here = t.playlists().size
        if (met.getInt("playlists") == 0 && here > 0) {
            runCatching { Net.json("$base/api/tv/followers", mapOf("X-Key" to key), JSONObject().put("remove", hash(met.getString("token")))) }
            throw IllegalArgumentException("${met.getString("name")} has no playlists, so following it would remove the ones here. To copy this TV to that one, do this from that one\u2019s page.")
        }
        Hub.prefs.edit().putString(URL, base).putString(TOKEN, met.getString("token")).putString(NAME, met.getString("name")).remove(HASH).remove(AT).remove(TROUBLE).commit()
        // What was here before is kept, to go back to.
        look(t, first = true)
        trouble.let { if (it.isNotEmpty()) throw IllegalStateException(it) }
    }

    fun stop() { Hub.prefs.edit().remove(URL).remove(TOKEN).remove(NAME).remove(HASH).remove(AT).remove(TROUBLE).commit() }

    /** Asks the other TV, and does as it does if anything there has changed. */
    suspend fun look(t: Tv, first: Boolean = false) = one.withLock {
        val from = url
        if (from.isEmpty()) return@withLock
        val token = Hub.prefs.getString(TOKEN, "").orEmpty()
        try {
            val e = withContext(Dispatchers.IO) { Backup.read(Net.text("$from/api/tv/copy", mapOf("X-Follow" to token), readTimeout = 60_000)) }
            val hash = Backup.fingerprint(e)
            if (hash != Hub.prefs.getString(HASH, "") && token == Hub.prefs.getString(TOKEN, "")) {
                Log.i("Harbour", "Live TV changed on $leader, so it does here")
                t.adopt(e, pressed = first, keep = first)
            }
            Hub.prefs.edit().putString(HASH, hash).putLong(AT, System.currentTimeMillis()).remove(TROUBLE).commit()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.w("Harbour", "Following $leader: ${e.message}")
            Hub.prefs.edit().putString(TROUBLE, if ((e as? HttpFailure)?.code == 401) "$leader doesn\u2019t know this TV any more" else if ((e as? HttpFailure)?.code == 409) "$leader takes its channels from Silo now, so there\u2019s nothing to follow" else if (e is IllegalArgumentException) "$leader: ${e.message}" else "$leader isn\u2019t answering").commit()
        }
    }

    fun keep(scope: CoroutineScope, t: Tv, busy: Flow<Boolean>) = scope.launch {
        delay(60_000)
        while (true) {
            // Not under somebody's nose. It'll have been the same for days, and it can wait until they've finished.
            if (url.isNotEmpty() && t.given == null && !busy.first()) look(t)
            delay(15 * 60_000L)
        }
    }

    private const val FOLLOWERS = "live.followers"
    private const val URL = "live.follow.url"
    private const val TOKEN = "live.follow.token"
    private const val NAME = "live.follow.name"
    private const val HASH = "live.follow.hash"
    private const val AT = "live.follow.at"
    private const val TROUBLE = "live.follow.trouble"
}
