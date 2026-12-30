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
 * any of it goes, it's all begun again. Whoever needs it meanwhile waits a little, and is then told that it isn't there. Nobody is ever
 * let past without it.
 */
class Vpn(private val kept: Kept, private val pia: Pia = Pia(), private val program: String = System.getenv("TUNNEL") ?: "/opt/channels/tunnel") {
    @Serializable
    data class Choice(val on: Boolean = false, val user: String = "", val password: String = "", val region: String = "")

    enum class Stage { OFF, CONNECTING, UP, DOWN }
    /** [place] is where its other end is, and [trouble] what last went wrong, if it isn't up. [stuck]: it's for somebody to put right. */
    class Standing(val stage: Stage, val place: String? = null, val trouble: String? = null, val stuck: Boolean = false) { val since = System.currentTimeMillis() }
    @Volatile var standing = Standing(Stage.OFF)
        private set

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

    fun start() = keeper.start()
    fun stop() { lock.withLock { over = true; tunnel?.close(); news.signalAll() }; keeper.join(2_000) }

    /** Something about it is different. An empty password is the one there was, but not for somebody else's login. */
    fun choose(on: Boolean, user: String, password: String, region: String) {
        val was = kept.now.vpn
        val new = Choice(on, user, password.ifEmpty { if (user == was.user) was.password else "" }, region)
        if (on) {
            require(new.user.isNotEmpty()) { "enter your PIA username" }
            require(new.password.isNotEmpty()) { "enter your PIA password" }
            require(new.region.isNotEmpty()) { "choose where to connect to" }
        }
        kept.change { it.copy(vpn = new) }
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

    private fun keep() {
        var goes = 0
        while (true) {
            val (mine, want) = lock.withLock { if (over) return; wanted = false; hopeless = false; turn to kept.now.vpn }
            if (!want.on) { say(mine, Standing(Stage.OFF)); goes = 0; rest(mine, null); continue }
            say(mine, Standing(Stage.CONNECTING, trouble = standing.trouble))
            try {
                val (t, place) = connect(want, goes)
                t.use {
                    val began = System.nanoTime()
                    lock.withLock { if (turn == mine && !over) { tunnel = t; standing = Standing(Stage.UP, place); news.signalAll() } }
                    Logs.i(TAG, "Connected to $place")
                    val why = t.last { lock.withLock { turn == mine && !over } }
                    lock.withLock { tunnel = null }
                    if (why != null) Logs.w(TAG, "$why. Connecting again")
                    // One that never lasts isn't to be tried over and over without a pause.
                    goes = if (System.nanoTime() - began > SETTLED_NS) 0 else goes + 1
                }
                if (goes > 1) rest(mine, PAUSES[minOf(goes, PAUSES.size) - 1])
            } catch (e: Exception) {
                // Whatever it was, there has to be another go.
                lock.withLock { tunnel = null }
                if (e is IOException) Logs.w(TAG, e.message.orEmpty()) else Logs.w(TAG, "The VPN stumbled", e)
                lock.withLock { hopeless = e is Refused }
                say(mine, Standing(Stage.DOWN, trouble = if (e is IOException) e.message else "The VPN stumbled", stuck = e is Refused))
                rest(mine, if (e is Refused) LONG_MS else PAUSES[minOf(goes, PAUSES.size - 1)])
                goes++
            }
        }
    }

    private fun say(mine: Int, s: Standing) = lock.withLock { if (turn == mine && !over) standing = s; news.signalAll() }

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

    private class Pass(val user: String, val password: String, val token: String) { val at = System.nanoTime() }
    private var pass: Pass? = null
    private fun token(c: Choice): String = (pass?.takeIf { it.user == c.user && it.password == c.password && System.nanoTime() - it.at < TOKEN_NS } ?: Pass(c.user, c.password, pia.token(c.user, c.password)).also { pass = it }).token

    /** The one after the last each time, as that one may be the trouble. */
    private fun connect(c: Choice, goes: Int): Pair<Tunnel, String> {
        val region = pia.regions().firstOrNull { it.id == c.region } ?: throw Refused("PIA has nothing there any more. Choose somewhere else")
        val to = region.servers[goes % region.servers.size]
        val t = Tunnel(program)
        try {
            val token = token(c)
            val granted = try { pia.register(to, token, t.key) } catch (e: Refused) {
                // Tokens run out. If it's a new one it isn't that, and asking for another each time would only have PIA lock the account.
                if (System.nanoTime() - checkNotNull(pass).at < NEW_NS) throw IOException(e.message)
                pass = null
                val another = token(c)
                try { pia.register(to, another, t.key) } catch (again: Refused) { throw IOException(again.message) }
            }
            t.go(granted)
            if (!t.met(MEET_MS)) throw IOException("PIA\u2019s server ${to.name} let us in and then said nothing")
            return t to region.name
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
                if (silent || System.currentTimeMillis() - seen > STALE_MS) return "The VPN has gone quiet"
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
        const val LONG_MS = 15 * 60_000L
        const val SETTLED_NS = 60_000_000_000L
        /** They're good for a day. */
        const val TOKEN_NS = 20 * 3_600_000_000_000L
        const val NEW_NS = 10 * 60_000_000_000L
        val PAUSES = longArrayOf(1_000, 3_000, 10_000, 30_000, 60_000)
    }
}
