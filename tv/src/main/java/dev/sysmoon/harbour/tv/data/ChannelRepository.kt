package dev.sysmoon.harbour.tv.data

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.Patient
import androidx.room.withTransaction
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import dev.sysmoon.harbour.tv.parse.M3uEntry
import dev.sysmoon.harbour.tv.parse.M3uParser
import dev.sysmoon.harbour.tv.parse.XmltvParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Silo's channels, and Harbour channels for what Silo can't say of them. [own] is what this TV had of its own before. */
class Given(val silo: SiloTv, val far: FarTv, val own: suspend () -> Own) {
    /** [stars] and [hidden] are the ids of favourites and of those hidden one at a time. */
    class Own(val rows: List<ChannelEntity>, val stars: Set<String>, val hidden: Set<String>)
}

class ChannelRepository(
    private val db: TvDatabase,
    private val http: Call.Factory,
    private val settings: Settings,
    private val bbc: BbcIplayer,
    private val sky: SkyLineup,
    private val cacheDir: java.io.File,
    /** The playlist's own order, saved on each refresh for the provider list. */
    val providerList: ProviderList = ProviderList(db, java.io.File(cacheDir, "provider")),
    /** Where the channels come from, if it isn't from playlists. */
    private val given: Given? = null,
) {
    private val refreshLock = Mutex()
    /** Held while a source's channel rows are worked out and written: seconds, not a whole refresh. */
    private val rowsLock = Mutex()
    private val gapLock = Mutex()
    private val xtream = XtreamClient(http)

    /** How much of its allowance the account behind [streamUrl] is using, if the provider will say within a few seconds. */
    suspend fun accountUsage(streamUrl: String): XtreamClient.Usage? {
        val account = XtreamClient.account(streamUrl) ?: return null
        return kotlinx.coroutines.withTimeoutOrNull(5_000) {
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) { runCatching { xtream.usage(account) }.getOrNull() }
        }
    }

    data class SkyReport(
        val region: Int,
        val total: Int,
        val matched: Int,
        val unmatched: List<SkyLineup.SkyChannel>,
        val error: String? = null,
        /** Matches found by comparing schedules or picked by hand (412 SkySp NFL HD → Sky Sports Action). */
        val notes: List<SkyNote> = emptyList(),
    )
    data class SkyNote(val number: Int, val title: String, val channel: String, val how: String)

    /** Outcome of the last Sky layout pass, for the web page. */
    @Volatile var skyReport: SkyReport? = null
        private set

    /**
     * Sky layout: number and group matched channels like a Sky box. Runs after every refresh
     * (refreshing rebuilds channel rows) and whenever the Sky settings or visible groups change.
     */
    suspend fun applySky() = withContext(Patient) {
        if (!settings.skyLayout()) {
            db.channels().clearSky()
            skyReport = null
            return@withContext
        }
        val region = settings.skyRegion()
        val lineup = try {
            sky.channels(region)
        } catch (e: Exception) {
            Logs.w(TAG, "Sky line-up unavailable", e)
            skyReport = SkyReport(region, 0, 0, emptyList(), e.message ?: e.javaClass.simpleName)
            return@withContext
        }
        val rows = db.channels().skyCandidates()
        val notes = mutableListOf<SkyNote>()

        // 1. Hand-picked matches win, keyed by stream so they survive provider renames.
        val rowByKey = rows.associateBy { streamKey(it.sourceId, it.streamUrl) }
        val manual = settings.skyOverrides().mapNotNull { (number, key) ->
            val sky = lineup.firstOrNull { it.number == number } ?: return@mapNotNull null
            val row = rowByKey[key] ?: return@mapNotNull null
            notes += SkyNote(sky.number, sky.title, row.name, "picked")
            SkyMatcher.Match(row.id, sky)
        }
        val manualIds = manual.map { it.channelId }.toSet()
        val manualNumbers = manual.map { it.sky.number }.toSet()

        // 2. Names and guide IDs.
        val candidates = rows.filter { it.id !in manualIds }
            .map { SkyMatcher.Candidate(it.id, it.name, it.tvgId, it.groupTitle, it.quality, it.position) }
        val byName = SkyMatcher.match(lineup.filter { it.number !in manualNumbers }, candidates, region)

        // 3. Schedules, for renames the playlist hasn't caught up with.
        val usedIds = manualIds + byName.matches.map { it.channelId }
        val bySchedule = runCatching { matchBySchedule(byName.unmatched, rows.filter { it.id !in usedIds }) }
            .onFailure { Logs.w(TAG, "Sky schedule matching failed", it) }
            .getOrDefault(emptyList())
        val nameById = rows.associate { it.id to it.name }
        bySchedule.forEach { notes += SkyNote(it.sky.number, it.sky.title, nameById[it.channelId].orEmpty(), "schedule") }

        val matches = manual + byName.matches + bySchedule
        val unmatched = byName.unmatched.filter { u -> bySchedule.none { it.sky.number == u.number } }
        placeSky(matches.associate { it.channelId to it.sky })
        val total = matches.size + unmatched.size
        skyReport = SkyReport(region, total, matches.size, unmatched, notes = notes)
        Logs.i(TAG, "Sky layout: matched ${matches.size} of $total for region $region (${bySchedule.size} by schedule)")
    }

    /** Writes the layout, touching only the channels whose place changed: mostly there are none. */
    private suspend fun placeSky(places: Map<String, SkyLineup.SkyChannel>) = db.withTransaction {
        val dao = db.channels()
        val old = dao.skyPlaces().associateBy { it.id }
        old.keys.filter { it !in places }.forEach { dao.setSky(it, null, null) }
        places.forEach { (id, sky) ->
            val at = old[id]
            if (at?.skyNumber != sky.number || at.skySection != sky.section) dao.setSky(id, sky.number, sky.section)
        }
    }

    /** Compares Sky's schedule for unmatched Sky channels with the playlist guide (next ~10 hours). */
    private suspend fun matchBySchedule(
        unmatched: List<SkyLineup.SkyChannel>,
        rows: List<SkyCandidateRow>,
    ): List<SkyMatcher.Match> {
        val uk = rows.filter {
            it.tvgId?.lowercase()?.endsWith(".uk") == true || it.groupTitle?.startsWith("UK", ignoreCase = true) == true
        }
        if (unmatched.isEmpty() || uk.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val from = now - 2 * 3_600_000L
        val until = now + 10 * 3_600_000L
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/London"))
        val sids = unmatched.map { it.sid }.filter { it.isNotBlank() }
        if (sids.isEmpty()) return emptyList()
        val schedules = HashMap<String, MutableList<SkyLineup.SkyEvent>>()
        for (day in listOf(today, today.plusDays(1))) {
            sky.schedules(sids, day).forEach { (sid, events) -> schedules.getOrPut(sid) { mutableListOf() } += events }
        }
        val idsByKey = uk.groupBy({ it.tvgId ?: it.name }, { it.id })
        val guide = idsByKey.keys.toList().chunked(500).flatMap { db.programmes().window(it, from, until) }
            .flatMap { p -> idsByKey[p.channelKey].orEmpty().map { id -> SkyMatcher.GuideEntry(id, p.start, p.title) } }
        return SkyMatcher.matchBySchedule(unmatched, schedules, guide, from, until)
    }

    data class GapReport(
        /** Channels that still have nothing. */
        val missing: Int,
        val fromSky: Int,
        val fromBackup: Int,
        val errors: List<String> = emptyList(),
        /** Sports channels (hidden ones included) filled from other countries' guides. */
        val fromSportsGuides: Int = 0,
        val at: Long = System.currentTimeMillis(),
    )

    /** Outcome of the last guide gap fill, for the web page. */
    @Volatile var gapReport: GapReport? = null
        private set

    /**
     * Backup guide data for channels the provider's guide doesn't cover (next 6 hours empty):
     * Sky's own schedule for channels the Sky layout matched, then any backup XMLTV feeds,
     * matched by guide ID or channel name. Never overrides the provider's listings. A feed that
     * fails or comes back empty leaves the listings it gave last time.
     */
    suspend fun fillGuideGaps() = gapLock.withLock { withContext(Patient) { fillGaps() } }

    private suspend fun fillGaps() {
        val now = System.currentTimeMillis()
        val covered = db.programmes().coveredKeys(now, now + 6 * HOUR).toHashSet()
        val missing = db.channels().guideRows().filter { it.epgKey !in covered }.distinctBy { it.epgKey }
        /** Which source filled each channel in this pass. */
        val filled = HashMap<String, Long>()
        val errors = mutableListOf<String>()

        // 1. Sky's schedule, for Sky-matched channels.
        val skyLayout = settings.skyLayout()
        if (skyLayout) runCatching { fillFromSky(missing, now) }
            .onSuccess { keys -> keys.forEach { filled[it] = SKY_GUIDE_SOURCE } }
            .onFailure { errors += "Sky schedule: ${reason(it)}" }
        val fromSky = filled.size

        // 2. Backup XMLTV feeds, for whatever is still empty.
        val backups = settings.backupEpgUrls()
        for (url in backups) {
            val left = missing.filter { it.epgKey !in filled }
            if (left.isEmpty()) break
            val byTvg = left.filter { it.tvgId != null }.groupBy({ it.tvgId!!.lowercase() }, { it.epgKey })
            val byName = left.groupBy({ SkyMatcher.canon(it.name) }, { it.epgKey })
            runCatching {
                fillFromFeed(cachedFeed(url), BACKUP_GUIDE_SOURCE, now - HOUR..Long.MAX_VALUE) { id, names ->
                    byTvg[id.lowercase()] ?: names.firstNotNullOfOrNull { byName[SkyMatcher.canon(it)] }
                }
            }.onSuccess { keys -> keys.forEach { filled[it] = BACKUP_GUIDE_SOURCE } }
                .onFailure { errors += "${redact(url)}: ${reason(it)}" }
        }
        val fromBackup = filled.size - fromSky

        // 3. Other countries' guides, for sports channels.
        val sports = if (settings.sportsGuides()) fillSportsGuides(covered, filled, now, errors) else emptySet()
        val fromSports = filled.size - fromSky - fromBackup

        // A channel the provider covers again, or another source filled, no longer needs these.
        dropGaps(SKY_GUIDE_SOURCE, if (skyLayout) missing.filter { it.skyNumber != null }.map { it.epgKey } else emptyList(), filled)
        dropGaps(BACKUP_GUIDE_SOURCE, if (backups.isNotEmpty()) missing.map { it.epgKey } else emptyList(), filled)
        dropGaps(SPORTS_GUIDE_SOURCE, sports, filled)
        dropOldFeeds(now)
        val drawn = runCatching { illustrate(now) }.onFailure { Logs.i(TAG, "Sky's pictures: ${reason(it)}") }.getOrDefault(false)
        gapReport = GapReport(missing.count { it.epgKey !in filled }, fromSky, fromBackup, errors, fromSportsGuides = fromSports)
        // Sky couldn't be reached, and a day is a long time to go without pictures.
        settings.setGapsFilled(if (drawn) now else now - 22 * HOUR)
        Logs.i(TAG, "Guide gaps: ${missing.size} empty, Sky filled $fromSky, backup feeds $fromBackup, sports guides $fromSports")
    }

    /** Removes a gap source's listings on every channel but those in [wanted] that no other source has filled. */
    private suspend fun dropGaps(source: Long, wanted: Collection<String>, filled: Map<String, Long>) {
        val keep = wanted.filterTo(HashSet()) { (filled[it] ?: source) == source }
        val unwanted = db.programmes().keysOf(source).filter { it !in keep }
        if (unwanted.isNotEmpty()) db.withTransaction { unwanted.chunked(CHUNK).forEach { db.programmes().deleteKeys(source, it) } }
    }

    private suspend fun fillFromSky(missing: List<GuideRow>, now: Long): Set<String> {
        val sidByNumber = sky.channels(settings.skyRegion()).associate { it.number to it.sid }
        val wanted = missing.mapNotNull { r -> r.skyNumber?.let { sidByNumber[it] }?.takeIf { it.isNotBlank() }?.let { it to r.epgKey } }
        if (wanted.isEmpty()) return emptySet()
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/London"))
        // There's a day at the most until it's next asked for, and this evening's guide should have tomorrow's in it.
        val days = (0L..2L).map { sky.schedules(wanted.map { (sid, _) -> sid }, today.plusDays(it)) }
        val writer = ListingWriter(db.programmes(), SKY_GUIDE_SOURCE)
        for ((sid, key) in wanted) {
            val list = days.flatMap { it[sid].orEmpty() }.sortedBy { it.start }.distinctBy { it.start }
            list.forEachIndexed { i, e ->
                val stop = if (e.durationMs > 0) e.start + e.durationMs else list.getOrNull(i + 1)?.start ?: (e.start + HOUR / 2)
                if (stop >= now - HOUR) writer.add(ProgrammeEntity(key, e.start, stop, e.title, e.synopsis, SKY_GUIDE_SOURCE, picture = e.picture))
            }
        }
        // A day that didn't arrive says nothing about what is on then.
        val incomplete = wanted.filter { (sid, _) -> days.any { it[sid].isNullOrEmpty() } }.mapTo(HashSet()) { it.second }
        db.withTransaction { writer.finish(incomplete) }
        return writer.listed
    }

    /**
     * Sky has a picture for most of what's on, and few other guides have any. So a programme without one gets Sky's, for today and the two days after it, whether
     * or not the channels are in Sky's order. It has to be the same programme on the same channel or, failing that, something with just the same name on another
     * of the UK's. False if Sky couldn't be asked.
     */
    private suspend fun illustrate(now: Long): Boolean {
        val dao = db.programmes()
        val rows = db.channels().guideRows().distinctBy { it.epgKey }
        val region = settings.skyRegion()
        val services = SkyMatcher.services(sky.channels(region), rows, region)
        val until = now + 3 * DAY
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/London"))
        val known = HashMap<String, String>()
        var found = 0
        var asked = false
        var answered = false
        for (some in services.entries.groupBy({ it.value }, { it.key }).entries.chunked(20)) {
            val keys = some.flatMap { it.value }
            val bare = keys.chunked(CHUNK).flatMap { dao.unpictured(it, now, until) }.groupBy { it.channelKey }
            if (bare.isEmpty()) continue
            asked = true
            val days = (0L..2L).map { sky.schedules(some.map { (sid, _) -> sid }, today.plusDays(it)) }
            if (days.any { it.isNotEmpty() }) answered = true
            for (day in days) for (e in day.values.flatten()) if (e.picture != null) SkyMatcher.title(e.title)?.let { known.putIfAbsent(it, e.picture) }
            db.withTransaction {
                for ((sid, all) in some) {
                    val events = days.flatMap { it[sid].orEmpty() }
                    for (key in all) SkyMatcher.pictures(bare[key].orEmpty(), events).forEach { (start, picture) -> dao.illustrate(key, start, picture); found++ }
                }
            }
        }
        // An hour later, in another region, or on a channel that Sky doesn't have.
        val uk = rows.filter { it.epgKey in services || it.tvgId?.endsWith(".uk", ignoreCase = true) == true || it.groupTitle?.startsWith("UK", ignoreCase = true) == true }.map { it.epgKey }
        if (known.isNotEmpty()) for (keys in uk.chunked(100)) {
            val more = dao.unpictured(keys, now, until).mapNotNull { p -> SkyMatcher.title(p.title)?.let(known::get)?.let { p to it } }
            if (more.isNotEmpty()) db.withTransaction { more.forEach { (p, picture) -> dao.illustrate(p.channelKey, p.start, picture) } }
            found += more.size
        }
        Logs.i(TAG, "Pictures from Sky: $found, for ${services.size} channels")
        return answered || !asked
    }

    /**
     * Fills channels from an XMLTV [feed]. [keysFor] says which guide keys a feed channel covers;
     * the first feed channel to cover a key keeps it. [times] bounds the listings kept: from its
     * start (by when they end) to its end (by when they begin).
     */
    private suspend fun fillFromFeed(feed: InputStream, source: Long, times: LongRange, keysFor: (id: String, names: List<String>) -> List<String>?): Set<String> {
        val claimed = HashSet<String>()
        val idMap = HashMap<String, List<String>>()
        val writer = ListingWriter(db.programmes(), source)
        feed.use { input ->
            XmltvParser.parse(input, accept = { it in idMap },
                onChannel = { id, names ->
                    val keys = keysFor(id, names)?.filter { it !in claimed }
                    if (!keys.isNullOrEmpty()) { idMap[id] = keys; claimed += keys }
                },
            ) { p ->
                if (p.stop < times.first || p.start > times.last) return@parse
                idMap[p.channel]?.forEach { key -> writer.add(ProgrammeEntity(key, p.start, p.stop, p.title, p.description, source, picture = p.picture)) }
            }
        }
        db.withTransaction { writer.finish() }
        return writer.listed
    }

    /**
     * Sports channels without listings, hidden groups included, from other countries' guides
     * (beIN's own feed, then up to [MAX_COUNTRY_FEEDS] countries: football-rights markets first).
     * Only the next two days are kept, to keep the database small. Returns every channel these
     * guides are for, and adds those they had listings for to [filled].
     */
    private suspend fun fillSportsGuides(covered: Set<String>, filled: MutableMap<String, Long>, now: Long, errors: MutableList<String>): Set<String> {
        data class Row(val key: String, val tvg: String?, val name: String, val country: String?)
        val rows = db.channels().namedKeys()
            .filter { it.epgKey !in covered && it.epgKey !in filled && isSports(it) }
            .map { Row(it.epgKey, it.tvgId, it.name, SportsGuides.country(it.name, it.groupTitle, it.tvgId)) }
            .distinctBy { it.key }
        if (rows.isEmpty()) return emptySet()
        // Countries that have unguided sports channels, football-rights markets first, then by count.
        val counts = rows.mapNotNull { it.country }.groupingBy { it }.eachCount()
        val feeds = listOf(SportsGuides.BEIN) + counts.keys.sortedWith(
            compareBy<String> { SportsGuides.FOOTBALL_PRIORITY.indexOf(it).let { i -> if (i < 0) 999 else i } }
                .thenByDescending { counts[it] }
        ).take(MAX_COUNTRY_FEEDS)
        // epgshare01's file names change now and then (US1 went away): read its listing (daily).
        val index = runCatching {
            cachedFeed(SportsGuides.site, maxAgeMs = 24 * HOUR).use { SportsGuides.parseIndex(it.reader().readText()) }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        for (code in feeds) for (file in SportsGuides.filesFor(code, index)) {
            val left = rows.filter { it.key !in filled && (code == SportsGuides.BEIN || it.country == code) }
            if (left.isEmpty()) continue
            val byId = left.filter { it.tvg != null }.groupBy({ SportsGuides.idKey(it.tvg!!) }, { it })
            val byName = left.groupBy({ SportsGuides.nameKey(it.name) }, { it })
            runCatching {
                fillFromFeed(cachedFeed(SportsGuides.fileUrl(file)), SPORTS_GUIDE_SOURCE, now - 6 * HOUR..now + 2 * DAY) { id, names ->
                    // Same-named channels exist in many countries (beIN Sports 1 FR/US/MENA…).
                    val feedCountry = SportsGuides.feedCountry(id) ?: code.takeIf { it != SportsGuides.BEIN }
                    (byId[SportsGuides.idKey(id)]
                        ?: names.firstNotNullOfOrNull { n -> byName[SportsGuides.nameKey(n)] }
                            ?.filter { r -> r.country == null || feedCountry == null || r.country == feedCountry })
                        ?.map { it.key }
                }
            }.onSuccess { keys -> keys.forEach { filled[it] = SPORTS_GUIDE_SOURCE } }
                .onFailure { errors += "Sports guide $file: ${reason(it)}" }
        }
        return rows.mapTo(HashSet()) { it.key }
    }

    private fun isSports(row: NamedKey) =
        TeamNames.isSportsChannel(ChannelEntity("", 0, row.name, row.tvgId, null, row.groupTitle, "", 0, null))

    /** Backup feeds are big and change slowly: download at most every 6 hours. The last copy serves when a download fails. */
    private fun cachedFeed(url: String, maxAgeMs: Long = 6 * HOUR): InputStream {
        val file = java.io.File(cacheDir, FEED_PREFIX + Integer.toHexString(url.hashCode()))
        if (!file.exists() || System.currentTimeMillis() - file.lastModified() > maxAgeMs) {
            runCatching { download(url, file) }.onFailure {
                if (!file.exists()) throw it
                Logs.w(TAG, "${redact(url)}: ${reason(it)}. Using the copy from ${java.util.Date(file.lastModified())}")
            }
        }
        return gunzipIfNeeded(BufferedInputStream(file.inputStream()))
    }

    private fun download(url: String, file: java.io.File) {
        val response = http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute()
        response.use {
            if (!it.isSuccessful) error("HTTP ${it.code}")
            val tmp = java.io.File(file.path + ".part")
            tmp.outputStream().use { out -> it.body!!.byteStream().copyTo(out) }
            tmp.renameTo(file)
        }
    }

    /** Feeds no longer used, or too old to have anything left to show. */
    private fun dropOldFeeds(now: Long) {
        cacheDir.listFiles { f -> f.name.startsWith(FEED_PREFIX) && now - f.lastModified() > 7 * DAY }?.forEach { it.delete() }
    }

    suspend fun addSource(source: SourceEntity): Long = db.sources().insert(source)

    // ---- The user's choices

    /**
     * Imported favourites / hidden / order for [sourceId], in place of the ones here. They are
     * stored at once, and show from the source's next refresh or [applyPrefsNow].
     */
    suspend fun seedPrefs(sourceId: Long, prefs: List<ChannelPrefs>) = db.withTransaction {
        db.channels().deleteChoices(sourceId)
        ChannelChoices.imported(sourceId, prefs).chunked(CHUNK).forEach { db.channels().saveChoices(it) }
    }

    /**
     * Makes a source's channels match [prefs] straight away, without downloading anything: the
     * stored playlist is sorted into rows again under the current groups and settings. The Sky
     * layout isn't matched again; call [applySky] once every source is done.
     */
    suspend fun applyPrefsNow(sourceId: Long, prefs: List<ChannelPrefs>) = withContext(Patient) {
        seedPrefs(sourceId, prefs)
        if (db.channels().countForSource(sourceId) > 0) writeRows(sourceId) { playlistRows(sourceId) }
        Unit
    }

    /** A source's rows as its playlist gave them, before merging and the user's choices. */
    private suspend fun playlistRows(sourceId: Long): List<ChannelEntity> {
        val order = providerList.order(sourceId)
        return db.channels().forSource(sourceId).map { row ->
            val listed = order[row.id]
            row.copy(
                groupTitle = if (listed != null) listed.value else row.groupTitle, position = listed?.index ?: row.position,
                primaryId = null, streamCount = 1, rowCatchupDays = 0, skyNumber = null, skySection = null,
                favourite = false, hidden = false, sortOrder = Int.MAX_VALUE,
            )
        }.sortedBy { it.position }
    }

    /** Hides or shows one group, now and after every refresh. Hiding it hides channels shown by hand too. */
    suspend fun setGroupHidden(group: String, hidden: Boolean) {
        val before = settings.hiddenGroups()
        settings.setHiddenGroups(if (hidden) before + group else before - group)
        db.withTransaction {
            if (hidden) { db.channels().forgetShown(listOf(group)); db.channels().hideGroups(listOf(group)) }
            else db.channels().showGroups(listOf(group))
        }
    }

    /** Shows only [visible] groups, now and after every refresh. Channels hidden or shown one at a time stay so. */
    suspend fun showOnlyGroups(visible: Set<String>) {
        val all = db.channels().groups()
        val before = settings.hiddenGroups()
        val hidden = ChannelChoices.groupsToHide(all, visible, before)
        settings.setHiddenGroups(hidden)
        db.withTransaction {
            (hidden - before).chunked(CHUNK).forEach { db.channels().forgetShown(it) }
            hidden.chunked(CHUNK).forEach { db.channels().hideGroups(it) }
            all.filter { it !in hidden }.chunked(CHUNK).forEach { db.channels().showGroups(it) }
        }
    }

    suspend fun deleteSource(id: Long) {
        db.withTransaction {
            // Another playlist with the same guide may have left some of its listings to this one: they're its own from now on.
            if (db.channels().sharesGuide(id)) {
                db.sources().all().forEach { if (it.id != id) db.programmes().handOver(id, it.id) }
                db.sources().guidesWanted()
            }
            db.channels().deleteForSource(id)
            db.channels().deleteChoices(id)
            db.programmes().deleteForSource(id)
            db.sources().delete(id)
        }
        providerList.delete(id)
    }

    // ---- Refreshing

    /**
     * Refreshes the sources [ids] in turn, and only the guides of [guidesOnly], then lays out Sky and fills
     * guide gaps once for all of them. When, and that it isn't twice at once, is up to GuideWork.
     */
    suspend fun refreshAll(ids: Set<Long>, guidesOnly: Set<Long> = emptySet()) {
        if (ids.isEmpty() && guidesOnly.isEmpty()) return
        refreshLock.withLock {
            withContext(Patient) {
                // Channels first: they take seconds, and a guide can take minutes.
                val results = ids.associateWith { refreshChannels(it) }
                // Everything Silo has is where it should be already, and its guide has had its gaps filled.
                if (given != null) {
                    // One of them can be there without the other.
                    if (db.channels().countForSource(Lineup.SOURCE) > 0) (ids + guidesOnly).forEach { refreshGuide(it) }
                    runCatching { dropOldListings() }.onFailure { Logs.w(TAG, "Couldn't clear old listings", it) }
                    return@withContext
                }
                val newRows = results.values.any { it == true }
                if (newRows) layOutSky()
                val guides = ids.filter { results[it] != null } + (guidesOnly - ids)
                // Nothing could be reached: the gaps are as they were, until the backup feeds are due again.
                if (guides.isEmpty() && System.currentTimeMillis() - (gapReport?.at ?: 0) < 6 * HOUR) return@withContext
                val newListings = guides.map { refreshGuide(it) }.any { it }
                // Again only if there are new listings to compare with Sky's schedule.
                if (!newRows || newListings) layOutSky()
                runCatching { fillGuideGaps() }.onFailure { Logs.w(TAG, "Guide gap fill failed", it) }
                runCatching { dropOldListings() }.onFailure { Logs.w(TAG, "Couldn't clear old listings", it) }
            }
        }
    }

    private suspend fun layOutSky() = runCatching { applySky() }.onFailure { Logs.w(TAG, "Sky layout failed", it) }

    /** Whether any channel changed, or null if the refresh failed (the source says why). */
    private suspend fun refreshChannels(sourceId: Long): Boolean? {
        val src = db.sources().get(sourceId) ?: return null
        try {
            val started = System.currentTimeMillis()
            var timezone: String? = null
            val stored = when (src.type) {
                SourceType.XTREAM -> {
                    val live = xtream.liveChannels(XtreamClient.Account(src.url.trimEnd('/'), src.username.orEmpty(), src.password.orEmpty()))
                    // Without groups every hidden one would come back.
                    check(live.grouped || !db.channels().hasGroups(src.id)) { "The provider didn't send its groups, so Harbour kept the old list" }
                    timezone = live.timezone
                    storeChannels(src, live.entries.asSequence())
                }
                SourceType.M3U -> open(resolveUrls(src).first).bufferedReader().use { reader ->
                    var guides = emptyList<String>()
                    // Xtream-style M3Us also list films and series; this is live TV only.
                    storeChannels(src, M3uParser.parse(reader) { guides = guides + it }.filterNot { it.isVod() })
                        .also { settings.learn(src.id) { it.copy(guides = guides.distinct()) } }
                }
                SourceType.BBC -> storeChannels(src, bbc.entries(bbcRegion(src)).asSequence())
                // Nobody has shown who they are yet, and what's here is still right for the last who did.
                SourceType.SILO -> checkNotNull(given).let { g -> storeGiven(g, g.silo.whose ?: return null) }
            }
            val now = System.currentTimeMillis()
            Logs.i(TAG, "${src.name}: ${stored.count} channels in ${now - started}ms")
            db.sources().channelsDone(src.id, src.url, now, stored.count, timezone, guideBy = now + guideRetryDelay(0))
            return stored.changed
        } catch (e: CancellationException) {
            throw e
        } catch (e: ShortPlaylist) {
            Logs.w(TAG, "${src.name}: ${e.message}")
            db.sources().channelsRefused(src.id, e.count, e.message)
        } catch (e: Exception) {
            Logs.w(TAG, "Refresh failed for ${src.name}", e)
            db.sources().channelsFailed(src.id, reason(e))
        }
        return null
    }

    /** Whether any listing changed. A failure is noted on the source and tried again later, on its own. */
    private suspend fun refreshGuide(sourceId: Long): Boolean {
        val src = db.sources().get(sourceId) ?: return false
        val changed = try {
            val writer = when (src.type) {
                SourceType.BBC -> refreshBbcSchedules(src)
                SourceType.SILO -> listGiven(src, checkNotNull(given))
                else -> guides(src).takeIf { it.isNotEmpty() }?.let { refreshEpg(src, it) }
            }
            writer?.let { Logs.i(TAG, "${src.name}: guide for ${it.listed.size} channels, ${it.changes} changes") }
            db.sources().guideDone(src.id)
            writer != null && writer.changes > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logs.w(TAG, "Guide failed for ${src.name}", e)
            db.sources().guideFailed(src.id, "Guide: ${reason(e)}", System.currentTimeMillis() + guideRetryDelay(src.guideFailures))
            true // some of it may have been written
        }
        // Deleted while its guide was downloading: no refresh or delete would ever clear these.
        if (db.sources().get(src.id) == null) db.programmes().deleteForSource(src.id)
        return changed
    }

    /** The guide it was given an address for, else the provider's own, else any that the playlist itself names. */
    private suspend fun guides(src: SourceEntity): List<String> =
        resolveUrls(src).second?.let(::listOf) ?: if (src.type == SourceType.M3U) settings.learnt(src.id).guides.take(MAX_GUIDES) else emptyList()

    /** A playlist much shorter than last time: more likely a provider's bad day than its new line-up. */
    private class ShortPlaylist(val count: Int, previous: Int) : Exception() {
        override val message = "The playlist came back with only $count channels instead of $previous, so Harbour kept the old list. " +
            "If it's still like that tomorrow, Harbour will use it."
    }

    private class Stored(val count: Int, val changed: Boolean)

    private suspend fun storeChannels(src: SourceEntity, entries: Sequence<M3uEntry>): Stored {
        // Entries with the same name and guide ID (backup copies, or regions a provider names
        // alike) each keep a row: the second gets "<id>-2" and so on, and duplicate merging folds
        // them into one channel with the rest as alternative streams.
        val seen = HashMap<String, Int>()
        val parsed = entries
            .mapIndexed { index, entry ->
                val id = channelId(src.id, entry)
                entry.toChannel(src.id, index, seen.merge(id, 1, Int::plus)!!, id)
            }
            .toList()
        require(parsed.isNotEmpty()) { "No live channels found" }
        val previous = db.channels().countForSource(src.id)
        val refused = db.sources().get(src.id)?.refusedCount ?: 0
        val now = System.currentTimeMillis()
        val since = settings.learnt(src.id).shortSince.takeIf { it in 1..now && alike(parsed.size, refused) } ?: now
        if (tooShort(parsed.size, previous, refused, now - since)) {
            settings.learn(src.id) { it.copy(shortSince = since) }
            throw ShortPlaylist(parsed.size, previous)
        }
        val stored = writeRows(src.id) { parsed }
        // Before merging, rows still have the playlist's own categories and order.
        runCatching { providerList.save(src.id, parsed.map { ProviderList.Entry(it.groupTitle?.takeIf(String::isNotBlank), it.id) }) }
            .onFailure { Logs.w(TAG, "Couldn't save the provider list for ${src.name}", it) }
        return stored
    }

    /** Turns a [playlist] into a source's channel rows: the user's choices, merged duplicates and Sky places put back. */
    private suspend fun writeRows(sourceId: Long, playlist: suspend () -> List<ChannelEntity>): Stored = rowsLock.withLock {
        val dao = db.channels()
        val channels = playlist()
        val merging = settings.mergeDuplicates()
        var stored: Stored? = null
        while (stored == null) {
            val choices = dao.choices(sourceId)
            val hiddenGroups = settings.hiddenGroups()
            val gone = ChannelChoices.missing(choices, channels).map { it.channelId }
            val passed = ChannelChoices.passOn(choices, channels, gone.chunked(CHUNK).flatMap { dao.rowsOf(it) })
            val here = if (merging && choices.any { it.hidden == true }) dao.idsForSource(sourceId).toHashSet() else emptySet()
            val applied = ChannelChoices.apply(channels, choices - passed.drop.toSet() + passed.save, hiddenGroups, merging, here)
            val merged = Duplicates.merge(applied.channels, merging)
            stored = db.withTransaction {
                // Deleted while its playlist was downloading: writing now would leave channels for a
                // source that no longer exists, which no refresh or delete would ever clear.
                check(db.sources().get(sourceId) != null) { "The playlist was removed during the refresh" }
                // Something was hidden or starred meanwhile: work it out again rather than undo it.
                if (dao.choices(sourceId) != choices || settings.hiddenGroups() != hiddenGroups) return@withTransaction null
                dao.apply(passed)
                dao.apply(applied.edit)
                val changed = replaceRows(sourceId, SkyMatcher.keepPlaces(merged, dao.skyPlaces().filter { it.sourceId == sourceId }))
                Stored(merged.count { it.primaryId == null }, changed)
            }
        }
        stored
    }

    /** Writes only the rows that differ, so lists on screen aren't rebuilt for nothing. True if any did. */
    private suspend fun replaceRows(sourceId: Long, rows: List<ChannelEntity>): Boolean {
        val dao = db.channels()
        val old = dao.idsForSource(sourceId).toHashSet()
        val gone = old - rows.mapTo(HashSet()) { it.id }
        gone.chunked(CHUNK).forEach { dao.deleteIds(it) }
        var changed = gone.isNotEmpty()
        for (some in rows.chunked(CHUNK)) {
            val stored = if (old.isEmpty()) emptyMap() else dao.byIds(some.map { it.id }).associateBy { it.id }
            val different = some.filter { stored[it.id] != it }
            if (different.isNotEmpty()) { dao.upsert(different); changed = true }
        }
        return changed
    }

    // ---- Channels that come from Silo

    /** Silo's channels as [who] has them, and what Harbour channels has to say of each. */
    private suspend fun storeGiven(g: Given, who: String): Stored {
        // First, so that it's in what Silo says next.
        tellStars()
        since.clear()
        val silo = g.silo.channels(who).filter { it.unplayable == null }
        check(silo.isNotEmpty()) { if (g.silo.can(who).live) "Silo hasn\u2019t given you any channels" else "Live TV is turned off in Silo" }
        val far = if (g.far.here) try { g.far.channels().channels } catch (e: FarTv.Away) { Logs.w(TAG, "Channels without Harbour channels: ${e.message}"); null } else emptyList()
        val before = db.channels().forSource(Lineup.SOURCE)
        val had = before.mapTo(HashSet()) { Lineup.silo(it) }
        val new = who !in settings.stars().handed
        val own = if (new || silo.any { it.id !in had }) g.own() else null
        val rows = Lineup.rows(silo, far, before, own?.rows.orEmpty(), g.silo::address, System.currentTimeMillis())
        val starred = silo.filter { it.favorite }.mapTo(HashSet()) { it.id }
        // The first time, whatever were the favourites here are Silo's as well. None that it has are taken away.
        if (new && own != null) settings.editStars { s -> rows.filter { it.id in own.stars && Lineup.silo(it) !in starred }.fold(s) { all, c -> all.with(who, Lineup.silo(c)!!, true) }.let { it.copy(handed = it.handed + who) } }
        if (before.isEmpty() && own != null) seed(rows, own)
        settings.setSky(true, settings.skyRegion(), Lineup.extras(rows))
        children(g)
        val stored = writeGiven(rows, who, starred)
        tellStars()
        return stored
    }

    /** What had been hidden here, and the order the favourites were in. */
    private suspend fun seed(rows: List<ChannelEntity>, own: Given.Own) {
        val were = own.rows.associateBy { it.id }
        val choices = rows.mapNotNull { c -> ChannelChoice(c.sourceId, c.streamKey, c.id, hidden = if (c.id in own.hidden) true else null, sortOrder = were[c.id]?.sortOrder ?: Int.MAX_VALUE).takeIf { it.hidden != null || it.sortOrder != Int.MAX_VALUE } }
        db.withTransaction { choices.chunked(CHUNK).forEach { db.channels().saveChoices(it) } }
    }

    /** Which of the channels each child has. One who can't be asked for now keeps those they had. */
    private suspend fun children(g: Given) {
        val before = settings.given()
        val now = before + g.silo.children.mapNotNull { id ->
            try { id to g.silo.channels(id).mapTo(HashSet()) { it.id } } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w(TAG, "What a child has: ${reason(e)}"); null }
        }
        if (now != before) settings.setGiven(now)
    }

    private suspend fun writeGiven(rows: List<ChannelEntity>, who: String, starred: Set<String>): Stored = rowsLock.withLock {
        val dao = db.channels()
        var stored: Stored? = null
        while (stored == null) {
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
            stored = db.withTransaction {
                check(db.sources().get(Lineup.SOURCE) != null) { "Live TV was set up differently meanwhile" }
                if (dao.choices(Lineup.SOURCE) != choices || settings.stars() != stars) return@withTransaction null
                dao.apply(ChannelChoices.Edit(said, emptyList()))
                dao.apply(applied.edit)
                Stored(rows.size, replaceRows(Lineup.SOURCE, applied.channels))
            }
        }
        stored
    }

    private val telling = Mutex()
    /** Tells Silo of the favourites it hasn't been told of. Any that it can't be told of now can wait. */
    suspend fun tellStars() = telling.withLock {
        val g = given ?: return@withLock
        for ((who, some) in settings.stars().waiting) for ((channel, on) in some) {
            try { g.silo.star(who, channel, on) } catch (e: No) {
                // One that's gone is nobody's favourite. Anything else may be different later.
                if (e.code != 404) { Logs.w(TAG, "A favourite: ${e.message}"); return@withLock }
            } catch (e: java.io.IOException) { Logs.w(TAG, "A favourite: ${reason(e)}"); return@withLock }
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
    private suspend fun listGiven(src: SourceEntity, g: Given): ListingWriter? {
        val rows = db.channels().forSource(src.id)
        val now = System.currentTimeMillis()
        // Two of them can have the one guide.
        val keys = rows.distinctBy { it.epgKey }.associate { Lineup.silo(it)!! to it.epgKey }
        val who = g.silo.whose
        val was = settings.learnt(src.id)
        val of = keys.hashCode()
        val whole = was.of != of || now - was.whole !in 0 until 12 * HOUR
        val near = now + 2 * DAY
        val w = ListingWriter(db.programmes(), src.id)
        var failed: Exception? = null
        suspend fun attempt(what: suspend () -> Unit) { try { what() } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w(TAG, "Part of the guide: ${reason(e)}"); if (failed == null) failed = e } }
        suspend fun read(from: Long, until: Long) {
            /** Runs of programmes too short for Silo to say what each is. */
            val short = LinkedHashMap<String, LinkedHashMap<Long, Long>>()
            val far = g.silo.guide(who ?: return, from, until, keys.keys) { on ->
                val key = keys.getValue(on.channel)
                if (on.title == null) short.getOrPut(key, ::LinkedHashMap)[on.start] = on.stop
                // Its pictures are only good for a day. Any further off would have to be written again each time for nobody to see.
                else w.add(ProgrammeEntity(key, on.start, on.stop, on.title, null, src.id, picture = on.picture?.takeIf { on.start < near }))
            }
            if (short.isNotEmpty()) {
                val each = there(g, short.keys, from, far)
                for ((key, runs) in short) for ((start, stop) in runs) {
                    val these = each[key].orEmpty().filter { it.start >= start && it.stop <= stop }
                    if (these.isEmpty()) w.add(ProgrammeEntity(key, start, stop, "Short programmes", null, src.id)) else these.forEach { w.add(it.copy(sourceId = src.id)) }
                }
            }
            db.withTransaction { w.finish(until = far) }
        }
        attempt { read(if (whole) now - HOUR else now, near) }
        val reached = failed == null
        if (g.far.here) attempt { past(src, g, rows, now); fill(g, rows, now) }
        // With a few hundred channels the rest takes Silo minutes, so everything that somebody may be looking at has gone before it.
        if (whole && reached && who != null) attempt { read(near, now + 14 * DAY); settings.learn(src.id) { it.copy(whole = now, of = of) } }
        failed?.let { throw it }
        return w.takeIf { who != null }
    }

    /** What Harbour channels has listed for [keys], or nothing while it isn't answering. */
    private suspend fun there(g: Given, keys: Collection<String>, from: Long, until: Long): Map<String, List<ProgrammeEntity>> =
        if (!g.far.here) emptyMap() else try { g.far.listings(keys, from, until) } catch (e: FarTv.Away) { Logs.w(TAG, "What's on, from Harbour channels: ${e.message}"); emptyMap() }

    /** What can be watched again. That's a lot to read, so only when it may be different. */
    private suspend fun past(src: SourceEntity, g: Given, rows: List<ChannelEntity>, now: Long) {
        val days = rows.filter { it.catchupDays > 0 }.groupBy { it.epgKey }.mapValues { (_, all) -> all.maxOf { it.archiveDays } }
        if (days.isEmpty()) return
        val stamp = "${g.far.channels().guide} ${days.toSortedMap().hashCode()}"
        if (settings.learnt(src.id).guide == stamp) return
        val w = ListingWriter(db.programmes(), src.id)
        for (some in days.keys.chunked(FEW)) for ((key, all) in g.far.listings(some, now - some.maxOf { archiveMs(days.getValue(it)) }, now))
            all.forEach { if (it.stop <= now && it.stop > now - archiveMs(days.getValue(key))) w.add(it.copy(sourceId = src.id)) }
        // Whatever isn't in there was on all the same.
        db.withTransaction { w.finish(until = Long.MIN_VALUE) }
        settings.learn(src.id) { it.copy(guide = stamp) }
    }

    /** What's on the channels Silo has no guide for, or none that says anything for the next few hours. */
    private suspend fun fill(g: Given, rows: List<ChannelEntity>, now: Long) {
        val dao = db.programmes()
        val covered = dao.coveredKeys(now, now + 6 * HOUR).toHashSet()
        val (had, bare) = rows.filter { Lineup.listed(it.epgKey) == null }.map { it.epgKey }.distinct().partition { it in covered }
        had.chunked(CHUNK).forEach { dao.deleteKeys(BACKUP_GUIDE_SOURCE, it) }
        if (bare.isEmpty()) return
        val w = ListingWriter(dao, BACKUP_GUIDE_SOURCE)
        for (some in bare.chunked(FEW)) g.far.listings(some, now, now + 7 * DAY).values.forEach { all -> all.forEach { w.add(it.copy(sourceId = BACKUP_GUIDE_SOURCE)) } }
        db.withTransaction { w.finish() }
    }

    private suspend fun refreshBbcSchedules(src: SourceEntity): ListingWriter {
        val schedules = bbc.schedules(bbcRegion(src), src.id)
        if (schedules.programmes.isEmpty()) error(schedules.error ?: "BBC iPlayer sent no schedules")
        val writer = ListingWriter(db.programmes(), src.id)
        val recent = System.currentTimeMillis() - HOUR
        schedules.programmes.forEach { if (it.stop >= recent) writer.add(it) }
        db.withTransaction { writer.finish(schedules.incomplete) }
        return writer
    }

    private fun bbcRegion(src: SourceEntity) =
        src.url.takeIf { it in BbcIplayer.REGIONS } ?: BbcIplayer.DEFAULT_REGION

    private suspend fun refreshEpg(src: SourceEntity, urls: List<String>): ListingWriter {
        val keys = db.channels().epgKeys(src.id).toHashSet()
        val now = System.currentTimeMillis()
        // Channels with catch-up keep their past programmes for the archive window (max 7 days).
        val archive = db.channels().catchupKeys().associate { it.epgKey to now - archiveMs(it.days) }
        // Hidden channels only need a guide to be looked at when shown again, except sports: the
        // football finder searches those days ahead.
        val hidden = db.channels().hiddenKeys(src.id).groupBy { it.epgKey }
        val brief = HashMap<String, Boolean>()
        // Some guides give everything that's on its channel's logo, which isn't a picture of it.
        val logos = db.channels().logos(src.id).toHashSet()
        val stamps = Stamps()
        val writer = ListingWriter(db.programmes(), src.id)
        var failed: Exception? = null
        /** Channels that only part of their listings came for. */
        val part = HashSet<String>()
        for (url in urls) {
            val here = HashSet<String>()
            try {
                open(url).use { input ->
                    // One guide of several may have none of these channels in it, and be big.
                    XmltvParser.parse(input, accept = { it in keys }, onChannel = if (urls.size > 1) { _, _ -> } else null) { p ->
                        if (p.stop < (archive[p.channel] ?: (now - HOUR))) return@parse
                        if (p.start > now + 2 * DAY && brief.getOrPut(p.channel) { hidden[p.channel]?.none(::isSports) ?: false }) return@parse
                        here += p.channel
                        val picture = p.picture?.takeIf { it !in logos }
                        stamps.add(p.channel, p.title, picture)
                        writer.add(ProgrammeEntity(p.channel, p.start, p.stop, p.title, p.description, src.id, picture = picture))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = e
                part += here
            }
        }
        db.withTransaction { writer.finish(part); if (failed == null) writer.dropUnlisted(keys, now); stamps.found.forEach { (key, picture) -> db.programmes().unstamp(key, picture) } }
        failed?.let { throw it }
        if (writer.listed.isEmpty() && db.programmes().hasUpcoming(src.id, now)) error("the provider sent an empty guide, so Harbour kept the old one")
        return writer
    }

    /** Listings past their channel's catch-up window, and those of channels no playlist has any more. */
    private suspend fun dropOldListings() {
        val now = System.currentTimeMillis()
        val dao = db.programmes()
        val channels = db.channels().allEpgKeys().toHashSet()
        dao.keys().filter { it !in channels }.chunked(CHUNK).forEach { dao.deleteAll(it) }
        dao.deletePast(now - HOUR)
        db.channels().catchupKeys().map { it.days }.distinct().forEach { dao.deleteArchived(it, now - archiveMs(it)) }
    }

    private fun open(url: String): InputStream {
        val response = http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute()
        if (!response.isSuccessful) {
            response.close()
            error("HTTP ${response.code} from ${redact(url)}")
        }
        return gunzipIfNeeded(BufferedInputStream(response.body!!.byteStream()))
    }

    /** Sniff gzip magic bytes: many EPG feeds are .xml.gz without Content-Encoding. */
    private fun gunzipIfNeeded(stream: BufferedInputStream): InputStream {
        stream.mark(2)
        val gz = stream.read() == 0x1f && stream.read() == 0x8b
        stream.reset()
        return if (gz) GZIPInputStream(stream) else stream
    }

    companion object {
        private const val TAG = "ChannelRepository"
        /** Rows per statement: SQLite takes 999 variables. */
        private const val CHUNK = 500
        /** Channels to ask Harbour channels about at once: a week of what was on each is a lot to say. */
        private const val FEW = 25
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
        private const val FEED_PREFIX = "backup_epg_"
        /** Pseudo source ids for backup guide data, so each fill can replace its own rows. */
        const val SKY_GUIDE_SOURCE = -1L
        const val BACKUP_GUIDE_SOURCE = -2L
        /** Other countries' sports guides (epgshare01). */
        const val SPORTS_GUIDE_SOURCE = -3L
        private const val MAX_COUNTRY_FEEDS = 14
        /** Of the guides a playlist names. Some name one for every country there is. */
        private const val MAX_GUIDES = 8
        const val USER_AGENT = "Harbour/0.1 (Android TV)"

        fun resolveUrls(src: SourceEntity): Pair<String, String?> = when (src.type) {
            SourceType.M3U -> src.url to src.epgUrl?.takeIf { it.isNotBlank() }
            SourceType.BBC, SourceType.SILO -> "" to null
            SourceType.XTREAM -> {
                val base = src.url.trimEnd('/')
                val auth = "username=${enc(src.username)}&password=${enc(src.password)}"
                "$base/get.php?$auth&type=m3u_plus&output=ts" to
                    (src.epgUrl?.takeIf { it.isNotBlank() } ?: "$base/xmltv.php?$auth")
            }
        }

        private fun enc(s: String?) = URLEncoder.encode(s.orEmpty(), "UTF-8")

        /** The server in [url], for logs and errors. A login can be anywhere else in it. */
        fun redact(url: String): String =
            url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')

        private fun reason(e: Throwable) = e.message ?: e.javaClass.simpleName

        private fun archiveMs(days: Int) = days.coerceAtMost(7) * DAY

        /**
         * Whether to turn down a playlist of [count] channels when the source had [previous]:
         * under half of a big list, unless it has come back about as short ([refused]) for a day,
         * or the source's address has changed since. [waited] is how long it has been.
         */
        fun tooShort(count: Int, previous: Int, refused: Int, waited: Long): Boolean = when {
            previous < 200 || count * 2 >= previous || refused == SourceEntity.ANY_SIZE -> false
            else -> !alike(count, refused) || waited < DAY
        }

        /** Give or take a few channels: a line-up is never quite the same two days running. */
        private fun alike(count: Int, refused: Int) = refused > 0 && kotlin.math.abs(count - refused) <= maxOf(10, refused / 10)

        /** How long to wait after a guide has failed [failures] times before: half an hour, doubling to 8 hours. */
        fun guideRetryDelay(failures: Int): Long = (HOUR / 2) shl failures.coerceIn(0, 4)

        private val VOD_PATH = Regex("/(movie|series)/[^/]+/[^/]+/")
        private val VOD_EXT = Regex("\\.(mkv|mp4|avi|m4v)(\\?.*)?$", RegexOption.IGNORE_CASE)
        fun M3uEntry.isVod() = VOD_PATH.containsMatchIn(url) || VOD_EXT.containsMatchIn(url)

        fun channelId(sourceId: Long, entry: M3uEntry): String = channelId(sourceId, entry.tvgId, entry.name)

        /**
         * The first 8 bytes of a digest, in hex. Favourites and choices are kept under it, so it can never come out differently.
         * Written out by hand because a playlist can have tens of thousands of entries, and format() was most of the work.
         */
        fun channelId(sourceId: Long, tvgId: String?, name: String): String {
            val raw = "$sourceId|${tvgId.orEmpty()}|$name"
            val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
            return String(CharArray(16) { HEX[(digest[it / 2].toInt() shr if (it % 2 == 0) 4 else 0) and 15] })
        }

        private const val HEX = "0123456789abcdef"

        /** The channel as the playlist has it; [ChannelChoices] adds what the user chose. [plain] is its [channelId]. */
        fun M3uEntry.toChannel(sourceId: Long, index: Int, occurrence: Int = 1, plain: String = channelId(sourceId, this)): ChannelEntity = ChannelEntity(
            id = if (occurrence > 1) "$plain-$occurrence" else plain,
            sourceId = sourceId,
            name = name,
            tvgId = tvgId,
            logo = logo,
            groupTitle = group,
            streamUrl = url,
            position = index,
            number = number,
            // Some playlists have a way of their own of asking for what was on, and it isn't one that Harbour knows.
            catchupDays = catchupDays?.takeIf { it > 0 && XtreamClient.replays(url) } ?: 0,
        )
    }
}
