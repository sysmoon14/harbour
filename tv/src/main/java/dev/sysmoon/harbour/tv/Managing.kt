package dev.sysmoon.harbour.tv

import androidx.room.withTransaction
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.GroupSummary
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.Team
import kotlinx.coroutines.flow.Flow

// Setting up live TV. What takes long is only asked for in here: GuideWork gets on with it, and says how it's going.

/** Brings everything up to date now, or just what comes from [id]. */
suspend fun Tv.again(id: Long? = null) {
    val all = db.sources().all()
    val s = all.firstOrNull { it.id == id }
    require(s?.needsLogin != true) { "enter its link or login first" }
    guide.start(if (s != null) GuideJobs(sources = setOf(s.id)) else GuideWork.everything(all))
}

suspend fun Tv.follow(competitions: Collection<String>) { settings.setCompetitions(competitions.filter { n -> Competition.entries.any { it.name == n } }.toSet()) }

/** The clubs in the competitions that are being followed. Asks for those it hasn't got, which can take a few seconds. */
suspend fun Tv.clubs(): List<Team> =
    Competition.enabled(settings.competitions()).flatMap { runCatching { scores.teams(it) }.getOrDefault(emptyList()) }.distinctBy { it.id }.sortedBy { it.name }

/** Your channels, in this order. */
suspend fun Tv.order(ids: List<String>) = db.withTransaction { ids.forEachIndexed { i, id -> db.channels().setSortOrder(id, i) } }

/** Any channel by part of its name, or everything in a group, hidden ones too: how many there are, and some of them. */
suspend fun Tv.search(q: String, group: String, limit: Int, from: Int): Pair<Int, List<ChannelEntity>> = db.channels().count(q.trim(), group) to db.channels().search(q.trim(), group, limit, from)

// ---- Reminders

/** Takes off the reminder for [key]. If it's one of a rule's, the rule carries on without that showing. */
suspend fun Tv.cancel(key: String) { reminders.all().firstOrNull { it.key == key }?.let { reminders.cancel(it) } }

/** Forgets a rule, and every reminder it made. */
suspend fun Tv.forget(rule: String) { rules.all().firstOrNull { it.key == rule }?.let { rules.remove(it) } }

// For the app, which has no business with how any of it is kept.

suspend fun Tv.playlists(): List<SourceEntity> = db.sources().all()
fun Tv.playlistsAsTheyChange(): Flow<List<SourceEntity>> = db.sources().observeAll()
suspend fun Tv.everyGroup(): List<GroupSummary> = db.channels().groupSummary()
/** Any stream at all, hidden and folded away ones too. */
suspend fun Tv.everyStream(q: String, limit: Int): List<ChannelEntity> = supply.everyStream(q, limit)
suspend fun Tv.askAfter(hours: Int) { settings.setIdleStopHours(hours) }
suspend fun Tv.support(teams: Collection<String>) { settings.setMyTeams(teams.toSet()) }
suspend fun Tv.sayGoals(on: Boolean) { settings.setGoalAlerts(on) }
