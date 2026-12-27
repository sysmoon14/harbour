package dev.sysmoon.harbour.core

import org.json.JSONObject

/** How good something looks and sounds, in as few words as will do: "4K", "Dolby Vision", "Atmos". Nothing is said of what is ordinary. */
object Quality {
    /** From what Silo says of the best file there is of it. */
    fun of(o: JSONObject?): List<String> = if (o == null) emptyList() else listOf(size(o.said("resolution")), range(o.said("hdr")), sound(o.said("audio"), o.said("audio_channels"))).filter { it.isNotEmpty() }

    /** From the picture itself. Films are cut to different shapes, so either way across will do. */
    fun size(width: Int, height: Int): String = when {
        width >= 3200 || height >= 1500 -> "4K"
        width >= 2200 || height >= 1200 -> "1440p"
        width >= 1700 || height >= 900 -> "1080p"
        width >= 1200 || height >= 650 -> "720p"
        width > 0 || height > 0 -> "SD"
        else -> ""
    }

    fun channels(n: Int): String = when (n) { 6 -> "5.1"; 8 -> "7.1"; else -> "" }

    private fun size(said: String): String = said.lowercase().let { s ->
        if (s == "4k" || s == "uhd") "4K" else s.removeSuffix("p").toIntOrNull()?.let { size(0, it) } ?: said
    }

    private fun range(said: String): String = when {
        said.isEmpty() -> ""
        said.startsWith("DV") || said.contains("Dolby", true) -> "Dolby Vision"
        said.contains("HDR10+") -> "HDR10+"
        else -> "HDR"
    }

    private fun sound(kind: String, channels: String) = if (kind.contains("atmos", true)) "Atmos" else channels.takeIf { it == "5.1" || it == "7.1" }.orEmpty()

    private fun JSONObject.said(key: String) = optString(key).takeIf { it != "null" }.orEmpty().trim()
}

/** How far a film goes back as it carries on after a pause. Many sound systems take a moment to wake, and would miss the first words. */
object Rewind {
    /** In seconds. Nought is not at all. */
    val ALL = listOf(2, 3, 5, 10, 0)
    const val USUAL = 3
    fun said(n: Int) = if (n == 0) "Off" else "$n seconds"
}

/** How long a film waits for the sound system to wake, before it begins and after a pause. */
object HeadStart {
    /** In milliseconds. Nought is not at all. */
    val ALL = listOf(1_000, 1_500, 2_000, 3_000, 4_000, 0)
    const val USUAL = 2_000
    fun said(ms: Int) = when { ms == 0 -> "Off"; ms == 1_000 -> "1 second"; ms % 1_000 == 0 -> "${ms / 1_000} seconds"; else -> "${ms / 1_000.0} seconds" }
}
