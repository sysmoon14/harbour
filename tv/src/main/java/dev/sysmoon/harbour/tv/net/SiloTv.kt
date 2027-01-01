package dev.sysmoon.harbour.tv.net

import dev.sysmoon.harbour.tv.Logs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** Asks Silo things, as one of the people in it. Whoever has them signed in gives this. */
interface Asks {
    /** [path] is what comes after /api/v2. Throws [No] when that's what Silo says, and an [IOException] when it can't be asked. */
    fun ask(path: String, who: String, body: String? = null, method: String? = null): String
    /** Whose channels and favourites a TV has: the grown-up using it, or the last one who did. Null while nobody has shown that they're anybody. */
    val whose: String?
    /** The children, or those of them who can be asked for. */
    val children: List<String>
    /** Where something is that Silo gave only a path for. */
    fun address(path: String): String
}

/** Silo said no. [kind] is what sort of no it is, and [why] what in particular, when it says. */
class No(val code: Int, val kind: String = "", val why: String = "", val after: Int = 0) : Exception("Silo answered $code" + (if (kind.isEmpty()) "" else " $kind") + if (why.isEmpty()) "" else " ($why)") {
    companion object {
        /** From what came with it. */
        fun of(code: Int, body: String, after: Int = 0): No {
            val p = runCatching { SiloTv.json.decodeFromString(Problem.serializer(), body) }.getOrNull()
            return No(code, p?.type.orEmpty().substringAfterLast('/'), p?.errors?.firstOrNull()?.code.orEmpty(), after)
        }
        @Serializable private data class Problem(val type: String = "", val errors: List<Error> = emptyList())
        @Serializable private data class Error(val code: String = "")
    }
}

/** Silo's live TV: its channels, what's on, whose favourites are which, and one channel to watch. The rest of Harbour's needs are [FarTv]'s. */
class SiloTv(private val asks: Asks) {
    val whose get() = asks.whose
    val children get() = asks.children
    fun address(path: String) = asks.address(path)

    @Serializable
    data class Channel(val id: String, val name: String, val number: String? = null, val group: String? = null, @SerialName("logo_url") val logo: String? = null, val favorite: Boolean = false, val unplayable: String? = null, val mode: String = "") {
        /** One that somebody has made up out of the library. It's played as a film is, from wherever it has got to. */
        val made get() = mode == "scheduled"
    }
    @Serializable
    private data class Page(@SerialName("has_more") val more: Boolean = false, @SerialName("next_cursor") val next: String? = null)
    @Serializable
    private data class Channels(val items: List<Channel>, val page: Page = Page())
    @Serializable
    data class Can(val state: String = "", val allowed: Boolean = false, @SerialName("supported_modes") val modes: List<String> = emptyList(), @SerialName("live_direct") val direct: Boolean = false) {
        /** There's live TV in this Silo. Not everybody may have been given any of it. */
        val live get() = state == "available" && ("live" in modes || "scheduled" in modes)
    }

    private suspend fun <T> get(kind: DeserializationStrategy<T>, path: String, who: String): T = runInterruptible(Dispatchers.IO) { json.decodeFromString(kind, asks.ask(path, who)) }

    suspend fun can(who: String): Can = get(Can.serializer(), "/tv/capabilities", who)

    @Serializable
    private data class Collections(val items: List<Held> = emptyList())
    @Serializable
    private data class Held(val id: String, val name: String = "", @SerialName("channel_ids") val channels: List<String> = emptyList(), @SerialName("channel_count") val count: Int = 0)
    /** Channels somebody has put together in Silo, by its names for them, in the order they were put. */
    class Bunch(val id: String, val name: String, val channels: List<String>)

    /** The collections [who] is shown, in Silo's order, each with only what they may have. An older Silo has none. */
    suspend fun collections(who: String): List<Bunch> {
        val all = try { get(Collections.serializer(), "/tv/collections", who).items } catch (e: No) { if (e.code == 404) return emptyList(); throw e }
        // One that's kept the same as a source's group can be very long, so what's in it is only said when it's asked for.
        return all.map { c -> Bunch(c.id, c.name, if (c.channels.isEmpty() && c.count > 0) channels(who, c.id).map { it.id } else c.channels) }
    }

    /** Every channel [who] has, in Silo's order, or those in one [collection]. None is an answer too: a child has none until they're given some. */
    suspend fun channels(who: String, collection: String? = null): List<Channel> {
        for (again in 0..2) try {
            val all = ArrayList<Channel>()
            var next: String? = null
            do {
                val page = get(Channels.serializer(), "/tv/channels?limit=500" + (collection?.let { "&collection_id=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "") + (next?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), who)
                all += page.items
                next = page.page.next.takeIf { page.page.more }
            } while (next != null && all.size < MOST)
            return all.distinctBy { it.id }
        } catch (e: No) {
            // It changed while it was being read.
            if (e.kind != "invalid_cursor" || again == 2) throw e
        }
        throw IOException("Silo\u2019s channels kept changing")
    }

    suspend fun star(who: String, channel: String, on: Boolean) { runInterruptible(Dispatchers.IO) { asks.ask("/tv/favorites/$channel", who, method = if (on) "PUT" else "DELETE") } }

    @Serializable
    private data class Guide(val items: List<Line> = emptyList(), val page: Page = Page(), val end: String, val summaries: Map<String, Summary> = emptyMap())
    @Serializable
    private data class Summary(val overview: String? = null)
    @Serializable
    private data class Line(val channel: Only, val cells: List<Cell> = emptyList())
    @Serializable
    private data class Only(val id: String)
    @Serializable
    private data class Cell(val status: String = "", val program: Program? = null, val block: Block? = null)
    @Serializable
    private data class Program(val id: String = "", @SerialName("start_at") val start: String, @SerialName("end_at") val stop: String, val title: String = "", val listing: String? = null, @SerialName("image_url") val picture: String? = null, val description: String? = null, @SerialName("media_item_id") val item: String? = null)
    @Serializable
    private data class Block(@SerialName("start_at") val start: String, @SerialName("end_at") val stop: String)
    /** Something that's on. Without a [title] it's several, each too short for Silo to say what they are. */
    class Showing(val channel: String, val start: Long, val stop: Long, val title: String?, val picture: String?)

    /**
     * What's on [wanted] between two times, a page after another. What it's about is only to be had for one programme at a time: see [about]. Silo doesn't say how far
     * its guide goes, so a day of nothing is the end of it. Returns how far that was.
     */
    suspend fun guide(who: String, from: Long, until: Long, wanted: Set<String>, each: suspend (Showing) -> Unit): Long {
        var at = from
        var last = from
        while (at < until) {
            // It says itself how much of what was asked for it has given.
            var to = minOf(at + 6 * HOUR, until)
            var next: String? = null
            // One at a time is less to ask for than everybody's, when there are only a few.
            for (one in if (wanted.size <= FEW) wanted else setOf(null)) do {
                val page = get(Guide.serializer(), "/tv/guide?limit=50&start=${Instant.ofEpochMilli(at)}&end=${Instant.ofEpochMilli(to)}" + (one?.let { "&channel_id=$it" } ?: "") + (next?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), who)
                to = minOf(to, Instant.parse(page.end).toEpochMilli())
                for (line in page.items) if (line.channel.id in wanted) for (c in line.cells) {
                    val on = c.program?.takeIf { it.listing == null && it.title.isNotBlank() }?.let { Showing(line.channel.id, time(it.start), time(it.stop), it.title, it.picture?.let { p -> address(if ("/tv/program-images/" in p && "?" in p) "$p&w=1280" else p) }) }
                        ?: c.block?.let { Showing(line.channel.id, time(it.start), time(it.stop), null, null) } ?: continue
                    last = maxOf(last, on.start)
                    each(on)
                }
                next = page.page.next.takeIf { page.page.more }
            } while (next != null)
            if (to <= at) return at
            at = to
            if (at - last > 24 * HOUR) return at
        }
        return at
    }
    private fun time(said: String) = Instant.parse(said).toEpochMilli()

    /** What the guide says about whatever [channel] has on at [at], if it says anything. */
    suspend fun about(who: String, channel: String, at: Long): String? {
        val on = get(Guide.serializer(), "/tv/guide?limit=1&include=summary&start=${Instant.ofEpochMilli(at)}&end=${Instant.ofEpochMilli(at + 60_000)}&channel_id=$channel", who)
        val p = on.items.firstOrNull { it.channel.id == channel }?.cells?.firstNotNullOfOrNull { it.program }?.takeIf { it.listing == null && it.id.isNotEmpty() } ?: return null
        // Something out of the library is only described there.
        p.item?.let { on.summaries[it]?.overview }?.takeIf { it.isNotBlank() }?.let { return whole(it) }
        return get(Program.serializer(), "/tv/programs/${p.id}", who).description?.takeIf { it.isNotBlank() }
    }

    @Serializable
    private data class Now(val items: List<Item> = emptyList(), val page: Page = Page())
    @Serializable
    private data class Item(val channel: Only, val now: Airing? = null)
    @Serializable
    private data class Airing(val program: Labelled)
    @Serializable
    private data class Labelled(@SerialName("start_at") val start: String, @SerialName("end_at") val stop: String, val title: String = "", val listing: String? = null, val kind: String? = null,
        @SerialName("is_live") val live: Boolean = false, @SerialName("is_new") val new: Boolean = false, @SerialName("is_premiere") val premiere: Boolean = false, @SerialName("star_rating") val stars: String? = null, @SerialName("image_url") val picture: String? = null)
    /** What a channel has on, and what Silo makes of it. [kind] is "movie", "series", "sports" and so on, when it can tell, and [stars] are out of ten. */
    class Airs(val channel: String, val start: Long, val stop: Long, val title: String, val kind: String? = null, val live: Boolean = false, val new: Boolean = false, val premiere: Boolean = false, val stars: Double? = null, val picture: String? = null)

    /** What's on every channel [who] has. */
    suspend fun onNow(who: String): List<Airs> {
        val all = ArrayList<Airs>()
        var next: String? = null
        do {
            val page = get(Now.serializer(), "/tv/on-now?limit=100" + (next?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), who)
            for (i in page.items) i.now?.program?.takeIf { it.listing == null && it.title.isNotBlank() }?.let { all += Airs(i.channel.id, time(it.start), time(it.stop), it.title, it.kind, it.live, it.new, it.premiere, stars(it.stars), it.picture?.let(::address)) }
            next = page.page.next.takeIf { page.page.more }
        } while (next != null && all.size < MOST)
        return all
    }

    @Serializable
    private data class Tuned(val status: String = "", @SerialName("server_time") val now: String, @SerialName("file_id") val file: String? = null, @SerialName("start_position_seconds") val at: Double = 0.0, @SerialName("slot_end_at") val until: String? = null, @SerialName("retry_after_seconds") val after: Int = 0)
    /** What a channel made from the library has on: a [file], and how many seconds into it things are. It's something else after [left] milliseconds. */
    class Slot(val file: String, val at: Double, val left: Long)

    /** Where [channel] has got to, for [who]. Throws [No] when it has nothing on that they may see. */
    fun tune(who: String, channel: String): Slot {
        val t = json.decodeFromString(Tuned.serializer(), asks.ask("/tv/channels/$channel/tune", who, "{}", "POST"))
        if (t.status != "on_air" || t.file == null) throw No(409, "no_program", after = t.after)
        return Slot(t.file, t.at, t.until?.let { time(it) - time(t.now) } ?: 0)
    }

    // ---- Watching. Nothing from here down is for a thread that anybody is waiting on.

    /** What this TV can do with a channel just as its source sends it. Anything it can't, Silo makes into something every TV can. */
    class Able(val hevc: Boolean, val mpeg2: Boolean = true, val hdr: List<String> = emptyList(), val audio: List<String> = AUDIO, val width: Int = 3840, val height: Int = 2160)
    /** A seat in front of a channel. It's kept by saying so every [beat] seconds, and given up with [leave]. */
    class Seat(val id: String, val who: String, val url: String, val hls: Boolean, val beat: Int) {
        /** How many seconds of it Silo keeps for whoever has it, and the earliest moment there is so far. Nothing, for one that comes just as it is. */
        @Volatile var keeps = 0
            internal set
        @Volatile var since = 0L
            internal set
        internal fun heard(s: Session) = apply { if (hls) { keeps = s.window; s.begins?.let { at -> runCatching { Instant.parse(at).toEpochMilli() }.getOrNull()?.let { since = it } } } }
    }

    @Serializable
    internal data class Session(val id: String, val state: String, val delivery: String? = null, @SerialName("master_url") val master: String = "", @SerialName("stream_url") val stream: String? = null,
        @SerialName("heartbeat_interval_seconds") val beat: Int = 15, @SerialName("end_reason") val end: String? = null, val refusal: Refusal? = null,
        @SerialName("timeshift_window_seconds") val window: Int = 0, @SerialName("window_start") val begins: String? = null)
    @Serializable
    internal data class Refusal(val type: String = "", val code: String? = null, @SerialName("retry_after_seconds") val after: Int = 0)
    @Serializable
    private data class Start(@SerialName("installation_id") val home: String, @SerialName("player_instance_id") val player: String, @SerialName("attempt_id") val attempt: String, @SerialName("client_capabilities") val able: Abilities)
    @Serializable
    private data class Abilities(@SerialName("video_codecs") val video: List<String>, @SerialName("dynamic_ranges") val hdr: List<String>, @SerialName("max_width") val width: Int, @SerialName("max_height") val height: Int, val direct: Direct? = null)
    @Serializable
    private data class Direct(@SerialName("video_codecs") val video: List<String>, @SerialName("audio_codecs") val audio: List<String>, @SerialName("dynamic_ranges") val hdr: List<String>, val interlaced: Boolean = true)
    @Serializable
    private data class Home(@SerialName("installation_id") val id: String? = null)
    @Volatile private var home: String? = null

    /**
     * Takes a seat for [who] in front of [channel], and waits until it's ready. [player] is always the same for one player, so that Silo knows whatever else it had
     * is over with, and lets the provider go at once. [direct] is for the stream just as it comes, which starts the quickest and costs the server
     * nothing. Null once it's no longer wanted: [still] is asked. Throws [No] when it can't be had.
     */
    fun sit(who: String, channel: String, player: String, able: Able, direct: Boolean = true, still: () -> Boolean = { true }): Seat? {
        val attempt = UUID.randomUUID().toString()
        fun ask(): Session {
            val at = home ?: json.decodeFromString(Home.serializer(), asks.ask("/playback/capabilities", who)).id?.also { home = it } ?: throw No(501, "capability_unsupported")
            val start = Start(at, player, attempt, Abilities(if (able.hevc) listOf("hevc") else emptyList(), able.hdr, able.width, able.height,
                if (direct) Direct(listOfNotNull("h264", "hevc".takeIf { able.hevc }, "mpeg2video".takeIf { able.mpeg2 }), able.audio, able.hdr) else null))
            return json.decodeFromString(Session.serializer(), asks.ask("/tv/channels/$channel/session", who, json.encodeToString(start), "POST"))
        }
        var s = try { ask() } catch (e: No) {
            // Silo has been set up afresh since it was last asked who it is.
            if (e.kind != "playback_installation_changed") throw e
            home = null
            ask()
        }
        val began = System.nanoTime()
        var given = false
        try {
            while (true) {
                if (!still()) return null
                when (s.state) {
                    "ready" -> return Seat(s.id, who, asks.address(s.stream?.takeIf { s.delivery == "direct" } ?: s.master), hls = s.delivery != "direct", beat = s.beat.coerceIn(5, 60)).heard(s).also { given = true }
                    "ended" -> throw No(409, s.refusal?.type ?: "ended", s.refusal?.code ?: s.end.orEmpty(), s.refusal?.after ?: 0)
                }
                val waited = (System.nanoTime() - began) / 1_000_000
                if (waited > LONGEST_MS) throw No(503, "dependency_unavailable", "slow")
                // Most are a moment away, and the rest take seconds.
                Thread.sleep(if (waited < 3_000) 250 else 1_000)
                s = json.decodeFromString(Session.serializer(), asks.ask("/tv/sessions/${s.id}", who))
            }
        } finally { if (!given) leave(Seat(s.id, who, "", false, 0)) }
    }

    /** Still watching. False once the seat has gone. */
    fun stay(seat: Seat, paused: Boolean = false): Boolean = try { asks.ask("/tv/sessions/${seat.id}/heartbeat", seat.who, "{\"is_paused\":$paused}", "POST").let { said -> runCatching { seat.heard(json.decodeFromString(Session.serializer(), said)) } }; true } catch (e: No) { e.code !in 400..499 || e.code == 401 || e.code == 429 }

    /** Lets go of it, and of the provider's stream straight away unless somebody else is watching. */
    fun leave(seat: Seat) { try { asks.ask("/tv/sessions/${seat.id}?release=true", seat.who, method = "DELETE") } catch (e: No) { Unit } catch (e: IOException) { Logs.i("Silo", "Couldn\u2019t say that a channel is over with: ${e.javaClass.simpleName}") } }

    companion object {
        /** "7.5/10", "3.5/5", or a bare number that's out of ten. */
        internal fun stars(said: String?): Double? {
            val (n, of) = (said ?: return null).split('/').map { it.trim().toDoubleOrNull() ?: return null }.let { it[0] to (it.getOrNull(1) ?: 10.0) }
            return if (of <= 0) null else n / of * 10
        }
        /** Silo cuts a long description off after this many letters, often in the middle of a word. */
        private const val CUT = 280
        /** [said], up to its last whole word if it was cut. */
        internal fun whole(said: String): String {
            if (said.length < CUT || said.trimEnd().last() in ".!?\u2026\"\u201d\u2019)") return said.trim()
            return (if (said.last().isWhitespace()) said else said.substringBeforeLast(' ')).trim().trimEnd(',', ';', ':', '-', '\u2013', '\u2014', ' ') + "\u2026"
        }
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
        val AUDIO = listOf("aac", "aac_latm", "ac3", "eac3", "mp2")
        private const val HOUR = 3_600_000L
        private const val MOST = 20_000
        private const val FEW = 6
        /** How long a channel nobody else is watching gets to start. */
        private const val LONGEST_MS = 32_000L
    }
}
