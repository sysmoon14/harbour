package dev.sysmoon.harbour

import dev.sysmoon.harbour.music.Stereo
import java.util.concurrent.CopyOnWriteArrayList

/** A loudspeaker that takes just as long as a real one, and remembers when it made a sound. */
class Loudspeaker(private val rate: Int, channels: Int) : Stereo.Out {
    private val step = channels * 2
    private val began = System.nanoTime() / 1000
    private var wrote = 0L
    @Volatile private var level = 0f
    override val room = rate / 5
    override val dry = 0
    override fun write(b: ByteArray): Int {
        while (heard(wrote) - System.nanoTime() / 1000 > 200_000) Thread.sleep(2)
        if (level > 0 && b.any { it != 0.toByte() }) loud = System.nanoTime()
        wrote += b.size / step
        return b.size
    }
    override fun loud(v: Float) { level = v; levels += v }
    override fun heard(wrote: Long): Long = began + 30_000 + wrote * 1_000_000 / rate
    override fun close() { closed++ }

    companion object {
        @Volatile var loud = 0L
        @Volatile var closed = 0
        val levels = CopyOnWriteArrayList<Float>()
        /** Something has been heard in the last moment. */
        val sounding get() = System.nanoTime() - loud < 100_000_000
    }
}
