package dev.sysmoon.harbour.tv.data

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.Patient
import androidx.room.withTransaction
import dev.sysmoon.harbour.tv.parse.M3uEntry
import dev.sysmoon.harbour.tv.parse.M3uParser
import dev.sysmoon.harbour.tv.parse.XmltvParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

class ChannelRepository(
    private val db: TvDatabase,
    private val http: Call.Factory,
    private val settings: Settings,
    private val bbc: BbcIplayer,
    private val sky: SkyLineup,
    private val cacheDir: java.io.File,
    /** The playlist's own order, saved on each refresh for the provider list. */
    val providerList: ProviderList = ProviderList(db, java.io.File(cacheDir, "provider")),
) {
    private val refreshLock = Mutex()
    /** Held while a source's channel rows are worked out and written: seconds, not a whole refresh. */
    private val rowsLock = Mutex()
    private val gapLock = Mutex()
    private val xtream = XtreamClient(http)

    /** How much of its allowance the account behind [streamUrl] is using, if the provider will say within a few seconds. */
    suspend fun accountUsage(streamUrl: String): XtreamClient.Usage? {
        val account = XtreamClient.account(streamUrl) ?: return null
        return withTimeoutOrNull(5_000) { try { xtream.usage(account) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } }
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
            cachedFeed(SportsGuides.site, maxAgeMs = 24 * HOUR, check = { check(SportsGuides.parseIndex(it.reader().readText()).isNotEmpty()) { "there are no guides listed there" } }).use { SportsGuides.parseIndex(it.reader().readText()) }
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

    /**
     * Backup feeds are big and change slowly: download at most every 6 hours. The last copy serves when a download fails, or when what comes isn't
     * what it should be: [check] throws then. A page that says "try again later" comes as well as any guide does.
     */
    private suspend fun cachedFeed(url: String, maxAgeMs: Long = 6 * HOUR, check: suspend (InputStream) -> Unit = ::checkGuide): InputStream {
        val file = java.io.File(cacheDir, FEED_PREFIX + Integer.toHexString(url.hashCode()))
        if (!file.exists() || System.currentTimeMillis() - file.lastModified() > maxAgeMs) {
            runCatching { download(url, file, check) }.onFailure {
                if (!file.exists()) throw it
                Logs.w(TAG, "${redact(url)}: ${reason(it)}. Using the copy from ${java.util.Date(file.lastModified())}")
            }
        }
        return gunzipIfNeeded(BufferedInputStream(file.inputStream()))
    }

    /** A whole guide, with something on in it. */
    private suspend fun checkGuide(input: InputStream) {
        var some = false
        XmltvParser.parse(input, accept = { some = true; false }) { }
        check(some) { "there's nothing in that guide" }
    }

    /** Has [write] make a new [file], which only takes the place of the old one once it's all there. */
    private inline fun swap(file: java.io.File, write: (java.io.File) -> Unit) {
        val tmp = java.io.File(file.path + ".part")
        try { write(tmp); check(tmp.renameTo(file)) { "couldn't save ${file.name}" } } finally { tmp.delete() }
    }

    private suspend fun download(url: String, file: java.io.File, check: suspend (InputStream) -> Unit) {
        val response = http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute()
        response.use {
            if (!it.isSuccessful) error("HTTP ${it.code}")
            swap(file) { tmp ->
                tmp.outputStream().use { out -> it.body!!.byteStream().copyTo(out) }
                gunzipIfNeeded(BufferedInputStream(tmp.inputStream())).use { new -> check(new) }
            }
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
        settings.editHiddenGroups { if (hidden) it + group else it - group }
        db.withTransaction {
            if (hidden) { db.channels().forgetShown(listOf(group)); db.channels().hideGroups(listOf(group)) }
            else db.channels().showGroups(listOf(group))
        }
    }

    /** Shows only [visible] groups, now and after every refresh. Channels hidden or shown one at a time stay so. */
    suspend fun showOnlyGroups(visible: Set<String>) {
        val all = db.channels().groups()
        var before = emptySet<String>()
        var hidden = emptySet<String>()
        settings.editHiddenGroups { was -> before = was; ChannelChoices.groupsToHide(all, visible, was).also { hidden = it } }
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
        stampFile(id).delete()
    }

    // ---- Refreshing

    /**
     * Refreshes the sources [ids] in turn, and only the guides of [guidesOnly], then lays out Sky and fills
     * guide gaps once for all of them. Those that are [routine] only have their guides fetched if it's time for that as well, and without any guide
     * the gaps are only filled if [gaps] says so. When, and that it isn't twice at once, is up to GuideWork.
     */
    suspend fun refreshAll(ids: Set<Long>, guidesOnly: Set<Long> = emptySet(), routine: Set<Long> = emptySet(), gaps: Boolean = false) {
        if (ids.isEmpty() && guidesOnly.isEmpty()) return
        refreshLock.withLock {
            withContext(Patient) {
                // Channels first: they take seconds, and a guide can take minutes.
                val results = ids.associateWith { refreshChannels(it, it in routine) }
                val newRows = results.values.any { it?.changed == true }
                if (newRows) layOutSky()
                val guides = ids.filter { results[it]?.guide == true } + (guidesOnly - ids)
                // Nothing could be reached: the gaps are as they were, until the backup feeds are due again.
                val unreached = guides.isEmpty() && results.values.all { it == null }
                if (unreached && System.currentTimeMillis() - (gapReport?.at ?: 0) < 6 * HOUR) return@withContext
                val newListings = guides.map { refreshGuide(it) }.any { it }
                // Again only if there are new listings to compare with Sky's schedule.
                if (!newRows || newListings) layOutSky()
                if (gaps || unreached || guides.isNotEmpty()) runCatching { fillGuideGaps() }.onFailure { Logs.w(TAG, "Guide gap fill failed", it) }
                runCatching { Rows.dropOldListings(db) }.onFailure { Logs.w(TAG, "Couldn't clear old listings", it) }
            }
        }
    }

    private suspend fun layOutSky() = runCatching { applySky() }.onFailure { Logs.w(TAG, "Sky layout failed", it) }

    /** Whether any channel [changed], and whether the [guide] is to be fetched as well. */
    private class Refreshed(val changed: Boolean, val guide: Boolean)

    /** Null if the refresh failed (the source says why). */
    private suspend fun refreshChannels(sourceId: Long, routine: Boolean): Refreshed? {
        val src = db.sources().get(sourceId) ?: return null
        try {
            val started = System.currentTimeMillis()
            val had = db.channels().epgKeys(src.id).toHashSet()
            val unnamed = settings.learnt(src.id).guides.isEmpty()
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
                }.also { timezone = clock(src) }
                SourceType.BBC -> storeChannels(src, bbc.entries(bbcRegion(src)).asSequence())
                SourceType.SILO -> error("Silo isn't a playlist")
            }
            val now = System.currentTimeMillis()
            Logs.i(TAG, "${src.name}: ${stored.count} channels in ${now - started}ms")
            val named = unnamed && settings.learnt(src.id).guides.isNotEmpty()
            if (named || stored.changed && db.channels().guideIds(src.id).any { it !in had }) settings.learn(src.id) { it.copy(more = true) }
            val guide = !routine || guideDue(src, started)
            db.sources().channelsDone(src.id, src.url, now, stored.count, timezone, guideBy = if (guide) now + Rows.guideRetryDelay(0) else 0)
            return Refreshed(stored.changed, guide)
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

    /**
     * Whether it's time for the guide of [src] too. That's about twice a day however often the playlist is wanted, and sooner for channels that weren't
     * there last time. One that has failed has a time of its own to be tried again. Channels that only go by their names don't count: those set up for a
     * match have another name each day, and no guide has anything for them.
     */
    private suspend fun guideDue(src: SourceEntity, now: Long): Boolean {
        if (src.guideRetryAt != 0L) return src.guideRetryAt <= now
        val l = settings.learnt(src.id)
        return now - l.read !in 0 until if (l.more) MORE_MS else GUIDE_MS
    }

    /** The zone the server behind a playlist keeps its recordings in, if there are any. Only the server can say. */
    private suspend fun clock(src: SourceEntity): String? {
        val account = db.channels().recorded(src.id)?.let(XtreamClient::account) ?: return null
        return withTimeoutOrNull(10_000) { try { xtream.zone(account) } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.i(TAG, "${src.name}: its server\u2019s clock: ${reason(e)}"); null } }
    }

    /** Whether any listing changed. A failure is noted on the source and tried again later, on its own. */
    private suspend fun refreshGuide(sourceId: Long): Boolean {
        val src = db.sources().get(sourceId) ?: return false
        val began = System.currentTimeMillis()
        val changed = try {
            val writer = when (src.type) {
                SourceType.BBC -> refreshBbcSchedules(src)
                else -> guides(src).takeIf { it.isNotEmpty() }?.let { refreshEpg(src, it) }
            }
            writer?.let { Logs.i(TAG, "${src.name}: guide for ${it.listed.size} channels, ${it.changes} changes") }
            db.sources().guideDone(src.id)
            settings.learn(src.id) { it.copy(read = began, more = false) }
            writer != null && writer.changes > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logs.w(TAG, "Guide failed for ${src.name}", e)
            db.sources().guideFailed(src.id, "Guide: ${reason(e)}", System.currentTimeMillis() + Rows.guideRetryDelay(src.guideFailures))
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
                val changed = Rows.replace(db, sourceId, SkyMatcher.keepPlaces(merged, dao.skyPlaces().filter { it.sourceId == sourceId }))
                Stored(merged.count { it.primaryId == null }, changed)
            }
        }
        stored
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
        // Some guides give everything that's on its channel's logo, which isn't a picture of it. Those found last time are left out from the start: put in and
        // taken out again, each of them would look like something new every time.
        val logos = db.channels().logos(src.id).toHashSet()
        val stamps = Stamps()
        val known = stamped(src.id)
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
                        writer.add(ProgrammeEntity(p.channel, p.start, p.stop, p.title, p.description, src.id, picture = picture?.takeIf { it != known[p.channel] }))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = e
                part += here
            }
        }
        db.withTransaction { writer.finish(part); if (failed == null) writer.dropUnlisted(keys, now); stamps.found.forEach { (key, picture) -> if (known[key] != picture) db.programmes().unstamp(key, picture) } }
        failed?.let { throw it }
        if (stamps.found != known) runCatching { swap(stampFile(src.id)) { f -> f.writeText(Json.encodeToString(stampMap, stamps.found)) } }
        if (writer.listed.isEmpty() && db.programmes().hasUpcoming(src.id, now)) error("the provider sent an empty guide, so Harbour kept the old one")
        return writer
    }

    private fun stampFile(source: Long) = java.io.File(cacheDir, "stamps_$source.json")
    /** What the last guide had for a picture of everything on a channel, by the channel. */
    private fun stamped(source: Long): Map<String, String> = runCatching { Json.decodeFromString(stampMap, stampFile(source).readText()) }.getOrNull() ?: emptyMap()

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
        private const val CHUNK = Rows.CHUNK
        private const val HOUR = Rows.HOUR
        private const val DAY = Rows.DAY
        /** How old a guide gets before it comes with its playlist again. An hour short of half a day, as the playlist is never quite on time. */
        private const val GUIDE_MS = 11 * HOUR
        /** The same when there are channels that it hasn't been read for. */
        private const val MORE_MS = 3 * HOUR - HOUR / 4
        private val stampMap = MapSerializer(String.serializer(), String.serializer())
        private const val FEED_PREFIX = "backup_epg_"
        const val SKY_GUIDE_SOURCE = Rows.SKY_GUIDE_SOURCE
        const val BACKUP_GUIDE_SOURCE = Rows.BACKUP_GUIDE_SOURCE
        const val SPORTS_GUIDE_SOURCE = Rows.SPORTS_GUIDE_SOURCE
        private const val MAX_COUNTRY_FEEDS = 14
        /** Of the guides a playlist names. Some name one for every country there is. */
        private const val MAX_GUIDES = 8
        const val USER_AGENT = Rows.USER_AGENT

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

        private fun reason(e: Throwable) = Rows.reason(e)

        private fun archiveMs(days: Int) = Rows.archiveMs(days)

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

        private val VOD_PATH = Regex("/(movie|series)/[^/]+/[^/]+/")
        private val VOD_EXT = Regex("\\.(mkv|mp4|avi|m4v)(\\?.*)?$", RegexOption.IGNORE_CASE)
        fun M3uEntry.isVod() = VOD_PATH.containsMatchIn(url) || VOD_EXT.containsMatchIn(url)

        fun channelId(sourceId: Long, tvgId: String?, name: String) = Rows.channelId(sourceId, tvgId, name)
        fun channelId(sourceId: Long, entry: M3uEntry): String = channelId(sourceId, entry.tvgId, entry.name)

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
