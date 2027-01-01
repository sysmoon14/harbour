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

    @Test fun `a song knows its album and who made it, and whose it is`() {
        val o = JSONObject("""{"provider":"spotify--ab","name":"Low Sun","uri":"spotify--ab://track/9x","media_type":"track","duration":200.0,"year":null,"provider_mappings":[{"provider_domain":"spotify","provider_instance":"spotify--ab","item_id":"9x"}],
            "artists":[{"name":"The Low Tide","uri":"spotify--ab://artist/7","media_type":"artist"},{"name":"Wren","uri":"spotify--ab://artist/8","media_type":"artist"}],"album":{"name":"Slow Weather","uri":"library://album/1","media_type":"album","year":2020}}""")
        val t = Tune.of(o, "u-alex")!!
        assertEquals("spotify--ab" to "9x", t.at to t.id); assertEquals("u-alex", t.whose); assertEquals(0, t.year); assertFalse(t.opens)
        assertEquals("The Low Tide", t.artist!!.title); assertEquals("spotify--ab://artist/7", t.artist!!.uri); assertEquals("Slow Weather" to 2020, t.album!!.title to t.album!!.year); assertEquals("library" to "1", t.album!!.at to t.album!!.id); assertTrue(t.album!!.opens)
        assertEquals("u-alex", t.album!!.whose)
        // Kept without saying whose, as that's which shelf it's on.
        val kept = JSONArray(listOf(t.toJson())).toString()
        assertFalse("alex" in kept); assertEquals(listOf(t), Tune.kept(kept, "u-alex"))
        assertEquals("spotify" to "9x", Tune.origin(o)); assertNull(Tune.origin(JSONObject("""{"provider_mappings":[{"provider_domain":"builtin","item_id":"3"}]}"""))); assertNull(Tune.origin(JSONObject()))
        assertEquals("abcde", Tune.turnAbout(listOf("ace", "bd").map { l -> l.map { Tune("$it", "album", "$it") } }).joinToString("") { it.title })
        assertEquals(emptyList<Tune>(), Tune.turnAbout(emptyList()))
        val bare = Tune("library://album/1", "album", "Slow Weather", from = "library"); val full = bare.copy(by = "The Low Tide", from = "spotify"); val other = bare.copy(uri = "library://album/2")
        assertEquals("what was played last is as the library has it", listOf(full, other), Tune.fuller(listOf(bare, other), listOf(full)))
    }

    @Test fun `whose Spotify is on what, as Home Assistant has it`() {
        fun one(state: String, attributes: String) = Account.of(JSONObject("""{"state":"$state","attributes":$attributes}"""))
        val ben = one("playing", """{"friendly_name":"SpotifyPlus Ben","sp_user_display_name":"Ben","source":"iPhone"}""")
        assertEquals("iPhone", ben.elsewhere); assertTrue(ben.of(listOf("Ben Mooney"))); assertTrue(ben.of(listOf("admin", "ben"))); assertFalse(ben.of(listOf("Alex"))); assertFalse(ben.of(listOf("", " "))); assertFalse(ben.sent)
        assertNull("paused", one("paused", """{"source":"iPhone"}""").elsewhere); assertNull(one("playing", "{}").elsewhere)
        assertNull("that's Music Assistant's own", one("playing", """{"source":"Music Assistant Playback"}""").elsewhere)
        val sent = one("playing", """{"friendly_name":"Spotify Alex Jones","source":"Kitchen TV | Music Assistant"}""")
        assertEquals("Kitchen TV", sent.elsewhere); assertTrue(sent.sent); assertTrue(sent.of(listOf("alex")))
        assertEquals(listOf("media_player.spotifyplus_ben", "media_player.spotify_alex"), Account.found("media_player.spotifyplus_ben\n media_player.spotify_alex \n\nsensor.x\n[\"a\"]"))
    }

    @Test fun `the lists Music Assistant makes up aren't among yours`() {
        val a = JSONArray("""[{"name":"500 Random tracks","uri":"library://playlist/4","media_type":"playlist","owner":"Music Assistant","is_editable":false},{"name":"Summer BBQ","uri":"library://playlist/9","media_type":"playlist","owner":"ben","is_editable":true}]""")
        assertEquals(listOf("Summer BBQ"), Tune.list(a).map { it.title })
    }

    @Test fun `there's a radio of anything but a station, and it has what it's like in its address`() {
        val song = Tune("spotify--ab://track/7x", "track", "Salt", "The Low Tide", from = "spotify", whose = "ben")
        val r = song.radio()
        assertEquals("radio_playlist://playlist/spotify--ab://track/7x", r.uri); assertEquals("radio_playlist", r.at); assertEquals("spotify--ab://track/7x", r.id); assertEquals("Salt radio", r.title); assertEquals("Radio", r.what)
        assertTrue(r.endless); assertTrue(r.opens); assertTrue(song.seeds); assertFalse(r.seeds); assertFalse(Tune("library://radio/1", "radio", "Harbour FM").seeds); assertEquals("ben", r.whose); assertEquals("spotify", r.from)
        // It's the same one when Music Assistant speaks of it, by another name, and what it's from is still not known.
        val said = Tune.of(JSONObject("""{"uri":"${r.uri}","name":"Salt Endless Mix","media_type":"playlist","provider":"radio_playlist"}"""))!!
        assertEquals("Salt radio", said.title); assertEquals("", said.from); assertEquals(r.id, said.id)
        assertEquals("Salt radio", Music.song(JSONObject("""{"queue_item_id":"1","name":"Low Sun","origin":{"container":{"name":"Salt Endless Mix","uri":"${r.uri}"}}}"""))!!.list)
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

    @Test fun `what a search finds is in two rows, and somebody going along them has nothing taken from under them`() {
        val theirs = listOf(Tune("a", "playlist", "Wedding Pizza Party"), Tune("b", "playlist", "Wedding"), Tune("c", "playlist", "The Wedding 2.0"), Tune("d", "album", "Wedding Songs"))
        val songs = listOf(Tune("e", "track", "Wedding"), Tune("f", "artist", "Weddings"), Tune("g", "track", "White Dress"))
        fun uris(l: List<Tune>) = l.joinToString("") { it.uri }
        assertEquals("theirs, before anybody else has said anything", "badc", uris(Tune.songs("wedding", theirs, emptyList(), emptyList(), 5)))
        val first = Tune.songs("wedding", theirs, songs, emptyList(), 5); assertEquals("beadf", uris(first))
        assertEquals("what was there stays, and there's more after it", "badce", uris(Tune.songs("wedding", theirs, songs, theirs.let { Tune.songs("wedding", it, emptyList(), emptyList(), 5) }, 5)))
        // The playlist of theirs that there wasn't room for comes before anybody else's, and none is there twice.
        val found = listOf(Tune("h", "playlist", "Big Wedding"), Tune("b", "playlist", "Wedding"), Tune("i", "playlist", "Wedding"))
        assertEquals("c", uris(Tune.lists("wedding", theirs, emptyList(), first, emptyList(), 5))); val lists = Tune.lists("wedding", theirs, found, first, emptyList(), 5); assertEquals("cih", uris(lists))
        assertEquals("cihj", uris(Tune.lists("wedding", theirs, listOf(Tune("j", "playlist", "Wedding")) + found, first, lists, 5))); assertEquals("ci", uris(Tune.lists("wedding", theirs, found, first, emptyList(), 2)))
        assertEquals("ei", uris(Tune.best("wedding", songs + found).filter { it.uri in "ei" })); assertEquals(Tune.KINDS, Tune.SONGS + Tune.LISTS)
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

    @Test fun `what's lined up can be changed, but never what's playing`() {
        val all = Queue("tv", 20, listOf("a", "b", "c", "d", "e").map { Song(it, "u$it", it.uppercase()) }); fun Queue.ids() = songs.joinToString("") { it.id }
        assertEquals("a", all.at(20)?.id); assertEquals("e", all.at(24)?.id); assertNull(all.at(19)); assertNull(all.at(25))
        assertEquals("cde", Queue("tv", 0, all.after("c")).ids()); assertTrue(all.after("x").isEmpty()); assertTrue(all.has("e")); assertFalse(all.has(""))
        assertEquals("abdec", all.moved("c", 2, "a").ids()); assertEquals("adbce", all.moved("d", -2, "a").ids())
        assertEquals("no further than the end", "acdeb", all.moved("b", 9, "a").ids()); assertEquals("or than just after what's playing", "abecd", all.moved("e", -9, "b").ids())
        assertEquals("what has played stays", "abcde", all.moved("a", 2, "c").ids()); assertEquals("and so does what's playing", "abcde", all.moved("c", 1, "c").ids()); assertEquals("abcde", all.moved("x", 1, "a").ids())
        assertEquals("abde", all.without("c").ids()); assertEquals("ab", all.only("b").ids()); assertEquals("and where it begins is the same", 20, all.moved("c", 2, "a").from)
    }

    @Test fun `shuffling and going round again are what the speaker says, or what it has just been asked for`() {
        begin(listOf(player("tv", "Snug TV", state = "playing")), listOf(queue("tv").put("shuffle_enabled", true).put("repeat_mode", "all")))
        assertTrue(music.on("tv")!!.shuffled); assertEquals(Lineup.ALL, music.on("tv")!!.again); assertFalse(music.on("tv")!!.endless)
        music.set("tv", shuffled = false); assertFalse(music.on("tv")!!.shuffled); assertEquals(Lineup.ALL, music.on("tv")!!.again); music.set("tv", again = Lineup.ONE); assertEquals(Lineup.ONE, music.on("tv")!!.again)
        music.take("queue_updated", "tv", queue("tv").put("is_dynamic", true)); assertEquals(Lineup.OFF, music.on("tv")!!.again); assertTrue(music.on("tv")!!.endless)
        assertEquals("a song knows its artist", "The Low Tide", music.on("tv")!!.song.tune!!.by.substringBefore(","))
    }

    @Test fun `pictures of somebody are those meant to go behind things, then whatever else is wide`() {
        fun of(vararg all: Pair<String, String>) = Tune.behind(JSONObject().put("metadata", JSONObject().put("images", JSONArray(all.map { (k, id) -> JSONObject().put("type", k).put("path", "https://x/$id").put("proxy_id", if (id.startsWith("!")) "" else id) }))))
        assertEquals(listOf("/imageproxy/b", "/imageproxy/c"), of("thumb" to "a", "landscape" to "d", "fanart" to "b", "fanart" to "c", "fanart" to "b")); assertEquals(listOf("/imageproxy/d"), of("thumb" to "a", "landscape" to "d")); assertEquals(listOf("https://x/!e"), of("fanart" to "!e"))
        assertTrue("a square one won't do", of("thumb" to "a", "logo" to "b").isEmpty()); assertTrue(Tune.behind(JSONObject()).isEmpty()); assertTrue(Tune.behind(JSONObject("""{"metadata":{"images":null}}""")).isEmpty())
    }

    @Test fun `played from somebody else's account, it's still whose it was to look inside`() {
        val t = Tune("library://playlist/1", "playlist", "Running", whose = "alex")
        val his = t.by("ben"); assertEquals("ben", his.whose); assertEquals("alex", his.reader); assertEquals("alex", his.by("cy").reader)
        assertEquals("and back again it's as it was", t, his.by("alex")); assertEquals("alex", t.reader)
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
