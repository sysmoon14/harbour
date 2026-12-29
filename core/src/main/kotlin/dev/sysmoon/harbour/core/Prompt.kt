package dev.sysmoon.harbour.core

/**
 * A prompt says what a button does, with the button marked: "[OK] Play   Hold [OK] More". Whatever draws it draws each
 * one as the button it is, and the same way everywhere. What there's no drawing in, such as Android's own messages, has them as words.
 */
object Prompt {
    /** A run of words, or a button by its name. */
    data class Part(val text: String, val key: Boolean)

    /** Arrows and the microphone are drawn as pictures, by the name of their icon. */
    val PICTURED = mapOf("Up" to "up", "Down" to "down", "Left" to "left", "Right" to "right", "Mic" to "mic")
    private val NAMES = listOf("OK", "Back", "Home") + PICTURED.keys
    private val KEY = Regex("\\[(${NAMES.joinToString("|")})]")

    /** Two prompts on a line are this far apart. */
    const val GAP = "   "

    fun has(s: String) = '[' in s && KEY.containsMatchIn(s)

    /** What's left of the ones there's something to say in, with room between them. */
    fun line(vararg all: String) = all.filter { it.isNotEmpty() }.joinToString(GAP)

    /** What's left without the buttons: anything else worth knowing, such as what's on next. */
    fun bare(s: String) = s.split(GAP).filterNot(::has).joinToString(GAP)

    fun parts(s: String): List<Part> {
        val out = ArrayList<Part>()
        var at = 0
        for (m in KEY.findAll(s)) {
            if (m.range.first > at) out += Part(s.substring(at, m.range.first), false)
            out += Part(m.groupValues[1], true)
            at = m.range.last + 1
        }
        if (at < s.length) out += Part(s.substring(at), false)
        return out
    }

    /** With nothing drawn: each button goes back to being its name. */
    fun plain(s: String): String = s.split(GAP).joinToString(". ") { one ->
        if (one.startsWith("Hold [")) return@joinToString "Hold " + plain(one.removePrefix("Hold "))
        val p = parts(one.trim())
        val lead = p.takeWhile { it.key || it.text.isBlank() }.filter { it.key }
        fun name(k: Part) = if (k.text == "Mic") "Microphone" else k.text
        val rest = p.dropWhile { it.key || it.text.isBlank() }.joinToString("") { if (it.key) name(it) else it.text }.trim()
        if (lead.isEmpty()) rest else lead.joinToString(" and ", transform = ::name) + if (rest.isEmpty()) "" else ": $rest"
    }

    /** As many of the prompts as there's room for, going by [wide]. The first is always there, whether it fits or not. */
    fun fit(s: String, room: Float, wide: (String) -> Float): String {
        if (wide(s) <= room) return s
        val all = s.split(GAP)
        for (n in all.size - 1 downTo 2) all.take(n).joinToString(GAP).let { if (wide(it) <= room) return it }
        return all[0]
    }
}
