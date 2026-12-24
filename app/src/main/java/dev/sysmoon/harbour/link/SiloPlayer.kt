package dev.sysmoon.harbour.link

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Attempt
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.Actor
import dev.sysmoon.harbour.core.Film
import dev.sysmoon.harbour.core.Rewind
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.play.Frames
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.play.Talents
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Playing a film in Harbour itself. This half stays with the home screen, which is signed in to Silo; the
 * player is on its own, so a film that goes wrong can't take the home screen with it, and asks through [Booth].
 */
@OptIn(UnstableApi::class)
class SiloPlayer(private val context: Context, private val silo: SiloLink) {
    /** Still a trial, so only for those who have asked for it. */
    var on: Boolean
        get() = Hub.prefs.getBoolean("silo.direct", false)
        set(v) { Hub.prefs.edit().putBoolean("silo.direct", v).apply(); if (v) warm() }

    /** How many seconds a film goes back after a pause, on this TV. */
    var rewind: Int
        get() = Hub.prefs.getInt("silo.rewind", Rewind.USUAL)
        set(v) { Hub.prefs.edit().putInt("silo.rewind", v).apply() }

    private val asked = ConcurrentHashMap<String, FutureTask<JSONObject>>()

    /** Finding out what the TV can do takes a moment, so it's done before anyone wants a film. */
    fun warm() { if (on) Hub.background("What this TV can play") { Talents.of(context) } }

    /** Main thread. Silo is asked at once, while the player is still getting itself on screen. [behind] is where there may be a picture for it to open with. */
    fun open(card: Card, who: Profile, fresh: Boolean, behind: List<File> = emptyList()): Intent {
        val id = begin(card.target, who.id, if (fresh) 0.0 else null)
        return PlayerActivity.of(context, id, card.target, who, card.title, card.meta, if (fresh) 0.0 else card.position, card.logo, rewind, behind, silo.base)
    }

    /** On a worker. The film's own lettering and the face of whoever is watching, which the home screen has already. */
    fun look(person: String, logo: String): Pair<File?, File?> = Hub.art.lettering(logo) to silo.profiles.firstOrNull { it.id == person }?.let(Hub.art::faceFile)

    /** Asks for [film] on [person]'s behalf, and gives the name to collect the answer by. [at] null carries on from where they were, and [file] empty is whichever Silo would choose. */
    fun begin(film: String, person: String, at: Double?, proof: String? = null, file: String = "", show: Boolean = false): String {
        val id = UUID.randomUUID().toString()
        val task = FutureTask { opening(id, if (show) episode(film, person, proof) else film, person, at, proof, file) }
        asked.clear()
        asked[id] = task
        Thread(task, "silo film").start()
        return id
    }

    /** On a worker. Waits for what [begin] found out: the film, and how Silo says to play it. Null if this app has been restarted since. */
    fun answer(id: String): JSONObject? = asked[id]?.let { t ->
        runCatching { t.get(40, TimeUnit.SECONDS) }.getOrElse { e -> JSONObject().put("failed", (e.cause ?: e).let { if (it is HttpFailure) "Silo answered ${it.code}" else "Silo isn't answering" }) }
    }

    /** The one of a show to play next. */
    private fun episode(show: String, person: String, proof: String?): String =
        silo.call("/catalog/items/${Uri.encode(show)}", person, null, proof = proof).optString("play_content_id").ifEmpty { show }

    // On a worker, both. Silo says far more about each than would fit through to the player, so only what it shows is sent on.

    fun faces(film: String, person: String, proof: String?): List<Actor> {
        val began = SystemClock.elapsedRealtime()
        return Cast.of(silo.call(Cast.ask(Uri.encode(film)), person, null, proof = proof), silo.base).also { Log.i("Harbour", "Who's in it, ${it.size} of them, after ${SystemClock.elapsedRealtime() - began} ms") }
    }

    fun others(face: String, person: String, proof: String?): List<Card> {
        val began = SystemClock.elapsedRealtime()
        return SiloCards.titles(silo.call(Cast.others(Uri.encode(face)) + "&backdrop_width=${Frames.WIDE}&logo_width=${Art.LOGO_W}", person, null, proof = proof).optJSONArray("items") ?: JSONArray(), silo.base)
            .also { Log.i("Harbour", "What else they're in, ${it.size} of them, after ${SystemClock.elapsedRealtime() - began} ms") }
    }

    private fun opening(id: String, film: String, person: String, at: Double?, proof: String?, file: String): JSONObject {
        val began = SystemClock.elapsedRealtime()
        val about = silo.call("/watch/${Uri.encode(film)}", person, null, proof = proof)
        val known = SystemClock.elapsedRealtime()
        Film.choose(about, file)
        val f = Film.of(about) ?: return JSONObject().put("failed", "There's nothing there to play")
        val skills = Talents.of(context)
        fun start(home: String) = silo.call("/playback/start", person, skills.join(Attempt(id, home, person) { UUID.randomUUID().toString() }.start(f.file, at ?: Film.again(about), null)), proof = proof)
        var home = Hub.prefs.getString("silo.home", null) ?: home(person, proof)
        val answer = try { start(home) } catch (e: HttpFailure) {
            // The server was set up afresh since it was last asked who it was.
            if (e.code != 409) throw e
            home = home(person, proof)
            start(home)
        }
        Log.i("Harbour", "Silo told us about the film in ${known - began} ms, and how to play it in ${SystemClock.elapsedRealtime() - known} ms")
        return JSONObject().put("attempt", id).put("film", Film.slim(about)).put("answer", answer).put("base", silo.base + "/api/v2").put("home", home).put("person", person).put("proof", proof ?: silo.proof(person))
    }

    private fun home(person: String, proof: String?) = silo.call("/playback/capabilities", person, null, proof = proof).getString("installation_id").also { Hub.prefs.edit().putString("silo.home", it).apply() }

    /** On a worker. Asks Silo something for the player, which has no keys of its own. [able] adds what this TV can do. */
    fun ask(path: String, method: String, body: JSONObject?, person: String, proof: String?, able: Boolean): JSONObject =
        silo.call(path, person, body?.let { if (able) Talents.of(context).join(it) else it }, method, proof)

    /** The film is off the screen. [body] tells Silo where they got to, and the rows change to match. */
    fun over(session: String, body: JSONObject?, person: String, proof: String?, note: String) {
        Thread({
            if (session.isNotEmpty() && body != null) runCatching { silo.call("/playback/${Uri.encode(session)}", person, body, "DELETE", proof) }.onFailure { Log.w("Harbour", "Stopping the film: ${it.message}") }
            Hub.main.post { silo.freshen() }
        }, "silo stop").start()
        if (note.isNotEmpty()) Hub.main.post { silo.note(note) }
    }

    /** The player has gone from the screen, and not just on to another film. If that was for somewhere other than home, coming home later is coming home. */
    fun left() { Hub.main.post { if (Hub.onHome == null) Hub.askWho = true } }

    /** What the player couldn't manage, Silo's own app takes over, from the same place. False if it isn't on this TV. */
    fun hand(film: String, title: String, at: Double, person: String): Boolean {
        val who = silo.profiles.firstOrNull { it.id == person } ?: return false
        return silo.play(Card("player", CardKind.TITLE, title, "Silo", target = film, position = at, silo = SiloFacts(film, "")), who).also { if (it) Hub.askWho = true }
    }
}
