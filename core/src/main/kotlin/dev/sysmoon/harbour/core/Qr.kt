package dev.sysmoon.harbour.core

/**
 * A QR code for a short address: dark squares are true. Made here because it is one page of arithmetic
 * (ISO 18004, bytes only, the "M" amount of repair) and a library for it would be bigger than the rest of set-up.
 */
class Qr private constructor(val size: Int, private val dark: BooleanArray) {
    operator fun get(x: Int, y: Int) = dark[y * size + x]

    companion object {
        /** For each size: bytes of repair in each block, how many blocks, and bytes of data in each. */
        private val SHAPES = listOf(Triple(10, 1, 16), Triple(16, 1, 28), Triple(26, 1, 44), Triple(18, 2, 32), Triple(24, 2, 43), Triple(16, 4, 27))

        fun of(text: String): Qr {
            val bytes = text.toByteArray()
            val version = 1 + SHAPES.indexOfFirst { (_, blocks, each) -> bytes.size + 2 <= blocks * each }
            require(version > 0) { "Too long for a QR code: ${bytes.size} bytes" }
            val (repair, blocks, each) = SHAPES[version - 1]
            // The kind of data, how much, the data, and padding to the end.
            val bits = Bits()
            bits.add(4, 4); bits.add(bytes.size, 8)
            bytes.forEach { bits.add(it.toInt() and 255, 8) }
            bits.add(0, minOf(4, blocks * each * 8 - bits.size))
            while (bits.size % 8 != 0) bits.add(0, 1)
            var pad = 0xEC
            while (bits.size < blocks * each * 8) { bits.add(pad, 8); pad = pad xor (0xEC xor 0x11) }
            val data = List(blocks) { b -> IntArray(each) { bits.byte(b * each + it) } }
            val more = data.map { mend(it, repair) }
            val all = Bits()
            for (i in 0 until each) data.forEach { all.add(it[i], 8) }
            for (i in 0 until repair) more.forEach { all.add(it[i], 8) }
            return (0..7).map { Board(version).apply { fill(all, it); sign(it) } }.minBy { it.untidy() }.let { Qr(it.n, it.dark) }
        }

        // Sums in the field of 256 that the repair bytes are worked out in.
        private val EXP = IntArray(512)
        private val LOG = IntArray(256)
        init {
            var x = 1
            for (i in 0 until 255) { EXP[i] = x; LOG[x] = i; x = x shl 1; if (x > 255) x = x xor 0x11D }
            for (i in 255 until 512) EXP[i] = EXP[i - 255]
        }
        private fun times(a: Int, b: Int) = if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

        private fun mend(data: IntArray, count: Int): IntArray {
            var by = intArrayOf(1)
            for (i in 0 until count) by = IntArray(by.size + 1).also { next -> by.forEachIndexed { j, c -> next[j] = next[j] xor c; next[j + 1] = next[j + 1] xor times(c, EXP[i]) } }
            val left = data.copyOf(data.size + count)
            for (i in data.indices) { val lead = left[i]; for (j in by.indices) left[i + j] = left[i + j] xor times(by[j], lead) }
            return left.copyOfRange(data.size, left.size)
        }
    }

    private class Bits {
        private val all = ArrayList<Boolean>()
        val size get() = all.size
        fun add(value: Int, count: Int) { for (i in count - 1 downTo 0) all += value shr i and 1 == 1 }
        operator fun get(i: Int) = all.getOrElse(i) { false }
        fun byte(n: Int) = (0..7).fold(0) { v, i -> v * 2 + if (this[n * 8 + i]) 1 else 0 }
    }

    private class Board(version: Int) {
        val n = 17 + 4 * version
        val dark = BooleanArray(n * n)
        /** Squares that belong to the pattern rather than the data. */
        private val taken = BooleanArray(n * n)

        private fun set(x: Int, y: Int, on: Boolean) { if (x in 0 until n && y in 0 until n) { dark[y * n + x] = on; taken[y * n + x] = true } }

        init {
            for (i in 0 until n) { set(i, 6, i % 2 == 0); set(6, i, i % 2 == 0) }
            for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) for (dy in -4..4) for (dx in -4..4) maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)).let { set(cx + dx, cy + dy, it != 2 && it != 4) }
            if (version > 1) for (dy in -2..2) for (dx in -2..2) set(n - 7 + dx, n - 7 + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
            sign(0)
        }

        /** Which mask was used, twice over, so that it can be read whatever is covered up. */
        fun sign(mask: Int) {
            var rest = mask
            repeat(10) { rest = rest shl 1 xor (rest shr 9) * 0x537 }
            val bits = (mask shl 10 or rest) xor 0x5412
            fun bit(i: Int) = bits shr i and 1 == 1
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
            for (i in 9..14) set(14 - i, 8, bit(i))
            for (i in 0..7) set(n - 1 - i, 8, bit(i))
            for (i in 8..14) set(8, n - 15 + i, bit(i))
            set(8, n - 8, true)
        }

        fun fill(bits: Bits, mask: Int) {
            var i = 0
            var right = n - 1
            while (right > 0) {
                if (right == 6) right--
                val up = (right + 1) and 2 == 0
                for (step in 0 until n) for (x in intArrayOf(right, right - 1)) {
                    val y = if (up) n - 1 - step else step
                    if (taken[y * n + x]) continue
                    dark[y * n + x] = bits[i++] != when (mask) {
                        0 -> (x + y) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (x + y) % 3 == 0
                        4 -> (y / 2 + x / 3) % 2 == 0
                        5 -> x * y % 2 + x * y % 3 == 0
                        6 -> (x * y % 2 + x * y % 3) % 2 == 0
                        else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                    }
                }
                right -= 2
            }
        }

        /** How hard it would be to read: long runs, blocks, and anything that looks like a corner. */
        fun untidy(): Int {
            var bad = 0
            fun at(a: Int, b: Int, across: Boolean) = if (across) dark[a * n + b] else dark[b * n + a]
            for (across in listOf(true, false)) for (a in 0 until n) {
                var run = 1
                for (b in 1..n) if (b < n && at(a, b, across) == at(a, b - 1, across)) run++ else { if (run >= 5) bad += run - 2; run = 1 }
                for (b in 0..n - 11) for (corner in CORNERS) if (corner.indices.all { at(a, b + it, across) == corner[it] }) bad += 40
            }
            for (y in 0 until n - 1) for (x in 0 until n - 1) { val c = dark[y * n + x]; if (dark[y * n + x + 1] == c && dark[(y + 1) * n + x] == c && dark[(y + 1) * n + x + 1] == c) bad += 3 }
            return bad + kotlin.math.abs(dark.count { it } * 20 - n * n * 10) / (n * n) * 10
        }

        private companion object { val CORNERS = listOf("10111010000", "00001011101").map { s -> s.map { it == '1' } } }
    }
}
