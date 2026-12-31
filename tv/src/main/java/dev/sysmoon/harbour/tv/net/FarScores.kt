package dev.sysmoon.harbour.tv.net

import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.Scores
import dev.sysmoon.harbour.tv.data.Team
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** The scores as Harbour channels has them. What it last said is kept in [dir], so that a list opens at once and there's one while it's away. */
class FarScores(private val far: FarTv, private val dir: File) : Scores {
    private val kept = ConcurrentHashMap<Competition, List<Far.Game>>()
    private val lock = Mutex()
    private fun file(c: Competition) = File(dir, "scores_${c.name}.json")

    private fun read(c: Competition): List<Far.Game>? = kept[c] ?: runCatching { Far.json.decodeFromString(Far.Games.serializer(), file(c).readText()).games }.getOrNull()?.also { kept[c] = it }

    private fun List<Far.Game>.within(c: Competition, from: LocalDate, days: Int): List<Fixture> = filter { it.kickoff in start(from) until start(from.plusDays(days + 1L)) }.map { it.fixture(c) }
    private fun start(day: LocalDate) = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    override suspend fun saved(c: Competition, from: LocalDate, days: Int): List<Fixture>? = withContext(Dispatchers.IO) { read(c)?.within(c, from, days) }

    override suspend fun refresh(c: Competition, from: LocalDate, days: Int, scoresMaxAge: Long): Scores.Answer {
        val said = try { far.games(c.name, from.toEpochDay(), days, scoresMaxAge) } catch (e: FarTv.Away) {
            val old = saved(c, from, days)
            return Scores.Answer(old.orEmpty(), e, known = old != null)
        }
        if (said.known) keep(c, said.games, start(from), start(from.plusDays(days + 1L)))
        return Scores.Answer(said.games.map { it.fixture(c) }, said.error?.let(::IOException), said.known)
    }

    /** [new] in place of whatever there was from the same days. Last week's are never asked for again. */
    private suspend fun keep(c: Competition, new: List<Far.Game>, from: Long, until: Long) = lock.withLock {
        withContext(Dispatchers.IO) {
            val ids = new.mapTo(HashSet()) { it.id }
            val all = (read(c).orEmpty().filter { it.id !in ids && it.kickoff !in from until until && it.kickoff > from - 3 * 86_400_000L } + new).sortedBy { it.kickoff }
            if (all == read(c) && file(c).exists()) return@withContext
            kept[c] = all
            val part = File(dir, file(c).name + ".tmp")
            runCatching { part.writeText(Far.json.encodeToString(Far.Games.serializer(), Far.Games(all))); check(part.renameTo(file(c))) }.onFailure { part.delete() }
        }
    }

    private val clubs = ConcurrentHashMap<Competition, List<Team>>()
    override suspend fun teams(c: Competition): List<Team> = try { far.teams(c.name).map { it.team() }.also { clubs[c] = it } } catch (e: CancellationException) { throw e } catch (e: FarTv.Away) { clubs[c] ?: throw e }
}
