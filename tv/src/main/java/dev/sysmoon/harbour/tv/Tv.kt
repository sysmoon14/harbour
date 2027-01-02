package dev.sysmoon.harbour.tv

import android.content.Context
import android.os.Process
import androidx.room.InvalidationTracker
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Child
import dev.sysmoon.harbour.tv.data.FootballPicks
import dev.sysmoon.harbour.tv.data.GoalAlerts
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.ReminderManager
import dev.sysmoon.harbour.tv.data.ReminderRules
import dev.sysmoon.harbour.tv.data.Scores
import dev.sysmoon.harbour.tv.data.Rows
import dev.sysmoon.harbour.tv.data.Settings
import dev.sysmoon.harbour.tv.data.TvDatabase
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.net.Asks
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.play.NowPlaying
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * Live TV on this TV: the channels, the guide, reminders, and which stream to play. Made once, off the main thread, and
 * nothing here ever touches the main thread. [busy] is while someone is watching something or pressing buttons: the guide waits.
 * [there] is while they could be told about a goal without it being over the match itself. [supply] is where the channels come from.
 * With [silo] they're Silo's, and kept apart from what a TV had of its own before that.
 */
class Tv internal constructor(internal val context: Context, busy: Flow<Boolean>, there: Flow<Boolean>, silo: Boolean, supply: (Tv) -> Supply) {
    /** Where to ask for Silo's channels, and where Harbour channels is, if it is anywhere, for the rest. */
    class From(val silo: Asks, val far: () -> FarTv.Link?)
    constructor(context: Context, busy: Flow<Boolean>, there: Flow<Boolean> = flowOf(false), from: From) : this(context, busy, there, true, { FromSilo(it, from) })
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Logs.e("Tv", "Something in the background failed", e) })
    val settings = Settings(context, silo)
    val db = TvDatabase.create(context, silo) { settings.hiddenGroups() }
    internal val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()
    internal val supply = supply(this)
    /** What has been put on. The player says, and may from any thread. */
    val screen = MutableStateFlow<OnScreen?>(null)
    /** The same, with everything there is to say about it. */
    val playing = MutableStateFlow(NowPlaying())
    init { scope.launch { screen.collectLatest { on -> try { follow(on) } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w("Tv", "What's on the screen", e) } } } }
    val scores: Scores get() = supply.scores
    val reminders = ReminderManager(settings, scope)
    val rules = ReminderRules(settings, db, scores, scope)
    val picks = FootballPicks(settings, playing, scope) { c, those -> this.supply.showed(c, those) }
    val goals = GoalAlerts(settings, scores, playing, picks, there, scope)

    val guide = GuideWork(scope, busy) { jobs ->
        try {
            this.supply.work(jobs)
        } finally { _worked.tryEmit(Unit) }
    }
    private val _worked = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** The guide work has got somewhere: whatever is showing channels should look again. */
    val worked: SharedFlow<Unit> = _worked

    /** Keeps the channels and the guide up to date from here on. */
    fun start() = scope.launch {
        supply.begin()
        delay(20_000) // thousands of channels shouldn't compete with starting up
        while (isActive) {
            runCatching { guide.later(GuideWork.due(db.sources().all(), System.currentTimeMillis(), settings.gapsFilled()).let { it.copy(routine = it.sources) }) }.onFailure { Logs.w("Tv", "Couldn't see what's due", it) }
            delay(30 * 60_000L)
        }
    }

    /** Lets go of everything, for another to take its place. Whatever was being done is let finish what it's in the middle of, but not for long. */
    fun close() {
        scope.cancel()
        runBlocking { withTimeoutOrNull(2_000) { scope.coroutineContext.job.join() } }
        // It may have been stopped while it was still being opened, and closing it then would have each waiting for the other.
        runCatching { runBlocking { db.sources().all() } }
        db.close()
    }

    /** Somebody else is using the TV, or has shown who they are, and the channels and favourites are to be theirs. */
    fun turned() = scope.launch { supply.turned(); db.sources().all().firstOrNull()?.let { guide.start(GuideJobs(sources = setOf(it.id))) } }

    /** Whether there are channels to watch yet. */
    suspend fun ready(): Boolean = db.sources().all().any { it.channelCount > 0 }

    // ---- What's on

    suspend fun favourites(): List<ChannelEntity> = db.channels().favourites()
    suspend fun channel(id: String): ChannelEntity? = db.channels().get(id.removePrefix(EXACTLY)) ?: supply.channel(id)
    suspend fun called(name: String): ChannelEntity? = db.channels().byName(name)

    suspend fun nowOn(channels: List<ChannelEntity>): List<OnNow> {
        val now = System.currentTimeMillis()
        return nowOn(channels, listings(channels, now), now)
    }

    private suspend fun listings(channels: List<ChannelEntity>, now: Long) = window(channels, now, now + 6 * 3_600_000L)
    /** What's on [channels] between two times. The guide here is only for channels that are here. */
    internal suspend fun window(channels: List<ChannelEntity>, from: Long, until: Long): List<ProgrammeEntity> {
        val (here, away) = channels.partition(supply::lists)
        return here.map { it.epgKey }.distinct().chunked(500).flatMap { db.programmes().window(it, from, until) } +
            if (away.isEmpty()) emptyList() else supply.listings(away.map { it.epgKey }.distinct(), from, until).values.flatten()
    }

    /** What is on [id] now, and what follows it. */
    suspend fun later(id: String): List<Upcoming> {
        val channel = channel(id) ?: return emptyList()
        val now = System.currentTimeMillis()
        val reminded = reminders.all().filter { it.epgKey == channel.epgKey }.map { it.start }.toSet()
        return later(if (!supply.lists(channel)) window(listOf(channel), now, now + 24 * 3_600_000L) else db.programmes().upcoming(channel.epgKey, now, 40), reminded, now, 12)
    }

    /** Programmes called [text], quickly enough to follow someone typing. Only on channels it [lets] them have. */
    suspend fun find(text: String, lets: (ChannelEntity) -> Boolean = { true }): List<Found> {
        val pattern = titlePattern(text.trim())
        if (pattern.length < 2) return emptyList()
        val now = System.currentTimeMillis()
        val listings = db.programmes().search(pattern, now, 300)
        val channels = listings.map { it.channelKey }.distinct().chunked(400).flatMap { db.channels().visibleByEpgKeys(it) }.filter(lets)
        return found(text.trim(), listings, channels, reminders.all().map { it.epgKey to it.start }.toSet(), now, 12)
    }

    /** What was on in the last week by that name, and can be watched again. */
    suspend fun shown(text: String, lets: (ChannelEntity) -> Boolean = { true }): List<Found> {
        val pattern = titlePattern(text.trim())
        if (pattern.length < 2) return emptyList()
        val now = System.currentTimeMillis()
        val listings = db.programmes().searchPast(pattern, now - 7 * 86_400_000L, now, 200)
        return shown(text.trim(), listings, listings.map { it.channelKey }.distinct().chunked(400).flatMap { db.channels().visibleByEpgKeys(it) }.filter(lets), now, 12)
    }

    /**
     * What's said about whatever [id] has on, or had, that starts at [start]. Silo's guide only says so for one programme at a time, so it isn't in the listings here. Somebody
     * is looking at it, so neither is worth much of a wait.
     */
    suspend fun about(id: String, start: Long): String? {
        val c = channel(id) ?: return null
        window(listOf(c), start, start + 1).firstOrNull { it.start == start }?.description?.takeIf { it.isNotBlank() }?.let { return it }
        return supply.about(c, start)
    }

    /** Channels with [text] in their names, as they're listed. */
    suspend fun named(text: String): List<ChannelEntity> = if (text.trim().length < 2) emptyList() else db.channels().searchVisible(text.trim(), 60)

    /** False when that programme isn't in the guide any more. With [every], it's for each showing from now on, or for none of them. */
    suspend fun remind(id: String, start: Long, on: Boolean, every: Boolean = false): Boolean {
        val channel = channel(id) ?: return false
        val programme = db.programmes().window(listOf(channel.epgKey), start, start + 1).firstOrNull { it.start == start }
        if (!on) {
            // What was to be shown may have gone from the guide since, but the reminder can still be taken off.
            val r = reminders.all().firstOrNull { it.epgKey == channel.epgKey && it.start == start }
            if (every) (rules.all().firstOrNull { it.key == r?.rule } ?: programme?.let { rules.ruleFor(channel, it) })?.let { rules.remove(it) }
            if (r != null) reminders.cancel(r)
            return true
        }
        if (programme == null) return false
        if (every) rules.add(channel, programme) else reminders.set(channel, programme, true)
        return true
    }

    private val watching = Mutex()
    private var watched = false
    private val forgetful = java.util.concurrent.CopyOnWriteArrayList<Kept<*>>()
    /** Something worked out from the channels, which is kept until they change. */
    internal fun <T : Any> ofChannels(work: suspend () -> T) = Kept(work).also { forgetful += it }

    internal suspend fun watchChannels() = watching.withLock {
        if (watched) return@withLock
        withContext(Dispatchers.IO) {
            db.invalidationTracker.addObserver(object : InvalidationTracker.Observer("channels") {
                override fun onInvalidated(tables: Set<String>) { forgetful.forEach { it.forget() }; afresh() }
            })
        }
        watched = true
        // Anything kept before the watch began may already be out of date.
        forgetful.forEach { it.forget() }; afresh()
    }

    // Working out what a child has reads several lists, and every card asks, so it's kept the same way.
    private val views = ConcurrentHashMap<String, Kept<View>>()

    internal suspend fun view(child: String): View {
        watchChannels()
        return views.getOrPut(child) {
            Kept {
                val c = settings.children()[child] ?: Child()
                val here = found(c.stars.orEmpty() + c.yes + c.no)
                fun List<Marked>.rows() = mapNotNull(here::get).distinctBy { it.id }
                // Whatever else is said here, wherever the channels come from has the last word on what a child may have.
                val barred = supply.barred(child)
                val out = barred.mapTo(HashSet()) { it.id }
                val yes = c.yes.rows().filter { it.id !in out }
                val no = c.no.rows().filter { it.id !in out }
                val fence = Fence(c.lists, yes.mapTo(HashSet()) { it.id }, no.mapTo(HashSet()) { it.id } + out)
                View(c, fence, (c.stars?.rows() ?: favourites()).filter(fence::lets), yes, no, barred)
            }
        }.get()
    }
    /** What the children have is to be worked out again. */
    internal fun afresh() = views.values.forEach { it.forget() }

    /** What there is to suggest just now, each with why. */
    suspend fun popular(): List<Popular> { watchChannels(); return supply.popular() }

    // ---- Which stream

    /** [url] is ready to play. [straight]: it's never to be gone round to, as iPlayer turns away anybody who comes by a VPN. */
    class Playable(val id: String, val url: String, val straight: Boolean = false)
    /** [stream], or none, and then [full] when that's only because the TV account has none to spare. */
    class Choice(val stream: Playable?, val full: Boolean, /** Nothing is to be had until the VPN is back. */ val shut: Boolean = false)

    /**
     * What to play for [id], leaving out what has been [tried]. [max] is the most lines the picture may have. [polite] is for a picture nobody asked for,
     * which must never cost another TV what it's watching.
     */
    suspend fun choose(id: String, tried: Set<String> = emptySet(), max: Int? = null, polite: Boolean = false): Choice = supply.choose(id, tried, max, polite)

    /**
     * What [id] showed from [start] until [stop], from the provider's recording of it, beginning at [at]. Another of the channel's streams
     * may be the one that's recorded, or that's kept for long enough. Null when none of them is.
     */
    suspend fun replay(id: String, start: Long, stop: Long, at: Long = start): Playable? = supply.replay(id, start, stop, at)

    /** What [id] showed next after something that ended at [stop]. */
    suspend fun follows(id: String, stop: Long): ProgrammeEntity? {
        val c = channel(id) ?: return null
        return window(listOf(c), stop - 60_000, stop + 6 * 3_600_000L).sortedBy { it.start }.firstOrNull { it.start >= stop - 60_000 }
    }

    /** [stream] wouldn't play, so it moves down [id]'s list for a while. */
    suspend fun failed(id: String, stream: String) = supply.failed(id, stream)

    companion object {
        /** Goes before a channel's id to mean that very stream, and none of the others it could have. */
        const val EXACTLY = "="
        /** What this says it is, to whoever has something to play. */
        const val AGENT = Rows.USER_AGENT
        /** Whether [url] is a seat to be taken at Silo's with [sit], rather than something to play. */
        fun seat(url: String) = url.startsWith(FromSilo.SILO)
    }
}

/** One answer, kept until [forget]. */
internal class Kept<T : Any>(private val work: suspend () -> T) {
    private val lock = Mutex()
    private val age = AtomicInteger()
    @Volatile private var kept: Pair<Int, T>? = null

    suspend fun get(): T = lock.withLock {
        kept?.takeIf { it.first == age.get() }?.second ?: run {
            // Forgotten while it was being worked out: this answer is still given, but not kept.
            val began = age.get()
            work().also { kept = began to it }
        }
    }

    fun forget() { age.incrementAndGet() }
}

/** Two threads that give way to everything else, for downloading and sorting through a guide while somebody may be using the TV. */
internal val Patient: CoroutineDispatcher = Executors.newFixedThreadPool(2) { work ->
    Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "guide").apply { isDaemon = true }
}.asCoroutineDispatcher()
