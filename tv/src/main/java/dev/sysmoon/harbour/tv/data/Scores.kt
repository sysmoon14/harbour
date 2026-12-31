package dev.sysmoon.harbour.tv.data

import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/** What's being played, when, and how it stands. Harbour channels asks the scores services, once for everybody, and the TVs ask it. */
interface Scores {
    /**
     * What is known about a competition's matches. [error] is set when some of it couldn't be
     * updated, and what's shown for that is from last time. [known] is false when there was nothing
     * saved either.
     */
    class Answer(val fixtures: List<Fixture>, val error: Throwable?, val known: Boolean)

    /** The matches from last time, straight from disk however old. Null when there are none saved. */
    suspend fun saved(c: Competition, from: LocalDate, days: Int): List<Fixture>?

    /** The matches, asking for whatever is out of date. Today's are when they're older than [scoresMaxAge]. */
    suspend fun refresh(c: Competition, from: LocalDate, days: Int, scoresMaxAge: Long = 2 * 60_000L): Answer

    suspend fun teams(c: Competition): List<Team>

    /** [refresh], for callers that don't mind old scores but need to know when there's nothing at all. */
    suspend fun fixtures(c: Competition, from: LocalDate, days: Int): List<Fixture> =
        refresh(c, from, days).also { if (!it.known) throw it.error ?: IOException("No fixtures") }.fixtures

    companion object {
        fun today(): LocalDate = LocalDate.now(ZoneId.systemDefault())

        /** How far ahead matches are listed, and so reminded about. */
        const val DAYS_AHEAD = 13
    }
}
