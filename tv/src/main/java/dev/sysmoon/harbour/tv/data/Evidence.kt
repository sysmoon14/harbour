package dev.sysmoon.harbour.tv.data

/** A stream that might show a match, with why it might. */
data class StreamCandidate(
    val channel: ChannelEntity, val score: Int, val reason: String, val group: Group = Group.OTHER,
    /** What a list shows about it, worked out here once rather than each time a row is drawn. */
    val name: String = channel.name, val quality: String? = null, val country: String? = null,
) {
    enum class Group(val label: String) { UK("Your UK channels"), OTHER("Other countries"), EVENT("Club & event channels") }
    val strength: String get() = when {
        score >= 85 -> "Best match"
        score >= 60 -> "Likely"
        else -> "Possible"
    }
}

/** What a guide's listing says about which match it is, as far as that can be told. */
object Evidence {
    const val BOTH_TEAMS = 90
    const val ONE_TEAM = 72
    const val BOTH_TEAMS_SHOW = 50
    const val COMPETITION_ONLY = 42

    /** Channels anyone can watch, by Sky's names for them. */
    val FREE_TO_AIR = Regex("""^(BBC (One|Two|Three|Scotland|ALBA)|ITV1?|ITV4|STV|UTV|S4C|Channel [45]|5|TG4|RT\u00c9? ?(One|2)|Virgin Media (One|Two))( HD|\b)""", RegexOption.IGNORE_CASE)

    private val LONDON: java.time.ZoneId = java.time.ZoneId.of("Europe/London")

    /**
     * How surely the listing [p] is the match [f] being shown, 0 for not at all. [onlyGame] when no
     * other of its competition's matches kicks off then.
     */
    fun listingScore(f: Fixture, p: ProgrammeEntity, sides: TeamNames.Sides, onlyGame: Boolean): Int {
        val c = f.competition
        val title = TeamNames.normalise(p.title)
        val text = if (p.description.isNullOrEmpty()) title else title + TeamNames.normalise(p.description)
        val named = c.isNamed(text)
        val who = sides.named(text) { named }
        // Nearly every listing is out here: neither the teams nor the competition.
        if (who == TeamNames.Sides.NONE && !named) return 0
        // Same names, different game: basketball's El Cl\u00e1sico, darts' "Premier League", youth leagues, last year's final.
        if (TeamNames.otherSportNorm(title, c) || (!named && TeamNames.otherSportNorm(text, c)) || TeamNames.notFirstTeam(text, c)) return 0
        if (TeamNames.isOld(title, java.time.Instant.ofEpochMilli(f.kickoff).atZone(LONDON).year)) return 0
        val hinted = named || c.isHinted(text)
        // "Premier League Preview Show", "UCL Highlights"\u2026 aren't the match.
        val show = TeamNames.isMagazineShow(title)
        if (who == TeamNames.Sides.BOTH) return when {
            // Two countries in the same breath is usually the news.
            c.international && !hinted && !TeamNames.isPairing(p.title) && !TeamNames.isPairing(p.description.orEmpty()) -> 0
            show || (c.women && !named && !TeamNames.isWomens(text)) -> BOTH_TEAMS_SHOW
            else -> BOTH_TEAMS
        }
        // "Canadian Premier League", "2. Bundesliga" aren't this competition.
        if (show || !hinted || TeamNames.otherLeague(text, c)) return 0
        // A listing for this match starts around kick-off and lasts about a match, not a
        // four-hour "Premier League" block. Up to an hour and a half early: many broadcasters' match
        // block includes the build-up (Viaplay NL: "Premier League" 15:30 for a 16:30 kick-off).
        val matchShaped = p.start in (f.kickoff - 90 * 60_000L)..(f.kickoff + 15 * 60_000L) && p.stop - p.start <= 4 * 3_600_000L
        return when {
            !matchShaped -> 0
            // One of our teams against someone else is a different match (or a replay).
            who != TeamNames.Sides.NONE -> if (TeamNames.hasVersus(text)) 0 else ONE_TEAM
            else -> if (named && onlyGame) COMPETITION_ONLY else 0
        }
    }
}
