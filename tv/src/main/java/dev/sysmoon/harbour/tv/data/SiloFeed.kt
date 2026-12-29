package dev.sysmoon.harbour.tv.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.time.Instant

/** The way to somebody's Silo. The app has it: this only knows what to ask for. */
interface SiloDoor {
    /** There's a Silo to ask. */
    val ready: Boolean
    /** What Silo says to a GET of [path], which is what comes after "/api/v2". Takes a moment, and throws if it won't say. */
    fun ask(path: String): String
    /** The whole address of something Silo calls "/api/v2/…". */
    fun address(path: String): String
}

/** A live channel, as Silo lists it. */
@Serializable
data class SiloChannel(val id: String, val name: String, val number: String? = null, val group: String? = null, @SerialName("logo_url") val logo: String? = null) {
    /** All of it but the picture, whose address is another one each time. */
    val same get() = copy(logo = null)
}

/** Live TV as Silo gives it to a viewer: its channels, and what's on them. */
class SiloFeed(private val door: SiloDoor) {
    /** Every live channel, in Silo's order. */
    fun channels(): List<SiloChannel> = twice {
        val all = ArrayList<SiloChannel>()
        paged("/tv/channels?mode=live&limit=500") { said -> json.decodeFromString(Channels.serializer(), said).let { all += it.items; it.page } }
        all
    }

    /** What's on, from the page that has it. [title] is null for a run of programmes too short to list one by one. */
    class Listing(val channel: String, val start: Long, val stop: Long, val title: String?, val more: String?)

    /**
     * What's on between two times. Silo gives six hours of it at a time, and fewer when that's a lot. Where nothing is known any more,
     * [enough] after the start, that's the end of it. Returns how far it got.
     */
    suspend fun guide(from: Long, until: Long, enough: Long = Long.MAX_VALUE, each: suspend (Listing) -> Unit): Long {
        var at = from
        while (at < until) {
            val (some, reached) = twice { window("/tv/guide?mode=live&limit=50&start=${time(at)}&end=${time(minOf(at + MOST_MS, until))}", minOf(at + MOST_MS, until)) }
            some.forEach { each(it) }
            check(reached > at) { "Silo\u2019s guide doesn\u2019t go on" }
            at = reached
            if (some.isEmpty() && at - from >= enough) break
        }
        return at
    }

    private fun window(path: String, end: Long): Pair<List<Listing>, Long> {
        val all = ArrayList<Listing>()
        var reached = end
        paged(path) { said ->
            val g = json.decodeFromString(Guide.serializer(), said)
            g.end?.let { reached = minOf(reached, Instant.parse(it).toEpochMilli()) }
            for (row in g.items) for (c in row.cells) {
                val p = c.program
                if (p != null && p.listing != "none") all += Listing(row.channel.id, time(p.start), time(p.end), p.title, p.subtitle)
                c.block?.let { all += Listing(row.channel.id, time(it.start), time(it.end), null, null) }
            }
            g.page
        }
        return all to reached
    }

    /** What the guide says about whatever [channel] has on at [at]. */
    fun about(channel: String, at: Long): String? {
        val said = json.decodeFromString(Guide.serializer(), door.ask("/tv/guide?channel_id=${enc(channel)}&start=${time(at)}&end=${time(at + 60_000)}"))
        val p = said.items.firstOrNull()?.cells?.firstNotNullOfOrNull { it.program }?.takeIf { it.listing != "none" } ?: return null
        return json.decodeFromString(Program.serializer(), door.ask("/tv/programs/${enc(p.id)}")).description?.takeIf { it.isNotBlank() }
    }

    private fun paged(path: String, read: (String) -> Page) {
        var cursor: String? = null
        do {
            val page = read(door.ask(path + cursor?.let { "&cursor=${enc(it)}" }.orEmpty()))
            cursor = page.next?.takeIf { page.more }
        } while (cursor != null)
    }

    /** The way through a list is lost when the channels change half way, and then it's read again from the top. */
    private fun <T> twice(what: () -> T): T = try { what() } catch (e: java.io.IOException) { what() }

    @Serializable private class Page(@SerialName("has_more") val more: Boolean = false, @SerialName("next_cursor") val next: String? = null)
    @Serializable private class Channels(val items: List<SiloChannel> = emptyList(), val page: Page = Page())
    @Serializable private class Guide(val items: List<Row> = emptyList(), val page: Page = Page(), val end: String? = null)
    @Serializable private class Row(val channel: Which, val cells: List<Cell> = emptyList())
    @Serializable private class Which(val id: String)
    @Serializable private class Cell(val program: Program? = null, val block: Block? = null)
    @Serializable private class Block(@SerialName("start_at") val start: String, @SerialName("end_at") val end: String)
    @Serializable private class Program(val id: String, @SerialName("start_at") val start: String, @SerialName("end_at") val end: String, val title: String = "", val subtitle: String? = null,
        val listing: String? = null, val description: String? = null)

    private companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        /** The longest stretch of the guide Silo gives at once. */
        const val MOST_MS = 6 * 3_600_000L
        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
        fun time(at: Long): String = Instant.ofEpochMilli(at).toString()
        fun time(said: String): Long = Instant.parse(said).toEpochMilli()
    }
}
