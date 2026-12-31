package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Evidence
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.MatchState
import dev.sysmoon.harbour.tv.data.PopularNow
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import dev.sysmoon.harbour.tv.data.Scores
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.football
import dev.sysmoon.harbour.tv.matches
import dev.sysmoon.harbour.tv.net.Far
import dev.sysmoon.harbour.tv.streams
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** The scores, asked for once however many TVs there are, and what a TV can't know by itself of what to suggest. */
class Hints(private val tv: Tv, private val silo: Silo, private val viewing: Viewing) {
    private val asking = ConcurrentHashMap<Competition, Mutex>()

    suspend fun games(c: Competition, from: java.time.LocalDate, days: Int, age: Long): Far.Games = asking.getOrPut(c, ::Mutex).withLock { tv.football.refresh(c, from, days, age) }
        .let { a -> Far.Games(a.fixtures.map(Far.Game::of), a.error?.let { "The scores couldn\u2019t be updated" }, a.known) }

    suspend fun ideas(asked: Far.Asked): Far.Ideas = coroutineScope {
        val rows = try { silo.channels().map { it.channel } } catch (e: NotReady) { emptyList() }
        val now = System.currentTimeMillis()
        val sport = async { withTimeoutOrNull(PATIENCE_MS) { sport(rows, asked, now) }.orEmpty() }
        val (usual, titles) = Viewing.habits(viewing.recent(), asked.who, ZonedDateTime.now(Viewing.LONDON))
        Far.Ideas(sport.await(), usual, titles, PopularNow.channels(rows).map { it.id }, failing(rows, now))
    }

    /** What's followed that's being played, or is about to be: my teams first. */
    private suspend fun sport(rows: List<ChannelEntity>, asked: Far.Asked, now: Long): List<Far.Playing> = coroutineScope {
        val follow = Competition.entries.filter { it.name in asked.follow }
        val today = Scores.today()
        val live = follow.map { c -> async { games(c, today.minusDays(1), 1, SCORES_MS).games.map { it.fixture(c) } } }.awaitAll().flatten()
            .filter { it.state == MatchState.LIVE || it.state == MatchState.UPCOMING && it.timed && it.kickoff - now in -LATE_MS..SOON_MS }
        val mine = asked.teams.toHashSet()
        val best = live.sortedWith(compareBy({ it.home.key !in mine && it.away.key !in mine }, { it.competition.ordinal }, { it.kickoff })).take(MOST)
        if (best.isEmpty()) return@coroutineScope emptyList()
        val on = rows.map { it.epgKey }.distinct().chunked(500).flatMap { tv.db.programmes().window(it, now, now + 1) }.associateBy { it.channelKey }
        val out = ArrayList<Far.Playing>()
        for (f in best) (listed(f, rows, on)?.let { it to true } ?: likely(f, rows, live, now)?.let { it to false })?.let { (c, sure) -> out += Far.Playing(c.id, f.note?.takeIf { !f.versus }?.let { "${f.title}: $it" } ?: f.title, f.competition.label, sure) }
        out
    }

    /** The channel whose own listing for right now is [f]. */
    private fun listed(f: Fixture, rows: List<ChannelEntity>, on: Map<String, ProgrammeEntity>): ChannelEntity? {
        val got = PopularNow.matches(rows, rows.mapNotNull { c -> on[c.epgKey]?.let { c.id to it } }.toMap(), listOf(f))
        return got.firstOrNull()?.channel
    }

    private class Guess(val at: Long, val row: String?)
    private val guesses = ConcurrentHashMap<String, Guess>()
    /** Where [f] most likely is, going by everything the finder does. That's a lot of looking, and the answer is as good a while later. */
    private suspend fun likely(f: Fixture, rows: List<ChannelEntity>, live: List<Fixture>, now: Long): ChannelEntity? {
        val here = rows.associateBy { it.id }
        guesses[f.id]?.takeIf { now - it.at in 0 until GUESS_MS }?.let { return here[it.row] }
        val together = live.count { it.competition == f.competition && abs(it.kickoff - f.kickoff) <= 30 * 60_000L }
        val found = tv.matches.find(f, together, askSky = false).last().filter { it.score >= Evidence.ONE_TEAM }.firstNotNullOfOrNull { here[it.channel.primaryId ?: it.channel.id] }
        if (guesses.size > 200) guesses.clear()
        guesses[f.id] = Guess(now, found?.id)
        return found
    }

    /** Channels that have let people down more than once today, with nothing else to fall back on. */
    private suspend fun failing(rows: List<ChannelEntity>, now: Long): List<String> {
        val bad = tv.settings.streamFailures().filterValues { all -> all.count { now - it < DAY } >= 2 }.keys
        if (bad.isEmpty()) return emptyList()
        return bad.mapNotNull { tv.channel(it) }.map { it.primaryId ?: it.id }.distinct().mapNotNull { id -> rows.firstOrNull { it.id == id } }.filter { c -> tv.streams(c).all { it.id in bad } }.map { it.id }
    }

    private companion object {
        const val PATIENCE_MS = 9_000L
        const val SCORES_MS = 60_000L
        const val SOON_MS = 10 * 60_000L
        /** It should have started, and the scores haven't caught up. */
        const val LATE_MS = 15 * 60_000L
        const val GUESS_MS = 15 * 60_000L
        const val DAY = 86_400_000L
        const val MOST = 6
    }
}
