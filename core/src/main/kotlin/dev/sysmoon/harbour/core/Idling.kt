package dev.sysmoon.harbour.core

/** What the home screen does when nobody is pressing anything: first everything dims, then it goes altogether. */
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
    /** The choice [by] places along, going round from the last to the first. From one that isn't a choice any more it's the first, or the last going back. */
    fun after(all: List<Int>, now: Int, by: Int = 1) = all[Math.floorMod(all.indexOf(now).let { if (it < 0 && by < 0) 0 else it } + by, all.size)]
}
