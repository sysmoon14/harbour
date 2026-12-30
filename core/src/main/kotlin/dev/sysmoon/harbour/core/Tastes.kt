package dev.sysmoon.harbour.core

import org.json.JSONObject

/**
 * How somebody has told Silo they like things, in whichever of its apps they said so. Where Harbour has a way of its own that
 * stays until they've chosen, as Silo fills in whatever they haven't with what suits its own apps.
 */
data class Tastes(
    val skips: Skips = Skips(),
    /** How far one press goes back, and on, in seconds. */
    val back: Double = Skip.TAP, val on: Double = Skip.TAP,
    /** How many seconds before the end the next episode is offered, or less than none to go by the credits. */
    val notice: Int = -1,
    /** Whether it's offered at all, and whether it then plays by itself. */
    val offers: Boolean = true, val goesOn: Boolean = true,
    /** Whether they'd rather not see pictures of episodes they haven't started, nor read about them. */
    val veils: Boolean = false, val hushes: Boolean = false,
    /** Whether to say what age something is suggested for. */
    val ages: Boolean = false,
) {
    /** When to offer what comes next. If it won't play by itself there has to be time to say yes to it. */
    fun offer(credits: Double, length: Double, byItself: Boolean): Double = if (notice < 0) Skip.offer(credits, length) else length - if (byItself) notice else maxOf(notice, LOOK)

    companion object {
        private const val LOOK = 10

        /** Each thing to ask about, and which version of Silo's settings it came in. */
        private val KEYS = listOf("playback.intro_skip_mode" to 7, "playback.auto_skip_recap" to 1, "playback.auto_skip_credits" to 1, "playback.auto_play_next" to 1, "playback.next_up_prompt_seconds" to 1,
            "player.video_skip_back_seconds" to 9, "player.video_skip_forward_seconds" to 9, "catalog.show_advisory_age" to 10,
            "catalog.hide_unwatched_episode_images" to 17, "catalog.hide_unwatched_episode_overviews" to 17, "playback.next_up_enabled" to 33)

        /** What to ask, the most first. An older Silo turns the whole question down if there's one thing in it that's news to it, and then the next is worth a try. */
        val ASKS: List<String> = KEYS.map { it.second }.filter { it >= 7 }.distinct().sortedDescending().map { v -> "/settings/values/effective?" + KEYS.filter { it.second <= v }.joinToString("&") { "keys=${it.first}" } }

        fun of(o: JSONObject): Tastes {
            val all = o.optJSONArray("items").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }.associateBy { it.optString("key") }
            fun said(key: String) = all[key]?.optString("value").orEmpty()
            /** Only if they chose it themselves. */
            fun chosen(key: String) = all[key]?.takeIf { it.optString("source").let { s -> s.isNotEmpty() && s != "default" } }?.optString("value")?.toIntOrNull()
            fun tap(way: String) = chosen("player.video_skip_${way}_seconds")?.takeIf { it > 0 }?.toDouble() ?: Skip.TAP
            return Tastes(Skips(said("playback.intro_skip_mode").ifEmpty { "ask" }, said("playback.auto_skip_recap") == "true", said("playback.auto_skip_credits") == "true"),
                tap("back"), tap("forward"), chosen("playback.next_up_prompt_seconds")?.takeIf { it >= 0 } ?: -1,
                said("playback.next_up_enabled") != "false", said("playback.auto_play_next") != "false",
                said("catalog.hide_unwatched_episode_images") == "true", said("catalog.hide_unwatched_episode_overviews") == "true", said("catalog.show_advisory_age") == "true")
        }
    }
}

/** A picture of something they'd rather not see yet. It's only ever drawn out of focus, and is kept apart from the same one drawn as it is. */
object Veil {
    private const val OVER = "veil:"
    fun over(url: String) = if (url.isEmpty()) "" else OVER + url
    /** What's under it, or null if there's nothing over [url]. */
    fun under(url: String): String? = if (url.startsWith(OVER)) url.removePrefix(OVER) else null

    /** Whether they've neither seen it nor begun it. If Silo doesn't say, they haven't. */
    fun unbegun(o: JSONObject): Boolean = listOfNotNull(o.optJSONObject("user_data"), o.optJSONObject("user_state"), o).none { it.optBoolean("played") || it.optDouble("position_seconds", 0.0) > 0 }
    /** Whether the picture under [key] is from the episode itself, and not one of the whole show. An older Silo doesn't say, so then it could be. */
    fun own(o: JSONObject, key: String): Boolean = o.opt(key + "_is_episode_still") != false
}
