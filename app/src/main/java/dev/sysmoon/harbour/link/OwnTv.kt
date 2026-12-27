package dev.sysmoon.harbour.link

import android.content.Context
import android.media.AudioManager
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.FerryExport
import dev.sysmoon.harbour.tv.MovingIn
import dev.sysmoon.harbour.tv.OnNow
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.categories
import dev.sysmoon.harbour.tv.feeds
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.lastListing
import dev.sysmoon.harbour.tv.listings
import dev.sysmoon.harbour.tv.lists
import dev.sysmoon.harbour.tv.numbered
import dev.sysmoon.harbour.tv.pick
import dev.sysmoon.harbour.tv.star
import dev.sysmoon.harbour.tv.watched
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.archiveDays
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.shownNumber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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
    /** One channel, for a reminder about it. */
    fun channel(id: String): Card?
    /** Reminders that have come due. Taking them means showing them. */
    fun take(): List<FerryCards.Bell>

    // The guide.
    fun lists(): List<Group> = emptyList()
    /** The provider's own categories. */
    fun sources(): List<Group> = emptyList()
    fun stations(list: String): List<Station> = emptyList()
    /** By [Station.key]. */
    fun listings(keys: List<String>, from: Long, until: Long): Map<String, List<Show>> = emptyMap()
    /** When the listings run out. */
    fun until(): Long = 0
    fun numbered(number: Int): Station? = null

    /** The provider's recording of what [id] showed, from [from] milliseconds into it. Null when there isn't one. */
    fun replay(id: String, show: Show, from: Long): Stream? = null
    /** What it showed after [stop]. */
    fun follows(id: String, stop: Long): Show? = null
    /** The same as [remind], for every showing there is to come. */
    fun every(id: String, start: Long, on: Boolean) = remind(id, start, on)

    // Changing a channel.
    fun star(id: String, on: Boolean) = Unit
    fun hide(id: String, on: Boolean) = Unit
    fun feeds(id: String): List<Feed> = emptyList()
    /** Null for whichever is best. */
    fun pick(id: String, stream: String?) = Unit
    fun watched(id: String) = Unit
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
            val t = made ?: Tv(context, busy).also {
                made = it
                it.start()
                launch { it.reminders.fired.collect { Hub.main.post { Hub.ferry.take() } } }
            }
            // What is here already doesn't wait to hear from Ferry, which may be busy, or gone.
            if (on && t.ready()) here(t)
            while (on) {
                if (!ready || !busy.first()) try { bring(t) } catch (e: Exception) { Log.w("Harbour", "Bringing channels across: ${e.message}"); if (!t.ready()) note = "Ferry isn't answering" }
                // The channels take seconds to arrive, and the guide minutes.
                var tries = 0
                while (on && !t.ready() && tries++ < 120) delay(1_000)
                if (on && t.ready()) here(t)
                delay(if (ready) 15 * 60_000L else 60_000L)
            }
        }
    }

    private suspend fun here(t: Tv) {
        patience = t.settings.idleStopHours()
        note = ""
        if (ready) return
        ready = true
        Hub.main.post { Hub.ferry.changed() }
    }

    /** What is set up in Ferry, if it has changed since last time. */
    private suspend fun bring(t: Tv) {
        if (!Hub.ferry.paired) return
        reminders(t)
        val text = Net.text("${FerryLink.BASE}/api/export?secrets=1", Hub.ferry.auth, readTimeout = 60_000)
        val e: FerryExport = MovingIn.read(text)
        val said = "$MOVE ${e.hashCode()}"
        if (Hub.prefs.getString("live.own.from", "") == said && t.ready()) return
        if (!t.ready()) note = "Bringing your channels across"
        t.moveIn(e)
        Hub.prefs.edit().putString("live.own.from", said).apply()
    }

    /** Reminders set in Ferry, so they're still here when it isn't. Football is Ferry's to follow for now. */
    private suspend fun reminders(t: Tv) {
        if (!t.ready()) return
        val set = Hub.prefs.getStringSet("live.own.bells", null).orEmpty()
        val theirs = FerryCards.bells(Net.text("${FerryLink.BASE}/api/reminders", Hub.ferry.auth)).filter { it.match.isEmpty() }
        // Only once each: one taken off here stays off.
        for (b in theirs) if (b.key !in set) t.called(b.channel)?.let { t.remind(it.id, b.start, true) }
        Hub.prefs.edit().putStringSet("live.own.bells", theirs.map { it.key }.toSet()).apply()
    }

    /** Someone is watching something, here or in any other app, or has just pressed a button, so the guide can wait. */
    private val busy: Flow<Boolean> = flow {
        val sound = context.getSystemService(AudioManager::class.java)
        while (true) { emit(Hub.watching || Hub.gate.quietFor() < QUIET_MS || sound.isMusicActive); delay(5_000) }
    }.distinctUntilChanged()

    /** This many hours without a press, and it asks whether anyone is still watching. Never, if it's none. */
    @Volatile var patience = 0
        private set

    private fun <T> ask(what: suspend Tv.() -> T): T = runBlocking { tv.what() }

    private fun card(i: Int, c: ChannelEntity) = FerryCards.channel(i, c.id, c.displayName, c.tvgId, c.logo)
    private fun List<OnNow>.byCard() = associate { "ferry:" + it.id to FerryCards.Showing(it.title, it.start, it.stop, it.next.orEmpty(), it.nextStop ?: 0) }

    override fun favourites() = ask { favourites() }.mapIndexed(::card)
    override fun showing() = ask { nowOn(favourites()) }.byCard()
    override fun popular(): FerryCards.Popular {
        val all = ask { popular() }
        return FerryCards.Popular(all.mapIndexed { i, p -> card(i, p.channel).let { c -> p.match?.let { c.copy(title = it, source = p.competition ?: "Football") } ?: c } }, all.map { it.now }.byCard())
    }
    override fun bells() = tv.reminders.reminders.value.map { FerryCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty(), every = it.rule != null) }
    override fun stream(id: String, tried: List<String>, chosen: Boolean): Pair<Stream?, Snag?> {
        val c = ask { choose(id, tried.toSet(), if (chosen) null else 1080, polite = !chosen) }
        val s = c.stream ?: return null to if (c.full) Snag.FULL else Snag.NONE
        return Stream(s.id, s.url, ChannelRepository.USER_AGENT) to null
    }
    override fun failed(id: String, stream: String) = ask { failed(id, stream) }
    override fun find(text: String) = ask { find(text) }.map { FerryCards.Found(card(Math.floorMod(it.channel.id.hashCode(), 6), it.channel), it.title, it.start, it.stop, it.reminder) }
    override fun later(id: String) = ask { later(id) }.map { FerryCards.Later(it.title, it.start, it.stop, it.reminder) }
    override fun channel(id: String) = ask { channel(id) }?.let { card(0, it) }
    override fun remind(id: String, start: Long, on: Boolean) = check(ask { remind(id, start, on) }) { "That programme isn't in the guide any more" }
    override fun take() = tv.reminders.take().map { FerryCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty()) }

    override fun lists() = ask { lists() }.map { Group(it.id, it.name, it.count) }
    override fun sources() = ask { categories() }.map { Group(it.id, it.name, it.count) }
    override fun stations(list: String): List<Station> = ask { inList(list) }.let { all ->
        // Numbered as they come, since the provider's own list may have the same channel many times over.
        if (list.startsWith(Listings.SOURCE)) all.mapIndexed { i, c -> station(c).copy(id = Tv.EXACTLY + c.id, number = i + 1, name = c.name) } else all.map(::station)
    }
    private fun station(c: ChannelEntity) = Station(c.id, c.shownNumber, c.displayName, c.logo.orEmpty(), c.epgKey, c.favourite, c.archiveDays, c.tvgId)
    override fun listings(keys: List<String>, from: Long, until: Long) = ask { listings(keys, from, until) }.mapValues { (_, all) -> all.map { Show(it.title, it.start, it.stop, it.description.orEmpty()) } }
    override fun until() = ask { lastListing() }
    override fun numbered(number: Int) = ask { numbered(number) }?.let(::station)
    override fun replay(id: String, show: Show, from: Long) = ask { replay(id, show.start, show.stop, show.start + from) }?.let { Stream(it.id, it.url, ChannelRepository.USER_AGENT) }
    override fun follows(id: String, stop: Long) = ask { follows(id, stop) }?.let { Show(it.title, it.start, it.stop, it.description.orEmpty()) }
    override fun every(id: String, start: Long, on: Boolean) = check(ask { remind(id, start, on, every = true) }) { "That programme isn't in the guide any more" }
    override fun star(id: String, on: Boolean) = ask { star(id, on) }
    override fun hide(id: String, on: Boolean) = ask { hide(id, on) }
    override fun feeds(id: String) = ask { feeds(id) }
    override fun pick(id: String, stream: String?) = ask { pick(id, stream) }
    override fun watched(id: String) = ask { watched(id) }

    private companion object {
        /** Counts what moving in has learnt to bring, so that it's done again when there's more. */
        const val MOVE = 1
        const val QUIET_MS = 30_000L
    }
}
