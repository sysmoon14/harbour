package dev.sysmoon.harbour.core

/** One subtitle, and when it shows, in seconds from the start of the film. [high] ones go along the top. */
data class Caption(val from: Double, val to: Double, val text: String, val slanted: Boolean = false, val high: Boolean = false)

/** Subtitles from a file: WebVTT or SubRip, which differ by a comma and a heading. */
class Captions(all: List<Caption>) {
    private val list = all.filter { it.to > it.from && it.text.isNotEmpty() }.sortedBy { it.from }
    /** The longest any stays up, so a look back knows when to give up. */
    private val longest = list.maxOfOrNull { it.to - it.from } ?: 0.0
    val size get() = list.size

    fun at(time: Double): List<Caption> {
        var low = 0
        var high = list.size
        while (low < high) { val mid = (low + high) / 2; if (list[mid].from <= time) low = mid + 1 else high = mid }
        val out = ArrayList<Caption>(2)
        var i = low - 1
        while (i >= 0 && list[i].from >= time - longest) { if (list[i].to > time) out.add(0, list[i]); i-- }
        return out
    }

    companion object {
        private val TIMES = Regex("""^\s*((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})(.*)$""")
        private val TAGS = Regex("""<[^>]*>|\{[^}]*\}""")
        private val MARKS = mapOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&nbsp;" to " ", "&lrm;" to "", "&rlm;" to "", "&quot;" to "\"", "&#39;" to "'")

        fun of(file: String): Captions {
            val lines = file.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
            val out = ArrayList<Caption>()
            var i = 0
            while (i < lines.size) {
                val m = TIMES.find(lines[i++]) ?: continue
                val said = ArrayList<String>()
                // A blank line ends it. Some files leave one out, and then the next one's times do.
                while (i < lines.size && lines[i].isNotBlank() && !TIMES.matches(lines[i])) said += lines[i++]
                if (i < lines.size && TIMES.matches(lines[i]) && said.lastOrNull()?.trim()?.toIntOrNull() != null) said.removeAt(said.size - 1)
                val raw = said.joinToString("\n")
                val line = Regex("""line:(-?[\d.]+)(%?)""").find(m.groupValues[3])
                val high = "{\\an8}" in raw || "{\\an7}" in raw || "{\\an9}" in raw || line != null && line.groupValues[1].toDouble().let { if (line.groupValues[2].isEmpty()) it in 0.0..4.0 else it < 40 }
                val text = MARKS.entries.fold(raw.replace(TAGS, "")) { s, (from, to) -> s.replace(from, to) }.trim()
                out += Caption(seconds(m.groupValues[1]), seconds(m.groupValues[2]), text, raw.trimStart().removePrefix("{\\an8}").trimStart().startsWith("<i>"), high)
            }
            return Captions(out)
        }

        private fun seconds(t: String): Double {
            val parts = t.trim().replace(',', '.').split(':')
            return parts.fold(0.0) { all, p -> all * 60 + p.toDouble() }
        }
    }
}

/** A TV set can change its rate to a film's, so every frame is up for as long as every other. */
object Rates {
    /** On a screen that goes at [hz], each of [rate] frames a second is up for as long as every other. */
    fun fits(rate: Double, hz: Float): Boolean { if (rate <= 0) return false; val times = Math.round(hz / rate); return times >= 1 && Math.abs(hz / rate - times) < .0005 * times }

    /** Which of [modes], all the size the screen is now, suits a film of [rate] frames a second. Null to leave it alone. */
    fun best(rate: Double, now: Float, modes: List<Float>): Float? {
        if (rate <= 0 || fits(rate, now)) return null
        // The fastest that fits: menus over a film are smoother for it.
        return modes.filter { fits(rate, it) }.maxOrNull()
    }

    /** What films and television are made at, the slowest first. */
    internal val MADE = listOf(24_000 / 1_001.0, 24.0, 25.0, 30_000 / 1_001.0, 30.0, 50.0, 60_000 / 1_001.0, 60.0)
    /** Which of those something counted at [rate] must be. Null if it's none of them. */
    fun made(rate: Double): Double? = MADE.minByOrNull { Math.abs(rate / it - 1) }?.takeIf { Math.abs(rate / it - 1) < .002 }
}

/**
 * How many pictures a second a channel has, as hardly any of them say: worked out over a few seconds from when each is due, in
 * microseconds. One thread feeds it, and any may read it.
 */
class Beat {
    private val gaps = LongArray(400)
    private var n = 0
    private var total = 0L
    private var last = Long.MIN_VALUE / 2
    /** 0 until it's known, which is never for something television isn't made at. */
    @Volatile var rate = 0f
        private set

    fun next(at: Long) {
        val gap = at - last
        last = at
        // The first of them, or it has jumped, and what came before may have been something else.
        if (gap !in 1..500_000) { n = 0; total = 0; return }
        gaps[n++] = gap
        total += gap
        if (total < ENOUGH && n < gaps.size) return
        Rates.MADE.firstOrNull(::goes)?.let { rate = it.toFloat() }
        n = 0
        total = 0
    }

    /**
     * Whether these are [rate] a second. A TV that can't keep up leaves some out, and nobody is told of those, so how many there have been says little: with three
     * gone from three seconds of 25, there are as many as there would be of 24. But the gap where one was is twice as long, so it's known how many were due.
     */
    private fun goes(rate: Double): Boolean {
        val each = 1e6 / rate
        var due = 0L
        var near = 0
        var next = 0
        for (i in 0 until n) {
            val times = gaps[i] / each
            val whole = Math.round(times).coerceAtLeast(1)
            due += whole
            // A film shown as television has each picture up for longer and shorter by turns, by a fifth.
            if (Math.abs(times - whole) < .3) near++
            if (whole == 1L) next++
        }
        // If hardly any come straight after another, it's something slower.
        return near >= n * 9 / 10 && next >= n / 4 && Rates.made(due * 1e6 / total) == rate
    }

    private companion object {
        /** Some only give times to the nearest millisecond, and then it takes this long to tell 60 from 59.94. */
        const val ENOUGH = 3_000_000L
    }
}

/** Going back and forth in a film. A tap is ten seconds, unless they've told Silo otherwise; holding covers more ground the longer it goes on. */
object Skip {
    const val TAP = 10.0
    /** A long [tap] is only for one press at a time. Held down, it would be gone before anyone could let go. */
    fun step(repeats: Int, tap: Double = TAP) = if (repeats == 0) tap else if (repeats < 40) TAP else if (repeats < 80) 30.0 else 60.0

    /** Where a press takes them. The last few seconds are left, so holding right doesn't end the film. */
    fun to(from: Double, forward: Boolean, repeats: Int, length: Double, tap: Double = TAP): Double =
        (from + if (forward) step(repeats, tap) else -step(repeats, tap)).coerceIn(0.0, if (length > 0) maxOf(length - 5, 0.0) else Double.MAX_VALUE)

    /** [at] and the places either side of it, [side] each way: [each] apart before it, and [after] apart after it. Null beyond the ends of the film. */
    fun round(at: Double, each: Double, length: Double, side: Int, after: Double = each): List<Double?> = (-side..side).map { n -> (at + n * if (n > 0) after else each).takeIf { it >= 0 && (length <= 0 || it <= length) } }

    /** 1:02:03, or 2:03 for less than an hour. */
    fun clock(seconds: Double): String = seconds.toLong().coerceAtLeast(0).let { s -> if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

    /** The same, to be read out: 1 hour 2 minutes, with the seconds only for less than an hour. */
    fun said(seconds: Double): String = seconds.toLong().coerceAtLeast(0).let { s ->
        fun some(n: Long, what: String) = if (n == 0L) "" else "$n $what${if (n == 1L) "" else "s"}"
        listOf(some(s / 3600, "hour"), some(s / 60 % 60, "minute"), if (s >= 3600) "" else some(s % 60, "second")).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "The start" }
    }

    /** When to offer what comes next: as the credits begin, or half a minute from the end if nobody has said where that is. */
    fun offer(credits: Double, length: Double): Double = if (credits > length / 2 && credits < length) credits else length - 30
}
