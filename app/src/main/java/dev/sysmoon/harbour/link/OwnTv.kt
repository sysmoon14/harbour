package dev.sysmoon.harbour.link

import android.content.Context
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.tv.FerryExport
import dev.sysmoon.harbour.tv.MovingIn
import dev.sysmoon.harbour.tv.OnNow
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.displayName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Where channels come from: Ferry, or Harbour itself. Each of these can take a moment, so none is for the main thread. */
interface Telly {
    fun favourites(): List<Card>
    fun showing(): Map<String, FerryCards.Showing>
    fun popular(): FerryCards.Popular
    fun bells(): List<FerryCards.Bell>
    /** [chosen]: someone is waiting to watch it, rather than going past. */
    fun stream(id: String, tried: List<String>, chosen: Boolean): Pair<Stream?, Snag?>
    fun failed(id: String, stream: String)
    fun find(text: String): List<FerryCards.Found>
    fun later(id: String): List<FerryCards.Later>
    fun remind(id: String, start: Long, on: Boolean)
    /** Reminders that have come due. Taking them means showing them. */
    fun take(): List<FerryCards.Bell>
}

/**
 * Live TV without Ferry. While that's a trial, what is set up in Ferry is brought across whenever it has changed, and Ferry goes on
 * being used until there are channels here to watch.
 */
class OwnTv(private val context: Context) : Telly {
    private val scope = CoroutineScope(Dispatchers.Default)
    @Volatile private var made: Tv? = null
    private val tv get() = checkNotNull(made)
    private var starting: Job? = null

    /** There are channels here to watch. */
    @Volatile var ready = false
        private set
    /** How it's getting on, for the settings. */
    @Volatile var note = ""
        private set

    var on: Boolean
        get() = Hub.prefs.getBoolean("live.own", false)
        set(v) { Hub.prefs.edit().putBoolean("live.own", v).apply(); if (v) start() else ready = false }

    /** On the main thread, and returns at once. */
    fun start() {
        if (!on || starting?.isActive == true) return
        starting = scope.launch {
            val t = made ?: Tv(context, busy()).also {
                made = it
                it.start()
                launch { it.reminders.fired.collect { Hub.main.post { Hub.ferry.take() } } }
            }
            var first = true
            while (on) {
                try { bring(t) } catch (e: Exception) { Log.w("Harbour", "Bringing channels across: ${e.message}"); if (!t.ready()) note = "Ferry isn't answering" }
                // The channels take seconds to arrive, and the guide minutes.
                var tries = 0
                while (on && !t.ready() && tries++ < 120) delay(1_000)
                val was = ready
                ready = on && t.ready()
                if (ready) note = ""
                if (ready && (!was || first)) Hub.main.post { Hub.ferry.changed() }
                first = false
                delay(if (ready) 15 * 60_000L else 60_000L)
            }
        }
    }

    /** What is set up in Ferry, if it has changed since last time. */
    private suspend fun bring(t: Tv) {
        if (!Hub.ferry.paired) return
        val text = Net.text("${FerryLink.BASE}/api/export?secrets=1", Hub.ferry.auth, readTimeout = 60_000)
        val e: FerryExport = MovingIn.read(text)
        val said = "$MOVE ${e.hashCode()}"
        if (Hub.prefs.getString("live.own.from", "") == said && t.ready()) return
        if (!t.ready()) note = "Bringing your channels across"
        t.moveIn(e)
        Hub.prefs.edit().putString("live.own.from", said).apply()
    }

    /** Someone is watching something here or has just pressed a button, so the guide can wait. */
    private fun busy(): Flow<Boolean> = flow { while (true) { emit(Hub.watching || Hub.gate.quietFor() < QUIET_MS); delay(5_000) } }.distinctUntilChanged()

    private fun <T> ask(what: suspend Tv.() -> T): T = runBlocking { tv.what() }

    private fun card(i: Int, c: ChannelEntity) = FerryCards.channel(i, c.id, c.displayName, c.tvgId, c.logo)
    private fun List<OnNow>.byCard() = associate { "ferry:" + it.id to FerryCards.Showing(it.title, it.start, it.stop, it.next.orEmpty(), it.nextStop ?: 0) }

    override fun favourites() = ask { favourites() }.mapIndexed(::card)
    override fun showing() = ask { nowOn(favourites()) }.byCard()
    override fun popular(): FerryCards.Popular {
        val all = ask { popular() }
        return FerryCards.Popular(all.mapIndexed { i, p -> card(i, p.channel).let { c -> p.match?.let { c.copy(title = it, source = p.competition ?: "Football") } ?: c } }, all.map { it.now }.byCard())
    }
    override fun bells() = tv.reminders.reminders.value.map { FerryCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty()) }
    override fun stream(id: String, tried: List<String>, chosen: Boolean): Pair<Stream?, Snag?> {
        val c = ask { choose(id, tried.toSet(), if (chosen) null else 1080, polite = !chosen) }
        val s = c.stream ?: return null to if (c.full) Snag.FULL else Snag.NONE
        return Stream(s.id, s.url, ChannelRepository.USER_AGENT) to null
    }
    override fun failed(id: String, stream: String) = ask { failed(id, stream) }
    override fun find(text: String) = ask { find(text) }.map { FerryCards.Found(card(Math.floorMod(it.channel.id.hashCode(), 6), it.channel), it.title, it.start, it.stop, it.reminder) }
    override fun later(id: String) = ask { later(id) }.map { FerryCards.Later(it.title, it.start, it.stop, it.reminder) }
    override fun remind(id: String, start: Long, on: Boolean) = check(ask { remind(id, start, on) }) { "That programme isn't in the guide any more" }
    override fun take() = tv.reminders.take().map { FerryCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty()) }

    private companion object {
        /** Counts what moving in has learnt to bring, so that it's done again when there's more. */
        const val MOVE = 1
        const val QUIET_MS = 30_000L
    }
}
