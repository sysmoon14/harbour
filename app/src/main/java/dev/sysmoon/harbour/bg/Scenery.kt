package dev.sysmoon.harbour.bg

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Look
import dev.sysmoon.harbour.core.Others
import dev.sysmoon.harbour.core.QuietGate
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.link.Net
import dev.sysmoon.harbour.ui.Scrim
import dev.sysmoon.harbour.ui.Shade
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Pictures for behind the cards: from the film or show the highlight is on, but never the picture on its card.
 *
 * Silo can find other pictures for most titles. The first that looks different, fills the screen and is sharp is kept at
 * the size of the screen, or the sharpest of a few, for a child already shaded to be written on. That happens once for each title, and only while nobody is
 * pressing anything. From then on it only has to be read back.
 */
class Scenery(private val dir: File, private val gate: QuietGate) {
    /** Told, on the main thread, when a title's picture has come, or there turns out not to be one. */
    var landed: (key: String) -> Unit = {}
    /** A child's are kept apart: they have navy in them. */
    @Volatile var young = false
        set(v) { field = v; synchronized(queue) { queue.clear(); seen.clear() } }
    @Volatile private var running = false
    /** Only an administrator's sign-in is told what other pictures there are. Asked again when Harbour next starts. */
    @Volatile private var refused = false
    private val queue = LinkedHashMap<String, Card>()
    private val seen = HashSet<String>()
    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var busy = false
    private var woken = 0

    /** Null for anything but a film, a show, or a game or some music there's a picture for. The card's own picture is part of it, as that is the one to avoid. A game's or some music's is the very one, as there's no other. */
    fun key(card: Card): String? = if (card.kind == CardKind.GAME || card.kind == CardKind.MUSIC) card.behind.takeIf { it.isNotEmpty() }?.let { (if (card.kind == CardKind.GAME) GAME else SONG) + it } else card.silo?.takeIf { card.kind == CardKind.TITLE }?.let { "${title(card)} ${card.art.substringBefore('?')}" }
    private fun title(card: Card) = checkNotNull(card.silo).let { it.series.ifEmpty { it.id } }

    class Found(val picture: Bitmap, val frosted: Bitmap?)

    /** On a worker. What there is for [key], [none] if there is nothing to be had, or null if that isn't known yet. */
    fun open(key: String, none: Found): Found? {
        val file = file(key, young)
        if (!file.exists()) {
            if (refused && !key.startsWith(GAME) && !key.startsWith(SONG) || key in failed || missing(key).exists()) return none
            // It may have been here and gone since, so it can be asked for again.
            synchronized(queue) { seen -= key }
            return null
        }
        return try {
            file.setLastModified(System.currentTimeMillis())
            Found(ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)), runCatching { BitmapFactory.decodeFile(glass(file).path) ?: again(file) }.getOrNull())
        } catch (e: Exception) { file.delete(); synchronized(queue) { seen -= key }; null }
    }

    /** It couldn't be fetched, and won't be tried again for now. */
    fun lost(key: String) = key in failed

    /** Where its picture is, if there is one. */
    fun kept(key: String) = file(key, young)
    /** The same, and a grown-up's copy of it, which only wants shading. */
    fun any(key: String) = listOf(file(key, young), file(key, child = false)).distinct()

    /** Glass isn't made as it was when this one was kept, so its glass is made again. */
    private fun again(file: File): Bitmap {
        File(file.path.removeSuffix("jpg") + "glass").delete()
        val small = Art.decode(file, 384, 216, hardware = false)
        return frosted(small, young).also { b -> Hub.io.execute { runCatching { save(b, glass(file)) } } }
    }
    private fun frosted(picture: Bitmap, child: Boolean) = Art.frosted(picture, if (child) Shade.NONE else Shade.DARK)

    fun start() { running = true; failed.clear(); synchronized(queue) { seen.clear() } }
    fun stop() { running = false }

    /** Main thread. Fetches what isn't here yet for [cards], the first ones first. Replaces whatever was asked for before. */
    fun want(cards: List<Card>) {
        if (!running) return
        synchronized(queue) {
            // The PC has woken, so what it couldn't be asked for before can be had now.
            if (woken != Hub.games.wakes) { woken = Hub.games.wakes; failed.removeAll { it.startsWith(GAME) }; seen.removeAll { it.startsWith(GAME) } }
            queue.clear()
            for (c in cards) key(c)?.let { if (it !in seen && !(refused && c.kind == CardKind.TITLE)) queue.putIfAbsent(it, c) }
            if (busy || queue.isEmpty()) return
            busy = true
        }
        Hub.scenery.execute(::work)
    }

    private fun work() {
        dir.listFiles { f -> !f.name.startsWith(CHOSEN) }?.forEach { it.delete() }
        while (true) {
            val (key, card) = synchronized(queue) {
                val first = queue.entries.firstOrNull()
                if (first == null || !running) { busy = false; return }
                queue.remove(first.key); seen += first.key
                first.key to first.value
            }
            if (refused && card.kind == CardKind.TITLE || key in failed) continue
            val child = young
            val file = file(key, child)
            if (file.exists() || missing(key).let { it.exists() && System.currentTimeMillis() - it.lastModified() < AGAIN_MS }) continue
            try {
                if (!(child && shaded(key, file)) && !make(card, key, file, child)) { synchronized(queue) { seen -= key }; continue }
            } catch (e: Exception) {
                if (card.kind == CardKind.TITLE && e is HttpFailure && (e.code == 401 || e.code == 403)) refused = true
                failed += key
                Log.w("Harbour", "Scenery: ${e.message}")
            } catch (e: OutOfMemoryError) {
                // Too large for this TV. The rest may not be, and without this none of them would be asked for again.
                failed += key
                Log.w("Harbour", "Scenery: no room for it")
            }
            Hub.main.post { landed(key) }
        }
    }

    /** A grown-up's copy only wants shading to do for a child. False if there isn't one. */
    private fun shaded(key: String, file: File): Boolean {
        val plain = file(key, child = false)
        if (!plain.exists() || !gate.awaitQuiet { !running }) return false
        keep(ImageDecoder.decodeBitmap(ImageDecoder.createSource(plain)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }, file, child = true)
        return true
    }

    private fun keep(from: Bitmap, file: File, child: Boolean) {
        val picture = if (child) from.copy(Bitmap.Config.ARGB_8888, true) else from
        if (child) Canvas(picture).let { c -> c.scale(picture.width / 1920f, picture.height / 1080f); Scrim.DEEP.forEach { it.draw(c) } }
        save(frosted(picture, child), glass(file))
        save(picture, file)
    }

    /** False if it was stopped part way. */
    private fun make(card: Card, key: String, file: File, child: Boolean): Boolean {
        val stop = { !running }
        if (!gate.awaitQuiet(stop)) return false
        dir.mkdirs()
        if (card.kind == CardKind.GAME) {
            val screen = Hub.app.resources.displayMetrics
            keep(Art.decode(Hub.art.file(card.behind), screen.widthPixels, screen.heightPixels, hardware = false), file, child)
            prune()
            return true
        }
        if (card.kind == CardKind.MUSIC) {
            val raw = Hub.art.file(card.behind)
            val real = BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(raw.path, this) }
            val screen = Hub.app.resources.displayMetrics
            // A cover is square and too small to fill a screen, so it's only its colours that go behind, softly.
            // It's kept at the size of the screen, so there's no need of the one that came.
            val picture = if (real.outWidth >= ROOMY && real.outWidth * 2 >= real.outHeight * 3) Art.decode(raw, screen.widthPixels, screen.heightPixels, hardware = false).also { raw.delete() }
                else Bitmap.createScaledBitmap(Art.frosted(Art.decode(raw, 16, 9, hardware = false), Shade.NONE), screen.widthPixels, screen.heightPixels, true).also { Canvas(it).drawColor(0x5C060A14) }
            keep(picture, file, child)
            prune()
            return true
        }
        val images = try { Hub.silo.others(title(card)) } catch (e: HttpFailure) { if (e.code == 404) org.json.JSONArray() else throw e }
        checkNotNull(images) { "the main profile is locked" }
        val own = if (card.art.isEmpty()) null else look(Hub.art.small(card.art, SMALL_W, SMALL_H))
        // Any that couldn't be looked at might have done, and then this isn't settled.
        var lost = 0
        var best: Bitmap? = null
        var crisp = Others.CRISP
        val likely = sequence {
            val close = ArrayList<Pair<Float, Others.Choice>>()
            for (c in Others.choices(images).take(LOOKS)) {
                if (!gate.awaitQuiet(stop)) return@sequence
                val small = preview(c.small)
                if (small == null) { lost++; continue }
                val like = if (own == null) 0f else Others.alike(own, look(small))
                if (like < Others.DIFFERENT) yield(c) else if (like < Others.SAME) close += like to c
            }
            if (best == null) yieldAll(close.sortedBy { it.first }.map { it.second })
        }
        for (c in likely.take(TRIES)) {
            val found = try { fetch(c.big, stop) } catch (e: IOException) { if ((e as? HttpFailure)?.code != 404) lost++; null } ?: continue
            val its = crispness(found)
            if (its >= crisp) { best = found; crisp = its }
            if (its >= Others.SHARP) break
        }
        if (!gate.awaitQuiet(stop)) return false
        val picture = best
        check(picture != null || lost == 0) { "$lost pictures couldn't be fetched" }
        if (picture == null) { missing(key).writeBytes(ByteArray(0)); missing(key).setLastModified(System.currentTimeMillis()); return true }
        keep(picture, file, child)
        prune()
        return true
    }

    /** An evening of music gets through a great many, so they don't take the place of the films', which are slower to come by. */
    private fun prune() {
        for ((sung, all) in dir.listFiles { f -> f.extension == "jpg" }.orEmpty().groupBy { it.name.startsWith(CHOSEN + SUNG) }) {
            val most = if (sung) MOST_SUNG else MOST
            if (all.size > most) all.sortedBy { it.lastModified() }.take(most / 4).forEach { it.delete(); glass(it).delete() }
        }
    }

    /** The picture itself at the size of the screen, or null if it is smaller than it was said to be. */
    private fun fetch(url: String, stop: () -> Boolean): Bitmap? {
        val raw = File(dir, CHOSEN + "raw")
        try {
            if (!Net.download(url, raw, 12L * 1024 * 1024) { gate.awaitQuiet(stop) }) { if (stop()) return null; throw IOException("too big, or cut short") }
            val real = BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(raw.path, this) }
            if (real.outWidth < Others.WIDE || real.outHeight < Others.HIGH) return null
            val screen = Hub.app.resources.displayMetrics
            return Art.decode(raw, screen.widthPixels, screen.heightPixels, hardware = false)
        } finally { raw.delete(); File(raw.path + ".part").delete() }
    }

    private fun crispness(b: Bitmap): Float {
        val light = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        for (i in light.indices) light[i].let { light[i] = ((it shr 16 and 255) * 30 + (it shr 8 and 255) * 59 + (it and 255) * 11) / 100 }
        return Others.crispness(light, b.width, b.height)
    }

    private fun preview(url: String): Bitmap? = runCatching { Net.open(url).inputStream.use { it.readBytes() }.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()

    private fun look(b: Bitmap) = Bitmap.createScaledBitmap(b, SMALL_W, SMALL_H, true).let { small ->
        Look(IntArray(SMALL_W * SMALL_H).also { small.getPixels(it, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H) }, SMALL_W, SMALL_H)
    }

    /** Whole or not at all, even if the TV is switched off at the wall. */
    private fun save(b: Bitmap, to: File) {
        val part = File(to.path + ".new")
        part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        part.renameTo(to)
    }

    private fun name(key: String) = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun file(key: String, child: Boolean) = File(dir, CHOSEN + (if (key.startsWith(SONG)) SUNG else "") + (if (child) "" else "g-") + name(key) + ".jpg")
    private fun glass(file: File) = File(file.path.removeSuffix("jpg") + "glass2")
    /** There are no other pictures of it for anyone. */
    private fun missing(key: String) = File(dir, CHOSEN + name(key) + ".none")

    private companion object {
        /** Goes up when the choosing or a child's shading changes, so that every title is chosen for again. */
        const val CHOSEN = "3-"
        const val GAME = "game "
        const val SONG = "song "
        /** Any narrower than this and it would look soft over the whole of a TV. */
        const val ROOMY = 1200
        const val SMALL_W = 240
        const val SMALL_H = 135
        /** How many previews to look at for one title, and how many pictures to fetch before giving up on it. */
        const val LOOKS = 16
        const val TRIES = 4
        /** About a third of a megabyte each. */
        const val MOST = 200
        /** The same for music, which has a few for each artist. */
        const val SUNG = "s-"
        const val MOST_SUNG = 80
        /** New pictures turn up, so a title without one is looked at again in a month. */
        const val AGAIN_MS = 30L * 24 * 60 * 60_000
    }
}
