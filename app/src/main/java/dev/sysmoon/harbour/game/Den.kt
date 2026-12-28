package dev.sysmoon.harbour.game

import android.content.Context
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.Passport
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.Sunshine
import dev.sysmoon.harbour.core.Waking
import org.json.JSONObject
import java.io.File

/**
 * What this TV knows about the gaming PC. It's in files of its own because a game runs apart from the home screen, and both
 * want it. Each is put in place whole, so neither ever reads half of one. Not on the main thread.
 */
class Den(context: Context) {
    private val dir = File(context.filesDir, "games")
    val pictures = File(dir, "art")

    /** The PC, if there is one that has let this TV in. */
    var pc: GamingPc?
        get() = read("pc.json")?.let(GamingPc::load)?.takeIf { it.paired }
        set(v) { if (v == null) File(dir, "pc.json").delete() else write("pc.json", v.save()) }

    var look: GameLook
        get() = GameLook.load(read("look.json").orEmpty())
        set(v) = write("look.json", v.save())

    var games: List<PcGame>
        get() = GameCards.load(read("games.json").orEmpty())
        set(v) = write("games.json", GameCards.save(v))

    /** When each was last played here. */
    var played: Map<Int, Long>
        get() = runCatching { JSONObject(read("played.json").orEmpty()).let { o -> o.keys().asSequence().associate { it.toInt() to o.getLong(it) } } }.getOrDefault(emptyMap())
        set(v) = write("played.json", JSONObject(v.mapKeys { "${it.key}" }).toString())

    /** What this TV shows to be let in. Made the first time it's wanted, and only here: whoever has it can use the PC as this TV can. */
    fun passport(): Passport = synchronized(MAKING) { read("passport")?.let(Passport::load) ?: Passport.make().also { write("passport", it.save()) } }

    /** How many times they've been told how to get to the menu. */
    var told: Int
        get() = read("told")?.toIntOrNull() ?: 0
        set(v) = write("told", "$v")

    /** Forgets the PC and all that was on it. The passport stays: it's this TV's. */
    fun forget() { for (f in listOf("pc.json", "games.json", "played.json")) File(dir, f).delete(); pictures.deleteRecursively() }

    private fun read(name: String) = runCatching { File(dir, name).readText() }.getOrNull()
    private fun write(name: String, what: String) {
        dir.mkdirs()
        val part = File.createTempFile("part", null, dir)
        part.writeText(what)
        if (!part.renameTo(File(dir, name))) part.delete()
    }

    private companion object { val MAKING = Any() }
}

/** How a PC is got hold of. A test has its own. */
object Dial {
    var to: (Passport, GamingPc) -> GameHost = ::Sunshine
    var wake: (GamingPc) -> Unit = Waking::wake
    /** Everything in the house, or only that one, wherever it is now. */
    var look: (Passport, GamingPc?) -> List<GamingPc> = { me, known -> Waking.look(me, known) }
    var at: (Passport, String) -> List<GamingPc> = { me, address -> Waking.at(me, address) }
}
