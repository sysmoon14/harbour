package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.net.Detour
import dev.sysmoon.harbour.tv.net.Shut
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * The VPN, for as long as it's turned on: signing in, a server, and the tunnel to it, which is a program of its own (see ../tunnel). If
 * any of it goes, it's all begun again: with another server in the same place, and then with others in the same country, until the one
 * that was chosen is back. Whoever needs it meanwhile waits a little, and is then told that it isn't there. Nobody is ever let past
 * without it.
 */
class Vpn(private val kept: Kept, private val pia: Pia = Pia(), private val program: String = System.getenv("TUNNEL") ?: "/opt/channels/tunnel", private val backMs: Long = 10 * 60_000L) {
    /** [country] is where [region] was when last heard of, for when PIA no longer has it. */
    @Serializable
    data class Choice(val on: Boolean = false, val user: String = "", val password: String = "", val region: String = "", val country: String = "")
    /** What a login was good for, [at] a time. */
    @Serializable
    data class Signed(val token: String, val at: Long)

    enum class Stage { OFF, CONNECTING, UP, DOWN }
    /** [place] is where its other end is, [instead] of where it was meant to be if that couldn't be had, and [trouble] what last went wrong, if it isn't up. [stuck]: it's for somebody to put right. */
    class Standing(val stage: Stage, val place: String? = null, val trouble: String? = null, val stuck: Boolean = false, val instead: String? = null) { val since = System.currentTimeMillis() }
    @Volatile var standing = Standing(Stage.OFF)
        private set

    /** What has become of it, the last of it first. */
    class Event(val at: Long, val what: String)
    @Volatile var lately = emptyList<Event>()
        private set
    private fun note(what: String, bad: Boolean = false) {
        if (bad) Logs.w(TAG, what) else Logs.i(TAG, what)
        // The same thing again and again is only worth saying once.
        if (lately.firstOrNull()?.what != what) lately = (listOf(Event(System.currentTimeMillis(), what)) + lately).take(12)
    }

    val on get() = kept.now.vpn.on
    private val detour = Detour(::door)
    /** For whatever is to go through it. Null is that there's no need. */
    val round get() = if (on) detour.http else null
    fun line(host: String, port: Int) = detour.line(host, port, PATIENCE_MS)

    private val lock = ReentrantLock()
    private val news = lock.newCondition()
    private var tunnel: Tunnel? = null
    /** Counts how often it has been told something else. */
    private var turn = 0
    private var over = false
    /** Somebody is waiting for it. */
    private var wanted = false
    /** It's no use trying again until something is changed. */
    private var hopeless = false
    private val keeper = thread(start = false, name = "vpn", isDaemon = true, block = ::keep)
    private val upkeep = thread(start = false, name = "vpn upkeep", isDaemon = true, block = ::prepare)

    fun start() { pia.file = kept.beside("places.json"); keeper.start(); upkeep.start() }
    fun stop() { lock.withLock { over = true; tunnel?.close(); news.signalAll() }; upkeep.interrupt(); keeper.join(2_000) }

    /** Something about it is different. An empty password is the one there was, but not for somebody else's login. */
    fun choose(on: Boolean, user: String, password: String, region: String) {
        val was = kept.now.vpn
        val new = Choice(on, user, password.ifEmpty { if (user == was.user) was.password else "" }, region, if (region == was.region) was.country else "")
        if (on) {
            require(new.user.isNotEmpty()) { "enter your PIA username" }
            require(new.password.isNotEmpty()) { "enter your PIA password" }
            require(new.region.isNotEmpty()) { "choose where to connect to" }
        }
        kept.change { it.copy(vpn = new, signed = it.signed.takeIf { new.user == was.user && new.password == was.password }) }
        lock.withLock { if (new != was || hopeless) { turn++; standing = Standing(if (on) Stage.CONNECTING else Stage.OFF) }; news.signalAll() }
    }

    fun regions() = pia.regions()

    /** Whether it's there, or is in a moment. */
    fun up(): Boolean = try { door(); true } catch (e: Shut) { false }

    /** Where the tunnel starts. It can be a moment before there's one. */
    private fun door(): Detour.Door = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(PATIENCE_MS.toLong())
        while (true) {
            if (!on || over) throw Shut("The VPN is turned off")
            tunnel?.let { return Detour.Door("127.0.0.1", it.port, it.pass) }
            if (hopeless || left <= 0) throw Shut(standing.trouble ?: "The VPN isn\u2019t connected")
            wanted = true
            news.signalAll()
            left = news.awaitNanos(left)
        }
        @Suppress("UNREACHABLE_CODE") error("")
    }

    /** One of PIA's servers, and where it is. [own]: that's where they asked for. */
    private class Place(val region: Pia.Region, val server: Pia.Server, val own: Boolean)
    /** How it ended. [lasted]: it had been well for a while. [server]: the one that let us down, if one did. */
    private class End(val lasted: Boolean, val server: String? = null)
    /** Those that have let us down since it was last all well. */
    private val bad = HashSet<String>()

    private fun keep() {
        // How often it has all been in vain, one time after another.
        var rounds = 0
        fun pause() = PAUSES[minOf(rounds++, PAUSES.size - 1)]
        while (true) {
            val (mine, want) = lock.withLock { if (over) return; wanted = false; hopeless = false; turn to kept.now.vpn }
            if (!want.on) { say(mine, Standing(Stage.OFF)); bad.clear(); rounds = 0; rest(mine, null); continue }
            say(mine, Standing(Stage.CONNECTING, trouble = standing.trouble))
            try {
                val all = places(want)
                signIn(want)
                var to = all.firstOrNull { it.server.name !in bad } ?: run { bad.clear(); all.first() }
                var t = try { reach(want, to) } catch (e: Refused) { throw e } catch (e: IOException) {
                    bad += to.server.name
                    if (all.all { it.server.name in bad }) throw if (all.size == 1) e else IOException("None of PIA\u2019s servers there is answering")
                    // There's another to try, and somebody may be waiting.
                    Logs.w(TAG, "${e.message}. Trying another")
                    continue
                }
                // If it was everything that had gone, and not only where they chose, that's back now too.
                if (!to.own && (rounds > 0 || bad.size > OWN)) all.firstOrNull { it.own }?.let { o -> try { val better = reach(want, o); t.close(); t = better; to = o } catch (e: IOException) { } }
                val end = stay(mine, want, to, t)
                if (end.lasted) { bad.clear(); rounds = 0 }
                // One that never lasts, and that's nobody's fault but ours, isn't to be begun over and over without a pause.
                if (end.server != null) bad += end.server else if (!end.lasted) rest(mine, pause())
            } catch (e: Exception) {
                // Whatever it was, there has to be another go.
                val what = if (e is IOException) e.message.orEmpty() else "The VPN stumbled".also { Logs.w(TAG, it, e) }
                note(what, bad = true)
                lock.withLock { tunnel = null; hopeless = e is Refused }
                say(mine, Standing(Stage.DOWN, trouble = what, stuck = e is Refused))
                bad.clear()
                if (e !is Refused && pia.age() > STALE_LIST_MS) thread(name = "vpn list", isDaemon = true) { runCatching { pia.ask() } }
                rest(mine, if (e is Refused) LONG_MS else pause())
            }
        }
    }

    private fun still(mine: Int) = lock.withLock { turn == mine && !over }
    private fun say(mine: Int, s: Standing) = lock.withLock { if (turn == mine && !over) standing = s; news.signalAll() }

    /** Has everybody go by way of [begun], and stays until that's over. From somewhere else than they chose, it goes back there once it can and nobody would notice. */
    private fun stay(mine: Int, want: Choice, first: Place, begun: Tunnel): End {
        var to = first
        var t = begun
        val began = System.nanoTime()
        try {
            while (true) {
                val chosen = if (to.own) null else pia.known().firstOrNull { it.id == want.region }?.name ?: "the place you chose"
                lock.withLock { if (turn == mine && !over) { tunnel = t; standing = Standing(Stage.UP, to.region.name, instead = chosen); news.signalAll() } }
                note("Connected to ${to.region.name}" + if (chosen == null) "" else ", as $chosen isn\u2019t answering")
                var better: Pair<Place, Tunnel>? = null
                while (better == null) {
                    val due = System.nanoTime() + backMs * 1_000_000
                    val why = t.last { still(mine) && (to.own || t.open > 0 || System.nanoTime() < due) }
                    if (!still(mine)) return End(lasted = true)
                    if (why != null) {
                        note(if (t.quiet) "PIA\u2019s server ${to.server.name} stopped answering" else why, bad = true)
                        return End(System.nanoTime() - began > SETTLED_NS, to.server.name.takeIf { _ -> t.quiet })
                    }
                    better = home(want)
                    // That took a moment, and somebody may have come meanwhile.
                    if (t.open > 0) { better?.second?.close(); better = null }
                }
                val old = t
                to = better.first; t = better.second
                // Whoever comes next goes by the new one. If somebody has just got onto the old one, it's theirs until they've finished.
                lock.withLock { tunnel = t }
                thread(name = "vpn before", isDaemon = true) { old.use { Thread.sleep(TOLD_MS); it.last { it.open > 0 && still(mine) } } }
            }
        } finally { lock.withLock { tunnel = null }; t.close() }
    }

    /** Where they chose, if that's to be had again. */
    private fun home(want: Choice): Pair<Place, Tunnel>? {
        runCatching { pia.ask() }
        for (p in try { places(want) } catch (e: IOException) { return null }) if (p.own) try { return p to reach(want, p) } catch (e: IOException) { }
        return null
    }

    /**
     * Where to try, and in what order: where they chose, then everywhere else in the same country, and then whatever else there is where
     * they chose. PIA has more than one name for some of its buildings, so those that are somewhere else altogether come first.
     */
    private fun places(c: Choice): List<Place> {
        val all = pia.known()
        val own = all.firstOrNull { it.id == c.region }
        val country = own?.country ?: c.country
        if (own != null && own.country != c.country) kept.change { if (it.vpn.region == c.region) it.copy(vpn = it.vpn.copy(country = own.country)) else it }
        fun building(s: Pia.Server) = s.ip.substringBeforeLast('.')
        val near = own?.servers.orEmpty().map(::building).toSet()
        val others = if (country.isEmpty()) emptyList() else all.filter { it.country == country && it.id != c.region }.sortedBy { r -> r.servers.any { building(it) in near } }
        val mine = own?.servers.orEmpty().map { Place(own!!, it, own = true) }
        val rest = (0 until (others.maxOfOrNull { it.servers.size } ?: 0)).flatMap { n -> others.mapNotNull { r -> r.servers.getOrNull(n)?.let { Place(r, it, own = false) } } }
        return (mine.take(OWN) + rest.filter { r -> mine.none { it.server.name == r.server.name } } + mine.drop(OWN)).distinctBy { it.server.name }.ifEmpty { throw Refused("PIA has nothing there any more. Choose somewhere else") }
    }

    /** For [ms], or for good if that's null, unless something changes. If somebody is waiting it's only for a moment. */
    private fun rest(mine: Int, ms: Long?) = lock.withLock {
        val began = System.nanoTime()
        while (turn == mine && !over) {
            val gone = (System.nanoTime() - began) / 1_000_000
            val most = when { ms == null -> Long.MAX_VALUE; wanted && !hopeless -> minOf(ms, HURRY_MS); else -> ms }
            if (gone >= most) return@withLock
            news.await(minOf(most - gone, 60_000), TimeUnit.MILLISECONDS)
        }
    }

    private fun age(s: Signed) = (System.currentTimeMillis() - s.at).let { if (it < 0) Long.MAX_VALUE else it }
    /** What PIA gives for the login, which is good for a day. */
    private fun signIn(c: Choice): Signed = kept.now.signed?.takeIf { age(it) < TOKEN_MS } ?: sign(c)
    private fun sign(c: Choice): Signed = Signed(pia.token(c.user, c.password), System.currentTimeMillis()).also { s -> kept.change { if (it.vpn.user == c.user && it.vpn.password == c.password) it.copy(signed = s) else it } }

    /** Sees to it that there's always a list and a login in hand, so that connecting again needs nothing but a server. */
    private fun prepare() {
        try {
            while (true) {
                var wait = 60_000L
                val c = kept.now.vpn
                if (c.on) try {
                    if (pia.age() > FRESH_MS) pia.ask()
                    if (standing.stage == Stage.UP && kept.now.signed?.let { age(it) > RENEW_MS } == true) sign(c)
                } catch (e: IOException) { Logs.w(TAG, "${e.message}. It isn\u2019t needed yet"); wait = 20 * 60_000L }
                Thread.sleep(wait)
            }
        } catch (e: InterruptedException) { }
    }

    private fun reach(c: Choice, to: Place): Tunnel {
        val t = Tunnel(program)
        try {
            val had = signIn(c)
            val granted = try { pia.register(to.server, had.token, t.key) } catch (e: Refused) {
                // Tokens run out. If it's a new one it isn't that, and asking for another each time would only have PIA lock the account.
                if (age(had) < NEW_MS) throw IOException(e.message)
                val another = sign(c)
                try { pia.register(to.server, another.token, t.key) } catch (again: Refused) { throw IOException(again.message) }
            }
            t.go(granted)
            if (!t.met(MEET_MS)) throw IOException("PIA\u2019s server ${to.server.name} let us in and then said nothing")
            return t
        } catch (e: Exception) { t.close(); throw e }
    }

    /** One tunnel, from beginning to end. */
    private class Tunnel(program: String) : AutoCloseable {
        private val process = try { ProcessBuilder(program).start() } catch (e: IOException) { throw IOException("The VPN\u2019s own program won\u2019t start") }
        private val lines = process.inputStream.bufferedReader()
        val key: String = said()?.text("key") ?: throw IOException("The VPN\u2019s own program won\u2019t start").also { process.destroyForcibly() }
        val pass = secret(32)
        var port = 0
            private set
        /** When it last heard from the other end for certain, in milliseconds, or 0 if it hasn't yet. */
        @Volatile private var seen = 0L
        @Volatile private var silent = false
        /** How many are using it, as it last said. */
        @Volatile var open = 0L
            private set
        /** It ended because nobody at the other end was answering. */
        @Volatile var quiet = false
            private set

        init { thread(name = "vpn errors", isDaemon = true) { runCatching { process.errorStream.bufferedReader().forEachLine { Logs.w(TAG, it) } } } }

        private fun said(): JsonObject? = try { lines.readLine()?.let { Json.parseToJsonElement(it) as? JsonObject } } catch (e: IOException) { null } catch (e: IllegalArgumentException) { null }

        fun go(to: Pia.Granted) {
            val orders = json("peer" to to.key, "endpoint" to to.endpoint, "address" to to.address.substringBefore('/'), "dns" to to.dns, "pass" to pass)
            try { process.outputStream.apply { write("$orders\n".toByteArray()); flush() } } catch (e: IOException) { throw IOException("The VPN\u2019s own program stopped") }
            port = said()?.text("port")?.toIntOrNull() ?: throw IOException("The VPN\u2019s own program couldn\u2019t begin")
            thread(name = "vpn news", isDaemon = true) {
                while (true) {
                    val o = said() ?: break
                    o.number("seen")?.let { if (it > 0) seen = it * 1_000 }
                    o.number("open")?.let { open = it }
                    if (o.yes("silent")) silent = true
                }
            }
        }

        fun met(within: Long): Boolean {
            val until = System.nanoTime() + within * 1_000_000
            while (seen == 0L) { if (System.nanoTime() > until || !process.isAlive) return false; Thread.sleep(25) }
            return true
        }

        /** Stays until it has gone, and says why, or until it's no longer [wanted]. The two ends agree on a new key every two minutes, so one that hasn't for longer is no use to anybody. */
        fun last(wanted: () -> Boolean): String? {
            while (wanted()) {
                if (!process.isAlive) return "The VPN\u2019s own program stopped"
                if (silent || System.currentTimeMillis() - seen > STALE_MS) { quiet = true; return "The VPN has gone quiet" }
                Thread.sleep(250)
            }
            return null
        }

        override fun close() { process.destroy(); if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly() }
    }

    private companion object {
        const val TAG = "Vpn"
        /** Whoever asks from a TV gives it eight seconds in all. */
        const val PATIENCE_MS = 6_000
        const val MEET_MS = 5_000L
        const val STALE_MS = 200_000L
        const val HURRY_MS = 2_000L
        /** By then a tunnel has said that somebody is on it. */
        const val TOLD_MS = 1_500L
        const val LONG_MS = 15 * 60_000L
        const val SETTLED_NS = 60_000_000_000L
        /** They're good for a day. */
        const val TOKEN_MS = 23 * 3_600_000L
        const val RENEW_MS = 8 * 3_600_000L
        const val NEW_MS = 10 * 60_000L
        const val FRESH_MS = 3 * 3_600_000L
        const val STALE_LIST_MS = 5 * 60_000L
        /** How many are tried where they chose before it's tried elsewhere. If two in one building don't answer, it's hardly ever only them. */
        const val OWN = 2
        val PAUSES = longArrayOf(1_000, 3_000, 10_000, 30_000, 60_000)
    }
}
