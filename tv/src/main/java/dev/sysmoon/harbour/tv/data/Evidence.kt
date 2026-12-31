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
    /** Both teams, but in a list of several matches: it could be any of them, or all of them a bit at a time. */
    const val SEVERAL = 60
    const val ONE_TEAM = 72
    const val BOTH_TEAMS_SHOW = 50
    const val COMPETITION_ONLY = 42

    /** Channels anyone can watch, by Sky's names for them. */
    val FREE_TO_AIR = Regex("""^(BBC (One|Two|Three|Scotland|ALBA)|ITV1?|ITV4|STV|UTV|S4C|Channel [45]|5|TG4|RT\u00c9? ?(One|2)|Virgin Media (One|Two))( HD|\b)""", RegexOption.IGNORE_CASE)

    private val LONDON: java.time.ZoneId = java.time.ZoneId.of("Europe/London")

    private val VERSUS = Regex(" (?:v|vs|versus) ")
    private val LISTED = Regex(""" \d+ matches | (?:all|both) (?:the )?(?:games|matches) | goals from """)

    /**
     * How surely the listing [p] is the match [f] being shown, 0 for not at all. [onlyGame] when no
     * other of its competition's matches kicks off then.
     */
    fun listingScore(f: Fixture, p: ProgrammeEntity, sides: TeamNames.Sides, onlyGame: Boolean): Int {
        if (!f.versus) return eventScore(f, p)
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
            // "England v France" is mostly football.
            c.sport != Sport.FOOTBALL && !hinted && !c.sport.isSaid(text) -> ONE_TEAM
            (if (sides.named(title) { named } == TeamNames.Sides.BOTH) title else text).let { t -> VERSUS.findAll(t).take(2).count() > 1 || LISTED.containsMatchIn(t) } -> SEVERAL
            else -> BOTH_TEAMS
        }
        // "Canadian Premier League", "2. Bundesliga" aren't this competition.
        if (show || !hinted || TeamNames.otherLeague(text, c)) return 0
        // A listing for this match starts around kick-off and lasts about a match, not a
        // four-hour "Premier League" block. Up to an hour and a half early: many broadcasters' match
        // block includes the build-up (Viaplay NL: "Premier League" 15:30 for a 16:30 kick-off).
        val matchShaped = p.start in (f.kickoff - 90 * 60_000L)..(f.kickoff + 15 * 60_000L) && p.stop - p.start <= maxOf(4 * 60L, c.sport.minutes * 3L / 2) * 60_000L
        return when {
            !matchShaped -> 0
            // One of our teams against someone else is a different match (or a replay).
            who != TeamNames.Sides.NONE -> if (TeamNames.hasVersus(text)) 0 else ONE_TEAM
            else -> if (named && onlyGame) COMPETITION_ONLY else 0
        }
    }

    // ---- What isn't one side against another: a race, a round of golf, a day's tennis

    private val SPONSOR = Regex(" (?:presented by|powered by|pres by|sponsored by) .*")
    private val COMMON = setOf("open", "championships", "championship", "international", "classic", "masters", "cup", "tennis", "golf", "tour", "the", "world", "finals", "final", "invitational", "tournament", "challenge", "grand", "prix", "darts", "league", "players",
        "national", "presented", "american", "and", "for", "bank", "airlines", "airways", "city", "fight", "night")
    /** What [f] would be called: all of its name, without whoever pays for it, and any word of that which nothing else has. */
    fun names(f: Fixture): List<String> {
        val whole = TeamNames.normalise(f.home.name).replace(SPONSOR, " ")
        val words = whole.trim().split(' ').filter { it.length >= 4 && it !in COMMON && it.none(Char::isDigit) }
        // A race goes by where it is.
        val places = f.home.abbr.takeIf { f.competition.sport == Sport.RACING }?.split('|').orEmpty().map { TeamNames.normalise(it) }.filter { it.length > 4 }
        return (listOf(whole) + words.map { " $it " } + places).filter { it.isNotBlank() }.distinct()
    }

    private val SESSIONS = listOf("Practice 1" to listOf("practice 1", "practice one", "first practice", "fp1", "p1"), "Practice 2" to listOf("practice 2", "practice two", "second practice", "fp2", "p2"), "Practice 3" to listOf("practice 3", "practice three", "third practice", "final practice", "fp3", "p3"),
        "Sprint qualifying" to listOf("sprint qualifying", "sprint shootout", "sprint quali"), "Sprint" to listOf("sprint", "sprint race"), "Qualifying" to listOf("qualifying", "quali"), "Race" to listOf("race", "grand prix live"))
    /** Which part of a race weekend [text] is about, the longest words for one counting before any shorter: "Sprint Qualifying" isn't the sprint. */
    internal fun session(text: String): String? = SESSIONS.flatMap { (name, words) -> words.filter { " $it " in text }.map { name to it.length } }
        .let { all -> all.filter { it.first != "Race" }.ifEmpty { all } }.maxByOrNull { it.second }?.first

    /** How surely [text], normalised, is about [f], which has only the one name. */
    fun event(f: Fixture, text: String): Int {
        val c = f.competition
        if (TeamNames.otherSportNorm(text, c) || c.isMistaken(text)) return 0
        val ours = c.sport.isSaid(text)
        val all = names(f)
        val whole = all.firstOrNull()?.let { it in text } == true
        val named = whole || all.any { it in text }
        return when {
            c.sport == Sport.RACING -> if (!named || !ours && " gp " !in text) 0 else when (session(text)) { null -> ONE_TEAM; f.note -> BOTH_TEAMS; else -> 0 }
            // Two names for the one night: "UFC 336: Van v Kape" may be only the number, or only who's fighting.
            c.sport == Sport.FIGHTS -> if (!ours) 0 else {
                val number = Regex(" ufc (\\d+) ")
                val (mine, theirs) = number.find(TeamNames.normalise(f.home.name))?.groupValues?.get(1) to number.find(text)?.groupValues?.get(1)
                when { mine != null && mine == theirs -> BOTH_TEAMS; theirs != null -> 0; all.drop(1).count { it in text } >= 2 -> BOTH_TEAMS; else -> COMPETITION_ONLY }
            }
            named && (ours || whole) -> BOTH_TEAMS
            ours -> if (c.sport == Sport.DARTS) ONE_TEAM else COMPETITION_ONLY
            else -> 0
        }
    }

    private fun eventScore(f: Fixture, p: ProgrammeEntity): Int {
        val title = TeamNames.normalise(p.title)
        if (TeamNames.isOld(title, java.time.Instant.ofEpochMilli(f.kickoff).atZone(LONDON).year)) return 0
        // The title says which session it is. The rest of the weekend is as likely to be in the description.
        val score = maxOf(event(f, title), if (session(title) != null && f.competition.sport == Sport.RACING) 0 else event(f, title + TeamNames.normalise(p.description.orEmpty()).trimStart()))
        return if (score > 0 && TeamNames.isMagazineShow(title)) (if (score == BOTH_TEAMS) BOTH_TEAMS_SHOW else 0) else score
    }
}
