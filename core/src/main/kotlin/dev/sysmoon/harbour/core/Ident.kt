package dev.sysmoon.harbour.core

import org.json.JSONObject

/**
 * A channel's own logo over its picture, as whoever runs Silo has said to show it. Silo only sends the logo and says where and when:
 * putting it there is up to whatever is playing the channel. Everything here goes as Silo's own player does it.
 */
data class Ident(
    val left: Boolean, val top: Boolean,
    /** It's a corner of the whole screen, and not of the picture inside its bars. */
    val screen: Boolean,
    /** Only its shape is wanted, in white. */
    val white: Boolean,
    /** How wide it is, and how far in from the side and from the top or bottom, each for every one of the picture's width. */
    val wide: Float, val x: Float, val y: Float,
    val opacity: Float,
    /** Seconds of the programme from one showing to the next, and how long each is. It's always there when [every] is nought. */
    val every: Int, val lasts: Int,
    /** Not over the titles or the credits. */
    val clear: Boolean,
    /** Once as well whenever somebody comes to the channel. */
    val greets: Boolean,
) {
    private fun over(place: Double, marks: List<Mark>) = clear && marks.any { place >= it.start && place < it.end }

    /** Whether it's up [place] seconds into what's on. One that falls due during the titles waits for the end of them. */
    fun due(place: Double, marks: List<Mark>): Boolean {
        if (place < 0 || over(place, marks)) return false
        if (every <= 0) return true
        var from = Math.floor(place / every) * every
        if (clear) for (m in marks.sortedBy { it.start }) if (from >= m.start && from < m.end) from = m.end
        return place >= from && place < from + lasts
    }

    /** The same for somebody who came to the channel [since] milliseconds ago, going by the first moment it could have been seen. Null is that it couldn't yet. */
    fun up(place: Double, marks: List<Mark>, since: Long?): Boolean = due(place, marks) || greets && every > 0 && since != null && since < lasts * 1_000L && !over(place, marks)

    /** Whether somebody can be greeted with it at [place]. */
    fun free(place: Double, marks: List<Mark>) = !over(place, marks)

    /** Left, top, width and height of a logo [w] by [h], in a picture of that size. It's never taller than it may be wide. */
    fun box(picture: FloatArray, w: Int, h: Int): FloatArray {
        val (l, t, pw, ph) = picture
        val most = pw * wide
        val s = most / maxOf(w, h)
        val bw = w * s
        val bh = h * s
        return floatArrayOf(if (left) l + pw * x else l + pw - pw * x - bw, if (top) t + pw * y else t + ph - pw * y - bh, bw, bh)
    }

    companion object {
        /** What Silo says of it. Null when there's none to show. */
        fun of(o: JSONObject?): Ident? {
            if (o == null || !o.optBoolean("enabled")) return null
            val corner = o.optString("corner")
            fun part(key: String, most: Int) = o.optInt(key).coerceIn(0, most) / 100f
            return Ident(corner.endsWith("left"), corner.startsWith("top"), o.optString("anchor") == "screen", o.optString("style") == "white",
                part("width_percent", 50), part("margin_x_percent", 50), part("margin_y_percent", 50), part("opacity_percent", 100),
                o.optInt("every_seconds"), o.optInt("show_seconds"), o.optBoolean("avoid_credits"), o.optBoolean("show_on_tune")).takeIf { it.wide > 0 && it.opacity > 0 }
        }

        /** The titles, credits and so on of a file, as Silo lists them. */
        fun marks(o: JSONObject): List<Mark> {
            val all = o.optJSONArray("marker_segments") ?: return emptyList()
            return (0 until all.length()).mapNotNull { i ->
                val m = all.getJSONObject(i)
                val kind = Mark.Kind.values().firstOrNull { it.name.lowercase() == m.optString("kind") } ?: return@mapNotNull null
                Mark(kind, m.optDouble("start_seconds", 0.0), m.optDouble("end_seconds", 0.0)).takeIf { it.end > it.start }
            }
        }

        /** A point or so one way and then another, so that it's never in quite the same place for hours on end. [at] is in seconds. */
        fun nudge(at: Long): Pair<Int, Int> = NUDGES[(at / NUDGE).mod(NUDGES.size)]
        /** Seconds in each. */
        const val NUDGE = 180L
        private val NUDGES = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1, 0 to -1, 1 to -1)
    }
}
