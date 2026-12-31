package dev.sysmoon.harbour.tv

import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.Marked
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.Scores
import dev.sysmoon.harbour.tv.data.StreamCandidate
import kotlinx.coroutines.flow.Flow

/**
 * Where the channels come from, and all that's different because of it. On a TV they're Silo's: see [FromSilo]. Harbour channels has them from
 * the providers' playlists, and does what's hard work once for every TV.
 */
interface Supply {
    val scores: Scores

    /** Before anything else is asked of it. */
    suspend fun begin() {}
    /** Brings the channels and the guide up to date. */
    suspend fun work(jobs: GuideJobs)
    /** Somebody else is using the TV. */
    fun turned() {}

    // What there is.

    /** A channel or a stream that isn't one of those kept here. [id] may have [Tv.EXACTLY] before it. */
    suspend fun channel(id: String): ChannelEntity? = null
    /** Whether the guide here has what's on [c]. */
    fun lists(c: ChannelEntity): Boolean = true
    /** What's on channels that aren't kept here. */
    suspend fun listings(keys: List<String>, from: Long, until: Long): Map<String, List<ProgrammeEntity>> = emptyMap()
    /** What's said about whatever [c] has on that starts at [start], when it isn't in the guide here. */
    suspend fun about(c: ChannelEntity, start: Long): String? = null
    /** Every category just as it's sent, with everything in it, and any stream at all. */
    suspend fun categories(): List<Listed>
    suspend fun inCategory(id: String): List<ChannelEntity>
    suspend fun everyStream(q: String, limit: Int): List<ChannelEntity>
    /** What to suggest just now. */
    suspend fun popular(): List<Popular>

    // Whose they are.

    /** Channels that [child] can't have, whatever is said here. */
    suspend fun barred(child: String): List<ChannelEntity> = emptyList()
    /** How what a child has is known from now on, having been known by [was]. */
    fun marked(was: Marked, new: Marked): Marked = new
    /** [c] is one of the favourites, or no longer. False if it can't be. */
    suspend fun star(c: ChannelEntity, on: Boolean): Boolean = true

    // Watching one.

    suspend fun choose(id: String, tried: Set<String>, max: Int?, polite: Boolean): Tv.Choice
    suspend fun replay(id: String, start: Long, stop: Long, at: Long): Tv.Playable?
    suspend fun failed(id: String, stream: String)
    suspend fun feeds(id: String): List<Feed>
    suspend fun pick(c: ChannelEntity, stream: String?)
    /** How many streams [c] has. */
    suspend fun streams(c: ChannelEntity): Int

    // Matches.

    /** Channels that may have [f], best first, a little more of the list each time. [together] is how many of its competition's kick off then. */
    fun mayHave(f: Fixture, together: Int): Flow<List<StreamCandidate>>
    /** Somebody is about to look for a match, or has finished. */
    suspend fun looking(on: Boolean) {}
    /** [c] was watched on these for long enough to say that they show it. */
    suspend fun showed(c: Competition, on: List<ChannelEntity>) {}
}
