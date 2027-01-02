package dev.sysmoon.harbour.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.About
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Game
import dev.sysmoon.harbour.core.GameAbout
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.GameHost
import dev.sysmoon.harbour.core.GameLook
import dev.sysmoon.harbour.core.GameState
import dev.sysmoon.harbour.core.GameStock
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.NotPaired
import dev.sysmoon.harbour.core.PcGame
import dev.sysmoon.harbour.core.Refusal
import dev.sysmoon.harbour.core.Shot
import dev.sysmoon.harbour.core.SteamHost
import dev.sysmoon.harbour.core.SteamLibrary
import dev.sysmoon.harbour.game.Den
import dev.sysmoon.harbour.game.Dial
import dev.sysmoon.harbour.game.GameActivity
import dev.sysmoon.harbour.game.Line
import dev.sysmoon.harbour.game.TvMode
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.random.Random

/**
 * The gaming PC: whether there is one, whether it's awake, and what's on it to play. Kept on the main thread, and asked about away
 * from it. What it streams it says itself. With the plugin on it there's everything in its Steam library too, and what that all looks like.
 */
class GamesLink(private val context: Context) {
    private val den = Den(context)
    @Volatile var pc: GamingPc? = null
        private set
    /** Null until it's been asked. */
    @Volatile var awake: Boolean? = null
        private set(v) { if (v == true && field != true) { wakes++; Hub.main.post { Hub.art.retryFailed(); Hub.changed() } }; field = v }
    /** Goes up each time it's found to be awake. Whatever couldn't be had from it before is worth asking for again. */
    @Volatile var wakes = 0
        private set
    var look = GameLook()
        private set
    /** False once it's said that it doesn't know this TV. */
    var known = true
        private set
    private var streamed = emptyList<PcGame>()
    private var library = SteamLibrary.NONE
    private var played = emptyMap<String, Long>()
    /** Those two as one. */
    var games = emptyList<Game>()
        private set
    /** The same by [Game.key]. */
    private var found = emptyMap<String, Game>()
    /** Others in the family have every copy of these. */
    private var taken = emptyMap<String, String>()
    private var art = emptyMap<Int, String>()
    private var running = 0
    private var asked = 0L
    private var listed = 0L
    private var asking = false
    /** How many times in a row the plugin hasn't answered from a PC that's awake. */
    private var missed = 0
    /** The PIN that's waiting to be typed in on the PC, while two are being paired. */
    @Volatile var pin = ""
        private set
    /** Which one that's for, and what went wrong the last time. */
    var pairing: GamingPc? = null
        private set
    var trouble = ""
        private set
    /** Whoever is at the PC has been asked whether to let this TV in. */
    var nodding = false
        private set
    @Volatile private var host: GameHost? = null

    /** Games are for a child only if somebody has said so. Until a PIN is entered it could be one. */
    val here get() = pc != null && (!Hub.silo.young || forChild)
    var forChild: Boolean
        get() = Hub.prefs.getBoolean("games.child", false)
        set(v) { Hub.prefs.edit().putBoolean("games.child", v).apply(); publish(); Hub.changed() }

    private class Kept(val pc: GamingPc?, val streamed: List<PcGame>, val library: SteamLibrary, val played: Map<String, Long>, val look: GameLook, val art: Map<Int, String>, val games: List<Game>) { val found = games.associateBy { it.key } }

    /** On a worker. */
    private fun kept(pc: GamingPc?): Kept { val g = den.games; val l = den.library; val t = den.played; return Kept(pc, g, l, t, den.look, faces(g), Game.all(g, l, t)) }
    private fun take(k: Kept) { streamed = k.streamed; library = k.library; played = k.played; look = k.look; art = k.art; games = k.games; found = k.found }

    /** What was there last time, to have it up straight away. */
    fun restore() = Hub.background("Games") {
        mode.load()
        val k = kept(den.pc)
        Hub.main.post { if (pc == null) { pc = k.pc; take(k); publish(); if (k.pc != null) refresh() } }
    }

    private fun cards() = GameCards(checkNotNull(pc), GameState(running, awake, known, taken)) { art[it.id].orEmpty() }

    /** Changes with anything that a game's own page says, which could be of a game that isn't on the home screen. */
    var news = 0
        private set
    private var said: List<Any?> = emptyList()

    private fun publish() {
        // How long ago something was played is said in days.
        val now = listOf(pc, running, awake, known, taken, library.mark, streamed, played, art, LocalDate.now())
        if (now == said) return
        said = now
        news++
        dealt = null
        val before = Hub.shelves[Hub.GAMES]
        Hub.lay(Hub.GAMES, if (pc == null) emptyList() else cards().rows(games, library.sets), save = null)
        if (Hub.shelves[Hub.GAMES] === before) Hub.changed()
    }

    // All of them, wherever they're asked for.

    private var dealt: Map<String, Card>? = null
    private fun dealt(): Map<String, Card> = dealt ?: (if (pc == null) emptyMap() else cards().let { c -> games.associate { it.key to c.card(it) } }).also { dealt = it }
    /** Every game as a card, in order of name. */
    val all: Collection<Card> get() = dealt().values
    /** [card] as it is now. */
    fun card(card: Card): Card = game(card)?.let { cards().card(it) } ?: card
    fun game(card: Card): Game? = found[GameCards.key(card)]
    fun taken(card: Card) = GameCards.key(card).let { it != null && it in taken && !GameCards.on(card) }
    /** Who has the last copy of it, in a few words, or nothing if there's one to play. */
    fun whose(card: Card) = if (taken(card)) GameCards.taken(taken[GameCards.key(card)].orEmpty()) else ""
    /** Where one that isn't on the PC could be put on it from the sofa: Steam itself, if that can be streamed. */
    val shop: Card? get() = games.firstOrNull { it.ready && it.loose && it.name.contains("steam big picture", true) }?.let { cards().card(it) }
    /** For going through them all: see [dev.sysmoon.harbour.core.Aisle]. */
    val stock = GameStock({ games }, { library.sets }) { cards().card(it) }

    // How it is.

    /** Asks how it is, and what's on it if that hasn't been asked for a while. Never wakes it. */
    fun refresh(now: Boolean = false) {
        val p = pc ?: return
        if (asking || !now && SystemClock.elapsedRealtime() - asked < AGAIN) return
        asking = true
        asked = SystemClock.elapsedRealtime()
        val list = now || listed == 0L || asked - listed > LIST_AGAIN
        val mark = library.mark
        Hub.gaming.execute { runCatching { look(p, list, mark) }.onFailure { Log.w("Harbour", "The PC: ${it.message}"); Hub.main.post { asking = false } } }
    }

    /** On a worker. */
    private fun look(p: GamingPc, list: Boolean, mark: String) {
        val h = runCatching { Dial.to(den.passport(), p) }.getOrNull()
        val i = runCatching { h!!.info() }
        // It may have been given another address while a game was being started, so what's kept is what counts.
        val fresh = if (i.isFailure) den.pc?.takeIf { it.id == p.id && it.address != p.address } else null
        val told = i.exceptionOrNull() !is NotPaired && i.getOrNull()?.paired != false
        val met = i.getOrNull()?.let { den.heard(p, it) }
        val g = if (i.isSuccess && told && list) runCatching { h!!.games(i.getOrThrow().knows) }.getOrNull() else null
        if (g != null) den.games = g
        Hub.main.post {
            if (pc?.id != p.id) return@post
            if (met != null) pc = pc?.copy(mac = met.mac)
            known = told
            awake = i.isSuccess || !told && fresh == null
            // Asleep, it still has whatever it had.
            i.getOrNull()?.let { running = it.game }
            if (fresh == null) publish()
        }
        // With the plugin on it, there's what Steam knows as well.
        val steam = if (i.isSuccess && told) steam(p) else null
        val s = runCatching { checkNotNull(steam).now() }
        val l = if (s.isSuccess && s.getOrThrow().mark != mark) runCatching { steam!!.library() }.onFailure { Log.w("Harbour", "Library: ${it.javaClass.simpleName} ${it.message}") }.getOrNull() else null
        if (l != null) den.library = l
        // It takes a while to be there after the PC has woken, and Steam may be starting again. Gone for good is another matter.
        val gone = steam != null && s.isFailure && (s.exceptionOrNull() is NotPaired || ++missed >= MISSES)
        if (s.isSuccess) missed = 0
        if (gone && mark.isNotEmpty()) den.library = SteamLibrary.NONE
        val k = kept(null)
        Hub.main.post {
            asking = false
            if (pc?.id != p.id) return@post
            if (fresh != null) { pc = fresh; asked = 0; return@post refresh() }
            if (g != null) listed = SystemClock.elapsedRealtime()
            taken = s.getOrNull()?.taken.orEmpty()
            take(k)
            publish()
            if (g != null && h != null) boxes(h, g)
            if (s.isSuccess) ahead()
        }
    }

    /** The one line to the plugin, for as long as it's the same PC in the same place. */
    private var line: Pair<GamingPc, SteamHost>? = null
    @Synchronized private fun steam(p: GamingPc): SteamHost = line?.takeIf { it.first == p }?.second ?: Dial.steam(den.passport(), p).also { line = p to it }

    /** The game has said what the PC is running now, or that it's closed. */
    fun running(game: Int) {
        running = game
        if (game != 0) awake = true
        publish()
        // It has been played now, which moves it along.
        if (game != 0) Hub.gaming.execute { val k = kept(null); Hub.main.post { if (pc != null) { take(k); publish() } } }
    }

    /** Main thread, and whoever is asking has seen what's at stake. */
    fun close(done: (Boolean) -> Unit) = ask({ it.quit(); true }) { ok -> if (ok == true) running(0); done(ok == true) }

    /** It's being woken, which can take a minute or two. */
    var waking = false
        private set

    /** Main thread. Asked for again before the first has come to anything, it's still the first. */
    fun wake(done: (Boolean) -> Unit) {
        val p = pc ?: return
        if (waking) return
        waking = true
        Hub.gaming.execute {
            val up = runCatching { val me = den.passport(); (1..WAKES).any { Dial.wake(p); Thread.sleep(PAUSE); runCatching { Dial.to(me, p).info() }.isSuccess } }.getOrDefault(false)
            Hub.main.post { waking = false; if (up) awake = true; publish(); done(up); if (up) refresh(now = true) }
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
        nodding = false
        Hub.pages.execute {
            val r = runCatching { Dial.to(den.passport(), with.copy(cert = "")).also { host = it }.pair(mine, NAME) }
            if (pin == mine && r.isSuccess) { if (den.pc?.id != with.id) den.forget(); den.pc = r.getOrThrow() }
            Hub.main.post {
                if (pin != mine) return@post
                pin = ""
                host = null
                pairing = null
                nodding = false
                trouble = r.exceptionOrNull()?.let { said(it, with.name) }.orEmpty()
                r.exceptionOrNull()?.let { Log.w("Harbour", "Pairing: ${it.javaClass.simpleName} ${it.message}") }
                r.getOrNull()?.let { if (pc?.id != it.id) { empty(); running = 0 }; pc = it; awake = true; known = true; asked = 0; listed = 0; publish(); Hub.changed(); refresh(now = true) }
                done(trouble.ifEmpty { null })
            }
        }
        // With the plugin on it, one press over there does instead of typing. Whichever comes first.
        Hub.pages.execute {
            val s = runCatching { Dial.steam(den.passport(), with.copy(cert = "")) }.getOrNull()
            if (s == null || !runCatching { s.asks() }.getOrDefault(false) || pin != mine) return@execute
            Hub.main.post { if (pin == mine) { nodding = true; Hub.changed() } }
            val no = runCatching { s.ask(mine, NAME) }.getOrDefault(Refusal.NOBODY)
            Hub.main.post {
                if (pin != mine || no == null) return@post
                nodding = false
                if (no == Refusal.NO) { stop(); trouble = "Declined on ${with.name}"; done(trouble) }
                Hub.changed()
            }
        }
        return mine
    }

    /** What was there was another PC's. */
    private fun empty() { streamed = emptyList(); library = SteamLibrary.NONE; games = emptyList(); found = emptyMap(); played = emptyMap(); art = emptyMap(); taken = emptyMap(); missed = 0 }

    private fun said(e: Throwable, name: String) = when (e) {
        is dev.sysmoon.harbour.core.WrongPin -> "Wrong PIN. Try again."
        is dev.sysmoon.harbour.core.PcSaysNo -> e.message?.takeIf { it.isNotEmpty() } ?: "$name wouldn't pair"
        is java.net.SocketTimeoutException -> "Nobody typed it in on $name"
        else -> "$name stopped answering"
    }

    /** They've thought better of it. */
    fun stop() { pin = ""; pairing = null; nodding = false; trouble = ""; host?.hangUp(); host = null }

    fun forget() {
        stop()
        pc = null; empty(); running = 0; awake = null; known = true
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

    /** On a worker. A picture that only the PC has: see [dev.sysmoon.harbour.core.SteamGame.picture]. Asleep, it doesn't keep anybody waiting. */
    fun picture(address: String): ByteArray {
        val p = pc
        if (p == null || awake != true) throw IOException("it's asleep")
        return steam(p).picture(address)
    }

    /** Main thread. Has what's on the rows here before anybody gets to it, then every box, so that they're all there to go through while it's asleep. A few at a time, as others are waiting too. */
    private fun ahead() {
        if (fetching) return
        val rows = Hub.whole[Hub.GAMES].flatMap { it.cards }
        val first = rows.flatMap { listOf(it.art, it.behind, it.logo) } + games.mapNotNull { it.steam?.picture(Shot.COVER) }
        val left = ArrayDeque(first.filter { it.startsWith(dev.sysmoon.harbour.core.Steam.PICTURE) }.distinct())
        fun some() { Hub.slow.execute {
            var n = 0; var wrong = 0
            // Whoever is playing wants the network to themselves.
            while (left.isNotEmpty() && n < FEW && wrong < 3 && awake == true && !Line.playing) { val a = left.removeFirst(); if (Hub.art.here(a)) continue; n++; if (runCatching { Hub.art.file(a) }.isFailure) wrong++ }
            Hub.main.post { if (n == FEW && wrong < 3 && awake == true && !Line.playing) some() else fetching = false }
        } }
        fetching = true
        some()
    }
    private var fetching = false

    /** Main thread. What there is to say about [g]. It's told at once what's known already, and again if there turns out to be more. */
    fun about(g: Game, got: (About) -> Unit) {
        val s = g.steam ?: return got(told(g, null))
        val p = pc
        Hub.pages.execute {
            val had = den.about(s.id)
            Hub.main.post { got(told(g, had)) }
            if (had != null || p == null || awake != true) return@execute
            val said = runCatching { steam(p).about(s.id) }.getOrNull() ?: return@execute
            den.about(s.id, said)
            Hub.main.post { got(told(g, said)) }
        }
    }

    private fun told(g: Game, said: GameAbout?): About {
        val s = g.steam
        val out = s?.released?.takeIf { it > 0 }?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
        return About(g.key, "game", g.name, year = out?.year ?: 0, kinds = said?.tags.orEmpty(), overview = said?.text.orEmpty(), score = s?.score?.takeIf { it > 0 }?.let { "$it%" }.orEmpty(), logo = s?.picture(Shot.LOGO).orEmpty(), played = g.history(),
            lines = listOf(out?.let { "Came out ${it.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.UK))}" }.orEmpty(), said?.by?.takeIf { it.isNotEmpty() }?.let { "Made by $it" }.orEmpty(),
                if (s?.couch == true) "Local multiplayer" else "", s?.score?.takeIf { it > 0 }?.let { "$it% positive on Steam" }.orEmpty(), said?.from?.takeIf { it.isNotEmpty() }?.let { "What it's about is from $it" }.orEmpty()).filter { it.isNotEmpty() })
    }

    /** What to have up while [card] starts, if there's nothing better. */
    fun behind(card: Card): File? = art[GameCards.id(card)]?.let(::behind)
    private fun behind(box: String) = File(box.removeSuffix(BOX) + ".jpg")

    /** The TV's own game mode. */
    val mode = TvMode(context, den)
    /** Opens a game with [then], once a TV that has to know beforehand does. */
    fun ready(then: () -> Unit) {
        if (!mode.on || mode.kind != TvMode.Kind.SHIELD) return then()
        var gone = false
        val go = Runnable { if (!gone) { gone = true; then() } }
        // Not behind whatever else is being fetched.
        Thread({ mode.before(); Hub.main.post(go) }, "game mode").start()
        Hub.main.postDelayed(go, TvMode.WORTH)
    }
    /** Some while after a game, with [bright] when what's on is in HDR: whatever the TV wasn't told then. */
    fun settle(bright: Boolean) { if (mode.on && !Line.playing) Hub.background("Game mode") { mode.settle(bright) } }

    /** [behind] is what's up already, and [logo] the game's own lettering, if that's here. */
    fun open(card: Card, pad: Int, behind: File?, logo: File?) = GameActivity.of(context, checkNotNull(GameCards.id(card)), card.title, behind?.path.orEmpty(), pad, Hub.silo.profile?.child == true, logo?.path.orEmpty())

    companion object {
        /** What the PC calls this TV, in its list of who's allowed in. */
        private val NAME = "Harbour on ${android.os.Build.MODEL}"
        private const val BOX = ".box"
        private const val NOTHING = 0x7FFFFFF0
        private const val AGAIN = 15_000L
        private const val LIST_AGAIN = 10 * 60_000L
        private const val WAKES = 45
        /** About five minutes of asking. */
        private const val MISSES = 5
        /** Pictures fetched in one go. */
        private const val FEW = 12
        internal var PAUSE = 1_000L
    }
}
