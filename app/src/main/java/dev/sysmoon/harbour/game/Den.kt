package dev.sysmoon.harbour.game

import android.content.Context
import android.util.Log
import dev.sysmoon.harbour.core.Adb
import dev.sysmoon.harbour.core.AdbKey
import dev.sysmoon.harbour.core.GameAbout
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.Passport
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.PcInfo
import dev.sysmoon.harbour.core.Philips
import dev.sysmoon.harbour.core.Steam
import dev.sysmoon.harbour.core.SteamHost
import dev.sysmoon.harbour.core.SteamLibrary
import dev.sysmoon.harbour.core.Sunshine
import dev.sysmoon.harbour.core.TvLook
import dev.sysmoon.harbour.core.TvPass
import dev.sysmoon.harbour.core.TvPicture
import dev.sysmoon.harbour.core.Waking
import org.json.JSONObject
import java.io.File
import java.util.Base64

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

    /** [from] has said what it is. What wakes it is the network card it answers on, and that's another one once it has been moved to a cable. */
    fun heard(from: GamingPc, said: PcInfo): GamingPc {
        if (!said.paired || said.mac.isEmpty() || said.mac == from.mac) return from
        // Only that: where it is could have been found out by the other half meanwhile.
        pc?.takeIf { it.id == from.id && it.mac != said.mac }?.let { pc = it.copy(mac = said.mac) }
        return from.copy(mac = said.mac)
    }

    var look: GameLook
        get() = GameLook.load(read("look.json").orEmpty())
        set(v) { write("look.json", v.save()); File(dir, "plain").delete() }

    var games: List<PcGame>
        get() = GameCards.load(read("games.json").orEmpty())
        set(v) = write("games.json", GameCards.save(v))

    /** Everything in the PC's Steam library, as it was the last time it said. */
    var library: SteamLibrary
        get() = runCatching { SteamLibrary.load(checkNotNull(read("library.json"))) }.getOrDefault(SteamLibrary.NONE)
        set(v) { if (v.games.isEmpty()) File(dir, "library.json").delete() else write("library.json", v.save()) }

    /** What a game is about, once it has been asked for: see [SteamHost.about]. */
    fun about(id: String): GameAbout? = runCatching { GameAbout.load(checkNotNull(read("about/$id"))) }.getOrNull()
    fun about(id: String, said: GameAbout) = write("about/$id", said.save())

    /** When each was last played here, by [PcGame.key], in milliseconds. */
    var played: Map<String, Long>
        get() = runCatching { JSONObject(read("played.json").orEmpty()).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }.getOrDefault(emptyMap())
        set(v) = write("played.json", JSONObject(v).toString())

    /** What this TV shows to be let in. Made the first time it's wanted, and only here: whoever has it can use the PC as this TV can. */
    fun passport(): Passport = synchronized(MAKING) { read("passport")?.let(Passport::load) ?: Passport.make().also { write("passport", it.save()) } }

    /** What the PC last said of its HDR: how bright its screen goes, and such. */
    var hdr: ByteArray?
        get() = read("hdr")?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
        set(v) { if (v == null) File(dir, "hdr").delete() else write("hdr", Base64.getEncoder().encodeToString(v)) }

    /** This TV's decoder gave up on a game's picture, so until then, in milliseconds, it's given the oldest and safest kind. Choosing another [look] ends that. */
    var plain: Long
        get() = read("plain")?.toLongOrNull() ?: 0
        set(v) = write("plain", "$v")

    // What there is to the TV's own game mode: see [TvMode].

    /** What a Philips TV knows Harbour by. */
    var tv: TvPass?
        get() = read("tv.json")?.let(TvPass::load)
        set(v) { if (v == null) File(dir, "tv.json").delete() else write("tv.json", v.save()) }
    /** And how it's to look when there's no game on. */
    var calm: TvLook
        get() = TvLook.entries.firstOrNull { it.name == read("calm") } ?: TvLook.AI
        set(v) = write("calm", v.name)
    /** What a Shield's debugging knows Harbour by, and whether somebody has said yes to it. */
    fun adb(): AdbKey = synchronized(MAKING) { read("adb")?.let(AdbKey::load) ?: AdbKey.make().also { write("adb", it.save()) } }
    var listed: Boolean
        get() = File(dir, "listed").exists()
        set(v) = mark("listed", v)
    /** The TV still has a game's picture, for HDR or for everything else. */
    fun owes(bright: Boolean) = File(dir, if (bright) "owes-hdr" else "owes").exists()
    fun owe(bright: Boolean, on: Boolean) = mark(if (bright) "owes-hdr" else "owes", on)
    private fun mark(name: String, on: Boolean) { if (on) write(name, "") else File(dir, name).delete() }

    /** How many times they've been told how to get to the menu. */
    var told: Int
        get() = read("told")?.toIntOrNull() ?: 0
        set(v) = write("told", "$v")

    /** Forgets the PC and all that was on it. The passport stays: it's this TV's. */
    fun forget() { for (f in listOf("pc.json", "games.json", "library.json", "played.json", "hdr")) File(dir, f).delete(); pictures.deleteRecursively(); File(dir, "about").deleteRecursively() }

    private fun read(name: String) = runCatching { File(dir, name).readText() }.getOrNull()
    private fun write(name: String, what: String) {
        var part: File? = null
        // With no room left on the TV it stays as it was. Nothing in here is worth stopping a game for.
        runCatching {
            File(dir, name).parentFile!!.mkdirs()
            part = File.createTempFile("part", null, dir).also { it.writeText(what) }
            if (part!!.renameTo(File(dir, name))) part = null
        }.onFailure { Log.w("Harbour", "Keeping $name: ${it.message}") }
        part?.delete()
    }

    private companion object { val MAKING = Any() }
}

/** How a PC is got hold of. A test has its own. */
object Dial {
    var to: (Passport, GamingPc) -> GameHost = ::Sunshine
    /** The plugin on it that knows its Steam library, if there is one. */
    var steam: (Passport, GamingPc) -> SteamHost = { me, pc -> Steam(me, pc) }
    var wake: (GamingPc) -> Unit = Waking::wake
    /** A TV that can be told how to look, and one that has to be told by its own command line. */
    var tv: (TvPass?) -> TvPicture = { Philips(pass = it) }
    var shell: (AdbKey, String, Int) -> String = { key, what, patience -> Adb(key).run(what, patience) }
    /** Everything in the house, or only that one, wherever it is now. */
    var look: (Passport, GamingPc?) -> List<GamingPc> = { me, known -> Waking.look(me, known) }
    var at: (Passport, String) -> List<GamingPc> = { me, address -> Waking.at(me, address) }
}
