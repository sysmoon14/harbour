package dev.sysmoon.harbour.tv.parse

import java.io.IOException
import java.io.InputStream

data class XmltvProgramme(
    val channel: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val description: String?,
    val picture: String? = null,
)

/**
 * Streaming XMLTV parser. Calls [onProgramme] for each programme whose channel passes [accept],
 * so whole-country guides can be filtered down to the channels you actually have. A mistake in the
 * guide costs the programme it's in and no other (see [Tags]).
 *
 * With [onChannel], a feed that lists its channels first and has none that [accept] wants is
 * left at its first programme: the rest would be megabytes read for nothing.
 *
 * A guide may leave out when a programme ends, and then it's when the next one on its channel starts. So one of those waits
 * until that comes by: no more than one for each channel, however big the guide.
 *
 * Throws if the feed stops before its closing tag: half a guide mustn't look like a guide with half
 * its programmes removed. Throws too if it isn't a guide at all, but a page to say what went wrong.
 */
object XmltvParser {
    suspend fun parse(
        input: InputStream,
        accept: (String) -> Boolean = { true },
        /** Called for each <channel> (they come before the programmes) with its id and display names. */
        onChannel: ((id: String, names: List<String>) -> Unit)? = null,
        /** Suspending, so callers can write batches to the database without blocking a thread. */
        onProgramme: suspend (XmltvProgramme) -> Unit,
    ) {
        val tags = Tags(input)
        var channels = 0
        var wanted = 0
        var guide = false
        var complete = false
        val open = HashMap<String, XmltvProgramme>()
        while (tags.next()) when (tags.name) {
            GUIDE -> { guide = true; if (tags.ends || tags.empty) complete = true }
            CHANNEL -> if (onChannel != null && !tags.ends) {
                val id = tags["id"]
                val names = names(tags)
                if (id != null) {
                    onChannel(id, names)
                    channels++
                    if (accept(id)) wanted++
                }
            }
            PROGRAMME -> if (!tags.ends) {
                // After a single channel this may be a feed that puts each channel's programmes after it.
                if (channels > 1 && wanted == 0) return
                val channel = tags["channel"]?.takeIf(accept) ?: continue
                val start = XmltvTime.parse(tags["start"]) ?: continue
                val stop = XmltvTime.parse(tags["stop"])
                open[channel]?.let { last ->
                    // The same one again. The first counts.
                    if (stop == null && start == last.start) return@let
                    open -= channel
                    onProgramme(last.copy(stop = if (start == last.start) stop!! else if (start > last.start) minOf(start, last.start + DAY) else last.start + USUAL))
                }
                val p = programme(tags, channel, start, stop ?: start) ?: continue
                if (stop != null) onProgramme(p) else open.putIfAbsent(channel, p)
            }
        }
        if (!guide) throw IOException("that isn't a TV guide")
        if (!complete) throw IOException("the guide was cut off")
        for (last in open.values) onProgramme(last.copy(stop = last.start + USUAL))
    }

    private fun names(tags: Tags): List<String> {
        val names = mutableListOf<String>()
        within(tags) { if (tags.name == "display-name") names += tags.text() }
        return names
    }

    private fun programme(tags: Tags, channel: String, start: Long, stop: Long): XmltvProgramme? {
        var title: String? = null
        var desc: String? = null
        var picture: String? = null
        within(tags) {
            if (tags.name == "title" && title == null) title = tags.text()
            else if (tags.name == "desc" && desc == null) desc = tags.text()
            else if (tags.name == "icon" && picture == null) picture = tags["src"]?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }
        return title?.takeIf { it.isNotEmpty() }?.let { XmltvProgramme(channel, start, stop, it, desc, picture) }
    }

    /** Calls [each] for whatever begins in the channel or the programme that [tags] is at, up to its end. Another one beginning is the end of it too. */
    private inline fun within(tags: Tags, each: () -> Unit) {
        if (tags.empty) return
        val mine = tags.name
        while (tags.next()) {
            if (tags.ends && tags.name == mine) return
            if (tags.name == PROGRAMME || tags.name == CHANNEL || tags.name == GUIDE) return tags.hold()
            if (!tags.ends) each()
        }
    }

    /** How long a programme is taken to be when nothing at all says. */
    private const val USUAL = 3_600_000L
    private const val DAY = 24 * USUAL
    private const val GUIDE = "tv"
    private const val CHANNEL = "channel"
    private const val PROGRAMME = "programme"
}
