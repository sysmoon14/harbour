package dev.sysmoon.harbour.core

/** What the home screen does when nobody is pressing anything: first the cards move aside, then they go altogether. */
object Idling {
    /** In seconds. Nought is never. */
    val ASIDE = listOf(5, 10, 20, 30, 60, 0)
    /** In minutes. */
    val AWAY = listOf(1, 2, 3, 5, 10, 30, 0)
    const val ASIDE_USUAL = 10
    const val AWAY_USUAL = 3

    /** Whose screens show pictures from the film or show they are on. */
    enum class Art(val label: String) { ALL("On"), CHILD("Only for a child"), OFF("Off") }

    fun seconds(n: Int) = if (n == 0) "Never" else if (n == 60) "1 minute" else "$n seconds"
    fun minutes(n: Int) = if (n == 0) "Never" else if (n == 1) "1 minute" else "$n minutes"
    /** The next choice along, for a button that goes round them. */
    fun after(all: List<Int>, now: Int) = all[(all.indexOf(now) + 1) % all.size]
}
