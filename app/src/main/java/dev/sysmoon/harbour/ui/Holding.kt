package dev.sysmoon.harbour.ui

import dev.sysmoon.harbour.HomeActivity
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Cast
import dev.sysmoon.harbour.core.GameCards
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Prompt
import dev.sysmoon.harbour.core.Source

/** Most of what can be done with something is behind holding OK, which nobody would guess. This is which cards have anything there, and how they're told. */
object Holding {
    /** What holding OK on [card] is for, or nothing if it only does what pressing it does. [home] is the home screen: it isn't for an app that was found by searching. */
    fun hint(card: Card, home: Boolean = true): String = when (card.kind) {
        CardKind.TITLE -> MORE
        CardKind.APP -> if (home) "Hold [OK] Options" else ""
        CardKind.CHANNEL -> if (card.id.startsWith("live:") || card.id.startsWith("tv:")) "Hold [OK] Later" else ""
        CardKind.GAME -> if (GameCards.id(card) != null) MORE else ""
        CardKind.MUSIC -> MORE
        CardKind.COLLECTION -> if (!card.id.startsWith(Cast.CARD) && Hub.silo.can("shuffle ${Source.inside(card).mix}")) MORE else ""
        else -> ""
    }

    /** What both do. */
    fun does(card: Card, home: Boolean = true): String {
        val said = card.does
        // An app says so itself, wherever it is.
        if (HOLD in said) return if (home || card.kind != CardKind.APP) said else said.split(Prompt.GAP).filterNot { HOLD in it }.joinToString(Prompt.GAP)
        return if ("[OK]" in said) Prompt.line(said, hint(card, home)) else said
    }

    /** Whether the home screen says so too. It's kept clear of anything about buttons, so only until somebody has done it a few times and knows. */
    val learning get() = Hub.prefs.getInt(HomeActivity.HELD, 0) < KNOWN

    /** What the home screen says under what a card is: nothing about the buttons unless they've been [told] something needs doing, or it's holding OK and nobody knows yet. */
    fun home(card: Card, told: Boolean): String = if (told) card.does else Prompt.line(Prompt.bare(card.does), if (learning) does(card).split(Prompt.GAP).firstOrNull { HOLD in it }.orEmpty() else "")

    private const val KNOWN = 3
    private const val HOLD = "Hold ["
    private const val MORE = "Hold [OK] More"
}
