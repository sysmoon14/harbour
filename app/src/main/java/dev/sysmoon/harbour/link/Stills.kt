package dev.sysmoon.harbour.link

import android.graphics.Bitmap
import android.os.SystemClock
import dev.sysmoon.harbour.Hub

/**
 * Pictures from cameras, one after another, while someone is looking.
 *
 * One request at a time, so looking at the garage never crowds out the film.
 */
class Stills(private val w: Int, private val h: Int, private val show: (String, Bitmap) -> Unit) {
    @Volatile private var run = 0

    /** Goes round [cameras] every [everyMs], for [forMs] at most. */
    fun start(cameras: List<String>, everyMs: Long, forMs: Long = Long.MAX_VALUE) {
        val mine = ++run
        if (cameras.isEmpty()) return
        Thread({
            val first = SystemClock.elapsedRealtime()
            while (run == mine && SystemClock.elapsedRealtime() - first < forMs) {
                val began = SystemClock.elapsedRealtime()
                var got = 0
                for (c in cameras) {
                    if (run != mine) return@Thread
                    val b = runCatching { Hub.house.still(c, w, h) }.getOrNull() ?: continue
                    got++
                    Hub.main.post { if (run == mine) { Hub.house.pictures.put(c, b, battery = Hub.house.known[c]?.live == false); show(c, b) } }
                }
                val wait = (if (got == 0) maxOf(everyMs, 2_000) else everyMs) - (SystemClock.elapsedRealtime() - began)
                runCatching { Thread.sleep(wait.coerceAtLeast(20)) }
            }
        }, "stills").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 }.start()
    }

    fun stop() { run++ }
}
