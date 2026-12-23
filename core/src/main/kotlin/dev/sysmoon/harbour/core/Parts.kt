package dev.sysmoon.harbour.core

import org.json.JSONObject

/** A part of a film to go straight to. [name] is empty when nobody has given it one, and [picture] when it has to be cut from the [Previews]. */
data class Part(val name: String, val start: Double, val end: Double, val picture: String = "") {
    /** Where in the film its picture comes from. The very start is often still black. */
    val glimpse get() = start + minOf(10.0, (end - start) / 4)
}

/**
 * The parts a film is offered in. A disc's own chapters when they are any good. Half of all films have none,
 * or only one for the credits, and those are cut into even lengths instead: with pictures, that does just as well.
 */
object Parts {
    /** [credits] is where they start, or 0. Empty when there is nothing worth choosing between. */
    fun of(chapters: List<Part>, length: Double, credits: Double, previews: Boolean): List<Part> {
        val known = chapters.filter { it.start >= 0 && (length <= 0 || it.start < length - 5) }.sortedBy { it.start }.distinctBy { it.start.toLong() }
        val named = known.count { it.name.isNotEmpty() } > known.size / 2
        val each = if (known.isEmpty()) 0.0 else length / known.size
        val gap = known.zipWithNext { a, b -> b.start - a.start }.maxOrNull() ?: 0.0
        val good = known.size >= 5 && gap <= 25 * 60 && each <= (if (named) 15 else 9) * 60
        return when {
            good && named -> closed(known, length)
            good -> closed(apart(known, maxOf(150.0, length / 40).coerceAtMost(length / 5)), length)
            previews && length >= 120 -> even(length, credits)
            known.size > 1 -> closed(known, length)
            else -> emptyList()
        }
    }

    /** Which one [place] is in. */
    fun at(parts: List<Part>, place: Double): Int = parts.indexOfLast { it.start <= place + 1 }.coerceAtLeast(0)

    private fun closed(l: List<Part>, length: Double) = l.mapIndexed { i, s -> s.copy(end = l.getOrNull(i + 1)?.start ?: maxOf(length, s.start + 1)) }

    /** Some have one a minute, which is a lot to go through. */
    private fun apart(l: List<Part>, least: Double) = l.fold(emptyList<Part>()) { kept, s -> if (kept.isEmpty() || s.start - kept.last().start >= least) kept + s else kept }

    private fun even(length: Double, credits: Double): List<Part> {
        val step = STEPS.firstOrNull { it >= length / 20 } ?: STEPS.last()
        val end = if (credits > length / 2 && credits < length) credits else length
        // A last little bit isn't worth a picture of its own.
        val n = maxOf(1, ((end - step / 3) / step).toInt() + 1)
        return List(n) { Part("", it * step, if (it == n - 1) length else (it + 1) * step) }.takeIf { n > 1 }.orEmpty()
    }
    private val STEPS = listOf(60.0, 120.0, 180.0, 240.0, 300.0)

    /** What a file calls a chapter, without what a computer put there. */
    fun name(given: String): String {
        val s = given.trim().replace(TONGUE, "").replace(NUMBER, "").trim()
        return if (PLAIN.matches(s)) "" else s
    }
    private val TONGUE = Regex("^[a-z]{2,3}:")
    private val NUMBER = Regex("^\\d{1,3}\\s*[.)\\-:]\\s+")
    private val PLAIN = Regex("(?i)(chapter|chapitre|kapitel|cap[ií]tulo|scene|part)?[\\s#._-]*[\\d:.,]*")
}

/** Something in a film that people often skip. */
data class Mark(val kind: Kind, val start: Double, val end: Double) {
    enum class Kind { RECAP, INTRO, CREDITS, PREVIEW }
}

/** What someone has told Silo to do about them. */
class Skips(private val intro: String = "ask", private val recap: Boolean = false, private val credits: Boolean = false) {
    fun byItself(k: Mark.Kind) = when (k) { Mark.Kind.INTRO -> intro == "always"; Mark.Kind.RECAP -> recap; Mark.Kind.CREDITS -> credits; else -> false }
    fun offers(k: Mark.Kind) = k != Mark.Kind.INTRO || intro != "never"

    companion object {
        const val ASK = "/settings/values/effective?keys=playback.intro_skip_mode&keys=playback.auto_skip_recap&keys=playback.auto_skip_credits"
        fun of(o: JSONObject): Skips {
            val a = o.optJSONArray("items")
            val said = List(a?.length() ?: 0) { a!!.getJSONObject(it) }.associate { it.optString("key") to it.optString("value") }
            return Skips(said["playback.intro_skip_mode"] ?: "ask", said["playback.auto_skip_recap"] == "true", said["playback.auto_skip_credits"] == "true")
        }
    }
}

/** Little pictures of the whole film, many to a sheet, for seeing where a skip would land. */
class Previews(private val every: Double, val w: Int, val h: Int, private val across: Int, private val down: Int, private val count: Int, val sheets: List<String>) {
    /** One picture: [n] is its place in the film, and the rest is where to cut it from. */
    data class Spot(val n: Int, val sheet: Int, val x: Int, val y: Int)

    fun at(seconds: Double): Spot? {
        if (count <= 0) return null
        val n = (seconds / every).toInt().coerceIn(0, count - 1)
        val sheet = n / (across * down)
        val k = n % (across * down)
        return if (sheet < sheets.size) Spot(n, sheet, k % across * w, k / across * h) else null
    }

    companion object {
        fun of(o: JSONObject, base: String): Previews? {
            val a = o.optJSONArray("sheets") ?: return null
            val p = Previews(o.optDouble("interval_ms", 0.0) / 1000, o.optInt("thumbnail_width"), o.optInt("thumbnail_height"), o.optInt("tile_columns"), o.optInt("tile_rows"), o.optInt("thumbnail_count"),
                List(a.length()) { a.getJSONObject(it) }.sortedBy { it.optInt("index") }.map { Plan.address(base, it.getString("url")) })
            return p.takeIf { it.every > 0 && it.w > 0 && it.h > 0 && it.across > 0 && it.down > 0 && it.sheets.isNotEmpty() }
        }
    }
}
