package dev.sysmoon.harbour

import dev.sysmoon.harbour.core.Keys
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Music Assistant, as far as Harbour can tell: five speakers, two people with a Spotify each, and records nobody has made. It takes
 * a moment over things, as the real one does, and says what has changed. It sends no sound.
 */
class PretendMusic(private val paint: (Int) -> ByteArray) : AutoCloseable {
    class Player(val id: String, var name: String, val maker: String, val near: Boolean = true, val provider: String = "sendspin--1") {
        var volume = 40; var with = ArrayList<String>(); var leader = ""; var state = "idle"; var at = 0; var place = 0.0; var since = 0.0
        var songs = emptyList<JSONObject>()
    }
    val tv = Player("tv", "Snug TV", "Harbour"); val kitchen = Player("kitchen", "Kitchen TV", "Harbour"); val hall = Player("hall", "Hall Tablet", "Samsung")
    val bedroom = Player("bedroom", "Bedroom Portal", "Facebook"); val lounge = Player("lounge", "Living Room Speaker", "Google", near = false, provider = "chromecast--1")
    val players = listOf(tv, kitchen, hall, bedroom, lounge)
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var slow = 0L
    /** What it says no to, and why. */
    val no = HashMap<String, String>()
    @Volatile private var talks = CopyOnWriteArrayList<Talk>()

    class Record(val kind: String, val id: Int, val title: String, val by: String = "", val songs: List<String> = emptyList()) { val uri get() = "spotify://$kind/$id" }
    private val songs = listOf("Paper Lanterns", "Slack Water", "Everything the Lighthouse Knew About Us", "Low Sun", "Harbour Lights", "The Long Way Home", "Weather Station", "Salt", "Small Hours")
    val liked = Record("playlist", 1, "Liked Songs", "", songs); val barbecue = Record("playlist", 2, "Summer BBQ", "", songs.reversed()); val slowWeather = Record("album", 3, "Slow Weather", "The Low Tide", songs)
    val all = listOf(liked, barbecue, slowWeather, Record("album", 4, "Tidelands", "Marsh & Fen", songs), Record("playlist", 5, "Low Tide, Late", "", songs), Record("artist", 6, "The Low Tide", "", songs), Record("album", 7, "Night Ferry", "Anna Quill", songs),
        Record("playlist", 8, "Sunday Morning", "", songs), Record("album", 9, "A Field Guide to Small Birds", "Wren", songs), Record("playlist", 10, "Cooking", "", songs))
    @Volatile var empty = false

    private val web = StandIn { x ->
        when {
            x.path == "/auth/login" -> JSONObject(x.body).getJSONObject("credentials").let { c -> if (c.getString("password") == "right") Answer(200, """{"success":true,"token":"t-${c.getString("username")}","user":{}}""") else Answer(401, "{}") }
            x.path == "/auth/me" -> x.headers["authorization"].orEmpty().removePrefix("Bearer t-").let { n -> if (n.isEmpty() || "Bearer" in n) Answer(401) else Answer(200, """{"user_id":"u-$n","username":"$n","display_name":null}""") }
            x.path == "/info" -> Answer(200, """{"server_id":"x","server_version":"2.11.0","schema_version":30}""")
            x.path.startsWith("/imageproxy/") -> Answer(200, file = paint(x.path.substringAfterLast('/').toInt()))
            x.path == "/ws" -> Answer(101, talk = ::talk)
            else -> Answer(404)
        }
    }
    val url get() = web.url
    override fun close() { web.close(); talks.forEach { runCatching { it.hangUp() } }; talks.clear() }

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
            no[what]?.let { t.say(JSONObject().put("message_id", id).put("error_code", 1).put("details", it)); null } ?: if (what in no) Unit else reply(answer(what, args, who))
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
            "music/recently_played_items" -> return if (empty) JSONArray() else list(all.take(7))
            "music/playlists/library_items" -> return if (empty) JSONArray() else list(all.filter { it.kind == "playlist" })
            "music/albums/library_items" -> return if (empty) JSONArray() else list(all.filter { it.kind == "album" })
            "music/search" -> a.getString("search_query").lowercase().let { q ->
                fun of(kind: String) = list(all.filter { it.kind == kind && (q in it.title.lowercase() || q in it.by.lowercase()) })
                return JSONObject().put("artists", of("artist")).put("albums", of("album")).put("playlists", of("playlist")).put("radio", JSONArray())
                    .put("tracks", JSONArray(songs.withIndex().filter { q in it.value.lowercase() }.map { (i, s) -> track(i, s) }))
            }
            "player_queues/play_media" -> put(p!!, all.firstOrNull { it.uri == a.getString("media") } ?: Record("track", 0, "", songs = listOf(songs[a.getString("media").substringAfterLast('/').toInt() - 100])), who, a.optString("option"))
            "player_queues/play_index" -> { p!!.at = p.songs.indexOfFirst { it.getString("queue_item_id") == a.getString("index") }; go(p, 0.0) }
            "player_queues/transfer" -> { val to = find(a.getString("target_queue_id")); to.songs = p!!.songs; to.at = p.at; val from = place(p); halt(p, "idle"); p.songs = emptyList(); go(to, from); tell(p) }
            "players/cmd/play" -> go(p!!, p.place)
            "players/cmd/pause" -> { p!!.place = place(p); halt(p, "paused") }
            "players/cmd/stop" -> { p!!.place = 0.0; halt(p, "idle") }
            "players/cmd/next" -> { p!!.at++; go(p, 0.0) }
            "players/cmd/previous" -> { p!!.at = maxOf(0, p.at - 1); go(p, 0.0) }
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

    private fun out(p: Player) { val l = players.firstOrNull { it.id == p.leader } ?: return; l.with.remove(p.id); if (l.with.size < 2) l.with.clear(); p.leader = ""; p.state = "idle"; tell(p) }
    private fun place(p: Player) = p.place + if (p.state == "playing") now() - p.since else 0.0
    private fun halt(p: Player, state: String) { p.state = state; p.with.forEach { find(it).state = state }; tell(p) }
    private fun go(p: Player, place: Double) { p.state = "playing"; p.with.forEach { find(it).state = "playing" }; p.place = place; p.since = now(); tell(p) }

    /** Has it playing there, as [who] would have it. */
    @Synchronized fun put(p: Player, r: Record, who: String, option: String = "replace", place: Double = 0.0) {
        val new = r.songs.map { s -> songs.indexOf(s).let { i ->
            JSONObject().put("queue_item_id", "q${++made}").put("name", s).put("duration", 201 + i * 13).put("userid", "u-$who").put("media_item", track(i, s)).put("streamdetails", JSONObject().put("provider", "spotify--9"))
                .put("origin", JSONObject().put("container", JSONObject().put("name", r.title).put("uri", r.uri)))
        } }
        if (option == "add") p.songs += new else if (option == "next") p.songs = p.songs.take(p.at + 1) + new + p.songs.drop(p.at + 1) else { p.songs = new; p.at = 0; go(p, place) }
        tell(p)
    }
    private var made = 0

    private fun track(i: Int, s: String) = JSONObject().put("media_type", "track").put("uri", "spotify://track/${100 + i}").put("name", s).put("version", "").put("artists", JSONArray().put(JSONObject().put("name", "The Low Tide"))).put("duration", 201 + i * 13)
        .put("image", JSONObject().put("type", "thumb").put("path", "x").put("proxy_id", "${3 + i % 3}"))
    private fun record(r: Record) = JSONObject().put("media_type", r.kind).put("uri", r.uri).put("name", r.title).put("version", "").put("is_playable", true).put("owner", "ben").put("provider_mappings", JSONArray().put(JSONObject().put("provider_domain", "spotify")))
        .put("artists", if (r.by.isEmpty()) JSONArray() else JSONArray().put(JSONObject().put("name", r.by))).put("image", JSONObject().put("type", "thumb").put("path", "x").put("proxy_id", "${r.id}"))

    private fun player(p: Player) = JSONObject().put("player_id", p.id).put("provider", p.provider).put("type", "player").put("name", p.name).put("available", true).put("enabled", true).put("playback_state", p.state).put("volume_level", p.volume)
        .put("volume_muted", false).put("group_members", JSONArray(p.with)).put("can_group_with", JSONArray(if (p.near) players.filter { it.near && it !== p }.map { it.id } else emptyList<String>())).put("synced_to", p.leader.ifEmpty { JSONObject.NULL })
        .put("active_group", JSONObject.NULL).put("active_source", p.leader.ifEmpty { p.id }).put("source_list", JSONArray()).put("hide_in_ui", false).put("private", false).put("current_media", JSONObject.NULL)
        .put("device_info", JSONObject().put("manufacturer", p.maker).put("identifiers", if (p === tv) JSONObject().put("uuid", NAME) else JSONObject()))
    private fun queue(p: Player) = JSONObject().put("queue_id", p.id).put("state", p.state).put("items", p.songs.size).put("current_index", p.at).put("current_item", p.songs.getOrNull(p.at) ?: JSONObject.NULL).put("next_item", p.songs.getOrNull(p.at + 1) ?: JSONObject.NULL)
        .put("elapsed_time", p.place).put("elapsed_time_last_updated", p.since).put("sources", JSONArray())

    private fun tell(p: Player) = talks.forEach { t ->
        if (runCatching { t.say(JSONObject().put("event", "player_updated").put("object_id", p.id).put("data", player(p))); t.say(JSONObject().put("event", "queue_updated").put("object_id", p.id).put("data", queue(p))) }.isFailure) talks -= t
    }

    companion object {
        const val KEY = "eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHg"
        /** What this TV calls itself, having that key. */
        val NAME = Keys(Keys.bytes(KEY)).name
    }
}
