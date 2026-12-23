package dev.sysmoon.harbour.link

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.sysmoon.harbour.Hub
import java.io.File

/**
 * The last picture from each camera, so there is always something to show at once.
 *
 * A battery camera isn't woken just to fill a tile, so its last picture is kept
 * for next time, with when it was taken. Main thread, except where it says.
 */
class Seen(private val dir: File = File(Hub.app.filesDir, "seen")) {
    private class Look(val picture: Bitmap, val at: Long, val kept: Long)
    private val all = HashMap<String, Look>()
    private val asked = HashSet<String>()

    operator fun get(camera: String): Bitmap? = all[camera]?.picture

    operator fun contains(camera: String) = camera in all
    val cameras: Set<String> get() = all.keys

    /** Gives the memory back. What was kept for next time stays. */
    fun clear() { all.clear(); asked.clear() }

    /** When [camera]'s picture was taken, or 0. */
    fun at(camera: String): Long = all[camera]?.at ?: 0

    fun put(camera: String, picture: Bitmap, battery: Boolean) {
        val now = System.currentTimeMillis()
        val before = all[camera]
        val keep = battery && now - (before?.kept ?: 0) > KEEP_EVERY
        all[camera] = Look(picture, now, if (keep) now else before?.kept ?: 0)
        if (keep) Hub.io.execute { runCatching { keep(camera, picture) } }
    }

    /** Any thread. Written beside the old one and swapped, so a power cut can't leave half a picture. */
    private fun keep(camera: String, picture: Bitmap) {
        dir.mkdirs()
        val part = File(dir, "$camera.part")
        val s = minOf(1f, 640f / picture.width)
        val small = if (s < 1f) Bitmap.createScaledBitmap(picture, 640, (picture.height * s).toInt().coerceAtLeast(1), true) else picture
        part.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        part.renameTo(File(dir, "$camera.jpg"))
    }

    /** Fetches [camera]'s picture from last time, once, and says when it's there. */
    fun recall(camera: String, there: () -> Unit) {
        if (camera in all || !asked.add(camera)) return
        Hub.io.execute {
            val f = File(dir, "$camera.jpg")
            val b = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() ?: return@execute
            val at = f.lastModified()
            Hub.main.post { if (camera !in all) { all[camera] = Look(b, at, at); there() } }
        }
    }

    private companion object { const val KEEP_EVERY = 5_000L }
}
