package dev.sysmoon.harbour.tv

import androidx.room.withTransaction
import dev.sysmoon.harbour.tv.data.ChannelChoice
import dev.sysmoon.harbour.tv.data.ChannelChoices
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Collected
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Evidence
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.data.ListingWriter
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.Rows
import dev.sysmoon.harbour.tv.data.Scores
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.StreamCandidate
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.TeamNames
import dev.sysmoon.harbour.tv.data.TvDatabase
import dev.sysmoon.harbour.tv.data.archiveDays
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.net.FarScores
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Silo's channels, on a TV. Harbour channels, the container, is asked for whatever Silo can't say of them or do, and nothing here is lost but that while it's away. */
class FromSilo internal constructor(private val tv: Tv, from: Tv.From) : Supply {
    val silo = SiloTv(from.silo)
    val far = FarTv(tv.http, from.far)
    private val db get() = tv.db
    private val settings get() = tv.settings
    override val scores: Scores = FarScores(far, tv.context.cacheDir)

    /** What this TV had of its own, from before its channels were Silo's. [stars] and [hidden] are the ids of favourites and of those hidden one at a time. */
    private class Own(val rows: List<ChannelEntity>, val stars: Set<String>, val hidden: Set<String>)
    /** Seen through once it has begun: closing a database that's still being opened leaves each waiting for the other. */
    private suspend fun own(): Own = withContext(NonCancellable) {
        val was = TvDatabase.create(tv.context) { emptySet() }
        try { was.channels().run { Own(allPrimaries(), favourites().mapTo(HashSet()) { it.id }, observeHiddenChannels().first().mapTo(HashSet()) { it.id }) } } finally { was.close() }
    }

    override suspend fun begin() {
        if (tv.ready()) {
            // What a version before this never asked for shouldn't wait hours for the next time they're due.
            if (settings.asked() != ASKS) db.sources().get(Lineup.SOURCE)?.let { tv.guide.start(GuideJobs(sources = setOf(it.id))) }
            return
        }
        // There's nothing to show until it has been asked for.
        val id = db.sources().all().firstOrNull()?.id ?: db.sources().insert(SourceEntity(id = Lineup.SOURCE, name = "Silo", type = SourceType.SILO, url = "", refreshHours = 2))
        tv.guide.start(GuideJobs(sources = setOf(id)))
    }

    override suspend fun work(jobs: GuideJobs) = withContext(Patient) {
        val src = db.sources().get(Lineup.SOURCE) ?: return@withContext
        if (src.id in jobs.sources) {
            // Nobody has shown who they are yet, and what's here is still right for the last who did.
            val who = silo.whose
            val now = System.currentTimeMillis()
            if (who != null) try {
                store(who)
                db.sources().channelsDone(src.id, src.url, now, db.channels().countForSource(src.id), null, guideBy = now + Rows.guideRetryDelay(0))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Logs.w("Silo", "Its channels", e)
                db.sources().channelsFailed(src.id, Rows.reason(e))
            }
            runCatching { tv.mend() }.onFailure { Logs.w("Silo", "What the children have", it) }
        }
        // One of them can be there without the other.
        if ((src.id in jobs.sources || src.id in jobs.guides) && db.channels().countForSource(src.id) > 0) try {
            list(src)
            db.sources().guideDone(src.id)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Logs.w("Silo", "Its guide", e)
            db.sources().guideFailed(src.id, "Guide: ${Rows.reason(e)}", System.currentTimeMillis() + Rows.guideRetryDelay(src.guideFailures))
        } finally { runCatching { Rows.dropOldListings(db) } }
        settings.setGapsFilled(System.currentTimeMillis())
        told.clear(); tv.afresh()
    }

    override fun turned() { barred.clear(); hint = null }

    /** Asks Harbour channels, for whatever it's no great loss to go without. */
    private suspend fun <T> ask(what: suspend FarTv.() -> T): T? = if (!far.here) null else try { far.what() } catch (e: FarTv.Away) { Logs.i("Tv", e.message.orEmpty()); null }

    // ---- Channels that come from Silo

    /** Silo's channels as [who] has them, and what Harbour channels has to say of each. */
    private suspend fun store(who: String): Boolean {
        // First, so that it's in what Silo says next.
        tellStars()
        since.clear()
        val theirs = silo.channels(who).filter { it.unplayable == null }
        check(theirs.isNotEmpty()) { if (silo.can(who).live) "Silo hasn\u2019t given you any channels" else "Live TV is turned off in Silo" }
        val there = if (far.here) try { far.channels().channels } catch (e: FarTv.Away) { Logs.w("Silo", "Channels without Harbour channels: ${e.message}"); null } else emptyList()
        val before = db.channels().forSource(Lineup.SOURCE)
        val had = before.mapTo(HashSet()) { Lineup.silo(it) }
        val new = who !in settings.stars().handed
        val own = if (new || theirs.any { it.id !in had }) own() else null
        val rows = Lineup.rows(theirs, there, before, own?.rows.orEmpty(), silo::address, System.currentTimeMillis())
        val starred = theirs.filter { it.favorite }.mapTo(HashSet()) { it.id }
        // The first time, whatever were the favourites here are Silo's as well. None that it has are taken away.
        if (new && own != null) settings.editStars { s -> rows.filter { it.id in own.stars && Lineup.silo(it) !in starred }.fold(s) { all, c -> all.with(who, Lineup.silo(c)!!, true) }.let { it.copy(handed = it.handed + who) } }
        if (before.isEmpty() && own != null) seed(rows, own)
        settings.setSky(true, settings.skyRegion(), Lineup.extras(rows))
        children()
        val changed = write(rows, who, starred)
        if (collections(who, rows)) settings.setAsked(ASKS)
        tellStars()
        return changed
    }

    /** What had been hidden here, and the order the favourites were in. */
    private suspend fun seed(rows: List<ChannelEntity>, own: Own) {
        val were = own.rows.associateBy { it.id }
        val choices = rows.mapNotNull { c -> ChannelChoice(c.sourceId, c.streamKey, c.id, hidden = if (c.id in own.hidden) true else null, sortOrder = were[c.id]?.sortOrder ?: Int.MAX_VALUE).takeIf { it.hidden != null || it.sortOrder != Int.MAX_VALUE } }
        db.withTransaction { choices.chunked(Rows.CHUNK).forEach { db.channels().saveChoices(it) } }
    }

    /** Which of the channels each child has. One who can't be asked for now keeps those they had. */
    private suspend fun children() {
        val before = settings.given()
        val now = before + silo.children.mapNotNull { id ->
            try { id to silo.channels(id).mapTo(HashSet()) { it.id } } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w("Silo", "What a child has: ${Rows.reason(e)}"); null }
        }
        if (now != before) settings.setGiven(now)
    }

    /** What has been put together in Silo, for [who] and for each child. Whatever can't be asked for now stays as it was, and then it's false.
     * Silo never has a channel made there in a group, so those that nobody has put anywhere have a list of their own. */
    private suspend fun collections(who: String, rows: List<ChannelEntity>): Boolean {
        val ids = rows.associate { Lineup.silo(it)!! to it.id }
        val before = settings.collected()
        val made = rows.filter(Lineup::made)
        val given = settings.given()
        suspend fun of(person: String): List<Collected>? = try {
            val put = silo.collections(person).map { c -> Collected(c.id, c.name, c.channels.mapNotNull(ids::get)) }.filter { it.name.isNotBlank() && it.channels.isNotEmpty() }
            val placed = put.flatMapTo(HashSet()) { it.channels }
            val left = made.filter { it.id !in placed && (person == who || Lineup.silo(it) in given[person].orEmpty()) }
            put + if (left.isEmpty()) emptyList() else listOf(Collected(Lists.VIRTUAL, "Virtual channels", left.map { it.id }))
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w("Silo", "Its collections: ${Rows.reason(e)}"); null }
        val said = of(who)
        val mine = said ?: before[who].orEmpty()
        val now = mapOf("" to mine, who to mine) + silo.children.associateWith { of(it) ?: before[it].orEmpty() }
        if (now != before) settings.setCollected(now)
        return said != null
    }

    /** True if anything is different. */
    private suspend fun write(rows: List<ChannelEntity>, who: String, starred: Set<String>): Boolean {
        val dao = db.channels()
        while (true) {
            val choices = dao.choices(Lineup.SOURCE)
            val stars = settings.stars()
            val by = choices.associateBy { it.channelId }
            // Silo's word on what's a favourite, but for what it hasn't been told of yet.
            val said = rows.mapNotNull { c ->
                val on = Lineup.silo(c)!!.let { stars.of(who)[it] ?: since[who to it] ?: (it in starred) }
                val was = by[c.id]
                if (on == (was?.favourite ?: false)) null else (was ?: ChannelChoice(c.sourceId, c.streamKey, c.id)).copy(favourite = on)
            }
            val changed = said.mapTo(HashSet()) { it.channelId }
            val applied = ChannelChoices.apply(rows, choices.filter { it.channelId !in changed } + said, settings.hiddenGroups(), merging = false)
            val changes = db.withTransaction {
                check(db.sources().get(Lineup.SOURCE) != null) { "Live TV was set up differently meanwhile" }
                if (dao.choices(Lineup.SOURCE) != choices || settings.stars() != stars) return@withTransaction null
                dao.apply(ChannelChoices.Edit(said, emptyList()))
                dao.apply(applied.edit)
                Rows.replace(db, Lineup.SOURCE, applied.channels)
            }
            if (changes != null) return changes
        }
    }

    private val telling = Mutex()
    /** Tells Silo of the favourites it hasn't been told of. Any that it can't be told of now can wait. */
    suspend fun tellStars() = telling.withLock {
        for ((who, some) in settings.stars().waiting) for ((channel, on) in some) {
            try { silo.star(who, channel, on) } catch (e: No) {
                // One that's gone is nobody's favourite. Anything else may be different later.
                if (e.code != 404) { Logs.w("Silo", "A favourite: ${e.message}"); return@withLock }
            } catch (e: IOException) { Logs.w("Silo", "A favourite: ${Rows.reason(e)}"); return@withLock }
            since[who to channel] = on
            settings.editStars { it.told(who, channel, on) }
        }
    }
    /** What Silo has been told since it was last asked, as its answer may be from before that. */
    private val since = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, Boolean>()

    /**
     * What's on Silo's channels, now and from now on, which is all Silo's to say. Harbour channels has the rest: what was on, for as long as there are
     * recordings of it, and whatever Silo's guide leaves out. Neither has to be there for the other to be asked.
     */
    private suspend fun list(src: SourceEntity) {
        val rows = db.channels().forSource(src.id)
        val now = System.currentTimeMillis()
        // Two of them can have the one guide.
        val keys = rows.distinctBy { it.epgKey }.associate { Lineup.silo(it)!! to it.epgKey }
        val who = silo.whose ?: return
        val was = settings.learnt(src.id)
        val of = keys.hashCode()
        val whole = was.of != of || now - was.whole !in 0 until 12 * Rows.HOUR
        val near = now + 2 * Rows.DAY
        val w = ListingWriter(db.programmes(), src.id)
        var failed: Exception? = null
        suspend fun attempt(what: suspend () -> Unit) { try { what() } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w("Silo", "Part of the guide: ${Rows.reason(e)}"); if (failed == null) failed = e } }
        suspend fun read(from: Long, until: Long) {
            /** Runs of programmes too short for Silo to say what each is. */
            val short = LinkedHashMap<String, LinkedHashMap<Long, Long>>()
            val reached = silo.guide(who, from, until, keys.keys) { on ->
                val key = keys.getValue(on.channel)
                if (on.title == null) short.getOrPut(key, ::LinkedHashMap)[on.start] = on.stop
                // Its pictures are only good for a day. Any further off would have to be written again each time for nobody to see.
                else w.add(ProgrammeEntity(key, on.start, on.stop, on.title, null, src.id, picture = on.picture?.takeIf { on.start < near }))
            }
            if (short.isNotEmpty()) {
                val each = there(short.keys, from, reached)
                for ((key, runs) in short) for ((start, stop) in runs) {
                    val these = each[key].orEmpty().filter { it.start >= start && it.stop <= stop }
                    if (these.isEmpty()) w.add(ProgrammeEntity(key, start, stop, "Short programmes", null, src.id)) else these.forEach { w.add(it.copy(sourceId = src.id)) }
                }
            }
            db.withTransaction { w.finish(until = reached) }
        }
        attempt { read(if (whole) now - Rows.HOUR else now, near) }
        val reached = failed == null
        if (far.here) attempt { past(src, rows, now); fill(rows, now) }
        // With a few hundred channels the rest takes Silo minutes, so everything that somebody may be looking at has gone before it.
        if (whole && reached) attempt { read(near, now + 14 * Rows.DAY); settings.learn(src.id) { it.copy(whole = now, of = of) } }
        failed?.let { throw it }
    }

    /** What Harbour channels has listed for [keys], or nothing while it isn't answering. */
    private suspend fun there(keys: Collection<String>, from: Long, until: Long): Map<String, List<ProgrammeEntity>> =
        if (!far.here) emptyMap() else try { far.listings(keys, from, until) } catch (e: FarTv.Away) { Logs.w("Silo", "What's on, from Harbour channels: ${e.message}"); emptyMap() }

    /** What can be watched again. That's a lot to read, so only when it may be different. */
    private suspend fun past(src: SourceEntity, rows: List<ChannelEntity>, now: Long) {
        val days = rows.filter { it.catchupDays > 0 }.groupBy { it.epgKey }.mapValues { (_, all) -> all.maxOf { it.archiveDays } }
        if (days.isEmpty()) return
        val stamp = "${far.channels().guide} ${days.toSortedMap().hashCode()}"
        if (settings.learnt(src.id).guide == stamp) return
        val w = ListingWriter(db.programmes(), src.id)
        for (some in days.keys.chunked(FEW)) for ((key, all) in far.listings(some, now - some.maxOf { Rows.archiveMs(days.getValue(it)) }, now))
            all.forEach { if (it.stop <= now && it.stop > now - Rows.archiveMs(days.getValue(key))) w.add(it.copy(sourceId = src.id)) }
        // Whatever isn't in there was on all the same.
        db.withTransaction { w.finish(until = Long.MIN_VALUE) }
        settings.learn(src.id) { it.copy(guide = stamp) }
    }

    /** What's on the channels Silo has no guide for, or none that says anything for the next few hours. */
    private suspend fun fill(rows: List<ChannelEntity>, now: Long) {
        val dao = db.programmes()
        val covered = dao.coveredKeys(now, now + 6 * Rows.HOUR).toHashSet()
        val (had, bare) = rows.filter { Lineup.listed(it.epgKey) == null }.map { it.epgKey }.distinct().partition { it in covered }
        had.chunked(Rows.CHUNK).forEach { dao.deleteKeys(Rows.BACKUP_GUIDE_SOURCE, it) }
        if (bare.isEmpty()) return
        val w = ListingWriter(dao, Rows.BACKUP_GUIDE_SOURCE)
        for (some in bare.chunked(FEW)) far.listings(some, now, now + 7 * Rows.DAY).values.forEach { all -> all.forEach { w.add(it.copy(sourceId = Rows.BACKUP_GUIDE_SOURCE)) } }
        db.withTransaction { w.finish() }
    }

    // ---- Watching one

    /**
     * Silo comes first, as then whoever watches the same thing shares it. When it can't give a picture, Harbour channels has the
     * channel's other streams, and it's the one with iPlayer, and with what's sharp enough but no sharper. The last resort is to have Silo make it into something plainer.
     */
    override suspend fun choose(id: String, tried: Set<String>, max: Int?, polite: Boolean): Tv.Choice {
        val c = tv.channel(id) ?: return Tv.Choice(null, full = false)
        val now = System.nanoTime() / 1_000_000
        val seated = Lineup.silo(c)?.takeIf { !id.startsWith(Tv.EXACTLY) }
        if (seated != null && (barred[seated] ?: 0) > now) return Tv.Choice(null, full = false)
        val other = Lineup.far(c)?.takeIf { far.here }
        val seat = seated?.let { SILO + it }
        if (seat != null && Lineup.made(c)) return Tv.Choice(if (seat + MADE in tried) null else Tv.Playable(seat + MADE, seat + MADE, straight = true), false)
        val sharp = max != null && (StreamQuality.parse(c.name).height ?: 0) > max
        val first = seat != null && seat !in tried && (other == null || !sharp && !Lineup.bbc(c) && siloAway <= now && (picked[c.id] ?: 0) <= now)
        if (seated != null && other != null) beside[seated] = other
        // Silo would let a picture that nobody asked for have the last of the provider's streams. Harbour channels knows whether it's that.
        if (first && polite && other != null && ask { play(other, emptySet(), max, polite = true) }?.full == true) return Tv.Choice(null, full = true)
        if (first) return Tv.Choice(Tv.Playable(seat!!, seat, straight = true), false)
        var away: FarTv.Away? = null
        if (other != null) try {
            val p = far.play(if (id.startsWith(Tv.EXACTLY)) id else other, tried.filter { !it.startsWith(SILO) }, max, polite)
            if (p.shut) return Tv.Choice(null, full = false, shut = true)
            p.url?.let { return Tv.Choice(Tv.Playable(p.id, it, straight = p.straight || !p.round && !far.round), false) }
            if (p.full) return Tv.Choice(null, full = true)
        } catch (e: FarTv.Away) { away = e }
        if (seat != null && !sharp) {
            if (seat !in tried) return Tv.Choice(Tv.Playable(seat, seat, straight = true), false)
            if (seat + PLAIN !in tried && (spent[seated] ?: 0) <= now) return Tv.Choice(Tv.Playable(seat + PLAIN, seat + PLAIN, straight = true), false)
        }
        away?.let { Logs.w("Tv", "What else to play: ${it.message}") }
        return Tv.Choice(null, full = false)
    }
    /** Which channels Silo wouldn't let this TV have, and until when that's to be taken as its answer. Harbour channels isn't a way round it. */
    private val barred = ConcurrentHashMap<String, Long>()
    /** Channels that Silo has only just had a good long go at getting hold of. Asking for one another way would be the same wait again, for the same thing. */
    private val spent = ConcurrentHashMap<String, Long>()
    /** Until when Silo isn't worth waiting for first, having not answered. */
    @Volatile private var siloAway = 0L
    /** Channels that somebody has only just chosen a stream for. Silo gets the same one the next time it starts that channel, but not before. */
    private val picked = ConcurrentHashMap<String, Long>()

    /** What Harbour channels calls the channels that have been watched by way of Silo. */
    private val beside = ConcurrentHashMap<String, String>()
    /** What [sit] had a seat in front of came up, or wasn't waited for. Otherwise Harbour channels would wonder why Silo was back for it so soon, the next time. */
    suspend fun well(stream: String) { beside[stream.removePrefix(SILO).removeSuffix(PLAIN)]?.let { ask { well(it) } } }

    /** Takes a seat in front of what [choose] said, where that's [seat]. Not for a thread that anybody is waiting on. See [SiloTv.sit]. */
    fun sit(stream: String, who: String, player: String, able: SiloTv.Able, still: () -> Boolean): SiloTv.Seat? {
        val channel = stream.removePrefix(SILO).removeSuffix(PLAIN)
        val now = System.nanoTime() / 1_000_000
        try {
            return silo.sit(who, channel, player, able, direct = !stream.endsWith(PLAIN), still).also { s ->
                siloAway = 0
                if (s != null) spent -= channel else (System.nanoTime() / 1_000_000).let { if (it - now > PATIENT_MS) spent[channel] = it + AWAY_MS }
            }
        } catch (e: No) {
            if (e.kind == "dependency_unavailable") spent[channel] = System.nanoTime() / 1_000_000 + AWAY_MS
            if (e.kind == "permission_denied" || e.kind == "not_found" || e.kind == "tv_stream_stopped") barred[channel] = now + BARRED_MS
            throw e
        } catch (e: IOException) { siloAway = now + AWAY_MS; throw e }
    }
    fun stay(seat: SiloTv.Seat, paused: Boolean = false) = silo.stay(seat, paused)
    fun leave(seat: SiloTv.Seat) = silo.leave(seat)

    // ---- What there is, beyond Silo's channels

    /** The providers' streams that there has been any talk of lately. */
    private val known = ConcurrentHashMap<String, ChannelEntity>()
    private fun know(f: Far.Channel): ChannelEntity = Lineup.stream(f).also { if (known.size > 5_000) known.clear(); known[it.id] = it }

    override suspend fun channel(id: String): ChannelEntity? = known[id.removePrefix(Tv.EXACTLY)] ?: if (id.startsWith(Tv.EXACTLY)) ask { channel(id) }?.let(::know) else null
    override fun lists(c: ChannelEntity) = c.sourceId == Lineup.SOURCE
    override suspend fun listings(keys: List<String>, from: Long, until: Long) = ask { listings(keys, from, until) }.orEmpty()

    /** Silo's guide only says what one programme is about at a time, so it isn't in the listings here. Somebody is looking at it, so neither is worth much of a wait. */
    override suspend fun about(c: ChannelEntity, start: Long): String? {
        val channel = Lineup.silo(c) ?: return null
        val key = "${c.epgKey} $start"
        told[key]?.let { return it.ifEmpty { null } }
        var sure = true
        val said = silo.whose?.let { who -> try { withTimeoutOrNull(5_000) { silo.about(who, channel, start) } } catch (e: No) { null } catch (e: IOException) { sure = false; null } }
        val about = said ?: (if (Lineup.far(c) == null) null else ask { listings(listOf(c.epgKey), start, start + 1) }?.values?.flatten()?.firstOrNull { it.start == start }?.description?.takeIf { it.isNotBlank() })
        if (about != null || sure) { if (told.size > 1_000) told.clear(); told[key] = about.orEmpty() }
        return about
    }
    private val told = ConcurrentHashMap<String, String>()

    override suspend fun categories(): List<Listed> = ask { groups() }.orEmpty()
    override suspend fun inCategory(id: String) = ask { group(id) }.orEmpty().map(::know)
    override suspend fun everyStream(q: String, limit: Int) = ask { search(q) }.orEmpty().map(::know)

    // ---- Whose they are

    /** Silo has the last word on what a child may have. Until it has been asked, that's nothing. */
    override suspend fun barred(child: String): List<ChannelEntity> = settings.given()[child].orEmpty().let { has -> db.channels().visible().filter { Lineup.silo(it) !in has } }

    /** What they were known by before goes on being good, as it may be from before the channels were Silo's. */
    override fun marked(was: Marked, new: Marked) = if (new.ids.any { it in was.ids }) was else Marked((new.ids + was.ids).distinct(), (new.streams + was.streams).distinct())

    /** Only what Silo has can be one of its favourites. It's told as soon as it can be, and nothing here waits for that. */
    override suspend fun star(c: ChannelEntity, on: Boolean): Boolean {
        val channel = Lineup.silo(c) ?: return false
        silo.whose?.let { who -> settings.editStars { it.with(who, channel, on) } }
        tv.scope.launch { tellStars() }
        return true
    }

    // ---- Its streams

    override suspend fun replay(id: String, start: Long, stop: Long, at: Long): Tv.Playable? {
        val c = tv.channel(id) ?: return null
        val p = Lineup.far(c)?.let { ask { replay(if (id.startsWith(Tv.EXACTLY)) id else it, start, stop, at) } } ?: return null
        return p.url?.let { Tv.Playable(p.id, it, straight = p.straight || !p.round && !far.round) }
    }
    /** Silo looks after its own. */
    override suspend fun failed(id: String, stream: String) { if (!stream.startsWith(SILO)) tv.channel(id)?.let(Lineup::far)?.let { ask { failed(it, stream) } } }
    override suspend fun feeds(id: String): List<Feed> = tv.channel(id)?.let(Lineup::far)?.let { ask { streams(if (id.startsWith(Tv.EXACTLY)) id else it) } }.orEmpty()
    override suspend fun pick(c: ChannelEntity, stream: String?) {
        far.pick(requireNotNull(Lineup.far(c)) { "Harbour channels hasn\u2019t got that one" }, stream)
        picked[c.id] = System.nanoTime() / 1_000_000 + 60_000
    }
    override suspend fun streams(c: ChannelEntity) = c.streamCount

    // ---- Matches

    /** Silo's channels are only some of what the providers have, and a match is as likely to be on one of the rest, so it's Harbour channels that looks. */
    override fun mayHave(f: Fixture, together: Int): Flow<List<StreamCandidate>> = flow {
        val ours = db.channels().visible().mapNotNull { c -> Lineup.far(c)?.let { it to c } }.toMap()
        try { far.match(f, together).collect { some -> emit(some.map { l -> l.candidate { ch -> ours[ch.row] ?: know(ch) } }) } } catch (e: FarTv.Away) {
            Logs.w("Football", "${e.message}, so it's only looked for on Silo's channels")
            emit(listed(f, together))
        }
    }

    /** The channels here whose own listings say that they have [f]. */
    private suspend fun listed(f: Fixture, together: Int): List<StreamCandidate> {
        val sides = TeamNames.sides(f)
        val rows = db.channels().visible().groupBy { it.epgKey }
        return db.programmes().spanning(f.kickoff + 20 * 60_000L, f.kickoff + 30 * 60_000L, f.kickoff + 6 * Rows.HOUR).flatMap { p ->
            val channels = rows[p.channelKey] ?: return@flatMap emptyList()
            val score = Evidence.listingScore(f, p, sides, onlyGame = together <= 1)
            if (score == 0) emptyList() else channels.map { StreamCandidate(it, score, "Guide: ${p.title}", StreamCandidate.Group.UK, it.displayName, StreamQuality.parse(it.name).label) }
        }.distinctBy { it.channel.id }.sortedByDescending { it.score }.take(60)
    }

    override suspend fun showed(c: Competition, on: List<ChannelEntity>) { on.mapNotNull(Lineup::far).takeIf { it.isNotEmpty() }?.let { ask { showed(c.name, it) } } }

    // ---- What to suggest

    /** What Harbour channels last had to say about it, and when. */
    private class Hint(val at: Long, val said: Far.Ideas)
    @Volatile private var hint: Hint? = null

    /** Silo says what's on and what sort of thing it is. Harbour channels knows which match is on where, and what's usually watched here at this time. Either will do. */
    override suspend fun popular(): List<Popular> {
        val who = silo.whose ?: return emptyList()
        val now = System.currentTimeMillis()
        val said = hint?.takeIf { now - it.at in 0 until HINT_MS }?.said
            ?: ask { ideas(Far.Asked(who, Competition.enabled(settings.competitions()).map { it.name }, settings.myTeams.first().toList())) }?.also { hint = Hint(now, it) } ?: hint?.said ?: Far.Ideas()
        val rows = db.channels().visible()
        val on = withTimeoutOrNull(10_000) { try { silo.onNow(who) } catch (e: No) { null } catch (e: IOException) { null } }.orEmpty()
        val picks = Suggest.pick(rows, on, said, now)
        val shown = tv.nowOn(picks.map { it.channel }).associateBy { it.id }
        return picks.mapNotNull { p -> (shown[p.channel.id] ?: p.on)?.let { Popular(p.channel, it, p.match, p.why) } }
    }

    companion object {
        internal const val SILO = "silo:"
        /** One more whenever there's something new to ask about the channels. */
        private const val ASKS = 1L
        private const val PLAIN = "/plain"
        private const val MADE = "/made"
        /** Which of the channels made from the library [stream] is, if it's one of those. See [SiloTv.tune]. */
        fun made(stream: String): String? = stream.takeIf { it.startsWith(SILO) && it.endsWith(MADE) }?.removePrefix(SILO)?.removeSuffix(MADE)
        private const val KEPT = "/kept/"
        /** What Silo has kept of the channel at [stream], from the moment [at]. */
        fun kept(stream: String, at: Long) = stream.removeSuffix(PLAIN) + KEPT + at
        /** Which moment that was, if [stream] is one of those. */
        fun moment(stream: String): Long? = stream.takeIf { it.startsWith(SILO) && KEPT in it }?.substringAfterLast(KEPT)?.toLongOrNull()
        /** The channel itself, whichever way it's asked for. Null for one that Silo doesn't keep any of: from elsewhere, or made from the library. */
        fun channel(stream: String): String? = stream.takeIf { it.startsWith(SILO) && !it.endsWith(MADE) }?.removePrefix(SILO)?.substringBefore(KEPT)?.removeSuffix(PLAIN)
        private const val BARRED_MS = 60_000L
        /** A channel that hasn't come in this long is one Silo can't get. */
        private const val PATIENT_MS = 10_000L
        private const val AWAY_MS = 30_000L
        private const val HINT_MS = 4 * 60_000L
        /** Channels at a time, of Harbour channels' listings. */
        private const val FEW = 25
    }
}

/** For what only Silo's channels need: a seat in front of one. */
val Tv.silo: FromSilo get() = supply as FromSilo
