package dev.sysmoon.harbour.game

import com.limelight.binding.input.ControllerHandler
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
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
        chooser.show(TOP, Hub.games.pc!!.name, "Left and right change how its games look", Chooser.Shape.LIST, rows(), rows().indexOfFirst { it.id == at }.coerceAtLeast(0))
        Hub.games.refresh(now = true)
    }

    private fun rows(): List<Choice> {
        val g = Hub.games
        val l = g.look
        val pads = ControllerHandler.count()
        return listOfNotNull(
            if (!g.known) Choice("pair", "Pair it with this TV again") else if (g.awake == false) Choice("wake", "Wake it") else null,
            Choice("tall", "Picture", GameLook.size(l.tall), turns = true),
            Choice("fps", "Smoothness", GameLook.often(l.fps), turns = true),
            Choice("mbps", "Data", GameLook.much(l.mbps), turns = true),
            Choice("hdr", "HDR, where the game has it", if (l.hdr) "On" else "Off", turns = true),
            Choice("speakers", "Sound", GameLook.sound(l.speakers), turns = true),
            Choice("pads", "Controllers", if (pads == 0) "None connected" else "$pads connected"),
            if (Hub.silo.profiles.any { it.child }) Choice("child", "Games on a child's profile", if (g.forChild) "Yes" else "No", turns = true) else null,
            Choice("else", "Use a different PC"),
            Choice("forget", "Forget this PC"))
    }

    // Finding one.

    private fun find() {
        found = emptyList()
        looking = true
        chooser.show(FIND, "Gaming PC", LOOKING, Chooser.Shape.LIST, finds())
        Hub.games.find { all ->
            looking = false
            found = all
            if (chooser.open && chooser.kind == FIND) chooser.fill(finds(), if (all.isEmpty()) NOBODY else "Pick the one with your games on")
        }
    }
    private fun finds() = if (looking) listOf(Choice("stop", "Stop looking")) else found.map { Choice("pc:${it.id}", it.name, it.address) } + Choice("again", "Look again") + Choice("phone", "Type its address on your phone")

    // Being let in.

    private fun pair(pc: GamingPc, why: String = "") {
        with = pc
        val pin = Hub.games.pair(pc) { wrong ->
            if (!chooser.open || chooser.kind != PAIR) { if (wrong == null) say("${pc.name} is ready. Its games are under Games.") }
            else if (wrong == null) { chooser.close(); say("${pc.name} is ready. Its games are under Games.") }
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
            PADS -> open("pads")
            FORGET -> { chooser.close(); if (choice.id == "forget") { val name = Hub.games.pc?.name; Hub.games.forget(); say("$name is forgotten. Its games are still on it.") } }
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
            "pads" -> return pads()
            "pair" -> return pair(g.pc!!)
            "else" -> return find()
            "forget" -> return chooser.show(FORGET, "Forget ${g.pc?.name}?", "Its games go from this TV. Nothing on it changes.", Chooser.Shape.LIST, listOf(Choice("stay", "Keep it"), Choice("forget", "Forget it")))
            "wake" -> { say("Waking ${g.pc?.name}"); g.wake { up -> if (up) say("${g.pc?.name} is awake") else say("${g.pc?.name} isn't answering"); redraw() } }
        }
        redraw()
    }

    /** What the PC has said since the list was opened. */
    fun redraw() {
        if (chooser.open && chooser.kind == TOP) chooser.update(rows())
        if (chooser.open && chooser.kind == PAIR && Hub.games.pin.isNotEmpty()) with?.let { chooser.fill(listOf(Choice("stop", "Stop")), how(it)) }
    }

    private fun pads() {
        val all = ControllerHandler.here()
        chooser.show(PADS, "Controllers", if (all.isEmpty()) "Pair them in the TV's own settings, under Remotes and accessories" else "Whoever starts the game is player 1. More can join at any time.", Chooser.Shape.LIST, all.mapIndexed { i, name -> Choice("$i", name) }.ifEmpty { listOf(Choice("", "None are connected")) })
    }

    /** Back, from a list this opened. False when it's the settings that come next. */
    fun back(kind: String): Boolean {
        when (kind) {
            PADS -> open("pads")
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
        private const val FORGET = "gaming-forget"
        val MINE = setOf(TOP, FIND)
        private const val LOOKING = "Looking for a PC with Rubylight or Sunshine on it"
        private const val NOBODY = "None found. It has to be awake, with Rubylight or Sunshine running, on the same network as this TV."
    }
}
