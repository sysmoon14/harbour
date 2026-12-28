package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** How games are to look and sound on this TV, as somebody has chosen. Nought is whatever suits it. */
data class GameLook(
    /** How many lines there are to the picture. */
    val tall: Int = 0,
    val fps: Int = 60,
    /** The most it's to be sent in a second, in millions of bits. */
    val mbps: Int = 0,
    val hdr: Boolean = false,
    /** How many speakers the sound is for. */
    val speakers: Int = 2,
    /** Whether to say how it's going, in the corner. */
    val figures: Boolean = false,
) {
    /** What that comes to on a TV with [screen] lines. [able] is whether it can keep up with a picture that tall. */
    fun lines(screen: Int, able: (Int) -> Boolean): Int = when {
        tall > 0 -> tall
        screen >= 2160 && able(2160) -> 2160
        screen >= 1080 -> 1080
        else -> 720
    }

    /** In thousands of bits a second. Less than Moonlight asks for the biggest, as the PC could well be on Wi-Fi, and the newer ways of sending a picture need about half. */
    fun rate(lines: Int): Int = 1000 * if (mbps > 0) mbps else (when { lines > 1440 -> 45; lines > 1080 -> 30; lines > 720 -> 20; else -> 10 } * if (fps > 60) 1.5f else 1f).roundToInt()

    fun save(): String = JSONObject().put("tall", tall).put("fps", fps).put("mbps", mbps).put("hdr", hdr).put("speakers", speakers).put("figures", figures).toString()

    companion object {
        val TALL = listOf(0, 2160, 1440, 1080, 720)
        val FPS = listOf(60, 120)
        val MBPS = listOf(0, 10, 15, 20, 30, 40, 50, 60, 80, 100, 150)
        val SPEAKERS = listOf(2, 6, 8)

        fun load(saved: String): GameLook = runCatching {
            JSONObject(saved).run { GameLook(optInt("tall").takeIf { it in TALL } ?: 0, optInt("fps").takeIf { it in FPS } ?: 60, optInt("mbps").takeIf { it in MBPS } ?: 0, optBoolean("hdr"), optInt("speakers").takeIf { it in SPEAKERS } ?: 2, optBoolean("figures")) }
        }.getOrDefault(GameLook())

        fun wide(lines: Int) = lines * 16 / 9
        fun size(lines: Int) = when (lines) { 0 -> "Match the TV"; 2160 -> "4K"; else -> "${lines}p" }
        fun often(fps: Int) = "$fps frames a second"
        fun much(mbps: Int) = if (mbps == 0) "Automatic" else "Up to $mbps Mbps"
        fun sound(speakers: Int) = when (speakers) { 6 -> "5.1"; 8 -> "7.1"; else -> "Stereo" }
    }
}

/** One way a TV can show things: [id] is Android's name for it. */
data class ScreenMode(val id: Int, val width: Int, val height: Int, val hz: Float) {
    companion object {
        /**
         * The one of [all] for a game that's [lines] tall and [fps] frames a second. Every frame should be up for as long as every
         * other, and changing makes the screen go dark for a moment, so what it's doing now will do if it can.
         */
        fun best(now: ScreenMode, all: List<ScreenMode>, lines: Int, fps: Int): ScreenMode {
            fun even(m: ScreenMode) = m.hz >= fps - 1 && m.hz.roundToInt() % fps <= 3
            fun roomy(m: ScreenMode) = lines < 2160 || m.height >= lines
            if (even(now) && roomy(now)) return now
            // Beyond 4K nothing is gained. Fewer lines than the TV has are only for when that's what it takes to keep up.
            return (all + now).filter { it.width <= 4096 && (it.height >= now.height || fps > 60 && it.height >= lines) }
                .maxWithOrNull(compareBy<ScreenMode>({ even(it) }, { roomy(it) }, { it.height == now.height }, { it.height }, { it.hz })) ?: now
        }
    }
}

/**
 * A game there is to play here, or that could be put on the PC to be: what the PC streams ([on]), what Steam there knows about it
 * ([steam]), or both. [played] is when it last was, here or there, in seconds.
 */
class Game(val on: PcGame?, val steam: SteamGame?, val played: Long = 0) {
    /** The same for as long as it's the same game. */
    val key = steam?.id ?: on?.key.orEmpty()
    val name = steam?.name ?: on?.name.orEmpty()
    val minutes = maxOf(steam?.minutes ?: 0, on?.minutes ?: 0)
    /** It can be played, as soon as the PC is awake. */
    val ready get() = on?.here == true
    /** It isn't a game anybody has told Steam about: the PC's own screen, or something that was added by hand. */
    val loose get() = steam == null && on?.from.isNullOrEmpty()
    /** What it goes by from A to Z. */
    val order: String = java.text.Normalizer.normalize(steam?.sort?.ifEmpty { null } ?: name, java.text.Normalizer.Form.NFD).lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim().ifEmpty { name }
    val letter = order[0].uppercaseChar().let { if (it in 'A'..'Z') "$it" else "#" }

    /** How long it has been played for, and when, as far as anybody knows. */
    fun history(now: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val long = when { minutes <= 0 -> ""; minutes == 1 -> "1 minute"; minutes < 60 -> "$minutes minutes"; minutes < 90 -> "1 hour"; else -> "${"%,d".format(Locale.UK, (minutes / 60f).roundToInt())} hours" }
        val last = if (played <= 0) "" else ago(Instant.ofEpochSecond(played).atZone(zone).toLocalDate(), now)
        return listOf(long, if (last.isEmpty()) "" else "Played $last").filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
    }

    companion object {
        private fun ago(then: LocalDate, now: LocalDate): String = ChronoUnit.DAYS.between(then, now).let { d ->
            when { d <= 0 -> "today"; d == 1L -> "yesterday"; d < 7 -> "$d days ago"; d < 14 -> "last week"; d < 60 -> "${d / 7} weeks ago"; then.year == now.year -> "in ${then.month.getDisplayName(TextStyle.FULL, Locale.UK)}"; else -> "in ${then.year}" }
        }

        /**
         * What the PC streams and what's in its Steam library, as one, from A to Z. [here] is when each was last played on this TV,
         * in milliseconds. What Steam has been told to hide is left out wherever it comes from.
         */
        fun all(streamed: List<PcGame>, library: SteamLibrary, here: Map<String, Long> = emptyMap()): List<Game> {
            val left = streamed.filter { g -> g.from.removePrefix(STEAM).toLongOrNull() !in library.hidden }.toMutableList()
            val by = left.filter { it.from.isNotEmpty() }.associateBy { it.from }
            val found = library.games.associateWith { by["$STEAM${it.app}"] }.toMutableMap()
            left -= found.values.filterNotNull().toSet()
            // One that was added by hand, or by a program that doesn't say where its games are from, still has a name.
            val named = left.filter { it.from.isEmpty() }.associateBy { it.name.lowercase() }
            for ((g, on) in found) if (on == null) named[g.name.lowercase()]?.takeIf { it in left }?.let { found[g] = it; left -= it }
            fun one(on: PcGame?, g: SteamGame?) = Game(on, g, maxOf(on?.played ?: 0, g?.played ?: 0, (here[on?.key] ?: 0) / 1000))
            return (found.map { (g, on) -> one(on, g) } + left.map { one(it, null) }).sortedBy { it.order }
        }
        private const val STEAM = "steam:"
    }
}

/**
 * How it is with the PC just now: what it's running, whether it's awake (null until that's known), whether it knows this TV, and
 * the [taken] games, which can't be played because others in the family are playing every copy, and who has the last of them.
 */
data class GameState(val running: Int = 0, val awake: Boolean? = null, val known: Boolean = true, val taken: Map<String, String> = emptyMap())

/** Games as cards, as things are on [pc] [now]. [box] is where there's a picture of one that Steam hasn't any of, or is empty. */
class GameCards(private val pc: GamingPc, private val now: GameState, private val box: (PcGame) -> String = { "" }) {
    private val asleep = now.awake == false

    fun running(g: Game) = now.running != 0 && g.on?.id == now.running
    /** Nobody else in the family can play it until somebody has finished. */
    fun taken(g: Game) = g.key in now.taken && !running(g)
    private fun whose(g: Game) = taken(now.taken[g.key].orEmpty())

    fun card(g: Game): Card {
        val on = running(g)
        val gone = taken(g)
        val hero = g.steam?.picture(Shot.HERO).orEmpty(); val logo = g.steam?.picture(Shot.LOGO).orEmpty()
        val wide = g.steam?.picture(Shot.WIDE).orEmpty()
        val tall = g.steam?.picture(Shot.COVER)?.ifEmpty { null } ?: g.on?.let(box).orEmpty()
        return Card("game:${g.key}", CardKind.GAME, g.name, pc.name,
            meta = if (on) "Still running on ${pc.name}" else listOf(if (gone) whose(g) else if (g.ready) "" else missing(g), g.history()).filter { it.isNotEmpty() }.joinToString(" \u00b7 ").ifEmpty { "On ${pc.name}" },
            hint = if (on) Prompt.line("[OK] Resume", "Hold [OK] Close") else if (!g.ready || gone) "[OK] Details" else if (asleep) "[OK] Wake and play" else "[OK] Play",
            // The one Steam has for this shape, with the name on it already. The biggest is behind it, so on the card it would only be the same again.
            art = wide.ifEmpty { if (hero.isNotEmpty() && logo.isNotEmpty()) hero else tall.ifEmpty { hero } }, logo = logo, tall = tall, behind = hero,
            big = g.name, colour = 0xFF1B2440.toInt(), target = if (g.ready) "${g.on!!.id}" else "", now = if (on) ON else if (gone) "In use" else "")
    }

    /** Why it can't be played. */
    fun missing(g: Game) = if (g.steam?.here == true) "Can't be streamed yet" else "Not installed"

    /** The last card, which is about the PC itself. */
    fun pc() = Card(PC, CardKind.LINK, pc.name, pc.name,
        meta = if (!now.known) "Not paired with this TV" else if (now.awake == null) "" else if (asleep) "Asleep" else "Awake",
        hint = if (!now.known) "[OK] Pair again" else if (asleep) "[OK] Options" else "[OK] Settings",
        big = pc.name, colour = 0xFF1B2F4A.toInt(), target = "harbour:pc")

    /** How many there are, and how many of them can be played. */
    private fun held(some: List<Game>): String {
        return listOf(many(some.size), here(some)).filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** Nothing when it's all of them. */
    private fun here(some: List<Game>): String {
        val ready = some.count { it.ready }
        return if (ready == some.size) "" else "${if (ready == 0) "none" else "%,d".format(Locale.UK, ready)} installed on ${pc.name}"
    }

    private fun door(all: List<Game>): Card {
        val name = "All ${many(all.size)}"
        return Card(ALL, CardKind.LINK, name, pc.name, here(all).replaceFirstChar { it.uppercase() }, "[OK] Open", big = name, colour = 0xFF1B2F4A.toInt())
    }

    /**
     * The home screen's rows. Whatever is running comes first, then what has been played lately. A few games are all in one row, and
     * a whole library is behind a card in front of the first, with what can be played now in rows below. So are the [sets] somebody
     * has made in Steam, whether or not what's in them is on the PC, as that can be what they're for.
     */
    fun rows(all: List<Game>, sets: List<GameSet> = emptyList()): List<Row> {
        val lately = all.filter { it.played > 0 || running(it) }.sortedWith(compareBy<Game> { !running(it) }.thenByDescending { it.played })
        if (all.size <= FEW) return listOf(Row("only", "", (lately.filter { it.ready } + all.filter { it.ready && it !in lately } + all.filter { !it.ready }).map(::card) + pc()))
        // Without Steam's word for it nobody knows which are games.
        val sorted = all.any { !it.loose }
        val ready = all.filter { it.ready && !(sorted && it.loose) }
        val first = lately.filter { it.ready }.take(LATELY)
        val rest = ready - first.toSet()
        val couch = ready.filter { it.steam?.couch == true }.sortedByDescending { it.played }
        val more = Card(READY, CardKind.LINK, "See all", pc.name, "${many(ready.size)} on ${pc.name}", "[OK] Open", big = "See all", colour = 0xFF1B2F4A.toInt())
        fun row(id: String, title: String, some: List<Card>) = if (some.isEmpty()) null else Row("games:$id", title, some)
        // What can be played comes first, in the order it was played, and then the rest from A to Z.
        val made = sets.mapNotNull { s ->
            val its = all.filter { it.key in s.games }.sortedWith(compareBy<Game> { !it.ready }.thenByDescending { if (it.ready) it.played else 0 })
            row("in:${s.name}", s.name, its.take(ROWFUL).map(::card) + if (its.size > ROWFUL) listOf(Card("$IN${s.name}", CardKind.LINK, "See all", pc.name, held(its), "[OK] Open", big = s.name, colour = 0xFF1B2F4A.toInt(), target = s.name)) else emptyList())
        }
        return listOfNotNull(
            Row("games:lately", if (first.isEmpty()) "" else "Recently played", listOf(door(all)) + first.map(::card) + pc()),
            row("ready", "Ready to play", rest.take(ROWFUL).map(::card) + if (rest.size > ROWFUL) listOf(more) else emptyList()),
            row("couch", "Play together", if (couch.size < 2) emptyList() else couch.take(ROWFUL).map(::card)),
            *made.toTypedArray(),
            row("others", "Also on ${pc.name}", if (sorted) all.filter { it.ready && it.loose && it !in first }.map(::card) else emptyList()))
    }

    companion object {
        const val PC = "game:pc"
        /** The way into all of them, and into only those that are on the PC. */
        const val ALL = "games:all"
        const val READY = "games:ready"
        /** The way into all of a collection. Its name is what the card is for. */
        const val IN = "games:in:"
        const val ON = "Playing now"
        /** Why it can't be played, when [who] has the last copy. */
        fun taken(who: String) = "${who.ifEmpty { "Somebody else in the family" }} is playing"
        /** No more than this, and they're all in one row. */
        private const val FEW = 16
        private const val LATELY = 12
        private const val ROWFUL = 24

        fun many(n: Int) = "${"%,d".format(Locale.UK, n)} ${if (n == 1) "game" else "games"}"

        fun key(card: Card): String? = card.id.removePrefix("game:").takeIf { card.kind == CardKind.GAME }
        /** What the PC calls it. Null for one that isn't on it. */
        fun id(card: Card): Int? = card.target.toIntOrNull()?.takeIf { card.kind == CardKind.GAME }
        /** It's running, and has been left like that. */
        fun on(card: Card) = card.kind == CardKind.GAME && card.now == ON

        fun save(games: List<PcGame>): String = JSONArray(games.map { g ->
            JSONObject().put("id", g.id).put("name", g.name).put("hdr", g.hdr).also { if (g.uuid.isNotEmpty()) it.put("uuid", g.uuid).put("from", g.from).put("box", g.box).put("played", g.played).put("minutes", g.minutes).put("here", g.here) }
        }).toString()
        fun load(saved: String): List<PcGame> = runCatching {
            JSONArray(saved).let { a -> List(a.length()) { a.getJSONObject(it) } }.map {
                if (it.has("uuid")) PcGame(it.getInt("id"), it.getString("name"), it.optBoolean("hdr"), it.getString("uuid"), it.optString("from"), it.optString("box").ifEmpty { null }, it.optLong("played"), it.optInt("minutes"), it.optBoolean("here", true))
                else PcGame(it.getInt("id"), it.getString("name"), it.optBoolean("hdr"))
            }
        }.getOrDefault(emptyList())
    }
}

/** What Rubylight says about its games, to anything it has let in. */
object PcGames {
    fun read(json: String): List<PcGame> = JSONObject(json).getJSONArray("games").let { a -> List(a.length()) { a.getJSONObject(it) } }.map { g ->
        // Its numbers go beyond what an Int has room for, and come round again as the same ones.
        PcGame(g.getLong("app_id").toInt(), g.getString("title"), uuid = g.getString("install_id"), from = g.text("game_id"),
            box = g.optJSONObject("artwork")?.takeIf { it.text("cover").isNotEmpty() }?.text("version"), played = g.optLong("last_played"), minutes = g.optInt("playtime_minutes"),
            // Null for what was put there by hand, which is there.
            here = g.opt("installed") != false)
    }
    private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)
}

/** All the games, for going through them as films are: see [Aisle]. They're on this TV already, so there's nothing to wait for. */
class GameStock(private val every: () -> List<Game>, private val sets: () -> List<GameSet> = { emptyList() }, private val card: (Game) -> Card) : Stock {
    private var held = emptyList<Game>()
    private var ask = ""

    override fun titles(ask: JSONObject, got: (Titles?) -> Unit) {
        val total = !ask.optBoolean("skip_total")
        // More of the same come out of what the first were from, whatever has changed on the PC since.
        val same = "${ask.optString(Source.INSIDE)} ${ask.opt("groups")} ${ask.optString("sort")} ${ask.optString("order")}"
        if (total || same != this.ask) { held = sorted(sifted(ask), ask.optString("sort"), ask.optString("order") == "desc"); this.ask = same }
        got(Titles(held.drop(ask.optInt("seek")).take(ask.getInt("limit")).map(card), if (total) held.size else -1))
    }

    override fun letters(ask: JSONObject, got: (List<Letter>?) -> Unit) =
        got(sorted(sifted(ask), "title", false).withIndex().distinctBy { it.value.letter }.map { Letter(it.value.letter, it.index) })

    override fun choices(query: Map<String, String>, got: (Choices?) -> Unit) = got(Choices(emptyList(), emptyList(), inside(query[Source.INSIDE]).mapNotNull(::year).minOrNull() ?: 0))
    override fun collections(got: (List<Row>?) -> Unit) = got(emptyList())

    /** Those in a collection, or all there are. */
    private fun inside(name: String?): List<Game> = if (name.isNullOrEmpty()) every() else sets().firstOrNull { it.name == name }?.games.orEmpty().let { s -> every().filter { it.key in s } }

    private fun year(g: Game) = g.steam?.released?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(ZoneId.of("UTC")).year }

    private fun sorted(some: List<Game>, by: String, down: Boolean): List<Game> {
        // Those that nobody knows it of come last, whichever way round it is.
        fun how(what: (Game) -> Long) = some.sortedWith(compareBy<Game> { what(it) <= 0 }.thenBy { if (down) -what(it) else what(it) }.thenBy { it.order })
        return when (by) { "played" -> how { it.played }; "minutes" -> how { it.minutes.toLong() }; "released" -> how { it.steam?.released ?: 0 }; "score" -> how { (it.steam?.score ?: 0).toLong() }; else -> some.sortedWith(compareBy({ it.letter != "#" }, { it.order })) }
    }

    /** As [Sift.groups] puts it: any of a group will do, but it has to be so of every group. */
    private fun sifted(ask: JSONObject): List<Game> {
        val groups = ask.optJSONArray("groups").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it).getJSONArray("rules") } }.map { a -> List(a.length()) { a.getJSONObject(it) } }
        return inside(ask.optString(Source.INSIDE)).filter { g -> groups.all { any -> any.any { r ->
            when (r.getString("field")) {
                "ready" -> g.ready
                "couch" -> g.steam?.couch == true
                "year" -> r.getJSONArray("value").let { (year(g) ?: 0) in it.getInt(0)..it.getInt(1) }
                else -> false
            }
        } } }
    }
}
