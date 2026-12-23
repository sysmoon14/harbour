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
import java.io.File
import java.security.MessageDigest

/**
 * Pictures for behind a child's cards: from the film or show they are on, but never the picture on its card.
 *
 * Silo can find other pictures for most titles. The first that looks different is fetched, shaded ready to be written
 * on and kept at the size of the screen. That happens once for each title, and only while nobody is pressing anything.
 * From then on it only has to be read back.
 */
class Scenery(private val dir: File, private val gate: QuietGate) {
    /** Told, on the main thread, when a title's picture has come, or there turns out not to be one. */
    var landed: (key: String) -> Unit = {}
    @Volatile private var running = false
    /** Only an administrator's sign-in is told what other pictures there are. Asked again when Harbour next starts. */
    @Volatile private var refused = false
    private val queue = LinkedHashMap<String, Card>()
    private val seen = HashSet<String>()
    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var busy = false

    /** Null for anything but a film or show. The card's own picture is part of it, as that is the one to avoid. */
    fun key(card: Card): String? = card.silo?.takeIf { card.kind == CardKind.TITLE }?.let { "${title(card)} ${card.art.substringBefore('?')}" }
    private fun title(card: Card) = checkNotNull(card.silo).let { it.series.ifEmpty { it.id } }

    class Found(val picture: Bitmap, val frosted: Bitmap?)

    /** On a worker. What there is for [key], [none] if there is nothing to be had, or null if that isn't known yet. */
    fun open(key: String, none: Found): Found? {
        val file = file(key)
        if (!file.exists()) return if (refused || key in failed || missing(file).exists()) none else null
        return try {
            file.setLastModified(System.currentTimeMillis())
            Found(ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)), runCatching { BitmapFactory.decodeFile(glass(file).path) }.getOrNull())
        } catch (e: Exception) { file.delete(); null }
    }

    fun start() { running = true; failed.clear(); synchronized(queue) { seen.clear() } }
    fun stop() { running = false }

    /** Main thread. Fetches what isn't here yet for [cards], the first ones first. Replaces whatever was asked for before. */
    fun want(cards: List<Card>) {
        if (refused || !running) return
        synchronized(queue) {
            queue.clear()
            for (c in cards) key(c)?.let { if (it !in seen) queue.putIfAbsent(it, c) }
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
                if (first == null || !running || refused) { busy = false; return }
                queue.remove(first.key); seen += first.key
                first.key to first.value
            }
            val file = file(key)
            if (file.exists() || missing(file).let { it.exists() && System.currentTimeMillis() - it.lastModified() < AGAIN_MS }) continue
            try {
                if (!make(card, file)) { synchronized(queue) { seen -= key }; continue }
            } catch (e: Exception) {
                if (e is HttpFailure && (e.code == 401 || e.code == 403)) refused = true
                failed += key
                Log.w("Harbour", "Scenery: ${e.message}")
            }
            Hub.main.post { landed(key) }
        }
    }

    /** False if it was stopped part way. */
    private fun make(card: Card, file: File): Boolean {
        val stop = { !running }
        if (!gate.awaitQuiet(stop)) return false
        dir.mkdirs()
        val images = try { Hub.silo.others(title(card)) } catch (e: HttpFailure) { if (e.code == 404) org.json.JSONArray() else throw e }
        checkNotNull(images) { "the main profile is locked" }
        val own = if (card.art.isEmpty()) null else look(Hub.art.small(card.art, SMALL_W, SMALL_H))
        var best: Others.Choice? = null
        var least = Others.SAME
        var unseen = 0
        for (c in Others.choices(images).take(8)) {
            if (!gate.awaitQuiet(stop)) return false
            val small = preview(c.small)
            if (small == null) { unseen++; continue }
            val like = if (own == null) 0f else Others.alike(own, look(small))
            if (like < least) { best = c; least = like }
            if (like < Others.DIFFERENT) break
        }
        // One that couldn't be looked at might have done, so this isn't settled.
        check(best != null || unseen == 0) { "$unseen pictures couldn't be fetched" }
        if (best == null) { missing(file).writeBytes(ByteArray(0)); missing(file).setLastModified(System.currentTimeMillis()); return true }
        val raw = File(dir, CHOSEN + "raw")
        try {
            if (!Net.download(best.big, raw, 12L * 1024 * 1024) { gate.awaitQuiet(stop) }) { check(stop()) { "too big, or cut short" }; return false }
            val screen = Hub.app.resources.displayMetrics
            val picture = Art.decode(raw, screen.widthPixels, screen.heightPixels, hardware = false).copy(Bitmap.Config.ARGB_8888, true)
            Canvas(picture).let { c -> c.scale(picture.width / 1920f, picture.height / 1080f); Scrim.DEEP.forEach { it.draw(c) } }
            if (!gate.awaitQuiet(stop)) return false
            save(Art.frosted(picture), glass(file))
            save(picture, file)
        } finally { raw.delete(); File(raw.path + ".part").delete() }
        dir.listFiles { f -> f.extension == "jpg" }?.let { l -> if (l.size > MOST) l.sortedBy { it.lastModified() }.take(MOST / 4).forEach { it.delete(); glass(it).delete() } }
        return true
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

    private fun file(key: String) = File(dir, CHOSEN + MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg")
    private fun glass(file: File) = File(file.path.removeSuffix("jpg") + "glass")
    private fun missing(file: File) = File(file.path.removeSuffix("jpg") + "none")

    private companion object {
        /** Goes up when the choosing changes, so that every title is chosen for again. */
        const val CHOSEN = "1-"
        const val SMALL_W = 240
        const val SMALL_H = 135
        /** About a third of a megabyte each. */
        const val MOST = 200
        /** New pictures turn up, so a title without one is looked at again in a month. */
        const val AGAIN_MS = 30L * 24 * 60 * 60_000
    }
}
