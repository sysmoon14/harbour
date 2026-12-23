package dev.sysmoon.harbour.core

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.TimeZone

/** Small phrases used in more than one place. */
object Say {
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val day = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)
    private val date = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

    /** When something was, as briefly as it can be said without being misleading: "18:38", "Mon 18:38" or "2 Dec". */
    fun since(at: Long, now: Long, zone: TimeZone): String {
        val then = Instant.ofEpochMilli(at).atZone(zone.toZoneId())
        val days = ChronoUnit.DAYS.between(then.toLocalDate(), Instant.ofEpochMilli(now).atZone(zone.toZoneId()).toLocalDate())
        return when { days <= 0L -> time.format(then); days < 6L -> day.format(then); else -> date.format(then) }
    }
}
