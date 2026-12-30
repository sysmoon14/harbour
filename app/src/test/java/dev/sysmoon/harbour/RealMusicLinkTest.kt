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
        var coming: List<dev.sysmoon.harbour.core.Song>? = null
        music.songs(s) { coming = it }; until("songs") { coming != null }
        assertEquals(s.song.id, coming!![0].id)
        music.next()
        assertEquals("its name at once", coming!![1].title, music.here()!!.song.title); wait(180); assertFalse("quiet at once", Loudspeaker.sounding)
        println("next after ${until("heard again") { Loudspeaker.sounding }} ms"); wait(1_500)
        assertEquals(coming!![1].title, music.here()!!.song.title); assertTrue(Loudspeaker.sounding)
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
        assertFalse(Loudspeaker.sounding); assertEquals("Paused for BBC One", music.here()!!.line); assertEquals("Your music is paused here.", said.last())
        music.toggle(); until("back") { Loudspeaker.sounding }; assertTrue(music.here()!!.on)
        assertNull(music.here()!!.why)
    }

    private companion object { const val KEY = "eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHg" }
}
