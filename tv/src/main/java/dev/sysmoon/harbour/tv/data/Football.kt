package dev.sysmoon.harbour.tv.data

import dev.sysmoon.harbour.tv.play.NowPlaying
import dev.sysmoon.harbour.tv.play.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class Team(val id: String, val name: String, val short: String, val abbr: String, val logo: String?) {
    /** Stable key across competitions (ESPN team ids are global). */
    val key: String get() = id
}

enum class MatchState {
    UPCOMING, LIVE, FINISHED,
    /** Postponed, abandoned or called off: there's nothing to watch or be reminded of. */
    OFF,
}

/** A goal as the match report has it: who for, who by and when ("67'"). */
data class Scored(val teamId: String, val scorer: String, val minute: String?, val own: Boolean = false, val penalty: Boolean = false)

/** How a finished match was settled. */
enum class Finish { FULL_TIME, EXTRA_TIME, PENALTIES }

data class Fixture(
    val id: String,
    val competition: Competition,
    val kickoff: Long,
    val home: Team,
    val away: Team,
    val state: MatchState,
    /** "45'", "HT", "FT", or the kick-off detail; "Postponed" and the like when it's [MatchState.OFF]. */
    val detail: String,
    val homeScore: String?,
    val awayScore: String?,
    /** Broadcasters ESPN lists (mostly US networks). */
    val broadcasts: List<String>,
    val finish: Finish = Finish.FULL_TIME,
    /** The shoot-out score, when it went to penalties. */
    val homePens: String? = null,
    val awayPens: String? = null,
    /** In order, where the scores service says. Not the shoot-out. */
    val goals: List<Scored> = emptyList(),
    /** Which part of something bigger it is: a round, a tournament, a grand prix. */
    val note: String? = null,
    /** When it starts is known, and not only the day. */
    val timed: Boolean = true,
) {
    /** Two sides are playing each other. A race or a golf tournament is all its [home]. */
    val versus: Boolean get() = away.name.isNotEmpty()
    val title: String get() = if (versus) "${home.short} v ${away.short}" else home.short

    /** On now or still to come, and going ahead: what "next match" and reminders go by. */
    fun isAhead(now: Long): Boolean = state == MatchState.LIVE || (state == MatchState.UPCOMING && kickoff + (if (timed) 2 else 12) * 3_600_000L > now)

    /** A word for a list: "FT", "AET", "Pens", "Off". */
    val badge: String get() = when (state) {
        MatchState.OFF -> "Off"
        else -> when (finish) { Finish.FULL_TIME -> "FT"; Finish.EXTRA_TIME -> "AET"; Finish.PENALTIES -> "Pens" }
    }

    /** What happened, in full, for the match's own page. */
    val outcome: String get() = when {
        state == MatchState.OFF -> detail
        // Cricket says who won, and by what.
        !versus || homeScore == null || competition.sport == Sport.CRICKET -> detail.ifEmpty { "Finished" }
        finish == Finish.PENALTIES && homePens != null -> "$homeScore – $awayScore, then $homePens – $awayPens on penalties"
        finish == Finish.PENALTIES -> "$homeScore – $awayScore, settled on penalties"
        finish == Finish.EXTRA_TIME -> "After extra time $homeScore – $awayScore"
        else -> "Full time $homeScore – $awayScore"
    }
}

/**
 * How long until the scores are worth asking for again: a minute while a match is on or about to
 * be, otherwise five minutes to half an hour, depending on when the next one starts.
 */
fun nextScoresIn(fixtures: List<Fixture>, now: Long): Long {
    val near = fixtures.any {
        it.state == MatchState.LIVE || it.state == MatchState.UPCOMING && now in (it.kickoff - 10 * 60_000L)..(it.kickoff + maxOf(180, it.competition.sport.minutes) * 60_000L)
    }
    if (near) return 60_000L
    val next = fixtures.filter { it.state == MatchState.UPCOMING && it.kickoff > now }.minOfOrNull { it.kickoff - 10 * 60_000L - now }
    return (next ?: Long.MAX_VALUE).coerceIn(5 * 60_000L, 30 * 60_000L)
}

/**
 * Which streams have actually shown a competition's matches before. A stream only counts once it
 * has played for [WATCH_MS] during the match: trying one and moving on says nothing, ten minutes
 * on it says it was the right one, whichever of the list it turned out to be. Kept by [streamKey],
 * which stays the same when the provider renames the channel.
 */
class FootballPicks(
    private val settings: Settings,
    /** What is playing on this TV. */
    private val playing: Flow<NowPlaying>,
    private val scope: CoroutineScope,
    /** Who else wants to know which channels have shown a competition. */
    private val showed: suspend (Competition, List<ChannelEntity>) -> Unit = { _, _ -> },
) {
    private var job: Job? = null
    @Volatile private var chosen: Pair<String, Set<String>>? = null

    /** [channelId] was picked from the finder's list for [f]. */
    fun isShowing(f: Fixture, channelId: String): Boolean = chosen?.let { (id, ids) -> id == f.id && channelId in ids } == true

    /** The user is watching [f] from the finder's list, [ids]: up and down moves through the rest of it. */
    fun started(f: Fixture, ids: Set<String>) {
        job?.cancel()
        chosen = f.id to ids
        job = scope.launch {
            // The build-up doesn't count: that could be any programme before the match.
            delay((f.kickoff - EARLY_MS - System.currentTimeMillis()).coerceAtLeast(0))
            withTimeoutOrNull((f.kickoff + 150 * 60_000L - System.currentTimeMillis()).coerceAtLeast(0)) {
                val on = playing.map { s ->
                    // Buffering is part of watching; paused, stopped or somewhere else isn't.
                    val watching = s.state == PlaybackState.PLAYING || s.state == PlaybackState.BUFFERING
                    s.takeIf { watching && !it.catchup && (it.channel?.id in ids || it.stream?.id in ids) }
                        ?.let { listOfNotNull(it.stream, it.channel).distinctBy { c -> c.key() } }
                }
                watchedFor(WATCH_MS, on) { those ->
                    settings.recordFootballPicks(f.competition.name, those.map { it.key() })
                    showed(f.competition, those)
                    dev.sysmoon.harbour.tv.Logs.i("Football", "Remembered the channel for ${f.competition.label} (${f.title})")
                }
            }
        }
    }

    /** Streams (and, from older versions, channel ids) that have shown this competition before, most recent first. */
    suspend fun picks(c: Competition): Set<String> = settings.footballPicks()[c.name].orEmpty().toSet()
    suspend fun allPicks(): Set<String> = settings.footballPicks().values.flatten().toSet()

    companion object {
        const val WATCH_MS = 10 * 60_000L
        private const val EARLY_MS = 15 * 60_000L

        private fun ChannelEntity.key() = streamKey(sourceId, streamUrl)

        /** True when [ch] is one of [picks]. */
        fun known(ch: ChannelEntity, picks: Set<String>): Boolean = picks.isNotEmpty() && (ch.id in picks || ch.key() in picks)
    }
}

/** Calls [then] for whatever has been [on] for [ms] without a break. A change starts the clock again. */
internal suspend fun <T : Any> watchedFor(ms: Long, on: Flow<T?>, then: suspend (T) -> Unit) =
    on.distinctUntilChanged().collectLatest { if (it != null) { delay(ms); then(it) } }
