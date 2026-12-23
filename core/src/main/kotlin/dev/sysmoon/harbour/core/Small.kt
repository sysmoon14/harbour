package dev.sysmoon.harbour.core

import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A drawn scene for a child's screen: what's behind, a friendly character, and
 * whatever the character stands behind. The numbers are where the last two go
 * on the 1920 by 1080 grid.
 */
data class Toy(val name: String, val night: Boolean, val friendX: Int, val friendY: Int, val frontX: Int, val frontY: Int) {
    val hasFront get() = frontX >= 0
}

object Toys {
    /** One scene to a line: its name, day or night, and its two places. A dash is for nothing in front. */
    fun list(text: String): List<Toy> = text.lines().map { it.trim().split(' ') }.filter { it.size == 6 }.map { p ->
        Toy(p[0], p[1] == "night", p[2].toInt(), p[3].toInt(), p[4].toIntOrNull() ?: -1, p[5].toIntOrNull() ?: -1)
    }

    /** The sleepy ones are for the evening. */
    fun night(hour: Int) = hour >= 18 || hour < 6

    /** The next scene for this time of day, and not the [last] one twice. [keep] puts the last one back if it still suits. */
    fun next(all: List<Toy>, hour: Int, last: String?, keep: Boolean, random: Random = Random): Toy? {
        val now = all.filter { it.night == night(hour) }.ifEmpty { all }
        if (keep) now.firstOrNull { it.name == last }?.let { return it }
        return (now.filter { it.name != last }.ifEmpty { now }).randomOrNull(random)
    }
}

/** What a card says to someone who is only just reading: how much is left, or what it is, and one short thing OK does. */
object Small {
    fun about(card: Card): String = when (card.kind) {
        CardKind.TITLE -> when {
            card.position > 0 && card.progress > 0f -> left(card.position / card.progress - card.position)
            card.silo?.type == "movie" -> "Film"
            card.silo?.type == "episode" -> "The next episode"
            card.silo != null -> "Lots of episodes"
            else -> ""
        }
        CardKind.CHANNEL -> if (card.now.isEmpty()) "" else "On now: ${card.now}"
        CardKind.COLLECTION -> card.meta.substringBefore(' ').toIntOrNull()?.let { "$it to choose from" }.orEmpty()
        CardKind.APP -> ""
        CardKind.LINK, CardKind.INPUT -> card.meta
    }

    /** True when the card's hint is about the OK button, which is then drawn rather than written. */
    fun presses(card: Card) = card.hint.startsWith("OK ")

    fun does(card: Card): String = if (!presses(card)) card.hint else when (card.kind) {
        CardKind.TITLE -> if (card.target.isEmpty()) "Look inside" else if (card.position > 0) "Carry on watching" else "Play"
        CardKind.CHANNEL -> "Watch"
        CardKind.COLLECTION -> "Look inside"
        CardKind.APP -> "Open"
        CardKind.LINK, CardKind.INPUT -> card.hint.removePrefix("OK ").replaceFirstChar(Char::uppercase)
    }

    fun left(seconds: Double): String {
        val m = (seconds / 60).roundToInt().coerceAtLeast(1)
        fun of(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"
        return listOfNotNull(if (m >= 60) of(m / 60, "hour") else null, if (m % 60 > 0) of(m % 60, "minute") else null).joinToString(" ") + " left"
    }
}
