package dev.sysmoon.harbour.core

import java.net.URLDecoder

/**
 * What an address points to, for whatever opens one: Home Assistant, a card held to the TV, another app.
 *
 *     harbour://tvg/BBCOne.uk      a channel by its guide ID, which lasts longest
 *     harbour://name/BBC One       or by its name
 *     harbour://number/101         or its number in the guide
 *     harbour://channel/<id>       or as Harbour knows it. With ?tvg=<guide ID> it's still found after the playlist changes
 *     harbour://stream/<id>        that very stream, and none of the channel's others
 *     harbour://last               whatever was on last
 *     harbour://guide              the TV guide
 *     harbour://football           the football, or with /<id> one match
 *
 * Those that begin ferry:// do the same. Live TV was once an app of that name, and whatever was made to open it still works.
 */
sealed class Called {
    /** One of these, the first there is. */
    data class Channel(val said: List<String>) : Called()
    data object Last : Called()
    data object Guide : Called()
    data class Football(val match: String?) : Called()

    companion object {
        fun of(address: String): Called? {
            val (kind, rest) = address.split("://", limit = 2).takeIf { it.size == 2 } ?: return null
            if (kind.lowercase() !in KINDS) return null
            val path = rest.substringBefore('#').substringBefore('?').split('/', limit = 2)
            val what = path.getOrNull(1)?.trim('/')?.let(::plain)?.takeIf { it.isNotEmpty() }
            val also = rest.substringAfter('?', "").split('&').firstOrNull { it.startsWith("tvg=") }?.removePrefix("tvg=")?.let(::plain)?.takeIf { it.isNotEmpty() }
            fun channel(said: String) = what?.let { Channel(listOfNotNull("$said$it", also?.let { t -> "tvg:$t" })) }
            return when (path[0].lowercase()) {
                "channel" -> channel("id:")
                "stream" -> channel("id:=")
                "tvg" -> channel("tvg:")
                "number" -> channel("number:")
                "name" -> channel("name:")
                "last" -> Last
                "guide" -> Guide
                "football", "sports" -> Football(what)
                else -> null
            }
        }

        // A plus is only ever a plus here: Film4+1.
        private fun plain(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s).trim()
        private val KINDS = setOf("harbour", "ferry")
    }
}
