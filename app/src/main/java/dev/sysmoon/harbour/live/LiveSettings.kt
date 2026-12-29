package dev.sysmoon.harbour.live

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.link.Follow
import dev.sysmoon.harbour.link.Stage
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.askAfter
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.again
import dev.sysmoon.harbour.tv.cancel
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.forget
import dev.sysmoon.harbour.tv.hidden
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.needsLogin
import dev.sysmoon.harbour.tv.throughSilo
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Chooser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live TV in the TV's own settings: how the playlists are, and what doesn't need anything typed. The rest is on the phone page.
 * Main thread. What it says is looked up elsewhere, and comes a moment after the list does.
 */
class LiveSettings(private val chooser: Chooser, private val say: (String) -> Unit, private val previews: () -> Unit, private val phone: () -> Unit) {
    /** [silo] is whether the channels come through it, or null when there's none to go through. */
    private data class Known(val playlists: List<Choice>, val busy: Boolean, val idle: Int, val hidden: List<Choice>, val bells: List<Choice>, val silo: Boolean?)
    private var known: Known? = null
    private val clock = SimpleDateFormat("HH:mm", Locale.UK)
    private val day = SimpleDateFormat("EEE HH:mm", Locale.UK)

    /** In a few words, for the line that opens it. */
    val line get() = when (Hub.live.own.stage) { Stage.READY -> "Playlists, reminders"; Stage.EMPTY -> "Not set up"; else -> "Getting ready" }

    fun open(at: String = "") {
        chooser.show(TOP, "Live TV", hint(), Chooser.Shape.LIST, rows(), rows().indexOfFirst { it.id == at }.coerceAtLeast(0))
        look()
    }

    /** How many times something here has been changed. */
    private var presses = 0

    /** Looks again, now and for as long as something is on its way. */
    private fun look() {
        Hub.live.own.run {
            if (stage == Stage.STARTING) return again()
            val then = presses
            Hub.quick.execute {
                val k = runCatching { ask { known() } }.getOrNull()
                Hub.main.post {
                    // Something has been pressed since, and this would undo it. There's another look once that has been done.
                    if (then != presses) return@post
                    if (k == null || !chooser.open || chooser.kind !in MINE) return@post
                    known = k
                    when (chooser.kind) { TOP -> chooser.fill(rows(), hint()); BELLS -> chooser.fill(k.bells.ifEmpty { NO_BELLS }); HIDDEN -> chooser.fill(k.hidden.ifEmpty { NONE_HIDDEN }) }
                    if (k.busy) again()
                }
            }
        }
    }
    private val soon = Runnable { if (chooser.open && chooser.kind in MINE) look() }
    private fun again() { Hub.main.removeCallbacks(soon); Hub.main.postDelayed(soon, 2_000) }

    private fun hint() = if (Follow.leader.isNotEmpty()) "Kept the same as ${Follow.leader}" else if (Hub.live.here) "" else Hub.live.why.takeIf { Hub.live.own.stage != Stage.EMPTY }.orEmpty()

    private suspend fun Tv.known(): Known {
        val now = guide.underway()
        val next = guide.waiting()
        val silo = through.on()
        return Known(
            if (silo) listOf(Choice("again", "Silo", when {
                !now.none -> "Downloading"
                through.trouble != null -> "Didn\u2019t download"
                else -> through.last()?.let { (at, many) -> "${"%,d".format(Locale.UK, many)} channels, ${ago(at)}" } ?: "Waiting"
            })) else playlists().map { s ->
                val coming = s.id in now.sources || s.id in now.guides
                Choice("list:${s.id}", s.name, when {
                    s.needsLogin -> "Needs its login"
                    coming -> "Downloading"
                    s.id in next.sources || s.id in next.guides -> "Waiting"
                    s.lastError != null -> "Didn\u2019t download"
                    else -> "${"%,d".format(Locale.UK, s.channelCount)} channels, ${s.lastRefreshed?.let(::ago) ?: "not downloaded yet"}"
                })
            },
            !now.none || !next.none, settings.idleStopHours(),
            hidden().map { Choice(it.id, it.displayName, it.groupTitle.orEmpty()) },
            rules.all().map { Choice(RULE + it.key, if (it.teams) "Every My teams match" else "Every ${it.title}", it.channelName) } +
                reminders.all().filter { it.rule == null }.sortedBy { it.start }.map { Choice(it.key, it.title, "${day.format(Date(it.start))}, ${it.channelName}") },
            if (silo) true else if (through.possible) false else null)
    }

    private fun ago(at: Long): String = if (System.currentTimeMillis() - at < 18 * 3_600_000L) clock.format(Date(at)) else day.format(Date(at))

    private fun rows(): List<Choice> {
        val k = known
        val some = k != null && k.playlists.isNotEmpty()
        return k?.playlists.orEmpty() + listOfNotNull(
            if (some && k?.silo != true) Choice("again", "Download everything again now") else null,
            if (k?.silo != null) Choice("silo", "Channels through Silo", if (moving) "Just a moment" else if (k.silo) "On" else "Off", turns = true) else null,
            if (k != null && some) Choice("bells", "Reminders", if (k.bells.isEmpty()) "None" else "${k.bells.size}") else null,
            if (k != null && k.hidden.isNotEmpty()) Choice("hidden", "Hidden channels", "${k.hidden.size}") else null,
            if (k != null && some) Choice("idle", "Ask if you\u2019re still watching", if (k.idle == 0) "Never" else if (k.idle == 1) "After an hour" else "After ${k.idle} hours", turns = true) else null,
            if (k != null && some) Choice("matches", "Football on the home screen", if (Hub.live.matchRow) "On" else "Off", turns = true) else null,
            Choice("behind", "Play channels as you browse", if (Live.on) "On" else "Off", turns = true),
            Choice("phone", if (some || k == null) "Change channels from your phone" else "Set up live TV from your phone"))
    }

    /** What was picked, or how far along to go in what it can be. False if it isn't one of these lists. */
    fun chose(kind: String, choice: Choice, by: Int = 1): Boolean {
        if (kind !in MINE) return false
        when (kind) {
            TOP -> when (choice.id) {
                "phone" -> { chooser.close(); phone() }
                "matches" -> { Hub.live.matchRow = !Hub.live.matchRow; chooser.update(rows()) }
                "behind" -> { Live.on = !Live.on; previews(); chooser.update(rows()) }
                "bells" -> chooser.show(BELLS, "Reminders", "[OK] Remove", Chooser.Shape.LIST, known?.bells.orEmpty().ifEmpty { NO_BELLS })
                "hidden" -> chooser.show(HIDDEN, "Hidden channels", "[OK] Bring back", Chooser.Shape.LIST, known?.hidden.orEmpty())
                "idle" -> known?.let { k ->
                    // It can have been set to something else from a phone.
                    val next = if (by > 0) HOURS.firstOrNull { it > k.idle } ?: 0 else if (k.idle == 0) HOURS.last() else HOURS.lastOrNull { it < k.idle } ?: 0
                    known = k.copy(idle = next); presses++
                    chooser.update(rows())
                    work { askAfter(next) }
                }
                "again" -> { say("Downloading, about a minute"); work { again() } }
                "silo" -> known?.silo?.takeIf { !moving }?.let { was ->
                    // Silo is asked first, so it only says so once it has.
                    moving = true
                    chooser.update(rows())
                    work({ moving = false }) { throughSilo(!was) }
                }
                else -> choice.id.removePrefix("list:").toLongOrNull()?.let { id -> say("Downloading ${choice.label}"); work { again(id) } }
            }
            BELLS -> if (choice.id.isNotEmpty()) {
                gone { it.copy(bells = it.bells - choice) }
                work { if (choice.id.startsWith(RULE)) forget(choice.id.removePrefix(RULE)) else cancel(choice.id) }
            }
            HIDDEN -> if (choice.id.isNotEmpty()) {
                gone { it.copy(hidden = it.hidden - choice) }
                say("${choice.label} is back")
                work { hide(choice.id, false) }
            }
        }
        return true
    }

    /** It goes at the press. */
    private fun gone(how: (Known) -> Known) {
        val k = known?.let(how) ?: return
        known = k; presses++
        chooser.fill(if (chooser.kind == BELLS) k.bells.ifEmpty { NO_BELLS } else k.hidden.ifEmpty { NONE_HIDDEN })
    }

    /** On its way through Silo, or back. */
    private var moving = false

    private fun work(then: () -> Unit = {}, what: suspend Tv.() -> Unit) = Hub.quick.execute {
        runCatching { Hub.live.own.ask(what) }.onFailure { e -> Hub.main.post { say(e.message ?: "That didn\u2019t work") } }
        Hub.main.post { then(); presses++; Hub.live.changed(); look() }
    }

    /** Back, from a list this opened. False when it's the settings that come next. */
    fun back(kind: String): Boolean {
        if (kind != BELLS && kind != HIDDEN) return false
        open(if (kind == BELLS) "bells" else "hidden")
        return true
    }

    companion object {
        const val TOP = "live-tv"
        private const val BELLS = "live-bells"
        private const val HIDDEN = "live-hidden"
        private val MINE = setOf(TOP, BELLS, HIDDEN)
        private const val RULE = "rule:"
        private val HOURS = listOf(1, 2, 3, 4, 6, 8)
        private val NO_BELLS = listOf(Choice("", "No reminders are set", "Set them in the guide"))
        private val NONE_HIDDEN = listOf(Choice("", "Nothing is hidden"))
    }
}
