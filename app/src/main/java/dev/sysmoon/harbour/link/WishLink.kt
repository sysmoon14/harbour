package dev.sysmoon.harbour.link

import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.Wanted
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Asking Silo for what it hasn't got. Everything is asked as whoever is watching, so Silo's own rules
 * about who may ask, for what, and how often all hold. Silo says who may, a child as much as anyone, and nobody does who hasn't entered their PIN.
 *
 * Main thread, except where it says.
 */
class WishLink(private val silo: SiloLink) {
    private val prefs get() = Hub.prefs
    private val who get() = silo.profile?.takeIf { silo.ready && !silo.locked }

    /** Silo takes requests, and from this person. */
    val on get() = who?.let { prefs.getBoolean("wish.on.${it.id}", false) } == true

    /** Whether [person] could ask, when it was last looked into. They may not be who the home screen is showing. */
    fun may(person: String) = prefs.getBoolean("wish.on.$person", false)

    /** What each person has asked for, newest first. */
    private val mine = HashMap<String, List<Wanted>>()
    private val seen = HashMap<String, Wanted>()
    private var at = 0L
    private var whose = ""

    /** The one a card stands for. */
    fun of(card: Card): Wanted? = seen[card.id]
    /** Something found some other way than by searching for it. If it has been asked for since, that's how it comes back. */
    fun note(w: Wanted): Wanted = seen[w.id]?.takeIf { it.mine || it.state.isNotEmpty() } ?: w.also { seen.putIfAbsent(w.id, w) }

    /** What this person is still waiting for. The last list there was, until Silo has been asked again. */
    fun way(): List<Wanted> {
        val id = who?.takeIf { on }?.id ?: return emptyList()
        return theirs(id).filter { it.coming }
    }
    private fun theirs(id: String) = mine.getOrPut(id) { runCatching { Wanted.list(prefs.getString("wish.mine.$id", "[]").orEmpty()) }.getOrDefault(emptyList()) }

    fun cards(all: List<Wanted>, way: Boolean = false): List<Card> {
        for (w in all) seen[w.id] = w
        return System.currentTimeMillis().let { now -> all.map { it.card(now, way) } }
    }

    /** Whether asking is allowed, and how what was asked for is getting on. [now] when someone is looking. */
    fun refresh(now: Boolean = false, done: () -> Unit = {}) {
        val p = who ?: return
        val t = SystemClock.elapsedRealtime()
        if (whose == p.id && at > 0 && t - at < if (now) 10_000 else 10 * 60_000) return
        whose = p.id
        at = t
        run("Requests", { at = 0 }) {
            val status = silo.call("/requests/status", p.id, null)
            val allowed = status.optString("state") == "available" && status.optBoolean("allowed") && status.optBoolean("requests_enabled", true)
            val list = if (allowed) Wanted.mine(silo.call(MINE, p.id, null)) else emptyList()
            Hub.main.post {
                if (prefs.getBoolean("wish.on.${p.id}", false) != allowed) prefs.edit().putBoolean("wish.on.${p.id}", allowed).apply()
                heard(p, list)
                done()
            }
        }
    }

    private fun heard(p: Profile, list: List<Wanted>) {
        mine[p.id] = list
        val kept = Wanted.json(list.filter { it.coming })
        if (prefs.getString("wish.mine.${p.id}", "[]") != kept) prefs.edit().putString("wish.mine.${p.id}", kept).apply()
        arrived(p, list)
    }

    /** Titles matching [text] that Silo hasn't got. It asks further afield, so this is slower than the library: [still] is asked again before starting. */
    fun find(text: String, still: () -> Boolean, found: (List<Wanted>) -> Unit) {
        val p = who?.takeIf { on } ?: return
        run("Looking further") {
            if (!still()) return@run
            val all = Wanted.found(silo.call("/requests/search?q=${Uri.encode(text)}&media_type=all&page=1", p.id, null)).take(MOST)
            Hub.main.post { if (who?.id == p.id) found(all) }
        }
    }

    /** Everything Silo can say about one. Null if it isn't answering. */
    fun more(w: Wanted, found: (Wanted?) -> Unit) {
        val p = who ?: return found(null)
        run("${w.title}", { found(null) }) {
            val full = Wanted.detail(silo.call("/requests/detail/${w.type}/${w.tmdb}", p.id, null), LocalDate.now())
            Hub.main.post { if (who?.id == p.id) { val next = full?.copy(poster = full.poster.ifEmpty { w.poster }, backdrop = full.backdrop.ifEmpty { w.backdrop }); next?.let { seen[it.id] = it }; found(next) } }
        }
    }

    /** Asks for it, once. Silo can't tell a second try from a second request, so nothing here tries again by itself. */
    fun ask(w: Wanted, series: List<Int>, done: (String?) -> Unit) {
        val p = who ?: return done("Nobody is watching")
        run("Asking for ${w.title}", { done(it) }) {
            val next = send(w.ask(series), p, null) ?: w.copy(state = "pending", mine = true)
            Hub.main.post {
                expect(p, next)
                seen[w.id] = w.copy(state = next.state, request = next.request, mine = true, can = false)
                done(null)
            }
        }
    }

    /** On a worker, once, for [p], who is watching a film here and may not be who the home screen is showing. Null if that went well, or why it didn't. */
    fun ask(body: JSONObject, p: Profile, proof: String?): String? = try {
        val next = send(body, p, proof)
        Hub.main.post { if (next != null) expect(p, next) }
        null
    } catch (e: Exception) { Log.w("Harbour", "Asking for something: ${e.message}"); why(e) }

    private fun send(body: JSONObject, p: Profile, proof: String?): Wanted? =
        Wanted.mine(JSONObject().put("items", JSONArray().put(silo.call("/requests", p.id, body, proof = proof)))).firstOrNull()

    /** It has been asked for, so they'll want to know when it comes. */
    private fun expect(p: Profile, next: Wanted) {
        if (next.request.isNotEmpty()) prefs.edit().putStringSet(WAITING, waiting() + "${p.id}|${next.request}").apply()
        heard(p, listOf(next) + theirs(p.id).filter { it.request != next.request })
        watch()
    }

    fun takeBack(w: Wanted, done: (String?) -> Unit) {
        val p = who ?: return done("Nobody is watching")
        run("Taking back ${w.title}", { done(it) }) {
            silo.call("/requests/${Uri.encode(w.request)}/cancel", p.id, JSONObject())
            Hub.main.post {
                forget(p, setOf(w.request))
                heard(p, mine[p.id].orEmpty().filter { it.request != w.request })
                seen[w.id] = w.copy(state = "", request = "", mine = false, can = true, reason = "")
                done(null)
            }
        }
    }

    // Saying when something has come. Only on the TV it was asked for on, and only to whoever asked.

    private fun waiting(): Set<String> = prefs.getStringSet(WAITING, null).orEmpty().toSet()
    private fun forget(p: Profile, requests: Set<String>) = prefs.edit().putStringSet(WAITING, waiting() - requests.map { "${p.id}|$it" }.toSet()).apply()
    private val look = Runnable { look() }

    /** Asks every few minutes, but only with the TV on and something to wait for. */
    fun watch(soon: Boolean = false) {
        Hub.main.removeCallbacks(look)
        val p = who ?: return
        if (waiting().any { it.startsWith(p.id + "|") }) Hub.main.postDelayed(look, if (soon) 5_000 else LOOK_MS)
    }

    private fun look() {
        if (!Hub.app.getSystemService(PowerManager::class.java).isInteractive) return
        val p = who ?: return
        run("How requests are going") { val list = Wanted.mine(silo.call(MINE, p.id, null)); Hub.main.post { heard(p, list) } }
        watch()
    }

    private fun arrived(p: Profile, list: List<Wanted>) {
        val here = waiting().filter { it.startsWith(p.id + "|") }.map { it.substringAfter('|') }
        if (here.isEmpty()) return
        val by = list.associateBy { it.request }
        val over = here.filter { by[it]?.state in OVER }.toMutableSet()
        // Nobody to show it, or someone else watching: it waits.
        if (who?.id == p.id && Hub.canSay) for (id in here) by[id]?.takeIf { it.state == "available" }?.let { w ->
            over += id
            Hub.say(Notice("${w.title} is ready", "", w.id, image = Wanted.picture(w.backdrop.ifEmpty { w.poster }, Wanted.SMALL), stays = Notice.BELL_MS, rank = Notice.SEEN, opens = if (w.library.isEmpty()) "" else "silo:${w.library}:${w.title}", icon = "film", short = w.title))
            silo.freshen()
        }
        if (over.isNotEmpty()) forget(p, over)
    }

    private fun run(what: String, failed: (String) -> Unit = {}, work: () -> Unit) = Hub.wish.execute {
        try { work() } catch (e: Exception) {
            Log.w("Harbour", "$what: ${e.message}")
            Hub.main.post { failed(why(e)) }
        }
    }

    private fun why(e: Exception) = when ((e as? HttpFailure)?.code) {
        429 -> "You've reached the request limit"
        409 -> "Already requested, or here"
        403 -> "No requests from this profile"
        else -> "Silo isn't answering"
    }

    private companion object {
        const val MINE = "/requests/mine?limit=50"
        const val WAITING = "wish.waiting"
        const val LOOK_MS = 4 * 60_000L
        /** A page of what's asked for elsewhere. */
        const val MOST = 20
        val OVER = setOf("declined", "cancelled", "failed")
    }
}
