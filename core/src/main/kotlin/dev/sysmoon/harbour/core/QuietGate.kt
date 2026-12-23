package dev.sysmoon.harbour.core

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Keeps background work out of the remote's way.
 *
 * Downloads and decoding ask [awaitQuiet] before every chunk. A press closes the
 * gate at once; it reopens after [quietMs] without one. The gate is also shut
 * while another app is on screen, so a background never competes with a stream.
 * It is open for as long as anyone holds it: the home screen, or the nightly job.
 */
class QuietGate(private val quietMs: Long, private val clock: () -> Long) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    @Volatile private var lastInput = Long.MIN_VALUE / 2
    private val holders = HashSet<String>()
    @Volatile private var open = false

    /** Called for every press, on the main thread: one volatile write, no lock. */
    fun onInput() { lastInput = clock() }

    fun hold(who: String) = lock.withLock { holders += who; open = true; changed.signalAll() }
    fun release(who: String) = lock.withLock { holders -= who; open = holders.isNotEmpty(); changed.signalAll() }

    fun quietFor(): Long = clock() - lastInput
    fun isQuiet(): Boolean = open && quietFor() >= quietMs

    /** Blocks a worker thread until it may run. False once [cancelled]. */
    fun awaitQuiet(cancelled: () -> Boolean = { false }): Boolean {
        while (!cancelled()) {
            if (isQuiet()) return true
            val wait = if (open) (quietMs - quietFor()).coerceIn(5, 1_000) else 1_000
            lock.withLock { changed.await(wait, TimeUnit.MILLISECONDS) }
        }
        return false
    }
}
