package dev.sysmoon.harbour.core

import org.json.JSONObject
import java.io.IOException

/** What anybody on the network can say, before there's any knowing who they are. */
object Strangers {
    /** Far more than anything there is to say has. */
    private const val DEEP = 32
    /** All that a quote can come after. */
    private const val BEFORE = "{[:, \t\r\n"

    /**
     * What [text] says. JSON is read by going a step further in for each bracket inside another, so a few thousand of them would take down whatever
     * reads it, and the home screen with it. They're counted first. Only the strictest JSON will do, as a stray quote could hide the rest from the count.
     */
    fun json(text: String): JSONObject {
        var deep = 0
        var quoted = false
        var last = ' '
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (quoted) { if (c == '\\') i++ else if (c == '"') quoted = false }
            else when (c) {
                '"' -> { if (last !in BEFORE) refuse(); quoted = true }
                '{', '[' -> if (++deep > DEEP) refuse()
                '}', ']' -> deep--
                '\'', '/', '#' -> refuse()
            }
            last = c
        }
        return JSONObject(text)
    }

    private fun refuse(): Nothing = throw IOException("That couldn\u2019t be read")
}
