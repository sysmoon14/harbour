package dev.sysmoon.harbour

import dev.sysmoon.harbour.core.Keys
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Music Assistant, as far as Harbour can tell: five speakers, a few people with a Spotify each, and records nobody has made. It takes
 * a moment over things, as the real one does, and says what has changed. It sends no sound.
 */
class PretendMusic(private val paint: (Int) -> ByteArray) : AutoCloseable {
    class Player(val id: String, var name: String, val maker: String, val near: Boolean = true, val provider: String = "sendspin--1") {
        var volume = 40; var with = ArrayList<String>(); var leader = ""; var state = "idle"; var at = 0; var place = 0.0; var since = 0.0
        var songs = emptyList<JSONObject>(); var shuffled = false; var again = "off"
    }
    val tv = Player("tv", "Snug TV", "Harbour"); val kitchen = Player("kitchen", "Kitchen TV", "Harbour"); val hall = Player("hall", "Hall Tablet", "Samsung")
    val bedroom = Player("bedroom", "Bedroom Portal", "Facebook"); val lounge = Player("lounge", "Living Room Speaker", "Google", near = false, provider = "chromecast--1")
    val players = listOf(tv, kitchen, hall, bedroom, lounge)
    val asked = CopyOnWriteArrayList<String>()
    /** Who asked without a line of their own, and what. */
    val asker = CopyOnWriteArrayList<String>()
    @Volatile var slow = 0L
    /** How long Spotify takes over playlists, whoever is asking: looking for them, and what's in one the first time. Nothing else waits for it, as with the real one. */
    @Volatile var late = 0L
    private fun late(what: String, a: JSONObject) = late > 0 && (what == "music/playlists/playlist_tracks" || what == "music/search" && !a.has("providers") && "playlist" in a.optString("media_types"))
    /** What it says no to, and why. */
    val no = HashMap<String, String>()
    @Volatile private var talks = CopyOnWriteArrayList<Talk>()

    class Record(val kind: String, val id: Int, val title: String, val by: String = "", @Volatile var songs: List<String> = emptyList(), val at: String = "spotify", private val address: String? = null) { val uri get() = address ?: "$at://$kind/$id" }
    private val songs = listOf("Paper Lanterns", "Slack Water", "Everything the Lighthouse Knew About Us", "Low Sun", "Harbour Lights", "The Long Way Home", "Weather Station", "Salt", "Small Hours")
    val liked = Record("playlist", 1, "Liked Songs", "", songs); val barbecue = Record("playlist", 2, "Summer BBQ", "", songs.reversed()); val slowWeather = Record("album", 3, "Slow Weather", "The Low Tide", songs)
    val all = listOf(liked, barbecue, slowWeather, Record("album", 4, "Tidelands", "Marsh & Fen", songs), Record("playlist", 5, "Low Tide, Late", "", songs), Record("artist", 6, "The Low Tide", "", songs), Record("album", 7, "Night Ferry", "Anna Quill", songs),
        Record("playlist", 8, "Sunday Morning", "", songs), Record("album", 9, "A Field Guide to Small Birds", "Wren", songs), Record("playlist", 10, "Cooking", "", songs))
    /** Alex's. One of the records is in both. */
    val running = Record("playlist", 11, "Running", "", songs.drop(3)); private val hers = listOf(running, slowWeather, Record("album", 12, "Lanterns", "Anna Quill", songs.take(5)))
    private val lots = (all + hers).distinctBy { it.uri }
    private fun of(who: String) = if (empty) emptyList() else if (who == "alex") hers else all
    @Volatile var empty = false
    /** In everybody's library, and not among what they've played or had out lately. */
    @Volatile var deep = emptyList<Record>()
    /** On Spotify for anybody to find, and in nobody's library. */
    /** As much as anybody could want of it. */
    @Volatile var many = emptyList<Record>()
    val public = listOf(Record("playlist", 31, "Low Light", "", songs.take(6)), Record("playlist", 32, "Slow Sunday", "", songs.take(4)))
    /** Everybody can see everybody's Spotify, and it may be that nobody has said whose is whose. */
    @Volatile var shared = false; @Volatile var owned = true
    /** A song takes this long to get going when it's gone to, and one that's asked for meanwhile waits its turn, as the real one's do. */
    @Volatile var loads = 0L
    /** Every song that got as far as playing. */
    val began = CopyOnWriteArrayList<String>()
    private val loader = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun load(p: Player, at: Int) { if (loads == 0L) { p.at = at; go(p, 0.0) } else loader.execute { Thread.sleep(loads); synchronized(this) { p.at = at; go(p, 0.0) } } }
    /** There are pictures of whoever made it that would fill a screen. */
    @Volatile var scenic = false
    /** Which of them there are, and which can't be fetched. */
    @Volatile var scenes = listOf(20)
    @Volatile var broken = emptySet<Int>()
    /** Every picture that was fetched, as it was asked for. */
    val fetched = CopyOnWriteArrayList<String>()
    /** The first of the songs' three pictures. These are records' too. */
    @Volatile var covers = 3
    /** Songs that are there and can't be played. */
    @Volatile var withdrawn = emptySet<String>()
    /** Who asked for it to play, each time. */
    val starters = CopyOnWriteArrayList<String>()

    private val web = StandIn { x ->
        when {
            x.path == "/auth/login" -> JSONObject(x.body).getJSONObject("credentials").let { c -> if (c.getString("password") == "right") Answer(200, """{"success":true,"token":"t-${c.getString("username")}","user":{}}""") else Answer(401, "{}") }
            x.path == "/auth/me" -> x.headers["authorization"].orEmpty().removePrefix("Bearer t-").let { n -> if (n.isEmpty() || "Bearer" in n) Answer(401) else Answer(200, """{"user_id":"u-$n","username":"$n","display_name":null}""") }
            x.path == "/info" -> Answer(200, """{"server_id":"x","server_version":"2.11.0","schema_version":30}""")
            x.path.startsWith("/imageproxy/") -> { fetched += "${x.path}?${x.query}"; x.path.substringAfterLast('/').toInt().let { if (it in broken) Answer(404) else Answer(200, file = paint(it)) } }
            x.path == "/ws" -> Answer(101, talk = ::talk)
            // The same questions one at a time, from anybody, without a line of their own.
            x.path == "/api" -> {
                val who = x.headers["authorization"].orEmpty().removePrefix("Bearer t-"); val m = JSONObject(x.body); val what = m.getString("command"); val args = m.getJSONObject("args")
                if (who == gone) Answer(401, "{}") else { asked += "$what $args"; asker += "$who $what"; if (late(what, args)) Thread.sleep(late); no[what]?.let { Answer(500, JSONObject().put("message_id", "h").put("error_code", 1).put("details", it).toString()) } ?: runCatching { Answer(200, (answer(what, args, who) ?: JSONObject.NULL).toString()) }.getOrElse { Answer(500, JSONObject().put("message_id", "h").put("error_code", 1).put("details", it.message).toString()) } }
            }
            else -> Answer(404)
        }
    }
    /** Whoever's way in no longer works. */
    @Volatile var gone = ""
    val url get() = web.url
    override fun close() { loader.shutdownNow(); web.close(); talks.forEach { runCatching { it.hangUp() } }; talks.clear() }

    /** Hangs up on everybody, and answers when they ring again. */
    fun drop() { talks.forEach { runCatching { it.hangUp() } }; talks.clear() }

    private fun talk(t: Talk) {
        t.say(JSONObject().put("server_id", "x").put("server_version", "2.11.0"))
        var who = ""
        while (true) {
            val m = t.hear(); val id = m.getString("message_id"); val what = m.getString("command"); val args = m.optJSONObject("args") ?: JSONObject()
            fun reply(r: Any?) = t.say(JSONObject().put("message_id", id).put("result", r ?: JSONObject.NULL))
            if (what == "auth") {
                who = args.getString("token").removePrefix("t-")
                if (who == "nobody") { t.say(JSONObject().put("message_id", id).put("error_code", 20).put("details", "Invalid token")); return }
                reply(JSONObject().put("authenticated", true)); talks += t; continue
            }
            if (what != "players/all" && what != "player_queues/all" && what != "players/cmd/volume_set") asked += "$what $args"
            if (slow > 0) Thread.sleep(slow)
            if (late(what, args)) { Thread { runCatching { Thread.sleep(late); reply(answer(what, args, who)) } }.start(); continue }
            no[what]?.let { t.say(JSONObject().put("message_id", id).put("error_code", 1).put("details", it)); null } ?: if (what in no) Unit else runCatching { answer(what, args, who) }.let { r -> r.exceptionOrNull()?.let { t.say(JSONObject().put("message_id", id).put("error_code", 1).put("details", it.message)) } ?: reply(r.getOrNull()) }
        }
    }

    private fun find(id: String) = players.first { it.id == id }
    private fun now() = System.currentTimeMillis() / 1000.0

    @Synchronized private fun answer(what: String, a: JSONObject, who: String): Any? {
        val p = (a.optString("player_id").ifEmpty { a.optString("queue_id") }.ifEmpty { a.optString("target_player") }.ifEmpty { a.optString("source_queue_id") }).let { id -> players.firstOrNull { it.id == id } }
        fun list(l: List<Record>) = JSONArray(l.map(::record))
        when (what) {
            "players/all" -> return JSONArray(players.map(::player))
            "player_queues/all" -> return JSONArray(players.map(::queue))
            "player_queues/items" -> return JSONArray(p!!.songs.drop(a.optInt("offset")).take(a.optInt("limit")))
            "music/recently_played_items" -> return JSONArray(of(who).take(if (who == "alex") 2 else 7).map { r -> record(r).put("provider", "library").apply { for (k in listOf("provider_mappings", "artists", "owner")) remove(k) } })
            "music/playlists/library_items", "music/albums/library_items" -> {
                val kind = if ("playlists" in what) "playlist" else "album"; val only = a.optJSONArray("provider")?.let { l -> List(l.length()) { l.getString(it) } }
                return list((if (shared) lots.filter { r -> only == null || only.any { "--" in it && r in of(it.substringAfter("--")) } } else of(who)).filter { it.kind == kind })
            }
            "providers" -> return JSONArray().put(JSONObject().put("domain", "builtin").put("instance_id", "builtin").put("name", "Music Assistant")).also { l -> for (n in if (shared) listOf("ben", "alex") else listOf(who)) l.put(JSONObject().put("domain", "spotify").put("instance_id", "spotify--$n").put("name", "Spotify [$n]")) }
            "config/providers" -> return JSONArray(listOf("ben", "ana", "alex").map { n -> JSONObject().put("domain", "spotify").put("instance_id", "spotify--$n").put("name", JSONObject.NULL).put("access", if (owned) JSONObject().put("owner", "u-$n") else JSONObject().put("owner", JSONObject.NULL)) })
            "music/item_by_uri" -> return (lots + public + deep).firstOrNull { it.uri == a.getString("uri") }?.let { record(it).put("year", 2021) }
            "music/artists/get" -> return record(lots.first { it.kind == "artist" }).put("metadata", JSONObject().put("images", JSONArray((listOf("thumb" to 6) + if (scenic) listOf("landscape" to 21) + scenes.map { "fanart" to it } else emptyList()).map { (k, n) -> JSONObject().put("type", k).put("path", "x").put("proxy_id", "$n") })))
            "music/albums/album_tracks", "music/playlists/playlist_tracks" -> if (a.optString("provider_instance_id_or_domain") == "radio_playlist") return JSONArray(radio(a.getString("item_id")).songs.map { track(songs.indexOf(it), it) }) else if ("playlist" in what && !sees(who, a.getInt("item_id"))) throw Hidden() else return JSONArray((lots + public).first { it.id == a.getInt("item_id") }.songs.let { s -> if ("playlist" in what) (if (long) List(250) { i -> s[i % s.size] } else s).drop(a.optInt("offset")).take(a.optInt("limit", 500)) else s }.map { track(songs.indexOf(it), it) })
            "music/artists/top_tracks" -> return JSONArray(songs.take(5).mapIndexed { i, s -> track(i, s) })
            "music/artists/artist_albums" -> return list(lots.filter { it.kind == "album" }).also { l -> for (i in 0 until l.length()) l.getJSONObject(i).put("year", 2024 - i) }
            "music/search" -> a.getString("search_query").lowercase().let { q ->
                // Only what was asked for. Its own library is what each of them has, and in deep there's more than is on any shelf.
                val kinds = a.getJSONArray("media_types").let { l -> List(l.length()) { l.getString(it) } }; val own = a.has("providers")
                fun some(kind: String) = if (kind !in kinds) JSONArray() else list((if (own) of(who) + deep else lots + public + many).filter { it.kind == kind && (q in it.title.lowercase() || q in it.by.lowercase()) }.take(a.optInt("limit", 25)))
                return JSONObject().put("artists", some("artist")).put("albums", some("album")).put("playlists", some("playlist")).put("radio", JSONArray())
                    .put("tracks", if ("track" !in kinds || own) JSONArray() else JSONArray(songs.withIndex().filter { q in it.value.lowercase() }.map { (i, s) -> track(i, s) }))
            }
            "player_queues/play_media" -> {
                a.optString("media").takeIf { it.startsWith("spotify://playlist/") }?.let { if (!sees(who, it.substringAfterLast('/').toInt())) throw Hidden() }
                starters += who
                fun song(uri: String) = songs[uri.substringAfterLast('/').toInt() - 100]
                val some = a.optJSONArray("media")
                val r = if (some != null) Record("track", 0, "", songs = List(some.length()) { song(some.getString(it)) }) else a.getString("media").takeIf { it.startsWith(RADIO) }?.let { radio(it.removePrefix(RADIO)) } ?: lots.firstOrNull { it.uri == a.getString("media") } ?: Record("track", 0, "", songs = listOf(song(a.getString("media"))))
                put(p!!, a.optString("start_item").takeIf { it.isNotEmpty() }?.let { from -> Record(r.kind, r.id, r.title, r.by, r.songs.dropWhile { it != song(from) }) } ?: r, who, a.optString("option"),
                    // As the real one does: not told, a playlist goes on being shuffled if what was on before it was. Anything with an order of its own doesn't.
                    mixed = if (a.has("shuffle")) a.getBoolean("shuffle") else p.shuffled && r.kind == "playlist")
            }
            "player_queues/play_index" -> load(p!!, a.get("index").let { to -> if (to is Int) to else p.songs.indexOfFirst { it.getString("queue_item_id") == to } })
            "player_queues/delete_item", "player_queues/move_item", "player_queues/move_item_end" -> {
                val i = p!!.songs.indexOfFirst { it.getString("queue_item_id") == a.optString("queue_item_id").ifEmpty { a.optString("item_id_or_index") } }
                if (i <= p.at) throw Stays()
                val l = ArrayList(p.songs); val one = l.removeAt(i)
                if ("delete" !in what) l.add(if ("end" in what) l.size else a.getInt("pos_shift").let { if (it == 0) p.at + 1 else (i + it).coerceIn(p.at + 1, l.size) }, one)
                p.songs = l; tell(p, lined = true)
            }
            "player_queues/shuffle" -> { p!!.shuffled = a.getBoolean("shuffle_enabled"); val rest = p.songs.drop(p.at + 1); p.songs = p.songs.take(p.at + 1) + if (p.shuffled) rest.reversed() else rest.sortedBy { it.getString("queue_item_id").drop(1).toInt() }; tell(p, lined = true) }
            "player_queues/repeat" -> { p!!.again = a.getString("repeat_mode"); tell(p) }
            "player_queues/transfer" -> { val to = find(a.getString("target_queue_id")); to.songs = p!!.songs; to.at = p.at; val from = place(p); halt(p, "idle"); p.songs = emptyList(); go(to, from); tell(p) }
            "players/cmd/play" -> go(p!!, p.place)
            "players/cmd/pause" -> { p!!.place = place(p); halt(p, "paused") }
            "players/cmd/stop" -> { p!!.place = 0.0; halt(p, "idle") }
            "players/cmd/next" -> load(p!!, p.at + 1)
            "players/cmd/previous" -> load(p!!, maxOf(0, p.at - 1))
            "players/cmd/volume_set" -> { p!!.volume = a.getInt("volume_level"); tell(p) }
            "players/cmd/set_members" -> {
                a.optJSONArray("player_ids_to_add")?.let { l -> for (i in 0 until l.length()) find(l.getString(i)).let { it.leader = p!!.id; it.state = p.state; if (p.with.isEmpty()) p.with += p.id; p.with += it.id; tell(it) } }
                a.optJSONArray("player_ids_to_remove")?.let { l -> for (i in 0 until l.length()) out(find(l.getString(i))) }
                tell(p!!)
            }
            "players/cmd/ungroup" -> if (p!!.with.size > 1) {
                val to = find(p.with.first { it != p.id }); to.songs = p.songs; to.at = p.at; val from = place(p); val on = p.state == "playing"
                p.with.filter { it != p.id }.forEach { find(it).leader = if (it == to.id) "" else to.id }; to.with = ArrayList(p.with - p.id).also { if (it.size < 2) it.clear() }
                p.with.clear(); p.songs = emptyList(); halt(p, "idle"); if (on) go(to, from) else tell(to)
            } else { val l = p.leader; out(p); if (l.isNotEmpty()) tell(find(l)) }
        }
        return null
    }

    /** Somebody's own playlist is only for them, whoever has its address. */
    private fun sees(who: String, id: Int) = shared || of(who).any { it.kind == "playlist" && it.id == id } || lots.none { it.kind == "playlist" && it.id == id }
    /** A radio: other songs every time it's asked, from wherever it had got to. It goes by the whole address of what it's like. */
    private fun radio(seed: String) = Record("playlist", 0, (seed.substringAfterLast('/').toInt().let { n -> (lots + public).firstOrNull { it.uri == seed }?.title ?: songs[n - 100] }) + " Endless Mix", "", List(6) { songs[(radios * 2 + it) % songs.size] }, address = "$RADIO$seed").also { radios++ }
    @Volatile private var radios = 0
    private class Hidden : Exception("playlist is not available"); private class Stays : Exception("This item was already played, is playing or is lined up next on Snug TV, so it can not be moved or removed anymore.")

    private fun out(p: Player) { val l = players.firstOrNull { it.id == p.leader } ?: return; l.with.remove(p.id); if (l.with.size < 2) l.with.clear(); p.leader = ""; p.state = "idle"; tell(p) }
    private fun place(p: Player) = p.place + if (p.state == "playing") now() - p.since else 0.0
    private fun halt(p: Player, state: String) { p.state = state; p.with.forEach { find(it).state = state }; tell(p) }
    private fun go(p: Player, place: Double) { p.state = "playing"; p.with.forEach { find(it).state = "playing" }; p.place = place; p.since = now(); p.songs.getOrNull(p.at)?.let { began += it.getString("name") }; tell(p) }

    /** Has it playing there, as [who] would have it. */
    @Synchronized fun put(p: Player, r: Record, who: String, option: String = "replace", place: Double = 0.0, mixed: Boolean = false) {
        val new = r.songs.map { s -> songs.indexOf(s).let { i ->
            JSONObject().put("queue_item_id", "q${++made}").put("name", s).put("duration", 201 + i * 13).put("userid", "u-$who").put("media_item", track(i, s)).put("streamdetails", JSONObject().put("provider", "spotify--9"))
                .put("origin", if (r.title.isEmpty()) JSONObject.NULL else JSONObject().put("container", JSONObject().put("name", r.title).put("uri", r.uri)))
        } }
        p.shuffled = mixed
        if (option == "add") p.songs += new else if (option == "next") p.songs = p.songs.take(p.at + 1) + new + p.songs.drop(p.at + 1) else { p.songs = if (mixed) new.take(1) + new.drop(1).reversed() else new; p.at = 0; go(p, place) }
        tell(p, lined = true)
    }
    private var made = 0

    private fun track(i: Int, s: String) = JSONObject().put("media_type", "track").put("uri", "spotify://track/${100 + i}").put("name", s).put("version", "").put("is_playable", s !in withdrawn).put("artists", JSONArray().put(artist(if (i == 4) "Anna Quill" else "The Low Tide"))).put("duration", 201 + i * 13)
        .put("album", JSONObject().put("media_type", "album").put("uri", slowWeather.uri).put("name", slowWeather.title))
        .put("image", JSONObject().put("type", "thumb").put("path", "x").put("proxy_id", "${covers + i % 3}"))
    private fun artist(name: String) = JSONObject().put("name", name).apply { if (name == "The Low Tide") put("media_type", "artist").put("uri", "spotify://artist/6") }
    /** Playlists go on for longer than anybody asks for at once. */
    @Volatile var long = false
    private fun record(r: Record) = JSONObject().put("media_type", r.kind).put("uri", r.uri).put("name", r.title).put("version", "").put("is_playable", true).put("owner", "ben").put("provider_mappings", JSONArray().put(JSONObject().put("provider_domain", "spotify")))
        .put("artists", if (r.by.isEmpty()) JSONArray() else JSONArray().put(artist(r.by))).put("image", JSONObject().put("type", "thumb").put("path", "x").put("proxy_id", "${r.id}"))

    private fun player(p: Player) = JSONObject().put("player_id", p.id).put("provider", p.provider).put("type", "player").put("name", p.name).put("available", true).put("enabled", true).put("playback_state", p.state).put("volume_level", p.volume)
        .put("volume_muted", false).put("group_members", JSONArray(p.with)).put("can_group_with", JSONArray(if (p.near) players.filter { it.near && it !== p }.map { it.id } else emptyList<String>())).put("synced_to", p.leader.ifEmpty { JSONObject.NULL })
        .put("active_group", JSONObject.NULL).put("active_source", p.leader.ifEmpty { p.id }).put("source_list", JSONArray()).put("hide_in_ui", false).put("private", false).put("current_media", JSONObject.NULL)
        .put("device_info", JSONObject().put("manufacturer", p.maker).put("identifiers", if (p === tv) JSONObject().put("uuid", NAME) else JSONObject()))
    private fun queue(p: Player) = JSONObject().put("queue_id", p.id).put("state", p.state).put("items", p.songs.size).put("shuffle_enabled", p.shuffled).put("repeat_mode", p.again).put("current_index", p.at).put("current_item", p.songs.getOrNull(p.at) ?: JSONObject.NULL).put("next_item", p.songs.getOrNull(p.at + 1) ?: JSONObject.NULL)
        .put("elapsed_time", p.place).put("elapsed_time_last_updated", p.since).put("sources", JSONArray())

    private fun tell(p: Player, lined: Boolean = false) = talks.forEach { t ->
        if (runCatching { if (lined) t.say(JSONObject().put("event", "queue_items_updated").put("object_id", p.id).put("data", queue(p))); t.say(JSONObject().put("event", "player_updated").put("object_id", p.id).put("data", player(p))); t.say(JSONObject().put("event", "queue_updated").put("object_id", p.id).put("data", queue(p))) }.isFailure) talks -= t
    }

    companion object {
        private const val RADIO = "radio_playlist://playlist/"
        const val KEY = "eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHg"
        /** What this TV calls itself, having that key. */
        val NAME = Keys(Keys.bytes(KEY)).name
    }
}
