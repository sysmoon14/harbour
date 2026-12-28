package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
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
        fun size(lines: Int) = when (lines) { 0 -> "Whatever suits the TV"; 2160 -> "4K"; else -> "${lines}p" }
        fun often(fps: Int) = "$fps frames a second"
        fun much(mbps: Int) = if (mbps == 0) "Whatever suits it" else "Up to $mbps Mbps"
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

/** What's on the PC, for the home screen. */
object GameCards {
    /** The last card, which is about the PC itself. */
    const val PC = "game:pc"

    fun id(card: Card): Int? = card.id.removePrefix("game:").toIntOrNull()?.takeIf { card.kind == CardKind.GAME }

    /**
     * Whatever is running comes first, then what has been played here, latest first, and then the rest as the PC has them.
     * [awake] is null until that's known. [art] has the address of a game's box, or is empty.
     */
    fun row(pc: GamingPc, games: List<PcGame>, played: Map<Int, Long>, running: Int, awake: Boolean?, known: Boolean = true, art: (Int) -> String = { "" }): List<Card> {
        val asleep = awake == false
        val all = games.sortedWith(compareBy<PcGame> { it.id != running }.thenByDescending { played[it.id] ?: 0L })
        return all.map { g ->
            val on = g.id == running
            Card("game:${g.id}", CardKind.GAME, g.name, pc.name,
                meta = if (on) "Left running on ${pc.name}" else "On ${pc.name}",
                hint = if (on) "OK goes back to it. Hold OK to close it." else if (asleep) "OK wakes ${pc.name} and plays it" else "OK plays it",
                art = art(g.id), big = g.name, colour = 0xFF1B2440.toInt(), target = "${g.id}", now = if (on) "Playing now" else "")
        } + Card(PC, CardKind.LINK, pc.name, pc.name,
            meta = if (!known) "It doesn't know this TV any more" else if (awake == null) "" else if (asleep) "Asleep" else "Awake",
            hint = if (!known) "OK pairs them again" else if (asleep) "OK wakes it, or changes how games look" else "OK changes how games look",
            big = pc.name, colour = 0xFF1B2F4A.toInt(), target = "harbour:pc")
    }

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
