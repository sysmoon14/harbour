package dev.sysmoon.harbour.core

import kotlin.math.abs

/**
 * What the music server's clock says, worked out from asking it the time. Everything that plays together goes by that one clock,
 * so this has to be right to well under a thousandth of a second. It's the filter Sendspin asks for: it follows both how far
 * apart the two clocks are and how fast they drift, and trusts an answer less the longer it took to come. Microseconds throughout.
 */
class Pulse {
    /** Where the two clocks stood, last time anyone looked. */
    private class Mark(val at: Long, val apart: Double, val drift: Double)
    @Volatile private var mark = Mark(0, 0.0, 0.0)

    var count = 0
        private set
    private var last = 0L
    private var apart = 0.0
    private var drift = 0.0
    private var doubt = Double.POSITIVE_INFINITY
    private var both = 0.0
    private var doubtDrift = 0.0

    /** The time was asked at [asked] and the answer came at [heard], here; there, the question came at [got] and the answer left at [told]. */
    class Answer(asked: Long, got: Long, told: Long, val heard: Long) {
        val apart = ((got - asked) + (told - heard)) / 2
        val doubt = ((heard - asked) - (told - got)) / 2
    }

    fun take(a: Answer) {
        if (a.heard <= last || a.doubt <= 0) return
        val dt = (a.heard - last).toDouble(); last = a.heard
        val noise = (a.doubt * 0.5).let { it * it }
        when (count) {
            0 -> { apart = a.apart.toDouble(); doubt = noise }
            1 -> { drift = (a.apart - apart) / dt; apart = a.apart.toDouble(); doubtDrift = (doubt + noise) / (dt * dt); doubt = noise }
            else -> {
                val guess = apart + drift * dt
                var d = doubt + 2 * both * dt + doubtDrift * dt * dt
                var b = both + doubtDrift * dt
                var dd = doubtDrift + dt * 1e-22
                val out = a.apart - guess
                // A clock that was changed, or a network that was: what was known counts for less.
                if (count >= 100 && abs(out) > a.doubt * 3.0) { d *= 4.0; b *= 4.0; dd *= 4.0 }
                val trust = 1.0 / (d + noise); val gain = d * trust; val lean = b * trust
                apart = guess + gain * out; drift += lean * out
                doubtDrift = dd - lean * b; both = b - lean * d; doubt = d - gain * d
            }
        }
        if (count < 100) count++
        // A drift no bigger than its own doubt is only noise.
        mark = Mark(last, apart, if (count > 2 && drift * drift > 4.0 * doubtDrift) drift else 0.0)
    }

    /** When it will be [there] by the server's clock, by this TV's. */
    fun here(there: Long): Long = mark.let { m -> Math.round((there - m.apart + m.drift * m.at) / (1.0 + m.drift)) }
    /** And the other way about. */
    fun there(here: Long): Long = mark.let { m -> here + Math.round(m.apart + m.drift * (here - m.at)) }
}
