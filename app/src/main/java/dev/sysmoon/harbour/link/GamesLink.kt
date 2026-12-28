package dev.sysmoon.harbour.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.NotPaired
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.game.Den
import dev.sysmoon.harbour.game.Dial
import dev.sysmoon.harbour.game.GameActivity
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random

/** The gaming PC: whether there is one, whether it's awake, and what's on it to play. Kept on the main thread, and asked about away from it. */
class GamesLink(private val context: Context) {
    private val den = Den(context)
    var pc: GamingPc? = null
        private set
    /** Null until it's been asked. */
    var awake: Boolean? = null
        private set
    var look = GameLook()
        private set
    /** False once it's said that it doesn't know this TV. */
    var known = true
        private set
    var games = emptyList<PcGame>()
        private set
    private var played = emptyMap<Int, Long>()
    private var art = emptyMap<Int, String>()
    private var running = 0
    private var asked = 0L
    private var listed = 0L
    private var asking = false
    /** The PIN that's waiting to be typed in on the PC, while two are being paired. */
    @Volatile var pin = ""
        private set
    /** Which one that's for, and what went wrong the last time. */
    var pairing: GamingPc? = null
        private set
    var trouble = ""
        private set
    @Volatile private var host: GameHost? = null

    /** Games are for a child only if somebody has said so. Until a PIN is entered it could be one. */
    val here get() = pc != null && (!Hub.silo.young || forChild)
    var forChild: Boolean
        get() = Hub.prefs.getBoolean("games.child", false)
        set(v) { Hub.prefs.edit().putBoolean("games.child", v).apply(); publish(); Hub.changed() }

    /** What was there last time, to have it up straight away. */
    fun restore() = Hub.background("Games") {
        val p = den.pc; val g = den.games; val t = den.played; val l = den.look; val a = faces(g)
        Hub.main.post { if (pc == null) { pc = p; games = g; played = t; look = l; art = a; publish(); if (p != null) refresh() } }
    }

    private fun publish() {
        val p = pc
        Hub.lay(Hub.GAMES, if (p == null) emptyList() else listOf(Row("only", "", GameCards.row(p, games, played, running, awake, known) { art[it].orEmpty() })), save = null)
    }

    /** Asks how it is, and what's on it if that hasn't been asked for a while. Never wakes it. */
    fun refresh(now: Boolean = false) {
        val p = pc ?: return
        if (asking || !now && SystemClock.elapsedRealtime() - asked < AGAIN) return
        asking = true
        asked = SystemClock.elapsedRealtime()
        val list = now || listed == 0L || asked - listed > LIST_AGAIN
        Hub.gaming.execute {
            val h = runCatching { Dial.to(den.passport(), p) }.getOrNull()
            val i = runCatching { h!!.info() }
            // It may have been given another address while a game was being started, so what's kept is what counts.
            val fresh = if (i.isFailure) den.pc?.takeIf { it.id == p.id && it.address != p.address } else null
            val told = i.exceptionOrNull() !is NotPaired && i.getOrNull()?.paired != false
            val g = if (i.isSuccess && told && list) runCatching { h!!.games(i.getOrThrow().knows) }.getOrNull() else null
            if (g != null) { den.games = g }
            val t = den.played
            val l = den.look
            Hub.main.post {
                asking = false
                if (pc?.id != p.id) return@post
                if (fresh != null) { pc = fresh; asked = 0; return@post refresh() }
                known = told
                awake = i.isSuccess || !told
                // Asleep, it still has whatever it had.
                i.getOrNull()?.let { running = it.game }
                played = t
                look = l
                if (g != null) { games = g; listed = SystemClock.elapsedRealtime() }
                publish()
                if (g != null && h != null) boxes(h, g)
            }
        }
    }

    /** The game has said what the PC is running now, or that it's closed. */
    fun running(game: Int) {
        running = game
        if (game != 0) { played = played + (game to System.currentTimeMillis()); awake = true }
        publish()
    }

    /** Main thread, and whoever is asking has seen what's at stake. */
    fun close(done: (Boolean) -> Unit) = ask({ it.quit(); true }) { ok -> if (ok == true) running(0); done(ok == true) }

    fun wake(done: (Boolean) -> Unit) {
        val p = pc ?: return
        Hub.gaming.execute {
            val me = den.passport()
            var up = false
            for (n in 1..WAKES) { Dial.wake(p); Thread.sleep(PAUSE); up = runCatching { Dial.to(me, p).info() }.isSuccess; if (up) break }
            Hub.main.post { if (up) awake = true; publish(); done(up); if (up) refresh(now = true) }
        }
    }

    fun change(next: GameLook) {
        look = next
        Hub.gaming.execute { den.look = next }
    }

    // Finding one, and being let in.

    /** On a worker. Every gaming PC in the house, or what's at [address]. */
    fun find(address: String): List<GamingPc> = den.passport().let { me -> if (address.isEmpty()) Dial.look(me, null) else Dial.at(me, address) }
    fun find(got: (List<GamingPc>) -> Unit) = Hub.gaming.execute { val all = runCatching { find("") }.getOrDefault(emptyList()); Hub.main.post { got(all) } }

    /** Main thread. Gives the PIN to be typed in on the PC, and [done] says what was wrong, or null once this TV has been let in. */
    fun pair(with: GamingPc, done: (String?) -> Unit): String {
        stop()
        val mine = "%04d".format(Random.nextInt(10_000))
        pin = mine
        pairing = with
        Hub.pages.execute {
            val r = runCatching { Dial.to(den.passport(), with.copy(cert = "")).also { host = it }.pair(mine, NAME) }
            if (pin == mine && r.isSuccess) { if (den.pc?.id != with.id) den.forget(); den.pc = r.getOrThrow() }
            Hub.main.post {
                if (pin != mine) return@post
                pin = ""
                host = null
                pairing = null
                trouble = r.exceptionOrNull()?.let { said(it, with.name) }.orEmpty()
                r.exceptionOrNull()?.let { Log.w("Harbour", "Pairing: ${it.javaClass.simpleName} ${it.message}") }
                r.getOrNull()?.let { if (pc?.id != it.id) { games = emptyList(); played = emptyMap(); art = emptyMap(); running = 0 }; pc = it; awake = true; known = true; asked = 0; listed = 0; publish(); Hub.changed(); refresh(now = true) }
                done(trouble.ifEmpty { null })
            }
        }
        return mine
    }

    private fun said(e: Throwable, name: String) = when (e) {
        is dev.sysmoon.harbour.core.WrongPin -> "That wasn't the PIN. Try it again."
        is dev.sysmoon.harbour.core.PcSaysNo -> e.message?.takeIf { it.isNotEmpty() } ?: "$name wouldn't pair"
        is java.net.SocketTimeoutException -> "Nobody typed it in on $name"
        else -> "$name stopped answering"
    }

    /** They've thought better of it. */
    fun stop() { pin = ""; pairing = null; trouble = ""; host?.hangUp(); host = null }

    fun forget() {
        stop()
        pc = null; games = emptyList(); played = emptyMap(); art = emptyMap(); running = 0; awake = null; known = true
        Hub.gaming.execute { den.forget() }
        publish()
        Hub.changed()
    }

    private fun <T> ask(what: (GameHost) -> T, then: (T?) -> Unit) {
        val p = pc ?: return then(null)
        Hub.gaming.execute { val r = runCatching { what(Dial.to(den.passport(), p)) }.getOrNull(); Hub.main.post { then(r) } }
    }

    // What they look like.

    /** On a worker. Which box each has here already. */
    private fun faces(all: List<PcGame>): Map<Int, String> {
        val names = den.pictures.list().orEmpty()
        return all.mapNotNull { g -> names.firstOrNull { it.startsWith("${g.id}-") && it.endsWith(BOX) }?.let { g.id to File(den.pictures, it).path } }.toMap()
    }

    /**
     * Fetches the boxes there aren't here yet, and makes a soft picture of each for behind its name as it starts. Rubylight says
     * when one has changed. With anything else they all have to be fetched to find out, and one that comes for a game there
     * isn't is what it sends when it has nothing better: a plain card with the name on is better than that.
     */
    private fun boxes(h: GameHost, all: List<PcGame>) = Hub.slow.execute {
        val dull = if (all.any { it.uuid.isEmpty() }) runCatching { h.poster(NOTHING) }.getOrNull()?.let(::print) else null
        val had = den.pictures.list().orEmpty().toHashSet()
        for (g in all) {
            val told = if (g.uuid.isEmpty()) null else g.box?.filter(Char::isLetterOrDigit).orEmpty()
            if (told != null && (told.isEmpty() || "${g.id}-$told$BOX" in had)) { if (told.isEmpty()) had.filter { it.startsWith("${g.id}-") }.forEach { File(den.pictures, it).delete() }; continue }
            val box = runCatching { h.poster(g.id) }.getOrNull() ?: continue
            val print = told ?: print(box)
            val name = "${g.id}-$print$BOX"
            if (print != dull && name in had) continue
            had.filter { it.startsWith("${g.id}-") }.forEach { File(den.pictures, it).delete() }
            if (print == dull) continue
            runCatching {
                den.pictures.mkdirs()
                val file = File(den.pictures, name)
                val part = File.createTempFile("part", null, den.pictures)
                part.writeBytes(box)
                Art.behind(part).let { b -> behind(file.path).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) } }
                part.renameTo(file)
            }.onFailure { Log.w("Harbour", "No box for ${g.name}: ${it.message}") }
        }
        den.pictures.listFiles()?.filter { f -> all.none { f.name.startsWith("${it.id}-") } }?.forEach { it.delete() }
        val a = faces(all)
        Hub.main.post { if (a != art) { art = a; publish() } }
    }

    private fun print(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).take(6).joinToString("") { "%02x".format(it) }

    /** What to have up while [card] starts. */
    fun behind(card: Card): File? = card.art.takeIf { it.isNotEmpty() }?.let(::behind)
    private fun behind(box: String) = File(box.removeSuffix(BOX) + ".jpg")

    fun open(card: Card, pad: Int) = GameActivity.of(context, checkNotNull(GameCards.id(card)), card.title, behind(card)?.path.orEmpty(), pad, Hub.silo.profile?.child == true)

    companion object {
        /** What the PC calls this TV, in its list of who's allowed in. */
        private val NAME = "Harbour on ${android.os.Build.MODEL}"
        private const val BOX = ".box"
        private const val NOTHING = 0x7FFFFFF0
        private const val AGAIN = 15_000L
        private const val LIST_AGAIN = 10 * 60_000L
        private const val WAKES = 45
        internal var PAUSE = 1_000L
    }
}
