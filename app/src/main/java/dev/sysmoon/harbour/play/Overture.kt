package dev.sysmoon.harbour.play

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.extractor.Ac3Util
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A little silence before a film's sound, for sound systems that take a moment to wake and would miss the first words.
 *
 * It goes out as part of the film's own sound, in the same format, as one that changed in between would send them back to
 * sleep. The player goes by where the sound has got to, and isn't told until the silence is over, so the picture waits for
 * it by itself. After a pause, what had been handed over and not yet heard is handed over again behind the silence, so it
 * carries on from exactly where it stopped.
 *
 * The silent Dolby pieces in assets/hush are ffmpeg's: `ffmpeg -f lavfi -i anullsrc=channel_layout=5.1:sample_rate=48000 -c:a eac3 -b:a 192k`, one piece of each.
 *
 * [over] is called just before the film goes on, or if it can't have any. Not on the main thread.
 */
@UnstableApi
class Overture(private val context: Context, private val over: () -> Unit) {
    /** In microseconds. Nought is not at all, and then the sound is left entirely alone. */
    @Volatile private var length = 0L
    /** Wanted, and not begun. */
    @Volatile private var due = false
    @Volatile private var playing = false
    /** They've been told it's over, or have stopped waiting for it. */
    @Volatile private var told = false

    /** Whether the sound there is, or was last, is of a kind there's a silence for. */
    @Volatile var able = false
        private set
    val on get() = length > 0
    /** There's one to come, or it isn't over yet. */
    val owing get() = due || playing && !told

    fun lasting(ms: Int) { length = ms * 1_000L }

    /** The next time the sound starts, it's to have silence first. */
    fun ask() { if (on) { told = false; due = true } }

    /** Nobody is waiting any longer. */
    fun forget() { due = false; told = true }

    fun before(sound: AudioSink): AudioSink = Sink(sound)

    private fun done() { if (!told) { told = true; over() } }

    /** Some sound, and when in the film it's for. */
    private class Bit(val data: ByteArray, val at: Long, val units: Int) { fun fresh(): Given = Given(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN), at, units) }
    private class Given(val data: ByteBuffer, val at: Long, val units: Int)

    /** A moment of silence, and how long it is. */
    private class Hush(private val data: ByteArray, private val each: Long) {
        fun until(at: Long, length: Long): List<Given> = ((length + each - 1) / each).toInt().let { n -> List(n) { Bit(data, at - (n - it) * each, 1).fresh() } }
    }

    /** As [format] would have it, going by the [first] of the sound. Null if there's none. */
    private fun hush(format: Format, first: ByteBuffer): Hush? = when (val mime = format.sampleMimeType) {
        MimeTypes.AUDIO_RAW -> if (format.pcmEncoding !in PLAIN) null else (format.sampleRate / 50).let { n -> Hush(ByteArray(n * Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)), n * 1_000_000L / format.sampleRate) }
        MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> {
            val shape = when (format.channelCount) { 1 -> 1; 2 -> 2; in 6..Int.MAX_VALUE -> 6; else -> 0 }
            // The player takes the first piece's length to be every piece's.
            val usual = first.remaining() > 6 && first.get(first.position()) == 0x0B.toByte() && Ac3Util.parseAc3SyncframeAudioSampleCount(first) == PIECE
            if (shape == 0 || format.sampleRate != RATE || !usual) null
            else Hush(context.assets.open("hush/$shape." + if (mime == MimeTypes.AUDIO_AC3) "ac3" else "eac3").use { it.readBytes() }, PIECE * 1_000_000L / RATE)
        }
        else -> null
    }

    /** All of it on the player's own thread. */
    private inner class Sink(sound: AudioSink) : ForwardingAudioSink(sound) {
        private var format: Format? = null
        private var hush: Hush? = null
        private var looked = false
        /** What the film has handed over, as far back as what's being heard now. */
        private val kept = ArrayDeque<Bit>()
        /** What goes before anything more of the film's. */
        private val first = ArrayDeque<Given>()
        /** The player gives the same piece again until it has been taken: this one is in [kept], and so far only some of it has been. */
        private var current: ByteBuffer? = null
        /** And this one has been taken already, as it was in [first]. */
        private var taken: ByteBuffer? = null
        /** Nothing has been handed over since it was last emptied. */
        private var empty = true
        /** What has been is of more than one kind, so it can't be handed over again. */
        private var mixed = false
        /** Where the film's own sound begins. */
        private var until = 0L

        override fun configure(format: Format, size: Int, map: IntArray?) {
            super.configure(format, size, map)
            val was = this.format
            this.format = format
            if (was != null && was.sampleMimeType == format.sampleMimeType && was.sampleRate == format.sampleRate && was.channelCount == format.channelCount && was.pcmEncoding == format.pcmEncoding) return
            looked = false
            if (!empty) mixed = true
        }

        override fun handleBuffer(buffer: ByteBuffer, at: Long, units: Int): Boolean {
            if (!on) return super.handleBuffer(buffer, at, units)
            if (!looked) {
                looked = true
                hush = runCatching { hush(format!!, buffer) }.onFailure { Log.w("Harbour", "No silence for this sound", it) }.getOrNull()
                able = hush != null
            }
            val h = hush
            if (h == null) {
                due = false
                done()
            } else if (due && empty) begin(h, at)
            if (!give()) return false
            if (buffer === taken) { taken = null; return true }
            taken = null
            if (buffer !== current) {
                current = buffer
                if (h != null) kept += Bit(ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }, at, units)
            }
            empty = false
            if (!super.handleBuffer(buffer, at, units)) return false
            current = null
            trim()
            return true
        }

        private fun begin(h: Hush, at: Long) {
            due = false
            told = false
            playing = true
            until = at
            first.clear()
            first += h.until(at, length)
        }

        /** Hands over what goes first. False if there's no room for all of it yet. */
        private fun give(): Boolean {
            while (true) {
                val g = first.firstOrNull() ?: return true
                empty = false
                if (!super.handleBuffer(g.data, g.at, g.units)) return false
                first.removeFirst()
            }
        }

        /** Lets go of what has been heard. */
        private fun trim() {
            val now = super.getCurrentPositionUs(false)
            if (now == AudioSink.CURRENT_POSITION_NOT_SET) return
            while (kept.size > 1 && kept[1].at <= now) kept.removeFirst()
        }

        override fun play() {
            val h = hush
            // With nothing handed over yet, it begins with the first of the film's.
            if (due && !empty && h != null) {
                if (mixed) { due = false; done() } else {
                    trim()
                    super.flush()
                    empty = true
                    first.clear()
                    if (current != null) taken = current
                    current = null
                    if (kept.isNotEmpty()) { begin(h, kept.first().at); first += kept.map { it.fresh() } }
                }
            }
            super.play()
        }

        override fun getCurrentPositionUs(ended: Boolean): Long {
            val now = super.getCurrentPositionUs(ended)
            if (!playing) return now
            if (now == AudioSink.CURRENT_POSITION_NOT_SET) return now
            if (now >= until - EARLY) done()
            if (now < until) return AudioSink.CURRENT_POSITION_NOT_SET
            playing = false
            return now
        }

        override fun playToEndOfStream() {
            // There's nobody to tell here if it can't be opened again, and only the last moment of the film to lose.
            try { if (!give()) return } catch (e: AudioSink.InitializationException) { Log.w("Harbour", "The end of the sound was lost", e); first.clear() }
            super.playToEndOfStream()
        }

        override fun isEnded() = first.isEmpty() && super.isEnded()
        // Or the player would think it had run dry, and stop to wait for more.
        override fun hasPendingData() = first.isNotEmpty() || super.hasPendingData()

        override fun flush() { super.flush(); clear() }
        override fun reset() { super.reset(); clear() }

        private fun clear() {
            kept.clear()
            first.clear()
            current = null
            taken = null
            empty = true
            mixed = false
            // They've gone somewhere else before it was over, so it's still wanted there.
            if (playing) { playing = false; if (!told) due = true }
        }
    }

    private companion object {
        /** How long before the film goes on to say so. It takes about this to get out of its way. */
        const val EARLY = 200_000L
        /** What's in each piece of Dolby sound, nearly always. */
        const val PIECE = 1_536
        const val RATE = 48_000
        val PLAIN = setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)
    }
}
