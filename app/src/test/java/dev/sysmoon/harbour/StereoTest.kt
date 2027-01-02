package dev.sysmoon.harbour

import android.os.Looper
import dev.sysmoon.harbour.core.Sendspin
import dev.sysmoon.harbour.music.Stereo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** The loudspeaker going from under the music, as it does when the sound system is switched or HDMI lets go for a moment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class StereoTest {
    private val opened = AtomicInteger()
    private val wrote = AtomicInteger()
    private val real = Stereo.loudspeaker
    private val tries = Stereo.TRIES
    private var lost = 0
    private val stereo = Stereo(Hub.app, object : Stereo.Home {
        override fun sounding(on: Boolean) = Unit
        override fun lost() { lost++ }
        override fun turned(volume: Int, muted: Boolean, delay: Int) = Unit
    })
    /** As the line to the server would have it. */
    private val ear = Class.forName("dev.sysmoon.harbour.music.Stereo\$Ear").getDeclaredConstructor(Stereo::class.java, Int::class.java).apply { isAccessible = true }.newInstance(stereo, 0) as Sendspin.Ear

    /** The first so many of them break as soon as they're given anything. */
    private fun breaking(first: Int) {
        Stereo.loudspeaker = { rate, channels ->
            val n = opened.incrementAndGet(); val good = Loudspeaker(rate, channels)
            object : Stereo.Out by good { override fun write(b: ByteArray): Int { check(n > first) { "gone" }; wrote.addAndGet(b.size); return good.write(b) } }
        }
    }
    private fun until(what: String, ok: () -> Boolean) { repeat(PATIENCE) { shadowOf(Looper.getMainLooper()).idle(); if (ok()) return; Thread.sleep(20) }; throw AssertionError("Never happened: $what") }

    @After fun close() { ear.end(); Stereo.loudspeaker = real; Stereo.TRIES = tries }

    @Test fun `it finds another loudspeaker and plays on`() {
        breaking(2); ear.start(48_000, 2)
        until("something plays") { wrote.get() > 0 }
        assertEquals(3, opened.get()); assertEquals("nobody need know", 0, lost)
    }

    @Test fun `with none to be had it says that the sound has gone`() {
        Stereo.TRIES = 1; breaking(Int.MAX_VALUE); ear.start(48_000, 2)
        until("it's given up") { lost > 0 }
        assertEquals(1, lost); assertEquals(2, opened.get()); assertTrue(wrote.get() == 0)
    }
}
