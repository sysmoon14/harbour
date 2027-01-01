package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Something that can be played. [kind] is Music Assistant's own word for it. [art] is a picture's address, or its path on the server. */
data class Tune(
    val uri: String, val kind: String, val title: String, val by: String = "", val art: String = "", val from: String = "", val seconds: Int = 0, val year: Int = 0,
    /** Who it's by and what it's on, when it says, to go on to from here. */
    val artist: Tune? = null, val album: Tune? = null,
    /** Whose music it is, as Music Assistant knows them, and so whose account it plays from. Not kept with it: it goes by whose shelf it's on. */
    val whose: String = "",
    /** Whose it is to look at, when somebody else's account is playing it. Nobody else may be able to see what's in it. */
    val seer: String = "",
) {
    /** The same, played from [user]'s account. It's still whoever's it was to look inside. */
    fun by(user: String) = copy(whose = user, seer = reader.takeIf { it != user }.orEmpty())
    val reader get() = seer.ifEmpty { whose }
    val what get() = if (endless) "Radio" else when (kind) { "track" -> "Song"; "radio" -> "Station"; else -> kind.replaceFirstChar { it.uppercase() } }
    /** It has a page: there's more to it than playing it. */
    val opens get() = kind == "album" || kind == "playlist" || kind == "artist"
    /** What it's called where it's from, and where that is: "library" and "12", or "spotify--ab" and what Spotify calls it. */
    val at get() = uri.substringBefore("://")
    val id get() = if (endless) seed else uri.substringAfterLast('/')
    /** Songs like some other music's, which Music Assistant chooses, and goes on choosing for as long as it plays. To Harbour it's a playlist, and its address has in it the address of what it's like. */
    val endless get() = uri.startsWith(ENDLESS)
    /** The address of what it's like. */
    val seed get() = uri.removePrefix(ENDLESS)
    /** There can be a radio of it: of anything but a station, or what is one already. */
    val seeds get() = !endless && (kind == "track" || opens)
    /** Songs like this. It's from wherever this is, and the same people can see it. */
    fun radio() = Tune(ENDLESS + uri, "playlist", title + RADIO, by, art, from, artist = if (kind == "artist") this else artist, whose = whose, seer = seer)
    /** Under its name. */
    val line get() = listOf(what, by).filter { it.isNotEmpty() }.joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().put("uri", uri).put("kind", kind).put("title", title).put("by", by).put("art", art).put("from", from).put("seconds", seconds).put("year", year)
        .put("artist", artist?.toJson()).put("album", album?.toJson())

    companion object {
        /** What a search has an answer about quickly, and what it can take seconds over. */
        val SONGS = listOf("artist", "album", "track")
        val LISTS = listOf("playlist", "radio")
        val KINDS = SONGS + LISTS
        /** Where something is from, when it hasn't said: that it's in the library is no answer. */
        val UNSAID = setOf("", "library")
        private const val ENDLESS = "radio_playlist://playlist/"
        private const val RADIO = " radio"
        /** What Music Assistant puts after the name of one. */
        private const val THEIRS = " Endless Mix"

        fun kept(json: String, whose: String = ""): List<Tune> = runCatching { JSONArray(json).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { kept(it, whose) } }.getOrDefault(emptyList())
        private fun kept(o: JSONObject, whose: String): Tune = Tune(o.getString("uri"), o.getString("kind"), o.getString("title"), o.optString("by"), o.optString("art"), o.optString("from"), o.optInt("seconds"), o.optInt("year"),
            o.optJSONObject("artist")?.let { kept(it, whose) }, o.optJSONObject("album")?.let { kept(it, whose) }, whose)

        /** As Music Assistant describes it, or null for something this TV has no use for. */
        fun of(o: JSONObject, whose: String = ""): Tune? {
            val kind = o.said("media_type"); val uri = o.said("uri")
            if (kind !in KINDS || uri.isEmpty() || !o.optBoolean("is_playable", true)) return null
            // Where its songs come from isn't said.
            if (uri.startsWith(ENDLESS)) return Tune(uri, kind, called(uri, o.said("name")), art = picture(o), whose = whose)
            val from = o.optJSONArray("provider_mappings")?.optJSONObject(0)?.said("provider_domain").orEmpty().ifEmpty { o.said("provider").substringBefore("--") }
            return Tune(uri, kind, o.said("name") + o.said("version").let { if (it.isEmpty() || kind == "playlist") "" else " ($it)" }, by(o), picture(o), from, o.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() }, if (o.isNull("year")) 0 else o.optInt("year"),
                o.optJSONArray("artists").objects().firstOrNull { it.said("media_type") == "artist" }?.let { of(it, whose) }, o.optJSONObject("album")?.takeIf { it.said("media_type") == "album" }?.let { of(it, whose) }, whose)
        }

        /** What something is called here: a radio has a name of its own. */
        internal fun called(uri: String, name: String) = if (uri.startsWith(ENDLESS)) name.removeSuffix(THEIRS) + RADIO else name

        /** Everything in an answer, without the lists Music Assistant makes up for itself. */
        fun list(a: JSONArray?, whose: String = ""): List<Tune> = a.objects().filterNot { it.said("media_type") == "playlist" && it.said("owner") == "Music Assistant" && !it.optBoolean("is_editable") }.mapNotNull { of(it, whose) }

        /** Something of the library's as the service it's from knows it, or as it is when that isn't said. The library has only what was added to it; the service has everything. */
        fun origin(o: JSONObject): Pair<String, String>? = o.optJSONArray("provider_mappings").objects().firstOrNull { it.said("provider_domain") !in listOf("", "library", "builtin") }?.let { it.said("provider_domain") to it.said("item_id") }

        /** What was played last comes with only a name and a picture, so it's as it is in [known] when it's there too. */
        fun fuller(last: List<Tune>, known: List<Tune>): List<Tune> = known.associateBy { it.uri }.let { by -> last.map { by[it.uri] ?: it } }

        /** Several people's, turn about, so that the first of each is near the front. */
        fun turnAbout(all: List<List<Tune>>): List<Tune> = (0 until (all.maxOfOrNull { it.size } ?: 0)).flatMap { i -> all.mapNotNull { it.getOrNull(i) } }

        /** Whose it is: the artists, however many. A playlist from somebody else is theirs. */
        internal fun by(o: JSONObject): String = o.optJSONArray("artists").objects().map { it.said("name") }.filter { it.isNotEmpty() }.joinToString(", ")

        /** Its own picture, or the album's. */
        internal fun picture(o: JSONObject): String = image(o.optJSONObject("image"))
            ?: o.optJSONObject("metadata")?.optJSONArray("images").objects().let { all -> all.firstOrNull { it.said("type") == "thumb" } ?: all.firstOrNull { it.said("type") !in listOf("fanart", "logo", "banner") } }.let(::image)
            ?: o.optJSONObject("album")?.let { picture(it).ifEmpty { null } } ?: ""

        /** Pictures of whoever [o] is that would do for a whole screen: those meant for behind things or, without any, whatever else is wide. */
        fun behind(o: JSONObject): List<String> = o.optJSONObject("metadata")?.optJSONArray("images").objects().let { all -> listOf("fanart", "landscape").firstNotNullOfOrNull { kind -> all.filter { it.said("type") == kind }.mapNotNull(::image).distinct().ifEmpty { null } } }.orEmpty()

        /** The server shrinks a picture to fit, so it's asked for there whenever it can be. */
        internal fun image(o: JSONObject?): String? = o?.let { i -> i.said("proxy_id").let { if (it.isNotEmpty()) "$PROXY$it" else i.said("path").takeIf { p -> p.startsWith("http") } } }

        const val PROXY = "/imageproxy/"

        /** Everything found, best first: what was asked for by name, then what begins that way, and a mixture of kinds after that. */
        fun found(words: String, o: JSONObject, whose: String = ""): List<Tune> {
            val said = plain(words)
            val kinds = listOf("artists", "albums", "tracks", "playlists", "radio").map { list(o.optJSONArray(it), whose) }
            val mixed = (0 until (kinds.maxOfOrNull { it.size } ?: 0)).flatMap { i -> kinds.mapNotNull { it.getOrNull(i) } }.distinctBy { it.uri }
            return rank(said, mixed)
        }

        /** All of [all], best first. */
        fun best(words: String, all: List<Tune>): List<Tune> = rank(plain(words), all.distinctBy { it.uri })

        /**
         * What a search finds, in two rows of up to [most]. First is everything of [theirs], with the [songs], artists and albums there are. Playlists can
         * take seconds to come, so they have a row to themselves: see [lists]. What's in either [already] stays where it is, for somebody going along it.
         */
        fun songs(words: String, theirs: List<Tune>, songs: List<Tune>, already: List<Tune>, most: Int): List<Tune> = (theirs + songs).let { all -> already + among(words, all) + all }.distinctBy { it.uri }.take(most)
        /** The second: whatever playlists of [theirs] there wasn't room for in the [first], and then the ones that were [found]. */
        fun lists(words: String, theirs: List<Tune>, found: List<Tune>, first: List<Tune>, already: List<Tune>, most: Int): List<Tune> =
            (already + among(words, theirs.filter { it.kind in LISTS }) + best(words, found)).distinctBy { it.uri }.filter { t -> first.none { it.uri == t.uri } }.take(most)

        /** What of [all] answers to [words], best first. */
        fun among(words: String, all: List<Tune>): List<Tune> = plain(words).let { said -> if (said.isEmpty()) emptyList() else rank(said, all.filter { t -> said.split(' ').all { w -> "${plain(t.title)} ${plain(t.by)}".split(' ').any { it.startsWith(w) } } }.distinctBy { it.uri }) }

        private fun rank(said: String, all: List<Tune>) = all.withIndex().sortedWith(compareBy({ (_, t) -> plain(t.title).let { if (it == said) 0 else if (it.startsWith(said)) 1 else if (said in it) 2 else 3 } }, { it.index })).map { it.value }

        fun plain(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace(OTHER, " ").trim()
        private val MARKS = Regex("\\p{M}+|['’]")
        private val OTHER = Regex("[^\\p{L}\\p{N}]+")
    }
}

/** A song as it's being played, or waiting to be: who asked for it, and out of which list. */
data class Song(val id: String, val uri: String, val title: String, val by: String = "", val art: String = "", val seconds: Int = 0, val who: String = "", val list: String = "", val listUri: String = "", val from: String = "",
    /** The same as something to go on from: its album, and who it's by. */
    val tune: Tune? = null)

/** The songs lined up on one speaker, or as many of them as have been asked for: [songs] begins with the one that's [from] places along. */
data class Queue(val lead: String, val from: Int, val songs: List<Song>) {
    fun at(place: Int): Song? = songs.getOrNull(place - from)
    fun has(id: String) = id.isNotEmpty() && songs.any { it.id == id }
    /** [id] and everything after it. */
    fun after(id: String): List<Song> = songs.indexOfFirst { it.id == id }.let { if (it < 0) emptyList() else songs.drop(it) }
    fun without(id: String) = copy(songs = songs.filter { it.id != id })
    /** [id] is [by] places further on, or back, and never in front of [on], which is playing. */
    fun moved(id: String, by: Int, on: String): Queue {
        val i = songs.indexOfFirst { it.id == id }
        if (i < 0) return this
        val first = songs.indexOfFirst { it.id == on } + 1
        if (i < first) return this
        return copy(songs = songs.toMutableList().apply { val s = removeAt(i); add((i + by).coerceIn(first, size), s) })
    }
    /** Nothing after [on]. */
    fun only(on: String) = copy(songs = songs.take(songs.indexOfFirst { it.id == on } + 1))
}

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
data class Lineup(val id: String, val state: String, val count: Int, val at: Int, val song: Song?, val next: Song?, val place: Double, val since: Double, val list: String, val listUri: String,
    val shuffled: Boolean = false,
    /** "off", "all" or "one". */
    val again: String = OFF,
    /** More is found as it goes, so there's no end to it. */
    val endless: Boolean = false) { companion object { const val OFF = "off"; const val ALL = "all"; const val ONE = "one" } }

/** Music that's on, or paused, somewhere in the house. */
data class NowOn(
    /** The speaker that leads. Everything asked of the music is asked of this one. */
    val lead: String, val song: Song, val on: Boolean,
    val rooms: List<String>, val names: List<String>,
    /** From a phone's own Spotify, which keeps the list of songs to itself. */
    val outside: Boolean, val steps: Boolean, val at: Int, val count: Int,
    /** How far into it, in seconds, when [seen] was the time by this TV's own clock. */
    val place: Double, val seen: Long,
    val shuffled: Boolean = false, val again: String = Lineup.OFF, val endless: Boolean = false,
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
        return NowOn(lead.id, song.copy(list = song.list.ifEmpty { q.list }, listUri = song.listUri.ifEmpty { q.listUri }), q.state == "playing", rooms, names, false, true, q.at, q.count, place(q.place, q.since, q.state), now(), q.shuffled, q.again, q.endless)
    }

    /** It has been asked for, and it will say so itself in a moment. */
    fun set(id: String, shuffled: Boolean? = null, again: String? = null) { lineups[id]?.let { lineups[id] = it.copy(shuffled = shuffled ?: it.shuffled, again = again ?: it.again) } }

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
            q.optDouble("elapsed_time", 0.0), q.optDouble("elapsed_time_last_updated", 0.0), list?.said("name").orEmpty(), list?.said("uri").orEmpty(),
            q.optBoolean("shuffle_enabled"), q.said("repeat_mode").ifEmpty { Lineup.OFF }, q.optBoolean("is_dynamic"))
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
                i.said("userid"), box?.let { Tune.called(it.said("uri"), it.said("name")) }.orEmpty(), box?.said("uri").orEmpty(), i.optJSONObject("streamdetails")?.said("provider").orEmpty().ifEmpty { m?.optJSONArray("provider_mappings")?.optJSONObject(0)?.said("provider_domain").orEmpty() }.substringBefore("--"), m?.let { Tune.of(it, i.said("userid")) })
        }

        fun songs(a: JSONArray?): List<Song> = a.objects().mapNotNull(::song)

        /** Services that let one account play one thing at a time. */
        val SINGLE = setOf("spotify")
    }
}

/** A Spotify account as Home Assistant sees it: what it's playing on, wherever that is. Music Assistant only knows of what it's playing itself. */
data class Account(val names: Set<String>, val on: Boolean, val source: String) {
    /** It's this person's, going by any of the [names] they have. A first name does. */
    fun of(names: List<String>): Boolean = names.map(Tune::plain).filter { it.isNotEmpty() }.any { n -> this.names.any { it == n || it.substringBefore(' ') == n.substringBefore(' ') } }
    /** What it's playing on, when that isn't anything of Music Assistant's own doing. */
    val elsewhere: String? get() = source.takeIf { on && it.isNotEmpty() && it != OWN }?.removeSuffix(CAST)
    /** It was sent to one of Music Assistant's speakers from the Spotify app. */
    val sent: Boolean get() = source.endsWith(CAST)

    companion object {
        private const val OWN = "Music Assistant Playback"
        private const val CAST = " | Music Assistant"
        private val KINDS = Regex("\\bspotify\\s?plus\\b|\\bspotify\\b")

        /** The accounts it has, one to a line. */
        const val TEMPLATE = "{{ (integration_entities('spotifyplus') + integration_entities('spotify')) | select('match', 'media_player') | unique | join('\n') }}"
        fun found(said: String): List<String> = said.lines().map { it.trim() }.filter { Regex("media_player\\.[a-z0-9_]+").matches(it) }

        /** One of them, by its state. */
        fun of(o: JSONObject): Account {
            val a = o.optJSONObject("attributes") ?: JSONObject()
            val names = listOf(a.said("sp_user_display_name"), a.said("friendly_name").lowercase().replace(KINDS, " ")).map(Tune::plain).filter { it.isNotEmpty() }
            return Account(names.toSet(), o.said("state") == "playing", a.said("source").ifEmpty { a.said("sp_device_name") })
        }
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
