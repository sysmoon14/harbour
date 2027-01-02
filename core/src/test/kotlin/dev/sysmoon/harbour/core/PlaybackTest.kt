package dev.sysmoon.harbour.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTest {
    private val base = "http://silo:8080/api/v2"
    private fun JSONObject.strings(key: String) = getJSONArray(key).let { a -> List(a.length()) { a.getString(it) } }

    private fun sub(n: Int, language: String, forced: Boolean = false, deaf: Boolean = false, more: String = "") =
        """{"track_id":"file:42:subtitle:$n","combined_index":$n,"source":"embedded","codec":"subrip","language":"$language","label":"","forced":$forced,"default":false,"hearing_impaired":$deaf,"delivery":"sidecar","url":"/stream/s1/subtitles/$n.vtt?file_id=42"$more}"""

    private fun answer(delivery: String = "original_http", url: String = "/stream/s1?st=a%2Fb+c", timeline: String = """{"player_start_seconds":12.5,"timeline_offset_seconds":0,"can_seek_anywhere":true}""", subs: String = sub(0, "en"), mode: String = """"mode":"off"""") = JSONObject("""{"protocol_version":3,"outcome":"playable","session_id":"s1","playback_plan":{
        "plan_id":"plan:1","plan_attempt_key":"v3:aaaa","session_id":"s1","delivery":"$delivery","stream":{"url":"$url","protocol":"http_progressive","container":"mkv","headers":{}},"timeline":$timeline,
        "selected_tracks":{"audio":{"id":"file:42:audio:1","index":1}},"effective_recipe":{"video_codec":"hevc","audio_codec":"eac3","height":2160,"frame_rate":23.976,"audio_layout":"5.1"},
        "claims":{"video":{"dolby_vision":true,"hdr10":true},"audio":{"passthrough":true,"atmos_preserved":true}},"subtitle":{$mode,"inventory":[$subs]},"decision_reason":"validated_original_playback","source":{"duration_seconds":7200}}}""")

    private fun plan(o: JSONObject = answer()) = (Decision.of(o, base) as Decision.Play).plan

    @Test fun `a plan is read as the server meant it`() {
        val p = plan()
        assertEquals("s1", p.session); assertFalse(p.hls); assertEquals(12.5, p.start, 0.0); assertEquals(7200.0, p.length, 0.0); assertEquals(1, p.sound); assertEquals(23.976, p.rate, 0.0)
        assertEquals("as the server really says it", "$base/stream/s1?st=a%2Fb+c", Plan.address(base, "/api/v2/stream/s1?st=a%2Fb+c"))
        assertEquals("https://silo.example/tv/api/v2/stream/s1", Plan.address("https://silo.example/tv/api/v2", "/api/v2/stream/s1"))
        assertEquals("https://other.example/stream/v3/s1", Plan.address(base, "https://other.example/stream/v3/s1"))
        assertEquals("the signed part is kept to the letter", "$base/stream/s1?st=a%2Fb+c", p.url)
        assertEquals("$base/stream/s1/subtitles/0.vtt?file_id=42", p.words.single().url)
        assertEquals("2160p hevc, Dolby Vision, eac3 5.1, Atmos, untouched", p.picture)
        assertEquals(listOf("4K", "Dolby Vision", "Atmos"), p.quality(null))
        fun heard(audio: String, s: Sound? = null) = plan(answer().also { it.getJSONObject("playback_plan").run { getJSONObject("claims").put("audio", JSONObject(audio)); getJSONObject("effective_recipe").put("audio_channels", 8) } }).quality(s).last()
        val atmos = Sound(0, "truehd", 8, "en", atmos = true)
        assertEquals(listOf("Atmos", "5.1", "Commentary", "English"), listOf(atmos, Sound(1, "ac3", 6, "en"), Sound(2, "aac", 2, "en", "Commentary"), Sound(3, "aac", 0, "en")).map { it.brief })
        assertEquals("the file says so, and it's sent as it is", "Atmos", heard("""{"passthrough":true}""", s = atmos)); assertEquals("not once it has been unpacked", "7.1", heard("""{"passthrough":false}""", s = atmos)); assertEquals("7.1", heard("{}"))
        assertEquals("https://node.example/x?t=1", plan(answer(url = "https://node.example/x?t=1")).url)
        assertTrue(plan(answer(delivery = "server_remux_hls")).hls)
    }

    @Test fun `the player only goes by itself where it can`() {
        assertTrue(plan().reaches(7000.0))
        val window = plan(answer(timeline = """{"player_start_seconds":0,"timeline_offset_seconds":600,"can_seek_anywhere":false,"seek_window_start_seconds":600,"seek_window_end_seconds":900}"""))
        assertEquals(600.0, window.offset, 0.0)
        assertEquals(listOf(false, true, true, false), listOf(599.0, 600.0, 900.0, 901.0).map(window::reaches))
        assertFalse(plan(answer(timeline = """{"player_start_seconds":0,"timeline_offset_seconds":600,"can_seek_anywhere":false}""")).reaches(600.0))
    }

    @Test fun `no is an answer`() {
        val no = Decision.of(JSONObject("""{"outcome":"adaptation_unavailable","session_id":"s1","terminal":{"reason":"transcode_disabled","message":"This server doesn't convert films.","retryable":false}}"""), base) as Decision.No
        assertEquals("transcode_disabled", no.reason); assertEquals("This server doesn't convert films.", no.message)
        assertTrue(Decision.of(JSONObject("{}"), base) is Decision.No)
    }

    private var made = 0
    private fun attempt() = Attempt("attempt-1", "home-1", "7") { "id-${++made}" }

    @Test fun `asking to start`() {
        val on = attempt().start("42", null, null)
        assertEquals(listOf(3, "home-1", "42", "7", "attempt-1"), listOf("protocol_version", "installation_id", "file_id", "profile_id", "playback_attempt_id").map(on::get))
        assertFalse("Silo knows where they were", on.has("start_position")); assertFalse("and which sound they like", on.has("audio_track_index"))
        val from = attempt().start("42", 0.0, 2)
        assertEquals(0.0, from.getDouble("start_position"), 0.0); assertEquals(2, from.getInt("audio_track_index")); assertEquals("file:42:audio:2", from.getString("audio_track_id"))
    }

    @Test fun `carrying on with something seen before`() {
        fun place(had: String, parts: Int = 1) = Film.again(JSONObject("""{"playback_variants":[{"part_count":$parts}]$had}"""))
        assertEquals("Silo would start it over", 4806.0, place(""","user_data":{"played":true,"is_in_progress":true,"position_seconds":4806}""")!!, 0.0)
        assertNull("seen, and not begun again", place(""","user_data":{"played":true}"""))
        assertNull("Silo knows where", place(""","user_data":{"played":false,"position_seconds":4806}"""))
        assertNull("and which part", place(""","user_data":{"played":true,"position_seconds":4806}""", parts = 2))
        assertNull(place("")); assertNull(Film.again(JSONObject("{}")))
    }

    @Test fun `changing the sound keeps the rest, and isn't a failure`() {
        val p = plan()
        val o = checkNotNull(attempt().again(p, "track_change", 61.5, sound = 0, words = p.words[0]))
        assertEquals("track_change", o.getString("operation")); assertFalse(o.has("failure")); assertEquals(1, o.getInt("attempt_count")); assertEquals(0, o.getJSONArray("attempted_plan_keys").length())
        assertEquals("plan:1", o.getString("failed_plan_id")); assertEquals("v3:aaaa", o.getString("plan_attempt_key")); assertEquals(61.5, o.getDouble("position_seconds"), 0.0)
        assertEquals(0, o.getJSONObject("selected_tracks").getJSONObject("audio").getInt("index")); assertEquals("file:42:subtitle:0", o.getJSONObject("selected_tracks").getJSONObject("subtitle").getString("id"))
        val same = checkNotNull(attempt().again(p, "seek_reanchor", -3.0))
        assertEquals("left out, the sound is what it was", 1, same.getJSONObject("selected_tracks").getJSONObject("audio").getInt("index")); assertFalse(same.getJSONObject("selected_tracks").has("subtitle")); assertEquals(0.0, same.getDouble("position_seconds"), 0.0)
    }

    @Test fun `each failure rules out what was tried, and there is an end to it`() {
        val a = attempt()
        val counts = generateSequence { a.again(plan(), "failure_recovery", 5.0, failure = "decoder_failed", detail = "x".repeat(900)) }.take(20).toList()
        assertEquals((1..8).toList(), counts.map { it.getInt("attempt_count") })
        assertEquals(listOf("v3:aaaa"), counts.last().strings("attempted_plan_keys")); assertEquals("decoder_failed", counts[0].getJSONObject("failure").getString("classification")); assertEquals(500, counts[0].getJSONObject("failure").getString("message").length)
        assertEquals("each is its own request", 16, counts.flatMap { listOf(it.getString("replan_request_id"), it.getString("plan_attempt_id")) }.toSet().size)
    }

    @Test fun `where they are is numbered`() {
        val a = attempt()
        assertEquals(listOf(1L, 2L, 3L), listOf(a.progress(1.0, false), a.progress(-1.0, true), a.stop(9.0)).map { it.getLong("sequence") })
        assertFalse("never having started, there's nowhere to say", a.stop(null).has("position")); assertTrue(a.stop(null).getString("stop_id").isNotEmpty())
    }

    @Test fun `the server is only told what is so`() {
        val tv = Skills(listOf(Decoder("hevc", "OMX.A", listOf("main", "main 10"), listOf(153), listOf(8, 10), 3840, 2160, 60.0), Decoder("h264")), setOf("aac", "mp3"), mapOf("eac3" to 8, "ac3" to 6), Light(hdr10 = true, dolby = mapOf(8 to 6, 5 to 6)), "TV", "Maker", "11", 30, "1.0", 7)
        val body = tv.join(attempt().start("42", null, null))
        val can = body.getJSONObject("client_capabilities")
        assertEquals(listOf("hevc", "h264"), can.strings("codecs_video")); assertEquals("2160p", can.getString("max_resolution")); assertTrue(can.getBoolean("hdr"))
        val (hevc, h264) = can.getJSONArray("video_decode").let { it.getJSONObject(0) to it.getJSONObject(1) }
        assertEquals(listOf("main", "main 10"), hevc.strings("profiles")); assertEquals(3840, hevc.getInt("max_width")); assertFalse("no limit known is no limit said", h264.has("max_width") || h264.has("profiles"))
        assertEquals("[5,8]", can.getJSONObject("hdr_details").getJSONArray("dolby_vision_profiles").toString())
        val sound = can.getJSONObject("audio_passthrough")
        assertEquals(8, sound.getInt("max_channels")); assertEquals(listOf("mono", "stereo", "5.1", "5.1(side)"), sound.getJSONArray("entries").getJSONObject(1).strings("layouts"))
        val context = body.getJSONObject("client_playback_context")
        assertEquals("exact", context.getJSONObject("output").getJSONObject("display").getString("hdr_evidence"))
        val file = context.getJSONObject("deliveries").getJSONObject("original_http")
        assertTrue("subtitles in the file can be shown from it", file.getJSONObject("subtitles").getJSONArray("native_embedded").getJSONObject(0).strings("codecs").contains("hdmv_pgs_subtitle"))
        assertFalse("but not from a converted one", context.getJSONObject("deliveries").getJSONObject("hls").getJSONObject("subtitles").getBoolean("embedded_text"))
        val quiet = Skills(emptyList(), emptySet()).context().getJSONObject("output").getJSONObject("display")
        assertEquals("a screen that won't say isn't guessed at", "unknown", quiet.getString("hdr_evidence")); assertFalse(quiet.getJSONObject("hdr_types").getBoolean("hdr10"))
    }

    private fun film(more: String = "", type: String = "episode") = checkNotNull(Film.of(JSONObject("""{"content_id":"e4","type":"$type","title":"The One","series_title":"Some Show","series_id":"s","season_number":2,"episode_number":4,"year":2019,
        "versions":[{"file_id":"41","audio_tracks":[]},{"file_id":"42","credits":{"start_seconds":1300.5,"end_seconds":1400},"audio_tracks":[{"codec":"eac3","channels":6,"language":"eng","title":"","default":true},{"codec":"aac","channels":2,"language":"en","title":"Director's commentary"},{"codec":"ac3","channels":0,"language":"und","title":""}]}],
        "playback_variants":[{"default_file_id":"42"}]$more}""")))

    @Test fun `what is known about a film`() {
        val f = film()
        assertEquals("Some Show", f.title); assertEquals("Series 2, episode 4 \u00b7 The One", f.line); assertEquals("the one Silo recommends", "42", f.file); assertEquals(1300.5, f.credits, 0.0)
        assertEquals(listOf("English  \u00b7  5.1", "English  \u00b7  Stereo  \u00b7  Director's commentary", "Track 3"), f.sounds.map { it.label })
        film(""","season_names":{"2":"The Long Winter"}""").let { assertEquals("The Long Winter, episode 4 \u00b7 The One", it.line); assertEquals("numbers for everybody else", "Series 2, episode 4 \u00b7 The One", it.plain) }
        film(type = "movie").let { assertEquals("The One", it.title); assertEquals("2019", it.line) }
        assertNull(Film.of(JSONObject("""{"content_id":"x","type":"movie","title":"Gone","versions":[],"playback_variants":[]}""")))
    }

    private val all = plan(answer(subs = listOf(sub(0, "fr"), sub(1, "eng", forced = true), sub(2, "en", deaf = true), sub(3, "en"), sub(4, "de", more = ""","unplayable":true""")).joinToString(","))).words
    private fun begin(prefs: String, heard: String) = film(prefs).begin(all, heard)?.index

    @Test fun `subtitles are for sound they don't understand, and for foreign parts`() {
        fun prefs(mode: String, forced: Boolean = false, last: String = "null") = ""","effective_subtitle_mode":"$mode","effective_subtitle_language":"en","effective_show_forced_subtitles":$forced,"effective_subtitle_track_signature":$last"""
        val sdh = """{"language":"eng","forced":false,"hearing_impaired":true}"""
        assertNull("the sound is in their own language", begin(prefs("auto"), "eng")); assertNull("and always doesn't mean then", begin(prefs("always"), "en"))
        assertNull("nor does what was chosen for the show before", begin(prefs("always", last = sdh), "en"))
        assertEquals("foreign parts only", 1, begin(prefs("auto", forced = true), "en")); assertEquals(1, begin(prefs("off", forced = true), "en")); assertEquals(1, begin(prefs("always", forced = true, last = sdh), "en"))
        assertEquals(3, begin(prefs("auto"), "ja")); assertEquals(3, begin(prefs("always"), "ja"))
        assertEquals("what was last chosen for this show", 2, begin(prefs("always", last = sdh), "ja"))
        assertEquals("this episode hasn't got it", 3, begin(prefs("always", last = """{"language":"it"}"""), "ja"))
        assertNull("they've turned them off", begin(prefs("off"), "ja")); assertNull(begin(prefs("off", last = sdh), "ja")); assertEquals("but for the foreign parts", 1, begin(prefs("off", forced = true), "ja"))
        assertNull("nobody knows what the sound is, so it isn't guessed at", begin(prefs("auto"), "und")); assertNull(begin(prefs("always"), "")); assertEquals("they said, for this one", 2, begin(prefs("always", last = sdh), "und"))
        assertNull("nothing can show it", Wish(false, "de").from(all)); assertNull(Wish(true, "en").from(all))
    }

    @Test fun `with nothing set in Silo, their language is the TV's, and foreign parts come on`() {
        fun begin(heard: String, home: String) = Film.of(JSONObject("""{"content_id":"f","type":"movie","title":"T","versions":[{"file_id":"42"}],"playback_variants":[{"default_file_id":"42"}]}"""), home = home)!!.begin(all, heard)?.index
        assertEquals(1, begin("en", "en")); assertEquals(3, begin("ja", "en")); assertEquals("French, for them", 0, begin("en", "fr")); assertNull(begin("fr", "fr")); assertEquals(1, begin("", "en"))
    }

    @Test fun `what a file calls its subtitles counts for more than how it marks them`() {
        fun w(title: String, forced: Boolean, deaf: Boolean = false) = Words(title, 0, "subrip", "en", title, forced, deaf, "", "1", true, false)
        assertEquals(listOf(true, true, true, true), listOf(w("", true), w("English (Forced)", false), w("Forced", true), w("Foreign parts only", false)).map { it.parts })
        assertEquals("marked by mistake", listOf(false, false, false, false, false), listOf(w("English (Full)", true), w("English SDH", true), w("English [CC]", true), w("", true, deaf = true), w("English", false)).map { it.parts })
        assertEquals("", w("English (Full)", true).note); assertEquals("Foreign parts only", w("", true).note)
        assertNull(film(""","effective_subtitle_language":"en"""").begin(listOf(w("English (Full)", true)), "en"))
    }

    @Test fun `and so does how many lines there are`() {
        fun w(id: String, forced: Boolean) = Words(id, 0, "subrip", "en", "", forced, false, "/x", "", true, false)
        val (forced, full) = w("1", true) to w("2", false)
        assertFalse(film().mistaken(forced, listOf(forced), 40, 6000.0)); assertTrue(film().mistaken(forced, listOf(forced), 900, 6000.0))
        assertFalse("half of it is in Spanish, and there's another with everything", film().mistaken(forced, listOf(forced, full), 650, 6000.0)); assertTrue(film().mistaken(forced, listOf(forced, full), 1200, 6000.0))
        assertFalse("nobody knows how long it is", film().mistaken(forced, listOf(forced), 900, 0.0)); assertFalse(film().mistaken(full, listOf(full), 900, 6000.0))
    }

    @Test fun `more of the same, on the next episode`() {
        fun w(id: Int, title: String, deaf: Boolean = false) = Words("$id", id, "subrip", "en", title, false, deaf, "", "$id", true, false)
        val next = listOf(w(1, "English"), w(2, "English (Commentary)"), w(3, "English (SDH)", deaf = true))
        assertEquals(2, Wish.like(w(7, "English (Commentary)")).from(next)?.index); assertEquals(3, Wish.like(w(7, "Other", deaf = true)).from(next)?.index); assertEquals(1, Wish.like(w(7, "Other")).from(next)?.index); assertNull(Wish.like(null).from(next))
    }

    @Test fun `subtitles in the file are known by its own number for them`() {
        val w = plan(answer(subs = sub(0, "en", more = ""","native_selectable":true,"container_track_id":"5"""") + "," + sub(1, "en", more = ""","container_track_id":"6"""") + "," + sub(2, "en").replace(Regex(""","url":"[^"]*""""), ""))).words
        assertEquals(listOf("5", "", ""), w.map { it.track }); assertEquals(listOf(false, false, true), w.map { it.burnt })
        assertEquals("file:42:subtitle:2", plan(answer(mode = """"mode":"burn_in","track_id":"file:42:subtitle:2"""")).burnt)
    }

    @Test fun `languages, however they are spelled`() {
        assertEquals(listOf("en", "en", "en", "de", "de", "fr", "", ""), listOf("en", "eng", "en-GB", "ger", "deu", "fre", "und", "").map(Tongues::plain))
        assertTrue(Tongues.same("chi", "zh-TW")); assertFalse(Tongues.same("", ""))
        assertEquals("Portuguese (Brazil)", Tongues.name("pt-BR")); assertEquals("QXX", Tongues.name("qxx"))
    }

    @Test fun `what comes next`() {
        fun ep(n: Int, more: String = "", files: String = """[{"file_id":"$n"}]""") = """{"content_id":"e$n","season_number":2,"episode_number":$n,"title":"Part $n","files":$files$more}"""
        val season = JSONObject("""{"items":[${ep(6)},${ep(4, ""","episode_number_end":5""")},${ep(7)},${ep(5)},${ep(8, files = "[]")}]}""")
        assertEquals("that file held two of them", "e6", Following.of(season, 4)?.id); assertEquals("Series 2, episode 7 \u00b7 Part 7", Following.of(season, 6)?.line)
        val pictured = JSONObject("""{"items":[{"content_id":"a","season_number":1,"episode_number":1,"title":"","still_url":"/art/a.jpg?w=1","files":[{}]}]}""")
        Following.of(pictured, 0, "http://silo:1")!!.let { assertEquals("http://silo:1/art/a.jpg?w=1", it.picture); assertEquals("without a name its number does", "Series 1, episode 1", it.line) }
        val mix = JSONObject("""{"id":"x","current":{"content_id":"e9","title":"Nine","season_number":3,"episode_number":9,"poster_url":"/p.jpg","backdrop_url":"/b.jpg","backdrop_is_episode_still":true},"next":{"content_id":"e2","title":"Two","season_number":1,"episode_number":2,"poster_url":"/p2.jpg","poster_is_episode_still":true}}""")
        assertEquals("the shuffle began while another was on", "e9", Following.shuffled(mix, "e1")?.id); assertEquals("http://silo:1/b.jpg", Following.shuffled(mix, "e1", "http://silo:1")?.picture)
        Following.shuffled(mix, "e9", "http://silo:1")!!.let { assertEquals("e2", it.id); assertEquals("Series 1, episode 2 \u00b7 Two", it.line); assertEquals("http://silo:1/p2.jpg", it.picture) }
        Following.shuffled(mix, "e1", "", mapOf(3 to "The Long Winter"))!!.let { assertEquals("The Long Winter, episode 9", it.number) }
        Following.shuffled(JSONObject("""{"current":{"content_id":"a"},"next":{"content_id":"f1","type":"movie","title":"The Lantern","year":2021,"backdrop_url":"/b.jpg","logo_url":"/l.png"}}"""), "a", "http://silo:1")!!.let { assertTrue(it.film); assertEquals(listOf("The Lantern", "2021", "The Lantern", "http://silo:1/b.jpg", "http://silo:1/l.png"), listOf(it.title, it.number, it.name, it.picture, it.logo)) }
        assertNull("there's only the one", Following.shuffled(JSONObject("""{"current":{"content_id":"e9"},"next":{"content_id":"e9"}}"""), "e9"))
        assertNull("listed, but not here to watch", Following.of(season, 7)); assertNull(Following.of(JSONObject(), 1)); assertEquals("e4", Following.of(season, 0)?.id)
        val seasons = JSONObject("""{"items":[{"season_number":0,"is_specials":true},{"season_number":3},{"season_number":2},{"season_number":5}]}""")
        assertEquals(3, Following.season(seasons, 2)); assertEquals(5, Following.season(seasons, 3)); assertNull(Following.season(seasons, 5))
    }

    @Test fun `subtitle files`() {
        val vtt = Captions.of("\uFEFFWEBVTT\n\nSTYLE\n::cue { color: white }\n\n1\n00:01.000 --> 00:03.500 line:0\n<v Ann>Hello &amp; welcome\nback\n\n00:00:03.000 --> 00:00:04.000\n<i>Quietly</i>\n\n01:00:00.000 --> 01:00:02.000\nLate\n")
        assertEquals(3, vtt.size)
        assertEquals(listOf("Hello & welcome\nback"), vtt.at(1.0).map { it.text }); assertTrue(vtt.at(1.0)[0].high)
        assertEquals("two at once, in order", listOf("Hello & welcome\nback", "Quietly"), vtt.at(3.2).map { it.text }); assertTrue(vtt.at(3.7)[0].slanted)
        assertEquals(emptyList<Caption>(), vtt.at(4.0) + vtt.at(0.5) + vtt.at(3599.0)); assertEquals("Late", vtt.at(3601.0)[0].text)
        val srt = Captions.of("1\r\n00:00:01,000 --> 00:00:02,000\r\n{\\an8}<font color=\"#fff\">Up here</font>\r\n2\r\n00:00:02,000 --> 00:00:03,000\r\n- Down\r\n- here\r\n")
        assertEquals("a blank line left out", listOf("Up here", "- Down\n- here"), listOf(srt.at(1.5)[0].text, srt.at(2.5)[0].text)); assertTrue(srt.at(1.5)[0].high); assertFalse(srt.at(2.5)[0].high)
        assertEquals(0, Captions.of("not subtitles").size)
    }

    @Test fun `how many pictures a second a channel has is worked out from when they're due`() {
        /** [rate] of them a second for four seconds, each when [due] says, without those that go [missing]. */
        fun of(rate: Double, from: Double = 0.0, missing: Int = 0, due: (Double) -> Long = { Math.round(it) }) = Beat().also { b -> for (i in 0..(rate * 4).toInt()) if (missing == 0 || i % missing != 1) b.next(due(from + i * 1e6 / rate)) }.rate
        val made = listOf(24000 / 1001.0, 24.0, 25.0, 30000 / 1001.0, 30.0, 50.0, 60000 / 1001.0, 60.0)
        for (r in made) {
            assertEquals(r.toFloat(), of(r)); assertEquals("from the middle", r.toFloat(), of(r, 9_876_543_210.0))
            assertEquals("in ticks", r.toFloat(), of(r) { Math.round(it * .09) * 100 / 9 })
            assertEquals("to the nearest millisecond", r.toFloat(), of(r) { Math.round(it / 1_000) * 1_000 })
            assertEquals("with some gone missing", r.toFloat(), of(r, missing = 9))
        }
        assertEquals("nothing a TV would know", 0f, of(15.0)); assertEquals(0f, of(47.0))
        // Film as American television has it: each picture is up for two and then three.
        var at = 0.0; val film = Beat(); repeat(120) { i -> film.next(Math.round(at)); at += (if (i % 2 == 0) 2 else 3) * 1001e6 / 60_000 }
        assertEquals((24000 / 1001.0).toFloat(), film.rate)
        val b = Beat(); for (i in 0 until 100) b.next(i * 20_000L); assertEquals("not yet", 0f, b.rate)
        for (i in 0..200) b.next(50_000_000L + i * 40_000L); assertEquals("it has jumped to something else", 25f, b.rate)
        for (i in 0..20) b.next(70_000_000L + i * 71_000L * (1 + i % 3)); assertEquals("what's known stays", 25f, b.rate)
    }

    @Test fun `pictures the TV had no time to show don't make a channel seem slower than it is`() {
        val made = listOf(24000 / 1001.0, 24.0, 25.0, 30000 / 1001.0, 30.0, 50.0, 60000 / 1001.0, 60.0)
        /** Four seconds of [rate], each due at a time that's [as] some give it, and only those that are [shown]. */
        fun of(rate: Double, due: (Double) -> Long, shown: (Int) -> Boolean) = Beat().also { b -> for (i in 0..(rate * 4).toInt()) if (shown(i)) b.next(due(i * 1e6 / rate)) }.rate
        val ways = listOf<(Double) -> Long>({ Math.round(it) }, { Math.round(it / 1_000) * 1_000 })
        for (r in made) for (due in ways) {
            for (every in 3..90) assertEquals("one in $every left out of $r", r.toFloat(), of(r, due) { it % every != 1 })
            for (first in 1..20) assertEquals("the first $first after one, of $r", r.toFloat(), of(r, due) { it == 0 || it > first / 2 })
            for (share in 1..9) for (seed in 1..40) {
                val luck = java.util.Random(seed * 100L + share)
                assertEquals("${share * 5} in a hundred left out of $r, $seed", r.toFloat(), of(r, due) { luck.nextInt(100) >= share * 5 })
            }
        }
        // Every other one of 50 or 60 is as good as 25 or 30: a screen that suits one suits both.
        assertEquals(25f, of(50.0, ways[0]) { it % 2 == 0 }); assertEquals(30f, of(60.0, ways[0]) { it % 2 == 0 })
        // American film with some left out is still film, or it isn't known yet.
        for (seed in 1..200) {
            val luck = java.util.Random(seed.toLong()); val film = Beat(); var at = 0.0
            repeat(100) { i -> if (luck.nextInt(100) >= 8) film.next(Math.round(at)); at += (if (i % 2 == 0) 2 else 3) * 1001e6 / 60_000 }
            assertTrue("$seed: ${film.rate}", film.rate < 24.01f)
        }
    }

    @Test fun `the screen changes to a film's rate only when it needs to`() {
        val shield = listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)
        assertEquals(23.976f, Rates.best(24000 / 1001.0, 60f, shield)); assertEquals(24f, Rates.best(24.0, 60f, shield)); assertEquals(50f, Rates.best(25.0, 60f, shield)); assertEquals(59.94f, Rates.best(30000 / 1001.0, 60f, shield))
        assertNull("already right", Rates.best(30.0, 60f, shield)); assertNull("nothing suits", Rates.best(25.0, 60f, listOf(60f))); assertNull(Rates.best(0.0, 60f, shield))
        assertTrue(Rates.fits(25.0, 50f) && Rates.fits(50.0, 50f) && Rates.fits(24.0, 120f)); assertFalse(Rates.fits(50.0, 60f) || Rates.fits(60000 / 1001.0, 60f) || Rates.fits(0.0, 60f) || Rates.fits(50.0, 25f))
    }


    @Test fun `subtitles say which is which when the file does`() {
        fun note(language: String, title: String, forced: Boolean = false, deaf: Boolean = false) = Words("1", 1, "subrip", language, title, forced, deaf, "", "1", true, false).let { it.name to it.note }
        assertEquals("English" to "", note("en", "English"))
        assertEquals("English" to "With sounds described", note("eng", "English (SDH)"))
        assertEquals("said twice", "English" to "With sounds described", note("en", "SDH", deaf = true))
        assertEquals("English" to "Commentary", note("en", "English (Commentary)"))
        assertEquals("English" to "Sing-Along", note("en", "English (Sing-Along)"))
        assertEquals("Chinese" to "Mandarin Traditional", note("zh", "Chinese (Mandarin Traditional)"))
        assertEquals("in its own words", "French" to "Foreign parts only  \u00b7  Canadien", note("fre", "Fran\u00e7ais - Canadien [Forced]"))
        assertEquals("English" to "", note("en", "Full Subtitles | SRT")); assertEquals("English" to "", note("en", ""))
        assertEquals("English" to "", note("en", "Brought to you by somebody with a great deal to say for themselves"))
        assertEquals("nothing but its name", "Signs" to "", note("und", "Signs"))
        assertEquals("the country is in its name", "Portuguese (Brazil)" to "", note("pt-BR", "Portuguese (Brazilian)"))
        assertEquals("Portuguese (Brazil)" to "", note("pt-BR", "Brazilian Portuguese")); assertEquals("French (France)" to "", note("fr-FR", "Fran\u00e7ais (European)"))
        assertEquals("With sounds described", note("pt-BR", "Portuguese (Brazilian) (SDH)").second)
        assertEquals("this one isn't", "Portuguese" to "Brazilian", note("por", "Portuguese (Brazilian)"))
        assertEquals("nor is this", "Chinese (Taiwan)" to "Traditional", note("zh-TW", "Chinese (Traditional)"))
    }

    @Test fun `their own language first`() {
        fun w(i: Int, language: String, hopeless: Boolean = false) = Words("$i", i, "subrip", language, "", false, false, "", "$i", true, hopeless)
        val all = listOf(w(0, "cze"), w(1, "eng"), w(2, "fre"), w(3, "en-GB"), w(4, "en", hopeless = true))
        assertEquals(listOf(1, 3, 0, 2), Words.offered(all, "en").map { it.index })
        assertEquals(listOf(2, 0, 1, 3), Words.offered(all, "fr").map { it.index })
    }

    @Test fun `skipping about`() {
        assertEquals("a tap", 110.0, Skip.to(100.0, true, 0, 7200.0), 0.0)
        assertEquals(90.0, Skip.to(100.0, false, 0, 7200.0), 0.0)
        assertEquals("held for a while", 160.0, Skip.to(100.0, true, 90, 7200.0), 0.0)
        assertEquals("not before the start", 0.0, Skip.to(4.0, false, 0, 7200.0), 0.0)
        assertEquals("nor past the end", 7195.0, Skip.to(7190.0, true, 90, 7200.0), 0.0)
        assertEquals("and what's round it", listOf(null, 5.0, 15.0, 25.0, 35.0), Skip.round(15.0, 10.0, 7200.0, 2)); assertEquals(listOf(7180.0, 7190.0, 7200.0, null, null), Skip.round(7200.0, 10.0, 7200.0, 2))
        assertEquals("a length nobody knows", 160.0, Skip.to(100.0, true, 90, 0.0), 0.0)
        assertEquals("2:03", Skip.clock(123.9)); assertEquals("1:02:03", Skip.clock(3723.0)); assertEquals("0:00", Skip.clock(-3.0))
        assertEquals("as the credits begin", 1410.0, Skip.offer(1410.0, 1500.0), 0.0)
        assertEquals("nobody has said", 1470.0, Skip.offer(0.0, 1500.0), 0.0)
        assertEquals("that can't be right", 1470.0, Skip.offer(60.0, 1500.0), 0.0)
    }
}
