package dev.sysmoon.harbour

import android.media.AudioManager
import android.os.Looper
import dev.sysmoon.harbour.core.Music
import dev.sysmoon.harbour.link.MusicLink
import dev.sysmoon.harbour.music.Stereo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The whole of the music but its screens, against Music Assistant itself, when MUSIC says where one is. It needs somebody called MUSIC_USER, and speakers called Hall Tablet and Bedroom Portal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class RealMusicLinkTest {
    private val at = System.getenv("MUSIC").orEmpty()
    private val looper = shadowOf(Looper.getMainLooper())
    private val music get() = Hub.music
    private val said = ArrayList<String>()

    @Before fun begin() {
        assumeTrue(at.isNotEmpty())
        Later.start(looper)
        Stereo.loudspeaker = ::Loudspeaker
        Stereo.PORT = 8927
        Hub.onMurmur = { said += it }
        Hub.prefs.edit().putString("music.key", KEY).commit()
        val t = Thread { music.join("$at:8095", "", System.getenv("MUSIC_USER")!!, System.getenv("MUSIC_PASSWORD")!!, "") }.apply { start() }
        music.wake(); t.join(10_000)
        until("connected") { music.up && music.me != null && music.stereo.ready }
    }

    @After fun end() { if (at.isEmpty()) return; music.stop(); wait(300); music.sleep(); wait(1_500); Hub.prefs.edit().remove("music.voices").remove("music.url").commit(); music.restart(); Hub.onMurmur = null }

    /** The TV's clock here goes along with the real one. */
    private fun wait(ms: Int) { val end = System.nanoTime() + ms * 1_000_000L; while (System.nanoTime() < end) { Thread.sleep(10); looper.idleFor(Duration.ofMillis(10)) } }
    private fun until(what: String, ms: Int = 12_000, ok: () -> Boolean): Long { val from = System.nanoTime(); while (System.nanoTime() - from < ms * 1_000_000L) { if (ok()) return (System.nanoTime() - from) / 1_000_000; wait(10) }; throw AssertionError("$what: ${music.here()} $said") }
    private fun choice(name: String) = music.choices(music.here()!!.lead).first { it.speaker.name == name }
    private fun tune(name: String) = Hub.cards(Hub.MUSIC).first { it.title == name }.let { music.tune(it)!! }

    @Test fun `it plays, skips, pauses and carries on`() {
        until("rows") { Hub.cards(Hub.MUSIC).any { it.title == "Sunday Morning" } }
        assertTrue(Hub.shelves[Hub.MUSIC].map { it.title }.toString(), Hub.shelves[Hub.MUSIC].map { it.title }.containsAll(listOf("Playlists", "Albums")))
        music.play(tune("Sunday Morning"))
        assertTrue("said at once", music.here()!!.starting); assertEquals("Starting\u2026", music.here()!!.line)
        val known = until("known") { !music.here()!!.starting && music.here()!!.on }
        val heard = until("heard") { Loudspeaker.sounding }
        println("known after $known ms, heard ${heard} ms later")
        val s = music.here()!!
        assertEquals("Sunday Morning", s.song.list); assertEquals(listOf(music.me), s.rooms); assertTrue(s.toString(), s.where.isNotEmpty())
        until("songs") { music.coming(s).size > 1 }; val coming = music.coming(s)
        assertEquals(s.song.id, coming[0].id)
        music.next()
        assertEquals("its name at once", coming[1].title, music.here()!!.song.title); wait(180); assertFalse("quiet at once", Loudspeaker.sounding)
        println("next after ${until("heard again") { Loudspeaker.sounding }} ms"); wait(1_500)
        assertEquals(coming[1].title, music.here()!!.song.title); assertTrue(Loudspeaker.sounding)
        music.toggle(); assertFalse(music.here()!!.on); wait(250); assertFalse(Loudspeaker.sounding); wait(5_000)
        assertFalse("${music.here()}", music.here()!!.on); assertEquals("Paused", music.here()!!.line)
        val place = music.here()!!.place()
        music.toggle(); assertTrue(music.here()!!.on); println("on again after ${until("on again") { Loudspeaker.sounding }} ms"); wait(4_500)
        assertTrue(music.here()!!.on); assertTrue("$place ${music.here()!!.place()}", music.here()!!.place() - place in 2.0..6.5)
        music.stop(); assertNull(music.here()?.takeIf { it.on }); wait(500); assertFalse(Loudspeaker.sounding); assertNull(music.here())
        assertTrue("$said", said.isEmpty())
    }

    @Test fun `it joins the other rooms, and leaves them playing when a film comes on`() {
        until("rows") { Hub.cards(Hub.MUSIC).any { it.title == "Kitchen Dancing" } }
        music.play(tune("Kitchen Dancing")); until("heard") { Loudspeaker.sounding }
        val lead = music.here()!!.lead
        until("speakers") { music.choices(lead).any { it.speaker.name == "Hall Tablet" } }
        assertEquals(Music.Fit.HERE, music.choices(lead)[0].fit)
        music.flip(lead, choice("Hall Tablet")); assertTrue("ticked at once", choice("Hall Tablet").on)
        until("both") { music.here()!!.rooms.size == 2 }; wait(1_000)
        assertTrue("it goes on here", Loudspeaker.sounding)
        music.louder(choice("Hall Tablet"), 5); val v = choice("Hall Tablet").speaker.volume; wait(1_500); assertEquals(v, choice("Hall Tablet").speaker.volume)
        // A film has the sound.
        music.make("Sintel")
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)).lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals("Paused for Sintel", music.here()!!.line); assertTrue("$said", said.last().startsWith("Your music is paused here. The hall carries on"))
        wait(300); assertFalse(Loudspeaker.sounding); wait(2_500)
        assertEquals("Paused for Sintel", music.here()!!.line)
        val there = music.speakers.first { it.name == "Hall Tablet" }.id
        assertTrue("${music.on(there)}", music.on(there)!!.on)
        music.toggle(); until("back") { Loudspeaker.sounding }; wait(800)
        assertEquals("with the others", 2, music.here()!!.rooms.size)
        // Only this one stops.
        music.stop(); wait(1_500); assertNull(music.here()); assertTrue(music.on(there)!!.on); assertEquals(there, music.house()!!.lead)
        music.stop(music.house()); wait(800)
    }

    @Test fun `alone, it is paused for a film, and only starts again when asked`() {
        until("rows") { Hub.cards(Hub.MUSIC).any { it.title == "Quiet Harbour" } }
        music.play(tune("Quiet Harbour")); until("heard") { Loudspeaker.sounding }; wait(800)
        music.make("BBC One")
        val focus = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)).lastAudioFocusRequest.listener
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT); wait(200); assertFalse(Loudspeaker.levels.last() > 0); assertTrue("a doorbell doesn't pause it", music.here()!!.on)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN); wait(200); assertTrue(Loudspeaker.sounding)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS); wait(3_000)
        assertFalse(Loudspeaker.sounding); assertEquals("Paused for BBC One", music.here()!!.line); assertEquals("Your music is paused here", said.last())
        music.toggle(); until("back") { Loudspeaker.sounding }; assertTrue(music.here()!!.on)
        assertNull(music.here()!!.why)
    }

    /** Two people on one profile, each with a Spotify only they can see, or something pretending to be it: MUSIC_ALSO is the other one, with [also] before their lists' names. */
    @Test fun `two people on one profile each play from their own, and what's inside things can be played`() {
        val also = System.getenv("MUSIC_ALSO").orEmpty(); assumeTrue(also.isNotEmpty())
        val t = Thread { music.join("$at:8095", "", also, System.getenv("MUSIC_ALSO_PASSWORD")!!, "") }.apply { start() }; t.join(10_000)
        val one = System.getenv("MUSIC_USER")!!.replaceFirstChar { it.uppercase() }; val two = also.replaceFirstChar { it.uppercase() }
        until("both") { Hub.shelves[Hub.MUSIC].map { it.title }.containsAll(listOf("$one's playlists", "$two's playlists", "$one's albums", "$two's albums")) }
        fun row(title: String) = Hub.shelves[Hub.MUSIC].first { it.title == title }.cards.map { music.tune(it)!! }
        fun lists(who: String) = row("$who's playlists").filter { it.from == "spotify" }
        println(Hub.shelves[Hub.MUSIC].joinToString("\n") { r -> "${r.title}: ${r.cards.map { it.title }}" })
        assertTrue("nobody has the other's", lists(one).isNotEmpty() && lists(two).isNotEmpty() && lists(one).map { it.uri }.intersect(lists(two).map { it.uri }.toSet()).isEmpty()); assertEquals("", music.trouble)
        // What the server says is on, and from whose account.
        fun account(): Pair<String, String> { var got: org.json.JSONArray? = null; Thread { got = org.json.JSONArray(ask("player_queues/all")) }.start(); until("queues") { got != null }
            return (0 until got!!.length()).map { got!!.getJSONObject(it) }.first { it.getString("queue_id") == music.me }.getJSONObject("current_item").let { it.getJSONObject("streamdetails").getString("provider") to it.getString("name") } }
        fun played() { until("on") { music.here()?.let { it.on && !it.starting } == true && Loudspeaker.sounding }; wait(300) }
        music.play(lists(one)[0]); played(); val his = account().first
        music.play(lists(two)[0]); played(); val hers = account().first
        println("$his $hers"); assertTrue("from different accounts", his != hers && his.startsWith("spotify") && hers.startsWith("spotify"))
        // An album: its songs, and one of them, from either account.
        val album = row("$one's albums").first { it.from == "spotify" }
        var songs: List<dev.sysmoon.harbour.core.Tune>? = null; music.inside(album) { l, wrong -> songs = l?.songs; assertNull(wrong) }; until("songs") { songs != null }; assertTrue("${songs!!.size}", songs!!.size > 3)
        val picks = music.picks(album); assertEquals(listOf("$one's Spotify", "$two's Spotify"), picks.map { it.name })
        for ((i, from) in listOf(his, hers).withIndex()) {
            music.play(MusicLink.Wish(album, from = songs!![2]).by(picks[i].user)); assertEquals("said at once", songs!![2].title, music.here()!!.song.title); played()
            assertEquals(songs!![2].title, music.here()!!.song.title); assertEquals(from, account().first); assertTrue(account().second, songs!![2].title in account().second)
        }
        // Who made it, their best, and everything else of theirs.
        var full: dev.sysmoon.harbour.core.Tune? = null; music.about(album) { full = it }; until("more of it") { full != null }
        val artist = full!!.artist!!; var best: List<dev.sysmoon.harbour.core.Tune>? = null; var records: List<dev.sysmoon.harbour.core.Tune>? = null
        music.inside(artist) { l, _ -> best = l?.songs }; music.albums(artist) { records = it }; until("theirs") { best != null && records != null }
        println("${artist.title}: ${best!!.map { it.title }} ${records!!.map { "${it.title} ${it.year}" }}")
        assertTrue(best!!.isNotEmpty()); assertTrue("more than is in the library", records!!.size > 1); assertEquals(records!!.map { it.year }.sortedDescending(), records!!.map { it.year })
        music.play(MusicLink.Wish(artist, songs = best!!.drop(1)).by(picks[1].user)); played(); assertEquals(best!![1].title, music.here()!!.song.title); assertEquals(hers, account().first)
        // A playlist's songs, and one that's only just been found.
        songs = null; music.inside(lists(two)[0]) { l, _ -> songs = l?.songs }; until("list") { songs != null }; assertTrue(songs!!.isNotEmpty())
        var found: List<dev.sysmoon.harbour.core.Tune>? = null; music.find(artist.title, dev.sysmoon.harbour.core.Tune.SONGS) { l, _ -> found = l }; until("found") { found != null }; assertTrue(found.toString(), found!!.any { it.kind == "artist" && it.title == artist.title })
        // Busy in another room, so it's a question, with the other one as an answer.
        val there = music.speakers.first { it.name == "Hall Tablet" }.id
        music.stop(); wait(800); music.play(MusicLink.Wish(lists(one)[0]), there); until("in the hall") { music.on(there)?.on == true }; wait(500)
        val clash = music.clash(MusicLink.Wish(album).by(picks[0].user))!!; assertEquals("$one's Spotify in the hall", "${clash.whose} ${clash.busy.where}"); assertEquals(picks[1].user, clash.other!!.user)
        music.play(clash.wish.by(clash.other!!.user)); played(); assertEquals(hers, account().first); assertTrue("and the hall plays on", music.on(there)!!.on)
        music.stop(); wait(300); music.stop(music.house()); wait(800)
        // What was played last is known for what it is, though it comes back with only its name.
        music.wake(); music.restart(); until("again") { music.up && Hub.cards(Hub.MUSIC).isNotEmpty() }; wait(2_000)
        println("last: " + Hub.shelves[Hub.MUSIC][0].cards.map { "${it.title} (${it.source})" }); assertTrue(Hub.shelves[Hub.MUSIC][0].cards.take(2).all { it.source.endsWith("'s Spotify") })
        assertTrue("$said", said.none { "won't play" in it })
    }

    /** Needs MUSIC_ALSO as well. The songs there are a minute long, and the server takes about a second over starting one. */
    @Test fun `quick presses land on one song, what's next can be changed, and a list only one of them can see plays from the other`() {
        val also = System.getenv("MUSIC_ALSO").orEmpty(); assumeTrue(also.isNotEmpty())
        Thread { music.join("$at:8095", "", also, System.getenv("MUSIC_ALSO_PASSWORD")!!, "") }.apply { start(); join(10_000) }
        val one = System.getenv("MUSIC_USER")!!.replaceFirstChar { it.uppercase() }; val two = also.replaceFirstChar { it.uppercase() }
        until("both") { Hub.shelves[Hub.MUSIC].map { it.title }.containsAll(listOf("$two's playlists", "$one's albums")) }
        fun row(title: String) = Hub.shelves[Hub.MUSIC].first { it.title == title }.cards.map { music.tune(it)!! }.filter { it.from == "spotify" }
        fun here() = music.here()!!
        fun coming() = music.coming(here()).map { it.title }
        val album = row("$one's albums")[0]; music.play(album); until("heard") { !here().starting && Loudspeaker.sounding }; until("songs") { coming().size > 6 }; val all = coming(); println(all); wait(500)
        // Four on, a fifth of a second apart.
        for (i in 1..4) { music.next(); assertEquals(all[i], here().song.title); wait(200) }
        assertFalse(Loudspeaker.sounding); var ms = until("four on") { assertEquals(all[4], here().song.title); Loudspeaker.sounding }; println("heard ${ms} ms after the last press"); assertFalse(here().held)
        repeat(150) { wait(20); assertEquals("and it stays there", all[4], here().song.title) }; assertTrue(Loudspeaker.sounding)
        // Back three, on again while that is starting, and nothing else is heard on the way.
        repeat(3) { music.previous(); wait(150) }; assertEquals(all[1], here().song.title); wait(700); repeat(2) { music.next(); wait(150) }; assertEquals(all[3], here().song.title)
        ms = until("three on") { assertEquals(all[3], here().song.title); if (here().held) assertFalse("something they went past was heard", Loudspeaker.sounding); !here().held && Loudspeaker.sounding }; println("and $ms ms with a change of mind"); wait(1_500); assertEquals(all[3], here().song.title)
        // Changing what's next, here and there.
        fun there(): List<String> { var l: List<String>? = null; Thread { l = org.json.JSONArray(ask("player_queues/items", """{"queue_id":"${music.me}","limit":50,"offset":3}""")).let { a -> (0 until a.length()).map { a.getJSONObject(it).getJSONObject("media_item").getString("name") } } }.start(); until("items") { l != null }; return l!! }
        until("again") { coming() == there() }; val songs = { music.coming(here()) }
        music.soon(here(), songs()[3]); val soon = coming(); assertEquals(all[6], soon[1]); wait(700); assertEquals(soon, there()); assertEquals(soon, coming())
        music.move(here(), songs()[2], 1); val moved = coming(); assertEquals(soon[2], moved[3]); wait(700); assertEquals(moved, there()); assertEquals(moved, coming())
        music.last(here(), songs()[2]); val last = coming(); assertEquals(moved[2], last.last()); wait(700); assertEquals(last, there()); assertEquals(last, coming())
        music.remove(here(), songs()[2]); val out = coming(); assertEquals(last.size - 1, out.size); wait(700); assertEquals(out, there()); assertEquals(out, coming())
        music.shuffle(here()); assertTrue(here().shuffled); wait(900); assertTrue(here().shuffled); assertEquals(there(), coming()); assertEquals(out.sorted(), coming().sorted())
        music.again(here()); wait(400); assertEquals("all", here().again); music.again(here()); wait(400); assertEquals("one", here().again); music.again(here()); wait(400); assertEquals("off", here().again)
        music.clear(here()); assertEquals(1, coming().size); wait(1_500); assertTrue("${there()}", there().size <= 2); assertTrue(here().on); assertTrue(Loudspeaker.sounding); assertEquals("$said", 0, said.size)
        // Hers, and only she can see what's in it.
        val hers = row("$two's playlists")[0]; val his = music.picks(hers).first { it.name.startsWith(one) }.user
        music.play(MusicLink.Wish(hers).by(his)); until("hers from his") { !here().starting && here().on && Loudspeaker.sounding }; until("the rest") { coming().size > 5 }; println("${here().whose}: ${coming()}"); assertEquals("$one's music \u00b7 ${hers.title}", here().whose)
        val q = org.json.JSONArray(run { var got: String? = null; Thread { got = ask("player_queues/all") }.start(); until("queues") { got != null }; got!! }).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.getString("queue_id") == music.me }.getJSONObject("current_item")
        println(q.getJSONObject("streamdetails").getString("provider")); assertEquals("$said", 0, said.size)
        // Behind it there's nothing of whoever made it here, so it's the cover.
        var at: String? = null; until("behind") { at = music.behind(here().song) {}; at != null }; println("behind: $at"); assertTrue(at!!, at!!.isEmpty() || "size=0" in at!! || "imageproxy" !in at!!)
    }

    @Test fun `a song chosen from a list that's being shuffled has the rest of it in order`() {
        assumeTrue(System.getenv("MUSIC_ALSO").orEmpty().isNotEmpty())
        until("playlists") { Hub.shelves[Hub.MUSIC].any { it.title.endsWith("laylists") && it.cards.isNotEmpty() } }
        val list = Hub.shelves[Hub.MUSIC].first { it.title.endsWith("laylists") }.cards.map { music.tune(it)!! }.first { it.kind == "playlist" && it.from == "spotify" }
        var songs: List<dev.sysmoon.harbour.core.Tune>? = null; music.inside(list) { l, _ -> songs = l?.songs }; until("what's in it") { songs != null }; val all = songs!!.map { it.title }; println("${list.title}: $all")
        fun here() = music.here()!!
        fun coming() = music.here()?.let { music.ready(it.lead); music.coming(it) }.orEmpty().map { it.title }
        music.play(MusicLink.Wish(list, shuffle = true)); until("shuffled") { !here().starting && here().shuffled && Loudspeaker.sounding && coming().size > 3 }; println("shuffled: ${coming()}")
        music.play(MusicLink.Wish(list, from = songs!![2])); assertTrue(here().starting); assertEquals(all[2], here().song.title); assertTrue("not already begun", music.asked != null); wait(20); assertTrue(here().starting)
        val ms = until("from there") { assertEquals("only ever that one", all[2], here().song.title); !here().starting && Loudspeaker.sounding }; println("heard after $ms ms")
        until("in order") { coming() == all.drop(2) }; wait(1_000); assertEquals(all.drop(2), coming()); assertFalse(here().shuffled)
        // The same one again is a song of its own.
        music.play(MusicLink.Wish(list, from = songs!![2])); assertTrue(here().starting); until("again") { !here().starting && Loudspeaker.sounding }; assertTrue("${here().place()}", here().place() < 5); assertEquals(all[2], here().song.title); assertEquals("$said", 0, said.size)
    }

    private fun ask(what: String, with: String = "{}"): String = (java.net.URL("http://$at:8095/api").openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection).run {
        val key = org.json.JSONObject(Hub.prefs.getString("music.voices", "")!!).let { it.getJSONArray(it.keys().next()) }.getJSONObject(0).getString("token")
        setRequestProperty("Authorization", "Bearer $key"); setRequestProperty("Content-Type", "application/json"); doOutput = true; outputStream.use { it.write("""{"command":"$what","args":$with}""".toByteArray()) }; inputStream.use { it.readBytes().decodeToString() }
    }

    private companion object { const val KEY = "eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHg" }
}
