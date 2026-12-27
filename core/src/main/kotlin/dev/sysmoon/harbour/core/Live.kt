package dev.sysmoon.harbour.core

import org.json.JSONObject

/** One stream Ferry says will do for a channel, and the name to give when asking for it. */
data class Stream(val id: String, val url: String, val agent: String)

/** Why a channel isn't playing behind its card, as the phone page says it. */
enum class Snag(val said: String) {
    PLAYING("Ferry was playing something itself"),
    FULL("the TV account had no stream to spare"),
    NONE("it has no stream that would do"),
    OLD("Ferry needs updating"),
    SILENT("Ferry didn't answer"),
    REFUSED("the provider turned it down"),
    GONE("the provider hasn't got it"),
    LATE("no picture came"),
    HDR("it would have switched the TV to HDR"),
    BROKEN("this TV couldn't play it"),
    DROPPED("it stopped part way"),
}

/**
 * When a channel may play behind its card, and what to do when it won't. Nobody asked for the picture, so nothing here is ever
 * worth a message, or many goes: what was behind the menus simply stays there.
 */
class LiveRules(private val clock: () -> Long) {
    private val left = HashMap<String, Long>()
    private var allLeft = Long.MIN_VALUE

    fun may(channel: String): Boolean = clock().let { now -> now >= allLeft && now >= (left[channel] ?: Long.MIN_VALUE) }

    /** Have another go in [ms], without the stream that was tried if [other]. */
    data class Again(val ms: Long, val other: Boolean)

    /** What to do about [snag] on a [channel], [before] being what has gone wrong already since it was stopped on. Null leaves it, for a while. */
    fun after(snag: Snag, channel: String, before: List<Snag> = emptyList()): Again? {
        val times = before.count { it == snag }
        when (snag) {
            // Just left, it takes a moment to let go of its stream.
            Snag.PLAYING -> if (times < 3) return Again(1_000, other = false) else rest(10_000)
            // The provider takes a few seconds to notice that the last channel has been let go.
            Snag.FULL -> if (times < 1) return Again(2_500, other = false) else rest(60_000)
            in STREAMS -> if (before.none { it in STREAMS }) return Again(0, other = true) else rest(2 * 60_000, channel)
            Snag.DROPPED -> if (times < 2) return Again(1_000, other = false) else rest(2 * 60_000, channel)
            Snag.NONE -> rest(10 * 60_000, channel)
            Snag.OLD -> rest(10 * 60_000)
            else -> rest(15_000)
        }
        return null
    }

    /** Starts afresh: it has just been turned on, or Ferry may have been updated. */
    fun forget() { left.clear(); allLeft = Long.MIN_VALUE }

    private fun rest(ms: Long, channel: String? = null) { val until = clock() + ms; if (channel == null) allLeft = until else left[channel] = until }

    /** About the stream that was tried, so another may do better. */
    private val STREAMS = setOf(Snag.REFUSED, Snag.GONE, Snag.LATE, Snag.HDR, Snag.BROKEN)
}

object LiveTv {
    /** Ferry's answer: something to play, or why not. */
    fun of(json: String): Pair<Stream?, Snag?> {
        val o = JSONObject(json)
        fun s(key: String) = o.optString(key).takeIf { it != "null" }.orEmpty()
        if (s("url").isNotEmpty()) return Stream(s("id"), s("url"), s("agent")) to null
        return null to when (s("why")) { "playing" -> Snag.PLAYING; "full" -> Snag.FULL; else -> Snag.NONE }
    }

    /** What the provider meant by [code]. Only [Snag.GONE] is the stream's own fault. */
    fun refused(code: Int): Snag = when (code) {
        429, 458 -> Snag.FULL
        404, 410, in 500..599 -> Snag.GONE
        else -> Snag.REFUSED
    }

    /** The code in what Android says about an answer it won't pass on, as it does with a 407. */
    fun code(message: String?): Int? = message?.let { Regex("""\((\d{3})\)""").find(it) }?.groupValues?.get(1)?.toInt()
}
