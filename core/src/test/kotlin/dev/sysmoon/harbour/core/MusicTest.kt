package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Music Assistant says, and what this TV makes of it. The answers are cut down from real ones. */
class MusicTest {
    private var now = 100_000L
    private var clock = 1_000_000.0
    private val music = Music({ now }, { clock })
    private fun later(s: Double) { now += (s * 1000).toLong(); clock += s }

    private fun player(id: String, name: String, more: String = "", state: String = "idle", near: String = "", provider: String = "sendspin") = JSONObject("""{"player_id":"$id","provider":"$provider","type":"player","name":"$name","available":true,
        "device_info":{"manufacturer":"X","identifiers":{"uuid":"line-$id"}},"playback_state":"$state","volume_level":50,"volume_muted":false,"group_members":[],"can_group_with":[$near],"synced_to":null,"active_source":"$id",
        "source_list":[{"id":"$id","name":"Music Assistant Queue","can_next_previous":true}],"active_group":null,"current_media":null,"enabled":true,"hide_in_ui":false,"private":false}""").also { o -> if (more.isNotEmpty()) JSONObject(more).let { m -> m.keys().forEach { k -> o.put(k, m.get(k)) } } }

    private fun item(n: Int, title: String, who: String = "ben", from: String = "spotify") = """{"queue_id":"tv","queue_item_id":"q$n","name":"The Low Tide - $title","duration":228.0,"image":{"type":"thumb","path":"x.jpg","provider":"$from","remotely_accessible":false,"proxy_id":"art$n"},
        "origin":{"container":{"name":"Slow Weather","uri":"library://album/2","media_type":"album"}},"userid":"$who","media_item":{"uri":"library://track/$n","name":"$title","media_type":"track","duration":228,"artists":[{"name":"The Low Tide"},{"name":"Ada Quill"}],"provider_mappings":[{"provider_domain":"$from"}]}}"""
    private fun queue(id: String, state: String = "playing", place: Double = 10.0, since: Double = clock, who: String = "ben", n: Int = 1) = JSONObject("""{"queue_id":"$id","state":"$state","items":12,"current_index":${n - 1},"elapsed_time":$place,"elapsed_time_last_updated":$since,
        "current_item":${item(n, "Paper Lanterns", who)},"next_item":${item(n + 1, "Northbound", who)},"sources":[{"name":"Slow Weather","uri":"library://album/2"}],"shuffle_enabled":false}""")
    private fun begin(players: List<JSONObject>, queues: List<JSONObject> = emptyList()) = music.begin(JSONArray(players), JSONArray(queues))

    @Test fun `an album, a song and a playlist say what they are`() {
        val album = Tune.of(JSONObject("""{"item_id":"3","provider":"library","name":"Drizzle","version":"Deluxe","uri":"library://album/3","is_playable":true,"media_type":"album","provider_mappings":[{"provider_domain":"filesystem_local"}],
            "metadata":{"images":[{"type":"fanart","path":"f.jpg","proxy_id":"wrong"},{"type":"thumb","path":"cover.jpg","proxy_id":"c726"}]},"artists":[{"name":"Small Weather"}]}"""))!!
        assertEquals(Tune("library://album/3", "album", "Drizzle (Deluxe)", "Small Weather", "/imageproxy/c726", "filesystem_local"), album)
        assertEquals("Album · Small Weather", album.line)
        val song = Tune.of(JSONObject("""{"provider":"library","name":"Morning Tide","version":"","uri":"library://track/7","media_type":"track","metadata":{"images":null},"duration":200.0,"artists":[{"name":"The Lanterns"}],"album":{"name":"Quiet Harbour","image":{"type":"thumb","path":"q.jpg","proxy_id":"4b90"}}}"""))!!
        assertEquals("a song wears its album's picture", "/imageproxy/4b90", song.art)
        assertEquals("Song", song.what); assertEquals(200, song.seconds)
        assertNull("nothing this TV plays", Tune.of(JSONObject("""{"name":"R&b","uri":"library://genre/42","media_type":"genre"}""")))
        assertNull(Tune.of(JSONObject("""{"name":"Gone","uri":"x","media_type":"album","is_playable":false}""")))
        assertEquals(listOf(album, song), Tune.kept(JSONArray(listOf(album.toJson(), song.toJson())).toString()))
        assertEquals(emptyList<Tune>(), Tune.kept("nonsense"))
    }

    @Test fun `the lists Music Assistant makes up aren't among yours`() {
        val a = JSONArray("""[{"name":"500 Random tracks","uri":"library://playlist/4","media_type":"playlist","owner":"Music Assistant","is_editable":false},{"name":"Summer BBQ","uri":"library://playlist/9","media_type":"playlist","owner":"ben","is_editable":true}]""")
        assertEquals(listOf("Summer BBQ"), Tune.list(a).map { it.title })
    }

    @Test fun `a search puts what was asked for first, and mixes the rest`() {
        fun one(kind: String, name: String, by: String = "") = """{"name":"$name","uri":"$kind/$name","media_type":"$kind","artists":[{"name":"$by"}]}"""
        val found = Tune.found("low tide", JSONObject("""{"artists":[${one("artist", "The Low Tide")}],"albums":[${one("album", "Slow Weather", "The Low Tide")},${one("album", "Low Tide")}],"tracks":[${one("track", "Paper Lanterns", "The Low Tide")}],"playlists":[${one("playlist", "Low Tide, Late")}],"radio":[],"genres":[{"name":"x"}]}"""))
        assertEquals(listOf("Low Tide", "Low Tide, Late", "The Low Tide", "Slow Weather", "Paper Lanterns"), found.map { it.title })
        val mine = listOf(Tune("1", "album", "Café del Mar"), Tune("2", "playlist", "Summer BBQ"), Tune("3", "album", "Slow Weather", "The Low Tide"))
        assertEquals("with or without its accent", listOf("1"), Tune.among("cafe", mine).map { it.uri })
        assertEquals("by who it's by", listOf("3"), Tune.among("low ti", mine).map { it.uri })
        assertEquals(emptyList<Tune>(), Tune.among("ummer", mine))
        assertEquals(emptyList<Tune>(), Tune.among("  ", mine))
    }

    @Test fun `what's on here, how far it has got, and whose it is`() {
        begin(listOf(player("tv", "Snug TV", state = "playing"), player("k", "Kitchen Hub")), listOf(queue("tv")))
        val p = music.on("tv")!!
        assertEquals("Paper Lanterns", p.song.title); assertEquals("The Low Tide, Ada Quill", p.song.by); assertEquals("/imageproxy/art1", p.song.art)
        assertEquals("ben", p.song.who); assertEquals("Slow Weather", p.song.list); assertEquals("library://album/2", p.song.listUri); assertEquals("spotify", p.song.from)
        assertTrue(p.on); assertFalse(p.outside); assertEquals("Snug TV", p.where)
        assertEquals(10.0, p.place(now), .01); assertEquals(12.5, p.place(now + 2500), .01)
        assertEquals("no further than the end", 228.0, p.place(now + 900_000), .01)
        assertEquals("Northbound", music.next("tv")!!.title)
        assertNull(music.on("k")); assertNull(music.on("nobody"))
        assertEquals("tv", music.known("line-tv")!!.id)
        later(5.0)
        assertEquals("said a while ago, and it has gone on since", 15.0, music.on("tv")!!.place(now), .01)
        assertTrue(music.take("queue_updated", "tv", queue("tv", "paused", 15.0)))
        later(60.0)
        assertEquals(15.0, music.on("tv")!!.place(now), .01); assertFalse(music.on("tv")!!.on)
    }

    @Test fun `a server whose clock is wrong doesn't put the bar in the wrong place`() {
        for (off in listOf(-3600.0, 3600.0)) {
            begin(listOf(player("tv", "Snug TV")), listOf(queue("tv", since = clock + off)))
            // Something said just now says how far apart they are.
            music.take("queue_updated", "tv", queue("tv", place = 20.0, since = clock + off))
            later(3.0)
            assertEquals("$off", 23.0, music.on("tv")!!.place(now), .1)
            music.take("queue_time_updated", "tv", 40)
            later(2.0)
            assertEquals("$off", 42.0, music.on("tv")!!.place(now), .1)
        }
    }

    @Test fun `only what can be seen counts as a change`() {
        begin(listOf(player("tv", "Snug TV")), listOf(queue("tv")))
        val was = music.on("tv")
        later(4.0); music.take("queue_updated", "tv", queue("tv", place = 14.0, since = clock))
        assertTrue(music.on("tv")!!.same(was))
        music.take("queue_updated", "tv", queue("tv", place = 60.0, since = clock))
        assertFalse("somebody moved it", music.on("tv")!!.same(was))
        assertFalse(music.take("player_updated", "k", JSONObject("""{"player_id":"k","available":false}""")))
        assertFalse(music.take("something_new", "k", null))
    }

    @Test fun `rooms together are one piece of music, led by one of them`() {
        begin(listOf(player("tv", "Snug TV", """{"group_members":["k","tv","h"]}""", "playing"), player("k", "Kitchen TV", """{"synced_to":"tv"}""", "playing"), player("h", "Hall Tablet", """{"synced_to":"tv"}""", "playing"), player("b", "Bedroom")), listOf(queue("tv"), queue("b", "idle")))
        val p = music.on("k")!!
        assertEquals("tv", p.lead); assertEquals(listOf("tv", "k", "h"), p.rooms); assertEquals("3 speakers", p.where)
        assertEquals("one of them, and what's stopped in the bedroom", listOf("tv", "b"), music.anywhere().map { it.lead })
        assertEquals("Kitchen TV and Hall Tablet", Rooms.names(listOf("Kitchen TV", "Hall Tablet")))
        assertTrue(music.take("player_removed", "h", null))
        assertEquals(listOf("Snug TV", "Kitchen TV"), music.on("tv")!!.names)
    }

    @Test fun `where it could play goes from this TV to those that can't join in`() {
        val near = "\"k\",\"h\",\"r\""
        begin(listOf(player("n", "Bedroom speaker", provider = "chromecast"), player("r", "Record Player Speaker", provider = "airplay"), player("h", "Hall Tablet"), player("k", "Kitchen TV", """{"synced_to":"tv"}"""),
            player("tv", "Snug TV", """{"group_members":["tv","k"]}""", near = near), player("x", "Hidden one", """{"hide_in_ui":true}""")), listOf(queue("tv")))
        val all = music.choices("tv", "tv")
        assertEquals(listOf("Snug TV" to Music.Fit.HERE, "Hall Tablet" to Music.Fit.IN_TIME, "Kitchen TV" to Music.Fit.IN_TIME, "Record Player Speaker" to Music.Fit.LOOSE, "Bedroom speaker" to Music.Fit.ALONE), all.map { it.speaker.name to it.fit })
        assertEquals(listOf("Snug TV", "Kitchen TV"), all.filter { it.on }.map { it.speaker.name })
        assertEquals("one that's hidden can still be turned off while it's playing", listOf("tv", "k", "r"), music.choices("tv", "tv", setOf("h", "k", "n")).map { it.speaker.id })
    }

    @Test fun `a phone's own Spotify has a song, but no list of them`() {
        begin(listOf(player("tv", "Snug TV", """{"active_source":"spotify_connect--abc","source_list":[{"id":"spotify_connect--abc","name":"Spotify Connect","can_next_previous":true}],
            "current_media":{"uri":"spotify:track:1","title":"Copper Wire","artist":"Ada Quill","image_url":"https://i.scdn.co/x","duration":236,"elapsed_time":30.0,"elapsed_time_last_updated":$clock}}""", "playing")), listOf(queue("tv", "idle")))
        val p = music.on("tv")!!
        assertTrue(p.outside); assertTrue(p.steps); assertTrue(p.on)
        assertEquals("Copper Wire", p.song.title); assertEquals("Spotify Connect", p.song.list); assertEquals("https://i.scdn.co/x", p.song.art); assertEquals("spotify_connect", p.song.from)
        later(4.0); assertEquals(34.0, music.on("tv")!!.place(now), .01)
    }

    @Test fun `a station says what it's playing as it goes`() {
        val s = Music.song(JSONObject("""{"queue_item_id":"1","name":"Harbour FM","duration":null,"media_item":{"uri":"library://radio/1","name":"Harbour FM","media_type":"radio"},"streamdetails":{"provider":"tunein--x","stream_metadata":{"title":"Northbound","artist":"Ada Quill","image_url":null}}}"""))!!
        assertEquals("Northbound", s.title); assertEquals("Ada Quill", s.by); assertEquals(0, s.seconds); assertEquals("tunein", s.from)
        assertNull(Music.song(null))
    }

    @Test fun `a speaker is in a room, if that's what it's called after`() {
        assertEquals("the kitchen", Rooms.of("Kitchen TV")); assertEquals("the bedroom", Rooms.of("Bedroom Portal")); assertEquals("the living room", Rooms.of("Living Room Smart TV"))
        assertNull(Rooms.of("Record Player Speaker")); assertNull(Rooms.of("TV"))
        assertEquals("in the hall", Rooms.at("Hall Tablet")); assertEquals("on Soundbar", Rooms.at("Soundbar"))
    }

    @Test fun `play this, in there`() {
        val all = listOf(Speaker("k", "Kitchen TV"), Speaker("s", "Soundbar"))
        assertEquals(Request("Slow Weather", "k"), Request.of("Play Slow Weather in the kitchen", all))
        assertEquals(Request("jazz", "s"), Request.of("play some jazz on the soundbar.", all))
        assertEquals("a song can have a room in its name", Request("Dancing in the Dark", null), Request.of("play Dancing in the Dark", all))
        assertNull("only a search", Request.of("Slow Weather", all)); assertNull(Request.of("play", all)); assertNull(Request.of("Playtime", all))
    }
}
