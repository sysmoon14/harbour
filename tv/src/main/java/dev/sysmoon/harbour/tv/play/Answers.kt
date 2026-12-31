package dev.sysmoon.harbour.tv.play

/** What a provider meant by the way it turned a stream down. */
object Answers {
    /** Plain-language reason for a playback failure; [other] when it wasn't the provider's doing. */
    fun describe(code: Int?, other: String, catchup: Boolean = false): String {
        return when (code) {
            null -> other
            401, 403 -> "provider refused the stream (HTTP $code) — check the account is active"
            404 -> if (catchup) "provider has no recording of this programme (HTTP 404)" else "stream not found (HTTP 404)"
            407 -> "provider turned the stream down (HTTP 407)"
            429, 458 -> "your TV account is in use, probably on another TV (HTTP $code)"
            in 500..599 -> "provider server error (HTTP $code)"
            else -> "HTTP $code from provider"
        }
    }

    /** What the provider answered, if that's what went wrong. [known] reads it from the player's own errors. Android reports a 407 without its code. */
    fun httpCode(error: Throwable, known: (Throwable) -> Int? = { null }): Int? = generateSequence(error) { it.cause }.firstNotNullOfOrNull { cause ->
        known(cause) ?: (cause as? java.net.ProtocolException)?.message?.let { Regex("""\((\d{3})\)""").find(it) }?.groupValues?.get(1)?.toInt()
    }
}
