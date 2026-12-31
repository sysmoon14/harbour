package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Evidence
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.Scores
import dev.sysmoon.harbour.tv.data.MatchFinder
import dev.sysmoon.harbour.tv.data.MatchState
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.SportsGuides
import dev.sysmoon.harbour.tv.data.StreamCandidate
import dev.sysmoon.harbour.tv.data.TeamNames
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.football
import dev.sysmoon.harbour.tv.matches
import dev.sysmoon.harbour.tv.repository
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * The channels a match could be on that aren't in the TVs' own lists: other countries', the clubs' own, and those a provider sets up
 * for a single match. Harbour's Football page finds them among everything the provider has. Silo can only play what it has been told
 * of, so they are found here the same way, for every match of the days ahead, and Silo is told of them all.
 */
class Football(private val tv: Tv, private val kept: Kept) {
    /** The groups they go into in Silo. Harbour tells an event from a club by the group's name, so the words matter. [days] is how long one stays after its last match. */
    @Serializable
    enum class Part(val group: String, val days: Int) { CHANNELS("Football", 45), CLUBS("Football clubs", 45), EVENTS("Football events", 1) }

    /** The channel [row] could have had a match, on [day] the last we knew. */
    @Serializable
    data class Seen(val row: String, val part: Part, val day: Long)

    class Extra(val channel: ChannelEntity, val part: Part) {
        /** There's a beIN Sports 1 in half the world, so it says which. */
        val name: String get() = channel.displayName.let { name ->
            val country = if (part != Part.CHANNELS || COUNTRY.containsMatchIn(name)) null else country(channel)
            if (country == null) name else "$country | $name"
        }
        /** The same for "UK: Sky Sports Football" and "UK | Sky Sports Football". */
        internal val key: String get() = COUNTRY.replace(name) { "${it.groupValues[1]} " }.lowercase().replace(SPACES, " ")
    }

    /** When it last looked, and for how many matches. */
    class Look(val at: Long, val matches: Int)
    @Volatile var last: Look? = null
        private set
    @Volatile var looking = false
        private set

    private val sooner = Channel<Unit>(Channel.CONFLATED)
    /** Something it goes by has changed. */
    fun again() { sooner.trySend(Unit) }

    /** Looks whenever there may be something new to find: a playlist or a guide has come in, other competitions are followed, or some hours have gone by. */
    suspend fun keepLooking(): Unit = coroutineScope {
        launch { tv.worked.collect { again() } }
        var was: Any? = null
        var retry = Long.MAX_VALUE
        while (true) {
            val quiet = tv.guide.underway().none
            if (quiet) try {
                val now = listOf(tv.db.sources().all().map { listOf(it.id, it.lastRefreshed, it.channelCount) }, tv.repository.gapReport?.at, tv.settings.competitions(), System.currentTimeMillis() / EVERY_MS)
                if (now != was || System.currentTimeMillis() > retry) {
                    was = now; looking = true; retry = System.currentTimeMillis() + RETRY_MS
                    if (look()) retry = Long.MAX_VALUE
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Logs.w(TAG, "Couldn't look for the matches", e) } finally { looking = false }
            withTimeoutOrNull(if (quiet) 60_000L else 1_000L) { sooner.receive() }
        }
    }

    /** False if it's worth trying again soon. */
    private suspend fun look(): Boolean {
        if (!tv.ready()) return true
        val began = System.currentTimeMillis()
        val today = Scores.today()
        val answers = coroutineScope { Competition.enabled(tv.settings.competitions()).map { c -> async { tv.football.refresh(c, today, DAYS, scoresMaxAge = EVERY_MS / 2) } }.awaitAll() }
        answers.firstNotNullOfOrNull { it.error }?.let { Logs.w(TAG, "Couldn't update every match: ${it.message}") }
        val ahead = answers.flatMap { it.fixtures }.filter { it.isAhead(began) }
        val found = HashMap<String, Part>()
        try {
            for (f in ahead) for (c in tv.matches.find(f, ahead.count { it.competition == f.competition && abs(it.kickoff - f.kickoff) <= 30 * 60_000L }, askSky = false).last()) found.merge(c.channel.id, part(c), ::maxOf)
        } finally { tv.matches.release() }
        val day = began / DAY
        kept.change { m -> m.copy(matches = (m.matches.filter { it.row !in found && day - it.day <= it.part.days } + found.map { (row, part) -> Seen(row, part, day) }).sortedBy { it.row }) }
        last = Look(System.currentTimeMillis(), ahead.size)
        Logs.i(TAG, "Looked for ${ahead.size} matches in ${System.currentTimeMillis() - began} ms: ${found(runCatching { tv.listed() }.getOrDefault(emptyList())).size} channels that aren't in the list could have one" + if (kept.now.football) "" else ". Silo isn't told of them")
        return answers.all { it.error == null }
    }

    /** One named after the match, or kept with others like it, is only there for that, whatever its guide says. */
    private fun part(c: StreamCandidate) = when {
        c.reason.startsWith("Club channel") -> Part.CLUBS
        c.reason.startsWith("Channel name") || c.group == StreamCandidate.Group.EVENT || EVENTS.containsMatchIn(c.channel.groupTitle.orEmpty()) -> Part.EVENTS
        else -> Part.CHANNELS
    }

    /** What has been found and isn't among [listed]. One that was hidden by hand stays hidden; a hidden group is only what the guide does without. */
    suspend fun found(listed: List<ChannelEntity>): List<Extra> {
        val dao = tv.db.channels()
        val parts = kept.now.matches.associate { it.row to it.part }
        suspend fun rows(ids: Collection<String>) = ids.chunked(500).flatMap { dao.byIds(it) }
        // A better copy of the channel may have taken its place since.
        val (own, copies) = rows(parts.keys).partition { it.primaryId == null }
        val now = own.associateTo(HashMap()) { it.id to parts.getValue(it.id) }
        copies.forEach { now.merge(it.primaryId!!, parts.getValue(it.id), ::maxOf) }
        val not = listed.mapTo(HashSet()) { it.id } + dao.allChoices().mapNotNull { c -> c.channelId.takeIf { c.hidden == true } }
        // A provider can have the same channel several times over: once is enough, and not at all if it's in the list.
        val names = listed.mapTo(HashSet()) { Extra(it, Part.CHANNELS).key }
        return (own + rows(copies.map { it.primaryId!! }.distinct())).distinctBy { it.id }.filter { it.id !in not }.map { Extra(it, now.getValue(it.id)) }
            .sortedWith(compareBy({ -it.channel.streamCount }, { it.channel.tvgId.isNullOrEmpty() }, { it.channel.position })).filter { names.add(it.key) }
            .sortedWith(compareBy({ it.part }, { it.name.lowercase() }, { it.channel.position }))
    }

    /** The same, if Silo is to have them. */
    suspend fun extras(listed: List<ChannelEntity>): List<Extra> = if (kept.now.football) found(listed) else emptyList()

    /** The titles of whatever matches are known. */
    suspend fun titles(): Titles = Titles(Competition.enabled(tv.settings.competitions()).flatMap { tv.football.saved(it, Scores.today().minusDays(2), DAYS + 2).orEmpty() })

    /** Puts the teams in a title that leaves them to the description ("Live UEFA Champions League"). Silo searches titles, and its lists have nothing else. */
    class Titles(fixtures: List<Fixture>) {
        private class Match(val f: Fixture) {
            val sides = TeamNames.Sides(TeamNames.aliases(f.home), TeamNames.aliases(f.away))
            val under = f.kickoff + 20 * 60_000L
        }
        private val matches = fixtures.filter { it.state != MatchState.OFF }.map(::Match)

        fun of(p: ProgrammeEntity): String {
            // One match, from about when it starts: an afternoon of scores from every ground names them all.
            val m = matches.filter { it.under >= p.start && it.under < p.stop && it.f.kickoff - p.start <= 90 * 60_000L && p.stop - p.start <= 4 * 3_600_000L && Evidence.listingScore(it.f, p, it.sides, onlyGame = false) == Evidence.BOTH_TEAMS }.singleOrNull() ?: return p.title
            return if (m.sides.named(TeamNames.normalise(p.title)) { true } == TeamNames.Sides.BOTH) p.title else "${p.title.trim()}: ${m.f.title}"
        }
    }

    companion object {
        private const val TAG = "Football"
        /** As far ahead as guides and event channels go. */
        const val DAYS = 7
        private const val DAY = 86_400_000L
        private const val EVERY_MS = 3 * 3_600_000L
        private const val RETRY_MS = 10 * 60_000L
        /** "FR: beIN Sports 1", "UK | TNT Sports 1". */
        private val COUNTRY = Regex("""^\W*([A-Za-z]{2,3})\s*[|:\-]""")

        private val SPACES = Regex("""\s+""")
        private val EVENTS = Regex("event|ppv", RegexOption.IGNORE_CASE)

        /** Beside beIN and the like [SportsGuides] won't say, as their guides aren't by country. The provider's own group does. */
        private fun country(c: ChannelEntity): String? = SportsGuides.country(c.name, c.groupTitle, c.tvgId)
            ?: COUNTRY.find(c.groupTitle.orEmpty())?.groupValues?.get(1)?.uppercase()?.let { SportsGuides.country("", "$it | ", null) }
    }
}
