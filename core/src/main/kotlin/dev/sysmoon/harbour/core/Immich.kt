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

/** How big to open a photo for a screen it wasn't shaped for, and where on it that goes. One to be [framed] goes in a [Frame]. */
data class Fit(val width: Int, val height: Int, val x: Int, val y: Int, val fills: Boolean, val framed: Boolean = false) {
    companion object {
        /**
         * Photos near the screen's shape fill it, losing more from the bottom than
         * the top, because that is where the heads are. Upright photos are shown
         * whole in a frame, leaving room beside it for the clock. Panoramas are
         * shown whole across the middle.
         */
        fun of(w: Int, h: Int, screenW: Int, screenH: Int): Fit {
            val shape = w / h.toFloat()
            if (shape in 1.2f..2.4f) {
                val s = maxOf(screenW / w.toFloat(), screenH / h.toFloat())
                val tw = maxOf(screenW, Math.round(w * s))
                val th = maxOf(screenH, Math.round(h * s))
                return Fit(tw, th, -(tw - screenW) / 2, -((th - screenH) * .3f).toInt(), true)
            }
            val upright = shape < 1.2f
            val most = Frame.MOST * screenH / 1080f
            val s = if (upright) most / maxOf(w, h) else screenW / w.toFloat()
            val tw = Math.round(w * s).coerceIn(1, screenW)
            val th = Math.round(h * s).coerceIn(1, screenH)
            return if (upright) Fit(tw, th, 0, 0, false, true) else Fit(tw, th, 0, (screenH - th) / 2, false)
        }
    }
}

/** A framed photo's place on a screen 1920 by 1080: clear of the edges on one side, with the clock's room on the other. */
data class Frame(val width: Float, val height: Float, val left: Boolean) {
    val x = if (left) MARGIN else 1920f - MARGIN - width
    val y = TOP + (MOST - height) / 2
    /** How far across it has to go to be out of sight by its own edge, with its shadow. */
    val away = (MARGIN + width + 220f) * if (left) -1 else 1

    companion object {
        /** The tallest and the widest it can be. Underneath there is room for when and where. */
        const val MOST = 920f
        const val TOP = 60f
        const val MARGIN = 96f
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

    /**
     * A stamp of a picture as thick glass shows it: soft, [rich]er in colour, with [by] of the glass's own [colour] in it and a little
     * light, [lift], over that. Comes back [up] times the size, or its corners would show once stretched to the screen.
     *
     * It's all done in fractions and only rounded at the end, with a speck of chance, because a smooth dark picture otherwise has
     * steps in it that can be seen across a room.
     */
    fun frost(pixels: IntArray, w: Int, h: Int, up: Int, rich: Float, colour: Int, by: Float, lift: Float): IntArray {
        val planes = Array(3) { c -> FloatArray(w * h) { (pixels[it] shr (16 - 8 * c) and 0xFF).toFloat() }.also { soft(it, w, h, 3) } }
        val (r, g, b) = planes
        for (i in r.indices) {
            val grey = .3f * r[i] + .59f * g[i] + .11f * b[i]
            for ((c, p) in planes.withIndex()) {
                val v = (grey + (p[i] - grey) * rich).coerceIn(0f, 255f) * (1f - by) + (colour shr (16 - 8 * c) and 0xFF) * by
                p[i] = v + (255f - v) * lift
            }
        }
        val out = IntArray(w * up * h * up) { 0xFF000000.toInt() }
        val chance = java.util.Random(7)
        for ((c, p) in planes.withIndex()) {
            val large = stretch(p, w, h, up)
            soft(large, w * up, h * up, 4)
            for (i in out.indices) out[i] = out[i] or ((large[i] + chance.nextFloat()).toInt().coerceIn(0, 255) shl (16 - 8 * c))
        }
        return out
    }

    private fun stretch(from: FloatArray, w: Int, h: Int, up: Int): FloatArray {
        val out = FloatArray(w * up * h * up)
        for (y in 0 until h * up) {
            val fy = ((y + .5f) / up - .5f).coerceIn(0f, h - 1f); val y0 = fy.toInt(); val y1 = minOf(y0 + 1, h - 1); val dy = fy - y0
            for (x in 0 until w * up) {
                val fx = ((x + .5f) / up - .5f).coerceIn(0f, w - 1f); val x0 = fx.toInt(); val x1 = minOf(x0 + 1, w - 1); val dx = fx - x0
                val top = from[y0 * w + x0] * (1 - dx) + from[y0 * w + x1] * dx
                val foot = from[y1 * w + x0] * (1 - dx) + from[y1 * w + x1] * dx
                out[y * w * up + x] = top * (1 - dy) + foot * dy
            }
        }
        return out
    }

    private fun soft(p: FloatArray, w: Int, h: Int, radius: Int) {
        val other = FloatArray(p.size)
        repeat(3) { along(p, other, w, h, radius); along(other, p, h, w, radius) }
    }

    /** As [pass], for one colour. */
    private fun along(from: FloatArray, to: FloatArray, w: Int, h: Int, radius: Int) {
        val each = 1f / (radius * 2 + 1)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (x in -radius..radius) sum += from[row + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                to[x * h + y] = sum * each
                sum += from[row + minOf(x + radius + 1, w - 1)] - from[row + maxOf(x - radius, 0)]
            }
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
