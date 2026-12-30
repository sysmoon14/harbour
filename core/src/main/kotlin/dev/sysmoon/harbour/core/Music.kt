package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Something that can be played. [kind] is Music Assistant's own word for it. [art] is a picture's address, or its path on the server. */
data class Tune(val uri: String, val kind: String, val title: String, val by: String = "", val art: String = "", val from: String = "", val seconds: Int = 0) {
    val what get() = when (kind) { "track" -> "Song"; "radio" -> "Station"; else -> kind.replaceFirstChar { it.uppercase() } }
    /** Under its name. */
    val line get() = listOf(what, by).filter { it.isNotEmpty() }.joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().put("uri", uri).put("kind", kind).put("title", title).put("by", by).put("art", art).put("from", from).put("seconds", seconds)

    companion object {
        val KINDS = listOf("artist", "album", "track", "playlist", "radio")

        fun kept(json: String): List<Tune> = runCatching { JSONArray(json).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { o ->
            Tune(o.getString("uri"), o.getString("kind"), o.getString("title"), o.optString("by"), o.optString("art"), o.optString("from"), o.optInt("seconds")) } }.getOrDefault(emptyList())

        /** As Music Assistant describes it, or null for something this TV has no use for. */
        fun of(o: JSONObject): Tune? {
            val kind = o.said("media_type"); val uri = o.said("uri")
            if (kind !in KINDS || uri.isEmpty() || !o.optBoolean("is_playable", true)) return null
            val from = o.optJSONArray("provider_mappings")?.optJSONObject(0)?.said("provider_domain").orEmpty().ifEmpty { o.said("provider").substringBefore("--") }
            return Tune(uri, kind, o.said("name") + o.said("version").let { if (it.isEmpty() || kind == "playlist") "" else " ($it)" }, by(o), picture(o), from, o.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() })
        }

        /** Everything in an answer, without the lists Music Assistant makes up for itself. */
        fun list(a: JSONArray?): List<Tune> = a.objects().filterNot { it.said("media_type") == "playlist" && it.said("owner") == "Music Assistant" && !it.optBoolean("is_editable") }.mapNotNull(::of)

        /** Whose it is: the artists, however many. A playlist from somebody else is theirs. */
        internal fun by(o: JSONObject): String = o.optJSONArray("artists").objects().map { it.said("name") }.filter { it.isNotEmpty() }.joinToString(", ")

        /** Its own picture, or the album's. */
        internal fun picture(o: JSONObject): String = image(o.optJSONObject("image"))
            ?: o.optJSONObject("metadata")?.optJSONArray("images").objects().let { all -> all.firstOrNull { it.said("type") == "thumb" } ?: all.firstOrNull { it.said("type") !in listOf("fanart", "logo", "banner") } }.let(::image)
            ?: o.optJSONObject("album")?.let { picture(it).ifEmpty { null } } ?: ""

        /** The server shrinks a picture to fit, so it's asked for there whenever it can be. */
        internal fun image(o: JSONObject?): String? = o?.let { i -> i.said("proxy_id").let { if (it.isNotEmpty()) "$PROXY$it" else i.said("path").takeIf { p -> p.startsWith("http") } } }

        const val PROXY = "/imageproxy/"

        /** Everything found, best first: what was asked for by name, then what begins that way, and a mixture of kinds after that. */
        fun found(words: String, o: JSONObject): List<Tune> {
            val said = plain(words)
            val kinds = listOf("artists", "albums", "tracks", "playlists", "radio").map { list(o.optJSONArray(it)) }
            val mixed = (0 until (kinds.maxOfOrNull { it.size } ?: 0)).flatMap { i -> kinds.mapNotNull { it.getOrNull(i) } }.distinctBy { it.uri }
            return rank(said, mixed)
        }

        /** What of [all] answers to [words], best first. */
        fun among(words: String, all: List<Tune>): List<Tune> = plain(words).let { said -> if (said.isEmpty()) emptyList() else rank(said, all.filter { t -> said.split(' ').all { w -> "${plain(t.title)} ${plain(t.by)}".split(' ').any { it.startsWith(w) } } }.distinctBy { it.uri }) }

        private fun rank(said: String, all: List<Tune>) = all.withIndex().sortedWith(compareBy({ (_, t) -> plain(t.title).let { if (it == said) 0 else if (it.startsWith(said)) 1 else if (said in it) 2 else 3 } }, { it.index })).map { it.value }

        internal fun plain(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace(OTHER, " ").trim()
        private val MARKS = Regex("\\p{M}+|['’]")
        private val OTHER = Regex("[^\\p{L}\\p{N}]+")
    }
}

/** A song as it's being played, or waiting to be: who asked for it, and out of which list. */
data class Song(val id: String, val uri: String, val title: String, val by: String = "", val art: String = "", val seconds: Int = 0, val who: String = "", val list: String = "", val listUri: String = "", val from: String = "")

/** Somewhere music can be heard. */
data class Speaker(
    val id: String, val name: String, val volume: Int? = null, val muted: Boolean = false,
    /** Everyone it leads, itself included, or nobody. */
    val members: List<String> = emptyList(), val leader: String = "", val near: Set<String> = emptySet(),
    /** Speaks Sendspin itself, so it's in time to the thousandth. */
    val exact: Boolean = false, val line: String = "", val source: String = "", val shown: Boolean = true, val group: Boolean = false, val maker: String = "",
    /** Something it was given by another app, like Spotify on a phone. */
    val outside: Song? = null, val state: String = "idle", val steps: Boolean = false, val place: Double = 0.0, val since: Double = 0.0,
)

/** The songs lined up on a speaker. */
data class Lineup(val id: String, val state: String, val count: Int, val at: Int, val song: Song?, val next: Song?, val place: Double, val since: Double, val list: String, val listUri: String)

/** Music that's on, or paused, somewhere in the house. */
data class NowOn(
    /** The speaker that leads. Everything asked of the music is asked of this one. */
    val lead: String, val song: Song, val on: Boolean,
    val rooms: List<String>, val names: List<String>,
    /** From a phone's own Spotify, which keeps the list of songs to itself. */
    val outside: Boolean, val steps: Boolean, val at: Int, val count: Int,
    /** How far into it, in seconds, when [seen] was the time by this TV's own clock. */
    val place: Double, val seen: Long,
) {
    fun place(now: Long): Double = (place + if (on) (now - seen) / 1000.0 else 0.0).coerceAtLeast(0.0).let { if (song.seconds > 0) it.coerceAtMost(song.seconds.toDouble()) else it }
    /** Where, in words short enough for a card. */
    val where get() = Rooms.names(names)
    /** Nothing to see has changed, only the time, and that by as much as it should have. */
    fun same(o: NowOn?): Boolean = o != null && copy(place = 0.0, seen = 0) == o.copy(place = 0.0, seen = 0) && abs(place(seen) - o.place(seen)) < 1.5
}

/** What the house is playing, put together from what Music Assistant says. Main thread. */
class Music(private val now: () -> Long, private val clock: () -> Double = { System.currentTimeMillis() / 1000.0 }) {
    private val speakers = LinkedHashMap<String, Speaker>()
    private val lineups = HashMap<String, Lineup>()
    /** How far behind this TV's clock the server's is, at most: nothing can have been said later than now. A second or two is only how long it took to say it. */
    private var behind = Double.MAX_VALUE
    private val apart get() = if (behind < 0 || behind > 5 && behind < 1e9) behind else 0.0

    val all: List<Speaker> get() = speakers.values.toList()
    operator fun get(id: String): Speaker? = speakers[id]
    /** This TV, by the name it gave itself when it rang as a speaker. */
    fun known(line: String): Speaker? = speakers.values.firstOrNull { it.line == line }

    fun begin(players: JSONArray, queues: JSONArray) {
        speakers.clear(); lineups.clear(); behind = Double.MAX_VALUE
        players.objects().forEach { p -> speaker(p)?.let { speakers[it.id] = it } }
        queues.objects().forEach { q -> lineup(q).let { lineups[it.id] = it } }
    }

    /** Something changed. True when it's anything anyone could see. */
    fun take(what: String, id: String, data: Any?): Boolean {
        when (what) {
            "player_added", "player_updated" -> { val s = speaker(data as? JSONObject ?: return false); if (s == null) return speakers.remove(id) != null; fresh(s.since); return speakers.put(s.id, s) != s }
            "player_removed" -> { lineups.remove(id); return speakers.remove(id) != null }
            "queue_added", "queue_updated" -> { val q = lineup(data as? JSONObject ?: return false); if (q.state == "playing") fresh(q.since); return lineups.put(q.id, q) != q }
            "queue_time_updated" -> { val q = lineups[id] ?: return false; lineups[id] = q.copy(place = (data as? Number ?: return false).toDouble(), since = clock() - apart); return true }
        }
        return false
    }

    private fun fresh(since: Double) { if (since > 0) behind = minOf(behind, clock() - since) }

    /** What's on at [id], by itself or with others. */
    fun on(id: String): NowOn? {
        val here = speakers[id] ?: return null
        val lead = speakers[here.leader] ?: here
        val rooms = lead.members.ifEmpty { listOf(lead.id) }.let { all -> if (lead.id in all) listOf(lead.id) + (all - lead.id) else all }
        val names = rooms.map { speakers[it]?.name ?: "" }.filter { it.isNotEmpty() }
        lead.outside?.let { return NowOn(lead.id, it, lead.state == "playing", rooms, names, true, lead.steps, 0, 0, place(lead.place, lead.since, lead.state), now()) }
        val q = lineups[lead.id] ?: return null
        val song = q.song ?: return null
        if (q.count == 0) return null
        return NowOn(lead.id, song.copy(list = song.list.ifEmpty { q.list }, listUri = song.listUri.ifEmpty { q.listUri }), q.state == "playing", rooms, names, false, true, q.at, q.count, place(q.place, q.since, q.state), now())
    }

    private fun place(place: Double, since: Double, state: String): Double {
        if (state != "playing" || since <= 0) return place
        return place + (clock() - since - apart).coerceAtLeast(0.0)
    }

    fun next(id: String): Song? = lineups[id]?.next

    /** Everything that's playing in the house, and then what's paused. */
    fun anywhere(): List<NowOn> = speakers.values.filter { it.leader.isEmpty() && it.shown }.mapNotNull { on(it.id) }.sortedBy { !it.on }

    /** What choosing a speaker would come to. */
    enum class Fit { HERE, IN_TIME, LOOSE, ALONE }
    data class Choice(val speaker: Speaker, val fit: Fit, val on: Boolean)

    /** Every speaker, for the music led by [lead], as seen from [me]: this TV, those that keep time with it, those that nearly do, and those that can't join in. */
    fun choices(lead: String, me: String, hidden: Set<String> = emptySet()): List<Choice> {
        val l = speakers[lead] ?: speakers[me]
        val on = l?.let { it.members.ifEmpty { listOf(it.id) } }.orEmpty()
        return speakers.values.filter { it.id in on || it.shown && it.id !in hidden }.map { s ->
            val joins = s.id in on || l != null && (s.id in l.near || l.id in s.near)
            Choice(s, if (s.id == me) Fit.HERE else if (!joins || s.group) Fit.ALONE else if (s.exact) Fit.IN_TIME else Fit.LOOSE, s.id in on)
        }.sortedWith(compareBy({ it.fit }, { it.speaker.name.lowercase() }))
    }

    private fun speaker(p: JSONObject): Speaker? {
        val id = p.said("player_id"); val kind = p.said("type")
        if (id.isEmpty() || !p.optBoolean("available") || !p.optBoolean("enabled", true) || kind !in KINDS) return null
        val source = p.said("active_source"); val info = p.optJSONObject("device_info")
        val from = p.optJSONArray("source_list").objects().firstOrNull { it.said("id") == source }
        val m = p.optJSONObject("current_media")
        // What a speaker was handed by something else has no line of songs here. What came from a queue does, and that says it better.
        val outside = m?.takeIf { source.isNotEmpty() && source != id && p.said("synced_to").isEmpty() && p.said("active_group").isEmpty() && it.said("title").isNotEmpty() && (it.said("queue_item_id").isEmpty()) }
            ?.let { Song("", it.said("uri"), it.said("title"), it.said("artist"), it.said("image_url"), it.optDouble("duration", 0.0).let { d -> if (d.isNaN()) 0 else d.toInt() }, list = from?.said("name").orEmpty(), from = source.substringBefore("--")) }
        return Speaker(id, p.said("name"), if (p.isNull("volume_level")) null else p.optInt("volume_level"), p.optBoolean("volume_muted"),
            p.optJSONArray("group_members").words().let { if (it.size < 2 && kind != "group") emptyList() else it }, p.said("synced_to").ifEmpty { p.said("active_group") }, p.optJSONArray("can_group_with").words().toSet(),
            p.said("provider").substringBefore("--") == "sendspin", info?.optJSONObject("identifiers")?.said("uuid").orEmpty(), source, !p.optBoolean("hide_in_ui") && !p.optBoolean("private"), kind == "group",
            info?.said("manufacturer").orEmpty(), outside, p.said("playback_state"), from?.optBoolean("can_next_previous") ?: false,
            if (outside == null) 0.0 else m.optDouble("elapsed_time", 0.0).let { if (it.isNaN()) 0.0 else it }, if (outside == null) 0.0 else m.optDouble("elapsed_time_last_updated", 0.0).let { if (it.isNaN()) 0.0 else it })
    }

    private fun lineup(q: JSONObject): Lineup {
        val list = q.optJSONArray("sources").objects().lastOrNull()
        return Lineup(q.said("queue_id"), q.said("state"), q.optInt("items"), q.optInt("current_index", -1), song(q.optJSONObject("current_item")), song(q.optJSONObject("next_item")),
            q.optDouble("elapsed_time", 0.0), q.optDouble("elapsed_time_last_updated", 0.0), list?.said("name").orEmpty(), list?.said("uri").orEmpty())
    }

    companion object {
        private val KINDS = setOf("player", "group", "multi_channel", "stereo_pair")

        /** A song in a queue. */
        fun song(i: JSONObject?): Song? {
            if (i == null) return null
            val m = i.optJSONObject("media_item"); val box = i.optJSONObject("origin")?.optJSONObject("container")
            // A station says what's on it as it goes.
            val now = i.optJSONObject("streamdetails")?.optJSONObject("stream_metadata")
            val title = now?.said("title").orEmpty().ifEmpty { m?.said("name").orEmpty().ifEmpty { i.said("name") } }
            return Song(i.said("queue_item_id"), m?.said("uri").orEmpty(), title, now?.said("artist").orEmpty().ifEmpty { m?.let(Tune::by).orEmpty() },
                now?.said("image_url").orEmpty().ifEmpty { Tune.image(i.optJSONObject("image")) ?: m?.let(Tune::picture).orEmpty() }, i.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() },
                i.said("userid"), box?.said("name").orEmpty(), box?.said("uri").orEmpty(), i.optJSONObject("streamdetails")?.said("provider").orEmpty().ifEmpty { m?.optJSONArray("provider_mappings")?.optJSONObject(0)?.said("provider_domain").orEmpty() }.substringBefore("--"))
        }

        fun songs(a: JSONArray?): List<Song> = a.objects().mapNotNull(::song)

        /** Services that let one account play one thing at a time. */
        val SINGLE = setOf("spotify")
    }
}

/** The house's rooms, in the words people use. */
object Rooms {
    private val THINGS = listOf("smart tv", "tv", "portal", "tablet", "speakers", "speaker", "hub", "display", "soundbar", "sound bar", "mini", "nest", "echo", "homepod", "chromecast", "stereo", "amp")
    private val ROOMS = setOf("kitchen", "hall", "hallway", "bedroom", "living room", "lounge", "snug", "bathroom", "study", "office", "dining room", "garden", "garage", "loft", "attic", "playroom", "nursery", "conservatory",
        "utility room", "landing", "den", "sitting room", "family room", "basement", "cellar", "gym", "library", "spare room", "guest room", "main bedroom", "front room", "back room", "porch", "patio", "shed", "workshop")

    /** "the kitchen", for a speaker called Kitchen TV, or null when its name isn't a room's. */
    fun of(name: String): String? {
        var s = name.trim().lowercase()
        while (true) s = THINGS.firstOrNull { s.endsWith(" $it") }?.let { s.removeSuffix(" $it") } ?: break
        return if (s in ROOMS) "the $s" else null
    }
    fun it(name: String): String = of(name) ?: name
    fun at(name: String): String = of(name)?.let { "in $it" } ?: "on $name"

    /** One or two by name, and more by how many. */
    fun names(names: List<String>): String = when (names.size) { 0 -> ""; 1 -> names[0]; 2 -> "${names[0]} and ${names[1]}"; else -> "${names.size} speakers" }
}

/** "Play Slow Weather in the kitchen": what to play, and which speaker, when it says. Null when it isn't an order at all. */
data class Request(val words: String, val where: String?) {
    companion object {
        private val PLAY = Regex("^\\s*play\\s+(?:some\\s+)?(\\S.*?)\\s*[.!?]*\\s*$", RegexOption.IGNORE_CASE)
        fun of(said: String, speakers: List<Speaker>): Request? {
            val what = PLAY.find(said)?.groupValues?.get(1) ?: return null
            for (join in listOf(" in the ", " on the ", " in ", " on ")) {
                val at = what.lowercase().lastIndexOf(join); if (at <= 0) continue
                val place = Tune.plain(what.substring(at + join.length))
                val found = speakers.firstOrNull { Tune.plain(it.name) == place } ?: speakers.firstOrNull { Rooms.of(it.name) == "the $place" } ?: continue
                return Request(what.substring(0, at).trim(), found.id)
            }
            return Request(what, null)
        }
    }
}

private fun JSONObject.said(key: String): String = if (isNull(key)) "" else optString(key)
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray?.words(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
