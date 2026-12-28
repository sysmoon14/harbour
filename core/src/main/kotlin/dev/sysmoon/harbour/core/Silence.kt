package dev.sysmoon.harbour.core

/*
 * Silence to go before a film's own sound, in the two formats that can't use a piece made earlier. Both are made out of the
 * film's first piece, so that what the sound system hears is all one thing: the same speakers, the same rate and the same clock.
 * One that changed in between would have it stop to think again, just as the first words came.
 */

/** Reads [data] a few bits at a time, the highest first. [at] is in bits. */
private class Bits(private val data: ByteArray, var at: Int = 0) {
    fun take(n: Int): Int { var v = 0; repeat(n) { v = v shl 1 or bit(at++) }; return v }
    fun bit(i: Int) = data[i shr 3].toInt() shr (7 - (i and 7)) and 1
}

/** Writes the same way. */
private class Tape(room: Int) {
    private var data = ByteArray(room)
    var at = 0
        private set

    fun put(v: Int, n: Int) = apply { for (i in n - 1 downTo 0) bit(v shr i and 1) }
    fun nought(n: Int) = apply { if (n > 0) { room(n); at += n } }
    fun bit(b: Int) { room(1); if (b != 0) data[at shr 3] = (data[at shr 3].toInt() or (0x80 shr (at and 7))).toByte(); at++ }
    private fun room(n: Int) { if (at + n > data.size * 8) data = data.copyOf(maxOf(data.size * 2, (at + n + 7) / 8)) }
    /** All of it, up to the next whole byte. */
    fun done() = data.copyOf((at + 7) / 8)
}

/** Silence in DTS. */
object DtsSilence {
    /** What's in each piece on a disc, nearly always. */
    const val SAMPLES = 512
    private const val SYNC = 0x7FFE8001
    private const val HEADER = 14
    private val RATES = mapOf(1 to 8_000, 2 to 16_000, 3 to 32_000, 6 to 11_025, 7 to 22_050, 8 to 44_100, 11 to 12_000, 12 to 24_000, 13 to 48_000)
    /** How each of the ten books is named, and which of its names is for not using it. */
    private val BOOKS = listOf(1 to 1, 2 to 3, 2 to 3, 2 to 3, 2 to 3, 3 to 7, 3 to 7, 3 to 7, 3 to 7, 3 to 7)

    /** A piece as long and as large as [first], which is the film's. DTS-HD has the ordinary kind inside it, and this is only that. Null if it isn't as expected, or isn't at [rate]. */
    fun like(first: ByteArray, rate: Int): ByteArray? {
        if (first.size < HEADER + 4) return null
        val b = Bits(first)
        if (b.take(32) != SYNC) return null
        b.take(6)
        val checked = b.take(1) == 1
        val blocks = b.take(7); val size = b.take(14); val speakers = b.take(6); val speed = b.take(4); val flow = b.take(5)
        // Whether there's anything extra after it, which there won't be.
        b.take(10)
        val deep = b.take(2); val history = b.take(1)
        if (checked) b.take(16)
        val filter = b.take(1); val made = b.take(4); val copies = b.take(2); val depth = b.take(3)
        b.take(2)
        val level = b.take(4)
        b.take(4)
        val channels = b.take(3) + 1
        if ((blocks + 1) * 32 != SAMPLES || RATES[speed] != rate || deep == 3) return null

        val p = Tape(size + 1)
        p.put(SYNC, 32).put(1, 1).put(31, 5).put(0, 1).put(blocks, 7).put(size, 14).put(speakers, 6).put(speed, 4).put(flow, 5)
        p.nought(10).put(deep, 2).put(history, 1).put(filter, 1).put(made, 4).put(copies, 2).put(depth, 3).nought(2).put(level, 4)
        // One part, in two halves, with every band there is.
        p.put(0, 4).put(channels - 1, 3)
        fun each(v: Int, n: Int) = repeat(channels) { p.put(v, n) }
        each(30, 5); each(31, 5); each(0, 3); each(0, 2); each(6, 3); each(6, 3)
        for ((n, none) in BOOKS) each(none, n)
        p.put(1, 2).nought(3)
        // Nothing is foretold, and no band is given any bits, so there's nothing more to say about any of them.
        p.nought(channels * 32 * (1 + 5))
        if (deep > 0) p.nought(8 * 2 * deep * 2 + 8)
        p.put(0xFFFF, 16)
        return if (p.at > (size + 1) * 8) null else p.done().copyOf(size + 1)
    }
}

/**
 * Silence in Dolby TrueHD, to go before one of the film's own pieces.
 *
 * TrueHD comes in units of a 1,200th of a second, and the player has them sixteen at a time. Each says when it's for, by a clock
 * that goes round every 65,536 samples, and now and then one says everything about the sound as well, so that it can be begun
 * from there. These count down to the film's by the same clock, and say the same about themselves. A film with Atmos has a
 * fourth layer, with the things that move about, and thirty times a second says where they are. That's in here too, in step
 * with the film, or the sound system would find out it was Atmos only once the film was going.
 */
class TrueHdSilence private constructor(private val film: Whole, private val place: Place?, room: Int) {
    /** In samples, as the player counts. */
    val samples get() = film.samples * UNITS
    val rate get() = film.rate

    /** How many bits for every sample, so that it's about as large as the film is. Much smaller, and a box would swallow seconds of it at once, and be slow to stop. */
    private val deep: Int
    private val plain: ByteArray
    private val plainNibble: Int

    init {
        val channels = film.layers.sumOf { it.last - it.first + 1 }
        val least = 4 + film.layers.size * 6
        deep = ((room / UNITS - least) * 8 / (channels * film.samples)).coerceIn(0, 16)
        val (words, sound) = body(null)
        plain = words + sound
        plainNibble = nibble(words, words.size)
    }

    /** The [n]th piece before the film's: 1 is the last. */
    fun piece(n: Int): ByteArray {
        val all = (0 until UNITS).map { unit(n * UNITS - it, it == 0) }
        val out = ByteArray(all.sumOf { it.size })
        var at = 0
        for (u in all) { u.copyInto(out, at); at += u.size }
        return out
    }

    /** [back] units before the film's. */
    private fun unit(back: Int, whole: Boolean): ByteArray {
        val time = film.time - back * film.samples and 0xFFFF
        val told = if (place != null && (back + place.after) * film.samples % film.often < film.samples) place.data else NONE
        if (!whole) return headed(ByteArray(4 + plain.size + told.size).also { plain.copyInto(it, 4); told.copyInto(it, 4 + plain.size) }, time, plainNibble)
        val (words, sound) = body(back)
        val out = ByteArray(4 + film.sync.size + words.size + sound.size + told.size)
        film.sync.copyInto(out, 4)
        words.copyInto(out, 4 + film.sync.size)
        sound.copyInto(out, 4 + film.sync.size + words.size)
        told.copyInto(out, out.size - told.size)
        return headed(out, time, nibble(words, words.size))
    }

    private fun headed(out: ByteArray, time: Int, nibble: Int): ByteArray {
        val words = out.size / 2
        out[0] = (words shr 8).toByte(); out[1] = words.toByte(); out[2] = (time shr 8).toByte(); out[3] = time.toByte()
        out[0] = (words shr 8 or ((nibble xor nibble(out, 4) xor 15) shl 4)).toByte()
        return out
    }

    /** Where each layer ends, and then the layers. One that can be begun from, if it's known how far [back] it is. */
    private fun body(back: Int?): Pair<ByteArray, ByteArray> {
        val words = Tape(16); val sound = Tape(256)
        for (l in film.layers) {
            val p = Tape(64)
            val bits = minOf(deep, l.most)
            if (back != null) {
                p.put(3, 2)
                // Their own description of the layer, but for when it's for, and what the last few came to.
                val head = Tape(32)
                for (i in 0 until l.length) head.bit(when (i) {
                    in TIME until TIME + 16 -> l.time - back * film.samples shr (TIME + 15 - i) and 1
                    in CAREFUL until SUM + 8 -> 0
                    // Part of a longer number, a bit at a time. All ones is not to be saying one.
                    LONG -> 1
                    else -> l.bit(i)
                })
                val h = head.done()
                for (i in 0 until l.length) p.bit(h[i shr 3].toInt() shr (7 - (i and 7)) and 1)
                p.put(over(l.length) { h[it shr 3].toInt() shr (7 - (it and 7)) and 1 }, 8)
                // All in one go, with nothing foretold or mixed.
                p.put(0, 1).put(1, 1).put(film.samples, 9).put(0, 3)
                repeat(l.last - l.first + 1) { p.put(1, 1).put(0, 3).put(0, 2).put(bits, 5) }
            } else p.put(0, 1)
            // Halfway up is nought.
            if (bits > 0) repeat((l.last - l.first + 1) * film.samples) { p.put(1, 1).nought(bits - 1) }
            p.put(1, 1)
            p.nought(-p.at and 15)
            val data = p.done()
            for (b in data) sound.put(b.toInt() and 255, 8)
            sound.put(data.fold(0) { a, b -> a xor b.toInt() } and 255 xor PARITY, 8).put(check(data, data.size), 8)
            val louder = back != null && l.louder != null
            words.put(if (louder) 8 or 2 else if (back != null) 2 else 4 or 2, 4).put(sound.at / 16, 12)
            if (louder) words.put(l.louder!!, 16)
        }
        return words.done() to sound.done()
    }

    /** The film's own [piece], the first after this. It says what the ones before it came to, which is no longer so. */
    fun joined(piece: ByteArray): ByteArray {
        val out = piece.copyOf()
        var from = film.sound
        for (l in film.layers) {
            val start = from * 8 + 2
            for (i in SUM until SUM + 8) set(out, start + i, 0)
            val sum = over(l.length) { out[(start + it) shr 3].toInt() shr (7 - (start + it and 7)) and 1 }
            for (i in 0 until 8) set(out, start + l.length + i, sum shr (7 - i) and 1)
            if (l.checked) {
                val data = out.copyOfRange(from, from + l.size - 2)
                out[from + l.size - 2] = (data.fold(0) { a, b -> a xor b.toInt() } xor PARITY).toByte()
                out[from + l.size - 1] = check(data, data.size).toByte()
            }
            from += l.size
        }
        return out
    }

    /** One of the [film]'s layers. [time] is when it's for, [most] is as many bits as a sample may have, and [louder] is for turning it up or down. [start] and [length] are where its description is, in bits. */
    private class Layer(private val data: ByteArray, private val start: Int, val length: Int, val size: Int, val time: Int, val first: Int, val last: Int, val most: Int, val louder: Int?, val checked: Boolean) {
        fun bit(i: Int) = data[(start + i) shr 3].toInt() shr (7 - (start + i and 7)) and 1
    }

    /** One of the film's units that it can be begun from. [sync] is all that's said of the sound, [sound] is where the layers begin, and [samples] is how many are in each unit. */
    private class Whole(val time: Int, val sync: ByteArray, val samples: Int, val rate: Int, val layers: List<Layer>, val sound: Int) {
        /** How many samples there are from one time it says where things are to the next. */
        val often get() = 1_536 * (samples / 40)
    }

    /** Where things are, as the film first says it, so many units [after] it begins. */
    private class Place(val after: Int, val data: ByteArray)

    companion object {
        /** How many the player has at a time. */
        const val UNITS = 16
        /** More pieces than it goes without saying where things are. */
        private const val FEW = 8
        private const val PARITY = 0xA9
        // In a layer's description, in bits.
        private const val TIME = 14
        private const val MOST = 73
        private const val CAREFUL = 88
        private const val SUM = 89
        private const val LONG = 97
        private val NONE = ByteArray(0)

        /** Whether the sound can be begun from [piece], or from so far [into] it. */
        fun starts(piece: ByteArray, into: Int = 0) = piece.size > into + 32 && piece[into + 4] == 0xF8.toByte() && piece[into + 5] == 0x72.toByte() && piece[into + 6] == 0x6F.toByte() && piece[into + 7] == 0xBA.toByte()

        /** Which of a [piece]'s units it can be begun from. It's the first of every eighth piece, until a disc goes off to another scene and back. */
        fun begins(piece: ByteArray): List<Int> = runCatching { units(piece).let { all -> all.indices.filter { starts(piece, all[it].first) } } }.getOrDefault(emptyList())

        /** What's left of [piece] from that [unit]. */
        fun rest(piece: ByteArray, unit: Int) = if (unit == 0) piece else piece.copyOfRange(units(piece)[unit].first, piece.size)

        /** Whether [film] has all that's needed out of it: its pieces from the first there'll be. */
        fun enough(film: List<ByteArray>) = film.isNotEmpty() && (film.size >= FEW || !moves(film[0]) || place(film) != null)

        /** To go before [film]. Its first piece can be short. Null if it's not as expected. */
        fun before(film: List<ByteArray>): TrueHdSilence? = runCatching {
            val first = film.first()
            val n = units(first).size
            if (!starts(first) || n > UNITS) null else TrueHdSilence(whole(first), if (moves(first)) place(film) else null, first.size / n * UNITS)
        }.getOrNull()

        /** Whether it's ever going to say where things are. */
        private fun moves(piece: ByteArray) = starts(piece) && piece[20].toInt() shr 4 and 15 == 4 && piece[14].toInt() and 0x10 != 0

        /** It comes after the sound. */
        private fun place(film: List<ByteArray>): Place? = runCatching {
            var after = 0
            for (piece in film.take(FEW)) {
                for ((from, size) in units(piece)) {
                    var at = from + 4
                    if (piece[at] == 0xF8.toByte() && piece[at + 1] == 0x72.toByte() && piece[at + 2] == 0x6F.toByte()) at += sync(piece, at)
                    var end = 0
                    repeat(4) { end = (word(piece, at) and 0xFFF) * 2; at += if (piece[at].toInt() and 0x80 != 0) 4 else 2 }
                    val left = from + size - (at + end)
                    if (left >= 4 && word(piece, at + end) != 0) {
                        val long = ((word(piece, at + end) and 0xFFF) + 1) * 2
                        if (long in 4..left) return@runCatching Place(after, piece.copyOfRange(at + end, at + end + long))
                    }
                    after++
                }
            }
            null
        }.getOrNull()

        /** Where each begins, and how long it is. */
        private fun units(piece: ByteArray): List<Pair<Int, Int>> {
            val all = ArrayList<Pair<Int, Int>>()
            var at = 0
            while (at + 4 <= piece.size) {
                val size = (word(piece, at) and 0xFFF) * 2
                require(size >= 8 && at + size <= piece.size)
                all += at to size
                at += size
            }
            require(at == piece.size)
            return all
        }

        private fun sync(b: ByteArray, at: Int) = 28 + if (b[at + 25].toInt() and 1 == 1) 2 + (b[at + 26].toInt() shr 4 and 15) * 2 else 0
        private fun word(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 8) or (b[at + 1].toInt() and 255)

        private fun whole(piece: ByteArray): Whole {
            val sync = sync(piece, 4)
            val speed = piece[8].toInt() shr 4 and 15
            require(speed and 7 <= 2)
            val b = Bits(piece, (4 + sync) * 8)
            class Word(val end: Int, val louder: Int?, val checked: Boolean)
            val words = List(piece[20].toInt() shr 4 and 15) { val flags = b.take(4); Word(b.take(12) * 2, if (flags and 8 != 0) b.take(16) else null, flags and 2 != 0) }
            require(words.size in 1..4)
            val sound = b.at / 8
            var from = 0
            val layers = words.map { w ->
                val start = (sound + from) * 8 + 2
                b.at = start - 2
                require(b.take(2) == 3 && b.take(14) in 0x31EA..0x31EC)
                val time = b.take(16); val first = b.take(4); val last = b.take(4); val mixed = b.take(4)
                b.at = start + MOST
                val most = b.take(5)
                val length = LONG + 16 + 6 * (mixed + 1)
                b.at = start + length
                require(last >= first && over(length) { b.bit(start + it) } == b.take(8))
                Layer(piece, start, length, w.end - from, time, first, last, most, w.louder, w.checked).also { from = w.end }
            }
            return Whole(word(piece, 2), piece.copyOfRange(4, 4 + sync), 40 shl (speed and 7), (if (speed and 8 != 0) 44_100 else 48_000) shl (speed and 7), layers, sound)
        }

        private fun set(b: ByteArray, at: Int, to: Int) { val m = 0x80 shr (at and 7); b[at shr 3] = (if (to != 0) b[at shr 3].toInt() or m else b[at shr 3].toInt() and m.inv()).toByte() }

        /** What's left over of [n] bits, for a layer's description. */
        private inline fun over(n: Int, bit: (Int) -> Int): Int { var c = 0; for (i in 0 until n) { c = c shl 1 or bit(i); if (c and 0x100 != 0) c = c xor 0x11D }; return c }

        /** And for the whole of a layer. */
        private fun check(b: ByteArray, n: Int): Int {
            var c = 0x3C
            for (i in 0 until n - 1) { c = c xor (b[i].toInt() and 255); repeat(8) { c = if (c and 0x80 != 0) (c shl 1 xor 0x63) and 255 else c shl 1 } }
            return c xor (b[n - 1].toInt() and 255)
        }

        private fun nibble(b: ByteArray, n: Int): Int { var p = 0; for (i in 0 until n) p = p xor b[i].toInt(); return p shr 4 xor p and 15 }
    }
}
