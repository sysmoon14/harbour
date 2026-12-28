package dev.sysmoon.harbour.link

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Club
import dev.sysmoon.harbour.core.Cup
import dev.sysmoon.harbour.core.Fans
import dev.sysmoon.harbour.core.Lead
import dev.sysmoon.harbour.core.Match
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.core.Scores
import dev.sysmoon.harbour.core.goal
import dev.sysmoon.harbour.core.goalTag
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Group
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.Found
import dev.sysmoon.harbour.tv.Listed
import dev.sysmoon.harbour.tv.children
import dev.sysmoon.harbour.tv.Adopted
import dev.sysmoon.harbour.tv.OnNow
import dev.sysmoon.harbour.tv.OnScreen
import dev.sysmoon.harbour.tv.clubs
import dev.sysmoon.harbour.tv.followed
import dev.sysmoon.harbour.tv.keptMatches
import dev.sysmoon.harbour.tv.lookingForMatches
import dev.sysmoon.harbour.tv.matches
import dev.sysmoon.harbour.tv.mayHave
import dev.sysmoon.harbour.tv.remindOf
import dev.sysmoon.harbour.tv.support
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.Goal
import dev.sysmoon.harbour.tv.data.MatchState
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.StreamCandidate
import dev.sysmoon.harbour.tv.data.Team
import dev.sysmoon.harbour.tv.data.nextScoresIn
import dev.sysmoon.harbour.tv.play.PlaybackState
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
import dev.sysmoon.harbour.tv.home.wanted
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.archiveDays
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.shownNumber
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

/** Where channels come from. Each of these can take a moment, so none is for the main thread. */
interface Telly {
    /** The same, as the child whose profile is [child] has it. At once, from any thread, and always the same one for the same child. */
    fun of(child: String): Telly = this
    /** Somebody may look through everything the provider sends. */
    val raw get() = true
    fun favourites(): List<Card>
    fun showing(): Map<String, LiveCards.Showing>
    fun popular(): LiveCards.Popular
    /** The guide's lists, for a row each: the start of every one, and what's on. */
    fun shelves(): LiveCards.Shelves = LiveCards.Shelves(emptyList(), emptyMap())
    fun bells(): List<LiveCards.Bell>
    /** [chosen]: someone is waiting to watch it, rather than going past. [most] is the most lines the picture may have, if that matters. */
    fun stream(id: String, tried: List<String>, chosen: Boolean, most: Int? = null): Pair<Stream?, Snag?>
    fun failed(id: String, stream: String)
    fun find(text: String): List<LiveCards.Found>
    /** What was on by that name, of what can be watched again, the latest first. */
    fun shown(text: String): List<LiveCards.Found> = emptyList()
    /** Every channel with that in its name. */
    fun named(text: String): List<Card> = emptyList()
    fun later(id: String): List<LiveCards.Later>
    fun remind(id: String, start: Long, on: Boolean)
    /** One channel, for a reminder about it. */
    fun channel(id: String): Card?
    /** The first there is of some channels, each said as "tvg:BBCOne.uk", "number:101" and so on. */
    fun wanted(said: List<String>): Card? = null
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
    /** One channel, as the guide has it. */
    fun station(id: String): Station? = null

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

    // Football.
    /** What's followed. Nothing at all means there's no football here. */
    fun fans() = Fans()
    /** The matches from last time, by competition. */
    fun kept(cups: List<Cup>): Map<String, List<Match>> = emptyMap()
    /** Every club there is to follow. */
    fun clubs(): List<Club> = emptyList()
    fun support(club: String, on: Boolean) = Unit
    /** A reminder just before it starts. [every]: and before each match your clubs have. */
    fun remind(match: Match, on: Boolean, every: Boolean) = Unit

    // These return at once, and from any thread.
    /** Asks for the matches as they stand, and hands over each competition's as it comes. */
    fun scores(cups: List<Cup>, got: (Cup, Scores) -> Unit) = Unit
    /** Somebody is, or is no longer, looking at matches, and may want to know where one is on. */
    fun looking(on: Boolean) = Unit
    /** Looks for channels with [match], and hands over those found so far each time there are more, and then that that's all. What it returns stops it. */
    fun leads(match: Match, together: Int, found: (List<Lead>, Boolean) -> Unit): () -> Unit = { }
    /** They're watching [match] on one of [channels]. */
    fun chose(match: Match, channels: List<String>) = Unit
    /** What has been put on, for whoever else wants to know. */
    fun onScreen(id: String?, stream: String?, state: PlaybackState, tape: Show?) = Unit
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
            val t = Tv(context, busy, there)
            made.complete(t)
            t.start()
            launch { t.goals.said.collect { w -> val m = match(w.fixture); Hub.main.post { goal(m, w.goal) } } }
            launch { t.reminders.fired.collect { Hub.main.post { Hub.live.take() } } }
            launch { t.settings.idleStopHours.collect { patience = it } }
            // Something about the channels or the guide is different, whoever asked for it.
            launch { t.worked.collect { Hub.main.post { Hub.live.changed() } } }
            launch { t.playlistsAsTheyChange().collect(::look) }
            launch { t.children().map { all -> all.filterValues { it.limited }.mapTo(HashSet()) { (id, c) -> (if (c.lists != null) CHOSEN else "") + id } }.distinctUntilChanged().collect(::fence) }
            launch { moveIn(t) }
            controls = HomeControls(context, t, this).also { it.start() }
            launch { onNow.follow(t.playing) }
            runCatching { FrontDoor.standIn(context) }.onFailure { Log.w("Harbour", "Ferry's addresses", it) }
            Follow.keep(this, t, busy)
        }
    }

    /** Tests close it, and nothing else does. */
    fun stop() { controls?.stop(); scope.cancel(); onNow.close(); if (made.isCompleted) tv.close() }
    val onNow = OnNow(context)
    /** This TV in Home Assistant, once the engine is there. */
    @Volatile var controls: HomeControls? = null
        private set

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
        val done = try { t.adopt(Ferry.setup().also { Hub.prefs.edit().putString(HomeControls.WAS, it.from).apply() }).also { Hub.prefs.edit().putBoolean(MOVED, true).putString(WITH, Ferry.following()).apply() } } finally { moving = false; look(t.playlists()) }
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

    /** They're looking at something of Harbour's, or at a film. Any other app could be showing the very match there's a goal in, and the picture is a while behind the score. */
    private val there: Flow<Boolean> = flow {
        val power = context.getSystemService(PowerManager::class.java)
        while (true) { emit(ours && power.isInteractive); delay(5_000) }
    }.distinctUntilChanged()
    private val ours get() = Hub.onHome != null || Hub.errand

    private fun goal(m: Match, g: Goal?) {
        if (g == null) return Hub.post(Post.Clear(goalTag(m.id)))
        if (!ours || !Hub.canSay || Hub.silo.young) return
        Hub.say(goal(m, g.team.id, g.scorer.orEmpty(), g.minute.orEmpty(), g.ruledOut))
    }

    // Children's channels.

    private val children = ConcurrentHashMap<String, ChildTelly>()
    override fun of(child: String): Telly = children.getOrPut(child) { ChildTelly(this, child) }

    /** Kept, as who may see what has to be known before the engine is there to ask. */
    @Volatile private var fenced: Set<String> = Hub.prefs.getStringSet(FENCED, null).orEmpty()
    private fun fence(now: Set<String>) {
        if (now == fenced) return
        fenced = now
        Hub.prefs.edit().putStringSet(FENCED, now).apply()
        Hub.main.post { Hub.changed() }
    }
    /** Somebody has said which lists are for [child]. */
    fun chosen(child: String) = CHOSEN + child in fenced
    /** There are channels [child] can't have. */
    fun limited(child: String) = chosen(child) || child in fenced

    /** This many hours without a press, and it asks whether anyone is still watching. Never, if it's none. */
    @Volatile var patience = 0
        private set

    /** For whoever sets it up. Waits for the engine, which is there within a second of the TV coming on. */
    fun <T> ask(what: suspend Tv.() -> T): T = runBlocking { withTimeout(LONGEST_MS) { made.await() }.what() }
    private val tv get() = runBlocking { withTimeout(LONGEST_MS) { made.await() } }

    internal fun card(i: Int, c: ChannelEntity) = LiveCards.channel(i, c.id, c.displayName, c.logo, c.skyNumber ?: c.number ?: 0)
    internal fun List<OnNow>.byCard() = associate { "live:" + it.id to LiveCards.Showing(it.title, it.start, it.stop, it.next.orEmpty(), it.nextStop ?: 0) }

    override fun favourites() = ask { favourites() }.mapIndexed(::card)
    override fun showing() = ask { nowOn(favourites()) }.byCard()
    override fun popular(): LiveCards.Popular {
        val all = ask { popular() }
        return LiveCards.Popular(all.mapIndexed { i, p -> card(i, p.channel).let { c -> p.match?.let { c.copy(title = it, source = p.competition ?: "Football") } ?: c } }, all.map { it.now }.byCard())
    }
    override fun shelves() = shelves(ask { shelves(ROWS, EACH) })
    internal fun shelves(all: List<Pair<Listed, List<ChannelEntity>>>): LiveCards.Shelves {
        return LiveCards.Shelves(all.map { (l, channels) -> LiveCards.Shelf(l.id, l.name, l.count, channels.mapIndexed(::card)) }, ask { nowOn(all.flatMap { it.second }.distinctBy { it.id }) }.byCard())
    }
    override fun bells() = ask { reminders.all() }.map { LiveCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty(), every = it.rule != null) }
    override fun stream(id: String, tried: List<String>, chosen: Boolean, most: Int?): Pair<Stream?, Snag?> {
        val c = ask { choose(id, tried.toSet(), if (chosen) most else 1080, polite = !chosen) }
        val s = c.stream ?: return null to if (c.full) Snag.FULL else Snag.NONE
        return Stream(s.id, s.url, ChannelRepository.USER_AGENT) to null
    }
    override fun failed(id: String, stream: String) = ask { failed(id, stream) }
    override fun find(text: String) = ask { find(text) }.map(::found)
    override fun shown(text: String) = ask { shown(text) }.map(::found)
    internal fun found(f: Found) = LiveCards.Found(card(Math.floorMod(f.channel.id.hashCode(), 6), f.channel), f.title, f.start, f.stop, f.reminder)
    override fun named(text: String) = ask { named(text) }.mapIndexed(::card)
    override fun later(id: String) = ask { later(id) }.map { LiveCards.Later(it.title, it.start, it.stop, it.reminder) }
    // Asked for exactly, it's that very stream.
    override fun channel(id: String) = ask { channel(id) }?.let { c -> card(0, c).let { if (id.startsWith(Tv.EXACTLY)) LiveCards.channel(0, id, c.name, c.logo, 0) else it } }
    override fun wanted(said: List<String>) = ask { said.firstNotNullOfOrNull { s -> wanted(s)?.let { if (s.startsWith("id:" + Tv.EXACTLY)) Tv.EXACTLY + it.id else it.id } } }?.let(::channel)
    override fun remind(id: String, start: Long, on: Boolean) = check(ask { remind(id, start, on) }) { "That programme isn't in the guide any more" }
    override fun take() = tv.reminders.take().map { LiveCards.Bell(it.channelId, it.channelName, it.title, it.start, it.stop, it.fixtureId.orEmpty()) }

    override fun lists() = ask { lists() }.map { Group(it.id, it.name, it.count) }
    override fun sources() = ask { categories() }.map { Group(it.id, it.name, it.count) }
    override fun stations(list: String): List<Station> = ask { inList(list) }.let { all ->
        // Numbered as they come, since the provider's own list may have the same channel many times over.
        if (list.startsWith(Listings.SOURCE)) all.mapIndexed { i, c -> exactly(c, i + 1) } else all.map(::station)
    }
    private fun exactly(c: ChannelEntity, number: Int) = station(c).copy(id = Tv.EXACTLY + c.id, number = number, name = c.name)
    override fun station(id: String) = ask { channel(id) }?.let { if (id.startsWith(Tv.EXACTLY)) exactly(it, 0) else station(it) }
    internal fun station(c: ChannelEntity) = Station(c.id, c.shownNumber, c.displayName, c.logo.orEmpty(), c.epgKey, c.favourite, c.archiveDays, c.tvgId)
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

    // Football.

    /** The matches that have been handed over, as the engine has them. */
    private val fixtures = ConcurrentHashMap<String, Fixture>()
    private fun cup(c: Competition) = Cup(c.name, c.label, c.short)
    private fun club(t: Team) = Club(t.id, t.name, t.short, t.logo.orEmpty())
    private fun competitions(cups: List<Cup>) = cups.mapNotNull { c -> Competition.entries.firstOrNull { it.name == c.id } }
    private fun match(f: Fixture): Match {
        fixtures[f.id] = f
        return Match(f.id, cup(f.competition), f.kickoff, club(f.home), club(f.away),
            when (f.state) { MatchState.UPCOMING -> Match.State.COMING; MatchState.LIVE -> Match.State.ON; MatchState.FINISHED -> Match.State.OVER; MatchState.OFF -> Match.State.OFF },
            f.detail, f.homeScore.orEmpty(), f.awayScore.orEmpty(), f.outcome, f.badge,
            f.goals.map { g -> Match.Goal(g.teamId == f.home.id, listOfNotNull(g.scorer, g.minute, if (g.own) "(own goal)" else if (g.penalty) "(pen)" else null).joinToString(" ")) })
    }

    override fun fans() = ask { followed() }.let { f -> Fans(f.competitions.map(::cup), f.teams, f.every) }
    override fun kept(cups: List<Cup>) = ask { keptMatches(competitions(cups)) }.entries.associate { (c, all) -> c.name to all.map(::match) }
    override fun clubs() = ask { clubs() }.map(::club)
    override fun support(club: String, on: Boolean) = ask { support(club, on) }
    override fun remind(match: Match, on: Boolean, every: Boolean) { fixtures[match.id]?.let { f -> ask { remindOf(f, on, every) } } }
    override fun scores(cups: List<Cup>, got: (Cup, Scores) -> Unit) {
        scope.launch { made.await().matches(competitions(cups)) { c, a -> got(cup(c), Scores(a.fixtures.map(::match), a.known, a.error != null, nextScoresIn(a.fixtures, System.currentTimeMillis()).let { if (a.error != null) minOf(it, 120_000L) else it })) } }
    }
    override fun looking(on: Boolean) { scope.launch { made.await().lookingForMatches(on) } }
    override fun leads(match: Match, together: Int, found: (List<Lead>, Boolean) -> Unit): () -> Unit {
        val f = fixtures[match.id] ?: return { }.also { found(emptyList(), true) }
        val job = scope.launch {
            var last = emptyList<Lead>()
            try {
                made.await().mayHave(f, together).collect { some -> last = some.map(::lead); found(last, false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Harbour", "Where ${f.title} is on: ${e.message}") }
            found(last, true)
        }
        return { job.cancel() }
    }
    private fun lead(c: StreamCandidate) = Lead(c.channel.id, c.name, c.channel.shownNumber, c.channel.logo.orEmpty(), c.reason, c.score, c.quality.orEmpty(), c.country.orEmpty(),
        when (c.group) { StreamCandidate.Group.UK -> Lead.Sort.UK; StreamCandidate.Group.OTHER -> Lead.Sort.OTHER; StreamCandidate.Group.EVENT -> Lead.Sort.EVENT })
    override fun chose(match: Match, channels: List<String>) { fixtures[match.id]?.let { f -> scope.launch { made.await().picks.started(f, channels.toSet()) } } }

    override fun onScreen(id: String?, stream: String?, state: PlaybackState, tape: Show?) {
        val on = id?.let { OnScreen(it.removePrefix(Tv.EXACTLY), stream, state, tape?.let { s -> ProgrammeEntity(channelKey = "", start = s.start, stop = s.stop, title = s.title, description = s.about, sourceId = 0) }) }
        if (made.isCompleted) runBlocking { made.await() }.screen.value = on else scope.launch { made.await().screen.value = on }
    }

    companion object {
        /** Tests that have no use for it leave it that way. */
        @Volatile var asleep = false
        private const val MOVED = "live.moved"
        private const val BELLS = "live.bells"
        private const val FENCED = "live.fenced"
        /** Goes before a child whose lists have been chosen, rather than only a channel or two. */
        private const val CHOSEN = "+"
        /** Who this TV's Ferry was kept in step with, as that isn't something that can be brought across. */
        const val WITH = "live.with"
        /** Rows on the home screen, and channels in each. The guide has the rest. */
        internal const val ROWS = 16
        internal const val EACH = 16
        private const val QUIET_MS = 30_000L
        private const val LONGEST_MS = 20_000L
    }
}
