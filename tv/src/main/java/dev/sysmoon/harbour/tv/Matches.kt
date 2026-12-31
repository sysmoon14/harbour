package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.FootballData
import dev.sysmoon.harbour.tv.data.Lineup
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.StreamCandidate
import dev.sysmoon.harbour.tv.net.FarTv
import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.PlaybackState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/** What's followed: competitions, and teams by their numbers. [every]: there's a reminder for each match those teams have. */
class Followed(val competitions: List<Competition>, val teams: Set<String>, val every: Boolean)

/** How many days are listed, counting from yesterday. */
private const val DAYS = FootballData.DAYS_AHEAD + 1

suspend fun Tv.followed() = Followed(Competition.enabled(settings.competitions()), settings.myTeams.first(), settings.reminderRules.first().any { it.teams })

/** The matches from last time, straight off the disk. Nothing for a competition there are none kept of. */
suspend fun Tv.keptMatches(some: List<Competition>): Map<Competition, List<Fixture>> = coroutineScope {
    val from = FootballData.today().minusDays(1)
    some.map { c -> async { football.saved(c, from, DAYS)?.let { c to it } } }.awaitAll().filterNotNull().toMap()
}

/** The matches as they stand, each competition's handed over as it comes. */
suspend fun Tv.matches(some: List<Competition>, got: suspend (Competition, FootballData.Answer) -> Unit) = coroutineScope {
    for (c in some) launch {
        val answer = football.refresh(c, FootballData.today().minusDays(1), DAYS, scoresMaxAge = 50_000L)
        answer.error?.let { Logs.w("Football", "Couldn't update ${c.label}: ${it.message}") }
        got(c, answer)
        rules.follow(answer.fixtures)
    }
}

/** Channels that may have [f], best first, a little more of the list each time. [together] is how many of its competition's matches kick off then. */
fun Tv.mayHave(f: Fixture, together: Int): Flow<List<StreamCandidate>> {
    val far = given?.far?.takeIf { it.here } ?: return matches.find(f, together)
    return flow {
        // Silo's channels are only some of what the providers have, and a match is as likely to be on one of the rest.
        val ours = db.channels().visible().mapNotNull { c -> Lineup.far(c)?.let { it to c } }.toMap()
        try { far.match(f, together).collect { some -> emit(some.map { l -> l.candidate { ch -> ours[ch.row] ?: know(ch) } }) } } catch (e: FarTv.Away) {
            Logs.w("Football", "${e.message}, so it's only looked for on Silo's channels")
            emitAll(matches.find(f, together))
        }
    }
}

/** Someone is about to look for a match, so the channels' names are read. */
suspend fun Tv.lookingForMatches(on: Boolean) = if (on) matches.warm() else matches.release()

/** A reminder for [f], five minutes before. [every]: and for each match your teams have, from now on. */
suspend fun Tv.remindOf(f: Fixture, on: Boolean, every: Boolean) {
    if (every && !on) return rules.setTeams(false).let { }
    if (every) {
        rules.setTeams(true, from = f)
        // The rest of them are known already, so they can say so too.
        rules.follow(keptMatches(Competition.enabled(settings.competitions())).values.flatten())
    } else if (settings.reminders.first().any { it.fixtureId == f.id } != on) reminders.toggleFixture(f)
}

/** Puts [team] among yours, or takes it off. */
suspend fun Tv.support(team: String, on: Boolean) { settings.setMyTeams(settings.myTeams.first().let { if (on) it + team else it - team }) }

// ---- What's on this TV's screen

/** What has been put on: a channel by its id, which of its streams, and something shown earlier if it's that. */
data class OnScreen(val id: String, val stream: String?, val state: PlaybackState, val tape: ProgrammeEntity? = null)

/** Keeps [Tv.playing] saying what [on] is showing, for as long as it's on. */
internal suspend fun Tv.follow(on: OnScreen?) {
    if (on == null) { playing.value = NowPlaying(); return }
    val c: ChannelEntity = channel(on.id) ?: run { playing.value = NowPlaying(); return }
    val s = on.stream?.let { channel(it) } ?: c
    val count = if (given != null) c.streamCount else db.channels().streamsOf(c.primaryId ?: c.id).size.coerceAtLeast(1)
    while (true) {
        val now = System.currentTimeMillis()
        val shown = if (on.tape != null) emptyList() else tidy(window(listOf(c), now, now + 6 * 3_600_000L))
        val current = on.tape ?: shown.firstOrNull { now in it.start until it.stop }
        val was = playing.value.now?.takeIf { it.channelKey == current?.channelKey && it.start == current.start && it.title == current.title }
        fun say(p: ProgrammeEntity?) { playing.value = NowPlaying(c, p, if (on.tape != null) null else shown.firstOrNull { it.start > now && it.start >= (current?.stop ?: now) - 60_000 }, on.state, catchup = on.tape != null, stream = s, streamCount = count) }
        say(current?.copy(description = current.description?.ifEmpty { null } ?: was?.description))
        // What it's about can say which match it is, and has to be asked for by itself.
        if (given != null && current != null && playing.value.now?.description == null) about(c.id, current.start)?.let { say(current.copy(description = it)) }
        if (on.tape != null) return
        // The next programme, or a guide that has only just come.
        delay(minOf(60_000L, (current?.stop ?: Long.MAX_VALUE) - now).coerceAtLeast(1_000))
    }
}
