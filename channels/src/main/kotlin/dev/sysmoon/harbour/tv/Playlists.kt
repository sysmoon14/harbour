package dev.sysmoon.harbour.tv

import android.content.Context
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.MatchFinder
import dev.sysmoon.harbour.tv.data.SkyLineup
import dev.sysmoon.harbour.tv.data.SkyMatcher
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.XtreamClient
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.net.Ways
import dev.sysmoon.harbour.tv.play.Spare
import dev.sysmoon.harbour.tv.play.StreamOrder
import dev.sysmoon.harbour.tv.play.suitable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Live TV from the providers' playlists. [round] is the way to them when they aren't to be gone straight to, asked for each time. Nothing else goes that way: iPlayer, Sky's guide and the scores are nobody's secret. */
fun Tv(context: Context, busy: Flow<Boolean>, there: Flow<Boolean> = flowOf(false), round: () -> OkHttpClient? = { null }) = Tv(context, busy, there, silo = false) { Playlists(it, round) }

/** The channels as the providers' playlists have them. */
class Playlists internal constructor(private val tv: Tv, round: () -> OkHttpClient?) : Supply {
    private val db get() = tv.db
    private val settings get() = tv.settings
    private val bbc = BbcIplayer(tv.http)
    /** How providers are to be asked for anything. */
    private val probing = Ways(tv.http, round)
    internal val sky = SkyLineup(tv.http, tv.context.filesDir)
    val repository = ChannelRepository(db, probing, settings, bbc, sky, tv.context.cacheDir)
    override val scores = FootballData(tv.http, tv.context.cacheDir)
    /** It goes by what has shown a match before, and that isn't there until the rest of [tv] is. */
    val matches by lazy { MatchFinder(db, settings, sky, tv.picks) }
    private val spare = Spare { repository.accountUsage(it) }

    /** One set-up at a time takes the place of another: see [adopt]. */
    internal val moving = Mutex()
    internal val kept = File(tv.context.filesDir, "live-before.json")

    override suspend fun work(jobs: GuideJobs) {
        if (jobs.sources.isNotEmpty() || jobs.guides.isNotEmpty()) repository.refreshAll(jobs.sources, jobs.guides, jobs.routine, jobs.gaps)
        // A provider may have renamed what a child has, and the next change could be to its stream.
        if (jobs.sources.isNotEmpty()) runCatching { tv.mend() }.onFailure { Logs.w("Tv", "What the children have", it) }
        if (jobs.sources.isEmpty() && jobs.guides.isEmpty()) {
            if (jobs.sky) repository.applySky()
            if (jobs.gaps) repository.fillGuideGaps()
        }
    }

    override suspend fun categories(): List<Listed> = repository.providerList.categories().let { all ->
        val several = all.distinctBy { it.sourceId }.size > 1
        all.map { Listed(Lists.source(it.sourceId, it.name), (it.name ?: "No category") + if (several) " (${it.source})" else "", it.count) }
    }
    override suspend fun inCategory(id: String): List<ChannelEntity> = Lists.category(id)?.let { (source, group) -> repository.providerList.streams(source, group).map { it.channel } }.orEmpty()
    override suspend fun everyStream(q: String, limit: Int): List<ChannelEntity> = db.channels().searchAll(q, limit)
    /** It's the TVs that suggest things: see Ideas. */
    override suspend fun popular(): List<Popular> = emptyList()

    /**
     * A channel's streams, best first. A regional channel the Sky layout placed (ITV 1 Granada on 103) also falls back to the
     * playlist's national and other regions' copies of it. One of the BBC's starts from iPlayer, if that has been added: it's the BBC's own picture, and
     * none of the provider's streams are used for it. [silo] may not be able to play that, so there it's only for when the provider's won't do.
     */
    suspend fun ordered(channel: ChannelEntity, silo: Boolean = false): List<ChannelEntity> {
        val row = channel.primaryId ?: channel.id
        val own = db.channels().streamsOf(row).ifEmpty { listOf(channel) }
        val primary = own.firstOrNull { it.primaryId == null } ?: channel
        val iplayer = BbcIplayer.same(primary, db.channels().iplayer())
        val backups = if (primary.skyNumber == null || SkyMatcher.regionalFamily(primary.name) == null) emptyList()
            else withContext(Dispatchers.Default) { SkyMatcher.regionalBackups(primary, db.channels().regionalCandidates(), (own + listOfNotNull(iplayer)).map { it.id }.toSet()) }
        if (own.size + backups.size == 1 && iplayer == null) return own
        val first = if (silo) own else listOfNotNull(iplayer) + own
        return StreamOrder.order(first, if (silo) listOfNotNull(iplayer) + backups else backups, settings.pinnedStreams()[row], settings.streamFailures(), System.currentTimeMillis())
    }

    /** Whether the same channel is on iPlayer, and whether that's what it starts from. */
    suspend fun iplayer(c: ChannelEntity, theirs: List<ChannelEntity>): Pair<Boolean, Boolean> = when {
        BbcIplayer.isBbc(c.streamUrl) -> false to true
        BbcIplayer.same(c, theirs) == null -> false to false
        else -> true to BbcIplayer.isBbc(ordered(c).first().streamUrl)
    }
    /** Until when iPlayer isn't worth asking for a stream again, having not had it. Nobody should have to wait for that each time they come to a channel. */
    private val without = ConcurrentHashMap<String, Long>()

    override suspend fun choose(id: String, tried: Set<String>, max: Int?, polite: Boolean): Tv.Choice {
        val channel = tv.channel(id) ?: return Tv.Choice(null, full = false)
        var full = false
        // From the provider's own list it's that stream or nothing.
        val all = if (id.startsWith(Tv.EXACTLY)) listOf(channel) else ordered(channel)
        for (s in suitable(all, tried, max)) {
            if (BbcIplayer.isBbc(s.streamUrl)) {
                if (all.size > 1 && (without[s.id] ?: 0) > System.currentTimeMillis()) continue
                val found = withContext(Dispatchers.IO) { bbc.resolve(s.streamUrl) }
                if (found is BbcIplayer.Resolved.Ok) return Tv.Choice(Tv.Playable(s.id, found.url, straight = true), false)
                if (found is BbcIplayer.Resolved.Failed) Logs.w("Tv", "${s.name} from iPlayer: ${found.reason}")
                without[s.id] = System.currentTimeMillis() + 5 * 60_000
            } else if (!polite || spare.on(s.sourceId, s.streamUrl)) return Tv.Choice(Tv.Playable(s.id, s.streamUrl), false)
            else full = true
        }
        return Tv.Choice(null, full)
    }

    override suspend fun replay(id: String, start: Long, stop: Long, at: Long): Tv.Playable? {
        val c = tv.channel(id) ?: return null
        val all = if (id.startsWith(Tv.EXACTLY)) listOf(c) else listOf(c) + ordered(c)
        val s = keeping(all, start, System.currentTimeMillis()) ?: return null
        // It can only be asked for from a whole minute on.
        val from = start + (at - start).coerceAtLeast(0) / 60_000 * 60_000
        val urls = XtreamClient.timeshiftUrls(s.streamUrl, from, stop, db.sources().get(s.sourceId)?.serverTimezone).ifEmpty { return null }
        return Tv.Playable(s.id, urls[way(urls) ?: 0])
    }

    /** Which of the two ways a provider wants its recordings asked for, by where it is. It only has to be found out once. */
    private val ways = ConcurrentHashMap<String, Int>()
    private suspend fun way(urls: List<String>): Int? {
        val at = urls[0].substringBefore("/timeshift/")
        ways[at]?.let { return it }
        for ((i, url) in urls.withIndex()) when (withContext(Dispatchers.IO) { answers(url) }) {
            true -> return i.also { ways[at] = it }
            false -> Unit
            // It may have been too busy to say, or not there at all. Neither has anything to do with how it was asked.
            null -> return null
        }
        return null
    }
    /** Something comes from [url], or it has never heard of it. Null if that can't be told. */
    private fun answers(url: String): Boolean? = try {
        probing.newCall(Request.Builder().url(url).header("User-Agent", ChannelRepository.USER_AGENT).build()).apply { timeout().timeout(6, TimeUnit.SECONDS) }.execute().use { r ->
            if (r.isSuccessful) !r.body!!.source().exhausted() else if (r.code in NOT_SO) false else null
        }
    } catch (e: IOException) { null }

    /** It moves down the list for a while. */
    override suspend fun failed(id: String, stream: String) {
        val streams = ordered(tv.channel(id) ?: return)
        if (streams.none { it.id == stream }) return
        val now = System.currentTimeMillis()
        settings.setStreamFailures(stream, StreamOrder.recordFailure(settings.streamFailures()[stream].orEmpty(), now), keepAfter = now - StreamOrder.FAILURE_WINDOW_MS)
    }

    private companion object {
        /** What a server says of an address that it has never heard of. */
        val NOT_SO = setOf(400, 404, 405, 410, 500, 501)
    }

    override suspend fun feeds(id: String): List<Feed> {
        val c = tv.channel(id) ?: return emptyList()
        val picked = settings.pinnedStreams()[c.primaryId ?: c.id]
        val all = ordered(c)
        val pinned = all.any { it.id == picked }
        return all.mapIndexed { i, s -> Feed(s.id, s.name, if (BbcIplayer.isBbc(s.streamUrl)) BbcIplayer.GROUP else StreamQuality.parse(s.name).label, best = i == 0 && !pinned && all.size > 1, picked = s.id == picked, archive = s.catchupDays > 0) }
    }
    override suspend fun pick(c: ChannelEntity, stream: String?) {
        settings.setPinnedStream(c.primaryId ?: c.id, stream)
        // Whatever went wrong with it before, it's been asked for.
        if (stream != null) settings.setStreamFailures(stream, emptyList(), keepAfter = 0)
    }
    override suspend fun streams(c: ChannelEntity) = db.channels().streamsOf(c.primaryId ?: c.id).size.coerceAtLeast(1)

    override fun mayHave(f: Fixture, together: Int) = matches.find(f, together)
    override suspend fun looking(on: Boolean) = if (on) matches.warm() else matches.release()
}

/** Which of [streams] to ask for what was on at [start]: the first that's kept for that long, or else the one that's kept the longest. */
internal fun keeping(streams: List<ChannelEntity>, start: Long, now: Long): ChannelEntity? =
    streams.firstOrNull { it.catchupDays > 0 && start > now - it.catchupDays * 86_400_000L } ?: streams.filter { it.catchupDays > 0 }.maxByOrNull { it.catchupDays }

// What only a set-up with playlists has.
val Tv.playlists: Playlists get() = supply as Playlists
val Tv.repository: ChannelRepository get() = playlists.repository
val Tv.matches: MatchFinder get() = playlists.matches
val Tv.football: FootballData get() = playlists.scores
suspend fun Tv.streams(channel: ChannelEntity): List<ChannelEntity> = playlists.ordered(channel, silo = true)

// The playlists that Harbour channels has its channels from, and how they're laid out. What takes long is only asked for in here: GuideWork gets on with it, and says how it's going.

/** What somebody typed for a playlist, put right, or why it won't do. */
fun tidy(s: SourceEntity): SourceEntity {
    require(s.name.isNotBlank()) { "it needs a name" }
    require(s.type != SourceType.SILO) { "Silo isn\u2019t a playlist" }
    if (s.type == SourceType.BBC) return s.copy(name = s.name.trim(), url = s.url.trim().takeIf { it in BbcIplayer.REGIONS } ?: BbcIplayer.DEFAULT_REGION, username = null, password = null, epgUrl = null)
    fun link(url: String) = url.trim().let { if (it.isEmpty() || "://" in it) it else "http://$it" }
    val url = link(s.url)
    require(url.startsWith("http://") || url.startsWith("https://")) { "its address has to start with http:// or https://" }
    require(s.type != SourceType.XTREAM || !s.username.isNullOrBlank()) { "it needs a username" }
    return s.copy(name = s.name.trim(), url = url, username = s.username?.trim()?.ifEmpty { null }, epgUrl = s.epgUrl?.let(::link)?.ifEmpty { null }, refreshHours = s.refreshHours.coerceIn(1, 168))
}

/** Adds a playlist, or changes the one with its id. A password that isn't given stays as it was. Downloaded straight away if there's anything different to download. */
suspend fun Tv.save(typed: SourceEntity): Long {
    val s = tidy(typed)
    if (s.id == 0L) return repository.addSource(s).also { guide.start(GuideJobs(sources = setOf(it))) }
    val old = requireNotNull(db.sources().get(s.id)) { "that playlist isn't here any more" }
    val new = old.copy(name = s.name, type = s.type, url = s.url, username = s.username, password = s.password?.ifEmpty { null } ?: old.password, epgUrl = s.epgUrl, refreshHours = s.refreshHours)
    db.sources().update(new)
    if (Backup.loadsDifferently(old, new)) guide.start(GuideJobs(sources = setOf(s.id)))
    return s.id
}

suspend fun Tv.remove(id: Long) {
    repository.deleteSource(id)
    // Its channels may have had places in the Sky layout that others can take.
    if (settings.skyLayout()) guide.start(GuideJobs(sky = true, gaps = true))
}

/** Shows only [used] of the providers' groups, and gives [own] of them their own list beside the Sky layout's. */
suspend fun Tv.useGroups(used: Set<String>, own: Set<String>) {
    val before = settings.hiddenGroups()
    repository.showOnlyGroups(used)
    settings.setSky(settings.skyLayout(), settings.skyRegion(), own)
    if (settings.skyLayout() && settings.hiddenGroups() != before) guide.start(GuideJobs(sky = true, gaps = true))
}

suspend fun Tv.laySky(on: Boolean, region: Int) {
    val r = region.takeIf { it in SkyLineup.REGIONS } ?: SkyLineup.DEFAULT_REGION
    if (on == settings.skyLayout() && r == settings.skyRegion() && repository.skyReport?.error == null) return
    settings.setSky(on, r, settings.skyExtraGroups())
    guide.start(GuideJobs(sky = true, gaps = true))
}

/** Puts [channel] on a Sky number by hand, or leaves it to be found again. */
suspend fun Tv.placeSky(number: Int, channel: String?) {
    val c = channel?.let { requireNotNull(channel(it)) { "that channel isn't here any more" } }
    val primary = c?.primaryId?.let { db.channels().get(it) } ?: c
    settings.setSkyOverride(number, primary?.let { streamKey(it.sourceId, it.streamUrl) })
    guide.start(GuideJobs(sky = true))
}

/** Nobody has worked the layout out since the TV came on, so what's missing from it isn't known. */
suspend fun Tv.lookAtSky() {
    if (settings.skyLayout() && repository.skyReport == null && !guide.underway().run { sky || sources.isNotEmpty() }) guide.start(GuideJobs(sky = true))
}

suspend fun Tv.mergeDuplicates(on: Boolean) {
    if (on == settings.mergeDuplicates()) return
    settings.setMergeDuplicates(on)
    // It's done as a playlist comes in.
    guide.start(GuideWork.everything(db.sources().all()))
}

suspend fun Tv.useFeeds(urls: List<String>) {
    val clean = urls.map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()
    if (clean == settings.backupEpgUrls()) return
    settings.setBackupEpgUrls(clean)
    guide.start(GuideJobs(gaps = true))
}

suspend fun Tv.useSportsGuides(on: Boolean) {
    if (on == settings.sportsGuides()) return
    settings.setSportsGuides(on)
    guide.start(GuideJobs(gaps = true))
}

