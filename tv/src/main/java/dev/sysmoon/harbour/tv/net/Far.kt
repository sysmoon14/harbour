package dev.sysmoon.harbour.tv.net

import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Finish
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.MatchState
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.StreamCandidate
import dev.sysmoon.harbour.tv.data.Team
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What Harbour channels, the container in ../channels, and a TV that has its channels from Silo say to each other: everything about them
 * that Silo can't say or do. Both ends are made from this. Whatever is added later needs a default, as they aren't always updated together.
 */
object Far {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /**
     * A channel. [row] is what the container calls it, and [key] what its listings go by. [lines] is how sharp its best stream is, if that's known, and [days] how
     * long there are recordings for. [bbc]: it's from iPlayer, which is best had from there.
     */
    @Serializable
    data class Channel(val row: String, val name: String, val number: Int? = null, val group: String? = null, val key: String, val logo: String? = null,
        val lines: Int? = null, val streams: Int = 1, val days: Int = 0, val bbc: Boolean = false)

    /** What Silo has been told of. [guide] is different whenever there may be other listings. */
    @Serializable
    data class Channels(val guide: Long, val channels: List<Channel>)

    /** What to play. [round]: it's to be gone to by way of the VPN. [straight]: it's never to be, as with iPlayer. Without a [url] every stream the provider allows is in use if it's [full], and the VPN isn't there if it's [shut]. */
    @Serializable
    data class Play(val id: String = "", val url: String? = null, val round: Boolean = false, val full: Boolean = false, val shut: Boolean = false, val straight: Boolean = false)

    @Serializable
    data class Stream(val id: String, val name: String, val quality: String? = null, val best: Boolean = false, val picked: Boolean = false, val archive: Boolean = false) {
        fun feed() = Feed(id, name, quality, best, picked, archive)
        companion object { fun of(f: Feed) = Stream(f.id, f.name, f.quality, f.best, f.picked, f.archive) }
    }
    @Serializable
    data class Streams(val streams: List<Stream>)
    @Serializable
    data class Pick(val id: String, val stream: String? = null)

    @Serializable
    data class Group(val id: String, val name: String, val count: Int)
    @Serializable
    data class Groups(val groups: List<Group>)

    @Serializable
    data class Show(val start: Long, val stop: Long, val title: String, val about: String? = null, val picture: String? = null) {
        fun on(key: String) = ProgrammeEntity(key, start, stop, title, about, sourceId = 0, picture = picture)
        companion object { fun of(p: ProgrammeEntity) = Show(p.start, p.stop, p.title, p.description, p.picture) }
    }
    @Serializable
    data class Wanted(val keys: List<String>, val from: Long, val until: Long)
    @Serializable
    data class Listings(val on: Map<String, List<Show>>)

    // Football.

    @Serializable
    data class Side(val id: String, val name: String, val short: String, val abbr: String) {
        fun team() = Team(id, name, short, abbr, null)
        companion object { fun of(t: Team) = Side(t.id, t.name, t.short, t.abbr) }
    }
    /** A match, as far as finding it goes. [together] is how many of its competition's kick off then. */
    @Serializable
    data class Match(val id: String, val competition: String, val kickoff: Long, val home: Side, val away: Side, val on: List<String> = emptyList(), val together: Int = 1) {
        /** Null for a competition that this end has never heard of. */
        fun fixture(): Fixture? = Competition.entries.firstOrNull { it.name == competition }?.let { Fixture(id, it, kickoff, home.team(), away.team(), MatchState.UPCOMING, "", null, null, on, Finish.FULL_TIME) }
        companion object { fun of(f: Fixture, together: Int) = Match(f.id, f.competition.name, f.kickoff, Side.of(f.home), Side.of(f.away), f.broadcasts, together) }
    }
    /** Somewhere that may have it. */
    @Serializable
    data class Lead(val channel: Channel, val score: Int, val reason: String, val group: String, val name: String, val quality: String? = null, val country: String? = null) {
        fun candidate(as_: (Channel) -> ChannelEntity) = StreamCandidate(as_(channel), score, reason, StreamCandidate.Group.entries.firstOrNull { it.name == group } ?: StreamCandidate.Group.OTHER, name, quality, country)
    }
    @Serializable
    data class Leads(val leads: List<Lead>)
    /** Somebody has watched [competition] on these for long enough to say that they show it. */
    @Serializable
    data class Showed(val competition: String, val rows: List<String>)
}
