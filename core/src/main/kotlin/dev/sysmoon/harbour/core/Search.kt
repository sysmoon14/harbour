package dev.sysmoon.harbour.core

/**
 * The letters to spell with and the results beside them, as one thing the
 * arrows move around. Without letters it is a plain grid of titles. The results
 * can be in groups, and each starts on a line of its own.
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
    /** The first of each group, and the line it is on. */
    private var starts = intArrayOf(0)
    private var lines = intArrayOf(0)
    /** How many across each is. */
    private var wide = intArrayOf(columns)
    /** How many lines each has room for. */
    private var deep = intArrayOf(0)
    val row get() = if (count == 0) 0 else row(at)
    val rows get() = lines.last() + deep.last()

    /** The group a result is in. An empty one has none. */
    fun group(i: Int): Int = starts.indices.last { starts[it] <= i }
    fun line(group: Int) = lines[group]
    fun deep(group: Int) = deep[group]
    fun row(i: Int) = group(i).let { lines[it] + (i - starts[it]) / wide[it] }
    fun column(i: Int) = group(i).let { (i - starts[it]) % wide[it] }

    /**
     * New results, so many in each group. The highlight goes to [to], unless it is on the letters: then it stays there. [across] is for groups that aren't all as wide,
     * and [least] for ones that have room for so many lines whatever is in them: what's still to come has its place, and moves nothing when it's here.
     */
    fun results(vararg sizes: Int, to: Int = 0, across: IntArray? = null, least: IntArray? = null) {
        starts = IntArray(sizes.size)
        lines = IntArray(sizes.size)
        wide = across ?: IntArray(sizes.size) { columns }
        deep = IntArray(sizes.size) { maxOf((sizes[it] + wide[it] - 1) / wide[it], least?.get(it) ?: 0) }
        for (g in 1 until sizes.size) {
            starts[g] = starts[g - 1] + sizes[g - 1]
            lines[g] = lines[g - 1] + deep[g - 1]
        }
        val n = sizes.sum()
        count = n
        at = to.coerceIn(0, maxOf(0, n - 1))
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
                // Past any line that has nothing on it yet.
                val lines = (0 until count).groupBy(::row)
                val near = lines[if (dir == Dir.UP) lines.keys.filter { it < row }.maxOrNull() else lines.keys.filter { it > row }.minOrNull()].orEmpty()
                // Where they aren't as wide, whichever is nearest underneath.
                val across = near.firstOrNull()?.let { wide[group(it)] } ?: return false
                val from = wide[group(at)]
                val under = if (across == from) col else (2 * col + 1) * across / (2 * from)
                near.last { column(it) <= under }
            }
        }
        if (next == at) return false
        at = next
        return true
    }
}

/** What was said to the search page, or why nothing was. The numbers are Android's. */
object Heard {
    val NOTHING = Prompt.line("I didn't catch that", "[Mic] Try again")
    val SILENT = Prompt.line("The microphone didn't start", "[Mic] Try again")
    const val BROKEN = "Voice search isn't working"
    const val REFUSED = "This TV didn't let Harbour listen"
    const val DENIED = "Harbour's microphone is off in Android's settings"

    fun why(error: Int): String = when (error) {
        1, 2, 4 -> "Voice search can't get through to Google"
        3 -> "The microphone isn't working"
        6, 7 -> NOTHING
        // Harbour only listens once it may, so this is the TV's doing and not their settings.
        9 -> REFUSED
        else -> BROKEN
    }

    /** As it would have been typed. */
    fun plain(said: String) = said.lowercase().trim().trimEnd('.', ',', '?', '!').take(Finding.MOST)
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

    /** Whether it's called that, or has a word in its name that starts that way. Silo finds a film by who's in it as well. */
    fun named(title: String, text: String) = " " + plain(text) in " " + plain(title)

    private fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex(" +"), " ")
}
