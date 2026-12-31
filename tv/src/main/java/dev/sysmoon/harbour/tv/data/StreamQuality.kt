package dev.sysmoon.harbour.tv.data

import java.util.concurrent.ConcurrentHashMap

/**
 * How good a stream is, read from the channel's name, the only signal a playlist gives before one is opened: resolution first, then
 * frame rate, with backup/alternative feeds ranked just below the main feed at the same resolution.
 */
object StreamQuality {
    data class Info(val height: Int?, val fps: Int?, val backup: Boolean, val lowBitrate: Boolean = false) {
        /** Higher is better. Unknown resolution sits between SD and HD; unknown fps counts as 25. */
        val score: Int get() = (height ?: UNKNOWN_HEIGHT) * 1000 + (fps ?: 25) * 10 -
            (if (backup) 500 else 0) - (if (lowBitrate) 100 else 0)

        /** Short label for menus, e.g. "1080p · 50fps", "4K", "720p · backup". Null if nothing known. */
        val label: String?
            get() = buildList {
                height?.let { add(if (it >= 2160) "4K" else "${it}p") }
                fps?.let { add("${it}fps") }
                if (lowBitrate) add("low bitrate")
                if (backup) add("backup")
            }.joinToString(" · ").ifEmpty { null }
    }

    private const val UNKNOWN_HEIGHT = 600
    private const val NAMES_KEPT = 2_000

    private val EXPLICIT_HEIGHT = Regex("""(?<![\d.])(2160|1440|1080|720|576|540|480|360)\s*[pi](?:\s*(\d{2,3}))?(?![a-z])""", RegexOption.IGNORE_CASE)
    private val FPS = Regex("""(?<!\d)(\d{2,3})\s*(?:fps|hz)(?![a-z])""", RegexOption.IGNORE_CASE)
    private val UHD = Regex("""(?<![a-z\d])(?:4k|uhd|2160)(?![a-z\d])|ᵁᴴᴰ|⁴ᴷ""", RegexOption.IGNORE_CASE)
    private val FHD = Regex("""(?<![a-z\d])(?:fhd|full\s*hd)(?![a-z\d])|ᶠᴴᴰ""", RegexOption.IGNORE_CASE)
    private val HD = Regex("""(?<![a-z\d])hd\+?(?![a-z\d])|ᴴᴰ""", RegexOption.IGNORE_CASE)
    private val SD = Regex("""(?<![a-z\d])sd(?![a-z\d])|ˢᴰ""", RegexOption.IGNORE_CASE)
    private val LQ = Regex("""(?<![a-z\d])lq(?![a-z\d])""", RegexOption.IGNORE_CASE)
    private val BACKUP = Regex(
        """(?<![a-z\d])(?:backup|back\s*up|bkp|bk|alt|alternat(?:e|ive)|reserve|b/u|bu|feed\s*\d)(?![a-z\d])""",
        RegexOption.IGNORE_CASE,
    )

    private val LOW_BITRATE = Regex("""(?<![a-z\d])(?:lb|lbr|low\s*bitrate)(?![a-z\d])""", RegexOption.IGNORE_CASE)

    /** Words that describe the stream rather than the channel; stripped to find the channel name. */
    private val NOISE = Regex(
        """(?<![a-z\d])(?:(?:2160|1440|1080|720|576|540|480|360)\s*[pi](?:\s*\d{2,3})?|\d{2,3}\s*(?:fps|hz)|4k|uhd|fhd|full\s*hd|hd\+?|sd|lq|hq|""" +
            """hevc|hvec|h\.?26[45]|x26[45]|avc|raw|vip|hb|lb|hbr|lbr|[257]\.[01]|dolby(?:\s*digital)?|atmos|dd\+?|ac3|backup|back\s*up|bkp|bk|alt|alternat(?:e|ive)|reserve|b/u|bu|feed\s*\d|multi\s*audio)(?![a-z\d])|ᵁᴴᴰ|⁴ᴷ|ᶠᴴᴰ|ᴴᴰ|ˢᴰ|ᴿᴬᵂ""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(name: String): Info {
        val explicit = EXPLICIT_HEIGHT.find(name)
        val height = explicit?.groupValues?.get(1)?.toInt()
            ?: when {
                UHD.containsMatchIn(name) -> 2160
                FHD.containsMatchIn(name) -> 1080
                HD.containsMatchIn(name) -> 720
                SD.containsMatchIn(name) -> 576
                LQ.containsMatchIn(name) -> 360
                else -> null
            }
        val fps = explicit?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.toInt()
            ?: FPS.find(name)?.groupValues?.get(1)?.toInt()
        return Info(height, fps?.takeIf { it in 10..240 }, BACKUP.containsMatchIn(name), LOW_BITRATE.containsMatchIn(name))
    }

    private val EMPTY_BRACKETS = Regex("""[(\[{]\s*[|/,·-]*\s*[)\]}]""")
    private val DANGLING = Regex("""\s*[|/,·-]+\s*$""")
    private val SPACES = Regex("""\s+""")

    /** Names lately shown: lists ask for the same few hundred again each time they are drawn. */
    private val shown = ConcurrentHashMap<String, String>()

    /** "Disney Jr. FHD (1080p)" → "Disney Jr.": the name to show for a merged row. */
    fun displayName(name: String): String = shown[name] ?: strip(name).also {
        if (shown.size >= NAMES_KEPT) shown.clear()
        shown[name] = it
    }

    private fun strip(name: String): String = NOISE.replace(name, " ")
        .replace(EMPTY_BRACKETS, " ")
        .replace(DANGLING, "")
        .replace(SPACES, " ")
        .trim()
        .ifEmpty { name.trim() }

    /** Comparison key: the display name without case or punctuation. "+1" channels stay distinct. */
    fun matchKey(name: String): String = strip(name).lowercase().filter { it.isLetterOrDigit() || it == '+' }
}
