package dev.sysmoon.harbour

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.limelight.binding.audio.AndroidAudioRenderer
import com.limelight.binding.audio.SurroundRoute
import com.limelight.nvstream.jni.MoonBridge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioSystem
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/** When surround sound is worth starting again. */
class SurroundRouteTest {
    private val route = SurroundRoute()
    private var direct = true
    private fun look(at: Int, vararg hdmi: Int) = route.look(at, hdmi) { direct }

    @Test fun `sound that stays where it began is left alone`() = repeat(10) { assertFalse(look(12, 12)) }

    @Test fun `HDMI that comes back under another number is worth it, once`() {
        look(12, 12)
        assertFalse("it may be on its way somewhere else", look(15, 15))
        assertTrue(look(15, 15))
        route.restarted()
        repeat(5) { assertFalse(look(15, 15)) }
    }

    @Test fun `so is coming back to HDMI after a while on something else, whatever its number`() {
        for (back in listOf(12, 15)) {
            val r = SurroundRoute()
            val said = listOf(12 to intArrayOf(12), 2 to intArrayOf(), 2 to intArrayOf(), back to intArrayOf(back), back to intArrayOf(back)).map { (at, hdmi) -> r.look(at, hdmi) { true } }
            assertEquals(listOf(false, false, false, false, true), said)
        }
    }

    @Test fun `and sound that began while there was no HDMI`() {
        look(2)
        look(15, 15)
        assertTrue(look(15, 15))
    }

    @Test fun `each time HDMI goes is another`() {
        look(12, 12); look(15, 15)
        assertTrue(look(15, 15))
        route.restarted()
        look(15, 15); look(18, 18)
        assertTrue(look(18, 18))
    }

    @Test fun `it isn't done over and over where Android always begins somewhere else`() {
        look(2, 12); look(12, 12)
        assertTrue(look(12, 12))
        route.restarted()
        look(2, 12)
        repeat(5) { assertFalse(look(12, 12)) }
    }

    @Test fun `with nothing to gain, it's left alone`() {
        direct = false
        look(12, 12)
        repeat(5) { assertFalse(look(15, 15)) }
        look(2)
        repeat(5) { assertFalse("not HDMI", look(2)) }
    }

    @Test fun `an output that has gone is left for the HDMI there is`() {
        look(12, 12)
        repeat(3) { assertFalse("nowhere to go yet", look(0)) }
        assertFalse(look(0, 15))
        assertTrue(look(0, 15))
        route.restarted()
        look(12, 15)
        repeat(3) { assertFalse(look(0, 15)) }
    }

    @Test fun `Android not saying where it is means nothing while HDMI is still there`() {
        repeat(3) { assertFalse(look(0, 12)) }
        look(12, 12)
        repeat(5) { assertFalse(look(0, 12)) }
    }

    @Test fun `it looks often until it knows where the sound began, and then once a second`() {
        assertTrue(route.due(5000))
        look(0)
        assertFalse(route.due(5099))
        assertTrue(route.due(5100))
        look(12, 12)
        assertTrue(route.due(5200))
        assertFalse(route.due(6199))
        assertTrue(route.due(6200))
        route.restarted()
        assertTrue(route.due(6201))
    }
}

/** Android's half of the sound: which outputs there are, and what becomes of what's written. */
@Implements(AudioTrack::class)
class ShadowSound : ShadowAudioTrack() {
    @RealObject lateinit var me: AudioTrack

    companion object {
        /** Everything that has been started, and what of it was written to. */
        val begun = ArrayList<AudioTrack>()
        val heard = ArrayList<AudioTrack>()
        /** What Android has ended. */
        val dead = HashSet<AudioTrack>()
        /** Whether anything will start. */
        var refuses = false
        /** Whether surround sound can go out without the mixer. Robolectric's own only says so of Dolby and the like. */
        var direct = true
        fun clear() { begun.clear(); heard.clear(); dead.clear(); refuses = false; direct = true; ShadowAudioTrack.setRoutedDevice(null) }
        @JvmStatic @Implementation fun isDirectPlaybackSupported(format: AudioFormat, how: AudioAttributes) = direct && format.channelCount == 6 && how.usage == AudioAttributes.USAGE_GAME
    }

    @Implementation override fun play() { check(!refuses) { "Nothing to play on" }; begun += me }
    @Implementation protected fun native_write_short(what: ShortArray, from: Int, size: Int, format: Int, wait: Boolean): Int {
        if (me in dead) return AudioTrack.ERROR_DEAD_OBJECT
        heard += me
        return size
    }
}

/** A game's sound, when a TV changes its mode under it. An NVIDIA Shield's Android, and a newer one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34], shadows = [ShadowSound::class, ShadowBridge::class], instrumentedPackages = ["com.limelight.nvstream.jni"])
class SurroundTest {
    private val outputs = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java))
    private lateinit var sound: AndroidAudioRenderer

    @Before fun clean() = ShadowSound.clear()
    @After fun tidy() = ShadowSound.clear()

    private fun output(type: Int, id: Int): AudioDeviceInfo = AudioDeviceInfoBuilder.newBuilder().setType(type).build().also {
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(ReflectionHelpers.getField(it, "mPort"), "mHandle"), "mId", id)
    }
    private val speaker = output(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 2)
    private fun hdmi(id: Int) = output(AudioDeviceInfo.TYPE_HDMI, id)

    /** What there is to play on, and where Android has the sound. */
    private fun on(at: AudioDeviceInfo?, vararg all: AudioDeviceInfo) { ShadowAudioTrack.setRoutedDevice(at); outputs.setOutputDevices(all.toList()) }
    private fun begin(speakers: Int) {
        sound = AndroidAudioRenderer(RuntimeEnvironment.getApplication(), false)
        assertEquals(0, sound.setup(MoonBridge.AudioConfiguration(speakers, 0), 48000, 240))
        sound.start()
        // From Android 13 on it's asked another way.
        val it = ShadowSound.begun.last()
        if (Build.VERSION.SDK_INT >= 33 && ShadowSound.isDirectPlaybackSupported(it.format, it.audioAttributes)) ShadowAudioSystem.setDirectPlaybackSupport(it.format, it.audioAttributes, AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED)
        this.speakers = speakers
    }
    private var speakers = 0
    private fun play(ms: Int) = repeat(ms / 5) { sound.playDecodedAudio(ShortArray(240 * speakers)); ShadowSystemClock.advanceBy(Duration.ofMillis(5)) }

    @Test fun `surround sound is started again when HDMI comes back as another output`() {
        on(hdmi(12), hdmi(12))
        begin(6)
        play(3000)
        assertEquals("nothing's wrong yet", 1, ShadowSound.begun.size)
        on(speaker, speaker)
        play(1000)
        on(hdmi(15), hdmi(15))
        play(3000)
        assertEquals(2, ShadowSound.begun.size)
        assertEquals("the old one was let go of", AudioTrack.STATE_UNINITIALIZED, ShadowSound.begun[0].state)
        assertEquals(ShadowSound.begun[1], ShadowSound.heard.last())
        play(20_000)
        assertEquals("once is enough", 2, ShadowSound.begun.size)
        sound.stop(); sound.cleanup()
    }

    @Test fun `it isn't for stereo, which the mixer does no harm to`() {
        on(hdmi(12), hdmi(12))
        begin(2)
        play(500)
        on(hdmi(15), hdmi(15))
        play(5000)
        assertEquals(1, ShadowSound.begun.size)
    }

    @Test fun `nor where it could only go through the mixer again`() {
        ShadowSound.direct = false
        on(hdmi(12), hdmi(12))
        begin(6)
        play(500)
        on(hdmi(15), hdmi(15))
        play(5000)
        assertEquals(1, ShadowSound.begun.size)
    }

    @Test fun `sound that Android has ended starts again, with what it couldn't play`() {
        for (speakers in listOf(2, 6)) {
            ShadowSound.clear()
            on(hdmi(12), hdmi(12))
            begin(speakers)
            play(500)
            val before = ShadowSound.heard.size
            ShadowSound.dead += ShadowSound.begun[0]
            play(500)
            assertEquals(2, ShadowSound.begun.size)
            assertEquals("none of it was lost", before + 100, ShadowSound.heard.size)
            sound.cleanup()
        }
    }

    @Test fun `with nothing to play on, it's tried once a second until there is`() {
        on(hdmi(12), hdmi(12))
        begin(6)
        play(500)
        val before = ShadowSound.heard.size
        ShadowSound.dead += ShadowSound.begun[0]
        ShadowSound.refuses = true
        play(2500)
        assertEquals(before, ShadowSound.heard.size)
        ShadowSound.refuses = false
        play(1000)
        assertEquals(2, ShadowSound.begun.size)
        assertTrue(ShadowSound.heard.size > before)
        sound.cleanup()
    }

    @Test fun `a game can be left while there's no sound`() {
        on(hdmi(12), hdmi(12))
        begin(6)
        ShadowSound.dead += ShadowSound.begun[0]
        ShadowSound.refuses = true
        play(100)
        sound.stop(); sound.cleanup()
    }
}
