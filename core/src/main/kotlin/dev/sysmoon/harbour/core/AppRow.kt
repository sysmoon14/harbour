package dev.sysmoon.harbour.core

/**
 * Which apps are on the row, and in what order.
 *
 * Until you change something the most used come first. After that the order is
 * yours, and an app installed later joins the end, but not on a [closed] row.
 */
data class AppRow(val order: List<String> = emptyList(), val hidden: Set<String> = emptySet(), val closed: Boolean = false) {

    /** Whether [id] is on it. One installed since joins the end, unless it's [closed]: then it has to be put there. */
    fun shows(id: String) = id !in hidden && (!closed || id in order)
    fun shown(found: List<Card>, used: (String) -> Int): List<Card> = all(found, used).filter { shows(it.id) }

    /** Every app: the row as it stands, then the ones left off it. */
    fun all(found: List<Card>, used: (String) -> Int): List<Card> {
        val place = order.withIndex().associate { it.value to it.index }
        return found.sortedWith(compareBy<Card> { !shows(it.id) }.thenBy { place[it.id] ?: Int.MAX_VALUE }.thenByDescending { used(it.id) }.thenBy { it.title.lowercase() })
    }

    /** [now] is the row on screen: changing anything keeps the rest of it where it is. */
    fun arranged(now: List<String>) = copy(order = now + order.filter { it !in now })

    fun with(id: String, on: Boolean, now: List<String>): AppRow {
        val rest = now - id
        return copy(order = if (on) rest + id else rest, hidden = if (on) hidden - id else hidden + id)
    }
}

/** Where the highlight is in a grid of choices. */
class Grid(val count: Int, val columns: Int, start: Int = 0) {
    var at = start.coerceIn(0, maxOf(0, count - 1))
        private set
    val row get() = at / columns

    /** True when the highlight moved. */
    fun move(dir: Dir): Boolean {
        val next = when (dir) {
            Dir.LEFT -> if (at % columns > 0) at - 1 else at
            Dir.RIGHT -> if (at % columns < columns - 1) at + 1 else at
            Dir.UP -> at - columns
            // Down from above a short last row lands on its last choice.
            Dir.DOWN -> if (at + columns < count) at + columns else if (row < (count - 1) / columns) count - 1 else at
        }
        if (next !in 0 until count || next == at) return false
        at = next
        return true
    }
}
