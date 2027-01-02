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

/**
 * Fixtures and clubs from ESPN's public site API (free, no key, unofficial). Cached on disk so the
 * screen opens instantly and works through brief outages.
 */
class FootballData(http: OkHttpClient, private val cacheDir: File, private val clock: () -> Long = System::currentTimeMillis) : Scores {
    /** Someone's waiting at the TV: a slow answer is no better than none, and the saved one is there. */
    private val http = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    /** Days already read from their file, so a refresh every minute only reads what changed. */
    private class Day(val savedAt: Long, val fixtures: List<Fixture>)
    private val read = ConcurrentHashMap<String, Day>()

    /** Two weeks of a dozen competitions is a lot of small requests: a few at a time. */
    private val slots = Semaphore(16)
    @Volatile private var answeredAt = 0L
    @Volatile private var failedAt = 0L

    /** The matches from last time, straight from disk however old. Null when there are none saved. */
    override suspend fun saved(c: Competition, from: LocalDate, days: Int): List<Fixture>? = withContext(Dispatchers.IO) {
        ((if (c.sport == Sport.FOOTBALL) 0 else -1)..days).mapNotNull { readDay(c, from.plusDays(it.toLong())) }.takeIf { it.isNotEmpty() }?.flatMap { it.fixtures }?.let { within(c, it, from, days) }
    }

    private fun parse(body: String, c: Competition, date: LocalDate) = if (c.sport == Sport.FOOTBALL) parseScoreboard(body, c) else OtherSports.parse(body, c, date)
    private fun within(c: Competition, all: List<Fixture>, from: LocalDate, days: Int) = all.distinctBy { it.id }.let { l ->
        if (c.sport == Sport.FOOTBALL) l else l.filter { f -> Instant.ofEpochMilli(f.kickoff).atZone(LONDON).toLocalDate() in from..from.plusDays(days.toLong()) }.sortedBy { it.kickoff }
    }

    /**
     * The matches, asking for whatever is out of date. Today's scores change minute to minute
     * ([scoresMaxAge]); other days rarely. ESPN only accepts single dates (ranges get HTTP 400),
     * so days are fetched in parallel.
     */
    override suspend fun refresh(c: Competition, from: LocalDate, days: Int, scoresMaxAge: Long): Scores.Answer = coroutineScope {
        val today = Scores.today()
        // ESPN's day is New York's, and what starts late over there is after midnight here. Each match goes on the day it's on here.
        val results = ((if (c.sport == Sport.FOOTBALL) 0 else -1)..days).map { i ->
            val date = from.plusDays(i.toLong())
            async(Dispatchers.IO) {
                val maxAge = if (!date.isBefore(today.minusDays(1)) && !date.isAfter(today)) scoresMaxAge else 3 * 3_600_000L
                val saved = readDay(c, date)
                if (saved != null && System.currentTimeMillis() - saved.savedAt in 0 until maxAge) return@async saved to null
                try {
                    val body = fetch(if (c.sport == Sport.FOOTBALL) "$api/${c.espn}/scoreboard?dates=${date.format(DateTimeFormatter.BASIC_ISO_DATE)}" else OtherSports.address(api.removeSuffix("/soccer"), c, date))
                    // Read before it's kept: a hotel's sign-in page isn't a scoreboard.
                    val list = parse(body, c, date)
                    val day = Day(keep(dayFile(c, date), body), list)
                    read[dayFile(c, date)] = day
                    day to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    saved to e
                }
            }
        }.awaitAll()
        Scores.Answer(
            within(c, results.flatMap { it.first?.fixtures.orEmpty() }, from, days),
            results.firstNotNullOfOrNull { it.second },
            known = results.any { it.first != null },
        )
    }

    override suspend fun teams(c: Competition): List<Team> = withContext(Dispatchers.IO) {
        // Nobody follows the one side of a race. For the rest there's no list, but for whoever is about to play.
        if (c.sport != Sport.FOOTBALL && c.sport !in setOf(Sport.RUGBY, Sport.NFL, Sport.NBA)) return@withContext saved(c, Scores.today().minusDays(1), Scores.DAYS_AHEAD).orEmpty().filter { it.versus && c.sport != Sport.DARTS }.flatMap { listOf(it.home, it.away) }.filter { it.name !in setOf("TBA", "TBC") }.distinctBy { it.id }.sortedBy { it.name }
        fun parseTeams(body: String) = Companion.parseTeams(body).let { all -> if (c.sport == Sport.FOOTBALL) all else all.map { OtherSports.of(c, it) } }
        val name = "football_${c.espn}_teams.json"
        val file = File(cacheDir, name)
        if (file.exists() && System.currentTimeMillis() - file.lastModified() in 0 until 3 * 86_400_000L) {
            runCatching { parseTeams(file.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        }
        try {
            val body = fetch((if (c.sport == Sport.FOOTBALL) api else api.removeSuffix("/soccer") + "/" + c.sport.espn) + "/${c.espn}/teams")
            parseTeams(body).also { if (it.isNotEmpty()) keep(name, body) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (file.exists()) parseTeams(file.readText()) else throw e
        }
    }

    private fun dayFile(c: Competition, date: LocalDate) = "football_${c.espn}_${date.format(DateTimeFormatter.BASIC_ISO_DATE)}.json"

    private fun readDay(c: Competition, date: LocalDate): Day? {
        val name = dayFile(c, date)
        val file = File(cacheDir, name)
        val savedAt = file.lastModified()
        if (savedAt == 0L) { read.remove(name); return null }
        read[name]?.takeIf { it.savedAt == savedAt }?.let { return it }
        return runCatching { Day(savedAt, parse(file.readText(), c, date)) }.getOrNull()?.also { read[name] = it }
    }

    private suspend fun fetch(url: String): String {
        val asked = System.nanoTime()
        return slots.withPermit {
            // While this one queued, others failed and none got through: the service is out of reach,
            // so don't wait a turn at a time to find that out again.
            if (failedAt > asked && answeredAt < asked) throw IOException("the scores service isn't answering")
            try {
                http.newCall(Request.Builder().url(url).header("User-Agent", Rows.USER_AGENT).build()).execute().use { r ->
                    answeredAt = System.nanoTime()
                    check(r.isSuccessful) { "HTTP ${r.code}" }
                    r.body!!.string()
                }
            } catch (e: IOException) {
                failedAt = System.nanoTime()
                throw e
            }
        }
    }

    /** Saves [text] in one go, so a power cut can't leave half a file. Returns when it was saved. */
    private fun keep(name: String, text: String): Long {
        val file = File(cacheDir, name)
        val part = File(cacheDir, "$name.${System.nanoTime()}.tmp")
        runCatching { part.writeText(text); if (!part.renameTo(file)) part.delete() }.onFailure { part.delete() }
        tidy()
        return file.lastModified()
    }

    @Volatile private var tidied = 0L
    /** Last month's scores are never asked for again: cleared once a day, as the container can be left on for months. */
    private fun tidy() {
        val now = clock()
        if (now - tidied in 0 until 86_400_000L) return
        tidied = now
        val old = now - 14 * 86_400_000L
        cacheDir.listFiles { f -> f.name.startsWith("football_") && f.lastModified() < old }?.forEach { it.delete(); read -= it.name }
    }

    companion object {
        private val LONDON: ZoneId = ZoneId.of("Europe/London")
        /** Where the scores come from. Only tests change it. */
        @Volatile var api = "https://site.api.espn.com/apis/site/v2/sports/soccer"
        /** ESPN's scoreboard abbreviations → the channel names playlists use. */
        private val BROADCAST_NAMES = mapOf(
            "Tele" to "Telemundo", "NBCSN" to "NBC Sports", "USA Net" to "USA Network", "CBSSN" to "CBS Sports Network",
            "Para+" to "Paramount+", "ESPN+" to "ESPN Plus", "UNIMAS" to "UniMas", "TUDN" to "TUDN",
        )
        private val json = Json { ignoreUnknownKeys = true }

        private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
        private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun team(o: JsonObject?): Team? {
            o ?: return null
            val id = o.str("id") ?: return null
            val name = o.str("displayName") ?: o.str("name") ?: return null
            val logo = o.str("logo") ?: o["logos"].arr()?.firstOrNull().obj()?.str("href")
            return Team(id, name, o.str("shortDisplayName") ?: name, o.str("abbreviation") ?: "", logo)
        }

        fun parseScoreboard(body: String, c: Competition): List<Fixture> {
            val root = json.parseToJsonElement(body).jsonObject
            return root["events"].arr().orEmpty().mapNotNull { e ->
                val ev = e.obj() ?: return@mapNotNull null
                val comp = ev["competitions"].arr()?.firstOrNull().obj() ?: return@mapNotNull null
                val sides = comp["competitors"].arr().orEmpty().mapNotNull { it.obj() }
                val home = sides.firstOrNull { it.str("homeAway") == "home" } ?: sides.getOrNull(0) ?: return@mapNotNull null
                val away = sides.firstOrNull { it.str("homeAway") == "away" } ?: sides.getOrNull(1) ?: return@mapNotNull null
                val status = (ev["status"].obj() ?: comp["status"].obj())
                val type = status?.get("type").obj()
                val off = whyOff(type)
                val state = when {
                    off != null -> MatchState.OFF
                    type?.str("state") == "in" -> MatchState.LIVE
                    type?.str("state") == "post" -> MatchState.FINISHED
                    else -> MatchState.UPCOMING
                }
                val homePens = home.str("shootoutScore")
                val awayPens = away.str("shootoutScore")
                val finish = if (state != MatchState.FINISHED) Finish.FULL_TIME
                    // A shoot-out can't end level, so "0" each is only a blank.
                    else finish(type, shootout = homePens != null && awayPens != null && homePens != awayPens)
                val kickoff = runCatching { Instant.parse(normaliseIso(ev.str("date") ?: comp.str("date")!!)).toEpochMilli() }
                    .getOrNull() ?: return@mapNotNull null
                val broadcasts = buildList {
                    comp["broadcasts"].arr().orEmpty().forEach { b ->
                        b.obj()?.get("names").arr()?.forEach { n -> (n as? JsonPrimitive)?.contentOrNull?.let(::add) }
                    }
                    comp["geoBroadcasts"].arr().orEmpty().forEach { b ->
                        b.obj()?.get("media").obj()?.let { m -> m.str("shortName")?.let(::add); m.str("name")?.let(::add) }
                    }
                }.flatMap { listOfNotNull(it, BROADCAST_NAMES[it]) }.distinct()
                Fixture(
                    id = ev.str("id") ?: return@mapNotNull null,
                    competition = c,
                    kickoff = kickoff,
                    home = team(home["team"].obj()) ?: return@mapNotNull null,
                    away = team(away["team"].obj()) ?: return@mapNotNull null,
                    state = state,
                    detail = off ?: type?.str("shortDetail") ?: type?.str("detail") ?: "",
                    // A postponed match comes with a "0" each, which isn't a score.
                    homeScore = home.str("score").takeIf { state == MatchState.LIVE || state == MatchState.FINISHED },
                    awayScore = away.str("score").takeIf { state == MatchState.LIVE || state == MatchState.FINISHED },
                    broadcasts = broadcasts,
                    finish = finish,
                    homePens = homePens.takeIf { finish == Finish.PENALTIES && homePens != awayPens },
                    awayPens = awayPens.takeIf { finish == Finish.PENALTIES && homePens != awayPens },
                    goals = comp["details"].arr().orEmpty().mapNotNull { d -> scored(d.obj()) },
                )
            }
        }

        private fun scored(o: JsonObject?): Scored? {
            fun says(key: String) = o?.str(key) == "true"
            if (!says("scoringPlay") || says("shootout")) return null
            val by = o?.get("athletesInvolved").arr()?.firstOrNull().obj()
            return Scored(
                o?.get("team").obj()?.str("id") ?: return null,
                by?.str("shortName") ?: by?.str("displayName") ?: return null,
                o?.get("clock").obj()?.str("displayValue"), says("ownGoal"), says("penaltyKick"),
            )
        }

        private val OFF_WORDS = listOf("postpone" to "Postponed", "abandon" to "Abandoned", "cancel" to "Cancelled", "suspend" to "Suspended")

        /** Why a match isn't being played, or null when it is (or was). ESPN files these under finished, but not completed. */
        private fun whyOff(type: JsonObject?): String? {
            type ?: return null
            val words = "${type.str("name")} ${type.str("description")} ${type.str("detail")} ${type.str("shortDetail")}".lowercase()
            return OFF_WORDS.firstOrNull { words.contains(it.first) }?.second
                ?: "Called off".takeIf { type.str("state") == "post" && type.str("completed") == "false" }
        }

        /** "STATUS_FINAL_AET" / "AET", "STATUS_FINAL_PEN" / "FT-Pens". */
        private fun finish(type: JsonObject?, shootout: Boolean): Finish {
            val name = type?.str("name").orEmpty().uppercase()
            val words = "${type?.str("detail")} ${type?.str("shortDetail")}".uppercase()
            return when {
                shootout || name.endsWith("_PEN") || words.contains("PEN") -> Finish.PENALTIES
                name.endsWith("_AET") || words.contains("AET") || words.contains("EXTRA TIME") -> Finish.EXTRA_TIME
                else -> Finish.FULL_TIME
            }
        }

        fun parseTeams(body: String): List<Team> {
            val root = json.parseToJsonElement(body).jsonObject
            val leagues = root["sports"].arr()?.firstOrNull().obj()?.get("leagues").arr()?.firstOrNull().obj()
            return leagues?.get("teams").arr().orEmpty().mapNotNull { team(it.obj()?.get("team").obj()) }
        }

        /** ESPN dates look like "2026-10-31T15:00Z" (no seconds), which Instant.parse rejects. */
        fun normaliseIso(s: String): String = s.replace(NO_SECONDS, "$1:00Z")
        private val NO_SECONDS = Regex("""(T\d{2}:\d{2})Z$""")
    }
}
