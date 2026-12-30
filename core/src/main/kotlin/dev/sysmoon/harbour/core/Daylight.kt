package dev.sysmoon.harbour.core

import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Roughly when it's dark out. Nobody is asked where they are: it's as if everyone lived as far north as London, and in the middle of their time zone. */
object Daylight {
    private const val NORTH = 52.0

    /** Half of the day's light, in hours. */
    internal fun half(day: Int): Double {
        val tilt = Math.toRadians(-23.44) * cos(2 * Math.PI * (day + 10) / 365.0)
        // The sun is up until its top edge has gone, a little lower than flat.
        val edge = (sin(Math.toRadians(-.83)) - sin(Math.toRadians(NORTH)) * sin(tilt)) / (cos(Math.toRadians(NORTH)) * cos(tilt))
        return Math.toDegrees(acos(edge.coerceIn(-1.0, 1.0))) / 15.0
    }

    /** The sun has set, or isn't up yet. */
    fun over(now: ZonedDateTime): Boolean {
        val summer = now.zone.rules.getDaylightSavings(now.toInstant()).toMinutes() / 60.0
        val hour = now.hour + now.minute / 60.0 - summer
        return kotlin.math.abs(hour - 12.0) > half(now.dayOfYear)
    }
}
