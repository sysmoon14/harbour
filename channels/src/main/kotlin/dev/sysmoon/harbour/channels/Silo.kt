package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.epgKey
import dev.sysmoon.harbour.tv.listings
import java.io.Writer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** A channel as Silo is told about it. [id] is its [Lasting] name, and [extra] is for one that's only there for the football. */
class Told(val id: String, val channel: ChannelEntity, val number: Int?, val section: String?, val name: String = channel.displayName, val extra: Football.Part? = null)

/** The list isn't fit to hand on yet. Silo keeps the one it has when it's told so, and would lose channels over a short one. */
class NotReady(message: String) : Exception(message)

/** Every channel that the TVs' own lists have, in the same order, each once. */
suspend fun Tv.listed(): List<ChannelEntity> {
    val dao = db.channels()
    val sky = settings.skyLayout()
    val placed = if (sky) dao.skyAll() else emptyList()
    // Without its numbers this would be everything the provider has.
    if (sky && placed.isEmpty()) throw NotReady("The Sky numbers haven\u2019t been worked out yet")
    val rows = if (!sky) dao.visible() else {
        val extra = settings.skyExtraGroups()
        (placed + dao.groups().filter { it in extra }.flatMap { dao.inGroup(it) } + dao.favourites()).distinctBy { it.id }
    }
    if (rows.isEmpty()) throw NotReady("There are no channels yet")
    return rows
}

/** The two documents Silo reads: which channels there are, and what's on them. */
class Silo(private val tv: Tv, private val kept: Kept, private val football: Football) {
    /** The channels of the TVs' lists, then those that are only there for the football. */
    suspend fun channels(): List<Told> {
        val dao = tv.db.channels()
        val own = tv.listed()
        val extras = football.extras(own)
        val rows = own + extras.map { it.channel }
        val streams = rows.map { it.id }.chunked(500).flatMap { dao.rowsOf(it) }.groupBy { it.primaryId ?: it.id }
        var ids = emptyMap<String, String>()
        kept.change { m -> Lasting.name(m.names, rows.map { it to streams[it.id].orEmpty() }, System.currentTimeMillis() / 86_400_000).let { (names, by) -> ids = by; m.copy(names = names) } }
        val used = HashSet<Int>()
        // Sky's numbers are the ones people know. Another channel's own number is only worth having if it isn't one of those.
        return own.map { c -> Told(ids.getValue(c.id), c, (c.skyNumber ?: c.number)?.takeIf(used::add), if (c.skyNumber != null) c.skySection else c.groupTitle) } +
            // Without a number, Silo puts them after everything that has one.
            extras.map { Told(ids.getValue(it.channel.id), it.channel, null, it.part.group, it.name, it.part) }
    }

    /** The channel Silo calls [id], if it's still there. */
    suspend fun channel(id: String): ChannelEntity? {
        val name = kept.now.names.firstOrNull { it.id == id } ?: return null
        return tv.channel(name.row)?.takeIf { !it.hidden } ?: channels().firstOrNull { it.id == id }?.channel
    }

    /** [base] is where Silo found this, so the channels are there too. [picture] is where it should go for one. */
    fun list(channels: List<Told>, base: String, picture: (String) -> String = { it }): String = buildString {
        append("#EXTM3U\n")
        for (c in channels) {
            append("#EXTINF:-1 channel-id=\"").append(c.id).append("\" tvg-id=\"").append(c.id).append("\" tvg-name=\"").append(plain(c.name)).append('"')
            c.number?.let { append(" tvg-chno=\"").append(it).append('"') }
            c.section?.let { append(" group-title=\"").append(plain(it)).append('"') }
            c.channel.logo?.takeIf { it.startsWith("http") && '"' !in it && it.none(Char::isWhitespace) }?.let { append(" tvg-logo=\"").append(picture(it)).append('"') }
            append(',').append(plain(c.name)).append('\n').append(base).append("/play/").append(c.id).append('\n')
        }
    }

    /**
     * Two days back, as far as Silo keeps, to as far ahead as there is. A TV may want more [days] of what has been, to look for something it can still watch, has
     * no need of teams that aren't in a title being put there, and knows a channel by another [id].
     */
    suspend fun guide(channels: List<Told>, out: Writer, now: Long = System.currentTimeMillis(), days: Int = 2, titled: Boolean = true, id: (Told) -> String = { it.id }, picture: (String) -> String = { it }) {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"Harbour\">\n")
        for (c in channels) out.write("<channel id=\"${xml(id(c))}\"><display-name>${xml(c.name)}</display-name></channel>\n")
        val titles = if (titled) football.titles() else null
        for (some in channels.chunked(50)) {
            val on = tv.listings(some.map { it.channel.epgKey }, now - days * DAY, now + 14 * DAY)
            for (c in some) for (p in on[c.channel.epgKey].orEmpty()) {
                out.write("<programme start=\"${time(p.start)}\" stop=\"${time(p.stop)}\" channel=\"${xml(id(c))}\"><title>${xml(titles?.of(p) ?: p.title)}</title>")
                p.description?.takeIf { it.isNotBlank() }?.let { out.write("<desc>${xml(it.take(5_000))}</desc>") }
                // The provider's own, or Sky's where it has none. A TV that has its channels from here shows them.
                p.picture?.takeIf { it.startsWith("http") }?.let { out.write("<icon src=\"${xml(picture(it))}\"/>") }
                out.write("</programme>\n")
            }
        }
        out.write("</tv>\n")
    }

    companion object {
        private const val DAY = 86_400_000L
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC)
        private fun time(at: Long) = STAMP.format(Instant.ofEpochMilli(at))

        /** Text for between quotes, on one line. */
        internal fun plain(s: String) = s.replace('"', '\'').map { if (it < ' ') ' ' else it }.joinToString("").trim()

        /** Text for XML, without the characters it can't have at all. */
        internal fun xml(s: String) = buildString(s.length + 16) {
            var i = 0
            while (i < s.length) {
                val c = s.codePointAt(i)
                i += Character.charCount(c)
                when {
                    c == '&'.code -> append("&amp;")
                    c == '<'.code -> append("&lt;")
                    c == '>'.code -> append("&gt;")
                    c == '"'.code -> append("&quot;")
                    c == 9 || c == 10 || c == 13 || c in 0x20..0xD7FF || c in 0xE000..0xFFFD || c >= 0x10000 -> appendCodePoint(c)
                }
            }
        }
    }
}
