package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelChoice
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.ChannelPrefs
import dev.sysmoon.harbour.tv.data.ChannelRepository
import dev.sysmoon.harbour.tv.data.Child
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.MqttConfig
import dev.sysmoon.harbour.tv.data.SiloLineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.streamKey
import dev.sysmoon.harbour.tv.data.streamOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Everything set up for live TV: playlists, options, the Sky layout, which groups are used, My teams, and each channel's star, place,
 * and picked stream. The guide isn't in it, as each TV downloads its own.
 */
@Serializable
data class LiveSetup(
    /** Which kind of file this is. One that doesn't say is of the first. */
    val version: Int = 1,
    /** False when the logins were left out. */
    val includesPasswords: Boolean = true,
    val exportedAt: Long = 0,
    val from: String = "",
    val sources: List<ExportSource> = emptyList(),
    val settings: ExportSettings = ExportSettings(),
    val channels: List<ExportChannel> = emptyList(),
    /** Streams picked by hand. Null in files too old to say. */
    val picks: List<ExportPick>? = null,
    /** What each child has, by their profile in Silo, which is the same person on every TV. Null in files too old to say. */
    val children: List<ExportChild>? = null,
    /** What had to go because it is, or may carry, a login ("My provider: playlist link"). */
    val leftOut: List<String> = emptyList(),
)

@Serializable
data class ExportSource(
    /** This source's id on the TV the file is from; channels and Sky picks refer to it. */
    val ref: Long,
    val name: String,
    val type: SourceType,
    val url: String,
    val username: String? = null,
    val password: String? = null,
    val epgUrl: String? = null,
    val refreshHours: Int = 12,
)

@Serializable
data class ExportSettings(
    val hiddenGroups: List<String> = emptyList(),
    val mergeDuplicates: Boolean = true,
    val skyLayout: Boolean = false,
    val skyRegion: Int = 45,
    val skyExtraGroups: List<String> = emptyList(),
    /** Sky number → stream key ("<source ref>:x<stream id>"). */
    val skyOverrides: Map<String, String> = emptyMap(),
    val backupEpgUrls: List<String> = emptyList(),
    val resumeLastChannel: Boolean = true,
    // Null in files from before these were included: leave this TV's own alone.
    val mqtt: MqttConfig? = null,
    val myTeams: List<String>? = null,
    val competitions: List<String>? = null,
    val sportsGuides: Boolean? = null,
    val idleStopHours: Int? = null,
    val goalAlerts: Boolean? = null,
)

@Serializable
data class ExportChannel(
    val source: Long,
    val name: String,
    val tvgId: String? = null,
    val streamUrl: String,
    val favourite: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = Int.MAX_VALUE,
    /** Which of the playlist's channels with this name and guide ID it is, counting from 1. */
    val nth: Int = 1,
    /** False: hidden or shown because its group is, not by hand. */
    val own: Boolean = true,
    /** Set, with no name, for a channel its playlist doesn't have just now: its id on the TV the file is from. */
    val id: String? = null,
)

/** A channel, in terms another TV can find it by: ids are made from the source's own number, which differs. */
@Serializable
data class ExportRef(val source: Long, val name: String, val tvgId: String? = null, val nth: Int = 1, val id: String? = null)

/** [stream] is played first for [channel]. */
@Serializable
data class ExportPick(val channel: ExportRef, val stream: ExportRef)

/** A child's own live TV: see [Child]. What they've been watching stays on the TV they watched it on. */
@Serializable
data class ExportChild(val id: String, val stars: List<ExportRef>? = null, val lists: List<String>? = null, val yes: List<ExportRef> = emptyList(), val no: List<ExportRef> = emptyList()) {
    internal fun each(how: (ExportRef) -> ExportRef) = copy(stars = stars?.map(how), yes = yes.map(how), no = no.map(how))
}

/** The set-up from before another took its place. */
@Serializable
data class Before(val at: Long, val from: String, val export: LiveSetup)

/** What taking on a set-up did. */
class Adopted(
    val playlists: Int, val removed: Int,
    /** Playlists being downloaded. The others only had their choices changed. */
    val loading: Int,
    /** Playlists that can't load until their link or login is entered here. */
    val needLogin: List<String>,
)

/** Making a copy of the set-up, and what taking one on means. Nothing in here touches the database, so every rule can be tested. */
object Backup {
    private const val LOGINS_LEFT_OUT = 2
    const val FEEDS = "backup guide links"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun read(text: String): LiveSetup = json.decodeFromString(LiveSetup.serializer(), text)
    fun write(e: LiveSetup): String = json.encodeToString(LiveSetup.serializer(), e)
    internal fun readKept(text: String): Before = json.decodeFromString(Before.serializer(), text)
    internal fun writeKept(k: Before): String = json.encodeToString(Before.serializer(), k)

    /** Throws, saying why, unless [e] can be taken on by a TV that has [here] playlists. */
    fun check(e: LiveSetup, here: Int) {
        require(e.version in 1..LOGINS_LEFT_OUT) { "that file is from a newer version than this one" }
        require(e.sources.isNotEmpty() || here == 0) { "that set-up has no playlists, so it would remove ${if (here == 1) "the one" else "all $here"} on this TV. Nothing was changed" }
    }

    /** One stored choice, about [channel], or about one its playlist doesn't have just now: that one is told by its stream. */
    fun exported(c: ChannelChoice, channel: ChannelEntity?, hiddenGroups: Set<String>) = ExportChannel(
        source = c.sourceId, name = channel?.name.orEmpty(), tvgId = channel?.tvgId,
        streamUrl = if (channel?.streamKey == c.streamKey) channel.streamUrl else streamOf(c.streamKey),
        favourite = c.favourite, hidden = c.hidden ?: (channel?.groupTitle != null && channel.groupTitle in hiddenGroups),
        sortOrder = c.sortOrder, nth = nth(c.channelId), own = c.hidden != null, id = c.channelId.takeIf { channel == null },
    )

    // ---- Leaving logins out

    /** [e] with no login in it anywhere, links that may carry one included. [LiveSetup.leftOut] says what went. */
    fun withoutLogins(e: LiveSetup): LiveSetup {
        val leftOut = ArrayList<String>()
        val sources = e.sources.map { src ->
            var url = src.url
            if (src.type == SourceType.XTREAM) url = serverOnly(url)
            else if (src.type == SourceType.M3U && carriesLogin(url)) { url = ""; leftOut += "${src.name}: playlist link" }
            val guide = src.epgUrl?.takeIf { it.isNotBlank() }
            val guideLogin = guide != null && carriesLogin(guide)
            if (guideLogin) leftOut += "${src.name}: guide link"
            if (!src.username.isNullOrEmpty()) leftOut += "${src.name}: username and password"
            src.copy(url = url, username = null, password = null, epgUrl = guide.takeIf { !guideLogin })
        }
        val feeds = e.settings.backupEpgUrls.filterNot(::carriesLogin)
        if (feeds.size < e.settings.backupEpgUrls.size) leftOut += FEEDS
        // These name a stream by its number, or by its whole address when it has none.
        val overrides = e.settings.skyOverrides.filterValues { STREAM_NUMBER.matches(it) || BbcIplayer.isBbc(it.substringAfter(':')) }
        if (overrides.size < e.settings.skyOverrides.size) leftOut += "Sky channels picked from a link playlist"
        val mqtt = e.settings.mqtt
        if (mqtt != null && (mqtt.username.isNotEmpty() || mqtt.password.isNotEmpty())) leftOut += "MQTT username and password"
        return e.copy(
            // A version of its own, which anything too old to know it turns down. That would take a source without its link for a different one, and delete its own.
            version = LOGINS_LEFT_OUT,
            includesPasswords = false,
            sources = sources,
            settings = e.settings.copy(backupEpgUrls = feeds, mqtt = mqtt?.copy(username = "", password = ""), skyOverrides = overrides),
            channels = e.channels.map { it.copy(name = safeName(it.name), streamUrl = safeStreamUrl(it.streamUrl)) },
            picks = e.picks?.map { p -> p.copy(channel = p.channel.copy(name = safeName(p.channel.name)), stream = p.stream.copy(name = safeName(p.stream.name))) },
            children = e.children?.map { c -> c.each { it.copy(name = safeName(it.name)) } },
            leftOut = leftOut,
        )
    }

    /** Older versions called a channel with no name by its address. */
    private fun safeName(name: String) = name.takeUnless { "://" in it }.orEmpty()

    private val STREAM_NUMBER = Regex("""\d+:x\d+""")
    private val LIVE_STREAM = Regex("""/live/[^/]+/[^/]+/(\d+)(?![^/.?])""")

    /** A stream's address with no login in it: its number, which is all [dev.sysmoon.harbour.tv.data.streamKey] needs to find it again, or nothing. */
    fun safeStreamUrl(url: String): String = when {
        BbcIplayer.isBbc(url) -> url
        else -> LIVE_STREAM.find(url)?.let { "/live/-/-/${it.groupValues[1]}" }.orEmpty()
    }

    /** Lists and guides published for everyone, whatever their paths look like. */
    private val PUBLIC_HOSTS = setOf("epgshare01.online", "raw.githubusercontent.com", "iptv-org.github.io", "i.mjh.nz")

    /**
     * True unless a link is plainly to a file anyone could fetch: "server/guide.xml.gz", or one inside a folder with an everyday name.
     * A login can sit in the query, in front of the host or anywhere in the path, so any doubt leaves the link out: that is said on the
     * page and easily put right, and a login that has been passed on is not.
     */
    fun carriesLogin(url: String): Boolean {
        val rest = url.trim().substringAfter("://")
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if ('?' in rest || '#' in rest || '@' in host) return true
        if (host.lowercase() in PUBLIC_HOSTS) return false
        val path = rest.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
        if (path.isEmpty()) return false
        return path.size > 2 || (path.size == 2 && path[0].lowercase() !in FOLDERS) || !FILE.containsMatchIn(path.last()) || path.any(::looksRandom)
    }
    private val FOLDERS = setOf("m3u", "epg", "xmltv", "guide", "guides", "playlist", "playlists", "iptv", "tv", "lists", "files", "output")
    private val FILE = Regex("""\.(m3u8?|xml|gz|xz|zip)$""", RegexOption.IGNORE_CASE)

    /** Letters and numbers in a jumble, or very long: a key rather than a name. "epg_uk1" and "guide" are names. */
    private fun looksRandom(part: String): Boolean = part.split('.', '-', '_', '=', '%').any { word ->
        word.length >= 14 || (word.length >= 6 && word.any(Char::isDigit) && !NAME_AND_NUMBER.matches(word))
    }
    private val NAME_AND_NUMBER = Regex("""[A-Za-z]+\d{1,2}""")

    private fun serverOnly(url: String): String {
        val rest = url.substringAfter("://").substringBefore('?').substringBefore('#')
        val server = url.substringBefore("://", "http") + "://" + rest.substringBefore('/').substringAfterLast('@')
        val whole = server + "/" + rest.substringAfter('/', "")
        return if (carriesLogin(whole)) server else whole.trimEnd('/')
    }

    // ---- Making this TV match a set-up

    /** What taking a set-up on does to the playlists here. [ids]: its number for a source, and the one here. */
    class Plan(
        val ids: Map<Long, SourceEntity>, val add: List<Pair<Long, SourceEntity>>, val remove: List<SourceEntity>,
        /** Already here, but the provider has to be asked again. */
        val reload: Set<Long>,
    )

    /**
     * Pairs the playlists of [e] with the [existing] ones: the same server and login, or, where those were left out of the file (or that
     * TV doesn't have them either), the same name, or the only one of its kind on both sides.
     */
    fun plan(existing: List<SourceEntity>, e: LiveSetup, mergeChanged: Boolean): Plan {
        val left = existing.toMutableList()
        val found = HashMap<Long, SourceEntity>()
        fun take(src: ExportSource, match: SourceEntity?) { if (match != null) { found[src.ref] = match; left.remove(match) } }
        fun sameUrl(a: SourceEntity, b: ExportSource) = a.url.trimEnd('/') == b.url.trimEnd('/')
        for (src in e.sources) take(src, left.firstOrNull { it.type == src.type && src.url.isNotBlank() && sameUrl(it, src) && it.username.orEmpty() == src.username.orEmpty() })
        val open = { e.sources.filter { it.ref !in found } }
        for (src in open().filter { withoutLogin(e, it) }) take(src, left.firstOrNull { it.type == src.type && it.name.equals(src.name, ignoreCase = true) && fits(it, src) })
        for (src in open().filter { withoutLogin(e, it) }) if (open().count { it.type == src.type } == 1) take(src, left.singleOrNull { it.type == src.type && fits(it, src) })
        val ids = found.mapValues { (ref, old) -> e.sources.first { it.ref == ref }.let { updated(old, it, logins = !withoutLogin(e, it)) } }
        return Plan(
            ids = ids,
            add = e.sources.filter { it.ref !in found }.map { src ->
                val new = SourceEntity(name = src.name, type = src.type, url = src.url, username = src.username, password = src.password, epgUrl = src.epgUrl, refreshHours = src.refreshHours)
                src.ref to if (new.needsLogin) new.copy(lastError = "Needs its link or login, which was left out of the backup") else new
            },
            remove = left,
            reload = ids.filter { (ref, new) -> mergeChanged || loadsDifferently(found.getValue(ref), new) }.values.map { it.id }.toSet(),
        )
    }

    /** Nobody has entered this one's login on the other TV, or the file leaves them all out. Either way the one here stays. */
    private fun withoutLogin(e: LiveSetup, src: ExportSource) = !e.includesPasswords || when (src.type) {
        SourceType.M3U -> src.url.isBlank()
        SourceType.XTREAM -> src.url.isBlank() || src.username.isNullOrBlank()
        SourceType.BBC -> false
    }

    /** A file without logins says nothing about this one's link, or says the same. */
    private fun fits(old: SourceEntity, src: ExportSource) = (src.username.isNullOrEmpty() || src.username == old.username) &&
        (src.url.isBlank() || (src.type == SourceType.XTREAM && serverOnly(old.url).trimEnd('/') == src.url.trimEnd('/')))

    private fun updated(old: SourceEntity, src: ExportSource, logins: Boolean) = old.copy(
        name = src.name, refreshHours = src.refreshHours,
        password = src.password ?: old.password,
        // Without logins, no guide link may only mean that it had to be left out.
        epgUrl = if (logins) src.epgUrl else src.epgUrl ?: old.epgUrl,
    )

    /** The provider would be asked for something else: a new name or refresh time isn't that. */
    fun loadsDifferently(a: SourceEntity, b: SourceEntity) =
        a.type != b.type || a.url != b.url || a.username.orEmpty() != b.username.orEmpty() ||
            a.password.orEmpty() != b.password.orEmpty() || a.epgUrl.orEmpty() != b.epgUrl.orEmpty()

    /** "<id>-2" is the playlist's second channel with that name and guide ID. */
    fun nth(channelId: String) = channelId.substringAfter('-', "1").toIntOrNull() ?: 1
    private fun idOf(source: Long, tvgId: String?, name: String, nth: Int) =
        ChannelRepository.channelId(source, tvgId, name).let { if (nth > 1) "$it-$nth" else it }

    /** The choices for each source here, from the file's numbering ([ids]) to the one here. */
    fun prefs(e: LiveSetup, ids: Map<Long, Long>): Map<Long, List<ChannelPrefs>> {
        val byRef = e.channels.groupBy { it.source }
        return ids.entries.associate { (ref, id) -> id to choices(id, byRef[ref].orEmpty()) }
    }
    private fun choices(id: Long, channels: List<ExportChannel>) =
        channels.map { ChannelPrefs(it.id ?: idOf(id, it.tvgId, it.name, it.nth), it.favourite, it.hidden.takeIf { _ -> it.own }, it.sortOrder, it.streamUrl) }

    private fun id(r: ExportRef, ids: Map<Long, Long>) = r.id ?: ids[r.source]?.let { idOf(it, r.tvgId, r.name, r.nth) }

    fun pins(picks: List<ExportPick>, ids: Map<Long, Long>): Map<String, String> =
        picks.mapNotNull { p -> (id(p.channel, ids) ?: return@mapNotNull null) to (id(p.stream, ids) ?: return@mapNotNull null) }.toMap()

    /** What each child has, keeping what they've been watching from [before]. */
    fun children(all: List<ExportChild>, ids: Map<Long, Long>, before: Map<String, Child>): Map<String, Child> = before.mapValues { (_, c) -> Child(recents = c.recents) } + all.associate { c ->
        fun List<ExportRef>.marks() = mapNotNull { r -> id(r, ids)?.let { Marked(listOf(it)) } }
        c.id to Child(c.stars?.marks(), before[c.id]?.recents.orEmpty(), c.lists?.toSet(), c.yes.marks(), c.no.marks())
    }

    /** Channels put on a Sky number by hand, "<source>:<stream>", from the file's numbering to the one here. */
    fun overrides(picked: Map<String, String>, ids: Map<Long, Long>): Map<Int, String> = picked.mapNotNull { (n, key) ->
        val number = n.toIntOrNull() ?: return@mapNotNull null
        val id = ids[key.substringBefore(':').toLongOrNull()] ?: return@mapNotNull null
        number to "$id:${key.substringAfter(':')}"
    }.toMap()

    /** The same for two copies of one set-up, whenever they were made and however that TV numbers its playlists. */
    fun fingerprint(e: LiveSetup): String {
        val index = e.sources.mapIndexed { i, src -> src.ref to i.toLong() }.toMap()
        fun remap(r: ExportRef) = r.copy(source = index[r.source] ?: -1, id = null)
        val normal = e.copy(
            exportedAt = 0, from = "",
            sources = e.sources.map { it.copy(ref = index.getValue(it.ref)) },
            channels = e.channels.map { it.copy(source = index[it.source] ?: -1, id = null) }.sortedWith(compareBy({ it.source }, { it.name }, { it.streamUrl })),
            settings = e.settings.copy(skyOverrides = e.settings.skyOverrides.mapValues { (_, k) -> "${index[k.substringBefore(':').toLongOrNull()]}:${k.substringAfter(':')}" }.toSortedMap()),
            picks = e.picks?.map { p -> p.copy(channel = remap(p.channel), stream = remap(p.stream)) },
            children = e.children?.map { it.each(::remap) },
        )
        return MessageDigest.getInstance("SHA-1").digest(write(normal).toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

// ---- On this TV

/** Everything set up here. [logins]: with the passwords, and the links that carry them. */
suspend fun Tv.export(from: String, logins: Boolean): LiveSetup {
    val s = settings
    val hiddenGroups = s.hiddenGroups()
    val choices = db.channels().allChoices()
    val named = choices.map { it.channelId }.distinct().chunked(500).flatMap { db.channels().byIds(it) }.associateBy { it.id }
    val pins = s.pinnedStreams()
    val pinned = (pins.keys + pins.values).distinct().chunked(500).flatMap { db.channels().byIds(it) }.associate { it.id to ExportRef(it.sourceId, it.name, it.tvgId, Backup.nth(it.id)) }
    val kids = s.children().filterValues { it.stars != null || it.limited || it.yes.isNotEmpty() }.toSortedMap()
    val theirs = found(kids.values.flatMap { it.stars.orEmpty() + it.yes + it.no }.distinct())
    fun List<Marked>.refs() = map { m -> theirs[m]?.let { ExportRef(it.sourceId, it.name, it.tvgId, Backup.nth(it.id)) } ?: ExportRef(0, "", id = m.ids.first()) }
    val all = LiveSetup(
        exportedAt = System.currentTimeMillis(), from = from,
        sources = db.sources().all().filter { it.url != SiloLineup.PREFIX }.map { ExportSource(it.id, it.name, it.type, it.url, it.username, it.password, it.epgUrl, it.refreshHours) },
        settings = ExportSettings(
            hiddenGroups = hiddenGroups.sorted(), mergeDuplicates = s.mergeDuplicates(),
            skyLayout = s.skyLayout(), skyRegion = s.skyRegion(), skyExtraGroups = s.skyExtraGroups().sorted(), skyOverrides = s.skyOverrides().mapKeys { it.key.toString() },
            backupEpgUrls = s.backupEpgUrls(), resumeLastChannel = s.resumeLastChannel(), mqtt = s.mqtt(),
            myTeams = s.myTeams.first().sorted(), competitions = s.competitions().sorted(), sportsGuides = s.sportsGuides(),
            idleStopHours = s.idleStopHours(), goalAlerts = s.goalAlerts.first(),
        ),
        channels = choices.map { Backup.exported(it, named[it.channelId], hiddenGroups) },
        picks = pins.map { (row, stream) -> ExportPick(pinned[row] ?: ExportRef(0, "", id = row), pinned[stream] ?: ExportRef(0, "", id = stream)) }
            .sortedBy { "${it.channel.source}|${it.channel.name}|${it.channel.tvgId}|${it.channel.nth}|${it.channel.id}" },
        children = kids.map { (id, c) -> ExportChild(id, c.stars?.refs(), c.lists?.sorted(), c.yes.refs(), c.no.refs()) },
    )
    return if (logins) all else Backup.withoutLogins(all)
}

/**
 * Makes everything here as it is in [e]. Playlists already here are kept, and only downloaded again if the provider has to be asked for
 * something else. [pressed]: somebody asked for it, so new ones download straight away. What was here before can be had back.
 */
suspend fun Tv.adopt(e: LiveSetup, pressed: Boolean = true, keep: Boolean = true): Adopted = moving.withLock {
    val existing = db.sources().all()
    Backup.check(e, existing.size)
    if (keep && existing.isNotEmpty()) keep(e.from)
    take(existing, e, pressed)
}

private suspend fun Tv.take(existing: List<SourceEntity>, e: LiveSetup, pressed: Boolean): Adopted {
    val s = settings
    val plan = Backup.plan(existing, e, mergeChanged = e.settings.mergeDuplicates != s.mergeDuplicates())
    val ids = HashMap<Long, Long>()
    plan.ids.forEach { (ref, new) -> if (new !in existing) db.sources().update(new); ids[ref] = new.id }
    plan.add.forEach { (ref, new) -> ids[ref] = repository.addSource(new) }
    plan.remove.forEach { repository.deleteSource(it.id) }
    suspend fun layout() = listOf(s.hiddenGroups(), s.skyLayout(), s.skyRegion(), s.skyOverrides())
    suspend fun feeds() = listOf(s.backupEpgUrls(), s.sportsGuides())
    val was = layout() to feeds()
    with(e.settings) {
        s.setHiddenGroups(hiddenGroups.toSet())
        s.setMergeDuplicates(mergeDuplicates)
        s.setSky(skyLayout, skyRegion, skyExtraGroups.toSet())
        s.setSkyOverrides(Backup.overrides(skyOverrides, ids))
        s.setBackupEpgUrls(if (Backup.FEEDS in e.leftOut) (backupEpgUrls + s.backupEpgUrls().filter(Backup::carriesLogin)).distinct() else backupEpgUrls)
        s.setResumeLastChannel(resumeLastChannel)
        // Without passwords, the ones already here stay.
        mqtt?.let { new -> s.mqtt().let { old -> s.setMqtt(new.copy(username = new.username.ifEmpty { if (e.includesPasswords) "" else old.username }, password = new.password.ifEmpty { old.password })) } }
        myTeams?.let { s.setMyTeams(it.toSet()) }
        competitions?.let { s.setCompetitions(it.toSet()) }
        sportsGuides?.let { s.setSportsGuides(it) }
        idleStopHours?.let { s.setIdleStopHours(it) }
        goalAlerts?.let { s.setGoalAlerts(it) }
    }
    e.picks?.let { s.setPinnedStreams(Backup.pins(it, ids)) }
    e.children?.let { all -> s.editChildren { was -> Backup.children(all, ids, was) } }

    val sources = db.sources().all()
    val load = sources.filter { !it.needsLogin && (it.id in plan.reload || it.lastRefreshed == 0L) }.map { it.id }.toSet()
    // Kept for a playlist that hasn't loaded yet too, however long that takes.
    Backup.prefs(e, ids).forEach { (id, prefs) -> repository.applyPrefsNow(id, prefs) }
    // Now, as those that are kept may not be downloaded again.
    mend()
    afresh()
    val moved = was.first != layout()
    guide.later(GuideJobs(sources = if (pressed) emptySet() else load, sky = moved || plan.remove.isNotEmpty(), gaps = moved || was.second != feeds()))
    if (pressed) guide.start(GuideJobs(sources = load))
    Logs.i("Backup", "Set up from ${e.from}: ${ids.size} playlists, ${load.size} to download, ${plan.remove.size} removed")
    return Adopted(ids.size, plan.remove.size, load.size, sources.filter { it.needsLogin }.map { it.name })
}

/** Remembers how everything is now, logins included, where only Harbour can read it. */
private suspend fun Tv.keep(from: String) {
    val now = Backup.writeKept(Before(System.currentTimeMillis(), from, export("", logins = true)))
    withContext(Dispatchers.IO) {
        val part = File(kept.path + ".part")
        part.writeText(now)
        check(part.renameTo(kept)) { "a copy of this TV's set-up couldn't be kept first, so nothing was changed" }
    }
}

/** The set-up from before the last one was brought in, if there was one. */
suspend fun Tv.before(): Before? = withContext(Dispatchers.IO) { kept.takeIf { it.exists() }?.let { f -> runCatching { Backup.readKept(f.readText()) }.getOrNull() } }

/** Puts that back. */
suspend fun Tv.undo(): Adopted = moving.withLock {
    val before = requireNotNull(before()) { "there is nothing to undo" }
    take(db.sources().all(), before.export, pressed = true).also { withContext(Dispatchers.IO) { kept.delete() } }
}
