package dev.sysmoon.harbour.core

import org.json.JSONObject

/**
 * Something said at the top of the screen, over whatever is on: a message
 * from Home Assistant, or someone at the door.
 */
data class Notice(
    val title: String,
    val message: String,
    /** A later one with the same tag takes its place. */
    val tag: String = "",
    /** An address from Home Assistant's own root, or anywhere. */
    val image: String = "",
    /** Pictures keep coming from this one while it is up. */
    val camera: String = "",
    /** What opens full screen. */
    val full: String = "",
    val stays: Long = STAYS_MS,
    /** A bell goes ahead of a washing machine. */
    val rank: Int = 0,
    val colour: Int = GOLD,
    /** What holding Home opens, when it isn't a camera: a channel, a match, or a title in Silo. */
    val opens: String = "",
    /** A TV reminder: a bell, with a ring round it that runs down while it stays. */
    val bell: Boolean = false,
    /** The mark beside it, when it isn't a reminder's bell or a message's house. */
    val icon: String = "",
    /** What holding Home does about it, when that isn't watching something. */
    val does: String = "",
    /** What to call it once it has been read and is small, when that isn't its title. */
    val short: String = "",
    /** When what it's about begins: once it's small, it counts the minutes to that instead. */
    val at: Long = 0,
) {
    val pictured get() = image.isNotEmpty() || camera.isNotEmpty()
    val mark get() = icon.ifEmpty { if (bell) "bell" else "house" }

    /**
     * How long before it has been read, and can shrink out of the way for the rest of its time. Null for one that never
     * does: whoever is at the door is worth seeing until they go, and one that's nearly over isn't worth shrinking.
     */
    val read: Long? get() = if (camera.isNotEmpty()) null else
        maxOf(if (image.isEmpty()) READ_MS else LOOK_MS, 2_500L + 55L * (title.length + message.length)).takeIf { stays - it >= SMALL_MS }

    /** All it says when it's small. */
    fun small(now: Long): String = if (at == 0L) short.ifEmpty { title } else ((at - now + 59_999) / 60_000).let { if (it < 1) "Now" else "$it min" }

    companion object {
        const val STAYS_MS = 12_000L
        const val RING_MS = 20_000L
        const val BELL_MS = 30_000L
        const val GOLD = 0xFFF2C14E.toInt()
        const val RING = 2
        const val SEEN = 1
        private const val READ_MS = 6_000L
        /** A picture is worth a longer look. */
        private const val LOOK_MS = 10_000L
        private const val SMALL_MS = 3_000L

        fun of(c: Caller) = Notice(c.title, if (c.ring) "" else c.name, "caller:" + c.sensor, camera = c.camera, full = c.full, stays = RING_MS, rank = if (c.ring) RING else SEEN)
    }
}

/** What Home Assistant's "notify" action sent this TV. */
sealed class Post {
    class Say(val notice: Notice) : Post()
    class Clear(val tag: String) : Post()

    companion object {
        /** Null for anything that isn't for reading, like the commands meant for a phone. */
        fun of(o: JSONObject): Post? {
            val message = o.optString("message").trim()
            val data = o.optJSONObject("data") ?: JSONObject()
            fun s(vararg keys: String) = keys.firstNotNullOfOrNull { k -> (data.opt(k) as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2_000 } }.orEmpty()
            val tag = s("tag").take(100)
            if (message == "clear_notification") return Clear(tag)
            if (message.startsWith("command_") || message in IGNORED) return null
            val title = o.optString("title").trim()
            if (message.isEmpty() && title.isEmpty()) return null
            val camera = listOf(s("camera"), s("entity_id"), s("image")).map { it.substringAfter("/api/camera_proxy/").substringBefore('?') }.firstOrNull { it.startsWith("camera.") && House.ENTITY.matches(it) }.orEmpty()
            val image = s("image").takeIf { it.startsWith("/") || it.startsWith("http://") || it.startsWith("https://") }?.takeIf { "/api/camera_proxy/" !in it }.orEmpty()
            val seconds = when (val t = data.opt("timeout")) { is Number -> t.toDouble(); is String -> t.toDoubleOrNull(); else -> null }
            return Say(Notice(
                // A message with no title is its own headline.
                title.ifEmpty { message }.take(120), if (title.isEmpty()) "" else message.take(600), tag, image, camera, camera,
                stays = if (seconds != null && seconds > 0) (seconds * 1000).toLong().coerceIn(3_000, 120_000) else Notice.STAYS_MS,
                rank = if (s("importance", "priority") in setOf("high", "max")) Notice.SEEN else 0,
                colour = colour(s("color", "colour")) ?: Notice.GOLD))
        }

        private val IGNORED = setOf("request_location_update", "request_location_updates", "clear_badge", "delete_alert", "TTS", "remove_channel", "update_complications", "update_widgets")

        private fun colour(s: String): Int? = NAMED[s.lowercase()] ?: s.takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }?.let { (0xFF000000 or it.drop(1).toLong(16)).toInt() }
        private val NAMED = mapOf("red" to 0xFFFF6B6F.toInt(), "green" to 0xFF6FD08C.toInt(), "blue" to 0xFF4FB3E0.toInt(), "yellow" to 0xFFF2C14E.toInt(), "orange" to 0xFFF29D4E.toInt(), "white" to 0xFFF3F6FA.toInt())
    }
}

/**
 * One notice on the screen at a time. Each gets long enough to read before the
 * next, except that something more pressing goes straight in front.
 */
class Board(private val now: () -> Long) {
    private val waiting = ArrayList<Notice>()
    var showing: Notice? = null
        private set
    private var since = 0L
    private var until = 0L

    fun post(n: Notice) {
        val s = showing
        if (n.tag.isNotEmpty()) {
            if (s?.tag == n.tag) return put(n, again = true)
            val i = waiting.indexOfFirst { it.tag == n.tag }
            if (i >= 0) { waiting[i] = n; return }
        }
        // Highest rank first, and in the order they came within one.
        waiting.add(waiting.indexOfFirst { it.rank < n.rank }.let { if (it < 0) waiting.size else it }, n)
        while (waiting.size > MOST) waiting.removeAt(waiting.indexOfFirst { it.rank == waiting.last().rank })
    }

    /** Takes down what has this tag, or everything when there is none. */
    fun clear(tag: String) {
        waiting.removeAll { tag.isEmpty() || it.tag == tag }
        if (tag.isEmpty() || showing?.tag == tag) showing = null
    }

    /** What should be up now. */
    fun turn(): Notice? {
        val s = showing
        val next = waiting.firstOrNull()
        val t = now()
        val over = s == null || t >= until
        if (next != null && (over || next.rank > checkNotNull(s).rank || next.rank == s.rank && t - since >= READ_MS)) {
            waiting.removeAt(0)
            put(next)
        } else if (over) showing = null
        return showing
    }

    /** How long until [turn] could have a different answer, or null when nothing is up. */
    fun wait(): Long? {
        val s = showing ?: return null
        val left = until - now()
        val next = waiting.firstOrNull()
        return (if (next != null && next.rank == s.rank) minOf(left, since + READ_MS - now()) else left).coerceAtLeast(0)
    }

    private fun put(n: Notice, again: Boolean = false) {
        showing = n
        if (!again) since = now()
        until = now() + n.stays
    }

    private companion object {
        const val READ_MS = 5_000L
        const val MOST = 8
    }
}
