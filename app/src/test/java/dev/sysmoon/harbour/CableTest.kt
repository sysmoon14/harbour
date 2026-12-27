package dev.sysmoon.harbour

import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.sysmoon.harbour.play.Overture
import dev.sysmoon.harbour.play.PlayerActivity
import dev.sysmoon.harbour.play.Talents
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.time.Duration
import java.util.Base64

/** The real player and real Dolby sound, on a box that can only hand it on by HDMI, as HDMI goes and comes back. Which sound it picks is real too. There's nothing here to play it on, so it never begins. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class CableTest {
    private val app: android.content.Context = RuntimeEnvironment.getApplication()
    private val film = ByteArray(SILENCE.size * 2_000) { SILENCE[it % SILENCE.size] }
    private val silo = StandIn { Answer(200, file = film) }
    private var player: ExoPlayer? = null

    private fun plug(on: Boolean) {
        if (on) for (shape in listOf(AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.CHANNEL_OUT_5POINT1, AudioFormat.CHANNEL_OUT_7POINT1_SURROUND))
            ShadowAudioTrack.addDirectPlaybackSupport(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_E_AC3).setSampleRate(48_000).setChannelMask(shape).build(), Talents.FILM.audioAttributesV21.audioAttributes)
        else ShadowAudioTrack.clearDirectPlaybackSupportedFormats()
        @Suppress("DEPRECATION") app.sendStickyBroadcast(Intent(AudioManager.ACTION_HDMI_AUDIO_PLUG).putExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, if (on) 1 else 0))
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(300) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("Never happened: $what. ${player?.playerError}", player?.playerError)
    }

    @After fun stop() { player?.release(); silo.close() }

    /** Media3 asks a TV what it can hand on, where it would take a phone's word for it. */
    @Before fun start() { shadowOf(app.getSystemService(UiModeManager::class.java)).currentModeType = Configuration.UI_MODE_TYPE_TELEVISION }

    @Test fun `sound that goes with HDMI comes back with it`() {
        plug(true)
        val p = PlayerActivity.make(app, PlayerActivity.Picker(app), Overture(app) {}).also { player = it }
        fun heard() = p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
        p.setMediaItem(MediaItem.fromUri(silo.url + "/film"))
        p.prepare()
        until("the sound") { heard() }
        plug(false)
        // Whatever has it look at the tracks again. On the TV it was the sound's own way out closing.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredAudioLanguage("en").build()
        until("nowhere to send it") { !heard() }
        assertTrue("and nothing said to be wrong", p.playerError == null)
        plug(true)
        until("the sound again") { heard() }
    }

    @Test fun `sound that's left out while HDMI is away never goes wrong, and is there when it's wanted`() {
        plug(true)
        val picker = PlayerActivity.Picker(app)
        val p = PlayerActivity.make(app, picker, Overture(app) {}).also { player = it }
        fun heard() = p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
        picker.hush(true)
        p.setMediaItem(MediaItem.fromUri(silo.url + "/film"))
        p.prepare()
        until("knowing what's in it") { !p.currentTracks.isEmpty }
        assertFalse(heard())
        plug(false); plug(true)
        picker.hush(false)
        until("the sound") { heard() }
        assertTrue(p.playerError == null)
    }

    @Test fun `silence goes out first, by the same way as the film's sound`() {
        plug(true)
        val written = java.util.concurrent.CopyOnWriteArrayList<Pair<Any, ByteArray>>()
        val hear = ShadowAudioTrack.OnAudioDataWrittenListener { track, data, _ -> written += track to data }
        ShadowAudioTrack.addAudioDataListener(hear)
        ShadowAudioTrack.addAllowedNonPcmEncoding(AudioFormat.ENCODING_E_AC3)
        try {
            val quiet = app.assets.open("hush/6.eac3").use { it.readBytes() }
            val o = Overture(app) {}.apply { lasting(1_000); ask() }
            val p = PlayerActivity.make(app, PlayerActivity.Picker(app), o).also { player = it }
            p.setMediaItem(MediaItem.fromUri(silo.url + "/film")); p.playWhenReady = true; p.prepare()
            until("some of the film's own") { written.sumOf { it.second.size } > 32 * quiet.size + SILENCE.size }
            val all = written.fold(ByteArray(0)) { a, b -> a + b.second }
            for (i in 0 until 32) org.junit.Assert.assertArrayEquals("piece $i", quiet, all.copyOfRange(i * quiet.size, (i + 1) * quiet.size))
            org.junit.Assert.assertArrayEquals("then the film", SILENCE, all.copyOfRange(32 * quiet.size, 32 * quiet.size + SILENCE.size))
            org.junit.Assert.assertEquals("without a break", 1, written.map { it.first }.distinct().size)
            assertTrue(o.able); assertTrue("${p.playerError}", p.playerError == null)
        } finally { ShadowAudioTrack.removeAudioDataListener(hear); ShadowAudioTrack.clearAllowedNonPcmEncodings() }
    }

    private companion object {
        /** A thirtieth of a second of nothing, in Dolby Digital Plus 5.1. */
        val SILENCE: ByteArray = Base64.getDecoder().decode("C3cAvz+HwAAgAAAAAgAAAAOwHwAEBAQBAQEAQEBAEBAQBAQEGPnz58+fPnz58+ff86vnz58+fPnz58f86vnz58+fPnz58f86vnz58+fPnz58f86vnz58+fPnz58f86vnz58+fPnz58f86gAAADa1rWta18AAAbWta1rXwAABta1rWtfAAAG1rWta1r4AAA2ta1rWvgAADAAAABta1rWta+AAANrWta1r4AAA2ta1rWvgAADa1rWta18AAAbWta1rXwAABgAAAA2ta1rWtfAAAG1rWta18AAAbWta1rXwAABta1rWta+AAANrWta1r4AAAwAAAAbWta1rWvgAADa1rWta+AAANrWta1r4AAA2ta1rWtfAAAG1rWta18AAAYAAAANrWta1rXwAABta1rWtfAAAG1rWta18AAAbWta1rWvgAADa1rWta+AAAMAAAAG1rWta1r4AAA2ta1rWvgAADa1rWta+AAANrWta1rXwAABta1rWtfAAAGAAAAAAAGiS")
    }
}
