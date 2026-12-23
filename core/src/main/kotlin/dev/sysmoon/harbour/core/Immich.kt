package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Your own photos, from an Immich server at home.
 *
 * You pick what may be shown: "today" (on this day), "favourites", "album:id"
 * or "person:id". Works with Immich 2, 3 and 4.
 */
object Immich {
    const val TODAY = "today"
    const val FAVOURITES = "favourites"
    /** Every permission the key needs, and nothing that can change or delete a photo. */
    val PERMISSIONS = listOf("asset.read", "asset.view", "album.read", "person.read", "memory.read")

    private val PICK = Regex("today|favourites|(album|person):[0-9a-fA-F-]{36}")
    private val ID = Regex("[0-9a-fA-F-]{36}")
    private val LONG = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)

    fun allowed(pick: String) = PICK.matches(pick)

    /** What people paste is often the web page's address, or already ends in /api. */
    fun base(typed: String): String {
        val url = typed.trim().substringBefore('?').substringBefore('#').trimEnd('/').removeSuffix("/photos").removeSuffix("/api").trimEnd('/')
        return if (url.startsWith("http://") || url.startsWith("https://")) url else "http://$url"
    }

    /** Immich 3.2 brought a new search form, and 4 is retiring the old one. */
    fun newSearch(version: JSONObject): Boolean = version.optInt("major") > 3 || version.optInt("major") == 3 && version.optInt("minor") >= 2

    /**
     * Asks for [count] random photos for one pick. One pick at a time, because two
     * albums in one question means photos that are in both. Archived and locked
     * photos are never asked for.
     */
    fun search(pick: String, count: Int, newForm: Boolean): JSONObject {
        val id = pick.substringAfter(':')
        val ask = JSONObject().put("size", count).put("withExif", true)
        if (newForm) {
            val filter = JSONObject().put("type", JSONObject().put("eq", "IMAGE")).put("visibility", JSONObject().put("eq", "timeline"))
            when (pick.substringBefore(':')) {
                "album" -> filter.put("albumIds", JSONObject().put("any", JSONArray().put(id)))
                "person" -> filter.put("personIds", JSONObject().put("any", JSONArray().put(id)))
                else -> filter.put("isFavorite", JSONObject().put("eq", true))
            }
            return ask.put("filter", filter)
        }
        ask.put("type", "IMAGE").put("visibility", "timeline")
        return when (pick.substringBefore(':')) {
            "album" -> ask.put("albumIds", JSONArray().put(id))
            "person" -> ask.put("personIds", JSONArray().put(id))
            else -> ask.put("isFavorite", true)
        }
    }

    fun photos(assets: JSONArray): List<Scene> = List(assets.length()) { assets.getJSONObject(it) }.mapNotNull { a ->
        val id = a.optString("id")
        if (!ID.matches(id) || a.optString("type") != "IMAGE") return@mapNotNull null
        if (a.optBoolean("isTrashed") || a.optBoolean("isArchived") || a.optBoolean("isOffline")) return@mapNotNull null
        if (a.optString("visibility", "timeline") != "timeline") return@mapNotNull null
        // Too small to fill a TV: usually a sticker or a saved thumbnail.
        val longest = maxOf(a.optInt("width"), a.optInt("height"))
        if (longest in 1 until 900) return@mapNotNull null
        val exif = a.optJSONObject("exifInfo")
        val place = listOf("city", "country").mapNotNull { k -> exif?.takeIf { !it.isNull(k) }?.optString(k)?.trim()?.ifEmpty { null } }.joinToString(", ")
        Scene("immich:$id", SceneKind.OWN, place, "", taken = a.optString("localDateTime").take(10))
    }

    fun memories(list: JSONArray): List<Scene> = List(list.length()) { list.getJSONObject(it) }
        .filter { it.optString("type") == "on_this_day" }
        .flatMap { photos(it.optJSONArray("assets") ?: JSONArray()) }

    /**
     * Which photos the TV should have, up to [count]: those already [here] that nobody has [seen], then others nobody has
     * seen, then the ones seen longest ago. So the ones that have had their turn make way, and a big album is gone right through.
     */
    fun draw(picks: List<List<Scene>>, count: Int, here: Set<String>, seen: Map<String, Int>): List<Scene> =
        mix(picks.map { list -> list.sortedBy { s -> seen[s.key]?.plus(2) ?: if (s.key in here) 0 else 1 } }, count)

    /** A fair share from each pick, without repeats, up to [count]. */
    fun mix(picks: List<List<Scene>>, count: Int): List<Scene> {
        val out = LinkedHashMap<String, Scene>()
        for (i in 0 until (picks.maxOfOrNull { it.size } ?: 0)) for (list in picks) {
            val scene = list.getOrNull(i) ?: continue
            if (out.size < count) out.putIfAbsent(scene.key, scene)
        }
        return out.values.toList()
    }

    /** The screen-sized copy Immich already keeps, never the original. */
    fun picture(base: String, scene: Scene) = "$base/api/assets/${scene.url.removePrefix("immich:")}/thumbnail?size=preview"

    /** Immich 4 can be set to make JPEG XL copies, which Android can't open. */
    fun isJpegXl(head: ByteArray): Boolean = head.size >= 2 && head[0] == 0xFF.toByte() && head[1] == 0x0A.toByte() ||
        head.size >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "JXL "

    /** The two lines beside a photo on [today]: when, and where. */
    fun caption(scene: Scene, today: LocalDate): Pair<String, String> {
        val taken = runCatching { LocalDate.parse(scene.taken) }.getOrNull()
        val date = taken?.format(LONG).orEmpty()
        val years = if (taken != null && taken.month == today.month && taken.dayOfMonth == today.dayOfMonth) today.year - taken.year else 0
        return when {
            years == 1 -> "A year ago today" to scene.title.ifEmpty { date }
            years > 1 -> "$years years ago today" to scene.title.ifEmpty { date }
            scene.title.isEmpty() -> date to ""
            else -> scene.title to date
        }
    }
}

/** Where a photo goes on a screen it wasn't shaped for. */
data class Fit(val width: Int, val height: Int, val x: Int, val y: Int, val fills: Boolean) {
    companion object {
        /**
         * Photos near the screen's shape fill it, losing more from the bottom than
         * the top, because that is where the heads are. Upright photos are shown
         * whole on the right, leaving the left for the clock. Panoramas are shown
         * whole across the middle.
         */
        fun of(w: Int, h: Int, screenW: Int, screenH: Int): Fit {
            val shape = w / h.toFloat()
            if (shape in 1.2f..2.4f) {
                val s = maxOf(screenW / w.toFloat(), screenH / h.toFloat())
                val tw = maxOf(screenW, Math.round(w * s))
                val th = maxOf(screenH, Math.round(h * s))
                return Fit(tw, th, -(tw - screenW) / 2, -((th - screenH) * .3f).toInt(), true)
            }
            val s = minOf(screenW / w.toFloat(), screenH / h.toFloat())
            val tw = Math.round(w * s).coerceIn(1, screenW)
            val th = Math.round(h * s).coerceIn(1, screenH)
            return Fit(tw, th, if (shape < 1.2f) screenW - tw else 0, (screenH - th) / 2, false)
        }
    }
}

/** Softens a tiny copy of a photo to go behind it. Three box passes look like a lens blur. */
object Blur {
    fun soften(pixels: IntArray, w: Int, h: Int, radius: Int, light: Float) {
        val other = IntArray(pixels.size)
        repeat(3) {
            pass(pixels, other, w, h, radius)
            pass(other, pixels, h, w, radius)
        }
        for (i in pixels.indices) {
            val p = pixels[i]
            fun dim(shift: Int) = ((p shr shift and 0xFF) * light).toInt() shl shift
            pixels[i] = 0xFF000000.toInt() or dim(16) or dim(8) or dim(0)
        }
    }

    /** Stronger colours, the way thick glass has them. */
    fun enrich(pixels: IntArray, by: Float) {
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
            val grey = .3f * r + .59f * g + .11f * b
            fun more(v: Int) = (grey + (v - grey) * by).toInt().coerceIn(0, 255)
            pixels[i] = 0xFF000000.toInt() or (more(r) shl 16) or (more(g) shl 8) or more(b)
        }
    }

    /** Averages along rows and writes the result turned on its side, so two passes cover both directions. */
    private fun pass(from: IntArray, to: IntArray, w: Int, h: Int, radius: Int) {
        val size = radius * 2 + 1
        for (y in 0 until h) {
            var r = 0; var g = 0; var b = 0
            fun at(x: Int) = from[y * w + x.coerceIn(0, w - 1)]
            for (x in -radius..radius) { val p = at(x); r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF }
            for (x in 0 until w) {
                to[x * h + y] = (r / size shl 16) or (g / size shl 8) or (b / size)
                val out = at(x - radius); val next = at(x + radius + 1)
                r += (next shr 16 and 0xFF) - (out shr 16 and 0xFF)
                g += (next shr 8 and 0xFF) - (out shr 8 and 0xFF)
                b += (next and 0xFF) - (out and 0xFF)
            }
        }
    }
}
