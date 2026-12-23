package dev.sysmoon.harbour.core

import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A build of Harbour that can be fetched. [sha256] is empty when GitHub doesn't say. */
data class Release(val version: String, val title: String, val apk: String, val size: Long, val sha256: String)

object Releases {
    const val REPO = "sysmoon14/harbour"
    const val FILE = "harbour.apk"
    /** Android pairs it with [FILE] by name. */
    const val WANTS = "harbour.dm"
    private val NUMBERS = Regex("""\d+(\.\d+)*""")

    /** The highest version in GitHub's list. One still being tried out is only for a TV that asked for those. */
    fun newest(json: String, early: Boolean): Release? = JSONArray(json).let { a ->
        (0 until a.length()).map(a::getJSONObject).filter { !it.optBoolean("draft") && (early || !it.optBoolean("prerelease")) }.mapNotNull { o ->
            val version = o.optString("tag_name").removePrefix("v").takeIf { NUMBERS.matches(it) } ?: return@mapNotNull null
            val files = o.optJSONArray("assets") ?: return@mapNotNull null
            val f = (0 until files.length()).map(files::getJSONObject).firstOrNull { it.optString("name") == FILE } ?: return@mapNotNull null
            val name = o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: "Harbour $version"
            Release(version, name, f.getString("browser_download_url"), f.optLong("size"), f.optString("digest").takeIf { it.startsWith("sha256:") }?.substringAfter(':').orEmpty())
        }.maxWithOrNull { x, y -> compare(x.version, y.version) }
    }

    /**
     * The parts of [apk] that Android should make ready when it goes on, put the way it likes to be told, or null if
     * the build doesn't say. This is only right for Android 9 to 11.
     */
    fun wants(apk: File): ByteArray? = ZipFile(apk).use { z ->
        val list = z.getEntry("assets/dexopt/baseline.prof") ?: return null
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { o -> o.putNextEntry(ZipEntry("primary.prof")); z.getInputStream(list).use { it.copyTo(o) }; o.closeEntry() }
        out.toByteArray()
    }

    fun newer(candidate: String, installed: String) = compare(candidate, installed) > 0

    /** By number, so 0.10 comes after 0.9. Anything after a + or - is about how it was built. */
    private fun compare(a: String, b: String): Int {
        fun parts(v: String) = v.split('+', '-')[0].split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }).let { if (it != 0) return it }
        return 0
    }
}
