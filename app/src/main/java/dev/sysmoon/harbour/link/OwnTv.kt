package dev.sysmoon.harbour.link

import android.content.Context
import android.media.AudioManager
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.Adopted
import dev.sysmoon.harbour.tv.OnNow
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.playlistsAsTheyChange
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.adopt
import dev.sysmoon.harbour.tv.bring
import dev.sysmoon.harbour.tv.categories
import dev.sysmoon.harbour.tv.feeds
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.lastListing
import dev.sysmoon.harbour.tv.listings
import dev.sysmoon.harbour.tv.lists
import dev.sysmoon.harbour.tv.numbered
import dev.sysmoon.harbour.tv.pick
import dev.sysmoon.harbour.tv.shelves
import dev.sysmoon.harbour.tv.star
import dev.sysmoon.harbour.tv.watched
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.archiveDays
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.shownNumber
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Where channels come from. Each of these can take a moment, so none is for the main thread. */
interface Telly {
    fun favourites(): List<Card>
    fun showing(): Map<String, LiveCards.Showing>
    fun popular(): LiveCards.Popular
    /** The guide's lists, for a row each: the start of every one, and what's on. */
    fun shelves(): LiveCards.Shelves = LiveCards.Shelves(emptyList(), emptyMap())
    fun bells(): List<LiveCards.Bell>
    /** [chosen]: someone is waiting to watch it, rather than going past. */
    fun stream(id: String, tried: List<String>, chosen: Boolean): Pair<Stream?, Snag?>
    fun failed(id: String, stream: String)
    fun find(text: String): List<LiveCards.Found>
    fun later(id: String): List<LiveCards.Later>
    fun remind(id: String, start: Long, on: Boolean)
    /** One channel, for a reminder about it. */
    fun channel(id: String): Card?
    /** Reminders that have come due. Taking them means showing them. */
    fun take(): List<LiveCards.Bell>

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

/** How far along live TV is. */
enum class Stage {
    /** It has only just been switched on. */
    STARTING,
    /** There's nothing set up. */
    EMPTY,
    /** What was set up in Ferry is on its way here. */
    MOVING,
    /** There are playlists, and none of their channels has come yet. */
    LOADING,
    READY,
}

/** Live TV on this TV: the engine in [Tv], and what the cards, the guide and the player ask of it. */
class OwnTv(private val context: Context) : Telly {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val made = CompletableDeferred<Tv>()
    private var starting: Job? = null

    /** Where things stand. Whoever is looking hears of it through [LiveLink.changed]. */
    @Volatile var stage = Stage.STARTING
        private set
    /** There are channels here to watch. */
    val ready get() = stage == Stage.READY
    /** What's holding it up, if something is. */
    @Volatile var note = ""
        private set
    @Volatile private var moving = false

    /** On the main thread, and returns at once. */
    fun start() {
        if (asleep || starting != null) return
        starting = scope.launch {
            val t = Tv(context, busy)
            made.complete(t)
            t.start()
            launch { t.reminders.fired.collect { Hub.main.post { Hub.live.take() } } }
            launch { t.settings.idleStopHours.collect { patience = it } }
            // Something about the channels or the guide is different, whoever asked for it.
            launch { t.worked.collect { Hub.main.post { Hub.live.changed() } } }
            launch { t.playlistsAsTheyChange().collect(::look) }
            launch { moveIn(t) }
            Follow.keep(this, t, busy)
        }
    }

    /** Tests close it, and nothing else does. */
    fun stop() { scope.cancel(); if (made.isCompleted) tv.close() }

    private fun look(sources: List<SourceEntity>) {
        val next = when {
            sources.any { it.channelCount > 0 } -> Stage.READY
            moving -> Stage.MOVING
            sources.isEmpty() -> Stage.EMPTY
            else -> Stage.LOADING
        }
        if (next == stage) return
        stage = next
        Hub.main.post { Hub.live.changed() }
    }

    /** What was set up in Ferry, the first time there's a Harbour that doesn't need it. After that this is where it's changed. */
    private suspend fun moveIn(t: Tv) {
        if (Hub.prefs.getBoolean(MOVED, false) || !Ferry.paired) return
        while (t.playlists().isEmpty() && !Hub.prefs.getBoolean(MOVED, false)) {
            try { bring(); return } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w("Harbour", "Bringing channels across: ${e.message}")
                note = "Ferry isn\u2019t answering"
            }
            // It may still be waking up with the TV.
            delay(30_000)
        }
        Hub.prefs.edit().putBoolean(MOVED, true).apply()
    }

    /** Has everything here as it is in Ferry. What was here before can be had back. */
    suspend fun bring(): Adopted {
        val t = made.await()
        moving = true
        note = ""
        look(t.playlists())
        val done = try { t.adopt(Ferry.setup()).also { Hub.prefs.edit().putBoolean(MOVED, true).putString(WITH, Ferry.following()).apply() } } finally { moving = false; look(t.playlists()) }
        // They're about channels, which take a few seconds to come.
        scope.launch {
            var tries = 0
            while (!t.ready() && tries++ < 300) delay(1_000)
            runCatching { val told = Ferry.reminders(); t.bring(told); Hub.prefs.edit().putStringSet(BELLS, told.map { it.match ?: "${it.channel}@${it.start}" }.toSet()).apply() }
                .onSuccess { Hub.main.post { Hub.live.changed() } }.onFailure { Log.w("Harbour", "Ferry's reminders: ${it.message}") }
        }
        return done
    }

    /** Set in Ferry, and brought here, so Ferry saying it too is one time too many. */
    fun brought(b: LiveCards.Bell) = b.key in Hub.prefs.getStringSet(BELLS, null).orEmpty()

    /** Someone is watching something, here or in any other app, or has just pressed a button, so the guide can wait. */
    private val busy: Flow<Boolean> = flow {
        val sound = context.getSystemService(AudioManager::class.java)
        while (true) { emit(Hub.watching || Hub.gate.quietFor() < QUIET_MS || sound.isMusicActive); delay(5_000) }
    }.distinctUntilChanged()

    /** This many hours without a press, and it asks whether anyone is still watching. Never, if it's none. */
    @Volatile var patience = 0
        private set

    /** For whoever sets it up. Waits for the engine, which is there within a second of the TV coming on. */
    fun <T> ask(what: suspend Tv.() -> T): T = runBlocking { withTimeout(LONGEST_MS) { made.await() }.what() }
    private val tv get() = runBlocking { withTimeout(LONGEST_MS) { made.await() } }

    private fun card(i: Int, c: ChannelEntity) = LiveCards.channel(i, c.id, c.displayName, c.logo, c.skyNumber ?: c.number ?: 0)
    private fun List<OnNow>.byCard() = associate { "live:" + it.id to LiveCards.Showing(it.title, it.start, it.stop, it.next.orEmpty(), it.nextStop ?: 0) }

    override fun favourites() = ask { favourites() }.mapIndexed(::card)
    override fun showing() = ask { nowOn(favourites()) }.byCard()
    override fun popular(): LiveCards.Popular {
        val all = ask { popular() }
        return LiveCards.Popular(all.mapIndexed { i, p -> card(i, p.channel).let { c -> p.match?.let { c.copy(title = it, source = p.competition ?: "Football") } ?: c } }, all.map { it.now }.byCard())
    }
    override fun shelves(): LiveCards.Shelves {
        val all = ask { shelves(ROWS, EACH) }
        return LiveCards.Shelves(all.map { (l, channels) -> LiveCards.Shelf(l.id, l.name, l.count, channels.mapIndexed(::card)) }, ask { nowOn(all.flatMap { it.second }.distinctBy { it.id }) }.byCard())
    }
    override fun bells() = tv.reminders.reminders.value.map { LiveCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty(), every = it.rule != null) }
    override fun stream(id: String, tried: List<String>, chosen: Boolean): Pair<Stream?, Snag?> {
        val c = ask { choose(id, tried.toSet(), if (chosen) null else 1080, polite = !chosen) }
        val s = c.stream ?: return null to if (c.full) Snag.FULL else Snag.NONE
        return Stream(s.id, s.url, ChannelRepository.USER_AGENT) to null
    }
    override fun failed(id: String, stream: String) = ask { failed(id, stream) }
    override fun find(text: String) = ask { find(text) }.map { LiveCards.Found(card(Math.floorMod(it.channel.id.hashCode(), 6), it.channel), it.title, it.start, it.stop, it.reminder) }
    override fun later(id: String) = ask { later(id) }.map { LiveCards.Later(it.title, it.start, it.stop, it.reminder) }
    override fun channel(id: String) = ask { channel(id) }?.let { card(0, it) }
    override fun remind(id: String, start: Long, on: Boolean) = check(ask { remind(id, start, on) }) { "That programme isn't in the guide any more" }
    override fun take() = tv.reminders.take().map { LiveCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty()) }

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

    companion object {
        /** Tests that have no use for it leave it that way. */
        @Volatile var asleep = false
        private const val MOVED = "live.moved"
        private const val BELLS = "live.bells"
        /** Who this TV's Ferry was kept in step with, as that isn't something that can be brought across. */
        const val WITH = "live.with"
        /** Rows on the home screen, and channels in each. The guide has the rest. */
        private const val ROWS = 16
        private const val EACH = 16
        private const val QUIET_MS = 30_000L
        private const val LONGEST_MS = 20_000L
    }
}
