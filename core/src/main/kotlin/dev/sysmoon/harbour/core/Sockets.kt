package dev.sysmoon.harbour.core

/** One of the TV's own sockets. [port] is the TV's name for it; [name] is yours, or that of whatever is plugged in. */
data class Socket(val id: String, val port: String, val name: String, val on: Boolean)

object Sockets {
    /** Some TVs keep which icon they show with the name: "Game Console&GAME_CONSOLE". */
    private val ICON = Regex("&[A-Z0-9_]+$")

    /** Always in the TV's own order, so each one is where it was yesterday. */
    fun cards(sockets: List<Socket>): List<Card> = sockets.sortedWith(compareBy({ it.port.filter(Char::isDigit).toIntOrNull() ?: 99 }, { it.id })).map { s ->
        val name = s.name.replace(ICON, "").trim().ifEmpty { s.port }
        val named = !name.equals(s.port, ignoreCase = true)
        Card("input:" + s.id, CardKind.INPUT, name, "Input", listOfNotNull(if (named) s.port else null, if (s.on) "Switched on" else "Nothing on at the moment").joinToString(" \u00b7 "),
            "OK switches to it", big = name, colour = 0xFF1B2F4A.toInt(), target = s.id, now = listOfNotNull(if (named) s.port else null, if (s.on) "On" else null).joinToString(" \u00b7 "))
    }
}
