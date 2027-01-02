package dev.sysmoon.harbour.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Music waiting to be heard. Each piece came with the moment it's for, and this hands them out so that it is: a silence before
 * the first of it, the start cut off what's late, and after that a single step added or left out now and then, which nobody
 * hears, to stay with the server's clock. Sixteen bit sound, [channels] at a time.
 */
class Reel(val rate: Int, private val channels: Int) {
    private class Piece(val at: Long, val body: ByteArray, var from: Int)
    private val pieces = ArrayDeque<Piece>()
    private val step = channels * 2
    /** In time, and only to be kept so. */
    private var steady = false
    private var out = 0.0

    /** How far out the last piece was, in millionths of a second. Late is more than nothing. */
    @Volatile var late = 0L
        private set
    /** How often it had to jump to where it should be. */
    var jumps = 0
        private set

    /** There's only ever so much of it kept: with nobody taking any away, the oldest goes. */
    @Synchronized fun add(at: Long, body: ByteArray, from: Int) {
        pieces += Piece(at, body, from)
        held += body.size
        while (held > most && pieces.size > 1) gone(pieces.first())
    }
    private var held = 0L
    /** A minute of it, which is more than is ever sent ahead. */
    private val most = rate.toLong() * step * 60
    private fun gone(p: Piece) { pieces.removeFirst(); held -= p.body.size }

    @Synchronized fun clear(since: Long? = null) {
        if (since == null) { pieces.clear(); steady = false } else pieces.removeAll { it.at >= since }
        held = pieces.sumOf { it.body.size.toLong() }
    }

    val empty get() = synchronized(this) { pieces.isEmpty() }

    /** The loudspeaker ran dry, or was stopped: the next piece has to find its place again. */
    @Synchronized fun lost() { steady = false }

    /** What to play next, when that will be heard at [heard] by this TV's clock, or null with nothing to play. [due] says when a piece is for, by the same clock. */
    @Synchronized fun next(heard: Long, due: (Long) -> Long): ByteArray? {
        var skipped = 0L
        while (true) {
            val p = pieces.firstOrNull() ?: return null
            val frames = (p.body.size - p.from) / step
            if (frames == 0) { gone(p); continue }
            val off = heard - due(p.at) + skipped
            late = off
            if (steady) {
                out += (off - out) * 0.08
                if (abs(out) < FAR && abs(off) < FAR * 4) { gone(p); return keep(p, frames) }
                steady = false
            }
            val away = (abs(off) * rate / 1_000_000).toInt()
            if (off < 0 && away > 0) return ByteArray(minOf(away, rate / 50) * step)
            if (away >= frames) { gone(p); continue }
            jumps++; steady = true; out = 0.0
            gone(p)
            return p.body.copyOfRange(p.from + away * step, p.from + frames * step).also(::rise)
        }
    }

    /** From nothing, in a few thousandths of a second: sound that starts in the middle of a wave clicks. */
    private fun rise(b: ByteArray) {
        val over = minOf(rate / 200, b.size / step)
        for (i in 0 until over) for (c in 0 until channels) put(b, i, c, get(b, i, c) * i / over)
    }

    /** As it is, or with a few steps joined or doubled, spread through the piece. */
    private fun keep(p: Piece, frames: Int): ByteArray {
        val by = if (abs(out) < NEAR) 0 else (abs(out) * rate / 1_000_000).roundToInt().coerceIn(1, maxOf(1, frames / 400))
        if (by == 0 || frames < by * 4) return if (p.from == 0) p.body else p.body.copyOfRange(p.from, p.from + frames * step)
        val drop = out > 0
        val whole = if (drop) frames - by else frames + by
        val b = ByteArray(whole * step)
        var to = 0; var at = 0
        val every = frames / by
        for (n in 0 until by) {
            // The middle of each stretch is where it's joined.
            val until = n * every + every / 2
            System.arraycopy(p.body, p.from + at * step, b, to * step, (until - at) * step); to += until - at; at = until
            for (c in 0 until channels) {
                val mean = (sample(p, at, c) + sample(p, at + 1, c)) / 2
                if (drop) put(b, to, c, mean) else { put(b, to, c, sample(p, at, c)); put(b, to + 1, c, mean) }
            }
            if (drop) { to++; at += 2 } else { to += 2; at++ }
        }
        System.arraycopy(p.body, p.from + at * step, b, to * step, (frames - at) * step)
        out += (if (drop) -by else by) * 1_000_000.0 / rate
        return b
    }

    private fun sample(p: Piece, frame: Int, c: Int): Int = (p.from + frame * step + c * 2).let { (p.body[it].toInt() and 0xFF) or (p.body[it + 1].toInt() shl 8) }
    private fun get(b: ByteArray, frame: Int, c: Int): Int = (frame * step + c * 2).let { (b[it].toInt() and 0xFF) or (b[it + 1].toInt() shl 8) }
    private fun put(b: ByteArray, frame: Int, c: Int, v: Int) { val i = frame * step + c * 2; b[i] = v.toByte(); b[i + 1] = (v shr 8).toByte() }

    private companion object {
        /** Close enough, and too far to walk back, in millionths of a second. */
        const val NEAR = 200.0
        const val FAR = 15_000.0
    }
}
