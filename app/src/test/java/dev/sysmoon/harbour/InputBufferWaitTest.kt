package dev.sysmoon.harbour

import com.limelight.binding.video.InputBufferWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the decoder's next free buffer is waited for. From Nightjar's own tests of it. */
class InputBufferWaitTest {
    /** The loop as the renderer runs it, with a decoder whose next buffer is free at [freeAt], in milliseconds: whether it got one, and when it stopped asking. */
    private fun fetch(ahead: Boolean, freeAt: Long): Pair<Boolean, Long> {
        var now = 0L; var tries = 0
        while (InputBufferWait.askAgain(ahead, tries++, now)) {
            val wait = InputBufferWait.timeoutUs(ahead) / 1000
            if (now + wait >= freeAt) return true to maxOf(now, freeAt)
            now += wait
        }
        return false to now
    }

    @Test fun `with no picture waiting for one, it's asked for once and nothing is held up`() {
        assertEquals(true to 0L, fetch(ahead = true, freeAt = 0))
        assertEquals(false to 0L, fetch(ahead = true, freeAt = 15))
    }

    @Test fun `a picture waits for as long as it takes, unless the decoder has hung`() {
        assertEquals(true to 0L, fetch(ahead = false, freeAt = 0))
        assertEquals(true to 15L, fetch(ahead = false, freeAt = 15))
        assertEquals(false to InputBufferWait.HANG_MS, fetch(ahead = false, freeAt = Long.MAX_VALUE))
        assertTrue("one that starts late still asks", InputBufferWait.askAgain(false, 0, InputBufferWait.HANG_MS + 10))
        assertFalse(InputBufferWait.askAgain(false, 1, InputBufferWait.HANG_MS))
    }
}
