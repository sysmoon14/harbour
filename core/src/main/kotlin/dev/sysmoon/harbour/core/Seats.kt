package dev.sysmoon.harbour.core

/**
 * Who is which player when several controllers are in use. Whoever is new takes the first empty seat, so one that takes over
 * from a flat battery is the same player. One that drops out and comes back has its own seat again if nobody has taken it, so
 * two that go at once and come back the other way round don't swap. Main thread.
 */
class Seats(private val most: Int = 16) {
    private val taken = BooleanArray(most)
    private val was = HashMap<String, Int>()

    /** The seat for [who], counting from nought, or -1 when they are all taken. Two alike enough to have one name still get a seat each. */
    fun take(who: String): Int {
        val seat = was[who]?.takeIf { !taken[it] } ?: taken.indexOfFirst { !it }
        if (seat < 0) return -1
        taken[seat] = true
        was[who] = seat
        return seat
    }

    fun leave(seat: Int) { if (seat in 0 until most) taken[seat] = false }

    /** Everybody has got up, but may be back: the stream is starting again. */
    fun clear() = taken.fill(false)
}
