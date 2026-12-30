package dev.sysmoon.harbour.core

import kotlin.math.roundToInt
import kotlin.random.Random

/** A drawn scene for a child's screen, and when it is for. */
data class Toy(val name: String, val day: Boolean, val night: Boolean)

object Toys {
    /** One scene to a line: its name, then day, night or any. */
    fun list(text: String): List<Toy> = text.lines().map { it.trim().split(' ') }.filter { it.size == 2 }.map { (name, at) -> Toy(name, at != "night", at != "day") }

    /** The sleepy ones are for the evening. */
    fun night(hour: Int) = hour >= 18 || hour < 6

    /** The next scene for this time of day, and not the [last] one twice. [keep] puts the last one back if it still suits. */
    fun next(all: List<Toy>, hour: Int, last: String?, keep: Boolean, random: Random = Random): Toy? {
        val now = all.filter { if (night(hour)) it.night else it.day }.ifEmpty { all }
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
        CardKind.GAME -> if (card.now.isEmpty()) "Game" else card.now
        CardKind.LINK, CardKind.INPUT, CardKind.WISH, CardKind.MATCH, CardKind.MUSIC -> card.meta
    }

    /** True when the card's hint is about the OK button. */
    fun presses(card: Card) = card.hint.startsWith("[OK] ")

    /** The whole of it, with the button. */
    fun hint(card: Card): String = if (presses(card)) "[OK] ${does(card)}" else card.hint

    fun does(card: Card): String = if (!presses(card)) card.hint else when (card.kind) {
        CardKind.TITLE -> if (card.silo?.type == "movie") "Have a look" else "See the episodes"
        CardKind.CHANNEL -> "Watch"
        CardKind.COLLECTION -> "Look inside"
        CardKind.APP -> "Open"
        CardKind.GAME -> if (card.now.isEmpty()) "Play" else "Keep playing"
        CardKind.LINK, CardKind.INPUT, CardKind.WISH, CardKind.MATCH, CardKind.MUSIC -> card.hint.substringBefore(Prompt.GAP).removePrefix("[OK] ")
    }

    fun left(seconds: Double): String {
        val m = (seconds / 60).roundToInt().coerceAtLeast(1)
        fun of(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"
        return listOfNotNull(if (m >= 60) of(m / 60, "hour") else null, if (m % 60 > 0) of(m % 60, "minute") else null).joinToString(" ") + " left"
    }
}
