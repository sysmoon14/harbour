package dev.sysmoon.harbour.core

/** One stream that will do for a channel, and the name to give when asking for it. [straight]: it's never to be gone to by way of a VPN. */
data class Stream(val id: String, val url: String, val agent: String, val straight: Boolean = false)

/** One of a channel's languages, or its subtitles. */
data class Track(val id: String, val name: String, val on: Boolean)

/** What is reaching the TV, for whoever is curious, and for Home Assistant. Rates are in kilobits, and [ahead] is what's in hand, in milliseconds. */
data class Signal(val width: Int = 0, val height: Int = 0, val frames: Float = 0f, val rate: Int = 0, val hdr: Boolean = false, val picture: String = "", val sound: String = "",
    val speakers: Int = 0, val dropped: Int = 0, val ahead: Long = 0) {
    val lines: String get() = when { height <= 0 -> ""; height > 1100 -> "4K"; height > 720 -> "$height"; height > 576 -> "720"; else -> "SD" }

    /** "HD", "HDR", "5.1": as it's said beside a channel. */
    val badges: List<String> get() = listOfNotNull(
        if (height <= 0) null else if (height > 1100) "4K" else if (height >= 720) "HD" else "SD", if (hdr) "HDR" else null, when (speakers) { 6 -> "5.1"; 8 -> "7.1"; else -> null })

    /** All of it, a line at a time. */
    fun said(): List<Pair<String, String>> = listOf(
        "Picture" to if (height <= 0) "" else "$width \u00d7 $height" + if (frames > 0f) ", ${if (frames % 1f < .05f || frames % 1f > .95f) Math.round(frames).toString() else "%.2f".format(java.util.Locale.UK, frames)} a second" else "",
        "Made with" to listOf(picture, if (hdr) "HDR" else "").filter { it.isNotEmpty() }.joinToString(", "),
        "Sound" to listOf(sound, when (speakers) { 0 -> ""; 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$speakers channels" }).filter { it.isNotEmpty() }.joinToString(", "),
        "Arriving at" to if (rate <= 0) "" else "%.1f Mbit a second".format(java.util.Locale.UK, rate / 1000f),
        "In hand" to "%.1f seconds".format(java.util.Locale.UK, ahead / 1000f),
        "Pictures missed" to "$dropped").filter { it.second.isNotEmpty() }
}

/** How a picture that isn't the shape of the screen fills it. */
enum class Filling(val label: String, val about: String) {
    FIT("As it is", "The whole picture"),
    FILL("Stretched", "Stretched to fill the screen"),
    ZOOM("Enlarged", "Fills the screen, edges lost"),
}

/** Why a channel isn't playing behind its card, as the phone page says it. */
enum class Snag(val said: String) {
    FULL("the TV account had no stream to spare"),
    NONE("it has no stream that would do"),
    SILENT("live TV wasn't ready"),
    REFUSED("the provider turned it down"),
    GONE("the provider hasn't got it"),
    LATE("no picture came"),
    /** Nothing answered at all, which says as much about the TV's own connection as about whatever was asked for. */
    UNREACHED("it couldn't be reached"),
    HDR("it would have switched the TV to HDR"),
    BROKEN("this TV couldn't play it"),
    DROPPED("it stopped part way"),
    /** Live TV goes through a VPN, and that isn't there. It's nothing to do with the channel, or with any of its streams. */
    SHUT("the VPN isn't connected"),
    /** Nor is the server that has the VPN, or it won't let this TV through. */
    AWAY("Harbour channels isn't letting this TV through"),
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
            // The provider takes a few seconds to notice that the last channel has been let go.
            Snag.FULL -> if (times < 1) return Again(2_500, other = false) else rest(60_000)
            in STREAMS -> if (before.none { it in STREAMS }) return Again(0, other = true) else rest(2 * 60_000, channel)
            Snag.DROPPED -> if (times < 2) return Again(1_000, other = false) else rest(2 * 60_000, channel)
            // Once is that stream's. Twice is the connection, and then no other channel would do any better.
            Snag.UNREACHED -> if (before.none { it == snag || it in STREAMS }) return Again(0, other = true) else rest(15_000)
            Snag.NONE -> rest(10 * 60_000, channel)
            else -> rest(15_000)
        }
        return null
    }

    /** Starts afresh: it has just been turned on, or the channels have changed. */
    fun forget() { left.clear(); allLeft = Long.MIN_VALUE }

    private fun rest(ms: Long, channel: String? = null) { val until = clock() + ms; if (channel == null) allLeft = until else left[channel] = until }

    /** About the stream that was tried, so another may do better. */
    private val STREAMS = setOf(Snag.REFUSED, Snag.GONE, Snag.LATE, Snag.HDR, Snag.BROKEN)
}

/**
 * What to do when a channel somebody chose stops, or won't start. It was asked for, so unlike a picture behind the menus it is worth
 * as many goes as it has streams, and a word about what is happening.
 *
 * One that was on and has stopped is worth waiting for: most often it's the connection that has gone, and that comes back. So for about
 * a minute it isn't given up on, whatever goes wrong meanwhile. [clock] is in milliseconds.
 */
class Keeping(private val clock: () -> Long) {
    private var full = 0
    private var dropped = 0
    private var rounds = 0
    private var refused = 0
    private var unreached = 0
    private var silent = 0
    private var shut = 0
    private var shutAt: Long? = null
    /** How often it has stopped, and when it last did, or nothing was first to be reached. */
    private var stops = 0
    private var stopped: Long? = null
    private var alone: Long? = null
    /** Nothing answered, the last time it was asked for. */
    private var cut = false

    /** Have another go in [ms]: without the stream that was tried if [other], or from the best one again if [afresh]. */
    data class Next(val ms: Long, val say: String, val other: Boolean = false, val afresh: Boolean = false)

    /** It was on until a moment ago, so what goes wrong now is more likely the connection than the fault of any one stream. */
    val lately get() = stopped?.let { clock() - it < WORTH_MS } == true
    private val worthwhile get() = lately || alone?.let { clock() - it < WAKING_MS } == true
    /** It has been round every stream there is a few times, so there's nothing new in what goes wrong. */
    val weary get() = rounds > 2 || shut > 3

    /** It has played for long enough that whatever goes wrong next is something new. */
    fun steady() { full = 0; dropped = 0; rounds = 0; refused = 0; unreached = 0; silent = 0; shut = 0; shutAt = null; stops = 0; stopped = null; alone = null; cut = false }

    /** Null when there's nothing left to try. [often] is that it keeps happening, even if it has been steady in between. */
    fun after(snag: Snag, often: Boolean = false): Next? {
        if (snag == Snag.UNREACHED) { cut = true; if (alone == null) alone = clock() } else if (snag != Snag.NONE) cut = false
        return when (snag) {
            // The provider takes a few seconds to notice that the last channel has been let go.
            Snag.FULL -> if (full++ < 4 || lately) Next(2_500, "Your TV account is in use. Trying again\u2026") else null
            Snag.DROPPED -> {
                // Each time it comes back it's worth waiting for again. One that only ever comes for a moment isn't, for ever.
                if (stops++ < 4) stopped = clock()
                if (dropped++ < 1 && !often) Next(300, "It stopped. Starting it again\u2026") else Next(0, "It stopped. Trying another stream\u2026", other = true)
            }
            // Some turn a stream down for a moment when the last one has only just been let go, and then allow it. One that's really refused is again.
            Snag.REFUSED -> if (refused < PAUSES.size) Next(PAUSES[refused++], "Trying again\u2026") else Next(0, "Trying another stream\u2026", other = true)
            // The one they were watching is the one to go back to, so the others have to wait a moment for their turn.
            Snag.UNREACHED -> if (lately && unreached++ < 2) Next(1_500, LOST) else Next(0, if (stopped != null) LOST else "Trying another stream\u2026", other = true)
            Snag.NONE -> { val next = Next(pause(), if (cut && stopped != null) LOST else if (cut) "No answer. Trying again\u2026" else "Trying again\u2026", afresh = true); if (rounds++ < 2 || worthwhile) next else null }
            // It's still starting, and has no stream to give anybody yet.
            Snag.SILENT -> if (silent++ < 60) Next(1_000, "One moment\u2026") else null
            // No other stream would get any further. It usually comes back within seconds, but the server may be starting again, or the
            // internet may have gone. Nobody else has to be asked, so it's no trouble to go on for as long as somebody is likely to wait.
            Snag.SHUT, Snag.AWAY -> { val since = shutAt ?: clock().also { shutAt = it }; if (clock() - since < PATIENT_MS) Next(if (shut++ < 15) 2_000 else 5_000, lost(snag)) else null }
            else -> Next(0, "Trying another stream\u2026", other = true)
        }
    }

    /** Between going round them all. Whoever is at the other end may be just as busy getting going again, so it asks less and less often. */
    private fun pause() = minOf(1_500L + 500L * maxOf(0, rounds - 1), 5_000L)

    /** What to say once another stream is on instead of the one that had that [snag]. */
    fun switched(snag: Snag): String = when (snag) {
        Snag.REFUSED -> "the provider refused that one"
        Snag.GONE -> "that one isn\u2019t available"
        Snag.LATE -> "that one had no picture"
        Snag.UNREACHED -> "that one didn\u2019t answer"
        Snag.BROKEN -> "this TV can\u2019t play that one"
        Snag.DROPPED -> "that one kept stopping"
        else -> ""
    }.let { if (it.isEmpty()) "" else "Switched to a backup stream because $it" }

    /** What to say when it's given up on. */
    fun sorry(channel: String, snag: Snag): String = if (snag == Snag.SHUT) "Live TV has stopped, as the VPN isn\u2019t connected" else if (snag == Snag.AWAY) "Live TV can\u2019t get through to Harbour channels" else if (snag == Snag.FULL) "Your TV account is in use elsewhere" else if (cut) "Can\u2019t reach your TV provider just now" else "$channel isn't playing just now"

    companion object {
        private val PAUSES = longArrayOf(400, 1_200)
        const val LOST = "Lost the connection. Trying again\u2026"
        /** What to say of one that's waited for. */
        fun lost(snag: Snag) = when (snag) { Snag.SHUT -> "The VPN isn\u2019t connected. Trying again\u2026"; Snag.AWAY -> "Can\u2019t get through to Harbour channels. Trying again\u2026"; else -> LOST }
        /** How long one that has stopped is worth waiting for. */
        const val WORTH_MS = 60_000L
        /** How long the VPN is. */
        const val PATIENT_MS = 10 * 60_000L
        /** A TV that has just been woken can take this long to find its network. */
        private const val WAKING_MS = 15_000L
    }
}

/**
 * Whether a channel somebody is watching comes in fast enough. Live TV only arrives as fast as it happens, so one that has run dry
 * waits for a few seconds of it to gather. Doing that again and again, it won't get any better by itself. [clock] is in milliseconds.
 */
class Supply(private val clock: () -> Long) {
    private val dry = ArrayList<Long>()

    /** It has run dry, or is [still] dry a good while later. True when it's time for a stream that's easier to keep up with than one of so many [lines]. */
    fun ranDry(lines: Int, still: Boolean = false): Boolean {
        val now = clock()
        dry.removeAll { now - it > WITHIN_MS }
        if (!still) dry += now
        return if (lines > EASY) still || dry.size >= 2 else !still && dry.size >= 3
    }

    /** There's another stream on. */
    fun afresh() = dry.clear()

    companion object {
        /** The most lines that nearly any connection keeps up with. */
        const val EASY = 1080
        private const val WITHIN_MS = 3 * 60_000L
    }
}

object LiveTv {
    /** What the provider meant by [code]. Only [Snag.GONE] is the stream's own fault. */
    fun refused(code: Int): Snag = when (code) {
        429, 458 -> Snag.FULL
        404, 410, in 500..599 -> Snag.GONE
        else -> Snag.REFUSED
    }

    /** The code in what Android says about an answer it won't pass on, as it does with a 407. */
    fun code(message: String?): Int? = message?.let { Regex("""\((\d{3})\)""").find(it) }?.groupValues?.get(1)?.toInt()
}
