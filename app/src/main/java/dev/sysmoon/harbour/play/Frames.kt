package dev.sysmoon.harbour.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import dev.sysmoon.harbour.core.Part
import dev.sysmoon.harbour.core.Previews
import dev.sysmoon.harbour.core.Veil
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.link.Net
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Little pictures out of the film, for its parts and for seeing where a skip would land. Asked for on the main
 * thread, which never waits: null means it's coming, and [landed] says when it has. One quiet thread fetches
 * them, newest wanted first, and nothing at all is fetched until the film itself is well under way. Faces and
 * posters aren't from the film, and come [at] once, a few at a time.
 */
class Frames(private val dir: File, private val landed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val queue = object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = offerFirst(e) }
    private val hand = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, queue) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 6); r.run() }, "film pictures") }.apply { prestartAllCoreThreads() }

    // Faces and posters. Someone is looking at where they go, so they wait neither for the film's pictures nor for each other.
    private val line = LinkedBlockingQueue<Runnable>()
    private val hands = ThreadPoolExecutor(HANDS, HANDS, 20, TimeUnit.SECONDS, line) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 6); r.run() }, "posters") }.apply { allowCoreThreadTimeOut(true) }
    private val next = ArrayList<Runnable>()
    /** Everything one drawing of the screen asked for, which has the most wanted last, and before whatever is left of the one before. */
    private val send = Runnable {
        val old = ArrayList<Runnable>().also { line.drainTo(it) }
        next.asReversed().forEach(hands::execute)
        next.clear()
        old.forEach(hands::execute)
    }
    private var coming = 0
    private var came = 0
    private var began = 0L
    private var first = 0L
    private var knocked = 0L

    private val kept = LruCache<String, Bitmap>(64)
    private val asked = HashSet<String>()
    private val failed = HashSet<String>()

    /** Each film. What was asked for an older one is let go. */
    @Volatile private var turn = 0
    private var source: (() -> Previews?)? = null
    private var previews: Previews? = null
    private var fetching = false
    private var later: (() -> Unit)? = null
    /** How often the list has had to be asked for: the addresses in it only last so long. */
    private var tries = 0

    // The place being skipped over right now. Only the latest matters, so holding the button never builds a queue.
    @Volatile private var wanted = emptyList<Previews.Spot>()
    private var cutting = false
    private var last: Bitmap? = null

    // On the worker.
    private var open: Sheet? = null

    /** Main thread. [source] asks Silo for the list, on the worker, once it's wanted. Null if there isn't one. */
    fun begin(source: (() -> Previews?)?) {
        end()
        this.source = source
        tries = 0
    }

    fun end() {
        turn++
        source = null
        previews = null
        fetching = false
        later = null
        wanted = emptyList()
        last = null
        cutting = false
        queue.clear()
        line.clear()
        next.clear()
        coming = 0
        asked.clear()
        failed.clear()
        kept.evictAll()
    }

    /** Throws out the oldest, for somewhere that's never closed. */
    fun tidy() { if (!hand.isShutdown) hand.execute { prune() } }

    /** Lets go of what's in memory. It's all still here to be read back. */
    fun trim() = kept.evictAll()

    fun close() {
        end()
        hand.execute { shut(); prune() }
        hand.shutdown()
        hands.shutdown()
    }

    /** Has the pictures for [parts], and for skipping about near [place], here before anyone asks. */
    fun ready(place: Double, parts: List<Part>) {
        if (source != null && list() == null) { later = { ready(place, parts) }; return }
        parts.asReversed().forEach(::of)
        val p = previews ?: return
        val mine = turn
        val here = p.at(place)?.sheet ?: return
        for (s in listOf(here, here + 1)) p.sheets.getOrNull(s)?.let { url -> queue.offerLast(Runnable { if (mine == turn) runCatching { save(url) } }) }
    }

    /** How far apart these pictures are, or 0 if that isn't known yet. */
    val every get() = previews?.every ?: 0.0

    /** The film at each of [places], and null for any on their way. The middle one is where a skip would land: the last there was does for it meanwhile, as it changes too fast to flash. */
    fun round(places: List<Double?>): List<Bitmap?> {
        val p = list() ?: return List(places.size) { null }
        val spots = places.map { it?.let(p::at) }
        val middle = spots.size / 2
        val all = spots.mapTo(ArrayList()) { s -> s?.let { kept.get("p${it.n}") } }
        val missing = spots.indices.sortedBy { abs(it - middle) }.mapNotNull { i -> spots[i].takeIf { all[i] == null } }.distinct()
        if (missing.isNotEmpty() && missing != wanted) { wanted = missing; if (!cutting) cut() }
        all[middle]?.let { last = it }
        all[middle] = last
        return all
    }

    /** A new skip begins, somewhere else in the film. */
    fun forget() { last = null }

    private fun cut() {
        val p = previews ?: return
        val mine = turn
        cutting = true
        hand.execute {
            // Chosen now and not when this was asked for, as they may have gone on since.
            val spot = wanted.firstOrNull { kept.get("p${it.n}") == null }
            val b = if (spot == null || mine != turn) null else runCatching { piece(p, spot) }.onFailure { trouble(it, mine) }.getOrNull()
            // The next one along is where they'll be in a moment.
            if (spot != null && b != null) p.sheets.getOrNull(spot.sheet + 1)?.let { url -> queue.offerLast(Runnable { if (mine == turn) runCatching { save(url) } }) }
            main.post {
                if (mine != turn) return@post
                cutting = false
                if (b == null || spot == null) { wanted = emptyList(); return@post }
                kept.put("p${spot.n}", b)
                landed()
                cut()
            }
        }
    }

    /** The picture for [part]: its own, or one cut from the film. */
    fun of(part: Part): Bitmap? {
        if (hand.isShutdown) return null
        if (part.picture.isNotEmpty()) return fetch(part.picture.substringBefore('?'), hand::execute, ::trouble) { whole(part.picture) }
        val p = list() ?: return null
        val spot = p.at(part.glimpse) ?: return null
        return fetch("p${spot.n}", hand::execute, ::trouble) { piece(p, spot) }
    }

    /** A picture that isn't from the film. One that can't be had says nothing about those that are. */
    fun at(url: String): Bitmap? = if (hands.isShutdown) null else fetch(url.substringBefore('?'), ::soon, { e, _ -> Log.w("Harbour", "A picture: ${e.message}") }, ::here) { whole(url) }

    private fun soon(r: Runnable) {
        if (coming++ == 0) { began = SystemClock.elapsedRealtime(); came = 0 }
        if (next.isEmpty()) main.post(send)
        next += r
    }

    private fun here() {
        val now = SystemClock.elapsedRealtime() - began
        if (came++ == 0) first = now
        if (--coming == 0) Log.i("Harbour", "Pictures: $came, the first after $first ms and the last after $now ms")
    }

    /**
     * Something from [url] will be wanted in a moment, so there's a way there by then. The first time that can
     * take longer than the picture does.
     */
    fun near(url: String) {
        val now = SystemClock.elapsedRealtime()
        if (hands.isShutdown || knocked > 0 && now - knocked < 60_000) return
        knocked = now
        hands.execute { runCatching { Net.knock(url) }.onFailure { Log.w("Harbour", "Nobody at ${url.substringAfter("//").substringBefore('/')}: ${it.message}") } }
    }

    /** The file of a picture that isn't from the film, once there's nothing else to fetch. [then] is told on the worker, and not at all if it can't be had. */
    fun file(url: String, then: (File) -> Unit) {
        val mine = turn
        queue.offerLast(Runnable { if (mine == turn) runCatching { save(url) }.onSuccess(then).onFailure { Log.w("Harbour", "A picture: ${it.message}") } })
    }

    /** The film at each of [places], as JPEGs, or none if there aren't any pictures of it here. [then] is told on the worker. */
    fun cuts(places: List<Double>, then: (List<ByteArray>) -> Unit) {
        val p = list()
        val mine = turn
        if (p == null || hand.isShutdown) return
        hand.execute { if (mine == turn) then(places.mapNotNull(p::at).distinct().mapNotNull { s -> runCatching { Lookout.jpeg(cut(p, s)) }.onFailure { trouble(it, mine) }.getOrNull() }) }
    }

    /** It isn't coming. */
    fun missing(url: String) = url.substringBefore('?') in failed

    private fun whole(url: String): Bitmap = Veil.under(url)?.let { blur(save(it)) } ?: ImageDecoder.decodeBitmap(ImageDecoder.createSource(save(url))) { d, i, _ -> if (i.size.width > WIDE) d.setTargetSize(WIDE, maxOf(1, i.size.height * WIDE / i.size.width)) }

    /** So far out of focus that there's only its colours to go by. It's made small, as nothing in it is sharp enough to need more. */
    private fun blur(file: File): Bitmap {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSize(VEIL, maxOf(1, i.size.height * VEIL / i.size.width)) }
        val a = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val on = IntArray(a.size)
        repeat(3) { smear(a, on, b.width, b.height); smear(on, a, b.height, b.width) }
        return Bitmap.createBitmap(a, b.width, b.height, Bitmap.Config.ARGB_8888)
    }

    /** Each point of [a] becomes the average of those to its left and right, and it's all put into [out] on its side, so that doing it twice does up and down as well. */
    private fun smear(a: IntArray, out: IntArray, w: Int, h: Int) {
        val n = 2 * SMEAR + 1
        for (y in 0 until h) {
            var r = 0; var g = 0; var b = 0
            fun add(x: Int, by: Int) { val p = a[y * w + x.coerceIn(0, w - 1)]; r += by * (p shr 16 and 255); g += by * (p shr 8 and 255); b += by * (p and 255) }
            for (x in -SMEAR..SMEAR) add(x, 1)
            for (x in 0 until w) {
                out[x * h + y] = 255 shl 24 or (r / n shl 16) or (g / n shl 8) or b / n
                add(x + SMEAR + 1, 1); add(x - SMEAR, -1)
            }
        }
    }

    private fun fetch(key: String, by: (Runnable) -> Unit, wrong: (Throwable, Int) -> Unit, done: () -> Unit = {}, make: () -> Bitmap): Bitmap? {
        kept.get(key)?.let { return it }
        if (key in failed || !asked.add(key)) return null
        val mine = turn
        by(Runnable {
            if (mine != turn) return@Runnable
            val b = runCatching(make).onFailure { wrong(it, mine) }.getOrNull()
            main.post {
                if (mine != turn) return@post
                asked -= key
                if (b != null) kept.put(key, b) else failed += key
                done()
                landed()
            }
        })
        return null
    }

    /** Asks for the list the first time it's wanted. */
    private fun list(): Previews? {
        previews?.let { return it }
        val s = source ?: return null
        if (fetching || tries >= 3) return null
        fetching = true
        tries++
        val mine = turn
        hand.execute {
            val told = runCatching(s).onFailure { Log.w("Harbour", "Film pictures: ${it.message}") }
            val p = told.getOrNull()
            main.post {
                if (mine != turn) return@post
                fetching = false
                previews = p
                // An answer, and it's that there aren't any.
                if (p == null && told.isSuccess) source = null
                if (p != null) { landed(); later?.invoke() }
                later = null
            }
        }
        return null
    }

    /** The addresses are signed, and run out if a film is left paused for long enough. */
    private fun trouble(e: Throwable, mine: Int) {
        Log.w("Harbour", "Film pictures: ${e.message}")
        if (e is HttpFailure && e.code in 400..499) main.post { if (mine == turn) { previews = null; failed.clear() } }
    }

    /** Graphics memory draws fastest, and doesn't count against the film's. */
    private fun piece(p: Previews, s: Previews.Spot): Bitmap = cut(p, s).let { it.copy(Bitmap.Config.HARDWARE, false) ?: it }

    private fun cut(p: Previews, s: Previews.Spot): Bitmap {
        val file = save(p.sheets[s.sheet])
        val sheet = open?.takeIf { it.file == file } ?: run { shut(); unfold(file).also { open = it } }
        return sheet.cut(Rect(s.x, s.y, s.x + p.w, s.y + p.h))
    }

    private fun shut() { open?.shut?.invoke(); open = null }

    private fun save(url: String): File {
        val name = name(url)
        val file = File(dir, name)
        // A face can be wanted to look at and to learn at the same time.
        if (!file.exists()) synchronized(saving.getOrPut(name) { Any() }) {
            dir.mkdirs()
            if (!file.exists() && !Net.download(url, file, 8L * 1024 * 1024) { true }) error("picture unavailable")
        }
        return file
    }

    private val saving = ConcurrentHashMap<String, Any>()

    /** Enough for the last few films, so going back to one has its pictures at once. */
    private fun prune() { dir.listFiles()?.let { l -> if (l.size > MOST) l.sortedBy { it.lastModified() }.take(l.size - MOST * 2 / 3).forEach { it.delete() } } }

    /** A sheet of little pictures, kept open while they're being cut from it. */
    internal class Sheet(val file: File, val shut: () -> Unit = {}, val cut: (Rect) -> Bitmap)

    internal companion object {
        /** What to keep something from [url] as. The rest of an address is only leave to have it, and changes. */
        fun name(url: String) = MessageDigest.getInstance("SHA-1").digest(url.substringBefore('?').toByteArray()).joinToString("") { "%02x".format(it) }

        /** Tests have their own way: what they run on can't read part of a picture. */
        var unfold: (File) -> Sheet = { file ->
            @Suppress("DEPRECATION") val d = BitmapRegionDecoder.newInstance(file.path, false)
            Sheet(file, d::recycle) { d.decodeRegion(it, BitmapFactory.Options()) }
        }
        const val MOST = 240
        /** How many posters at a time. */
        const val HANDS = 3
        /** As large as they're ever drawn. */
        const val WIDE = 530
        /** And posters. */
        const val POSTER = 342
        /** One that's out of focus, and how far each point of it is spread. */
        private const val VEIL = 120
        private const val SMEAR = 7
    }
}
