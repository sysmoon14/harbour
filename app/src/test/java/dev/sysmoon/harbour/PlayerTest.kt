package dev.sysmoon.harbour

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Fame
import dev.sysmoon.harbour.core.Mix
import dev.sysmoon.harbour.core.SiloFacts
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.link.Profile
import dev.sysmoon.harbour.play.Controls
import dev.sysmoon.harbour.play.Frames
import dev.sysmoon.harbour.play.Lookout
import dev.sysmoon.harbour.play.Overture
import dev.sysmoon.harbour.play.Panel
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.play.Strip
import dev.sysmoon.harbour.setup.SetupActions
import dev.sysmoon.harbour.ui.Chooser
import dev.sysmoon.harbour.ui.Curtain
import dev.sysmoon.harbour.ui.Kit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Does as it's told, and lets a test say what happens next. */
@UnstableApi
private class PretendPlayer(private val picker: PlayerActivity.Picker, val overture: Overture) {
    /** Without its sound, for now. */
    val hushed get() = picker.hushed

    val listeners = ArrayList<Player.Listener>()
    val played = ArrayList<Pair<String, Long>>()
    val sought = ArrayList<Long>()
    /** How far before and after would do, for the last of those. */
    var near = 0L to 0L
    var knows = false
    var position = 0L
    var ahead = 0L
    var state = Player.STATE_IDLE
    var going = false
    var prepared = 0
    var released = false

    val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, m, args ->
        when (m.name) {
            "addListener" -> { listeners += args[0] as Player.Listener; null }
            "setMediaItem" -> { val at = args.getOrNull(1) as? Long ?: 0L; played += (args[0] as MediaItem).localConfiguration!!.uri.toString() to at; position = at; null }
            "setSeekParameters" -> { (args[0] as SeekParameters).let { near = it.toleranceBeforeUs / 1000 to it.toleranceAfterUs / 1000 }; null }
            "isCurrentMediaItemSeekable" -> knows
            "seekTo" -> { sought += args[0] as Long; position = args[0] as Long; null }
            "getMediaItemCount" -> if (played.isEmpty()) 0 else 1
            "getCurrentPosition" -> position
            "getBufferedPosition" -> position + ahead
            "getPlaybackState" -> state
            "setPlayWhenReady" -> { going = args[0] as Boolean; null }
            "prepare" -> { prepared++; become(Player.STATE_BUFFERING); null }
            "release" -> { released = true; null }
            "hashCode" -> 1
            "equals" -> args[0] === this
            else -> when (m.returnType) { Boolean::class.java -> false; Int::class.java -> 0; Long::class.java -> 0L; Float::class.java -> 0f; else -> null }
        }
    } as ExoPlayer

    fun become(next: Int) { state = next; listeners.toList().forEach { it.onPlaybackStateChanged(next) } }
    /** It has read the film's index. */
    fun index() { knows = true; listeners.toList().forEach { it.onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) } }
    /** It knows what's in it, and that there's something to hear. */
    fun sound() = Tracks(listOf(Tracks.Group(TrackGroup(DOLBY), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)))).let { t -> listeners.toList().forEach { it.onTracksChanged(t) } }
    // What the sound system is sent, and by its own clock.
    private var clock = 0L
    private var sent = 0
    private val sink by lazy { overture.before(Bar(RuntimeEnvironment.getApplication(), 500) { clock }) }
    /** The film's sound is of this [kind], and starts. */
    fun play(kind: Format = DOLBY) { each = if (kind === DTS) 10_666 else 32_000; sink.configure(kind, 0, null); more(); sink.play() }
    private var each = 32_000
    private fun more() = repeat(640_000 / each) { sink.handleBuffer(ByteBuffer.wrap(PIECE).order(ByteOrder.LITTLE_ENDIAN), 1_000_000_000L + sent++ * each, 1) }
    fun on(ms: Long) { clock += ms * 1_000; sink.getCurrentPositionUs(false) }
    fun pause() = sink.pause()
    fun resume() { sink.play(); more() }

    companion object {
        private val PIECE by lazy { RuntimeEnvironment.getApplication().assets.open("hush/6.eac3").use { it.readBytes() } }
        val DOLBY: Format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3).setSampleRate(48_000).setChannelCount(6).build()
        /** What's in it isn't DTS at all, so there's no silence to be made from it. */
        val DTS: Format = DOLBY.buildUpon().setSampleMimeType(MimeTypes.AUDIO_DTS).build()
    }

    fun picture() { become(Player.STATE_READY); listeners.toList().forEach { it.onRenderedFirstFrame() } }
    fun fail(code: Int, cause: Throwable = RuntimeException("codec")) {
        state = Player.STATE_IDLE
        val e = ExoPlaybackException.createForRenderer(cause, "video", 0, null, 0, false, code)
        listeners.toList().forEach { it.onPlayerError(e); it.onPlaybackStateChanged(Player.STATE_IDLE) }
    }
}

/** Films played in Harbour itself, against a stand-in for Silo and a player that only pretends. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class PlayerTest {
    private val looper = shadowOf(Looper.getMainLooper())
    private val calls = CopyOnWriteArrayList<Asked>()
    private val players = ArrayList<PretendPlayer>()
    private val real = PlayerActivity.make
    private val p get() = players.last()
    private lateinit var silo: StandIn
    /** OK while watching: once for the controls and once to pause. */
    private fun stopIt() { if (!controls.up) key(ok); key(ok); assertFalse(p.going) }
    private lateinit var c: ActivityController<PlayerActivity>
    private val a get() = c.get()
    @Volatile private var installation = "home-1"
    @Volatile private var plans = 0
    @Volatile private var delivery = "original_http"
    @Volatile private var timeline = """"player_start_seconds":61.0,"timeline_offset_seconds":0,"can_seek_anywhere":true"""
    @Volatile private var refuse = false
    @Volatile private var progress = 200
    @Volatile private var burnt = false
    /** What the film is in, and its other sound, and any more subtitles there are. */
    @Volatile private var tongue = "en"
    @Volatile private var second = "en"
    @Volatile private var called = "Season 1"
    @Volatile private var more = ""
    @Volatile private var mode = "off"
    @Volatile private var slow = 0L
    /** More about the file: its chapters, and whether there are little pictures of it. */
    @Volatile private var about = ""
    @Volatile private var versions = ""
    @Volatile private var intro = "ask"
    @Volatile private var looks = ""
    @Volatile private var tall = 2160
    @Volatile private var signed = 0
    @Volatile private var expired = false

    private fun picture(w: Int, h: Int, kind: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG, draw: Canvas.() -> Unit): ByteArray =
        java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).draw() }.compress(kind, 90, o) }.toByteArray()
    private fun ink(colour: Int, size: Float = 60f) = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = colour; textSize = size; isFakeBoldText = true }
    /** Every little picture is a colour of its own, with its number on it. */
    private fun shade(n: Int) = android.graphics.Color.HSVToColor(floatArrayOf(n * 47f % 360, .55f, .75f))
    private val pictures by lazy {
        (0..1).associate { s -> "/sheet/$s.jpg" to picture(3000, 1008) { for (i in 0 until 80) { save(); translate(i % 10 * 300f, i / 10 * 126f); clipRect(0f, 0f, 300f, 126f); drawColor(shade(s * 80 + i)); drawText("${s * 80 + i}", 110f, 85f, ink(0xFFFFFFFF.toInt())); restore() } } } +
            (0 until 9).associate { n -> "/still/$n.jpg" to picture(640, 360) { drawColor(shade(n * 3)); drawCircle(420f, 150f, 90f, ink(0xFFE8C08A.toInt())) } } +
            (0 until 8).associate { n -> "/face/$n.jpg" to picture(320, 480) { drawColor(shade(n * 5 + 2)); drawCircle(160f, 200f, 82f, ink(0xFFEFC9A4.toInt())); drawRoundRect(40f, 320f, 280f, 560f, 90f, 90f, ink(shade(n * 5 + 4))) } } +
            ("/art/logo.png" to picture(900, 300, Bitmap.CompressFormat.PNG) { drawText("SOME SHOW", 60f, 190f, ink(0xFFF2C14E.toInt(), 130f)) }) +
            ("/art/nell.png" to picture(256, 256, Bitmap.CompressFormat.PNG) { drawColor(0xFFB85C8A.toInt()); drawCircle(128f, 110f, 50f, ink(0xFFF6D7C3.toInt())) })
    }
    private val names = listOf("Opening", "The Long Way Round", "3. Snow", "en:A Visitor at the Door", "Chapter 05", "Lost and Found Again in the Old Lighthouse by the Sea", "Home", "The Storm", "Morning")
    private val chapters get() = ""","trickplay_available":true,"chapters":[${names.indices.joinToString { """{"index":$it,"title":"${names[it]}","start_seconds":${it * 160},"end_seconds":${(it + 1) * 160},"thumbnail_url":"/api/v2/still/$it.jpg?sig=1"}""" }}]"""

    private fun sub(n: Int, language: String, more: String = "") = """{"track_id":"file:42:subtitle:$n","combined_index":$n,"source":"embedded","codec":"subrip","language":"$language","forced":false,"hearing_impaired":false,"label":"","delivery":"sidecar"$more}"""
    /** A film with no subtitles at all. */
    @Volatile private var wordless = false
    private val inventory get() = if (wordless) "" else """${sub(0, "en", ""","url":"/api/v2/stream/s1/subtitles/0.vtt"""")},${sub(1, "fr", ""","url":"/api/v2/stream/s1/subtitles/1.vtt","native_selectable":true,"container_track_id":"4"""")},${sub(2, "de")}${if (more.isEmpty()) "" else ",$more"}"""
    private fun decision(sound: Int) = if (refuse) """{"outcome":"adaptation_unavailable","session_id":"s1","terminal":{"reason":"transcode_disabled","message":"This film needs converting","retryable":false}}""" else """{"outcome":"playable","session_id":"s1","playback_plan":{"plan_id":"plan-${++plans}","plan_attempt_key":"v3:$plans","session_id":"s1","delivery":"$delivery",
        "stream":{"url":"/api/v2/stream/s1?n=$plans","protocol":"http_progressive","container":"mkv"},"timeline":{$timeline},"selected_tracks":{"audio":{"id":"","index":$sound}},"effective_recipe":{"video_codec":"hevc","audio_codec":"eac3","audio_channels":6,"height":$tall,"frame_rate":23.976},
        "claims":{"video":{$looks}},"subtitle":{"mode":"${if (burnt) "burn_in" else "off"}","track_id":"${if (burnt) "file:42:subtitle:2" else ""}","inventory":[$inventory]},"decision_reason":"ok","source":{"duration_seconds":1500}}}"""

    /** Who's in it, as Silo has it, and whether it has anything to say about them. */
    @Volatile private var kinds = """["Drama"]"""
    @Volatile private var billed = listOf("Ada Vale" to "The Keeper", "Bo Marsh" to "Captain Fell", "Cleo Hart" to "Young Wren", "Dan Osei" to "The Postman", "Edie Lund" to "Mother", "Finn Adair" to "Constable Pike", "Greta Moss" to "", "Hal Brandt-Williamson" to "The Man in the Long Grey Coat", "Ivy Stone" to "Nurse")
    @Volatile private var silent = false
    private fun title(id: String, name: String, type: String, year: Int, more: String = "") = """{"content_id":"$id","type":"$type","title":"$name","year":$year,"backdrop_url":"/api/v2/still/${year % 9}.jpg?sig=1"$more}"""

    /** What Silo says of whether they've seen it, and where they are in it. */
    private var had = ""

    private fun answer(x: Asked): Answer {
        calls += x
        val path = x.path.removePrefix("/api/v2")
        if (path == "/playback/start") Thread.sleep(slow)
        return when {
            path.startsWith("/3/") -> tmdb(path.removePrefix("/3"), x)
            path.startsWith("/t/p/") -> if ("gone" in path) Answer(404, "") else Answer(200, file = poster(path.substringAfterLast('/').removeSuffix(".jpg")))
            path.startsWith("/catalog/people/") -> Answer(200, """{"id":"1","name":"Ada Vale","tmdb_id":"$numbered","imdb_id":"nm0000501"}""")
            path.startsWith("/requests/detail/") -> if (further.isEmpty()) Answer(500, "") else Answer(200, further)
            path == "/requests" -> Answer(taken, """{"id":"r1","media_type":"movie","tmdb_id":31,"title":"The Quiet Shore","state":"pending"}""")
            path == "/ping" -> Answer(200, "pong")
            path == "/predict" -> match(x)
            path == "/system/identity" -> Answer(200, """{"server_id":"the-silo"}""")
            path == "/account/me" -> Answer(200, """{"id":"7","username":"us"}""")
            path == "/auth/device/start" -> Answer(201, """{"device_code":"dev","user_code":"12345678","match_code":"42","expires_at":"2030-01-01T00:00:00Z","expires_in":300,"interval":2,"client_purpose":"remote_playback","temporary":true}""")
            path == "/auth/device/poll" -> Answer(200, if (!vouched) """{"status":"pending","poll_after":1}""" else """{"status":"approved","poll_after":0,"temporary":true,"profile_id":"p9","profile_token":"proof-9","session_expires_at":"2030-01-01T00:00:00Z","tokens":{"access_token":"guest","refresh_token":"gr","expires_in":900}}""")
            path == "/auth/logout" -> Answer(204, "")
            path == "/catalog/items/batch" -> Answer(200, """{"items":[{"content_id":"e4","type":"episode","title":"The One","series_title":"Some Show","series_id":"show","season_number":1,"episode_number":4}]}""")
            path == "/profiles" -> Answer(200, """{"items":[{"id":"p1","name":"Nell","has_pin":false,"avatar":"upload:n","avatar_url":"/api/v2/art/nell.png?sig=1"}]}""")
            path == "/home/sections" -> Answer(200, """{"sections":[]}""")
            path == "/playback/capabilities" -> Answer(200, """{"installation_id":"$installation"}""")
            path.endsWith("/trickplay") -> Answer(200, """{"file_id":"42","interval_ms":10000,"thumbnail_width":300,"thumbnail_height":126,"tile_columns":10,"tile_rows":8,"thumbnail_count":150,"sheets":[{"index":0,"url":"/api/v2/sheet/0.jpg?sig=${++signed}"},{"index":1,"url":"/api/v2/sheet/1.jpg?sig=$signed"}]}""")
            path.startsWith("/watch/") -> Answer(200, """{"content_id":"${path.substringAfterLast('/')}","type":"episode","title":"The One","series_title":"Some Show","series_id":"show","season_number":1,"episode_number":${if (path.endsWith("e4")) 4 else 5},"effective_subtitle_mode":"$mode","effective_subtitle_language":"en",
                "playback_variants":[{"default_file_id":"42","part_count":1}]$had,"versions":[{"file_id":"42","resolution":"1080p"$about,"credits":{"start_seconds":1400},"audio_tracks":[{"codec":"eac3","channels":6,"language":"$tongue","title":""},{"codec":"aac","channels":2,"language":"$second","title":"Commentary"}]}$versions]}""")
            path.startsWith("/sheet/") || path.startsWith("/still/") || path.startsWith("/art/") -> pictures[path]?.takeIf { !expired || x.query == "sig=2" }?.let { Answer(200, file = it) } ?: Answer(403, "")
            silent && path.startsWith("/catalog") -> Answer(500, "")
            path == "/catalog/items/done" -> Answer(200, """{"content_id":"done","type":"series","play_content_id":null,"cast":[]}""")
            path == "/catalog/items/harbour-lights" -> Answer(200, """{"content_id":"harbour-lights","type":"series","play_content_id":"hl3","cast":[]}""")
            path.startsWith("/catalog/items/") -> Answer(200, """{"content_id":"show","type":"series","genres":$kinds,"cast":[${billed.mapIndexed { i, (n, c) -> """{"person_id":"${i + 1}","name":"$n","character":"$c","order":$i${if (i == 6) "" else ""","photo_url":"/api/v2/face/$i.jpg?sig=1""""}}""" }.joinToString(",")}]}""")
            path == "/catalog" -> Answer(200, """{"items":[${if ("person_id=1&" !in x.query) "" else listOf(title("tides", "Tides", "movie", 2024, ""","tmdb_id":"42","poster_url":"/t/p/w342/tides.jpg?sig=1""""), title("show", "Some Show", "series", 2023), title("harbour-lights", "Harbour Lights", "series", 2021), title("snow", "Snow at Christmas", "movie", 1994, ""","tmdb_id":"41","poster_url":"/t/p/w342/snow.jpg?sig=1","runtime":103,"user_state":{"played":true}"""), title("long", "The Long Road to the Very Edge of the World", "movie", 1988)).joinToString(",")}]}""")
            path.startsWith("/watchlist/") -> Answer(204, "")
            path.startsWith("/face/") -> pictures[path]?.let { Answer(200, file = it) } ?: Answer(404, "")
            path == "/settings/values/effective" -> if (unheard.any { it in x.query }) Answer(422, "{}") else Answer(200, """{"items":[{"key":"playback.intro_skip_mode","value":"$intro"},{"key":"playback.auto_skip_recap","value":false}${likes.entries.joinToString("") { (k, v) -> """,{"key":"$k","value":$v,"source":"profile"}""" }}]}""")
            path == "/playback/start" -> if (JSONObject(x.body).getString("installation_id") != installation) Answer(409, "") else Answer(201, decision(0))
            path.endsWith("/replan") -> Answer(200, decision(JSONObject(x.body).getJSONObject("selected_tracks").getJSONObject("audio").getInt("index")))
            path.endsWith("/progress") -> Answer(progress, "{}")
            path == "/playback/s1" -> Answer(200, "{}")
            path == "/catalog/series/show/seasons/1/episodes" -> Answer(200, """{"items":[{"content_id":"e4","season_number":1,"episode_number":4,"title":"The One","files":[{}]},{"content_id":"e5","season_number":1,"episode_number":5,"title":"The Next One","still_url":"/api/v2/still/7.jpg?sig=1","files":[{}]}]}""")
            path == "/shuffles" || path == "/shuffles/mix-1/advance" || path == "/shuffles/mix-1" -> if (x.method == "DELETE") Answer(204, "") else { if (path.endsWith("advance")) drawn++
                fun one(n: Int) = if (anything && n == 2) """{"content_id":"m2","type":"movie","title":"The Lantern","year":2021,"backdrop_url":"/api/v2/still/8.jpg?sig=1","logo_url":"/api/v2/art/logo.png?sig=1"}""" else """{"content_id":"m$n","type":"episode","title":"${if (n == 2) "Anywhere" else "Somewhere $n"}","season_number":7,"episode_number":$n,"backdrop_url":"/api/v2/still/8.jpg?sig=1"}"""
                Answer(200, """{"id":"mix-1","current":${one(drawn)},"next":${one(drawn + 1)}}""") }
            path == "/catalog/series/show/seasons" -> Answer(200, """{"items":[{"season_number":1,"title":"$called"}]}""")
            path.endsWith("/all.vtt") -> Answer(200, "WEBVTT\n\n" + (0 until 400).joinToString("\n\n") { "%02d:%02d.000 --> %02d:%02d.500\nLine $it".format(it / 20, it % 20 * 3, it / 20, it % 20 * 3 + 2) })
            path.startsWith("/playback/remote/") -> phone(x)
            path.endsWith(".vtt") -> Answer(200, "WEBVTT\n\n00:00.000 --> 20:00.000\nHello there,\nit's snowing\n")
            path.startsWith("/subtitle-prefs/") || path.startsWith("/audio-prefs/") -> Answer(204, "")
            else -> Answer(404, "")
        }
    }

    /** What they've chosen in Silo's apps, and what an older Silo hasn't heard of. */
    @Volatile private var likes = emptyMap<String, Any>()
    @Volatile private var unheard = emptyList<String>()
    private fun tastes() = PlayerActivity::class.java.getDeclaredField("tastes").apply { isAccessible = true }.get(a) as dev.sysmoon.harbour.core.Tastes

    /** A shuffle of a whole library has a film in it. */
    @Volatile private var anything = false

    /** Another phone has told Silo that's who it is. */
    @Volatile private var vouched = false

    // Silo's phone app, on the home network.
    private var phoneNearby: PretendPhone? = null
    private fun nearby(older: Boolean = false, hello: Boolean = true, answers: Boolean = true): PretendPhone {
        dev.sysmoon.harbour.link.PhoneDoor.on = true
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.os.PowerManager::class.java)).setIsInteractive(true)
        Hub.silo.door.open()
        val port = (Hub.silo.door.javaClass.getDeclaredField("door").apply { isAccessible = true }.get(Hub.silo.door) as java.net.ServerSocket).localPort
        until("it knows which Silo this is") { calls.any { it.path.endsWith("/account/me") } }
        return PretendPhone(port, older, answers).also { phoneNearby = it; until("it says who it is") { it.last("hello") != null }; if (hello) it.hello(silo.url) }
    }
    private fun sent(): Intent? { var i: Intent? = null; until("it opens") { i = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity; i != null }; return i }
    private fun opened(i: Intent) { c = Robolectric.buildActivity(PlayerActivity::class.java, i).setup(); until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() } }

    @Test fun `a phone on the same network sends a film, and looks after it`() {
        val phone = nearby()
        phone.last("hello")!!.let { assertEquals("tv", it.getString("role")); assertEquals(dev.sysmoon.harbour.core.Nearby.id(silo.url), it.getString("serverId")); assertTrue("multi_controller" in it.getString("features")) }
        until("nothing is on") { phone.last("state")?.getString("title") == "Ready" }; assertFalse(phone.last("state")!!.has("contentId"))
        phone.control("pause", "early"); until("there's nothing to pause") { phone.did("early") == false }
        phone.launch(silo.url, "e4"); until("not before it says who for") { phone.last("error")?.getString("code") == "handoff_required" }
        phone.offer(silo.url, "p1"); until("it's who is watching") { phone.last("handoff_ready") != null }; assertEquals("p1", phone.last("handoff_ready")!!.getString("profileId")); assertTrue("nobody had to be asked", said("/auth/device/start").isEmpty())
        phone.launch(silo.url, "e4", mapOf("resumePosition" to 300.0, "fileId" to 42, "audioTrackIndex" to 0, "subtitleTrackIndex" to -1)); opened(sent()!!)
        JSONObject(said("/playback/start").single().body).let { assertEquals(300.0, it.getDouble("start_position"), 0.0); assertEquals("42", it.getString("file_id")); assertFalse("any copy will do", it.has("allow_alternate_versions")) }
        p.position = 61_000; p.picture(); until("on the phone") { phone.last("state")?.let { it.optString("contentId") == "e4" && it.getBoolean("isPlaying") && !it.getBoolean("isLoading") } == true }
        val s = phone.last("state")!!; assertEquals("Some Show", s.getString("title")); assertEquals("s1", s.getString("sessionId")); assertEquals(2, s.getJSONArray("audioTracks").length()); assertFalse("whose it is stays here", s.has("person") || s.has("proof")); assertFalse(s.has("selectedSubtitleTrackId"))
        phone.control("pause", "a", mapOf("sessionId" to "s1")); until("paused") { phone.did("a") == true }; assertFalse(p.going); until("and it says so") { phone.last("state")!!.getBoolean("isPlaying") == false }
        phone.control("play", "b"); until("on again") { phone.did("b") == true }; assertTrue(p.going)
        phone.control("play", "old", mapOf("sessionId" to "s0")); until("not for another film") { phone.did("old") == false }
        phone.control("seek", "c", mapOf("seconds" to 700.0)); until("further on") { phone.did("c") == true }; assertTrue(p.sought.isNotEmpty())
        val words = s.getJSONArray("subtitleTracks").getJSONObject(0).getLong("trackId")
        phone.control("select_subtitle_track", "d", mapOf("trackId" to words)); until("subtitles") { phone.did("d") == true }; until("ticked on the phone") { phone.last("state")!!.optLong("selectedSubtitleTrackId") == words }
        phone.control("select_subtitle_track", "e", mapOf("trackId" to null)); until("and off") { phone.did("e") == true }; until("not ticked") { !phone.last("state")!!.has("selectedSubtitleTrackId") }
        phone.control("select_subtitle_track", "f", mapOf("trackId" to words + 5_000)); until("not one from another film") { phone.did("f") == false }
        phone.control("set_volume", "v", mapOf("volume" to 0.2)); until("quieter") { phone.did("v") == true }; until("by the TV's own volume") { phone.last("state")!!.getDouble("volume") in 0.1..0.3 }
        phone.control("set_video_gravity", "g", mapOf("value" to "fill")); until("not that") { phone.did("g") == false }
        phone.control("stop", "z"); until("home") { a.isFinishing }; c.pause().stop(); until("nothing is on again") { phone.last("state")!!.getString("title") == "Ready" }; assertFalse("it's still there for another", phone.over)
    }

    @Test fun `it's played on the phone's own profile, once Silo says so, and that's given back`() {
        val phone = nearby(older = true)
        phone.offer(silo.url, "p9", more = mapOf("profileName" to "Kit", "userId" to "9")); until("it's asked to say so") { phone.last("handoff_challenge") != null }
        phone.last("handoff_challenge")!!.let { assertEquals("12345678", it.getString("userCode")); assertEquals("42", it.getString("matchCode")) }
        assertEquals("remote_playback", JSONObject(said("/auth/device/start").single().body).getString("client_purpose")); rest(); assertNull("only Silo can say so", phone.last("handoff_ready"))
        vouched = true; phone.say("handoff_approved", JSONObject().put("requestId", "r1")); until("ready") { phone.last("handoff_ready") != null }; assertEquals("p9", phone.last("handoff_ready")!!.getString("profileId"))
        phone.launch(silo.url, "e4", mapOf("startFromBeginning" to true)); val i = sent()!!; opened(i); p.picture()
        said("/playback/start").single().let { x -> assertEquals("Bearer guest", x.headers["authorization"]); assertEquals("p9", x.headers["x-profile-id"]); assertEquals("proof-9", x.headers["x-profile-token"]); assertEquals(0.0, JSONObject(x.body).getDouble("start_position"), 0.0) }
        assertEquals("nobody here has changed", "p1", Hub.silo.profile!!.id); assertEquals("Kit", find(Curtain::class.java)!!.who?.name)
        until("on the phone") { phone.last("state")?.optString("contentId") == "e4" }
        // Somebody else would like the TV.
        val other = PretendPhone((Hub.silo.door.javaClass.getDeclaredField("door").apply { isAccessible = true }.get(Hub.silo.door) as java.net.ServerSocket).localPort).also { it.hello(silo.url, "phone-2") }
        other.offer(silo.url, "p1", "r2"); until("asks first") { other.last("handoff_cancel") != null }
        other.last("handoff_cancel")!!.let { assertEquals("replace_confirmation_required", it.getString("reason")); assertEquals("Kit", it.getJSONObject("nowPlaying").getString("profileName")) }
        other.offer(silo.url, "p1", "r3", mapOf("replaceConfirmed" to true, "replacingContentId" to "e4")); until("and may") { other.last("handoff_ready")?.getString("requestId") == "r3" }; other.close()
        // Back, on the TV's own remote.
        while (!a.isFinishing) key(KeyEvent.KEYCODE_BACK); c.pause().stop()
        until("the phone lets go") { phone.over }; assertEquals("tv_disconnected", phone.last("close")!!.getString("reason"))
        until("the end of it is said as them") { calls.any { it.method == "DELETE" && it.path.endsWith("/playback/s1") && it.headers["authorization"] == "Bearer guest" } }
        until("signed out") { looper.idleFor(Duration.ofSeconds(10)); calls.any { it.path.endsWith("/auth/logout") && it.headers["authorization"] == "Bearer guest" } }; assertTrue(Hub.silo.guests.isEmpty())
    }

    @Test fun `a phone on another Silo is turned away, and one that's gone quiet is let go`() {
        val phone = nearby(hello = false); phone.hello("https://elsewhere.example"); phone.offer("https://elsewhere.example", "p1"); until("it's told why") { phone.last("handoff_cancel") != null }
        assertTrue(phone.last("handoff_cancel")!!.getString("message").contains("different Silo")); phone.control("pause"); until("nor may it do anything") { phone.last("error")?.getString("code") == "unauthorized" }; assertNull("or see anything", phone.last("state"))
        // The same Silo at another address says so itself.
        phone.close(); val away = nearby(hello = false); away.hello("https://elsewhere.example", identity = "the-silo"); until("the same one") { away.last("state") != null }
        // The same phone again, on another line.
        val again = nearby(); until("the old line goes") { away.over }; assertEquals("replaced", away.last("close")!!.getString("reason")); again.close()
        val quiet = nearby(answers = false); until("it's let go") { Thread.sleep(10); quiet.over }
    }

    @Test fun `whatever is said to the door, it's only ever hung up on`() {
        val died = CopyOnWriteArrayList<Throwable>(); val was = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> died += e }
        try {
            for (text in listOf("{\"type\":" + "[".repeat(200_000), "{'\"':" + "[".repeat(200_000), "not even that")) {
                val somebody = nearby(hello = false); runCatching { somebody.nonsense(text) }; until("hung up on") { somebody.over }; somebody.close()
            }
            nearby().close()
        } finally { Thread.setDefaultUncaughtExceptionHandler(was) }
        assertEquals("$died", 0, died.size)
    }

    // Silo's phone app, by way of the server: what it asks for, and what it's told.
    private val orders = CopyOnWriteArrayList<String>()
    private val replies = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var others = ""
    @Volatile private var serverTime = 5_000_000L
    private fun phone(x: Asked): Answer {
        val o = JSONObject(x.body)
        if (x.path.endsWith("/responses")) { replies += o; orders.removeIf { JSONObject(it).getString("id") == o.getString("command_id") } }
        else { assertEquals("android_tv", o.getString("platform")); if (o.getInt("wait_ms") > 0) Thread.sleep(150) }
        return Answer(200, """{"self_id":"tv","revision":${++revision},"server_ms":$serverTime,"devices":[$others],"groups":[],"operations":[],"commands":[${orders.joinToString(",")}]}""")
    }
    @Volatile private var revision = 0L
    private fun order(id: String, action: String, more: String = "", session: String = "s1") { orders += """{"id":"$id","operation_id":"o-$id","operation_action":"$action","action":"$action","session_id":"$session","expires_at_ms":${serverTime + 15_000}$more}""" }
    private fun result(id: String) = replies.firstOrNull { it.getString("command_id") == id }?.getString("result")
    private fun reports() = said("/remote/sync").map { JSONObject(it.body) }
    /** Signing in asks Silo what it can do, and an answer that came after this would undo it. */
    private fun phones() { until("Silo has said what it can do") { Hub.prefs.contains("silo.can.p1.at") }; Hub.prefs.edit().putStringSet("silo.can.p1", setOf("remote")).putLong("silo.can.p1.at", System.currentTimeMillis()).commit() }

    @Test fun `a phone sees what's on, and has a say in it`() {
        phones(); open(); assertFalse("not until there's something to see", reports().any { it.has("session_id") })
        p.position = 61_000; p.picture(); until("on the phone") { reports().any { it.has("session_id") } }
        reports().last { it.has("session_id") }.let { assertEquals(listOf("s1", "e4", "file:42:audio:0"), listOf("session_id", "content_id", "audio_track_id").map(it::getString)); assertFalse(it.getBoolean("paused")); assertTrue(it.getBoolean("subtitles_off")); assertEquals(61.0, it.getDouble("position"), 3.0) }
        order("a", "pause"); until("paused") { result("a") == "applied" }; assertFalse(p.going); until("and it knows") { reports().last().optBoolean("paused") }
        order("b", "seek", ""","position":600.0"""); until("somewhere else") { result("b") == "applied" }; assertEquals(600_000L, p.sought.last()); assertEquals(600.0, replies.last().getDouble("position"), 1.0); assertEquals("s1", replies.last().getString("session_id"))
        order("c", "play"); until("going again") { result("c") == "applied" }; assertTrue(p.going)
        order("d", "pause", session = "s0"); until("that's for something else") { result("d") == "failed" }; assertTrue(p.going)
        order("e", "offer"); until("it's busy") { result("e") == "failed" }; assertEquals("once each", listOf("a", "b", "c", "d", "e"), replies.map { it.getString("command_id") }.distinct())
        stopIt(); val n = reports().size; until("paused here, and seen there") { reports().drop(n).any { it.optBoolean("paused") } }
        order("f", "stop"); until("stopped") { result("f") == "ended" }; assertTrue(a.isFinishing); assertEquals("Silo is replies where they'd got to, and only once", 1, said("/playback/s1", "DELETE").size); assertTrue(p.released)
    }

    @Test fun `a phone sends something to play`() {
        phones(); val go = "0b9f1c52-7f0e-4d53-9f5c-0a7a6b1f2c3d"
        val cue = dev.sysmoon.harbour.core.Cue("x", go, "e4", "42", 300.0, paused = false, sound = 1, words = 1)
        orders += """{"id":"x","action":"start","operation_action":"move","content_id":"e4","file_id":"42","playback_attempt_id":"$go","position":300.0,"expires_at_ms":${serverTime + 90_000}}"""
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false, cue = cue)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }
        JSONObject(said("/playback/start").single().body).let { assertEquals(go, it.getString("playback_attempt_id")); assertEquals(300.0, it.getDouble("start_position"), 0.0); assertFalse(it.getBoolean("allow_alternate_versions")); assertEquals(1, it.getInt("audio_track_index")); assertEquals("42", it.getString("file_id")) }
        rest(); assertNull("not until it's on the screen", result("x"))
        p.picture(); until("it's on") { result("x") == "started" }; assertEquals("s1", replies.single().getString("session_id")); assertEquals("with the subtitles they had", "French", note("words")); assertEquals("not for the rest of the show", 0, said("/subtitle-prefs/show").size)
    }

    @Test fun `what a phone sends may not play`() {
        phones(); refuse = true
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false, cue = dev.sysmoon.harbour.core.Cue("x", "0b9f1c52-7f0e-4d53-9f5c-0a7a6b1f2c3d", "e4", "42", 0.0, paused = false))).setup()
        until("so it can go on where it was") { result("x") == "failed" }; until("home") { a.isFinishing }
    }

    @Test fun `playing along with another screen, it's put right if it starts too far off`() {
        phones(); others = """{"id":"phone","group_id":"g","leader":true,"position":330.0,"paused":false},{"id":"tv","group_id":"g","leader":false}"""
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false, cue = dev.sysmoon.harbour.core.Cue("x", "0b9f1c52-7f0e-4d53-9f5c-0a7a6b1f2c3d", "e4", "42", 300.0, paused = false, joins = true))).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; assertEquals("a little ahead, as the other goes on meanwhile", 302.5, JSONObject(said("/playback/start").single().body).getDouble("start_position"), 0.0)
        p.position = 302_500; p.picture(); until("beside it") { p.sought.any { it > 325_000 } }
    }

    @Test fun `with a Silo that has no phones, nothing is asked of it`() { watching(); rest(2_000); assertEquals(0, said("/remote/sync").size) }

    @Test fun `a shuffle of everything goes from a show to a film`() {
        anything = true
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(Card("mix:1", CardKind.TITLE, "Films", "Silo"), Hub.silo.profile!!, false, mix = Mix("library", "1"))).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; assertEquals("library", JSONObject(said("/shuffles", "POST").single().body).getJSONObject("scope").getString("kind"))
        assertEquals("what it turned out to be", "Some Show", find(Curtain::class.java)!!.title); p.picture(); until("what's next") { said("/shuffles/mix-1", "GET").isNotEmpty() && follows() }; looper.idleFor(Duration.ofSeconds(1))
        key(down); onto("next"); assertEquals("Next film" to "The Lantern", panel.picked!!.let { it.label to it.note }); key(back)
        p.position = 1_410_000; until("offered") { looper.idleFor(Duration.ofMillis(300)); controls.next != null }; assertEquals("The Lantern" to "2021", controls.next!!.let { it.name to it.number }); shot("player-next-film")
        p.position = 1_500_000; p.become(Player.STATE_ENDED); until("the film") { players.size == 2 && p.played.isNotEmpty() }
        assertEquals("The Lantern", find(Curtain::class.java)!!.title); until("in its own lettering") { find(Curtain::class.java)!!.logo != null }
    }

    @Test fun `a series with a name goes by it`() {
        called = "The Long Winter"; watching(); assertEquals("The Long Winter, episode 4 \u00b7 The One", controls.line)
        until("what's next") { said("/episodes").isNotEmpty() }; looper.idleFor(Duration.ofSeconds(1)); p.position = 1_410_000; until("offered") { looper.idleFor(Duration.ofMillis(300)); controls.next != null }; assertEquals("The Long Winter, episode 5", controls.next!!.number)
    }

    // TMDB, which knows what everyone has been in.
    @Volatile private var numbered = "501"
    @Volatile private var further = ""
    @Volatile private var taken = 201
    @Volatile private var tmdbSays = 200
    @Volatile private var tmdbTakes = 0L
    private fun credit(id: Int, title: String, year: Int, part: String, votes: Int, order: Int = 0) = """{"media_type":"movie","id":$id,"title":"$title","release_date":"$year-05-01","character":"$part","vote_count":$votes,"order":$order,"poster_path":"/${if (title == "gone") title else "$id"}.jpg","overview":"$title, in which a lighthouse keeper's daughter finds a boat with nobody in it, and goes to sea to find out where it came from.","genre_ids":[18]}"""
    private val credits get() = listOf(credit(11, "The Lantern", 2001, "Wren", 20_000), credit(12, "The Lantern and the Long Winter", 2003, "Wren", 15_000), credit(13, "The Lantern and the Last Boat", 2006, "Wren", 16_000), credit(31, "The Quiet Shore", 2012, "Alice Pike (voice)", 9_000), credit(41, "Snow at Christmas", 1994, "Holly", 6_000),
        credit(42, "Tides", 2024, "Captain Alder", 4_000), credit(51, "Glass Houses", 2009, "Mrs. Penhaligon-Carstairs", 3_000), credit(99, "The One About Her", 2015, "Self", 90_000), credit(52, "gone", 2010, "Ghost", 2_000),
        """{"media_type":"tv","id":71,"name":"Night Ferry","first_air_date":"2016-01-01","character":"DI Marsh","vote_count":400,"episode_count":48,"poster_path":"/71.jpg","overview":"","genre_ids":[80]}""") + (0 until 6).map { credit(60 + it, "Small Part ${'A' + it}", 1990 + it, "Nurse", 900 - it, 5) }
    private fun tmdb(path: String, x: Asked): Answer {
        assertEquals(if ("Bearer" in x.headers["authorization"].orEmpty()) "" else TMDB, Regex("api_key=(\\w+)").find(x.query)?.groupValues?.get(1).orEmpty())
        assertFalse("who, and nothing about what's on", listOf("e4", "show", "p1", "Nell", "Ada").any { it in x.path + x.query })
        Thread.sleep(tmdbTakes)
        return when {
            tmdbSays != 200 -> Answer(tmdbSays, "")
            path == "/find/nm0000501" -> Answer(200, """{"person_results":[{"id":501}]}""")
            path == "/person/501" -> Answer(200, """{"id":501,"birthday":"1961-09-18","deathday":"2013-06-19","combined_credits":{"cast":[${credits.joinToString(",")}],"crew":[]}}""")
            else -> Answer(404, "")
        }
    }
    private fun poster(name: String) = picture(342, 513) { drawColor(shade(name.hashCode() and 255)); drawCircle(171f, 190f, 90f, ink(0x66FFFFFF)); drawText(name, 40f, 440f, ink(0xFFFFFFFF.toInt(), 90f)) }
    private fun knowing() {
        Hub.prefs.edit().putString("tmdb.key", TMDB).putBoolean("wish.on.p1", true).commit()
        Fame.API = silo.url + "/3"; Wanted.PICTURES = silo.url + "/t/p"
    }

    // Immich's face matcher, which knows people by the colour behind them here.
    @Volatile private var matcher = 200
    @Volatile private var thinking = 0L
    private val studied = CopyOnWriteArrayList<List<Int>>()
    private fun behind(person: Int) = shade(person * 5 + 2)
    private fun match(x: Asked): Answer {
        if (matcher != 200) return Answer(matcher, "")
        assertTrue(x.headers["content-type"]!!.startsWith("multipart/form-data; boundary=")); assertTrue("buffalo_l" in x.body)
        val from = String(x.bytes, Charsets.ISO_8859_1).indexOf("\u00ff\u00d8\u00ff"); val b = android.graphics.BitmapFactory.decodeByteArray(x.bytes, from, x.bytes.size - from)
        fun far(c: Int, d: Int) = listOf(16, 8, 0).sumOf { kotlin.math.abs((c shr it and 255) - (d shr it and 255)) }
        val who = listOf(1, 3, 5).map { b.getPixel(b.width * it / 6, 4) }.mapNotNull { c -> (0 until 9).minByOrNull { far(c, behind(it)) }!!.takeIf { far(c, behind(it)) < 24 } }.distinct()
        studied += who
        Thread.sleep(thinking)
        return Answer(200, JSONObject().put("facial-recognition", org.json.JSONArray(who.mapIndexed { i, n -> JSONObject().put("boundingBox", JSONObject().put("x1", 0.0).put("y1", 0.0).put("x2", 90.0 - i).put("y2", 90.0)).put("embedding", FloatArray(512) { if (it == n) 1f else 0f }.joinToString(",", "[", "]")).put("score", .9) })).toString())
    }
    /** Who the film is showing, and how many times it has been looked at. */
    @Volatile private var showing = emptyList<Int>()
    @Volatile private var copies = 0
    @Volatile private var copying = true
    private fun recognising() {
        Hub.prefs.edit().putString("faces.url", silo.url).commit()
        Lookout.copy = { _, b, on, then ->
            copies++
            Canvas(b).apply { drawColor(0xFF606060.toInt()); showing.forEachIndexed { i, n -> save(); clipRect(b.width * i / 3, 0, b.width * (i + 1) / 3, b.height); drawColor(behind(n)); restore() } }
            on.post { then(copying) }
        }
    }

    private fun said(end: String, method: String? = null) = calls.filter { it.path.endsWith(end) && (method == null || it.method == method) }
    private fun until(what: String, ok: () -> Boolean) {
        repeat(PATIENCE) { looper.idleFor(Duration.ofMillis(50)); if (ok()) return; Thread.sleep(20) }
        throw AssertionError("Never happened: $what\n" + calls.joinToString("\n") { "${it.method} ${it.path} ${it.body.take(200)}" } + "\n" + org.robolectric.shadows.ShadowLog.getLogsForTag("Harbour").takeLast(20).joinToString("\n") { it.msg })
    }
    /** Long enough for something to have gone wrong, if it was going to. */
    private fun rest(ms: Long = 900) { repeat(10) { looper.idleFor(Duration.ofMillis(ms / 10)); Thread.sleep(10) } }

    /** Which of a shuffle is on. */
    @Volatile private var drawn = 1
    private val card = Card("m", CardKind.TITLE, "Some Show", "Silo", "Series 1, episode 4", target = "e4", position = 61.0, silo = SiloFacts("e4", "episode", "show", "in_progress"))

    @Before fun start() {
        Later.start(looper)
        silo = StandIn(on = ::answer)
        Hub.askWho = false
        Hub.prefs.edit().clear().putString("bg.mode", "PLAIN").putString("silo.url", silo.url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.home", "home-1").putInt("silo.lead", 0).commit()
        Hub.silo.loadProfiles()
        until("signed in") { Hub.silo.profile?.id == "p1" }
        Frames.unfold = { f -> android.graphics.BitmapFactory.decodeFile(f.path).let { b -> Frames.Sheet(f) { Bitmap.createBitmap(b, it.left, it.top, it.width(), it.height()) } } }
        PlayerActivity.make = { _, picker, overture -> PretendPlayer(picker as PlayerActivity.Picker, overture).also { players += it }.player }
    }

    @After fun stop() {
        phoneNearby?.close(); Hub.silo.door.shut(); dev.sysmoon.harbour.link.PhoneDoor.on = false
        if (::c.isInitialized) {
            if (!a.isDestroyed) c.pause().stop().destroy()
            // It tells Silo it has stopped in its own time. If that came late, the next test would hear it.
            val tells = PlayerActivity::class.java.getDeclaredField("tells").apply { isAccessible = true }.get(a) as java.util.concurrent.ExecutorService
            until("everything's been said") { tells.isTerminated && Thread.getAllStackTraces().keys.none { it.name == "silo stop" } }
        }
        rest(300)
        PlayerActivity.make = real
        silo.close()
        Fame.API = "https://api.themoviedb.org/3"; Wanted.PICTURES = "https://image.tmdb.org/t/p"
        File(RuntimeEnvironment.getApplication().cacheDir, "known").deleteRecursively()
        Hub.prefs.edit().clear().commit()
        Kit.dress(false)
        File(RuntimeEnvironment.getApplication().cacheDir, "film").deleteRecursively()
        File(RuntimeEnvironment.getApplication().cacheDir, "faces").deleteRecursively()
        File(RuntimeEnvironment.getApplication().cacheDir, "ready").deleteRecursively()
    }

    private val strip get() = find(Strip::class.java)!!
    private fun open(fresh: Boolean = false, card: Card = this.card) {
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, fresh)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }
    }
    private fun watching() { open(); p.picture(); looper.idleFor(Duration.ofMillis(400)); assertFalse("the film speaks for itself", controls.up || curtain.up) }

    private fun key(code: Int, times: Int = 1) = repeat(times) {
        val t = android.os.SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); a.dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0))
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER; private val left = KeyEvent.KEYCODE_DPAD_LEFT; private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val back = KeyEvent.KEYCODE_BACK
    private fun <T : View> find(type: Class<T>, v: View = a.window.decorView): T? = if (type.isInstance(v)) type.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(type, g.getChildAt(it)) } }
    private fun glimpse(at: Double) = controls.round(listOf(null, null, at, null, null))[2]
    private val panel get() = find(Panel::class.java)!!
    private val controls get() = find(Controls::class.java)!!
    private fun choose(id: String) { key(up, 9); repeat(9) { if (panel.picked?.id == id) return key(ok); key(down) }; throw AssertionError("no $id in the list") }
    /** What's said along the bottom, or was last. */
    private fun toasted() = find(dev.sysmoon.harbour.ui.Toast::class.java)!!.let { t -> t.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(t) as String }
    /** What the menu says about something. */
    private fun note(id: String): String { key(down); repeat(9) { panel.picked?.let { if (it.id == id) return it.note.also { key(back) } }; key(down) }; throw AssertionError("no $id") }

    /** As it would be over a film: grey here, where the film would be. */
    private fun shot(name: String) {
        looper.idleFor(Duration.ofMillis(300)); drawn()
        looper.idleFor(Duration.ofMillis(200)); drawn()
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    /** Drawn without keeping it, as the pictures are only asked for by being looked at. */
    private fun drawn() {
        val canvas = Canvas(sheet); film(canvas)
        val stage = controls.parent as ViewGroup
        (0 until stage.childCount).map(stage::getChildAt).filter { it is dev.sysmoon.harbour.ui.Layer && it.visibility == View.VISIBLE }.forEach { canvas.saveLayerAlpha(0f, 0f, 1920f, 1080f, (it.alpha * 255).toInt()); it.draw(canvas); canvas.restore() }
    }
    /** Something bright to have it all on: hills, a sky and a sun. */
    private fun film(c: Canvas) {
        c.drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, 1080f, intArrayOf(0xFF3E6C9E.toInt(), 0xFFE9B489.toInt(), 0xFF5A6B4A.toInt()), floatArrayOf(0f, .55f, 1f), android.graphics.Shader.TileMode.CLAMP) })
        c.drawCircle(1380f, 420f, 90f, ink(0xFFFFE9C4.toInt()))
        c.drawOval(-300f, 620f, 1300f, 1500f, ink(0xFF39543C.toInt())); c.drawOval(800f, 700f, 2400f, 1600f, ink(0xFF27402F.toInt()))
    }
    private val curtain get() = find(Curtain::class.java)!!
    private val sheet by lazy { Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888) }

    @Test fun `a ring for a long wait, but not over something that already says so`() {
        open(); assertTrue(controls.waiting); looper.idleFor(Duration.ofSeconds(2))
        assertFalse("the opening screen has its own", controls.turning)
        // The first of the film is often there before the rest of it.
        p.listeners.toList().forEach { it.onRenderedFirstFrame() }; looper.idleFor(Duration.ofSeconds(1))
        assertTrue(controls.waiting); assertTrue(curtain.up); assertFalse("and still has", controls.turning)
        p.become(Player.STATE_READY); assertFalse(curtain.up); assertFalse(controls.turning)
        p.become(Player.STATE_BUFFERING); looper.idleFor(Duration.ofMillis(300)); assertFalse(controls.turning); looper.idleFor(Duration.ofMillis(300)); assertTrue(controls.turning)
        key(right); assertFalse("still choosing where", controls.turning)
        key(back); assertFalse("counted from when they stopped", controls.turning)
    }

    @Test fun `OK plays it, the way this TV has been told to`() {
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup()
        fun press(code: Int) { val t = android.os.SystemClock.uptimeMillis(); home.get().dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); home.get().dispatchKeyEvent(KeyEvent(t, t + 40, KeyEvent.ACTION_UP, code, 0)) }
        fun sent(): Intent? { looper.idleFor(Duration.ofMillis(300)); return shadowOf(home.get()).nextStartedActivity }
        Hub.put(Hub.CARRY_ON, listOf(card), save = false)
        looper.idleFor(Duration.ofSeconds(3))
        press(KeyEvent.KEYCODE_MENU); looper.idleFor(Duration.ofMillis(300))
        val list = find(Chooser::class.java, home.get().window.decorView)!!
        repeat(8) { if (list.picked?.id != "rewind") press(down) }
        assertEquals("rewind", list.picked!!.id); assertEquals("3 seconds", list.picked!!.note); press(ok); assertEquals("5 seconds", list.picked!!.note); assertEquals(5, Hub.silo.player.rewind); repeat(4) { press(ok) }; assertEquals("all the way round", 3, Hub.silo.player.rewind)
        press(down); assertEquals("lead", list.picked!!.id); assertEquals("Off", list.picked!!.note); press(ok); assertEquals("1 second", list.picked!!.note); press(ok); assertEquals("1.5 seconds", list.picked!!.note); assertEquals(1_500, Hub.silo.player.lead)
        press(back); looper.idleFor(Duration.ofMillis(300)); press(ok); assertNull("its page first", sent()); press(ok)
        val i = sent()!!
        assertEquals(PlayerActivity::class.java.name, i.component!!.className)
        until("already asked for, before the player is even up") { said("/playback/start").size == 1 }
        assertTrue("coming back isn't coming home", Hub.errand)
        home.pause().stop(); assertFalse(Hub.askWho); home.destroy()
    }

    @Test fun `it starts as the right person, from where they were`() {
        open()
        val start = JSONObject(said("/playback/start").single().body)
        assertEquals("p1", said("/playback/start").single().headers["x-profile-id"]); assertEquals("p1", start.getString("profile_id")); assertFalse("Silo knows where", start.has("start_position"))
        assertTrue(start.getJSONArray("client_features").length() > 0 && start.has("client_capabilities") && start.has("client_playback_context"))
        assertEquals("${silo.url}/api/v2/stream/s1?n=1" to 61_000L, p.played.single()); assertTrue(p.going)
        assertTrue(curtain.up); assertEquals("Some Show", curtain.title); assertFalse(controls.up); shot("player-opening")
        p.picture(); assertFalse(curtain.up); looper.idleFor(Duration.ofMillis(400)); assertEquals(View.GONE, curtain.visibility); assertFalse(controls.up); key(ok); shot("player-controls")
        looper.idleFor(Duration.ofSeconds(5)); assertFalse("out of the way", controls.up)
        until("Silo hears about it") { said("/progress").isNotEmpty() }
        JSONObject(said("/progress")[0].body).let { assertEquals(61.0, it.getDouble("position"), 1.0); assertFalse(it.getBoolean("is_paused")); assertEquals("home-1", it.getString("installation_id")) }
        p.position = 300_000
        key(back); assertTrue(a.isFinishing); c.pause().stop()
        until("Silo knows where they left") { said("/playback/s1", "DELETE").isNotEmpty() }
        assertEquals(300.0, JSONObject(said("/playback/s1", "DELETE")[0].body).getDouble("position"), 0.0); assertTrue(p.released)
        until("and the rows are read again") { said("/home/sections").size >= 2 }
        assertTrue(Hub.prefs.getString("silo.last", "")!!.startsWith("Played in Harbour"))
    }

    @Test fun `something seen before carries on too`() {
        had = ""","user_data":{"played":true,"position_seconds":700.5}"""
        open()
        assertEquals("Silo would start it over", 700.5, JSONObject(said("/playback/start").single().body).getDouble("start_position"), 0.0)
    }

    @Test fun `something seen before can still start over`() {
        had = ""","user_data":{"played":true,"position_seconds":700.5}"""
        open(fresh = true)
        assertEquals(0.0, JSONObject(said("/playback/start").last().body).getDouble("start_position"), 0.0)
    }

    @Test fun `from the beginning, and a server that has been set up afresh`() {
        installation = "home-2"
        open(fresh = true)
        assertEquals(listOf("home-1", "home-2"), said("/playback/start").map { JSONObject(it.body).getString("installation_id") })
        assertEquals(0.0, JSONObject(said("/playback/start").last().body).getDouble("start_position"), 0.0); assertEquals("home-2", Hub.prefs.getString("silo.home", ""))
    }

    @Test fun `left and right show where, and then go once`() {
        watching()
        key(right, 3); assertEquals(91.0, controls.target!!, 1.0); assertTrue(p.sought.isEmpty())
        shot("player-skipping")
        looper.idleFor(Duration.ofMillis(700)); assertEquals(listOf(91_000L), p.sought); assertNull(controls.target); assertEquals("quick, more than exact", 5_000L to 5_000L, p.near)
        key(left); key(ok); assertEquals("OK goes at once, and doesn't pause", 81_000L, p.sought.last()); assertTrue(p.going)
        key(right); key(back); looper.idleFor(Duration.ofSeconds(1)); assertEquals("thought better of it", 2, p.sought.size); assertFalse(a.isFinishing)
        stopIt(); key(KeyEvent.KEYCODE_MEDIA_PLAY); assertTrue(p.going)
        until("told as it happened") { said("/progress").any { JSONObject(it.body).getBoolean("is_paused") } }
    }

    private fun hold() {
        val t = android.os.SystemClock.uptimeMillis()
        for (i in 0..14) { a.dispatchKeyEvent(KeyEvent(t, t + i * 60, KeyEvent.ACTION_DOWN, ok, i)); looper.idleFor(Duration.ofMillis(60)) }
        a.dispatchKeyEvent(KeyEvent(t, t + 900, KeyEvent.ACTION_UP, ok, 0))
    }

    @Test fun `holding OK doesn't have the sound system wait again`() {
        lead(1_000); open(); p.sound(); p.picture(); p.play(); p.on(1_100); looper.idleFor(Duration.ofMillis(400)); assertFalse(curtain.up)
        key(ok); assertTrue(controls.up); assertFalse(p.overture.owing)
        hold(); assertTrue(panel.open); assertTrue(p.going); assertFalse("it was only a moment", p.overture.owing); assertFalse(controls.waiting); assertTrue(p.sought.isEmpty())
        // After a real pause it does.
        key(back); key(ok); if (p.going) key(ok); assertFalse(p.going); key(ok); assertTrue(p.going); assertTrue(p.overture.owing)
        close()
    }

    @Test fun `holding OK has the menu, and doesn't leave it paused`() {
        watching()
        val sought = p.sought.size
        hold(); assertTrue(panel.open); assertEquals("menu", panel.kind); assertTrue(p.going)
        key(back); assertFalse(panel.open)
        // With the controls up, the press has paused it by the time it turns out to be a long one.
        looper.idleFor(Duration.ofSeconds(5)); key(ok); assertTrue(controls.up); assertTrue(p.going)
        hold(); assertTrue(panel.open); assertTrue("as it was", p.going); assertEquals("and where it was", sought, p.sought.size)
        // Still down from choosing something, it isn't asked for again.
        key(back); key(down); assertTrue(panel.open); choose("sleep"); assertTrue(panel.kind != "menu")
        key(back, 3)
        // Paused already, it stays paused.
        close(); players.clear(); open(); p.picture(); looper.idleFor(Duration.ofMillis(400)); key(ok, 2); assertFalse(p.going); hold(); assertTrue(panel.open); assertFalse(p.going)
        val back = p.sought.size; key(this.back); key(ok); assertTrue(p.going); assertEquals("it goes back once, not twice", back, p.sought.size)
    }

    @Test fun `OK shows what's on, and OK again pauses and says so`() {
        watching(); looper.idleFor(Duration.ofSeconds(5)); assertFalse(controls.up)
        key(ok); assertTrue(controls.up); assertTrue("nothing has stopped", p.going); looper.idleFor(Duration.ofSeconds(5)); assertFalse("and it goes by itself", controls.up)
        key(ok); key(ok); assertFalse(p.going); shot("player-paused")
        looper.idleFor(Duration.ofSeconds(60)); assertTrue("for as long as it's paused", controls.up); assertFalse(controls.playing)
        key(down); assertFalse("the menu has the screen to itself", controls.up); key(back); assertTrue(controls.up)
        key(ok); assertTrue(p.going); looper.idleFor(Duration.ofSeconds(5)); assertFalse(controls.up)
        // A button with only one meaning doesn't need asking twice.
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); assertFalse(p.going); key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); assertTrue(p.going)
    }

    @Test fun `the time is with the controls, and keeps going while it's paused`() {
        watching(); val began = android.os.SystemClock.uptimeMillis(); val at = 1_798_140_000_000 + 37_000
        controls.wall = { at + android.os.SystemClock.uptimeMillis() - began }
        fun corner() = Bitmap.createBitmap(300, 80, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(0xFF405060.toInt()); controls.draw(Canvas(b).apply { translate(0f, -40f) }) }
        corner(); val bare = corner() // the first is the rehearsal
        key(ok); key(ok); assertFalse(p.going); looper.idleFor(Duration.ofSeconds(1)); val before = corner(); assertFalse("there it is", before.sameAs(bare)); shot("player-time")
        looper.idleFor(Duration.ofSeconds(5)); assertTrue(before.sameAs(corner()))
        val asked = org.robolectric.Shadows.shadowOf(controls); asked.clearWasInvalidated()
        looper.idleFor(Duration.ofSeconds(30)); assertTrue("it's drawn again on the minute", asked.wasInvalidated()); assertFalse(before.sameAs(corner()))
        // And nothing goes on behind a film once they've gone.
        key(ok); looper.idleFor(Duration.ofSeconds(10)); assertFalse(controls.up); assertTrue(bare.sameAs(corner()))
    }

    @Test fun `the TV stays on while a film does, and each press doesn't ask it again`() {
        watching()
        val keep = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        fun on() = a.window.attributes.flags and keep != 0
        assertTrue(on())
        // Android lays everything out again each time it's told, so it's only told what's new.
        val told = a.window.callback; var times = 0
        a.window.callback = object : android.view.Window.Callback by told { override fun onWindowAttributesChanged(w: android.view.WindowManager.LayoutParams?) { times++; told.onWindowAttributesChanged(w) } }
        key(ok); key(right); key(back); key(ok); assertFalse(p.going); assertEquals(0, times)
        looper.idleFor(Duration.ofMinutes(11)); assertFalse("left paused, it may rest", on()); assertEquals(1, times)
        key(ok); assertTrue(on()); assertEquals(2, times)
        a.window.callback = told
    }

    @Test fun `the menu has the opening screen to itself`() {
        open(); assertTrue(curtain.up); assertFalse(curtain.bare)
        until("known") { key(down); panel.open }; assertTrue("nothing of the opening is left behind it", curtain.bare)
        key(back); assertFalse(panel.open); assertFalse(curtain.bare)
    }

    @Test fun `the controls are drawn once before they're wanted, and not so anyone would see`() {
        open(); looper.idleFor(Duration.ofMillis(400))
        val before = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888); val after = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        controls.rehearse()
        for (b in listOf(before, after)) { b.eraseColor(0xFF808080.toInt()); controls.draw(Canvas(b)) }
        assertFalse(controls.up)
        var most = 0; for (y in 0 until 1080 step 6) for (x in 0 until 1920 step 6) most = maxOf(most, kotlin.math.abs((before.getPixel(x, y) and 255) - (after.getPixel(x, y) and 255)))
        assertTrue("it can be seen, by $most", most <= 1)
    }

    @Test fun `carrying on begins at the nearest whole picture, once it's known where they are`() {
        watching(); val at = p.played.last().second; assertTrue("not from the top: $at", at > 0)
        // That one was showing a picture already.
        p.index(); assertTrue(p.sought.isEmpty())
        c.pause().stop().destroy()
        players.clear(); open(); p.listeners.toList().forEach { it.onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }; assertTrue("nothing to go by yet", p.sought.isEmpty())
        p.index(); assertEquals(listOf(at), p.sought); assertEquals(6_000L to 4_000L, p.near)
        p.index(); assertEquals("once", 1, p.sought.size)
    }

    @Test fun `after a pause it goes back a little, as much as this TV has been told`() {
        assertEquals(3, Hub.silo.player.rewind); watching()
        p.position = 300_000; stopIt(); assertTrue(p.sought.isEmpty()); key(ok); assertEquals(listOf(297_000L), p.sought); assertTrue(p.going); assertEquals("never after where they were", 2_000L to 0L, p.near)
        p.position = 300_000; key(KeyEvent.KEYCODE_MEDIA_PLAY); assertEquals("it was playing already", 1, p.sought.size)
        stopIt(); key(right); looper.idleFor(Duration.ofSeconds(1)); assertEquals(310_000L, p.sought.last()); key(ok); assertEquals("they chose where to be", 2, p.sought.size); assertTrue(p.going)
        p.position = 1_000; stopIt(); key(ok); assertEquals("not before it begins", 0L, p.sought.last())
        c.pause().stop().destroy()
        // Off, and only here.
        SetupActions { true }.route("/api/direct", JSONObject("""{"rewind":0}""")); assertEquals(0, Hub.silo.player.rewind)
        watching(); p.position = 300_000; stopIt(); key(ok); assertTrue(p.sought.isEmpty()); assertTrue(p.going)
    }

    private fun lead(ms: Int) = Hub.prefs.edit().putInt("silo.lead", ms).commit()
    private fun close() = c.pause().stop().destroy()

    @Test fun `the title stays up while the sound system has its head start`() {
        lead(2_000); open(); p.sound(); p.picture(); p.play(); looper.idleFor(Duration.ofMillis(1_500)); p.on(1_500); looper.idleFor(Duration.ofMillis(100))
        assertTrue("the sound has to start for it to", p.going); assertTrue(curtain.up); assertFalse(controls.up); assertFalse("the opening screen has its own", controls.turning)
        p.on(400); looper.idleFor(Duration.ofMillis(300)); assertFalse("in time for the first of it", curtain.up); assertFalse(controls.waiting); assertFalse(controls.up)
        close()
        // Whatever becomes of the sound, there's still a film.
        open(); p.sound(); p.picture(); looper.idleFor(Duration.ofMillis(3_900)); assertTrue(curtain.up); looper.idleFor(Duration.ofMillis(400)); assertFalse(curtain.up)
        close()
        open(); p.picture(); looper.idleFor(Duration.ofMillis(400)); assertFalse("a silent film", curtain.up); close()
        open(); p.sound(); p.picture(); p.play(PretendPlayer.DTS); looper.idleFor(Duration.ofMillis(400)); assertFalse("sound that can't have one", curtain.up); close()
        // Paused before it began, it's there to be seen, and has its head start when they carry on.
        open(); p.sound(); key(KeyEvent.KEYCODE_MEDIA_PAUSE); p.picture(); looper.idleFor(Duration.ofMillis(400)); assertFalse(curtain.up); assertFalse(controls.waiting)
        key(KeyEvent.KEYCODE_MEDIA_PLAY); assertTrue(p.going); assertTrue(p.overture.owing); assertTrue(controls.waiting)
    }

    @Test fun `with a head start, a pause ends exactly where it began`() {
        lead(1_000); open(); p.sound(); p.picture(); p.play(); p.on(1_100); looper.idleFor(Duration.ofMillis(400)); assertFalse(curtain.up)
        p.position = 300_000; stopIt(); p.pause(); assertFalse(controls.waiting); key(ok); p.resume()
        assertTrue(p.going); assertTrue("nowhere else", p.sought.isEmpty()); assertTrue("and it says it's coming", controls.waiting)
        // Changed their mind part way through.
        p.on(500); key(KeyEvent.KEYCODE_MEDIA_PAUSE); p.pause(); assertFalse(p.going); assertFalse(controls.waiting); looper.idleFor(Duration.ofSeconds(5)); assertFalse(controls.waiting)
        key(KeyEvent.KEYCODE_MEDIA_PLAY); p.resume(); assertTrue(controls.waiting); p.on(700); looper.idleFor(Duration.ofMillis(50)); assertTrue("all of it again", controls.waiting)
        p.on(400); looper.idleFor(Duration.ofMillis(50)); assertFalse(controls.waiting); assertTrue(p.sought.isEmpty())
        // They chose where to be, and the sound system is asleep all the same.
        stopIt(); key(right); looper.idleFor(Duration.ofSeconds(1)); val n = p.sought.size; key(ok); assertEquals(n, p.sought.size); assertTrue(p.overture.owing)
        close()
        // Where the sound can't have one, it goes back as it did before.
        open(); p.sound(); p.picture(); p.play(PretendPlayer.DTS); looper.idleFor(Duration.ofMillis(400)); p.position = 300_000; stopIt(); key(ok); assertEquals(listOf(297_000L), p.sought); assertFalse(p.overture.owing)
    }

    @Test fun `a head start is for sound that leaves by HDMI, unless this TV has been told`() {
        val player = Hub.silo.player; Hub.prefs.edit().remove("silo.lead").commit()
        assertEquals("a TV's own speakers are awake", 0, player.lead); outputs.addOutputDevice(hdmi, true); assertEquals(2_000, player.lead)
        SetupActions { true }.route("/api/direct", JSONObject("""{"lead":1500}""")); assertEquals(1_500, player.lead)
        SetupActions { true }.route("/api/direct", JSONObject("""{"lead":77}""")); assertEquals(1_500, player.lead)
        SetupActions { true }.route("/api/direct", JSONObject("""{"lead":0}""")); assertEquals("off is off", 0, player.lead); assertEquals(3, player.rewind)
    }

    @Test fun `how good it is`() {
        looks = """"dolby_vision":true,"hdr10":true"""; watching(); assertEquals(listOf("4K", "Dolby Vision", "5.1"), controls.quality); key(ok); shot("player-quality")
        // Made smaller on its way here, so that's what is said.
        looks = ""; tall = 1080; delivery = "server_transcode_hls"; burnt = true; key(down); choose("words"); choose("file:42:subtitle:2"); until("sent again") { p.played.size == 2 }
        assertEquals(listOf("1080p", "5.1"), controls.quality)
    }

    @Test fun `a film being converted is asked for again from where they want to be`() {
        delivery = "server_transcode_hls"; timeline = """"player_start_seconds":1.0,"timeline_offset_seconds":60,"can_seek_anywhere":false,"seek_window_start_seconds":60,"seek_window_end_seconds":120"""
        watching()
        key(right); looper.idleFor(Duration.ofSeconds(1)); assertEquals("in what has been sent", listOf(11_000L), p.sought)
        timeline = """"player_start_seconds":0,"timeline_offset_seconds":600,"can_seek_anywhere":false,"seek_window_start_seconds":600,"seek_window_end_seconds":700"""
        repeat(6) { key(right) }; looper.idleFor(Duration.ofSeconds(1))
        until("sent from there") { p.played.size == 2 }
        JSONObject(said("/replan").single().body).let { assertEquals("seek_reanchor", it.getString("operation")); assertEquals(131.0, it.getDouble("position_seconds"), 1.0); assertEquals("plan-1", it.getString("failed_plan_id")) }
        p.position = 5_000; p.picture(); looper.idleFor(Duration.ofMillis(400)); key(right); assertEquals("still in the film's own time", 615.0, controls.target!!, 1.0)
    }

    @Test fun `the button for subtitles goes straight to them`() {
        val cc = KeyEvent.KEYCODE_CAPTIONS
        watching(); key(cc); assertEquals("words", panel.kind); assertEquals("they're off", "", panel.picked!!.id); shot("player-straight")
        choose("file:42:subtitle:0"); assertFalse(panel.open); until("on the screen") { said("0.vtt").isNotEmpty() }
        key(cc); assertEquals("on the one there is", "file:42:subtitle:0", panel.picked!!.id); key(cc); assertFalse("and it closes what it opened", panel.open)
        // The rest of the menu is one step back, and it goes there from any of that.
        key(cc); key(back); assertEquals("menu", panel.kind); assertEquals("words", panel.picked!!.id); key(cc); assertEquals("words", panel.kind); key(back); key(back); assertFalse(panel.open)
        key(KeyEvent.KEYCODE_MENU); assertEquals("the others open the whole of it", "menu", panel.kind); key(KeyEvent.KEYCODE_MENU); assertFalse(panel.open)
    }

    @Test fun `with no subtitles it says so`() {
        wordless = true; watching(); key(KeyEvent.KEYCODE_CAPTIONS); assertFalse(panel.open); assertEquals("No subtitles", toasted())
        key(down); assertEquals("Off", note("words")); assertFalse(panel.open); key(down); choose("words"); assertEquals("words", panel.kind)
    }

    @Test fun `subtitles and sound`() {
        watching()
        assertEquals("Off", note("words"))
        key(down); shot("player-menu"); choose("words"); assertEquals("words", panel.kind); shot("player-subtitles")
        choose("file:42:subtitle:0"); until("on the screen") { said("0.vtt").isNotEmpty() }; looper.idleFor(Duration.ofMillis(600))
        until("read") { looper.idleFor(Duration.ofMillis(200)); shot("player-words"); File("build/screens/player-words.png").length() > 0 }
        assertEquals("nothing had to be sent again", 0, said("/replan").size)
        // Pictures of words, which nothing here can draw.
        burnt = true; key(down); choose("words"); choose("file:42:subtitle:2")
        until("put in the picture") { p.played.size == 2 }
        JSONObject(said("/replan")[0].body).let { assertEquals("track_change", it.getString("operation")); assertEquals(2, it.getJSONObject("selected_tracks").getJSONObject("subtitle").getInt("index")) }
        burnt = false; p.picture(); key(down); choose("words"); choose("")
        until("and out of it again") { p.played.size == 3 }; assertFalse(JSONObject(said("/replan")[1].body).getJSONObject("selected_tracks").has("subtitle"))
        rest(); assertEquals("they understand it, so it's only for now", 0, said("/subtitle-prefs/show").size)
        // The other sound.
        p.picture(); key(down); choose("sound"); choose("1"); until("the commentary") { p.played.size == 4 }
        assertEquals(1, JSONObject(said("/replan").last().body).getJSONObject("selected_tracks").getJSONObject("audio").getInt("index")); assertEquals("Commentary", note("sound"))
    }

    @Test fun `subtitles for a language they don't understand are there from the start, and what they choose is remembered`() {
        tongue = "ja"; mode = "auto"; watching()
        until("fetched") { said("0.vtt").isNotEmpty() }; assertEquals("English", note("words"))
        rest(); assertEquals("choosing isn't what happened, so nothing is remembered", 0, said("/subtitle-prefs/show").size)
        key(down); choose("words"); choose("file:42:subtitle:1"); until("remembered for the show") { said("/subtitle-prefs/show", "PUT").size == 1 }
        JSONObject(said("/subtitle-prefs/show")[0].body).let { assertEquals("always", it.getString("subtitle_mode")); assertEquals("fr", it.getJSONObject("track_signature").getString("language")); assertFalse(it.has("show_forced_subtitles")) }
        key(down); choose("words"); choose(""); until("off for the show") { said("/subtitle-prefs/show").size == 2 }; assertEquals("off", JSONObject(said("/subtitle-prefs/show").last().body).getString("subtitle_mode"))
    }

    @Test fun `subtitles aren't there for English, whatever was chosen before, unless they're put on, and then for the next one too`() {
        mode = "always"; watching(); rest()
        assertEquals("Off", note("words")); assertEquals(0, said("0.vtt").size)
        key(down); choose("words"); choose("file:42:subtitle:0"); until("fetched") { said("0.vtt").size == 1 }
        until("what's next") { said("/episodes").isNotEmpty() }; rest(); key(KeyEvent.KEYCODE_MEDIA_NEXT); until("the next one") { players.size == 2 && p.played.isNotEmpty() }
        until("with them on") { said("0.vtt").size == 2 }; p.picture(); assertEquals("English", note("words")); assertEquals("not for another day", 0, said("/subtitle-prefs/show").size)
        key(down); choose("words"); choose(""); assertEquals("Off", note("words"))
    }

    @Test fun `with the sound in another language subtitles come on, and go again`() {
        second = "ja"; mode = "auto"; watching(); assertEquals("Off", note("words"))
        key(down); choose("sound"); choose("1"); until("Japanese") { p.played.size == 2 }; until("so it needs them") { said("0.vtt").size == 1 }; p.picture(); assertEquals("English", note("words"))
        key(down); choose("sound"); choose("0"); until("English") { p.played.size == 3 }; p.picture(); assertEquals("Off", note("words")); assertEquals("nobody chose any", 0, said("/subtitle-prefs/show").size)
        refuse = true; key(down); choose("sound"); choose("1"); until("it can't") { said("/replan").size == 3 }; rest(); assertEquals("so nothing changes", "Off", note("words"))
    }

    @Test fun `foreign parts come on by themselves, and stay off once they've been turned off`() {
        more = sub(3, "en", ""","url":"/api/v2/stream/s1/subtitles/3.vtt"""").replace(""""forced":false""", """"forced":true"""); watching()
        until("fetched") { said("3.vtt").isNotEmpty() }; rest(); assertEquals("English", note("words"))
        key(down); choose("words"); choose(""); until("remembered") { said("/subtitle-prefs/show").size == 1 }
        JSONObject(said("/subtitle-prefs/show")[0].body).let { assertFalse(it.getBoolean("show_forced_subtitles")); assertFalse("nothing else about it", it.has("subtitle_mode")) }
        key(down); choose("words"); choose("file:42:subtitle:3"); until("and wanted again") { said("/subtitle-prefs/show").size == 2 }; assertTrue(JSONObject(said("/subtitle-prefs/show")[1].body).getBoolean("show_forced_subtitles"))
    }

    @Test fun `subtitles marked as foreign parts that turn out to be all of it go away`() {
        more = sub(3, "en", ""","url":"/api/v2/stream/s1/subtitles/all.vtt"""").replace(""""forced":false""", """"forced":true"""); watching()
        until("fetched") { said("all.vtt").isNotEmpty() }; until("and not shown") { note("words") == "Off" }
    }

    @Test fun `subtitles in the picture that nobody chose are taken out`() {
        burnt = true; open(); until("asked for without") { burnt = false; said("/replan").size == 1 }; assertFalse(JSONObject(said("/replan")[0].body).getJSONObject("selected_tracks").has("subtitle"))
        until("and that's what plays") { p.played.isNotEmpty() }; p.sound(); p.picture(); assertEquals("only ever that", 1, p.played.size)
    }

    @Test fun `the next episode offers itself, and plays`() {
        watching()
        until("known") { said("/episodes").isNotEmpty() }; looper.idleFor(Duration.ofSeconds(5))
        p.position = 1_410_000; until("offered") { looper.idleFor(Duration.ofMillis(300)); controls.next != null }; assertEquals("as the credits begin", "The Next One", controls.next!!.name); assertEquals("Series 1, episode 5", controls.next!!.number); assertTrue(controls.nextIn in 85..90)
        until("its picture") { drawn(); controls.ahead() != null }; shot("player-next")
        key(back); looper.idleFor(Duration.ofSeconds(1)); assertNull("they want the credits", controls.next); assertFalse(a.isFinishing)
        key(left); looper.idleFor(Duration.ofSeconds(2)); p.position = 1_480_000; looper.idleFor(Duration.ofSeconds(1)); assertNotNull(controls.next); assertTrue(controls.nextIn in 18..21); key(up); shot("player-next-controls")
        p.position = 1_499_900; looper.idleFor(Duration.ofSeconds(1)); assertEquals("never nought, and still waiting", 1, controls.nextIn)
        p.position = 1_500_000; p.become(Player.STATE_ENDED)
        until("the next one") { players.size == 2 && p.played.isNotEmpty() }
        until("the last one is over") { said("/playback/s1", "DELETE").isNotEmpty() }
        assertEquals(1500.0, JSONObject(said("/playback/s1", "DELETE").single().body).getDouble("position"), 0.0); assertTrue(said("/watch/e5").isNotEmpty())
        rest(); assertFalse("still watching, so nobody has come home", Hub.askWho)
        // That was the last.
        p.picture(); until("looked for") { said("/seasons").isNotEmpty() }; looper.idleFor(Duration.ofSeconds(1)); p.become(Player.STATE_ENDED); assertTrue(a.isFinishing)
        c.pause().stop(); until("and now they've gone somewhere else") { Hub.askWho }
    }

    private fun menuNote(id: String): String { key(down); onto(id); return panel.picked!!.note }
    /** Down the menu to one of what's on it. */
    private fun onto(id: String) { repeat(40) { if (panel.picked!!.id == id) return; key(down) }; throw AssertionError("$id isn't on the menu") }
    /** Silo has been asked what's next, and has answered. */
    private fun follows() = PlayerActivity::class.java.getDeclaredField("next").apply { isAccessible = true }.get(a) != null

    @Test fun `a shuffle goes on to any of the others, until it's turned off`() {
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card.copy(meta = ""), Hub.silo.profile!!, false, mix = Mix("series", "show"))).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; p.picture(); looper.idleFor(Duration.ofMillis(400))
        assertTrue("the one it picked", said("/watch/m1").isNotEmpty()); assertEquals(0.0, JSONObject(said("/playback/start").single().body).getDouble("start_position"), 0.0)
        until("which is next") { said("/shuffles/mix-1").isNotEmpty() && follows() }; looper.idleFor(Duration.ofSeconds(1)); assertTrue("not the one after it", said("/episodes").isEmpty())
        p.position = 1_410_000; until("offered") { looper.idleFor(Duration.ofMillis(300)); controls.next != null }; assertEquals("Anywhere", controls.next!!.name); assertEquals("Series 7, episode 2", controls.next!!.number)
        p.position = 1_500_000; p.become(Player.STATE_ENDED); until("the next one") { players.size == 2 && p.played.isNotEmpty() }
        assertEquals("Silo knows that one is over", "m1", JSONObject(said("/shuffles/mix-1/advance").single().body).getString("from_content_id")); assertTrue(said("/watch/m2").isNotEmpty())
        p.picture(); until("and the one after that") { said("/shuffles/mix-1", "GET").size == 2 && follows() }; looper.idleFor(Duration.ofSeconds(1))
        assertEquals("On", menuNote("shuffle")); shot("player-shuffle"); key(ok); until("in order again") { said("/episodes").isNotEmpty() }
        until("Silo can forget it") { said("/shuffles/mix-1", "DELETE").size == 1 }; assertEquals("Off", menuNote("shuffle")); assertFalse(a.isFinishing)
        // And on again, from here.
        key(ok); until("another") { said("/shuffles", "POST").count { it.path.endsWith("/shuffles") } == 2 }; assertEquals("show", JSONObject(said("/shuffles", "POST").last { it.path.endsWith("/shuffles") }.body).getJSONObject("scope").getString("id"))
        looper.idleFor(Duration.ofSeconds(1)); assertEquals("On", menuNote("shuffle")); key(back); key(back); until("home") { a.isFinishing }; until("nothing left on") { said("/shuffles/mix-1", "DELETE").size == 2 }
    }

    @Test fun `what can't be decoded is asked for some other way, and then given up on`() {
        watching(); p.position = 200_000
        p.fail(PlaybackException.ERROR_CODE_DECODING_FAILED)
        until("another way") { p.played.size == 2 }
        JSONObject(said("/replan").single().body).let { assertEquals("failure_recovery", it.getString("operation")); assertEquals("decoder_failed", it.getJSONObject("failure").getString("classification")); assertEquals("v3:1", it.getJSONArray("attempted_plan_keys").getString(0)); assertEquals(200.0, it.getDouble("position_seconds"), 0.0) }
        refuse = true; p.fail(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
        until("given up") { a.isFinishing }; assertEquals(1, said("/playback/s1", "DELETE").size)
        assertEquals("It wouldn't play: This film needs converting", Hub.prefs.getString("silo.last", ""))
    }

    @Test fun `what the server won't send says why, and goes back`() {
        refuse = true
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)).setup()
        until("says why") { toasted() == "This film needs converting" }; assertFalse("long enough to read it", a.isFinishing); assertFalse("nothing is on its way any more", controls.waiting || curtain.busy); shot("player-refused")
        until("noted") { Hub.prefs.getString("silo.last", "") == "It wouldn't play: This film needs converting" }
        until("out of the way") { a.isFinishing }
        assertTrue("nothing else is asked to play it", generateSequence { shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity }.all { it.component?.packageName == RuntimeEnvironment.getApplication().packageName })
        assertEquals("nothing was started here, so there is nothing to stop", 0, said("/playback/s1", "DELETE").size)
    }

    @Test fun `something else chosen while it's saying why isn't closed with it`() {
        refuse = true
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)).setup()
        until("says why") { toasted() == "This film needs converting" }
        refuse = false; c.newIntent(Hub.silo.player.open(card.copy(target = "e5"), Hub.silo.profile!!, false))
        assertTrue("this one is", curtain.busy); until("the other") { players.isNotEmpty() && p.played.isNotEmpty() }; p.picture(); rest(5_000); assertFalse(a.isFinishing)
    }

    @Test fun `a show that doesn't say what's next has it looked up`() {
        open(card = Card("silo:harbour-lights", CardKind.TITLE, "Harbour Lights", "Silo", "2021", silo = SiloFacts("harbour-lights", "series", "harbour-lights")))
        assertEquals(1, said("/catalog/items/harbour-lights").size); assertEquals(1, said("/watch/hl3").size)
    }

    @Test fun `a show with nothing next says so, rather than play some other episode`() {
        val show = Card("silo:done", CardKind.TITLE, "All Seen", "Silo", "2021", silo = SiloFacts("done", "series", "done"))
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(show, Hub.silo.profile!!, false)).setup()
        until("says why") { toasted() == "Silo hasn't said which episode is next, so choose one" }; assertTrue(said("/watch/done").isEmpty())
        until("back to where they can") { a.isFinishing }
    }

    @Test fun `a lost connection is tried again, and a lost session is a new one`() {
        watching(); p.position = 200_000
        p.fail(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED); assertEquals(1, p.prepared)
        until("tried again") { p.prepared == 2 }; assertEquals("the same address", 1, p.played.size); assertEquals(0, said("/replan").size)
        p.picture(); progress = 404; p.position = 210_000
        until("asked afresh") { said("/playback/start").size == 2 }; progress = 200
        assertEquals(210.0, JSONObject(said("/playback/start").last().body).getDouble("start_position"), 1.0)
        until("and on") { p.played.size == 2 }
        p.picture(); progress = 410; until("stopped by someone") { a.isFinishing }
    }

    @Test fun `something else on the screen, and back`() {
        watching(); p.position = 300_000; stopIt()
        c.pause().stop(); assertTrue(p.released); assertFalse(a.isFinishing); until("told") { said("/playback/s1", "DELETE").isNotEmpty() }
        looper.idleFor(Duration.ofSeconds(30)); c.start().resume()
        until("where it was") { players.size == 2 && p.played.isNotEmpty() }; assertEquals(300.0, JSONObject(said("/playback/start").last().body).getDouble("start_position"), 1.0); assertFalse("still paused", p.going)
        p.position = 300_000; p.picture(); key(ok); assertEquals("and back a little as they carry on", listOf(297_000L), p.sought)
        // Watching, when it came: the sound went with it.
        p.position = 400_000; c.pause().stop(); looper.idleFor(Duration.ofSeconds(30)); c.start().resume(); until("on again") { players.size == 3 && p.played.isNotEmpty() }
        assertEquals(397.0, JSONObject(said("/playback/start").last().body).getDouble("start_position"), 1.0); assertTrue(p.going)
        p.picture(); c.pause().stop(); looper.idleFor(Duration.ofMinutes(6)); c.start().resume(); assertTrue("not a film nobody remembers", a.isFinishing)
    }

    /** As a card opens it that has just turned the TV on, whose screen lights in [ms]. */
    private fun waking(ms: Long) {
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)
            .putExtra(PlayerActivity.LIT, android.os.SystemClock.elapsedRealtime() + ms).putExtra(PlayerActivity.ALONE, true)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }
    }

    @Test fun `a film whose card turned the TV on waits for the screen to light`() {
        waking(20_000)
        assertEquals("made ready all the same", 1, p.prepared); assertFalse(p.going)
        p.picture(); looper.idleFor(Duration.ofSeconds(2))
        assertFalse("nobody can see it yet", p.going); assertTrue("and there's its name when they can", curtain.up)
        looper.idleFor(Duration.ofSeconds(20))
        assertTrue(p.going); assertFalse(curtain.up || controls.up)
        // It leaves nothing behind: there's only the input the TV was last on.
        val home = android.content.ComponentName(RuntimeEnvironment.getApplication(), HomeActivity::class.java)
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.app.ActivityManager::class.java)).setAppTasks(listOf(org.robolectric.shadows.ShadowAppTask.newInstance().also { shadowOf(it).setTaskInfo(android.app.ActivityManager.RecentTaskInfo().apply { baseActivity = home; numActivities = 1 }) }))
        key(back); assertTrue(a.isFinishing)
        assertEquals(listOf(home.className), generateSequence { shadowOf(a).nextStartedActivity }.mapNotNull { it.component?.className }.toList())
    }

    @Test fun `a slow film isn't kept waiting any longer by the screen, and one they've paused stays paused`() {
        waking(8_000)
        looper.idleFor(Duration.ofSeconds(9))
        assertTrue("whenever it comes", p.going); assertTrue(curtain.up)
        p.picture(); looper.idleFor(Duration.ofMillis(400)); assertFalse(curtain.up)
        c.pause().stop().destroy()
        waking(20_000)
        p.picture(); key(KeyEvent.KEYCODE_MEDIA_PAUSE); looper.idleFor(Duration.ofSeconds(21))
        assertFalse(p.going); assertFalse(curtain.up); assertTrue("and says so", controls.up)
        key(ok); assertTrue(p.going)
        c.pause().stop().destroy()
        waking(-5_000); assertTrue("the screen is lit already", p.going)
    }

    private val hdmi = org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder().setType(android.media.AudioDeviceInfo.TYPE_HDMI).build()
    private val outputs get() = shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.media.AudioManager::class.java))
    /** Has the TV at one of its two rates: 60, or a film's own. */
    private fun rate(film: Boolean) {
        val modes = listOf(60f, 23.976f).mapIndexed { i, hz -> org.robolectric.util.ReflectionHelpers.callConstructor(android.view.Display.Mode::class.java, from(Int::class.java, i + 1), from(Int::class.java, 1920), from(Int::class.java, 1080), from(Float::class.java, hz)) }
        val change = org.robolectric.util.Consumer<org.robolectric.android.internal.DisplayConfig> { it.supportedModes = modes.toTypedArray(); it.modeId = if (film) 2 else 1 }
        org.robolectric.util.ReflectionHelpers.callStaticMethod<Any?>(org.robolectric.shadows.ShadowDisplayManager::class.java, "changeDisplay", from(Int::class.java, 0), from(org.robolectric.util.Consumer::class.java, change))
    }
    private fun <T> from(type: Class<T>, value: Any) = org.robolectric.util.ReflectionHelpers.ClassParameter.from(type, value)
    /** Opens a film that has the TV change its rate, as far as the moment the picture has changed. */
    private fun changing(before: () -> Unit = {}) {
        if (::c.isInitialized) c.pause().stop().destroy()
        rate(film = false)
        val had = players.size
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)).setup()
        until("the TV asked for a film's own rate") { a.window.attributes.preferredDisplayModeId == 2 }
        assertEquals(had + 1, players.size); assertEquals("not yet", 0, p.prepared)
        before()
        rate(film = true)
        looper.idleFor(Duration.ofMillis(20))
        assertEquals("made ready at once", 1, p.prepared)
    }

    @Test fun `a film waits for HDMI's sound, which goes and comes back after the screen has changed`() {
        outputs.addOutputDevice(hdmi, true)
        changing()
        p.picture(); looper.idleFor(Duration.ofMillis(1_200))
        assertFalse("it's about to go", p.going); assertTrue(curtain.up); assertTrue("so it isn't sent any", p.hushed)
        outputs.removeOutputDevice(hdmi, true); looper.idleFor(Duration.ofMillis(3_000))
        assertFalse("and this one is slow about it", p.going); assertTrue(curtain.up)
        outputs.addOutputDevice(hdmi, true); looper.idleFor(Duration.ofMillis(400))
        assertTrue("there it is", p.going); assertFalse(curtain.up); assertFalse(p.hushed)
        outputs.removeOutputDevice(hdmi, true); looper.idleFor(Duration.ofMillis(400)); assertTrue("only to begin with", p.going)
        outputs.addOutputDevice(hdmi, true)
        // Paused while it waited, it stays paused.
        changing(); p.picture(); key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        outputs.removeOutputDevice(hdmi, true); outputs.addOutputDevice(hdmi, true); looper.idleFor(Duration.ofSeconds(5))
        assertFalse(p.going); key(KeyEvent.KEYCODE_MEDIA_PLAY); assertTrue(p.going)
    }

    @Test fun `it isn't shown until it can go on from its first picture`() {
        open()
        p.listeners.toList().forEach { it.onRenderedFirstFrame() }; looper.idleFor(Duration.ofSeconds(3))
        assertTrue("still coming", curtain.up); assertFalse(controls.up)
        p.become(Player.STATE_READY); looper.idleFor(Duration.ofMillis(400))
        assertFalse(curtain.up); assertFalse(controls.up)
        // Falling behind later on is another matter: they were watching it.
        p.become(Player.STATE_BUFFERING); looper.idleFor(Duration.ofSeconds(1)); assertFalse(curtain.up)
        p.become(Player.STATE_READY); looper.idleFor(Duration.ofMillis(400)); assertFalse(curtain.up); assertFalse(controls.up)
    }

    @Test fun `it doesn't wait for sound for ever, or for nothing`() {
        changing(); assertTrue("a TV's own speakers stay put", p.going && !p.hushed)
        outputs.addOutputDevice(hdmi, true)
        changing(); looper.idleFor(Duration.ofMillis(1_900)); assertFalse(p.going)
        looper.idleFor(Duration.ofMillis(200)); assertTrue("some never lose it", p.going && !p.hushed)
        changing(); outputs.removeOutputDevice(hdmi, true); looper.idleFor(Duration.ofMillis(3_900)); assertFalse(p.going)
        looper.idleFor(Duration.ofMillis(200)); assertTrue("and some never get it back", p.going && !p.hushed)
        outputs.addOutputDevice(hdmi, true)
        changing { outputs.removeOutputDevice(hdmi, true); outputs.addOutputDevice(hdmi, true); looper.idleFor(Duration.ofMillis(20)) }
        assertTrue("it's been and gone already", p.going && !p.hushed)
    }

    @Test fun `there is always a home to go back to`() {
        val home = android.content.ComponentName(RuntimeEnvironment.getApplication(), HomeActivity::class.java)
        val tasks = shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.app.ActivityManager::class.java))
        fun behind(activities: Int) = tasks.setAppTasks(listOf(org.robolectric.shadows.ShadowAppTask.newInstance().also { shadowOf(it).setTaskInfo(android.app.ActivityManager.RecentTaskInfo().apply { baseActivity = home; numActivities = activities }) }))
        fun started() = generateSequence { shadowOf(a).nextStartedActivity }.mapNotNull { it.component?.className }.toList()
        watching(); behind(1); key(back); assertTrue("one press is enough", a.isFinishing)
        assertEquals("it's right behind", emptyList<String>(), started())
        c.pause().stop().destroy()
        watching(); key(up); key(back); assertFalse("asked for, so they go first", controls.up || a.isFinishing); behind(0); key(back); assertTrue(a.isFinishing)
        assertEquals("it fell over during the film", listOf(home.className), started())
    }

    @Test fun `up shows the chapters, and OK goes to one`() {
        about = chapters; watching()
        assertEquals("Chapters", controls.above); assertEquals("Subtitles, sound and more", controls.below); key(ok); assertEquals(9, controls.parts.size)
        shot("player-notches")
        p.position = 500_000; key(up); assertTrue(strip.open); assertFalse("one thing at a time", controls.up)
        assertEquals("opens on the one that's on", 480.0, strip.picked!!.start, 0.0)
        until("the pictures") { drawn(); (1..5).all { n -> said("/still/$n.jpg").size == 1 } }
        rest(); shot("player-chapters")
        key(left, 2); assertEquals("The Long Way Round", strip.picked!!.name); key(right, 9); assertEquals("stops at the last", 1280.0, strip.picked!!.start, 0.0); shot("player-chapters-end")
        assertTrue("nothing has happened to the film", p.sought.isEmpty() && p.going)
        key(left, 3); key(ok); assertFalse(strip.open); assertEquals(listOf(800_000L), p.sought); assertEquals("they chose that one", 2_000L to 1_000L, p.near); assertTrue(controls.up)
        // Changed their mind, or walked off.
        key(up); key(back); assertFalse(strip.open || a.isFinishing); key(up); key(down); assertFalse(strip.open); assertFalse(panel.open)
        key(up); looper.idleFor(Duration.ofSeconds(21)); assertFalse(strip.open); assertEquals(1, p.sought.size)
        // From the menu, and out of a pause.
        p.position = 170_000; stopIt(); key(down); choose("parts"); assertTrue(strip.open); assertFalse(panel.open)
        key(right); key(ok); assertEquals(320_000L, p.sought.last()); assertTrue("they want to see it", p.going)
        assertEquals("the pictures are only fetched once", 1, said("/still/3.jpg").size)
        // What's seldom wanted is last.
        key(down); key(down, 9); assertEquals("start", panel.picked!!.id); shot("player-menu-end"); key(ok); assertFalse(panel.open); assertEquals(0L, p.sought.last())
    }

    @Test fun `a film with no chapters is cut into scenes, with pictures out of the film`() {
        about = ""","trickplay_available":true"""; watching()
        assertEquals("Scenes", controls.above); assertTrue("they aren't real, so the bar doesn't show them", controls.parts.isEmpty()); assertEquals("nothing fetched yet", 0, said("/trickplay").size)
        key(up); assertEquals(0.0, strip.picked!!.start, 0.0); until("the pictures") { drawn(); said("/sheet/0.jpg").isNotEmpty() }; rest(); shot("player-scenes")
        assertEquals(1, said("/trickplay").size); key(right, 4); assertEquals("every two minutes, for a short one", 480.0, strip.picked!!.start, 0.0); key(ok); assertEquals(480_000L, p.sought.single())
    }

    @Test fun `nothing to choose between, so up is only the controls`() {
        watching(); looper.idleFor(Duration.ofSeconds(5)); assertFalse(controls.up)
        key(up); assertFalse(strip.open); assertTrue(controls.up); assertEquals("", controls.above); key(right); shot("player-no-pictures"); assertEquals(0, said("/trickplay").size)
    }

    @Test fun `skipping shows what's there`() {
        about = chapters; watching(); key(right, 2); assertNull("not until it's here", glimpse(81.0))
        until("here") { controls.target = 81.0; drawn(); glimpse(81.0) != null }
        until("the right one") { controls.target = 81.0; drawn(); glimpse(81.0)!!.copy(Bitmap.Config.ARGB_8888, false).getPixel(20, 20).let { c -> val w = shade(8); listOf(16, 8, 0).all { Math.abs((c shr it and 255) - (w shr it and 255)) < 12 } } }
        looper.idleFor(Duration.ofSeconds(1)); controls.target = 81.0; shot("player-glimpse"); until("both ends") { controls.target = 1_480.0; drawn(); said("/sheet/1.jpg").isNotEmpty() }; rest(300); shot("player-glimpse-end")
        until("nothing before the beginning, or after the end") { controls.round(listOf(null, null, 5.0, 15.0, 25.0)).map { it != null } == listOf(false, false, true, true, true) }
        // Paused for so long that the addresses have run out: asked for again, and only then.
        expired = true; File(RuntimeEnvironment.getApplication().cacheDir, "film").deleteRecursively()
        until("a new list") { controls.target = 1_000.0; drawn(); said("/trickplay").size == 2 }
        until("and the picture") { controls.target = 1_010.0; drawn(); said("/sheet/1.jpg").any { it.query == "sig=2" } }
    }

    @Test fun `the pictures are ready before they're wanted, but not before the film is`() {
        about = chapters; watching(); looper.idleFor(Duration.ofSeconds(12)); assertEquals(0, said("/trickplay").size)
        until("fetched while nothing else is going on") { p.ahead = 30_000; said("/sheet/0.jpg").isNotEmpty() && said("/still/0.jpg").isNotEmpty() && said("/sheet/1.jpg").isNotEmpty() }
    }

    @Test fun `its own lettering, and whose it is`() {
        val named = Card("m", CardKind.TITLE, "Some Show", "Silo", "Series 1, episode 4", target = "e4", position = 61.0, logo = "${silo.url}/api/v2/art/logo.png?sig=1", silo = SiloFacts("e4", "episode", "show", "in_progress"))
        open(card = named); assertEquals("Nell", controls.who!!.name)
        until("both") { controls.logo != null && controls.face != null }; assertSame(controls.logo, curtain.logo); assertSame(controls.face, curtain.face); shot("player-opening-logo"); p.picture(); looper.idleFor(Duration.ofMillis(400)); key(ok); shot("player-logo"); assertFalse(controls.hold)
        // The next one is the same show, and the same person.
        until("known") { said("/episodes").isNotEmpty() }; looper.idleFor(Duration.ofSeconds(1)); key(KeyEvent.KEYCODE_MEDIA_NEXT); until("next") { players.size == 2 }; assertNotNull(controls.logo); assertEquals("Nell", controls.who!!.name)
        // A film with none, and it's the name after all.
        c.newIntent(Hub.silo.player.open(card, Hub.silo.profile!!, false)); assertNull(controls.logo); assertFalse(controls.hold)
        // One that can't be had doesn't leave them wondering.
        c.newIntent(Hub.silo.player.open(named.copy(logo = "${silo.url}/api/v2/art/gone.png"), Hub.silo.profile!!, false)); assertTrue(controls.hold); until("the name") { !controls.hold }; assertNull(controls.logo)
    }

    private val bill get() = find(dev.sysmoon.harbour.play.Bill::class.java)!!
    private val told get() = find(dev.sysmoon.harbour.ui.Toast::class.java)!!.let { v -> v.javaClass.getDeclaredField("text").apply { isAccessible = true }.get(v) as String }

    @Test fun `up again is who's in it, and what else they're in`() {
        about = chapters; watching(); assertEquals("nothing's asked until they might want to know", 0, said("/catalog/items/show").size)
        key(up); until("somewhere to go") { strip.above == "Cast" }; rest(300); shot("player-chapters-cast")
        key(up); assertTrue(bill.open); assertFalse("one thing at a time", strip.open || controls.up); assertEquals("Ada Vale", bill.face!!.name)
        until("their faces") { drawn(); said("/face/1.jpg").isNotEmpty() && said("/face/5.jpg").isNotEmpty() }; rest(); shot("player-cast")
        key(right, 7); assertEquals("Hal Brandt-Williamson", bill.face!!.name); rest(300); shot("player-cast-end"); key(right, 5); assertEquals("Ivy Stone", bill.face!!.name); key(left, 12); assertEquals("Ada Vale", bill.face!!.name)
        assertTrue("the film hasn't stopped for any of it", p.going && p.sought.isEmpty())
        key(ok); assertEquals("Ada Vale", bill.who!!.name); assertNull(bill.film); until("what they're in") { bill.film != null }
        assertEquals("one they've seen, before the newest", "Snow at Christmas", bill.film!!.title); until("their pictures") { drawn(); said("/still/5.jpg").isNotEmpty() }; rest(); shot("player-cast-films")
        val found = mutableListOf(bill.film!!.title); repeat(5) { key(right); bill.film!!.title.let { if (it !in found) found += it } }
        assertEquals("not the show that's on", listOf("Snow at Christmas", "Tides", "Harbour Lights", "The Long Road to the Very Edge of the World"), found)
        rest(); shot("player-cast-films-end")
        // Back the way they came.
        key(back); assertNull(bill.who); assertEquals("Ada Vale", bill.face!!.name); key(down); assertTrue(strip.open); assertFalse(bill.open); key(down); assertFalse(strip.open || panel.open); key(up, 2); key(back); assertFalse(bill.open || strip.open || a.isFinishing)
        assertEquals("only asked once", 1, said("/catalog/items/show").size); assertTrue(p.going)
        key(up, 2); looper.idleFor(Duration.ofSeconds(21)); assertFalse("they've walked off", bill.open)
    }

    @Test fun `something of theirs, for later or for now`() {
        about = chapters; watching(); p.position = 200_000; key(down); until("in the menu") { said("/catalog/items/show").isNotEmpty() }; choose("cast"); assertTrue(bill.open); assertFalse(panel.open)
        until("here") { bill.face != null }; key(ok); until("what they're in") { bill.film != null }
        key(ok); assertEquals("other", panel.kind); assertEquals("watch", panel.picked!!.id); shot("player-cast-ask"); assertEquals("it takes more than leaning on OK", 1, players.size)
        key(back); assertFalse(panel.open); assertTrue("still where they were", bill.film != null && bill.open); key(ok); key(left); assertFalse(panel.open); key(ok); key(down); key(ok)
        until("said") { told == "Added to your watchlist" }; assertEquals("PUT", said("/watchlist/snow").single().method); assertTrue(bill.film!!.silo!!.listed); assertTrue(bill.open && p.going)
        // A show, which is whichever episode comes next.
        key(right, 2); assertEquals("Harbour Lights", bill.film!!.title); key(ok, 2); until("the other one") { players.size == 2 && p.played.isNotEmpty() }
        assertTrue(players[0].released); assertFalse(bill.open || panel.open); assertEquals("its place is kept", 200.0, run { until("Silo knows") { said("/playback/s1", "DELETE").isNotEmpty() }; JSONObject(said("/playback/s1", "DELETE").first().body).getDouble("position") }, 1.0)
        assertEquals("/api/v2/watch/hl3", calls.last { "/watch/" in it.path && !it.path.endsWith("trickplay") }.path); p.picture(); looper.idleFor(Duration.ofMillis(400)); assertTrue(p.going)
    }

    /** To what the first on the bill is known for. */
    private fun ask() { key(up, 2); assertTrue(bill.open); until("their name") { bill.face != null }; assertEquals("Ada Vale", bill.face!!.name); key(ok); assertEquals("Ada Vale", bill.who!!.name) }
    /** The highlighted one and all that follow, as they're marked: + for here, * for seen. */
    private fun along(n: Int): List<String> = List(n) { bill.role!!.let { r -> r.title + (if (r.seen) "*" else if (r.here) "+" else "") }.also { key(right) } }

    @Test fun `what they're known for, whether it's here or not`() {
        knowing(); about = chapters; watching(); ask(); assertNull(bill.role); looper.idleFor(Duration.ofMillis(80)); drawn(); until("what they're known for") { bill.role != null }
        assertEquals(1, said("/person/501").size); assertEquals("append_to_response=combined_credits&api_key=$TMDB", said("/person/501").single().query)
        until("their posters") { drawn(); said("/11.jpg").isNotEmpty() && said("/tides.jpg").isNotEmpty() && said("/gone.jpg").isNotEmpty() }; rest(); shot("player-known"); assertEquals("Silo has its own of what's here", 0, said("/42.jpg").size)
        assertEquals("3 films", bill.role!!.line)
        assertEquals("best known first, then what else is here", listOf("The Lantern", "The Quiet Shore", "Snow at Christmas*", "Tides+", "Glass Houses", "gone", "Night Ferry"), along(7)); shot("player-known-on")
        key(right, 20); assertEquals("The Long Road to the Very Edge of the World", bill.role!!.title); assertEquals("Harbour Lights", run { key(left); bill.role!!.title }); until("their posters") { drawn(); said("/65.jpg").isNotEmpty() }; rest(); shot("player-known-more"); key(left); rest(300); shot("player-known-last"); assertTrue(p.going && p.sought.isEmpty())
        // The films in a series, and back the way they came.
        key(left, 20); key(ok); assertFalse(panel.open); until("their posters") { drawn(); said("/13.jpg").isNotEmpty() }; rest(); shot("player-known-series"); assertEquals(listOf("The Lantern", "The Lantern and the Long Winter", "The Lantern and the Last Boat"), along(3))
        key(back); assertEquals("just where they were", "The Lantern", bill.role!!.title); assertEquals(3, bill.role!!.all.size); key(ok); key(down); key(down); assertNull(bill.who); assertEquals("Ada Vale", bill.face!!.name); rest(); shot("player-known-back"); key(back); assertFalse(bill.open || a.isFinishing)
        // TMDB isn't asked the same thing twice.
        ask(); until("at once") { bill.role != null }; assertEquals(1, said("/person/501").size); assertEquals("nor is Silo asked who they are", 1, said("/people/1").size)
    }

    @Test fun `asking for what isn't here`() {
        knowing(); further = """{"media_type":"movie","tmdb_id":31,"title":"The Quiet Shore","year":2012,"request":{"requestable":true}}"""; about = chapters; watching(); ask(); until("what they're known for") { bill.role != null }
        key(right); key(ok); assertEquals("lack", panel.kind); assertEquals("there at once", "Request it", panel.picked!!.label); until("looked into") { said("/requests/detail/movie/31").size == 1 }; rest(); shot("player-known-lacking"); assertEquals("Request it", panel.picked!!.label)
        key(back); assertTrue(bill.open && !panel.open); key(ok); key(ok); assertFalse(panel.open); until("asked") { said("/requests").size == 1 }; until("said") { "Requested" in told }
        JSONObject(said("/requests").single().body).let { assertEquals(31, it.getInt("tmdb_id")); assertEquals("movie", it.getString("media_type")); assertEquals("The Quiet Shore", it.getString("title")); assertEquals("/31.jpg", it.getString("poster_path")); assertFalse(it.has("seasons")) }
        assertEquals("p1", said("/requests").single().headers["x-profile-id"]); until("waited for") { Hub.prefs.getStringSet("wish.waiting", null) == setOf("p1|r1") }; assertTrue(p.going)
        // Somebody already has.
        further = """{"media_type":"movie","tmdb_id":31,"title":"The Quiet Shore","request":{"state":"approved","request_id":"r1"}}"""; key(ok); until("no more to do") { panel.picked == null }; shot("player-known-asked"); key(ok); assertTrue(panel.open); key(back); assertEquals(1, said("/requests").size)
        // Silo has it after all, though not with them in it.
        further = """{"media_type":"movie","tmdb_id":31,"title":"The Quiet Shore","library_content_id":"quiet","request":{}}"""; key(ok); until("something to watch") { panel.kind == "other" }; assertEquals("watch", panel.picked!!.id); assertTrue(bill.role!!.here); key(ok); until("the other one") { said("/watch/quiet").isNotEmpty() }
    }

    @Test fun `asking for a show, a series at a time`() {
        fun parts(vararg got: String) = """{"media_type":"series","tmdb_id":71,"title":"Night Ferry","request":{"requestable":true},"seasons":[${got.mapIndexed { i, g -> """{"season_number":${i + 1},"episode_count":8,"availability":"$g","air_date":"2016-01-01"}""" }.joinToString(",")}]}"""
        knowing(); further = parts("missing", "missing", "missing"); about = chapters; watching(); ask(); until("what they're known for") { bill.role != null }; repeat(20) { if (bill.role!!.title != "Night Ferry") key(right) }
        key(ok); assertNull("nothing to press until it's known what there is", panel.picked); until("its series") { panel.picked != null }; assertEquals("Request series 1", panel.picked!!.label); shot("player-known-show"); key(down); assertEquals("Request all 3", panel.picked!!.label); key(up); key(ok)
        until("asked") { said("/requests").size == 1 }; assertEquals("[1]", JSONObject(said("/requests").last().body).getJSONArray("seasons").toString())
        further = parts("available", "missing", "missing"); key(ok); until("its series") { panel.picked != null }; key(down); assertEquals("Request the other 2", panel.picked!!.label); key(ok); until("asked") { said("/requests").size == 2 }; assertEquals("[2,3]", JSONObject(said("/requests").last().body).getJSONArray("seasons").toString())
        taken = 429; further = parts("available", "available", "missing"); key(ok); until("its series") { panel.picked != null }; assertEquals("Request series 3", panel.picked!!.label); key(ok); until("why not") { "request limit" in told }
    }

    @Test fun `asking is up to Silo, and TMDB may have nothing to say`() {
        knowing(); Hub.prefs.edit().putBoolean("wish.on.p1", false).commit(); numbered = ""; about = chapters; watching(); ask(); until("what they're known for") { bill.role != null }; assertEquals("found by its other number", 1, said("/find/nm0000501").size)
        key(right); key(ok); assertEquals("lack", panel.kind); assertNull(panel.picked); rest(); shot("player-known-cannot"); assertEquals(0, said("/requests/detail/movie/31").size); key(back)
        // A key that has stopped working, on another day.
        key(back, 2); File(RuntimeEnvironment.getApplication().cacheDir, "known").deleteRecursively(); tmdbSays = 401; ask(); until("what's here") { bill.role != null }; assertEquals(listOf("Snow at Christmas*", "Tides+", "Harbour Lights+", "The Long Road to the Very Edge of the World+"), along(4)); rest(); shot("player-known-only-here")
        // Nor do they wait for it for ever, and what it says in the end is there the next time.
        key(back, 2); tmdbSays = 200; tmdbTakes = 4_600; ask(); until("what's here") { bill.role != null }; assertEquals("Snow at Christmas", bill.role!!.title); until("heard, all the same") { File(RuntimeEnvironment.getApplication().cacheDir, "known").list().orEmpty().any { !it.endsWith(".part") } }
        key(back, 2); ask(); until("at once") { bill.role != null }; assertEquals("The Lantern", bill.role!!.title)
        key(back, 2); silent = true; ask(); rest(); assertNull(bill.role); shot("player-known-silent"); key(ok); assertFalse(panel.open)
    }

    @Test fun `a child sees only what's here, and TMDB isn't asked`() {
        knowing(); about = chapters; c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Profile("p1", "Nell", false, "\uD83E\uDD8A", child = true), false)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; p.picture(); looper.idleFor(Duration.ofMillis(400)); ask(); until("what they're in") { bill.film != null }; assertNull(bill.role); assertEquals("Snow at Christmas", bill.film!!.title); assertEquals(0, calls.count { it.path.startsWith("/3/") })
    }

    @Test fun `nobody known, nobody answering`() {
        about = chapters; silent = true; watching(); key(up, 2); assertTrue(bill.open); until("tried") { said("/catalog/items/show").isNotEmpty() }; rest(); shot("player-cast-none"); assertNull(bill.face); key(ok); assertTrue(bill.open); assertNull(bill.who)
        silent = false; key(back); key(up); until("tried again") { strip.above == "Cast" }; key(up); key(right); key(ok); until("said") { said("/catalog").size == 1 }; rest(); assertNull("nothing else", bill.film); shot("player-cast-nothing-else"); key(ok); assertFalse(panel.open)
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); assertFalse("they want the film", bill.open); assertNotNull(controls.target)
    }

    @Test fun `a film nobody has written the cast of doesn't offer it`() {
        about = chapters; billed = emptyList(); watching(); key(up); until("asked") { said("/catalog/items/show").isNotEmpty() }; rest(); assertEquals("", strip.above); key(up); assertTrue(strip.open); assertFalse(bill.open)
        key(down, 2); repeat(9) { assertTrue(panel.picked!!.id != "cast"); key(down) }
    }

    /** The row as it stands, from wherever they are to the end. */
    private fun row(n: Int): List<String> = List(n) { bill.face!!.name.also { key(right) } }.also { key(left, 12) }
    /** How many stand apart from the rest. */
    private val apart get() = bill.javaClass.getDeclaredField("people").apply { isAccessible = true }.get(bill)!!.let { l -> l.javaClass.getDeclaredField("split").apply { isAccessible = true }.getInt(l) }
    private val scene get() = bill.javaClass.getDeclaredField("near").apply { isAccessible = true }.get(bill) as List<*>

    @Test fun `whoever is in the scene comes first`() {
        recognising(); about = chapters; billed = billed.mapIndexed { i, (n, c) -> n to if (i == 7) "The Owl (voice)" else c }; showing = listOf(2); watching()
        rest(3_000); assertEquals("the film first, before any of this", 0, said("/catalog/items/show").size); p.ahead = 60_000
        until("everyone studied who can be") { looper.idleFor(Duration.ofSeconds(1)); studied.size >= 6 }; assertEquals("not her with no picture, nor him who's only heard", setOf(0, 1, 2, 3, 4, 5), studied.flatten().toSet())
        until("a look or two") { looper.idleFor(Duration.ofSeconds(4)); copies >= 2 }; val before = studied.size; rest(); assertEquals("and nothing is said of them", before, studied.size)
        showing = listOf(4, 0); stopIt(); until("known before anyone asks") { scene == listOf("5", "1", "3") }; assertEquals("what's on the screen is asked about first", listOf(4, 0), studied[before])
        assertTrue("nothing in the way of the pause", controls.up && !bill.open)
        val asked = studied.size; key(up, 2); assertTrue(bill.open); assertEquals("those on the screen, then a moment ago, then the rest as they're billed", listOf("Edie Lund", "Ada Vale", "Cleo Hart", "Bo Marsh", "Dan Osei"), row(5))
        until("their pictures") { drawn(); said("/face/5.jpg").isNotEmpty() }; rest(); assertEquals("three of them, standing apart", 3, apart); shot("player-scene"); key(right, 4); rest(300); shot("player-scene-others"); key(right, 3); rest(300); shot("player-scene-far"); key(left, 3); assertEquals("and not asked all over again", asked, studied.size)
        // Somewhere else, with nobody in it.
        key(back); showing = emptyList(); stopIt2(); p.position = 700_000; rest(); key(up, 2); assertEquals("nobody left over from there", "Ada Vale", bill.face!!.name); assertEquals(emptyList<Any>(), scene); assertEquals("all one row", 0, apart)
        // The next time, everyone's known already.
        val faces = studied.size; key(back); c.pause().stop().destroy(); players.clear(); showing = listOf(3); open(); p.picture(); p.ahead = 60_000; looper.idleFor(Duration.ofSeconds(16)); until("asked who's in it") { said("/catalog/items/show").size == 2 }; rest()
        stopIt(); until("him") { scene == listOf("4") }; assertTrue("only the film's own pictures were sent", studied.drop(faces).all { it == listOf(3) })
    }
    /** And on again. */
    private fun stopIt2() { key(ok); assertTrue(p.going) }

    @Test fun `everyone's face is learnt early on, once the film can spare it`() {
        recognising(); about = chapters; watching(); looper.idleFor(Duration.ofSeconds(9)); rest(); assertEquals("not while it's still getting going", 0, said("/catalog/items/show").size)
        p.ahead = 12_000; looper.idleFor(Duration.ofSeconds(2)); until("before the first quarter of a minute is out") { studied.size >= 7 }; assertEquals(1, said("/catalog/items/show").size)
        // Someone quicker than that still hears, as each of them is learnt.
        c.pause().stop().destroy(); players.clear(); File(RuntimeEnvironment.getApplication().cacheDir, "faces").deleteRecursively(); showing = listOf(4); thinking = 60; watching(); stopIt(); key(up, 2); until("the one on the screen, first") { scene == listOf("5") && bill.face?.name == "Edie Lund" }
        shot("player-scene-sliding"); rest(400); assertEquals(1, apart); shot("player-scene-one")
        // The first on the bill is first either way, and still stands apart.
        key(back); stopIt2(); showing = listOf(0); p.position = 500_000; stopIt(); until("her") { scene == listOf("1") }; key(up, 2); assertEquals(listOf("Ada Vale", "Bo Marsh"), row(2)); assertEquals(1, apart)
    }

    @Test fun `whoever was in the scene before isn't in this one`() {
        recognising(); about = chapters; watching(); p.ahead = 60_000; until("studied") { looper.idleFor(Duration.ofSeconds(1)); studied.size >= 7 }; rest()
        // Him, then a quarter of a minute on, her.
        showing = listOf(1); p.position = 100_000; copies.let { n -> until("a look at him") { looper.idleFor(Duration.ofSeconds(1)); copies > n } }; rest(200); showing = listOf(4); p.position = 115_000
        val before = studied.size; stopIt(); until("her") { scene == listOf("5") }; rest(); assertEquals("and only her", listOf("5"), scene); assertFalse("he wasn't even asked about", listOf(1) in studied.drop(before))
        // With nobody to be seen since, he's better than nothing.
        stopIt2(); showing = emptyList(); p.position = 117_000; stopIt(); until("him") { scene == listOf("2") }
    }

    @Test fun `nothing changes places under their thumb`() {
        recognising(); about = chapters; showing = listOf(4); watching(); key(up); until("somewhere to go") { strip.above == "Cast" }; until("studied") { studied.size >= 7 }; thinking = 700
        key(up); key(right, 2); assertEquals("Cleo Hart", bill.face!!.name); until("known") { scene == listOf("5") }; assertEquals("Cleo Hart", bill.face!!.name); assertEquals("and no gap opens either", 0, apart); assertEquals("shown where they are", "Edie Lund", run { key(right, 2); bill.face!!.name }); rest(); shot("player-scene-moved")
        key(ok); until("what else") { bill.who != null }; key(back); assertEquals("Edie Lund", bill.face!!.name); key(back); key(up, 2); assertEquals("first the next time", "Edie Lund", bill.face!!.name); assertEquals("Edie Lund", row(2)[0]); assertTrue(p.going)
    }

    @Test fun `a film the TV won't copy, and a matcher that isn't there`() {
        // Silo's own little pictures: the one at 220 seconds has the same behind it as the fifth of them.
        recognising(); copying = false; about = chapters; watching(); p.ahead = 60_000; looper.idleFor(Duration.ofSeconds(16)); until("studied") { studied.size >= 7 }; until("the list") { said("/trickplay").isNotEmpty() }; rest()
        repeat(15) { looper.idleFor(Duration.ofSeconds(4)); Thread.sleep(15) }; rest(); assertTrue("it gives up trying, after $copies", copies in 3..4); p.position = 224_000; stopIt(); until("them, all the same") { scene == listOf("5") }
        // Then nobody's there. Everything else is as it always was, and they're left alone.
        stopIt2(); matcher = 503; p.position = 900_000; stopIt(); rest(); val tried = said("/predict").size; key(up, 2); assertEquals("Ada Vale", bill.face!!.name); assertEquals(emptyList<Any>(), scene); key(right); key(left); rest(); assertEquals("once is enough", tried, said("/predict").size)
        key(ok); until("what they're in") { bill.film != null }
    }

    @Test fun `another film, chosen soon after leaving one, or long after`() {
        val other = card.copy(id = "n", title = "Another", target = "e5")
        for (minutes in listOf(0L, 7L)) {
            open(); p.picture(); p.position = 300_000; rest(); c.pause().stop(); assertFalse(a.isFinishing); looper.idleFor(Duration.ofMinutes(minutes)); rest()
            val were = players.size; val asked = said("/playback/start").size; val i = Hub.silo.player.open(other, Hub.silo.profile!!, false)
            // In the order Android does it.
            c.start().newIntent(i).resume(); until("the one they chose") { players.size > were && p.played.isNotEmpty() }; rest()
            assertFalse("after $minutes minutes", a.isFinishing); assertTrue(controls.line, "episode 5" in controls.line); assertEquals("only that one was asked for", asked + 1, said("/playback/start").size)
            assertTrue(said("/watch/e5").isNotEmpty()); c.pause().stop().destroy(); players.clear(); calls.clear()
        }
    }

    @Test fun `nobody is looked for unless it's been set up`() {
        recognising(); Hub.prefs.edit().remove("faces.url").commit(); about = chapters; watching(); p.ahead = 60_000; looper.idleFor(Duration.ofSeconds(40)); rest(); stopIt(); rest(); key(up, 2); until("the cast") { bill.face != null }; rest()
        assertEquals(0, copies); assertEquals(0, said("/predict").size); assertEquals(1, said("/catalog/items/show").size)
        // Nor in a cartoon, where they're only heard. Nothing's so much as copied.
        c.pause().stop().destroy(); recognising(); kinds = """["Family","Animation"]"""; players.clear(); open(); p.picture(); p.ahead = 60_000; looper.idleFor(Duration.ofSeconds(16)); until("asked") { said("/catalog/items/show").size == 2 }; looper.idleFor(Duration.ofSeconds(30)); stopIt(); rest(); assertEquals(0, copies); assertEquals(0, said("/predict").size)
        key(up, 2); assertEquals("they're still who's in it", "Ada Vale", bill.face!!.name); rest(); assertEquals(0, copies); assertEquals(0, said("/predict").size)
    }

    @Test fun `a child's cast`() {
        about = chapters
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Profile("p1", "Nell", false, "\uD83E\uDD8A", child = true), false)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; p.picture(); looper.idleFor(Duration.ofMillis(400)); key(up, 2)
        until("their faces") { drawn(); said("/face/1.jpg").isNotEmpty() }; rest(); shot("player-child-cast"); key(ok); until("what they're in") { bill.film != null }; until("a picture") { drawn(); said("/still/5.jpg").isNotEmpty() }; rest(); shot("player-child-cast-films")
    }

    @Test fun `a child's chapters`() {
        about = chapters
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Profile("p1", "Nell", false, "\uD83E\uDD8A", child = true), false)).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; shot("player-child-opening"); p.picture(); looper.idleFor(Duration.ofMillis(400)); key(ok); shot("player-child"); key(down); shot("player-child-menu"); key(back)
        key(up); until("the pictures") { drawn(); said("/still/0.jpg").isNotEmpty() }; rest(); shot("player-child-chapters"); assertTrue(Kit.young)
    }

    @Test fun `skip the intro`() {
        about = ""","intro":{"start_seconds":100,"end_seconds":160},"recap":{"start_seconds":70,"end_seconds":98}"""; watching(); assertEquals("", controls.leap)
        p.position = 72_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals("Skip recap", controls.leap)
        p.position = 101_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals("Skip intro", controls.leap); assertEquals(111.0, controls.leapEnds, 1.0); shot("player-intro")
        p.position = 113_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals("OK is for pausing again", "", controls.leap)
        key(right); looper.idleFor(Duration.ofSeconds(1)); assertEquals("they're looking for the end of it", "Skip intro", controls.leap)
        key(ok); assertEquals(160_000L, p.sought.last()); assertTrue(p.going); looper.idleFor(Duration.ofSeconds(1)); assertEquals("", controls.leap)
        p.position = 101_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals("Skip intro", controls.leap); key(back); looper.idleFor(Duration.ofSeconds(1)); assertEquals("they want to see it", "", controls.leap); assertFalse(a.isFinishing)
    }

    @Test fun `skipped by itself for those who've told Silo so, once`() {
        intro = "always"; about = ""","intro":{"start_seconds":100,"end_seconds":160}"""; watching(); until("asked") { tastes().skips.intro == "always" }
        p.position = 101_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals(listOf(160_000L), p.sought)
        p.position = 101_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals("they went back for it", 1, p.sought.size); assertEquals("Skip intro", controls.leap)
    }

    @Test fun `a press goes as far as they've told Silo they like`() {
        watching(); p.position = 600_000; key(right); assertEquals("ten seconds, until they say", 610.0, controls.target!!, 1.0); key(left, 2); assertEquals(590.0, controls.target!!, 1.0); c.pause().stop().destroy(); players.clear()
        likes = mapOf("player.video_skip_back_seconds" to 5, "player.video_skip_forward_seconds" to 30); about = chapters; watching(); until("asked") { tastes().on == 30.0 }
        p.position = 600_000; key(right); assertEquals(630.0, controls.target!!, 1.0); key(right); assertEquals(660.0, controls.target!!, 1.0); key(left); assertEquals(655.0, controls.target!!, 1.0)
        looper.idleFor(Duration.ofSeconds(1)); assertEquals("that's where it goes", 655_000L, p.sought.last())
        // The pictures along the bottom are as far apart as the presses are.
        until("the film round there") { controls.target = 655.0; drawn(); glimpse(655.0) != null }; shot("player-skip-far"); controls.target = 655.0
        // Held down, it's as it always was, and doesn't run away with them.
        val t = android.os.SystemClock.uptimeMillis(); repeat(6) { a.dispatchKeyEvent(KeyEvent(t, t + it * 50L, KeyEvent.ACTION_DOWN, right, it)) }; assertEquals(655.0 + 30 + 5 * 10, controls.target!!, 1.0); a.dispatchKeyEvent(KeyEvent(t, t + 400, KeyEvent.ACTION_UP, right, 0))
    }

    @Test fun `the next episode comes up when they've said, and waits for them if they like`() {
        likes = mapOf("playback.next_up_prompt_seconds" to 45, "playback.auto_play_next" to false); watching(); until("asked") { !tastes().goesOn }; until("known") { follows() }
        p.position = 1_420_000; looper.idleFor(Duration.ofSeconds(1)); assertNull("whatever the credits say", controls.next)
        p.position = 1_456_000; looper.idleFor(Duration.ofSeconds(1)); assertEquals("The Next One", controls.next!!.name); assertEquals("nothing's counting down", -1, controls.nextIn); until("its picture") { drawn(); controls.ahead() != null }; shot("player-next-waits")
        p.position = 1_500_000; p.become(Player.STATE_ENDED); assertTrue("it doesn't go on by itself", a.isFinishing); assertEquals(1, players.size)
    }

    @Test fun `OK still plays the next one for somebody who likes to be asked`() {
        likes = mapOf("playback.auto_play_next" to false); watching(); until("asked") { !tastes().goesOn }; until("known") { follows() }
        p.position = 1_410_000; looper.idleFor(Duration.ofSeconds(1)); assertNotNull("as the credits begin", controls.next); key(ok); until("the next one") { players.size == 2 && p.played.isNotEmpty() }; assertTrue(said("/watch/e5").isNotEmpty())
    }

    @Test fun `nobody is offered another who'd rather not be, unless they shuffle`() {
        likes = mapOf("playback.next_up_enabled" to false); watching(); until("asked") { !tastes().offers }; until("known") { follows() }
        p.position = 1_480_000; looper.idleFor(Duration.ofSeconds(1)); assertNull(controls.next); assertEquals("it's still there to be found", "The Next One", menuNote("next")); key(back)
        p.position = 1_500_000; p.become(Player.STATE_ENDED); assertTrue(a.isFinishing); assertEquals(1, players.size); c.pause().stop().destroy(); players.clear()
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card.copy(meta = ""), Hub.silo.profile!!, false, mix = Mix("series", "show"))).setup()
        until("something to play") { players.isNotEmpty() && p.played.isNotEmpty() }; p.picture(); until("asked") { !tastes().offers }; until("which is next") { follows() }
        p.position = 1_410_000; until("offered") { looper.idleFor(Duration.ofMillis(300)); controls.next != null }; assertTrue(controls.nextIn > 0); p.position = 1_500_000; p.become(Player.STATE_ENDED); until("another") { players.size == 2 && p.played.isNotEmpty() }
    }

    @Test fun `an episode they haven't begun is out of focus, for those who like it so`() {
        fun colours(b: Bitmap) = b.copy(Bitmap.Config.ARGB_8888, false).let { s -> (1 until s.width).maxOf { x -> kotlin.math.abs((s.getPixel(x, s.height / 2) and 255) - (s.getPixel(x - 1, s.height / 2) and 255)) } }
        fun next() { until("known") { follows() }; p.position = 1_410_000; until("offered") { looper.idleFor(Duration.ofMillis(300)); controls.next != null }; until("its picture") { drawn(); controls.ahead() != null } }
        watching(); next(); val sharp = colours(controls.ahead()!!); c.pause().stop().destroy(); players.clear()
        likes = mapOf("catalog.hide_unwatched_episode_images" to true); watching(); until("asked") { tastes().veils }; next(); val soft = colours(controls.ahead()!!); shot("player-next-veiled")
        assertTrue("$soft is no softer than $sharp", soft < sharp / 2 && soft < 20)
    }

    @Test fun `an older Silo says as much as it can`() {
        unheard = listOf("next_up_enabled", "hide_unwatched"); likes = mapOf("player.video_skip_forward_seconds" to 60); intro = "always"; watching()
        until("asked") { tastes().on == 60.0 }; assertEquals("always", tastes().skips.intro); assertTrue(tastes().offers)
    }

    @Test fun `another version, from the same place`() {
        versions = """,{"file_id":"43","edition_raw":"Extended","resolution":"2160p","hdr":true,"audio_tracks":[]}"""
        watching(); p.position = 400_000; assertEquals("1080p", note("version")); key(down); choose("version"); shot("player-versions"); choose("43")
        until("the other one") { players.size == 2 && p.played.isNotEmpty() }
        JSONObject(said("/playback/start").last().body).let { assertEquals(400.0, it.getDouble("start_position"), 1.0); assertEquals("43", it.getString("file_id")) }
        until("the first is over") { said("/playback/s1", "DELETE").size == 1 }
    }

    @Test fun `stopping for the night`() {
        watching(); assertEquals("Off", note("sleep")); key(down); choose("sleep"); shot("player-sleep"); choose("15"); assertEquals("15 min left", note("sleep"))
        looper.idleFor(Duration.ofMinutes(14)); assertTrue(p.going); looper.idleFor(Duration.ofMinutes(2)); assertFalse(p.going); assertFalse(a.isFinishing)
        assertEquals("the TV may rest", 0, a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); assertEquals("Off", note("sleep"))
        assertTrue("still said", controls.up); key(ok); assertTrue(p.going); until("known") { said("/episodes").isNotEmpty() }; key(down); choose("sleep"); choose("-1"); looper.idleFor(Duration.ofSeconds(1)); p.become(Player.STATE_ENDED); assertTrue("not on to the next", a.isFinishing)
    }

    @Test fun `it goes back a little to remind them, but not after a hiccup`() {
        timeline = """"player_start_seconds":600.0,"timeline_offset_seconds":0,"can_seek_anywhere":true"""; watching(); assertEquals(595_000L, p.played.single().second)
        progress = 404; until("asked afresh") { p.played.size == 2 }; assertEquals(600_000L, p.played.last().second)
    }

    @Test fun `gone before Silo answered`() {
        slow = 700
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)).setup()
        key(back); c.pause().stop()
        until("the film nobody is watching is stopped") { said("/playback/s1", "DELETE").isNotEmpty() }
        assertFalse("and nowhere is said, so where they were stands", JSONObject(said("/playback/s1", "DELETE").single().body).has("position"))
        assertNotNull(Hub.silo.profile)
    }

    @Test fun `gone altogether before Silo answered`() {
        slow = 700
        c = Robolectric.buildActivity(PlayerActivity::class.java, Hub.silo.player.open(card, Hub.silo.profile!!, false)).setup()
        key(back); c.pause().stop().destroy()
        until("still stopped") { said("/playback/s1", "DELETE").isNotEmpty() }
    }

    private companion object { const val TMDB = "0123456789abcdef0123456789abcdef" }
}
