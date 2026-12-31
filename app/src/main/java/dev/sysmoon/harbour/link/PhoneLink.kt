package dev.sysmoon.harbour.link

import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Command
import dev.sysmoon.harbour.core.Cue
import dev.sysmoon.harbour.core.Handset
import dev.sysmoon.harbour.core.SiloCards
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lets Silo's phone app know this TV is here, while the home screen is up, and plays what it sends. Once something is playing the
 * player speaks for the TV itself: see [dev.sysmoon.harbour.play.Remote]. Silo's server holds each question until there's
 * something to say, so this is one request every ten seconds.
 */
class PhoneLink(private val silo: SiloLink) {
    /** Plays it on this screen. False if it can't now. Main thread. */
    var play: ((Card, Cue) -> Boolean)? = null
    private var turn = 0
    @Volatile private var on = 0

    /** Main thread. The home screen is up, or something about who's watching may have changed. */
    fun listen() {
        val who = silo.profile
        if (play == null || who == null || !silo.ready || silo.locked || !silo.can("remote")) return hush()
        if (on > 0 && asking == who.id || SystemClock.elapsedRealtime() < refused) return
        val mine = ++turn
        on = mine
        asking = who.id
        Thread({ runCatching { wait(mine, who) }.onFailure { Log.w("Harbour", "Phones: ${it.message}") }; Hub.main.post { if (on == mine) hush() } }, "phones").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 }.start()
    }
    private var asking = ""
    /** It has been turned down, and isn't asked again before this. */
    @Volatile private var refused = 0L
    /** Main thread. */
    fun hush() { on = 0; asking = "" }

    private fun wait(mine: Int, who: Profile) {
        val set = Handset(ThisTv.name)
        val done = HashMap<String, String>()
        var rest = 1_000L
        var wait = 0
        while (on == mine) {
            val sent = SystemClock.elapsedRealtime()
            val said = try { silo.call("/playback/remote/sync", who.id, set.sync(null, sent, wait)) } catch (e: Exception) {
                if (e is HttpFailure && set.simpler(e.code)) continue
                // It has gone away, or won't have this from this TV: that's found out again with everything else it can do.
                if (e is HttpFailure && e.code in 400..499 && e.code != 409 && e.code != 429) { refused = SystemClock.elapsedRealtime() + LONG; return }
                set.forget()
                wait = 0
                Thread.sleep(rest)
                rest = (rest * 2).coerceAtMost(30_000)
                continue
            }
            val now = SystemClock.elapsedRealtime()
            val roster = set.heard(said, sent, now, wait)
            if (on != mine) return
            rest = 1_000
            val command = roster?.commands?.firstOrNull()
            if (command == null) {
                // One that's answered at once every time mustn't be asked without a breath.
                if (wait > 0 && now - sent < 500 || roster == null) Thread.sleep(500)
                wait = WAIT
                continue
            }
            val had = done[command.id]
            val answer = had ?: does(command, who, mine, set.server(now)?.let(command::over) == true)
            done[command.id] = answer
            // What's playing now says for itself how that went.
            if (answer.isNotEmpty()) runCatching { silo.call("/playback/remote/responses", who.id, set.answer(command.id, answer)) }.onFailure { Log.w("Harbour", "Answering a phone: ${it.message}") }
            wait = 0
            Thread.sleep(750)
        }
    }

    /** Nothing is playing, so all there is to do is play something. What to say to that, or nothing yet. */
    private fun does(command: Command, who: Profile, mine: Int, over: Boolean): String {
        if (over) return "failed"
        if (command.action == "offer") return "ready"
        val cue = command.cue ?: return "failed"
        val card = runCatching { card(cue.content, who) }.getOrNull() ?: return "failed"
        var ok = false
        val told = java.util.concurrent.CountDownLatch(1)
        Hub.main.post { ok = on == mine && !silo.locked && silo.profile?.id == who.id && play?.invoke(card, cue) == true; told.countDown() }
        told.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return if (ok) "" else "failed"
    }

    private fun card(id: String, who: Profile): Card = silo.call("/catalog/items/batch?backdrop_width=${Art.W}&poster_width=${Art.W}&logo_width=${Art.LOGO_W}", who.id, JSONObject().put("ids", JSONArray(listOf(id))))
        .let { SiloCards.titles(it.optJSONArray("items") ?: JSONArray(), silo.base).firstOrNull() }?.let(silo::named)
        // An extra, or something it no longer says much about. It plays all the same.
        ?: Card("silo:$id", CardKind.TITLE, "", "Silo", target = id)

    private companion object {
        /** Less than any answer is waited for. */
        const val WAIT = 10_000
        const val LONG = 10 * 60_000L
    }
}
