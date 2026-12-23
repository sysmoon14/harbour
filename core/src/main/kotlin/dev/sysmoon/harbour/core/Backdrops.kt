package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Random

/** OWN photos are the household's, and only ever appear on the resting screen. */
enum class SceneKind(val ending: String) { PHOTO(".img"), AERIAL(".mp4"), OWN(".own") }

/** One background, with the credit its licence asks for. */
data class Scene(
    val url: String,
    val kind: SceneKind,
    val title: String,
    val credit: String,
    /** The day it was taken, as 2019-08-14, when that is worth saying. */
    val taken: String = "",
) {
    /** File name on disk; stable for a URL. */
    val key: String = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(20) + kind.ending

    fun toJson(): JSONObject = JSONObject().put("url", url).put("kind", kind.name).put("title", title).put("credit", credit).put("taken", taken)

    companion object {
        fun of(o: JSONObject) = Scene(o.getString("url"), SceneKind.valueOf(o.getString("kind")), o.getString("title"), o.getString("credit"), o.optString("taken"))
        fun list(json: String): List<Scene> = JSONArray(json).let { a -> List(a.length()) { of(a.getJSONObject(it)) } }
        fun json(scenes: List<Scene>): String = JSONArray().apply { scenes.forEach { put(it.toJson()) } }.toString()
    }
}

/** Featured pictures on Wikimedia Commons: free to use with credit, and no key needed. */
object Commons {
    private val TAG = Regex("<[^>]+>")
    private val SPACE = Regex("\\s+")

    /**
     * Fifty of Commons' featured landscapes from a random place in the alphabet,
     * sized for a TV, with their credits.
     */
    fun query(from: Char): String = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=categorymembers" +
        "&gcmtitle=Category%3AFeatured_pictures_of_landscapes&gcmtype=file&gcmlimit=50&gcmsort=sortkey&gcmstartsortkeyprefix=$from" +
        "&prop=imageinfo&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiurlwidth=1920&iiextmetadatafilter=Artist%7CLicenseShortName%7CObjectName"

    /**
     * Pictures shaped roughly like a TV and big enough for one. Twice as wide as
     * tall is left out on purpose: those are 360 degree views, which look warped flat.
     */
    fun parse(json: String): List<Scene> {
        val pages = JSONObject(json).optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        return pages.keys().asSequence().mapNotNull { id ->
            val page = pages.getJSONObject(id)
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val w = info.optInt("width")
            val h = info.optInt("height")
            if (h == 0 || w < 1920 || w.toFloat() / h !in 1.3f..1.95f) return@mapNotNull null
            if (info.optString("mime") != "image/jpeg") return@mapNotNull null
            val url = info.optString("thumburl").ifEmpty { return@mapNotNull null }
            val meta = info.optJSONObject("extmetadata")
            fun field(name: String) = meta?.optJSONObject(name)?.optString("value").orEmpty().plain()
            val title = field("ObjectName").ifEmpty { page.optString("title").removePrefix("File:").substringBeforeLast('.') }
            val credit = listOf(field("Artist").take(60), field("LicenseShortName"), "Wikimedia Commons").filter { it.isNotEmpty() }
            Scene(url, SceneKind.PHOTO, title.take(80), credit.joinToString(", "))
        }.toList()
    }

    private fun String.plain() = replace(TAG, " ").replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"")
        .replace("&nbsp;", " ").replace(SPACE, " ").trim()
}

/** Drone clips their makers gave to the Aerial project, 1080p, read from its public lists. */
object Aerials {
    fun parse(json: String, by: String): List<Scene> {
        val assets = JSONObject(json).optJSONArray("assets") ?: return emptyList()
        return List(assets.length()) { assets.getJSONObject(it) }.mapNotNull { a ->
            val url = a.optString("url-1080-H264")
            if (!url.startsWith("https://")) return@mapNotNull null
            val title = listOf(a.optString("title"), a.optString("accessibilityLabel")).filter { it.isNotEmpty() }.distinct()
            Scene(url, SceneKind.AERIAL, title.joinToString(", "), by)
        }
    }
}

/** Which background comes next: everything once in a random order before any repeats. Safe from any thread. */
class Rotation(private val random: Random) {
    private val bag = ArrayDeque<String>()
    private var last: String? = null

    @Synchronized fun next(ready: List<Scene>, kind: SceneKind?): Scene? {
        val pool = ready.filter { kind == null || it.kind == kind }.associateBy { it.key }
        if (pool.isEmpty()) return null
        bag.firstOrNull { it in pool && it != last }?.let { hit ->
            bag.remove(hit)
            last = hit
            return pool[hit]
        }
        bag.removeAll { it in pool }
        bag.addAll(pool.keys.shuffled(random))
        if (pool.size > 1 && bag.first { it in pool } == last) last?.let { bag.remove(it); bag.addLast(it) }
        val pick = bag.first { it in pool }
        bag.remove(pick)
        last = pick
        return pool[pick]
    }
}

/** What has been shown, so that someone flipping through the photos can go back to one. */
class Trail<T>(private val most: Int = 60) {
    private val shown = ArrayList<T>()
    private var at = -1

    /** This one is up now, after all the rest. */
    @Synchronized fun put(one: T) { shown.remove(one); shown += one; if (shown.size > most) shown.removeAt(0); at = shown.lastIndex }

    /**
     * The one [by] along from what is up: -1 for the one before, 0 for the same again. Past either end it is a [fresh]
     * one, and those no longer [here] are passed over. Null if there is nothing to show.
     */
    @Synchronized fun step(by: Int, here: (T) -> Boolean, fresh: () -> T?): T? {
        val up = shown.getOrNull(at)
        shown.removeAll { it != up && !here(it) }
        at = shown.indexOf(up)
        val to = at + by
        if (to in shown.indices && here(shown[to])) { at = to; return shown[to] }
        val new = fresh() ?: return null
        shown.remove(new)
        if (by < 0) shown.add(0, new) else shown += new
        if (shown.size > most) shown.removeAt(if (by < 0) shown.lastIndex else 0)
        at = shown.indexOf(new)
        return new
    }
}

data class Kept(val key: String, val bytes: Long, val savedAt: Long)

/** Keeps the background store inside its share of the TV's storage. */
object Shelf {
    const val MAX_BYTES = 700L * 1024 * 1024

    /** A tenth of what is free, counting what the store already uses, up to [MAX_BYTES]. */
    fun budget(freeBytes: Long, usedBytes: Long): Long = ((freeBytes + usedBytes) / 10).coerceAtMost(MAX_BYTES)

    /** Oldest first, never the one on screen. */
    fun evict(kept: List<Kept>, budget: Long, onScreen: String?): List<Kept> {
        var total = kept.sumOf { it.bytes }
        return kept.sortedBy { it.savedAt }.filter {
            if (total <= budget || it.key == onScreen) false else { total -= it.bytes; true }
        }
    }
}

/**
 * A slow move across a photo, too slow to see happen: it grows or shrinks by [by] over [ms], towards or away from a point
 * [x], [y] in it, each from 0 to 1. As the point stays where it is, the photo always reaches every edge of the screen.
 */
class Drift(private val began: Long, private val ms: Long, private val by: Float, val x: Float, val y: Float, private val inward: Boolean) {
    fun moving(now: Long) = now - began < ms
    /** How big it is at [now], where 1 just fills the screen. */
    fun size(now: Long): Float = ((now - began) / ms.toFloat()).coerceIn(0f, 1f).let { 1f + by * if (inward) it else 1f - it }

    /** The same, having stood still for [ms]. */
    fun held(ms: Long) = Drift(began + ms, this.ms, by, x, y, inward)

    /** Another, going the other way from this one and somewhere else. Heads are near the top, so it never makes for the bottom. */
    fun next(now: Long, ms: Long, by: Float, random: Random) = of(now, ms, by, random, !inward, x)

    companion object {
        fun of(now: Long, ms: Long, by: Float, random: Random, inward: Boolean = true, not: Float = -1f): Drift {
            val x = listOf(.2f, .5f, .8f).filter { it != not }.let { it[random.nextInt(it.size)] }
            return Drift(now, ms, by, x, .25f + .25f * random.nextFloat(), inward)
        }
    }
}
