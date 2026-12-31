package dev.sysmoon.harbour.tv.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What's on in the sports that ESPN tells of in ways of their own, and in darts and Super League, which it doesn't have and BBC Sport does. The shapes of these
 * answers, and what to make of them, are from Tellie (https://github.com/BluneDev/Tellie, GPL-3.0). None of it is documented, so anything that can't be read is
 * left out and the rest still counts.
 */
internal object OtherSports {
    /** Where BBC Sport's scores come from. Only tests change it. */
    @Volatile var bbc = "https://web-cdn.api.bbci.co.uk/wc-poll-data/container/sport-data-scores-fixtures"
    private val LONDON: ZoneId = ZoneId.of("Europe/London")
    private val json = Json { ignoreUnknownKeys = true }

    /** Where to ask for [day] of [c]. [espn] is ESPN's address for sports. */
    fun address(espn: String, c: Competition, day: LocalDate): String = when (c.sport) {
        Sport.DARTS, Sport.RUGBY_LEAGUE -> "$bbc?selectedStartDate=$day&selectedEndDate=$day&todayDate=${Scores.today()}&urn=urn%3Abbc%3Asportsdata%3A${c.sport.espn}&useSdApi=false"
        Sport.CRICKET -> "$espn/cricket/scorepanel?dates=${day.format(DateTimeFormatter.BASIC_ISO_DATE)}"
        else -> "$espn/${c.sport.espn}/${c.espn}/scoreboard?dates=${day.format(DateTimeFormatter.BASIC_ISO_DATE)}"
    }

    /** What [body] says is on that [day]. Throws when it isn't an answer at all. */
    fun parse(body: String, c: Competition, day: LocalDate): List<Fixture> {
        val root = json.parseToJsonElement(body) as? JsonObject ?: throw IllegalArgumentException("That isn't a scoreboard")
        return when (c.sport) {
            Sport.RACING -> racing(root, c)
            Sport.GOLF -> golf(root, c, day)
            Sport.TENNIS -> tennis(root, c, day)
            Sport.FIGHTS -> fights(root, c)
            Sport.CRICKET -> cricket(root, c, day)
            Sport.DARTS, Sport.RUGBY_LEAGUE -> bbc(root, c)
            // Teams against each other, just as football has them. Its numbers for them start again with each sport.
            else -> FootballData.parseScoreboard(body, c).map { f -> f.copy(id = "${c.sport.espn}:${f.id}", home = of(c, f.home), away = of(c, f.away)) }
        }
    }
    fun of(c: Competition, t: Team) = t.copy(id = "${c.sport.espn}:${t.id}")

    private fun JsonElement?.o(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
    private fun JsonElement?.a(key: String): JsonArray = (this as? JsonObject)?.get(key) as? JsonArray ?: JsonArray(emptyList())
    private fun JsonElement?.s(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull
    private fun time(s: String?): Long? = s?.let { runCatching { Instant.parse(FootballData.normaliseIso(it)).toEpochMilli() }.getOrNull() }
    private fun day(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(LONDON).toLocalDate()
    private fun midday(day: LocalDate) = day.atTime(LocalTime.NOON).atZone(LONDON).toInstant().toEpochMilli()

    private fun state(o: JsonObject?): MatchState {
        val type = o.o("type")
        val words = "${type.s("name")} ${type.s("description")}".lowercase()
        return when {
            "postpone" in words || "cancel" in words || "abandon" in words -> MatchState.OFF
            type.s("state") == "in" -> MatchState.LIVE
            type.s("state") == "post" -> MatchState.FINISHED
            else -> MatchState.UPCOMING
        }
    }
    private val NOBODY = Team("", "", "", "", null)
    /** Something with a name and no sides. */
    private fun event(c: Competition, id: String, name: String, at: Long, state: MatchState, detail: String, note: String? = null, places: List<String> = emptyList(), timed: Boolean = true, on: List<String> = emptyList()) =
        Fixture("${c.espn}:$id", c, at, Team("${c.espn}:$id", name, name, places.joinToString("|"), null), NOBODY, state, detail, null, null, on, note = note, timed = timed)
    private fun <T, R> Iterable<T>.each(what: (T) -> R?): List<R> = mapNotNull { runCatching { what(it) }.getOrNull() }

    // ---- Races, and rounds of golf

    private val SESSIONS = mapOf("FP1" to "Practice 1", "FP2" to "Practice 2", "FP3" to "Practice 3", "Qual" to "Qualifying", "SS" to "Sprint qualifying", "SQ" to "Sprint qualifying", "SR" to "Sprint", "Sprint" to "Sprint", "Race" to "Race")
    /** A weekend comes all in one, and each part of it is on at a time of its own. */
    private fun racing(root: JsonObject, c: Competition): List<Fixture> = root.a("events").flatMap { e ->
        val name = e.s("name") ?: return@flatMap emptyList()
        val where = e.o("circuit")
        val places = listOfNotNull(where.o("address").s("city"), where.o("address").s("country"), where.s("fullName"))
        e.a("competitions").each { s ->
            val part = SESSIONS[s.o("type").s("abbreviation")] ?: return@each null
            event(c, "${e.s("id")}:$part", name, time(s.s("date")) ?: return@each null, state(s.o("status")), "", part, places, timed = s.s("timeValid") != "false")
        }
    }

    /** A tournament is one thing for four days, with no word of when each of them starts. */
    private fun golf(root: JsonObject, c: Competition, day: LocalDate): List<Fixture> = root.a("events").each { e ->
        val first = day(time(e.s("date")) ?: return@each null)
        val last = time(e.s("endDate"))?.let(::day) ?: first
        if (day < first || day > last) return@each null
        val status = e.o("status")
        val state = when { state(status) == MatchState.OFF -> MatchState.OFF; state(status) == MatchState.FINISHED || day < Scores.today() -> MatchState.FINISHED; day == Scores.today() && state(status) == MatchState.LIVE -> MatchState.LIVE; else -> MatchState.UPCOMING }
        event(c, "${e.s("id")}:$day", e.s("name") ?: return@each null, midday(day), state, "", if (first == last) null else "Day ${day.toEpochDay() - first.toEpochDay() + 1}", timed = false)
    }

    // ---- Tennis: a tournament's day is one thing too, or there would be fifty of them

    private fun tennis(root: JsonObject, c: Competition, day: LocalDate): List<Fixture> = root.a("events").each { e ->
        val ours = if (c.women) "womens-singles" else "mens-singles"
        val today = e.a("groupings").filter { it.o("grouping").s("slug") == ours }.flatMap { it.a("competitions") }
            .mapNotNull { m -> time(m.s("date"))?.takeIf { day(it) == day }?.let { m to it } }.filter { (m, _) -> "ualifying" !in m.o("round").s("displayName").orEmpty() }
        if (today.isEmpty()) return@each null
        // One nobody has a time for yet is down for the small hours.
        val known = today.filter { it.first.s("timeValid") != "false" }.minOfOrNull { it.second }
        val states = today.map { state(it.first.o("status")) }
        val state = when { MatchState.LIVE in states || (MatchState.FINISHED in states && MatchState.UPCOMING in states && day == Scores.today()) -> MatchState.LIVE; states.all { it == MatchState.FINISHED } -> MatchState.FINISHED; states.all { it == MatchState.OFF } -> MatchState.OFF; else -> MatchState.UPCOMING }
        event(c, "${e.s("id")}:$day", e.s("name") ?: return@each null, known ?: midday(day), state, "", today.mapNotNull { it.first.o("round").s("displayName") }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key, timed = known != null)
    }

    /** A night of fights goes by the one at the top. */
    private fun fights(root: JsonObject, c: Competition): List<Fixture> = root.a("events").each { e ->
        val starts = e.a("competitions").mapNotNull { time(it.s("date")) }
        val states = e.a("competitions").map { state(it.o("status")) }
        val state = when { state(e.o("status")) == MatchState.OFF -> MatchState.OFF; states.isNotEmpty() && states.all { it == MatchState.FINISHED } -> MatchState.FINISHED; states.any { it == MatchState.LIVE || it == MatchState.FINISHED } -> MatchState.LIVE; else -> state(e.o("status")) }
        val main = starts.maxOrNull()?.takeIf { it != starts.min() }?.let { "Main card " + Instant.ofEpochMilli(it).atZone(LONDON).format(DateTimeFormatter.ofPattern("HH:mm")) }
        event(c, e.s("id") ?: return@each null, e.s("name") ?: return@each null, starts.minOrNull() ?: time(e.s("date")) ?: return@each null, state, "", main)
    }

    // ---- Cricket: every match in the world is in the one answer

    private val NATIONS = setOf("england", "australia", "india", "south africa", "new zealand", "pakistan", "west indies", "sri lanka", "bangladesh", "afghanistan", "ireland", "zimbabwe", "scotland")
    private val LEAGUES = Regex("""(?i)\b(the hundred|indian premier league|big bash|t20 blast|vitality blast|sa20|pakistan super league|caribbean premier league|international league t20|county championship|one-day cup)\b""")
    private fun nation(name: String) = name.lowercase(Locale.ROOT).removeSuffix(" women") in NATIONS

    private fun cricket(root: JsonObject, c: Competition, day: LocalDate): List<Fixture> = root.a("scores").flatMap { series ->
        val league = series.a("leagues").firstOrNull().s("name").orEmpty()
        series.a("events").each { e ->
            val m = e.a("competitions").firstOrNull() ?: return@each null
            val between = m.o("class").s("internationalClassId").orEmpty() !in setOf("", "0")
            val sides = m.a("competitors").mapNotNull { it as? JsonObject }
            val home = sides.firstOrNull { it.s("homeAway") == "home" } ?: return@each null
            val away = sides.firstOrNull { it.s("homeAway") == "away" } ?: return@each null
            fun team(o: JsonObject) = o.o("team").let { t -> val name = t.s("displayName") ?: "TBA"; Team("cricket:${t.s("id")}", name, name, t.s("abbreviation").orEmpty(), t.s("logo") ?: t.a("logos").firstOrNull().s("href")) }
            val ours = if (c == Competition.CRICKET_INTERNATIONALS) between && nation(team(home).name) && nation(team(away).name) else LEAGUES.containsMatchIn(league)
            if (!ours) return@each null
            val status = e.o("status") ?: m.o("status")
            val state = state(status)
            val start = time(e.s("date")) ?: return@each null
            // A Test is on for five days, from about the same time on each.
            val long = m.o("class").s("eventType") == "Test"
            val nth = if (long) day.toEpochDay() - day(start).toEpochDay() else 0
            if (nth !in 0..4 || state == MatchState.FINISHED && nth > 0 && day >= Scores.today()) return@each null
            val now = when { state == MatchState.OFF -> state; !long -> state; day < Scores.today() -> MatchState.FINISHED; day > Scores.today() -> MatchState.UPCOMING; else -> state }
            fun score(o: JsonObject) = o.s("score")?.substringBefore(" (")?.takeIf { it.isNotBlank() && (now == MatchState.LIVE || now == MatchState.FINISHED) }
            Fixture("cricket:${e.s("id")}" + if (long) ":$nth" else "", c, start + nth * 86_400_000L, team(home), team(away), now, status.s("summary").orEmpty().ifEmpty { status.o("type").s("shortDetail").orEmpty() },
                score(home), score(away), emptyList(), note = if (long) "Day ${nth + 1}" else null)
        }
    }

    // ---- BBC Sport's

    private fun bbc(root: JsonObject, c: Competition): List<Fixture> = root.a("eventGroups").flatMap { it.a("secondaryGroups") }.flatMap { it.a("events") }
        .filter { e -> c.sport != Sport.RUGBY_LEAGUE || e.o("tournament").s("urn")?.endsWith(":" + c.espn) == true }.each { e ->
            val at = OffsetDateTime.parse(e.s("startDateTime") ?: return@each null).toInstant().toEpochMilli()
            val state = when (e.s("status")) { "PostEvent" -> MatchState.FINISHED; "MidEvent" -> MatchState.LIVE; "Postponed", "Cancelled", "Abandoned" -> MatchState.OFF; else -> MatchState.UPCOMING }
            fun side(o: JsonObject?) = (o.s("fullName") ?: "TBC").let { Team("bbc:" + (o.s("id") ?: it), it, it, it.substringAfterLast(' ').take(3).uppercase(Locale.ROOT), null) }
            fun score(o: JsonObject?) = if (state == MatchState.UPCOMING || state == MatchState.OFF) null else (o.s("score") ?: o.o("runningScores").o("fulltime").s("value"))?.takeIf { it != "-" }
            val round = e.o("round").s("fullName")
            Fixture("bbc:" + (e.s("id") ?: return@each null), c, at, side(e.o("home")), side(e.o("away")), state, if (state == MatchState.LIVE) "Live" else if (state == MatchState.OFF) e.s("status")!! else "", score(e.o("home")), score(e.o("away")), emptyList(),
                note = listOfNotNull(e.o("tournament").s("name")?.takeIf { c.sport == Sport.DARTS }, round).joinToString(" \u00b7 ").ifEmpty { null })
        }
}
