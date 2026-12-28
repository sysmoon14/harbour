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
import dev.sysmoon.harbour.core.DtsSilence
import dev.sysmoon.harbour.core.TrueHdSilence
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
 * Silence in DTS and TrueHD is made out of the film's own sound, so for TrueHD a little of that has to be here first.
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
    private class Bit(val data: ByteArray, val at: Long, val units: Int, /** When it can be begun from. */ val starts: List<Long> = listOf(at)) { fun fresh(): Given = Given(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN), at, units) }
    private class Given(val data: ByteBuffer, val at: Long, val units: Int)

    /** Silence in pieces, and how long each is. */
    private abstract class Hush(val each: Long) {
        /** The [n]th before the film's. */
        abstract fun piece(n: Int): ByteArray
        fun until(at: Long, length: Long): List<Given> = ((length + each - 1) / each).toInt().let { n -> List(n) { Bit(piece(n - it), at - (n - it) * each, 1).fresh() } }
    }

    /** The same moment of it again and again. */
    private class Same(private val data: ByteArray, each: Long) : Hush(each) { override fun piece(n: Int) = data }

    /** In TrueHD, where it depends on what comes after. */
    private class Counted(private val made: TrueHdSilence) : Hush(made.samples * 1_000_000L / made.rate) {
        override fun piece(n: Int) = made.piece(n)
        /** The film's own, from the first after it. */
        fun then(film: List<Bit>) = film.mapIndexed { i, b -> if (i == 0) Bit(made.joined(b.data), b.at, b.units).fresh() else b.fresh() }
    }

    /** As [format] would have it, going by the [first] of the sound. Null if there's none. */
    private fun hush(format: Format, first: ByteBuffer): Hush? = when (val mime = format.sampleMimeType) {
        MimeTypes.AUDIO_RAW -> if (format.pcmEncoding !in PLAIN) null else (format.sampleRate / 50).let { n -> Same(ByteArray(n * Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)), n * 1_000_000L / format.sampleRate) }
        MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> {
            val shape = when (format.channelCount) { 1 -> 1; 2 -> 2; in 6..Int.MAX_VALUE -> 6; else -> 0 }
            // The player takes the first piece's length to be every piece's.
            val usual = first.remaining() > 6 && first.get(first.position()) == 0x0B.toByte() && Ac3Util.parseAc3SyncframeAudioSampleCount(first) == PIECE
            if (shape == 0 || format.sampleRate != RATE || !usual) null
            else Same(context.assets.open("hush/$shape." + if (mime == MimeTypes.AUDIO_AC3) "ac3" else "eac3").use { it.readBytes() }, PIECE * 1_000_000L / RATE)
        }
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> DtsSilence.like(first.bytes(), format.sampleRate)?.let { Same(it, DtsSilence.SAMPLES * 1_000_000L / format.sampleRate) }
        MimeTypes.AUDIO_TRUEHD -> TrueHdSilence.before(listOf(first.bytes()))?.takeIf { it.rate == format.sampleRate }?.let(::Counted)
        else -> null
    }

    private fun ByteBuffer.bytes() = ByteArray(remaining()).also { duplicate().get(it) }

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
        /** Some of the film is here and hasn't been handed over, as there's not enough yet to make the silence from. */
        private var waiting = false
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
                hush = runCatching { hush(format!!, buffer) }.onFailure { Log.w("Harbour", "No silence for this sound", it) }.getOrNull()
                able = hush != null
                // It may only be that this isn't a piece TrueHD can be begun from.
                looked = able || format?.sampleMimeType != MimeTypes.AUDIO_TRUEHD
            }
            val h = hush
            if (h == null) {
                due = false
                done()
            } else if (due && empty) {
                if (h is Counted) {
                    kept += bit(buffer, at, units)
                    waiting = true
                    if (TrueHdSilence.enough(kept.map { it.data })) again(h)
                    return true
                }
                begin(h, at)
            }
            // They stopped waiting for it, so what's here just goes on.
            if (waiting && !due) { waiting = false; first += kept.map { it.fresh() } }
            if (!give()) return false
            if (buffer === taken) { taken = null; return true }
            taken = null
            if (buffer !== current) {
                current = buffer
                if (h != null) kept += bit(buffer, at, units)
            }
            empty = false
            if (!super.handleBuffer(buffer, at, units)) return false
            current = null
            trim()
            return true
        }

        private fun bit(buffer: ByteBuffer, at: Long, units: Int): Bit {
            val data = buffer.bytes()
            val h = hush as? Counted ?: return Bit(data, at, units)
            return Bit(data, at, units, TrueHdSilence.begins(data).map { at + it * h.each / TrueHdSilence.UNITS })
        }

        /** From the first of what's [kept], with silence before it. They've heard it as far as [now]. */
        private fun again(h: Hush, now: Long = Long.MIN_VALUE) {
            waiting = false
            val b = kept.first()
            val from = b.starts.lastOrNull { it <= now } ?: b.starts.firstOrNull() ?: b.at
            if (from != b.at) kept[0] = Bit(TrueHdSilence.rest(b.data, TrueHdSilence.begins(b.data)[b.starts.indexOf(from)]), from, b.units)
            // What's there to make it from may be different by now. If there's none to be made, the film just begins.
            val made = if (h is Counted) TrueHdSilence.before(kept.map { it.data })?.let(::Counted) else h
            if (made == null) { due = false; first.clear(); done() } else begin(made, kept.first().at)
            first += if (made is Counted) made.then(kept) else kept.map { it.fresh() }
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

        /** Lets go of what has been heard, and won't be wanted to begin from. Says how far they are. */
        private fun trim(): Long {
            val now = super.getCurrentPositionUs(false)
            if (now == AudioSink.CURRENT_POSITION_NOT_SET) return now
            val last = kept.indexOfLast { b -> b.starts.any { it <= now } }
            // It can always be begun from somewhere in the last moment. If not, there's no use keeping all of it in case.
            val go = if (last < 1 && kept.size > 1 && kept[0].at < now - LONG) kept.indexOfLast { it.at <= now } else last
            repeat(go) { kept.removeFirst() }
            return now
        }

        override fun play() {
            val h = hush
            // With nothing handed over yet, it begins with the first of the film's.
            if (due && !empty && h != null) {
                val now = trim()
                if (mixed || kept.firstOrNull()?.starts?.isEmpty() == true) { due = false; done() } else {
                    super.flush()
                    empty = true
                    first.clear()
                    if (current != null) taken = current
                    current = null
                    if (kept.isNotEmpty()) again(h, now)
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
            if (waiting) hush?.let(::again)
            try { if (!give()) return } catch (e: AudioSink.InitializationException) { Log.w("Harbour", "The end of the sound was lost", e); first.clear() }
            super.playToEndOfStream()
        }

        override fun isEnded() = first.isEmpty() && !waiting && super.isEnded()
        // Or the player would think it had run dry, and stop to wait for more.
        override fun hasPendingData() = first.isNotEmpty() || waiting || super.hasPendingData()

        override fun flush() { super.flush(); clear() }
        override fun reset() { super.reset(); clear() }

        private fun clear() {
            kept.clear()
            first.clear()
            current = null
            taken = null
            waiting = false
            empty = true
            mixed = false
            // They've gone somewhere else before it was over, so it's still wanted there.
            if (playing) { playing = false; if (!told) due = true }
        }
    }

    private companion object {
        /** How long before the film goes on to say so. It takes about this to get out of its way. */
        const val EARLY = 200_000L
        /** Longer than any film goes without somewhere it can be begun from. */
        const val LONG = 1_000_000L
        /** What's in each piece of Dolby sound, nearly always. */
        const val PIECE = 1_536
        const val RATE = 48_000
        val PLAIN = setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)
    }
}
