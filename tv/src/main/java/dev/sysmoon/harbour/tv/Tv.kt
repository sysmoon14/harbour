package dev.sysmoon.harbour.tv

import android.content.Context
import android.os.Process
import androidx.room.InvalidationTracker
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.Child
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.FootballPicks
import dev.sysmoon.harbour.tv.data.Given
import dev.sysmoon.harbour.tv.data.GoalAlerts
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.MatchFinder
import dev.sysmoon.harbour.tv.data.MatchState
import dev.sysmoon.harbour.tv.data.PopularNow
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.ReminderManager
import dev.sysmoon.harbour.tv.data.ReminderRules
import dev.sysmoon.harbour.tv.data.Settings
import dev.sysmoon.harbour.tv.data.SkyLineup
import dev.sysmoon.harbour.tv.data.SkyMatcher
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.TvDatabase
import dev.sysmoon.harbour.tv.data.XtreamClient
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.net.Asks
import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import dev.sysmoon.harbour.tv.net.Ways
import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.Spare
import dev.sysmoon.harbour.tv.play.StreamChoice
import dev.sysmoon.harbour.tv.play.suitable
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
 * Live TV on this TV: the providers' channels, the guide, reminders, and which stream to play. Made once, off the main thread, and
 * nothing here ever touches the main thread. [busy] is while someone is watching something or pressing buttons: the guide waits.
 * [there] is while they could be told about a goal without it being over the match itself. [round] is the way to the providers when they
 * aren't to be gone straight to, asked for each time. Nothing else goes that way: iPlayer, Sky's guide and the scores are nobody's secret.
 * With [from], the channels are Silo's, and whatever playlists this TV has of its own are left alone until it's made without.
 */
class Tv(private val context: Context, busy: Flow<Boolean>, there: Flow<Boolean> = flowOf(false), round: () -> OkHttpClient? = { null }, from: From? = null) {
    /** Where to ask for Silo's channels, and where Harbour channels is, if it is anywhere, for the rest. */
    class From(val silo: Asks, val far: () -> FarTv.Link?)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Logs.e("Tv", "Something in the background failed", e) })
    val settings = Settings(context, silo = from != null)
    val db = TvDatabase.create(context, silo = from != null) { settings.hiddenGroups() }
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()
    private val bbc = BbcIplayer(http)
    private val sky = SkyLineup(http, context.filesDir)
    /** Null unless the channels are Silo's. */
    val given = from?.let { Given(SiloTv(it.silo), FarTv(http, it.far), ::own) }
    val repository = ChannelRepository(db, Ways(http, round), settings, bbc, sky, context.cacheDir, given = given)
    /** What has been put on. The player says, and may from any thread. */
    val screen = MutableStateFlow<OnScreen?>(null)
    /** The same, with everything there is to say about it. */
    val playing = MutableStateFlow(NowPlaying())
    init { scope.launch { screen.collectLatest { on -> try { follow(on) } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w("Tv", "What's on the screen", e) } } } }
    val football = FootballData(http, context.cacheDir)
    val reminders = ReminderManager(settings, scope)
    val rules = ReminderRules(settings, db, football, scope)
    val picks = FootballPicks(settings, playing, scope) { c, those -> far { showed(c.name, those.mapNotNull(Lineup::far)) } }
    val matches = MatchFinder(db, settings, sky, picks)
    val goals = GoalAlerts(settings, football, playing, picks, there, scope)

    val guide = GuideWork(scope, busy) { jobs ->
        try {
            if (jobs.sources.isNotEmpty() || jobs.guides.isNotEmpty()) repository.refreshAll(jobs.sources, jobs.guides)
            // A provider may have renamed what a child has, and the next change could be to its stream.
            if (jobs.sources.isNotEmpty()) runCatching { mend() }.onFailure { Logs.w("Tv", "What the children have", it) }
            if (given != null) { settings.setGapsFilled(System.currentTimeMillis()); afresh() } else if (jobs.sources.isEmpty() && jobs.guides.isEmpty()) {
                if (jobs.sky) repository.applySky()
                if (jobs.gaps) repository.fillGuideGaps()
            }
        } finally { said.clear(); _worked.tryEmit(Unit) }
    }
    private val _worked = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** The guide work has got somewhere: whatever is showing channels should look again. */
    val worked: SharedFlow<Unit> = _worked

    /** Keeps the channels and the guide up to date from here on. */
    fun start() = scope.launch {
        if (given != null && !ready()) {
            // There's nothing to show for it until it has been asked for.
            val id = db.sources().all().firstOrNull()?.id ?: repository.addSource(SourceEntity(id = Lineup.SOURCE, name = "Silo", type = SourceType.SILO, url = "", refreshHours = 2))
            guide.start(GuideJobs(sources = setOf(id)))
        }
        delay(20_000) // thousands of channels shouldn't compete with starting up
        while (isActive) {
            runCatching { guide.later(GuideWork.due(db.sources().all(), System.currentTimeMillis(), settings.gapsFilled())) }.onFailure { Logs.w("Tv", "Couldn't see what's due", it) }
            delay(30 * 60_000L)
        }
    }

    /** Lets go of everything, for another to take its place. Whatever was being done is let finish what it's in the middle of, but not for long. */
    fun close() { scope.cancel(); runBlocking { withTimeoutOrNull(2_000) { scope.coroutineContext.job.join() } }; db.close() }

    /** Its own channels, from before they were Silo's. */
    private suspend fun own(): Given.Own {
        val was = TvDatabase.create(context) { emptySet() }
        try { return was.channels().run { Given.Own(allPrimaries(), favourites().mapTo(HashSet()) { it.id }, observeHiddenChannels().first().mapTo(HashSet()) { it.id }) } } finally { was.close() }
    }

    /** Somebody else is using the TV, or has shown who they are, and the channels and favourites are to be theirs. */
    fun turned() = scope.launch { barred.clear(); if (given != null) db.sources().all().firstOrNull()?.let { guide.start(GuideJobs(sources = setOf(it.id))) } }
    /** Silo is to be told of a favourite. */
    internal fun tell() { scope.launch { repository.tellStars() } }

    /** Whether there are channels to watch yet. */
    suspend fun ready(): Boolean = db.sources().all().any { it.channelCount > 0 }

    // ---- What's on

    suspend fun favourites(): List<ChannelEntity> = db.channels().favourites()
    suspend fun channel(id: String): ChannelEntity? {
        val bare = id.removePrefix(EXACTLY)
        db.channels().get(bare)?.let { return it }
        if (given == null) return null
        // One of the providers' streams, rather than one of Silo's channels.
        return known[bare] ?: if (id.startsWith(EXACTLY)) far { channel(id) }?.let(::know) else null
    }
    /** The providers' streams that there has been any talk of lately. */
    private val known = ConcurrentHashMap<String, ChannelEntity>()
    internal fun know(f: Far.Channel): ChannelEntity = Lineup.stream(f).also { if (known.size > 5_000) known.clear(); known[it.id] = it }
    /** Asks Harbour channels, for whatever it's no great loss to go without. */
    internal suspend fun <T> far(ask: suspend FarTv.() -> T): T? = given?.far?.takeIf { it.here }?.let { try { it.ask() } catch (e: FarTv.Away) { Logs.i("Tv", e.message.orEmpty()); null } }
    suspend fun called(name: String): ChannelEntity? = db.channels().byName(name)

    suspend fun nowOn(channels: List<ChannelEntity>): List<OnNow> {
        val now = System.currentTimeMillis()
        return nowOn(channels, listings(channels, now), now)
    }

    private suspend fun listings(channels: List<ChannelEntity>, now: Long) = window(channels, now, now + 6 * 3_600_000L)
    /** What's on [channels] between two times. The guide here is only for channels that are here. */
    internal suspend fun window(channels: List<ChannelEntity>, from: Long, until: Long): List<ProgrammeEntity> {
        val (away, here) = channels.partition { given != null && it.sourceId != Lineup.SOURCE }
        return here.map { it.epgKey }.distinct().chunked(500).flatMap { db.programmes().window(it, from, until) } +
            (if (away.isEmpty()) emptyList() else far { listings(away.map { it.epgKey }.distinct(), from, until) }?.values?.flatten().orEmpty())
    }

    /** What is on [id] now, and what follows it. */
    suspend fun later(id: String): List<Upcoming> {
        val channel = channel(id) ?: return emptyList()
        val now = System.currentTimeMillis()
        val reminded = reminders.all().filter { it.epgKey == channel.epgKey }.map { it.start }.toSet()
        return later(if (given != null && channel.sourceId != Lineup.SOURCE) window(listOf(channel), now, now + 24 * 3_600_000L) else db.programmes().upcoming(channel.epgKey, now, 40), reminded, now, 12)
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
        if (given == null || c.sourceId != Lineup.SOURCE) return null
        val key = "${c.epgKey} $start"
        said[key]?.let { return it.ifEmpty { null } }
        var sure = true
        val silo = given.silo.whose?.let { who -> try { withTimeoutOrNull(5_000) { given.silo.about(who, Lineup.silo(c)!!, start) } } catch (e: No) { null } catch (e: java.io.IOException) { sure = false; null } }
        val about = silo ?: (if (Lineup.far(c) == null) null else far { listings(listOf(c.epgKey), start, start + 1) }?.values?.flatten()?.firstOrNull { it.start == start }?.description?.takeIf { it.isNotBlank() })
        if (about != null || sure) { if (said.size > 1_000) said.clear(); said[key] = about.orEmpty() }
        return about
    }
    private val said = ConcurrentHashMap<String, String>()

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

    // Working out which channels are the big ones reads every channel and compares each name, so it's kept until the channels change.
    private val big = Kept { PopularNow.channels(rows()) }
    private val sports = Kept { PopularNow.sports(rows()) }
    private val watching = Mutex()
    private var watched = false

    private suspend fun rows(): List<ChannelEntity> {
        val dao = db.channels()
        return (dao.favourites() + dao.skyAll().ifEmpty { dao.allPrimaries() }).filter { !it.hidden }.distinctBy { it.id }
    }

    private suspend fun watchChannels() = watching.withLock {
        if (watched) return@withLock
        withContext(Dispatchers.IO) {
            db.invalidationTracker.addObserver(object : InvalidationTracker.Observer("channels") {
                override fun onInvalidated(tables: Set<String>) { big.forget(); sports.forget(); afresh() }
            })
        }
        watched = true
        // Anything kept before the watch began may already be out of date.
        big.forget(); sports.forget(); afresh()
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
                // Whatever else is said here, Silo has the last word on what a child may have. Until it has been asked, that's nothing.
                val barred = if (given == null) emptyList() else settings.given()[child].orEmpty().let { has -> db.channels().visible().filter { Lineup.silo(it) !in has } }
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

    /** What most people are likely to be watching: see [PopularNow]. */
    suspend fun popular(): List<Popular> {
        val now = System.currentTimeMillis()
        watchChannels()
        val live = liveMatches(now)
        val asked = (big.get() + if (live.isEmpty()) emptyList() else sports.get()).distinctBy { it.id }
        val listings = listings(asked, now)
        val byKey = listings.groupBy { it.channelKey }
        val on = asked.mapNotNull { c -> onAir(byKey[c.epgKey].orEmpty(), now)?.let { c.id to it } }.toMap()
        val picks = PopularNow.pick(PopularNow.matches(if (live.isEmpty()) emptyList() else sports.get(), on, live), big.get(), on, 16)
        val shown = nowOn(picks.map { it.channel }, listings, now).associateBy { it.id }
        return picks.mapNotNull { p -> shown[p.channel.id]?.let { Popular(p.channel, it, p.fixture?.title, p.fixture?.competition?.label) } }
    }

    /** Matches being played. A slow scores site is left behind: the channels matter more. */
    private suspend fun liveMatches(now: Long): List<Fixture> {
        val asking = scope.async { Competition.enabled(settings.competitions()).flatMap { runCatching { football.fixtures(it, FootballData.today(), 0) }.getOrDefault(emptyList()) } }
        return withTimeoutOrNull(4_000) { asking.await() }.orEmpty().filter { it.state == MatchState.LIVE && now - it.kickoff in 0..4 * 3_600_000L }
    }

    // ---- Which stream

    /** [url] is ready to play. [straight]: it's never to be gone round to, as iPlayer turns away anybody who comes by a VPN. */
    class Playable(val id: String, val url: String, val straight: Boolean = false)
    /** [stream], or none, and then [full] when that's only because the TV account has none to spare. */
    class Choice(val stream: Playable?, val full: Boolean, /** Nothing is to be had until the VPN is back. */ val shut: Boolean = false)

    private val spare = Spare { repository.accountUsage(it) }

    /**
     * A channel's streams, best first. A regional channel the Sky layout placed (ITV 1 Granada on 103) also falls back to the
     * playlist's national and other regions' copies of it.
     */
    suspend fun streams(channel: ChannelEntity): List<ChannelEntity> {
        val row = channel.primaryId ?: channel.id
        val own = db.channels().streamsOf(row).ifEmpty { listOf(channel) }
        val primary = own.firstOrNull { it.primaryId == null } ?: channel
        val backups = if (primary.skyNumber == null || SkyMatcher.regionalFamily(primary.name) == null) emptyList()
            else withContext(Dispatchers.Default) { SkyMatcher.regionalBackups(primary, db.channels().regionalCandidates(), own.map { it.id }.toSet()) }
        if (own.size + backups.size == 1) return own
        return StreamChoice.order(own, backups, settings.pinnedStreams()[row], settings.streamFailures(), System.currentTimeMillis())
    }

    /**
     * What to play for [id], leaving out what has been [tried]. [max] is the most lines the picture may have. [polite] is for a picture nobody asked for,
     * which must never cost another TV what it's watching.
     */
    suspend fun choose(id: String, tried: Set<String> = emptySet(), max: Int? = null, polite: Boolean = false): Choice {
        given?.let { return from(it, id, tried, max, polite) }
        val channel = channel(id) ?: return Choice(null, full = false)
        var full = false
        // From the provider's own list it's that stream or nothing.
        val all = if (id.startsWith(EXACTLY)) listOf(channel) else streams(channel)
        for (s in suitable(all, tried, max)) {
            if (BbcIplayer.isBbc(s.streamUrl)) {
                val found = withContext(Dispatchers.IO) { bbc.resolve(s.streamUrl) }
                if (found is BbcIplayer.Resolved.Ok) return Choice(Playable(s.id, found.url, straight = true), false)
            } else if (!polite || spare.on(s.sourceId, s.streamUrl)) return Choice(Playable(s.id, s.streamUrl), false)
            else full = true
        }
        return Choice(null, full)
    }

    /**
     * The same, of a channel that's Silo's. Silo comes first, as then whoever watches the same thing shares it. When it can't give a picture, Harbour channels has the
     * channel's other streams, and it's the one with iPlayer, and with what's sharp enough but no sharper. The last resort is to have Silo make it into something plainer.
     */
    private suspend fun from(g: Given, id: String, tried: Set<String>, max: Int?, polite: Boolean): Choice {
        val c = channel(id) ?: return Choice(null, full = false)
        val now = System.nanoTime() / 1_000_000
        val silo = Lineup.silo(c)?.takeIf { !id.startsWith(EXACTLY) }
        if (silo != null && (barred[silo] ?: 0) > now) return Choice(null, full = false)
        val far = Lineup.far(c)?.takeIf { g.far.here }
        val seat = silo?.let { SILO + it }
        val sharp = max != null && (StreamQuality.parse(c.name).height ?: 0) > max
        val first = seat != null && seat !in tried && (far == null || !sharp && !Lineup.bbc(c) && siloAway <= now && (picked[c.id] ?: 0) <= now)
        if (seat != null && far != null) beside[silo] = far
        // Silo would let a picture that nobody asked for have the last of the provider's streams. Harbour channels knows whether it's that.
        if (first && polite && far != null && far { play(far, emptySet(), max, polite = true) }?.full == true) return Choice(null, full = true)
        if (first) return Choice(Playable(seat!!, seat, straight = true), false)
        var away: FarTv.Away? = null
        if (far != null) try {
            val p = g.far.play(if (id.startsWith(EXACTLY)) id else far, tried.filter { !it.startsWith(SILO) }, max, polite)
            if (p.shut) return Choice(null, full = false, shut = true)
            p.url?.let { return Choice(Playable(p.id, it, straight = p.straight || !p.round && !g.far.round), false) }
            if (p.full) return Choice(null, full = true)
        } catch (e: FarTv.Away) { away = e }
        if (seat != null && !sharp) {
            if (seat !in tried) return Choice(Playable(seat, seat, straight = true), false)
            if (seat + PLAIN !in tried && (spent[silo] ?: 0) <= now) return Choice(Playable(seat + PLAIN, seat + PLAIN, straight = true), false)
        }
        away?.let { Logs.w("Tv", "What else to play: ${it.message}") }
        return Choice(null, full = false)
    }
    /** Which channels Silo wouldn't let this TV have, and until when that's to be taken as its answer. Harbour channels isn't a way round it. */
    private val barred = ConcurrentHashMap<String, Long>()
    /** Channels that Silo has only just had a good long go at getting hold of. Asking for one another way would be the same wait again, for the same thing. */
    private val spent = ConcurrentHashMap<String, Long>()
    /** Until when Silo isn't worth waiting for first, having not answered. */
    @Volatile private var siloAway = 0L
    /** Channels that somebody has only just chosen a stream for. Silo gets the same one the next time it starts that channel, but not before. */
    internal val picked = ConcurrentHashMap<String, Long>()

    /** What Harbour channels calls the channels that have been watched by way of Silo. */
    private val beside = ConcurrentHashMap<String, String>()
    /** What [sit] had a seat in front of came up, or wasn't waited for. Otherwise Harbour channels would wonder why Silo was back for it so soon, the next time. */
    suspend fun well(stream: String) { beside[stream.removePrefix(SILO).removeSuffix(PLAIN)]?.let { far { well(it) } } }

    /** Takes a seat in front of what [choose] said, where that's [seat]. Not for a thread that anybody is waiting on. See [SiloTv.sit]. */
    fun sit(stream: String, who: String, player: String, able: SiloTv.Able, still: () -> Boolean): SiloTv.Seat? {
        val channel = stream.removePrefix(SILO).removeSuffix(PLAIN)
        val now = System.nanoTime() / 1_000_000
        try {
            return checkNotNull(given).silo.sit(who, channel, player, able, direct = !stream.endsWith(PLAIN), still).also { s ->
                siloAway = 0
                if (s != null) spent -= channel else (System.nanoTime() / 1_000_000).let { if (it - now > PATIENT_MS) spent[channel] = it + AWAY_MS }
            }
        } catch (e: No) {
            if (e.kind == "dependency_unavailable") spent[channel] = System.nanoTime() / 1_000_000 + AWAY_MS
            if (e.kind == "permission_denied" || e.kind == "not_found" || e.kind == "tv_stream_stopped") barred[channel] = now + BARRED_MS
            throw e
        } catch (e: java.io.IOException) { siloAway = now + AWAY_MS; throw e }
    }
    fun stay(seat: SiloTv.Seat, paused: Boolean = false) = checkNotNull(given).silo.stay(seat, paused)
    fun leave(seat: SiloTv.Seat) = checkNotNull(given).silo.leave(seat)

    /**
     * What [id] showed from [start] until [stop], from the provider's recording of it, beginning at [at]. Another of the channel's streams
     * may be the one that's recorded, or that's kept for long enough. Null when none of them is.
     */
    suspend fun replay(id: String, start: Long, stop: Long, at: Long = start): Playable? {
        val c = channel(id) ?: return null
        if (given != null) return Lineup.far(c)?.let { far -> far { replay(if (id.startsWith(EXACTLY)) id else far, start, stop, at) } }?.let { p -> p.url?.let { Playable(p.id, it, straight = p.straight || !p.round && !given.far.round) } }
        val all = if (id.startsWith(EXACTLY)) listOf(c) else listOf(c) + streams(c)
        val s = keeping(all, start, System.currentTimeMillis()) ?: return null
        // It can only be asked for from a whole minute on.
        val from = start + (at - start).coerceAtLeast(0) / 60_000 * 60_000
        val url = XtreamClient.timeshiftUrl(s.streamUrl, from, stop, db.sources().get(s.sourceId)?.serverTimezone) ?: return null
        return Playable(s.id, url)
    }

    /** What [id] showed next after something that ended at [stop]. */
    suspend fun follows(id: String, stop: Long): ProgrammeEntity? {
        val c = channel(id) ?: return null
        return window(listOf(c), stop - 60_000, stop + 6 * 3_600_000L).sortedBy { it.start }.firstOrNull { it.start >= stop - 60_000 }
    }

    /** [stream] wouldn't play, so it moves down [id]'s list for a while. */
    suspend fun failed(id: String, stream: String) {
        // Silo looks after its own.
        if (given != null) { if (stream.startsWith(SILO)) return; channel(id)?.let(Lineup::far)?.let { far -> far { failed(far, stream) } }; return }
        val streams = streams(channel(id) ?: return)
        if (streams.size < 2 || streams.none { it.id == stream }) return
        val now = System.currentTimeMillis()
        settings.setStreamFailures(stream, StreamChoice.recordFailure(settings.streamFailures()[stream].orEmpty(), now), keepAfter = now - StreamChoice.FAILURE_WINDOW_MS)
    }

    /** One set-up at a time takes the place of another: see [adopt]. */
    internal val moving = Mutex()
    internal val kept = File(context.filesDir, "live-before.json")

    companion object {
        /** Goes before a channel's id to mean that very stream, and none of the others it could have. */
        const val EXACTLY = "="
        private const val SILO = "silo:"
        private const val PLAIN = "/plain"
        /** Whether [url] is a seat to be taken at Silo's with [sit], rather than something to play. */
        fun seat(url: String) = url.startsWith(SILO)
        private const val BARRED_MS = 60_000L
        /** A channel that hasn't come in this long is one Silo can't get. */
        private const val PATIENT_MS = 10_000L
        private const val AWAY_MS = 30_000L
    }
}

/** Which of [streams] to ask for what was on at [start]: the first that's kept for that long, or else the one that's kept the longest. */
internal fun keeping(streams: List<ChannelEntity>, start: Long, now: Long): ChannelEntity? =
    streams.firstOrNull { it.catchupDays > 0 && start > now - it.catchupDays * 86_400_000L } ?: streams.filter { it.catchupDays > 0 }.maxByOrNull { it.catchupDays }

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
