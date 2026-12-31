package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject

/** How somebody has put a screen's rows: the [order] of those that have been moved about, by their ids, and the ones that are [out]. */
data class Arrangement(val order: List<String> = emptyList(), val out: Set<String> = emptySet()) {
    val none get() = order.isEmpty() && out.isEmpty()

    /**
     * [ids], which are in the order they'd be in by themselves, as they've been put. One that nobody has moved stays after whatever it came after.
     * Those that are [led] have an order of their own that isn't this one's to say, so only the places they take between them are.
     */
    fun sort(ids: List<String>, led: (String) -> Boolean = { false }): List<String> {
        val here = ids.toSet()
        val out = order.filterTo(ArrayList()) { it in here }
        for ((i, id) in ids.withIndex()) if (id !in order) {
            val before = ids.subList(0, i).lastOrNull()
            out.add(if (before == null) 0 else out.indexOf(before) + 1, id)
        }
        val theirs = ids.filter(led).iterator()
        return out.map { if (led(it)) theirs.next() else it }
    }

    /** What's to be seen of [rows]. The very same list when there's nothing to change, as that's how it's known that nothing has. */
    fun on(rows: List<Row>, led: (String) -> Boolean = { false }): List<Row> {
        if (none) return rows
        val by = rows.associateBy { it.id }
        // Two of them can't be told apart, so neither can be moved.
        if (by.size != rows.size) return rows
        val next = sort(rows.map { it.id }, led).filter { it !in out }.map(by::getValue)
        // A screen with nothing on it would be no way back.
        return if (next.isEmpty() || next == rows) rows else next
    }

    fun json() = JSONObject().put("order", JSONArray(order)).put("out", JSONArray(out.toList())).toString()

    companion object {
        fun read(said: String?): Arrangement = runCatching { JSONObject(said!!).let { Arrangement(it.optJSONArray("order").words(), it.optJSONArray("out").words().toSet()) } }.getOrDefault(Arrangement())
        private fun JSONArray?.words() = List(this?.length() ?: 0) { this!!.getString(it) }
    }
}

/** One of the rows on a screen, for somebody to move or leave out. */
data class Placed(val id: String, val name: String, val on: Boolean = true, /** Without it there'd be no way to something. */ val stays: Boolean = false)

/** Moves the one called [id] [by] a place. */
fun List<Placed>.moved(id: String, by: Int): List<Placed> {
    val from = indexOfFirst { it.id == id }
    val to = from + by
    return if (from < 0 || to !in indices) this else toMutableList().also { it.add(to, it.removeAt(from)) }
}
/** Takes the one called [id] away, or puts it back. The last one there is stays. */
fun List<Placed>.turned(id: String): List<Placed> = map { if (it.id == id && !it.stays && (!it.on || count(Placed::on) > 1)) it.copy(on = !it.on) else it }
fun List<Placed>.arrangement() = Arrangement(map { it.id }, filter { !it.on }.mapTo(LinkedHashSet()) { it.id })

/** Silo's own rows, which it keeps an order of for each person, the same wherever they watch. */
object SiloLayout {
    /** What's on the home page for somebody, with those they've taken away. */
    data class Shelf(val id: String, val type: String, val title: String, val hidden: Boolean, val own: Boolean)

    fun read(settings: JSONObject): List<Shelf> = settings.items().map { Shelf(it.getString("id"), it.optString("section_type"), it.optString("title"), it.optBoolean("hidden"), it.optBoolean("is_custom")) }

    /**
     * What to tell Silo for its rows to be as in [want], given how they [are] and everything it has [saved] of what this person has changed before. That
     * goes back as it was, as whatever isn't said again is forgotten. Where they are is only said once they've been moved: until then they go on
     * following the server's.
     */
    fun changes(are: List<Shelf>, want: List<Shelf>, saved: JSONObject, id: () -> String): JSONObject {
        val had = saved.items()
        val placed = are.map { it.id } != want.map { it.id } || had.any { !it.isNull("position") && it.optString("section_id").isNotEmpty() }
        val said = JSONArray()
        want.forEachIndexed { i, s ->
            val was = if (s.own) had.lastOrNull { it.optString("section_id").isEmpty() && it.optString("id") == s.id } else had.lastOrNull { it.optString("section_id") == s.id }
            // Nothing about it is different from everybody else's.
            if (was == null && !s.hidden && !placed) return@forEachIndexed
            val o = JSONObject()
            if (was != null) for (k in KEPT) if (was.has(k) && !was.isNull(k) && was.get(k) != "") o.put(k, was.get(k))
            if (o.optString("id").isEmpty()) o.put("id", if (s.own) s.id else id())
            if (!s.own) o.put("section_id", s.id)
            if (placed) o.put("position", i)
            said.put(o.put("hidden", s.hidden))
        }
        return JSONObject().put("overrides", said).put("listed_ids", JSONArray(want.map { it.id }))
    }

    private val KEPT = listOf("id", "position", "removed", "section_type", "title", "featured", "item_limit", "config", "is_user_added", "user_section_type", "user_config", "user_title")
    private fun JSONObject.items() = (optJSONArray("items") ?: JSONArray()).let { a -> List(a.length()) { a.getJSONObject(it) } }
}
