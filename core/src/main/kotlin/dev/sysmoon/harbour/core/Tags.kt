package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime

/** A card to hold to the reader by the TV, and what that plays. */
data class Tag(
    /** What the reader calls it. */
    val id: String,
    /** Silo's name for the film, episode, season or series. */
    val plays: String,
    val type: String,
    /** A show carries on with its next episode, rather than any of them. */
    val next: Boolean = false,
    /** The title as Silo describes it, so there is something to show the moment it's tapped. Null until Silo has been asked. */
    val card: Card? = null,
) {
    val show get() = type == "series" || type == "season"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("plays", plays).put("type", type).put("next", next).put("card", card?.toJson())

    companion object {
        private val TYPES = setOf("movie", "episode", "season", "series")

        /** Null for anything that isn't a card with something on it. Silo's names say what kind of thing they are, if nothing else does. */
        fun of(o: JSONObject): Tag? {
            val id = o.optString("id").trim()
            val plays = o.optString("plays").trim()
            val type = o.optString("type").ifEmpty { plays.substringBefore('-') }
            if (id.isEmpty() || id.length > 200 || plays.isEmpty() || plays.length > 200 || type !in TYPES) return null
            return Tag(id, plays, type, o.optBoolean("next"), o.optJSONObject("card")?.let { runCatching { Card.of(it) }.getOrNull() })
        }

        fun list(json: String): List<Tag> = JSONArray(json.ifEmpty { "[]" }).let { a -> List(a.length()) { a.getJSONObject(it) } }.mapNotNull(::of).distinctBy { it.id }
        fun json(tags: List<Tag>): String = JSONArray(tags.map { it.toJson() }).toString()
    }
}

/** When a film may begin if a card is what turned the TV on, in seconds from then. The sound is ready well before the screen has lit up. */
object Dawn {
    /** Nought is as soon as there's a film. */
    val ALL = listOf(0, 5, 6, 7, 8, 9, 10, 12, 15)
    const val USUAL = 8
    fun said(n: Int) = if (n == 0) "As soon as it's ready" else "$n seconds after the TV comes on"
}

/**
 * Which reads of a card are taps.
 *
 * A card left on the reader is read again every second or so, and two left there together take turns. So each counts
 * once, and not again until it has been off the reader for [AWAY]. Times are when Home Assistant heard of them, in milliseconds,
 * so a line that stalls and then catches up doesn't make old reads look new.
 */
class Reader {
    private val last = HashMap<String, Long>()

    /** A card has just been read. How long it had been off the reader, or null if it has never been seen before. */
    @Synchronized fun off(id: String, at: Long): Long? {
        val before = last[id]
        if (before == null || at > before) last[id] = at
        return before?.let { at - it }
    }

    /** The same, as whether that makes it a tap. [away] is how long it must have been off the reader to count again. */
    fun tapped(id: String, at: Long, away: Long = AWAY): Boolean = off(id, at).let { it == null || it > away }

    /**
     * What Home Assistant says about a card when the line to it opens: only when it was [last read][at]. True if that could have been a tap
     * nobody was here for, such as one that turned the TV on. It could as well be a card that has been lying there all day: [put] tells which.
     */
    @Synchronized fun missed(id: String, at: Long, now: Long): Boolean {
        val before = last[id]
        if (before == null || at > before) last[id] = at
        return now - at in -SKEW..RECENT && (before == null || at - before > AWAY)
    }

    companion object {
        const val AWAY = 10_000L
        /** Enough to tell a card that was lifted and put back from one lying there, for someone standing at the reader: setting it up, or trying again. */
        const val LIFTED = 2_500L
        /** Long enough for a TV to wake, find its network and ask. */
        const val RECENT = 30_000L
        /** How far back to look for when a card was put down. */
        const val LOOK = 60_000L
        private const val SKEW = 60_000L

        /** When a card was put on the reader, going by every time it was read, or null if that isn't recent enough to be a tap. */
        fun put(reads: List<Long>, now: Long): Long? {
            val all = reads.sorted()
            var from = all.lastOrNull() ?: return null
            for (t in all.asReversed()) { if (from - t > AWAY) break; from = t }
            return from.takeIf { now - it <= RECENT }
        }

        /** A time as Home Assistant writes it, or null for a card that has never been read. */
        fun time(state: String?): Long? = runCatching { OffsetDateTime.parse(state).toInstant().toEpochMilli() }.getOrNull()

        /** Every time in Home Assistant's history of one card. */
        fun history(json: String): List<Long> = JSONArray(json).optJSONArray(0)?.let { a -> (0 until a.length()).mapNotNull { time(a.optJSONObject(it)?.optString("state")) } }.orEmpty()
    }
}
