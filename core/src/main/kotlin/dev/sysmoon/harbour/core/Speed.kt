package dev.sysmoon.harbour.core

/** The last few hundred timings, for percentiles. Written on one thread, read from any. */
class Timings(private val size: Int = 512) {
    private val ring = FloatArray(size)
    private var count = 0

    @Synchronized fun add(ms: Float) { ring[count++ % size] = ms }
    @Synchronized fun clear() { count = 0 }
    val total: Int @Synchronized get() = count

    @Synchronized fun percentile(p: Int): Float {
        val n = minOf(count, size)
        if (n == 0) return 0f
        val sorted = ring.copyOf(n).apply { sort() }
        return sorted[((n - 1) * p / 100f + 0.5f).toInt().coerceAtMost(n - 1)]
    }
}

/**
 * Decides whether this TV can afford moving backgrounds.
 *
 * Only frames drawn while someone is pressing buttons count. If one in ten runs
 * over a frame and a half with an aerial playing, twice in a row, aerials are
 * switched off here and photos take over.
 */
class AerialGuard(private val frameMs: Float) {
    private var frames = 0
    private var late = 0
    private var strikes = 0
    var tooSlow = false
        private set

    /** True at the moment the verdict turns. */
    fun frame(ms: Float, aerialPlaying: Boolean, navigating: Boolean): Boolean {
        if (tooSlow || !aerialPlaying || !navigating) return false
        frames++
        if (ms > frameMs * 1.5f) late++
        if (frames < WINDOW) return false
        strikes = if (late * 10 >= frames) strikes + 1 else 0
        frames = 0
        late = 0
        if (strikes < 2) return false
        tooSlow = true
        return true
    }

    companion object { const val WINDOW = 90 }
}
