package dev.sysmoon.harbour.core

/**
 * The letters to spell with and the results beside them, as one thing the
 * arrows move around. Without letters it is a plain grid of titles. The results
 * can be in two groups, and the second starts on a line of its own.
 */
class Finder(val keys: List<String>, private val keyColumns: Int, val columns: Int, private val wideFrom: Int = keys.size) {
    /** True while the highlight is on the letters. */
    var typing = keys.isNotEmpty()
        private set
    var key = 0
        private set
    var at = 0
        private set
    var count = 0
        private set
    /** How many are in the first group. */
    var first = 0
        private set
    val row get() = row(at)
    val rows get() = if (count == 0) 0 else row(count - 1) + 1
    /** The line the second group starts on. */
    val split get() = (first + columns - 1) / columns

    fun row(i: Int) = if (i < first) i / columns else split + (i - first) / columns
    fun column(i: Int) = if (i < first) i % columns else (i - first) % columns

    /** New results, the [first] of them in a group of their own. The highlight stays on the letters if that is where it was. */
    fun results(n: Int, keep: Boolean = false, first: Int = n) {
        count = n
        this.first = first.coerceIn(0, n)
        at = if (keep) at.coerceIn(0, maxOf(0, n - 1)) else 0
        if (n == 0 && keys.isNotEmpty()) typing = true
    }

    fun letters() { if (keys.isNotEmpty()) typing = true }

    /** True when the highlight moved. */
    fun move(dir: Dir): Boolean = if (typing) type(dir) else browse(dir)

    /** Row and column of a key. Those from [wideFrom] on are two columns wide. */
    private fun place(i: Int): Pair<Int, Int> = if (i < wideFrom) i / keyColumns to i % keyColumns
        else (wideFrom + keyColumns - 1) / keyColumns + (i - wideFrom) / (keyColumns / 2) to (i - wideFrom) % (keyColumns / 2) * 2

    private fun type(dir: Dir): Boolean {
        val (row, col) = place(key)
        val next = when (dir) {
            Dir.LEFT -> if (col > 0) key - 1 else key
            Dir.RIGHT -> if (key + 1 < keys.size && place(key + 1).first == row) key + 1 else {
                if (count == 0) return false
                typing = false
                return true
            }
            // The key above or below, or the last one of a shorter row.
            Dir.UP, Dir.DOWN -> {
                val to = row + if (dir == Dir.UP) -1 else 1
                keys.indices.lastOrNull { val (r, c) = place(it); r == to && c <= col } ?: key
            }
        }
        if (next == key) return false
        key = next
        return true
    }

    private fun browse(dir: Dir): Boolean {
        val col = column(at)
        if (dir == Dir.LEFT && col == 0) {
            if (keys.isEmpty()) return false
            typing = true
            return true
        }
        val next = when (dir) {
            Dir.LEFT -> at - 1
            Dir.RIGHT -> if (at + 1 < count && row(at + 1) == row) at + 1 else at
            // The one above or below, or the last one of a shorter row.
            Dir.UP, Dir.DOWN -> {
                val to = row + if (dir == Dir.UP) -1 else 1
                (0 until count).lastOrNull { row(it) == to && column(it) <= col } ?: at
            }
        }
        if (next == at) return false
        at = next
        return true
    }
}

/** What has been typed, and the things on this TV it matches. */
object Finding {
    const val SPACE = "space"
    const val BACK = "back"
    const val CLEAR = "clear"
    const val SPEAK = "speak"
    const val MOST = 40
    /** Letters and numbers come first; from here on the keys are wider. */
    const val WIDE = 36

    val keys = ('a'..'z').map { it.toString() } + ('0'..'9').map { it.toString() } + listOf(SPACE, BACK, CLEAR)

    fun typed(text: String, key: String): String = when (key) {
        SPACE -> if (text.isEmpty() || text.endsWith(' ')) text else "$text "
        BACK -> text.dropLast(1)
        CLEAR -> ""
        else -> text + key
    }.take(MOST)

    /** Channels and apps whose name has a word starting this way, best first. Two letters at least: one matches nearly everything. */
    fun here(text: String, cards: List<Card>): List<Card> {
        val q = plain(text)
        if (q.length < 2) return emptyList()
        return cards.mapNotNull { c ->
            val name = plain(c.title)
            when {
                name == q -> 0
                name.startsWith(q) -> 1
                " $q" in name -> 2
                name.replace(" ", "").startsWith(q.replace(" ", "")) -> 3
                else -> null
            }?.let { it to c }
        }.sortedBy { it.first }.map { it.second }.distinctBy { it.id to it.title }.take(5)
    }

    /** Whether something found for a shorter search still belongs in this one. */
    fun still(title: String, text: String) = plain(text) in plain(title)

    private fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex(" +"), " ")
}
