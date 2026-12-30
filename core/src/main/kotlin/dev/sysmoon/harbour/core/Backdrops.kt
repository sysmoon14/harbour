package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos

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

/**
 * Which background comes next: any that hasn't been shown yet, and once they all have, one of those shown longest ago. So
 * nothing comes round again before nearly all the rest, yet a small album doesn't play in the same order for ever.
 *
 * What has been shown is kept in [file], and [write] does the writing, so stopping, starting and
 * even a restart carry on from there. Safe from any thread.
 */
class Rotation(private val random: Random, private val file: File? = null, private val write: (() -> Unit) -> Unit = { it() }) {
    /** Longest ago first. */
    private var shown: LinkedHashSet<String>? = null

    private fun shown() = shown ?: LinkedHashSet<String>().also { all ->
        val lines = runCatching { file?.readLines() }.getOrNull().orEmpty().filter { it.isNotEmpty() }
        for (key in lines) { all.remove(key); all += key }
        while (all.size > MOST) all.remove(all.first())
        shown = all
        if (lines.size > all.size + SLACK) save(all)
    }

    @Synchronized fun next(ready: List<Scene>, kind: SceneKind?): Scene? {
        val pool = ready.filter { kind == null || it.kind == kind }.associateBy { it.key }
        if (pool.isEmpty()) return null
        val shown = shown()
        val new = pool.keys.filter { it !in shown }.ifEmpty { shown.filter { it in pool }.let { it.take(maxOf(it.size / 10, if (it.size > 2) 2 else 1)) } }
        val pick = new[random.nextInt(new.size)]
        shown.remove(pick)
        shown += pick
        write { runCatching { file?.appendText(pick + "\n") } }
        return pool[pick]
    }

    /** Everything that has been shown, with how recently: the higher the later. */
    @Synchronized fun seen(): Map<String, Int> = shown().withIndex().associate { (n, key) -> key to n }

    /** As if none of this kind had ever been here. */
    @Synchronized fun forget(kind: SceneKind) { val all = shown(); if (all.removeAll { it.endsWith(kind.ending) }) save(all) }

    private fun save(all: Collection<String>) { val text = all.joinToString("") { it + "\n" }; write { runCatching { file?.writeText(text) } } }

    private companion object {
        /** Enough for a big album. Each is a line of 25 letters. */
        const val MOST = 10_000
        const val SLACK = 2_000
    }
}

/**
 * Pictures of one person, taking turns. What's on keeps the one it has until it's [turn]ed, and whatever is on next has the one after,
 * so that two songs in a row by the same person don't look alike. Any that are lost are passed over.
 */
class Gallery(private val all: List<String>) {
    private var up: String? = null
    private var whose = ""

    /** The one for [what]. Null when there are none left. */
    fun at(what: String, lost: (String) -> Boolean = { false }): String? {
        if (what != whose || up?.let(lost) != false) { up = next(lost); whose = what }
        return up
    }
    /** The one after that, which is the same one when there's no other. */
    fun next(lost: (String) -> Boolean = { false }): String? = all.indexOf(up).let { i -> (1..all.size).map { all[(i + it).mod(all.size)] }.firstOrNull { !lost(it) } }
    /** On to the next. False when there's no other. */
    fun turn(lost: (String) -> Boolean = { false }): Boolean = next(lost).let { n -> if (n == null || n == up) false else { up = n; true } }
    /** Always the same one for [what], however often it's asked. */
    fun of(what: String, lost: (String) -> Boolean = { false }): String? = all.filterNot(lost).let { l -> if (l.isEmpty()) null else l[what.hashCode().mod(l.size)] }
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

    /** Which have to go to leave at most [most], taking up at most [bytes]: first any no longer [wanted], then the oldest. */
    fun trim(kept: List<Kept>, most: Int, bytes: Long, wanted: Set<String>): List<Kept> {
        var count = kept.size
        var total = kept.sumOf { it.bytes }
        return kept.sortedWith(compareBy({ it.key in wanted }, { it.savedAt })).takeWhile { (count > most || total > bytes).also { go -> if (go) { count--; total -= it.bytes } } }
    }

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
class Drift(private val began: Long, private val ms: Long, private val by: Float, val x: Float, val y: Float, private val inward: Boolean, private val sway: Boolean = false) {
    fun moving(now: Long) = sway || now - began < ms
    /** How big it is at [now], where 1 just fills the screen. */
    fun size(now: Long): Float = if (sway) 1f + by * (.5f - .5f * cos(PI * ((now - began).coerceAtLeast(0) % (2 * ms)) / ms).toFloat())
        else ((now - began) / ms.toFloat()).coerceIn(0f, 1f).let { 1f + by * if (inward) it else 1f - it }

    /** The same, having stood still for [ms]. */
    fun held(ms: Long) = Drift(began + ms, this.ms, by, x, y, inward, sway)

    /** Another, going the other way from this one and somewhere else. Heads are near the top, so it never makes for the bottom. */
    fun next(now: Long, ms: Long, by: Float, random: Random) = of(now, ms, by, random, !inward, x)

    companion object {
        fun of(now: Long, ms: Long, by: Float, random: Random, inward: Boolean = true, not: Float = -1f): Drift {
            val x = listOf(.2f, .5f, .8f).filter { it != not }.let { it[random.nextInt(it.size)] }
            return Drift(now, ms, by, x, .25f + .25f * random.nextFloat(), inward)
        }

        /** In for [ms] and out again for as long, over and over, for a picture that may be up for any length of time. */
        fun sway(now: Long, ms: Long, by: Float, random: Random, not: Float = -1f) = of(now, ms, by, random, not = not).let { Drift(now, ms, by, it.x, it.y, true, sway = true) }
    }
}
