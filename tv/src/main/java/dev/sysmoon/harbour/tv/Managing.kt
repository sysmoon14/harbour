package dev.sysmoon.harbour.tv

import androidx.room.withTransaction
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.GroupSummary
import dev.sysmoon.harbour.tv.data.Reminder
import dev.sysmoon.harbour.tv.data.ReminderRule
import dev.sysmoon.harbour.tv.data.SkyLineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.Team
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.data.streamKey
import kotlinx.coroutines.flow.Flow

// Setting up live TV. What takes long is only asked for in here: GuideWork gets on with it, and says how it's going.

/** What somebody typed for a playlist, put right, or why it won't do. */
fun tidy(s: SourceEntity): SourceEntity {
    require(s.name.isNotBlank()) { "it needs a name" }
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

/** Downloads one again, or all of them. */
suspend fun Tv.again(id: Long? = null) {
    val all = db.sources().all()
    val s = all.firstOrNull { it.id == id }
    require(s?.needsLogin != true) { "enter its link or login first" }
    guide.start(if (s != null) GuideJobs(sources = setOf(s.id)) else GuideWork.everything(all))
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

suspend fun Tv.follow(competitions: Collection<String>) { settings.setCompetitions(competitions.filter { n -> Competition.entries.any { it.name == n } }.toSet()) }

/** The clubs in the competitions that are being followed. Asks for those it hasn't got, which can take a few seconds. */
suspend fun Tv.clubs(): List<Team> =
    Competition.enabled(settings.competitions()).flatMap { runCatching { football.teams(it) }.getOrDefault(emptyList()) }.distinctBy { it.id }.sortedBy { it.name }

/** Your channels, in this order. */
suspend fun Tv.order(ids: List<String>) = db.withTransaction { ids.forEachIndexed { i, id -> db.channels().setSortOrder(id, i) } }

/** Any channel by part of its name, or everything in a group, hidden ones too: how many there are, and some of them. */
suspend fun Tv.search(q: String, group: String, limit: Int, from: Int): Pair<Int, List<ChannelEntity>> = db.channels().count(q.trim(), group) to db.channels().search(q.trim(), group, limit, from)

// ---- Reminders

/** Takes off the reminder for [key]. If it's one of a rule's, the rule carries on without that showing. */
suspend fun Tv.cancel(key: String) { reminders.reminders.value.firstOrNull { it.key == key }?.let { reminders.cancel(it) } }

/** Forgets a rule, and every reminder it made. */
suspend fun Tv.forget(rule: String) { rules.rules.value.firstOrNull { it.key == rule }?.let { rules.remove(it) } }

/** A reminder as Ferry tells it. Its ids are its own, so the channel is by name. For a match, [match] is its id and [channel] the competition. */
class Told(val channel: String, val title: String, val start: Long, val stop: Long, val match: String?)

/**
 * [told] as they'll be here. Ferry doesn't say which are from "every episode", so several of one title on one channel are taken for
 * that, and several matches for every one of My teams. One already here stays.
 */
internal fun brought(told: List<Told>, channels: Map<String, ChannelEntity>, now: Long): Pair<List<Reminder>, List<ReminderRule>> {
    val rules = ArrayList<ReminderRule>()
    val coming = told.filter { it.stop > now }
    val (matches, shows) = coming.partition { it.match != null }
    val teams = if (matches.size > 1) ReminderRule(title = "Every My teams match").also { rules += it } else null
    val out = matches.mapTo(ArrayList()) { Reminder("", "fixture:${it.match}", it.start, it.stop, it.title, it.channel, it.match, teams?.key) }
    for ((channel, all) in shows.groupBy { it.channel }) {
        val c = channels[channel] ?: continue
        for ((_, same) in all.groupBy { ReminderRule.showName(it.title) }) {
            val rule = if (same.size > 1) ReminderRule(c.primaryId ?: c.id, c.epgKey, same[0].title, channel).also { rules += it } else null
            same.mapTo(out) { Reminder(c.primaryId ?: c.id, c.epgKey, it.start, it.stop, it.title, channel, rule = rule?.key) }
        }
    }
    return out to rules
}

/** Reminders set in Ferry, once the channels they're about are here. */
suspend fun Tv.bring(told: List<Told>) {
    val channels = told.filter { it.match == null }.map { it.channel }.distinct().mapNotNull { n -> called(n)?.let { n to it } }.toMap()
    val (more, new) = brought(told, channels, System.currentTimeMillis())
    settings.editReminders { list, rules ->
        (list + more.filter { m -> list.none { it.key == m.key } }).sortedBy { it.start } to rules + new.filter { n -> rules.none { it.key == n.key } }
    }
    Logs.i("Reminders", "Brought ${more.size} of ${told.size} reminders across, and ${new.size} that repeat")
}

// For the app, which has no business with how any of it is kept.

suspend fun Tv.playlists(): List<SourceEntity> = db.sources().all()
fun Tv.playlistsAsTheyChange(): Flow<List<SourceEntity>> = db.sources().observeAll()
suspend fun Tv.everyGroup(): List<GroupSummary> = db.channels().groupSummary()
/** Any stream at all, hidden and folded away ones too. */
suspend fun Tv.everyStream(q: String, limit: Int): List<ChannelEntity> = db.channels().searchAll(q, limit)
suspend fun Tv.askAfter(hours: Int) { settings.setIdleStopHours(hours) }
suspend fun Tv.support(teams: Collection<String>) { settings.setMyTeams(teams.toSet()) }
suspend fun Tv.sayGoals(on: Boolean) { settings.setGoalAlerts(on) }
