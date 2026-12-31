package dev.sysmoon.harbour.play

import android.content.ContentProvider
import android.content.ContentProviderClient
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Fame
import dev.sysmoon.harbour.link.HttpFailure
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Where the player asks the home screen for things. Closed to every other app. */
class Booth : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        started()
        val x = extras ?: Bundle.EMPTY
        fun said(key: String) = x.getString(key).orEmpty()
        fun body() = x.getString("body")?.let(::JSONObject)
        val player = Hub.silo.player
        val out = Bundle()
        when (method) {
            "answer" -> out.putString("body", player.answer(arg.orEmpty())?.toString())
            "begin" -> out.putString("body", player.begin(arg.orEmpty(), said("person"), if (x.containsKey("at")) x.getDouble("at") else null, x.getString("proof"), said("file"), x.getBoolean("show")))
            "look" -> player.look(arg.orEmpty(), said("logo")).let { (logo, face) -> out.putString("logo", logo?.path); out.putString("face", face?.path) }
            "ask" -> try {
                out.putString("body", player.ask(arg.orEmpty(), said("method"), body(), said("person"), x.getString("proof"), x.getBoolean("able"), x.getInt("patience")).toString())
            } catch (e: HttpFailure) { out.putInt("code", e.code); out.putInt("again", e.again) } catch (e: Exception) { out.putInt("code", -1) }
            "faces" -> out.putString("body", runCatching { Cast.json(player.faces(arg.orEmpty(), said("person"), x.getString("proof"))) }.onFailure { Log.w("Harbour", "Who's in it: ${it.message}") }.getOrNull())
            "others" -> out.putString("body", runCatching { Card.json(player.others(arg.orEmpty(), said("person"), x.getString("proof"))) }.onFailure { Log.w("Harbour", "What else they're in: ${it.message}") }.getOrNull())
            "known" -> out.putString("body", runCatching { player.known(arg.orEmpty(), said("name"), said("film"), said("show"), said("person"), x.getString("proof")).toJson().toString() }.onFailure { Log.w("Harbour", "What they're known for: ${it.message}") }.getOrNull())
            "wish" -> out.putString("why", player.wish(body()!!, said("person"), x.getString("proof")))
            "over" -> player.over(arg.orEmpty(), body(), said("person"), x.getString("proof"), said("note"))
            "left" -> player.left()
            "on" -> Hub.silo.door.now(body())
            "off" -> Hub.silo.door.now(null)
            "next" -> out.putString("body", Hub.silo.door.next(x.getLong("ms")).toString())
            "did" -> Hub.silo.door.did(x.getLong("id"), x.getBoolean("ok"))
            "back" -> Hub.silo.door.back()
        }
        return out
    }

    /** The home screen may have been let go while a film was on, and be starting again for this. */
    private fun started() {
        if (Looper.myLooper() == Looper.getMainLooper()) return
        val ready = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { ready.countDown() }
        ready.await(10, TimeUnit.SECONDS)
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

/** The player's side of [Booth]. Everything here waits for an answer, so never on the main thread. */
class Counter(private val context: Context) {
    // Not the ordinary kind: with that, Android ends the player too if the home screen ever fails.
    private var client: ContentProviderClient? = null

    @Synchronized private fun open() = client ?: context.contentResolver.acquireUnstableContentProviderClient(AUTHORITY).also { client = it }
    @Synchronized fun close() { client?.close(); client = null }

    /** Several can wait at once: saying a film is over mustn't queue behind asking for one. If the home screen goes away half way through, it may have been heard, so what's only to be said [once] isn't said again. */
    private fun call(method: String, arg: String?, extras: Bundle? = null, once: Boolean = false): Bundle? {
        repeat(if (once) 1 else 2) {
            val c = open() ?: return null
            try { return c.call(method, arg, extras) } catch (e: DeadObjectException) { close() }
        }
        return null
    }

    fun answer(id: String): JSONObject? = call("answer", id)?.getString("body")?.let(::JSONObject)

    /** [show] when it's a whole show, and Silo knows which episode is next. */
    fun begin(film: String, person: String, at: Double?, proof: String?, file: String = "", show: Boolean = false): String? =
        call("begin", film, Bundle().apply { putString("person", person); putString("proof", proof); putString("file", file); putBoolean("show", show); if (at != null) putDouble("at", at) })?.getString("body")

    /** Where to find the film's lettering, and the face of whoever is watching. Null for whichever there isn't. */
    fun look(person: String, logo: String): Pair<String?, String?> = call("look", person, Bundle().apply { putString("logo", logo) }).let { it?.getString("logo") to it?.getString("face") }

    /** Throws [HttpFailure] with what Silo said, or -1 if it said nothing. [patience] is for what takes it a while, in milliseconds, and is only asked once. */
    fun ask(path: String, method: String, body: JSONObject?, person: String, proof: String?, able: Boolean = false, patience: Int = 0): JSONObject {
        val b = call("ask", path, who(person, proof).apply { putString("method", method); putString("body", body?.toString()); putBoolean("able", able); putInt("patience", patience) }, once = patience > 0) ?: throw HttpFailure(-1, "Harbour isn't answering")
        return JSONObject(b.getString("body") ?: throw HttpFailure(b.getInt("code"), "Silo answered ${b.getInt("code")}", again = b.getInt("again")))
    }

    private fun who(person: String, proof: String?) = Bundle().apply { putString("person", person); putString("proof", proof) }

    /** Who's in [film]. Null if Silo didn't say. */
    fun faces(film: String, person: String, proof: String?): List<Actor>? = call("faces", film, who(person, proof))?.getString("body")?.let(Cast::list)

    /** Everything there is with [face] in it, that [person] may see. Null if Silo didn't say. */
    fun others(face: String, person: String, proof: String?): List<Card>? = call("others", face, who(person, proof))?.getString("body")?.let(Card::list)

    /** What [face] is known for, and what else there is here with them in it, but for what's on. Null if Silo didn't say. */
    fun known(face: Actor, film: String, show: String, person: String, proof: String?): Fame.Shown? =
        call("known", face.id, who(person, proof).apply { putString("name", face.name); putString("film", film); putString("show", show) })?.getString("body")?.let { Fame.Shown.of(JSONObject(it)) }

    /** Asks for something that isn't here. Null if that went well, or why it didn't. */
    fun wish(body: JSONObject, person: String, proof: String?): String? {
        val said = call("wish", null, who(person, proof).apply { putString("body", body.toString()) }) ?: return "Harbour isn't answering"
        return said.getString("why")
    }

    fun over(session: String, body: JSONObject?, person: String, proof: String?, note: String) {
        call("over", session, Bundle().apply { putString("body", body?.toString()); putString("person", person); putString("proof", proof); putString("note", note) })
    }

    fun left() { call("left", null) }

    // For phones nearby: see [Phones].

    fun on(state: JSONObject) { call("on", null, Bundle().apply { putString("body", state.toString()) }) }
    fun off() { call("off", null) }
    /** Waits up to [ms] for something to do. */
    fun next(ms: Long): JSONObject? = call("next", null, Bundle().apply { putLong("ms", ms) })?.getString("body")?.let(::JSONObject)
    fun did(id: Long, ok: Boolean) { call("did", null, Bundle().apply { putLong("id", id); putBoolean("ok", ok) }) }
    fun back() { call("back", null) }

    private companion object { const val AUTHORITY = "dev.sysmoon.harbour.player" }
}
