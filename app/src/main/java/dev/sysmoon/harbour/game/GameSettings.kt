package dev.sysmoon.harbour.game

import android.util.Log
import com.limelight.binding.input.ControllerHandler
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Asking
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.TvLook
import dev.sysmoon.harbour.ui.Choice
import dev.sysmoon.harbour.ui.Chooser

/** The gaming PC in the TV's own settings: finding it, being let in, and how its games look. Main thread. */
class GameSettings(private val chooser: Chooser, private val say: (String) -> Unit, private val phone: () -> Unit) {
    /** What there was to find, and which of them is being paired with. */
    private var found = emptyList<GamingPc>()
    private var looking = false
    private var with: GamingPc? = null

    /** In a few words, for the line that opens it. */
    val line get() = Hub.games.pc?.name ?: "Not set up"

    fun open(at: String = "") {
        if (Hub.games.pc == null) return find()
        chooser.show(TOP, Hub.games.pc!!.name, "[Left][Right] Change", Chooser.Shape.LIST, rows(), rows().indexOfFirst { it.id == at }.coerceAtLeast(0))
        Hub.games.refresh(now = true)
        tv { it.find() }
    }

    /** Has the TV's game mode do something, and says how that went. */
    private fun <T> tv(done: (T) -> Unit = {}, wrong: (String) -> Unit = {}, what: (TvMode) -> T) = Hub.background("Game mode") {
        val r = runCatching { what(Hub.games.mode) }
        Hub.main.post { r.fold({ done(it) }, { wrong(it.message.orEmpty()) }); if (chooser.open && chooser.kind == TOP) chooser.fill(rows()) }
    }

    private fun rows(): List<Choice> {
        val g = Hub.games
        val l = g.look
        val pads = ControllerHandler.count()
        return listOfNotNull(
            if (!g.known) Choice("pair", "Pair it with this TV again") else if (g.waking) Choice("wake", "Waking it\u2026") else if (g.awake == false) Choice("wake", "Wake it") else null,
            Choice("tall", "Picture", GameLook.size(l.tall), turns = true),
            Choice("fps", "Smoothness", GameLook.often(l.fps), turns = true),
            Choice("mbps", "Data", GameLook.much(l.mbps), turns = true),
            Choice("hdr", "HDR", if (l.hdr) "On" else "Off", turns = true),
            Choice("speakers", "Sound", GameLook.sound(l.speakers), turns = true),
            g.mode.kind?.let { Choice("mode", "TV's game mode", if (g.mode.on) "On" else "Off", turns = true) },
            if (g.mode.on && g.mode.kind == TvMode.Kind.PHILIPS) Choice("calm", "Picture after a game", g.mode.look.label, turns = true) else null,
            Choice("pads", "Controllers", if (pads == 0) "None connected" else "$pads connected"),
            if (Hub.silo.profiles.any { it.child }) Choice("child", "Games on a child's profile", if (g.forChild) "Yes" else "No", turns = true) else null,
            Choice("else", "Use a different PC"),
            Choice("forget", "Remove this PC"))
    }

    // Finding one.

    private fun find() {
        found = emptyList()
        looking = true
        chooser.show(FIND, "Gaming PC", LOOKING, Chooser.Shape.LIST, finds())
        Hub.games.find { all ->
            looking = false
            found = all
            if (chooser.open && chooser.kind == FIND) chooser.fill(finds(), if (all.isEmpty()) NOBODY else "Choose yours")
        }
    }
    private fun finds() = if (looking) listOf(Choice("stop", "Stop looking")) else found.map { Choice("pc:${it.id}", it.name, it.address) } + Choice("again", "Look again") + Choice("phone", "Type its address on your phone")

    // Being let in.

    private fun pair(pc: GamingPc, why: String = "") {
        with = pc
        val pin = Hub.games.pair(pc) { wrong ->
            if (!chooser.open || chooser.kind != PAIR) { if (wrong == null) say("${pc.name} is ready, under Games") }
            else if (wrong == null) { chooser.close(); say("${pc.name} is ready, under Games") }
            else chooser.fill(listOf(Choice("again", "Try again with a new PIN"), Choice("later", "Not now")), "$wrong.".replace("..", "."))
        }
        chooser.show(PAIR, "PIN  ${pin.toList().joinToString(" ")}", why.ifEmpty { how(pc) }, Chooser.Shape.LIST, listOf(Choice("stop", "Stop")))
    }

    private fun how(pc: GamingPc) = (if (Hub.games.nodding) "Say yes on ${pc.name}, or type it in" else "Type it in on ${pc.name},") + " at https://${pc.address}:${pc.port + 1}"

    /** What was picked, or how far along to go in what it can be. False if it isn't one of these lists. */
    fun chose(kind: String, choice: Choice, by: Int = 1): Boolean {
        when (kind) {
            TOP -> top(choice.id, by)
            FIND -> when (choice.id) {
                "again" -> find()
                "stop" -> chooser.close()
                "phone" -> { chooser.close(); phone() }
                else -> found.firstOrNull { "pc:${it.id}" == choice.id }?.let(::pair)
            }
            PAIR -> if (choice.id == "again") with?.let(::pair) else { Hub.games.stop(); chooser.close() }
            PADS, ALLOW -> open(if (kind == PADS) "pads" else "mode")
            CODE -> digit(choice.id)
            FORGET -> { chooser.close(); if (choice.id == "forget") { val name = Hub.games.pc?.name; Hub.games.forget(); say("$name removed") } }
            else -> return false
        }
        return true
    }

    private fun top(what: String, by: Int) {
        val g = Hub.games
        val l = g.look
        fun <T> next(all: List<T>, now: T) = all[Math.floorMod(all.indexOf(now) + by, all.size)]
        when (what) {
            "tall" -> g.change(l.copy(tall = next(GameLook.TALL, l.tall)))
            "fps" -> g.change(l.copy(fps = next(GameLook.FPS, l.fps)))
            "mbps" -> g.change(l.copy(mbps = next(GameLook.MBPS, l.mbps)))
            "hdr" -> g.change(l.copy(hdr = !l.hdr))
            "speakers" -> g.change(l.copy(speakers = next(GameLook.SPEAKERS, l.speakers)))
            "child" -> g.forChild = !g.forChild
            "mode" -> return if (g.mode.on) tv(what = TvMode::off) else gameMode()
            "calm" -> { g.mode.look = next(TvLook.entries, g.mode.look); tv { it.change() } }
            "pads" -> return pads()
            "pair" -> return pair(g.pc!!)
            "else" -> return find()
            "forget" -> return chooser.show(FORGET, "Remove ${g.pc?.name}?", "Nothing changes on the PC.", Chooser.Shape.LIST, listOf(Choice("stay", "Keep it"), Choice("forget", "Remove it")))
            "wake" -> if (!g.waking) { say("Waking ${g.pc?.name}"); g.wake { up -> if (up) say("${g.pc?.name} is awake") else say("${g.pc?.name} isn't answering"); redraw() } }
        }
        redraw()
    }

    /** What the PC has said since the list was opened. */
    fun redraw() {
        if (chooser.open && chooser.kind == TOP) chooser.update(rows())
        if (chooser.open && chooser.kind == PAIR && Hub.games.pin.isNotEmpty()) with?.let { chooser.fill(listOf(Choice("stop", "Stop")), how(it)) }
    }

    // The TV's own game mode.

    private var asking: Asking? = null
    private var code = ""

    private fun gameMode() {
        if (Hub.games.mode.kind == TvMode.Kind.SHIELD) {
            chooser.show(ALLOW, "Allow debugging", "Tick Always allow, then choose Allow", Chooser.Shape.LIST, listOf(Choice("stop", "Not now")))
            // Android's own question comes over this one.
            return tv({ ready() }, { why -> Log.w("Harbour", "Game mode: $why"); if (chooser.open && chooser.kind == ALLOW) chooser.fill(listOf(Choice("stop", "OK")), if (why == TvMode.FORGOT) "The TV didn't remember it. Try again, and tick Always allow first." else "It didn't work. Turn on Network debugging in the TV's Developer options.") }) { it.allow() }
        }
        code = ""
        tv({ a -> asking = a; chooser.askCode(CODE, "Type the code the TV shows") }, { why -> say(why.ifEmpty { "The TV isn't answering" }) }) { it.ask() }
    }

    fun digit(key: String) {
        val a = asking ?: return
        if (code.length == Chooser.PIN) return
        code = if (key == "back") code.dropLast(1) else code + key
        chooser.digits = code.length
        chooser.complaint = ""
        if (code.length < Chooser.PIN) return
        val typed = code
        tv({ ready() }, { why -> code = ""; chooser.digits = 0; chooser.complaint = why.ifEmpty { "The TV isn't answering" } }) { it.answer(a, typed) }
    }

    private fun ready() {
        asking = null
        if (chooser.open && (chooser.kind == CODE || chooser.kind == ALLOW)) open("mode")
        say("Game mode will come on with your games")
    }

    private fun pads() {
        val all = ControllerHandler.here()
        chooser.show(PADS, "Controllers", if (all.isEmpty()) "Pair them in the TV's settings, under Remotes and accessories" else "Whoever starts the game is player 1", Chooser.Shape.LIST, all.mapIndexed { i, name -> Choice("$i", name) }.ifEmpty { listOf(Choice("", "None are connected")) })
    }

    /** Back, from a list this opened. False when it's the settings that come next. */
    fun back(kind: String): Boolean {
        when (kind) {
            PADS -> open("pads")
            CODE, ALLOW -> { asking = null; open("mode") }
            FORGET -> open("forget")
            PAIR -> { Hub.games.stop(); if (Hub.games.pc == null) find() else open() }
            FIND -> if (Hub.games.pc != null) open("else") else return false
            else -> return false
        }
        return true
    }

    companion object {
        const val TOP = "gaming"
        const val FIND = "gaming-find"
        private const val PAIR = "gaming-pair"
        private const val PADS = "gaming-pads"
        const val CODE = "gaming-code"
        private const val ALLOW = "gaming-allow"
        private const val FORGET = "gaming-forget"
        val MINE = setOf(TOP, FIND)
        private const val LOOKING = "Looking for your PC"
        private const val NOBODY = "None found. Check it's awake, on this network, and running Rubylight or Sunshine."
    }
}
